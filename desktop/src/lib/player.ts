// Playback: one <video> element for the whole app (it moves between the full player and the
// mini player, so playback never restarts). HD playback = our own DASH manifest built from the
// stream's byte-range index (like the Android app) played with dash.js; live = HLS; fallback =
// the progressive (muxed) stream. All media requests go through the local relay in Rust, which
// adds the client's User-Agent and reads in small ranges (YouTube throttles long requests).
import dashjs from "dashjs";
import Hls from "hls.js";
import * as yt from "./innertube";
import type { StreamFormat, StreamInfo, VideoItem } from "./innertube";
import { call, isTauri, streamUrl } from "./bridge";
import { addHistory, library, savePosition, settings } from "./store";

/** height: the quality the user chose (0 = Auto, follows the connection). */
export interface NowPlaying { item: VideoItem; info: StreamInfo | null; audioOnly: boolean; loading: boolean; error: string | null; height: number; blocked?: boolean }
type Listener = () => void;

const isAv1 = (f: StreamFormat) => f.codecs.startsWith("av01");
const isAvc = (f: StreamFormat) => f.codecs.startsWith("avc1");
const isVp9 = (f: StreamFormat) => f.codecs.startsWith("vp9") || f.codecs.startsWith("vp09");
const xml = (s: string) => s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");

export function audioPool(info: StreamInfo, trackId?: string | null): StreamFormat[] {
  const all = info.formats.filter((f) => f.audioOnly);
  const clean = all.filter((f) => !f.isDrc).length ? all.filter((f) => !f.isDrc) : all;
  const tracks = [...new Map(clean.filter((f) => f.audioTrackId).map((f) => [f.audioTrackId, f])).values()];
  const original = tracks.length > 1 ? tracks.find((f) => f.audioIsDefault)?.audioTrackId : null;
  const id = trackId ?? original;
  if (!id) { const d = clean.filter((f) => f.audioIsDefault); return d.length ? d : clean; }
  const l = clean.filter((f) => f.audioTrackId === id); return l.length ? l : clean;
}
export function audioTracks(info: StreamInfo): { id: string; name: string; original: boolean }[] {
  const t = [...new Map(info.formats.filter((f) => f.audioOnly && f.audioTrackId).map((f) => [f.audioTrackId!, { id: f.audioTrackId!, name: f.audioTrackName ?? f.audioTrackId!, original: f.audioIsDefault }])).values()];
  return t.length < 2 ? [] : t.sort((a, b) => Number(b.original) - Number(a.original));
}
export function bestAudio(info: StreamInfo, m4aOnly = false, trackId?: string | null): StreamFormat | null {
  const pool = audioPool(info, trackId); const m4a = pool.filter((f) => f.mime.startsWith("audio/mp4"));
  const use = m4a.length || m4aOnly ? m4a : pool;
  return use.sort((a, b) => b.bitrate - a.bitrate)[0] ?? null;
}
/** Quality class of a format as YouTube names it ("1080p" for 1920x1080, 1920x960 AND a vertical 1080x1920). */
export function qh(f: StreamFormat): number {
  const m = /^(\d{3,4})p/.exec(f.qualityLabel ?? ""); if (m) return +m[1];
  return f.width > 0 && f.height > 0 ? Math.min(f.width, f.height) : f.height;
}
export function bestVideo(info: StreamInfo, height: number, mp4Only = false): StreamFormat | null {
  const vids = info.formats.filter((f) => f.videoOnly && !isAv1(f) && (!mp4Only || f.mime.startsWith("video/mp4")));
  if (!vids.length) return null;
  const under = vids.filter((f) => qh(f) > 0 && qh(f) <= height);
  const pool = under.length ? under : [vids.sort((a, b) => qh(a) - qh(b))[0]];
  const maxH = Math.max(...pool.map(qh)); const top = pool.filter((f) => qh(f) === maxH);
  return top.find((f) => isAvc(f) && f.fps <= 30) ?? top.find(isAvc) ?? top.sort((a, b) => b.bitrate - a.bitrate)[0];
}
export const availableHeights = (info: StreamInfo) =>
  [...new Set(info.formats.filter((f) => f.videoOnly && !isAv1(f) && f.height > 0).map(qh))].sort((a, b) => b - a);

/** Video formats of ONE codec family (H.264 if it reaches the wanted height, else VP9), one per height. */
function videoFamily(info: StreamInfo, maxHeight: number): StreamFormat[] {
  const v = info.formats.filter((f) => f.videoOnly && !isAv1(f) && f.height > 0);
  const avc = v.filter(isAvc), vp9 = v.filter(isVp9);
  const avcMax = Math.max(0, ...avc.map(qh)), vp9Max = Math.max(0, ...vp9.map(qh));
  const canVp9 = typeof MediaSource !== "undefined" && MediaSource.isTypeSupported('video/webm; codecs="vp9"');
  const fam = !avc.length ? vp9 : maxHeight > avcMax && vp9Max > avcMax && canVp9 ? vp9 : avc;
  const byH = new Map<number, StreamFormat[]>(); fam.forEach((f) => byH.set(qh(f), [...(byH.get(qh(f)) ?? []), f]));
  const reps = [...byH.values()].map((same) => same.find((f) => f.fps <= 30) ?? same[0]).sort((a, b) => qh(a) - qh(b));
  if (maxHeight <= 0) return reps; // Auto: every quality, the player adapts
  // Fixed quality (1.0.4): ONLY the chosen height (or the nearest one below it), so the picture really is
  // 1080p when 1080p is chosen — no automatic step-down to a blurry 360p/480p.
  const under = reps.filter((f) => qh(f) <= maxHeight);
  return [under.length ? under[under.length - 1] : reps[0]].filter(Boolean);
}
/** Heights the video really has, highest first (for the Quality menu). */
export function pickHeight(info: StreamInfo, wanted: number): number {
  if (wanted <= 0) return 0;
  const hs = availableHeights(info); const under = hs.filter((h) => h <= wanted);
  return under.length ? under[0] : hs[hs.length - 1] ?? wanted;
}

async function buildMpd(info: StreamInfo, audioOnly: boolean, maxHeight: number, trackId?: string | null): Promise<string | null> {
  const durMs = Math.max(0, ...info.formats.map((f) => f.approxDurationMs)) || info.lengthSec * 1000;
  if (durMs <= 0) return null;
  const ok = (f: StreamFormat) => !!f.initRange && !!f.indexRange && !!f.codecs;
  let audios = audioPool(info, trackId).filter(ok);
  const m4a = audios.filter((f) => f.mime.startsWith("audio/mp4")); if (m4a.length) audios = m4a;
  if (!audios.length) return null;
  const videos = audioOnly ? [] : videoFamily(info, maxHeight).filter(ok);
  if (!audioOnly && !videos.length) return null;
  const rep = async (f: StreamFormat) =>
    `<BaseURL>${xml(await streamUrl(f.url, info.userAgent))}</BaseURL><SegmentBase indexRange="${f.indexRange![0]}-${f.indexRange![1]}"><Initialization range="${f.initRange![0]}-${f.initRange![1]}"/></SegmentBase>`;
  let s = `<?xml version="1.0" encoding="UTF-8"?><MPD xmlns="urn:mpeg:dash:schema:mpd:2011" profiles="urn:mpeg:dash:profile:isoff-on-demand:2011" type="static" minBufferTime="PT1.5S" mediaPresentationDuration="PT${(durMs / 1000).toFixed(3)}S"><Period>`;
  if (videos.length) {
    s += `<AdaptationSet id="0" contentType="video" mimeType="${videos[0].mime.split(";")[0].trim()}" subsegmentAlignment="true">`;
    for (const v of videos) s += `<Representation id="v${v.itag}" bandwidth="${Math.max(1, v.bitrate)}" codecs="${xml(v.codecs)}" width="${v.width}" height="${v.height}"${v.fps ? ` frameRate="${v.fps}"` : ""}>${await rep(v)}</Representation>`;
    s += `</AdaptationSet>`;
  }
  s += `<AdaptationSet id="1" contentType="audio" mimeType="${audios[0].mime.split(";")[0].trim()}" subsegmentAlignment="true">`;
  for (const a of audios) s += `<Representation id="a${a.itag}" bandwidth="${Math.max(1, a.bitrate)}" codecs="${xml(a.codecs)}" audioSamplingRate="44100">${await rep(a)}</Representation>`;
  s += `</AdaptationSet></Period></MPD>`;
  return URL.createObjectURL(new Blob([s], { type: "application/dash+xml" }));
}

class Controller {
  readonly video: HTMLVideoElement;
  now: NowPlaying | null = null;
  queue: VideoItem[] = [];
  index = -1;
  expanded = false;
  repeatOne = false;
  private listeners = new Set<Listener>();
  private dash: dashjs.MediaPlayerClass | null = null;
  private hls: Hls | null = null;
  private mpdUrl: string | null = null;
  private loadToken = 0;
  private clientIdx = 0;
  private relatedCache = new Map<string, VideoItem[]>();
  private lastSave = 0;
  /** true once the user paused on purpose (autoplay never overrides that). */
  private userPaused = false;
  private awake = false;
  private wakeLock: any = null;

  constructor() {
    this.video = document.createElement("video");
    this.video.playsInline = true; this.video.preload = "auto"; this.video.className = "nexa-video";
    this.video.volume = settings.value.volume; this.video.playbackRate = settings.value.speed;
    this.video.addEventListener("ended", () => this.onEnded());
    this.video.addEventListener("error", () => this.onMediaError());
    this.video.addEventListener("timeupdate", () => {
      const t = Date.now();
      if (this.now && t - this.lastSave > 5000) { this.lastSave = t; savePosition(this.now.item.id, this.video.currentTime); }
    });
    ["play", "pause", "waiting", "playing", "loadedmetadata", "durationchange", "volumechange", "ratechange", "resize"].forEach((e) => this.video.addEventListener(e, () => { this.emit(); this.syncAwake(); }));
    // Autoplay (1.0.4): start as soon as the stream can play, unless the user paused on purpose.
    // (Calling play() right after dash.js attaches the stream was cancelled by its own source load —
    // that was why a click on a video only opened it on Windows and Mac.)
    ["loadedmetadata", "canplay"].forEach((e) => this.video.addEventListener(e, () => this.autoStart()));
    document.addEventListener("visibilitychange", () => { this.wakeLock = null; this.syncAwake(true); this.wdReset(); });
    this.setupMediaSession();
    this.startFrameWatch();
  }

  // ---- Black-screen watchdog (1.0.4, item 12) ----
  // The picture can stop while the sound goes on: the GPU video decoder is lost (Windows WebView2
  // after sleep / a driver reset / the window was minimised), or the video layer is not redrawn
  // after the <video> moves between the watch page and the mini player (macOS WebKit). While a
  // video plays on screen, new frames must keep arriving; if the time runs on for 3.5 s with no
  // new frame, nudge the decoder with a seek to the same spot (it restarts from a key frame); if
  // that happens again soon, reload the stream at the same position.
  private wdFrameAt = 0; private wdTimeAt = 0; private wdLastFix = 0; private wdFixes = 0; private wdItem = "";
  private frameCount = 0; private lastFrames = -1;
  /** debug hook for the local test: pretend no frames arrive */
  debugStall = false;
  fixes = 0;
  private wdReset() { this.wdFrameAt = performance.now(); this.wdTimeAt = this.video.currentTime; }
  private startFrameWatch() {
    const v: any = this.video;
    if (typeof v.requestVideoFrameCallback === "function") {
      const tick = () => { if (!this.debugStall) this.frameCount++; v.requestVideoFrameCallback(tick); };
      v.requestVideoFrameCallback(tick);
    }
    setInterval(() => { try { this.frameWatch(); } catch { /* never break playback */ } }, 1000);
  }
  private framesNow(): number {
    const v: any = this.video;
    if (typeof v.requestVideoFrameCallback === "function") return this.frameCount;
    const q = v.getVideoPlaybackQuality?.(); return q ? (this.debugStall ? this.lastFrames : q.totalVideoFrames - q.droppedVideoFrames) : -1;
  }
  private onScreen(): boolean {
    const v = this.video;
    if (!v.isConnected || v.parentElement?.id === "video-park" || document.visibilityState !== "visible") return false;
    const r = v.getBoundingClientRect();
    return r.width >= 80 && r.height >= 45 && r.bottom > 0 && r.right > 0 && r.top < innerHeight && r.left < innerWidth;
  }
  private frameWatch() {
    const n = this.now; const v = this.video; const t = performance.now();
    if (!n || n.item.id !== this.wdItem) { this.wdItem = n?.item.id ?? ""; this.wdFixes = 0; this.wdReset(); }
    const expected = !!n && !n.audioOnly && !n.loading && !n.error && !n.info?.isLive && !v.paused && !v.seeking && v.readyState >= 3 && this.onScreen();
    const frames = this.framesNow();
    if (!expected || frames < 0) { this.lastFrames = frames; this.wdReset(); return; }
    if (frames !== this.lastFrames) { this.lastFrames = frames; this.wdReset(); return; }
    if (t - this.wdFrameAt < 3500 || v.currentTime - this.wdTimeAt < 3 || this.wdFixes >= 4) return;
    this.wdFixes++; this.fixes++;
    const again = t - this.wdLastFix < 20000 && document.hasFocus(); this.wdLastFix = t;
    const at = v.currentTime;
    console.warn(`[NexaTube] no new video frame for ${Math.round(t - this.wdFrameAt)} ms -> ${again ? "reload" : "seek"} at ${at.toFixed(1)} s`);
    if (again) this.load(n!.item, false, at, n!.height);
    else v.currentTime = at + 0.05;
    this.wdReset();
  }

  subscribe(l: Listener) { this.listeners.add(l); return () => { this.listeners.delete(l); }; }
  emit() { this.listeners.forEach((l) => l()); }

  /** Play [item]; [queue] is the list it came from (next/previous). Music items start audio-only. */
  async play(item: VideoItem, queue?: VideoItem[], opts: { audioOnly?: boolean; expand?: boolean } = {}) {
    if (queue) { this.queue = queue.some((v) => v.id === item.id) ? queue : [item, ...queue]; }
    else if (!this.queue.some((v) => v.id === item.id)) this.queue = [item];
    this.index = this.queue.findIndex((v) => v.id === item.id);
    this.expanded = opts.expand ?? !item.isMusic;
    this.clientIdx = 0; this.userPaused = false;
    await this.load(item, opts.audioOnly ?? !!item.isMusic);
  }

  private teardown() {
    this.dash?.reset(); this.dash = null;
    this.hls?.destroy(); this.hls = null;
    if (this.mpdUrl) { URL.revokeObjectURL(this.mpdUrl); this.mpdUrl = null; }
    this.video.removeAttribute("src"); this.video.load();
  }

  private async load(item: VideoItem, audioOnly: boolean, resumeAt?: number, height?: number, trackId?: string | null) {
    const token = ++this.loadToken;
    const h = height ?? settings.value.quality;
    this.now = { item, info: null, audioOnly, loading: true, error: null, height: h };
    this.emit();
    this.teardown();
    try {
      const info = await yt.player(item.id, this.clientIdx);
      if (token !== this.loadToken) return;
      const full: VideoItem = { ...item, title: item.title || info.title, channel: item.channel || info.author, channelId: item.channelId ?? info.channelId, durationSec: item.durationSec || info.lengthSec };
      this.now = { item: full, info, audioOnly, loading: true, error: null, height: h };
      addHistory(full, 0);
      const start = resumeAt ?? 0;
      await this.attach(info, audioOnly, h, start, trackId);
      if (token !== this.loadToken) return;
      this.video.playbackRate = settings.value.speed;
      this.autoStart();
      this.now = { ...this.now!, loading: false };
      this.updateMediaSession();
      this.emit();
      this.prefetchRelated(full);
    } catch (e: any) {
      if (token !== this.loadToken) return;
      this.now = { item, info: null, audioOnly, loading: false, error: e?.message ?? "Error", height: h };
      this.emit();
    }
  }

  private async attach(info: StreamInfo, audioOnly: boolean, height: number, start: number, trackId?: string | null) {
    if (info.isLive && info.hlsUrl) {
      const src = await streamUrl(info.hlsUrl, info.userAgent);
      if (this.video.canPlayType("application/vnd.apple.mpegurl")) this.video.src = src;
      else if (Hls.isSupported()) {
        const ua = info.userAgent;
        this.hls = new Hls({ xhrSetup: () => {}, loader: class extends (Hls.DefaultConfig.loader as any) {
          load(ctx: any, cfg: any, cb: any) { streamUrl(ctx.url.startsWith("http://127.0.0.1") ? decodeURIComponent(new URL(ctx.url).searchParams.get("u") ?? ctx.url) : ctx.url, ua).then((u) => { ctx.url = u; super.load(ctx, cfg, cb); }); }
        } as any });
        this.hls.loadSource(src); this.hls.attachMedia(this.video);
      } else throw new Error("Live streams are not supported here");
      return;
    }
    const canMse = typeof MediaSource !== "undefined" || typeof (window as any).ManagedMediaSource !== "undefined";
    const mpd = canMse ? await buildMpd(info, audioOnly, height, trackId) : null;
    if (mpd) {
      this.mpdUrl = mpd;
      const p = dashjs.MediaPlayer().create();
      p.updateSettings({
        debug: { logLevel: 0 },
        streaming: {
          buffer: { fastSwitchEnabled: false /* replacing already-buffered video caused black frames on WebKit */, bufferTimeAtTopQuality: 30, bufferTimeAtTopQualityLongForm: 60, stableBufferTime: 20 },
          // fixed quality = one representation, no switching; Auto = adapts to the connection
          abr: { autoSwitchBitrate: { video: height <= 0, audio: false }, initialBitrate: { video: height <= 0 ? 2500 : -1, audio: -1 }, limitBitrateByPortal: false },
          retryAttempts: { MediaSegment: 4, InitializationSegment: 4, IndexSegment: 4 },
        },
      } as any);
      p.on(dashjs.MediaPlayer.events.ERROR, (e: any) => { if (e?.error?.code !== 25 /* download errors are retried */) this.onMediaError(); });
      p.initialize(this.video, mpd, true, start);
      this.dash = p;
      return;
    }
    // progressive fallback (muxed 360p) or audio-only file
    const f = audioOnly ? bestAudio(info) : info.formats.filter((x) => !x.audioOnly && !x.videoOnly).sort((a, b) => b.height - a.height)[0];
    if (!f) throw new Error("No playable stream");
    this.video.src = await streamUrl(f.url, info.userAgent);
    if (start > 0) this.video.currentTime = start;
    this.video.autoplay = true;
  }

  /** Stream failed mid-way (expired / refused URL): try the next player client, keep the position. */
  private onMediaError() {
    if (!this.now || this.now.loading) return;
    if (this.clientIdx + 1 < yt.playerClientCount) {
      this.clientIdx++;
      this.load(this.now.item, this.now.audioOnly, this.video.currentTime || 0, this.now.height);
    } else { this.now = { ...this.now, error: "Playback failed" }; this.emit(); }
  }

  setQuality(height: number) {
    if (!this.now) return;
    settings.set((s) => ({ ...s }));
    this.load(this.now.item, this.now.audioOnly, this.video.currentTime, height);
  }
  setAudioOnly(audioOnly: boolean) { if (this.now) this.load(this.now.item, audioOnly, this.video.currentTime, this.now.height); }
  setAudioTrack(id: string) { if (this.now) this.load(this.now.item, this.now.audioOnly, this.video.currentTime, this.now.height, id); }
  toggle() {
    if (this.video.paused) { this.userPaused = false; if (this.now?.blocked) { this.now = { ...this.now, blocked: false }; } this.video.play().catch(() => {}); }
    else { this.userPaused = true; this.video.pause(); }
    this.emit();
  }
  /** Starts playback when the stream is ready (autoplay). If the system web view refuses
   *  sound without a click, the big play button stays on screen (one click starts it). */
  private autoStart() {
    if (!this.now || this.userPaused || !this.video.paused || this.video.ended) return;
    if (!this.video.currentSrc && !this.video.src) return;
    this.video.play().then(() => { if (this.now?.blocked) { this.now = { ...this.now, blocked: false }; this.emit(); } }).catch((e: any) => {
      if (e?.name === "NotAllowedError" && this.now) { this.now = { ...this.now, blocked: true }; this.emit(); }
    });
  }
  /** Keep the screen on and the computer awake while a VIDEO plays (not audio-only / music) — owner rule 1.0.4. */
  syncAwake(force = false) {
    const v = this.video;
    const want = !!this.now && !this.now.audioOnly && !this.now.error && !v.paused && !v.ended;
    if (want === this.awake && !force) return;
    this.awake = want;
    if (isTauri) call("keep_awake", { on: want }).catch(() => {});
    const wl = (navigator as any).wakeLock;
    if (want && wl && !this.wakeLock && document.visibilityState === "visible") wl.request("screen").then((l: any) => { this.wakeLock = l; }).catch(() => {});
    if (!want && this.wakeLock) { this.wakeLock.release?.().catch?.(() => {}); this.wakeLock = null; }
  }
  /** Resolution actually on screen (for the Quality menu). */
  playingHeight() { return this.video.videoHeight || 0; }
  seek(t: number) { this.video.currentTime = Math.max(0, t); }
  stop() { this.loadToken++; this.teardown(); this.now = null; this.queue = []; this.index = -1; this.expanded = false; this.syncAwake(); this.emit(); }

  hasNext() { return this.index + 1 < this.queue.length || (!!this.now && settings.value.autoplay && !!this.relatedCache.get(this.now.item.id)?.length); }
  async next() {
    if (!this.now) return;
    if (this.index + 1 < this.queue.length) { this.index++; this.clientIdx = 0; return this.load(this.queue[this.index], this.now.audioOnly); }
    const rel = await this.related(this.now.item);
    const pick = rel.find((v) => !v.isShort && !v.isLive && !library.value.hiddenIds.includes(v.id) && !this.queue.some((q) => q.id === v.id));
    if (pick) { this.queue = [...this.queue, pick]; this.index = this.queue.length - 1; this.clientIdx = 0; return this.load(pick, this.now.audioOnly); }
  }
  previous() {
    if (this.video.currentTime > 5 || this.index <= 0) { this.seek(0); return; }
    this.index--; this.clientIdx = 0; this.load(this.queue[this.index], this.now?.audioOnly ?? false);
  }
  // ---------------------------------------------------------------- 1.0.6: sleep timer
  /** null = off; "end" = pause when this video ends; number = time (ms) at which playback pauses. */
  sleepAt: number | "end" | null = null;
  private sleepTimer: number | null = null;
  /** minutes > 0 = pause after that time, 0 = off, -1 = at the end of the current video. */
  setSleep(minutes: number) {
    if (this.sleepTimer !== null) { clearInterval(this.sleepTimer); this.sleepTimer = null; }
    this.sleepAt = minutes > 0 ? Date.now() + minutes * 60_000 : minutes < 0 ? "end" : null;
    if (typeof this.sleepAt === "number") this.sleepTimer = window.setInterval(() => {
      if (typeof this.sleepAt !== "number") return;
      if (Date.now() >= this.sleepAt) this.sleepNow(); else this.emit();
    }, 1000);
    this.emit();
  }
  /** Time left in ms (number timer only). */
  sleepLeft() { return typeof this.sleepAt === "number" ? Math.max(0, this.sleepAt - Date.now()) : 0; }
  private sleepNow() {
    this.setSleep(0);
    this.userPaused = true; this.video.pause();
    this.syncAwake(true); // screen and computer may sleep again
    this.sleptAt = Date.now(); this.emit();
  }
  /** When the sleep timer last paused playback (for the "Sleep timer paused the video" note). */
  sleptAt = 0;
  private onEnded() {
    if (this.sleepAt === "end") { this.sleepNow(); return; }
    if (this.repeatOne) { this.seek(0); this.video.play().catch(() => {}); return; }
    if (settings.value.autoplay || this.index + 1 < this.queue.length) this.next();
  }
  async related(item: VideoItem): Promise<VideoItem[]> {
    const c = this.relatedCache.get(item.id); if (c) return c;
    try {
      const list = item.isMusic ? (await yt.musicQueue(item.id)).filter((v) => v.id !== item.id) : (await yt.next(item.id)).related;
      this.relatedCache.set(item.id, list); return list;
    } catch { return []; }
  }
  private prefetchRelated(item: VideoItem) { this.related(item).then(() => this.emit()); }

  // Media keys / OS media controls (play, pause, next, previous) where the system web view supports them.
  private setupMediaSession() {
    const ms = (navigator as any).mediaSession; if (!ms) return;
    const h = (a: string, f: () => void) => { try { ms.setActionHandler(a, f); } catch { /* unsupported */ } };
    h("play", () => this.video.play()); h("pause", () => this.video.pause());
    h("nexttrack", () => this.next()); h("previoustrack", () => this.previous());
    h("seekto", (d?: any) => d?.seekTime != null && this.seek(d.seekTime));
  }
  private updateMediaSession() {
    const ms = (navigator as any).mediaSession; if (!ms || !this.now || typeof (window as any).MediaMetadata === "undefined") return;
    ms.metadata = new (window as any).MediaMetadata({ title: this.now.item.title, artist: this.now.item.channel, artwork: [{ src: this.now.item.thumbnail, sizes: "480x360" }] });
  }
}

export const player = new Controller();
// debugging hook (dev preview and diagnostics)
(globalThis as any).__nexaPlayer = player;
