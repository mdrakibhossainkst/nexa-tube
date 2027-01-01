// Playback: one <video> element for the whole app (it moves between the full player and the
// mini player, so playback never restarts). HD playback = our own DASH manifest built from the
// stream's byte-range index (like the Android app) played with dash.js; live = HLS; fallback =
// the progressive (muxed) stream. On desktop all media requests go through the local relay in
// Rust, which adds the client's User-Agent and reads in small ranges (YouTube throttles long
// requests); on a phone browser video.src is the direct https googlevideo URL instead
// (Safari refuses the plain-http loopback relay).
import dashjs from "dashjs";
import Hls from "hls.js";
import * as yt from "./innertube";
import type { StreamFormat, StreamInfo, VideoItem } from "./innertube";
import { call, isPhone, isTauri, pipWindowActive, setPipWindow, streamUrl } from "./bridge";
import { addHistory, library, resumePosition, savePosition, settings } from "./store";
import { afterSplash } from "./splash";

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
export const availableHeights = (info: StreamInfo): number[] => {
  // 2.1.4 phone: HLS plays direct from googlevideo (no relay), so the relay's
  // fixed-height master-playlist filtering cannot apply — Auto/adaptive only,
  // and the Quality menu must not offer fixed heights it cannot honour.
  if (isPhone && info.hlsUrl) return [];
  // 2.1.4 phone without MediaSource and without HLS only the muxed file can
  // play — offer its height, not the adaptive heights that cannot play here.
  if (isPhone && typeof MediaSource === "undefined" && typeof (window as any).ManagedMediaSource === "undefined")
    return [...new Set(info.formats.filter((f) => !f.audioOnly && !f.videoOnly && f.height > 0).map(qh))].sort((a, b) => b - a);
  return info.hlsHeights?.length ? info.hlsHeights :
    [...new Set(info.formats.filter((f) => f.videoOnly && !isAv1(f) && f.height > 0).map(qh))].sort((a, b) => b - a);
};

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
/** 1.0.11 phone: qualities in an HLS master playlist (RESOLUTION=WxH → the smaller side, like "1080p"). */
export function hlsHeightsOf(master: string): number[] {
  const hs = new Set<number>();
  for (const m of master.matchAll(/RESOLUTION=(\d+)x(\d+)/g)) hs.add(Math.min(+m[1], +m[2]));
  return [...hs].filter((h) => h > 0).sort((a, b) => b - a);
}
export function pickHeight(info: StreamInfo, wanted: number): number {
  if (wanted <= 0) return 0;
  const hs = availableHeights(info); const under = hs.filter((h) => h <= wanted);
  return under.length ? under[0] : hs[hs.length - 1] ?? wanted;
}

/** Audio-only to save data: one audio stream, the best at or under ~128 kbps
 *  (the 256 kbps music stream is never pulled in data-saver mode). */
export function dataSaverAudio(pool: StreamFormat[]): StreamFormat[] {
  if (!pool.length) return pool;
  const sorted = [...pool].sort((a, b) => a.bitrate - b.bitrate);
  const under = sorted.filter((f) => f.bitrate <= 140_000);
  return [under.length ? under[under.length - 1] : sorted[0]];
}

async function buildMpd(info: StreamInfo, audioOnly: boolean, maxHeight: number, trackId?: string | null): Promise<string | null> {
  const durMs = Math.max(0, ...info.formats.map((f) => f.approxDurationMs)) || info.lengthSec * 1000;
  if (durMs <= 0) return null;
  const ok = (f: StreamFormat) => !!f.initRange && !!f.indexRange && !!f.codecs;
  let audios = audioPool(info, trackId).filter(ok);
  const m4a = audios.filter((f) => f.mime.startsWith("audio/mp4")); if (m4a.length) audios = m4a;
  // Audio only (data saver on): no video representation at all, and the audio
  // itself is capped — only sound data is downloaded.
  if (audioOnly && settings.value.audioOnly) audios = dataSaverAudio(audios);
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
  /** 2.1.0: name of the playlist the queue came from (the watch page shows the whole queue then). */
  queueTitle: string | null = null;
  index = -1;
  expanded = false;
  pipOn = false;
  repeatOne = false;
  private listeners = new Set<Listener>();
  private dash: dashjs.MediaPlayerClass | null = null;
  private hls: Hls | null = null;
  private mpdUrl: string | null = null;
  private loadToken = 0;
  private clientIdx = 0;
  /** 2.1.4: every failed attempt of the current video ("CLIENT: media error N"),
   *  carried across client retries so the final error lists all clients tried. */
  private attemptErrors: string[] = [];
  private lastMediaErrorSrc = "";
  private relatedCache = new Map<string, VideoItem[]>();
  private relatedInFlight = new Map<string, Promise<VideoItem[]>>();
  /* 2.1.6 stall watchdog: if a stream produces no loadedmetadata/canplay
     within ~10s of attaching, treat it as a media error and advance to the
     next player client (the old code waited on the browser forever). */
  private stallTimer: number | null = null;
  private lastSave = 0;
  /** true once the user paused on purpose (autoplay never overrides that). */
  private userPaused = false;
  /** 2.1.0: the sleep timer fired — a stream that finishes loading afterwards must not
   *  autoplay over it (dash.js / native HLS autoplay bypassed userPaused). Cleared by an
   *  explicit play/toggle/next. */
  private sleepPaused = false;
  private awake = false;
  private wakeLock: any = null;

  private volumeTouched = false;
  applySavedVolume() {
    const v = Math.min(1, Math.max(0, settings.value.volume ?? 1));
    if (this.video.volume !== v) this.video.volume = v;
    if (this.video.muted !== !!settings.value.muted) this.video.muted = !!settings.value.muted;
  }

  constructor() {
    this.video = document.createElement("video");
    this.video.playsInline = true; this.video.preload = "auto"; this.video.className = "nexa-video";
    (this.video as any).disablePictureInPicture = false; // 2.1.3: PiP allowed where the webview supports it
    ["enterpictureinpicture", "leavepictureinpicture", "webkitpresentationmodechanged"].forEach((e) => this.video.addEventListener(e, () => this.emit()));
    this.applySavedVolume(); this.video.playbackRate = settings.value.speed;
    // Owner rule (2026-12-31): the volume the user leaves is the volume
    // next time — every change (slider, arrow keys, mute) is remembered,
    // and the saved level is applied when the app opens and on each play.
    // The player is created before settings load, so re-apply on load.
    settings.subscribe(() => { if (!this.volumeTouched) this.applySavedVolume(); });
    this.video.addEventListener("volumechange", () => {
      this.volumeTouched = true;
      const { volume, muted } = this.video;
      if (settings.value.volume !== volume || settings.value.muted !== muted)
        settings.set((s) => ({ ...s, volume, muted }));
    });
    this.video.addEventListener("ended", () => { if (this.now) savePosition(this.now.item.id, 0); this.onEnded(); });
    // Continue watching: keep the exact spot on pause / tab hidden too, not only on the 5s tick.
    this.video.addEventListener("pause", () => { if (this.now && !this.video.ended && this.video.currentTime > 2) savePosition(this.now.item.id, this.video.currentTime); });
    // web41: a pause from the PiP window (or media keys) is the user pausing —
    // remember it, or canplay after the element moves auto-resumed playback
    // and the seconds/progress kept running while PiP showed paused.
    this.video.addEventListener("pause", () => { if (this.now && !this.now.loading && !this.video.ended) this.userPaused = true; });
    this.video.addEventListener("error", () => this.onMediaError());
    this.video.addEventListener("timeupdate", () => {
      const t = Date.now();
      if (this.now && this.video.currentTime > 2 && t - this.lastSave > 5000) { this.lastSave = t; savePosition(this.now.item.id, this.video.currentTime); }
    });
    ["play", "pause", "waiting", "playing", "loadedmetadata", "durationchange", "volumechange", "ratechange", "resize"].forEach((e) => this.video.addEventListener(e, () => { this.emit(); this.syncAwake(); }));
    // Autoplay (1.0.4): start as soon as the stream can play, unless the user paused on purpose.
    // (Calling play() right after dash.js attaches the stream was cancelled by its own source load —
    // that was why a click on a video only opened it on Windows and Mac.)
    ["loadedmetadata", "canplay"].forEach((e) => this.video.addEventListener(e, () => { this.clearStall(); this.autoStart(); }));
    this.video.addEventListener("playing", () => { this.clearStall(); this.pushNowPlaying(); });
    this.video.addEventListener("pause", () => this.pushNowPlaying());
    this.video.addEventListener("seeked", () => this.pushNowPlaying());
    // Lock-screen / media buttons can arrive through this hook.
    (window as any).__nexaRemote = (cmd: string, arg?: number) => {
      if (cmd === "play") { this.userPaused = false; this.sleepPaused = false; this.video.play().catch(() => {}); }
      else if (cmd === "pause") { this.userPaused = true; this.video.pause(); }
      else if (cmd === "toggle") this.toggle();
      else if (cmd === "next") this.next();
      else if (cmd === "prev") this.previous();
      else if (cmd === "seek" && typeof arg === "number") this.seek(arg);
      else if (cmd === "forward") this.seek(this.video.currentTime + 10);
      else if (cmd === "back") this.seek(Math.max(0, this.video.currentTime - 10));
      this.emit();
    };
    // Background play: leaving the page must not pause playback.
    // Nothing here pauses on visibilitychange.
    document.addEventListener("visibilitychange", () => { this.wakeLock = null; this.syncAwake(true); this.wdReset();
      if (document.visibilityState === "hidden" && this.now && !this.video.ended && this.video.currentTime > 2) savePosition(this.now.item.id, this.video.currentTime); });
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
    if (again) this.load(n!.item, false, at, n!.height, undefined, true);
    else v.currentTime = at + 0.05;
    this.wdReset();
  }

  subscribe(l: Listener) { this.listeners.add(l); return () => { this.listeners.delete(l); }; }
  emit() { this.listeners.forEach((l) => l()); }

  /** Play [item]; [queue] is the list it came from (next/previous). Music items start
   *  audio-only, and so does every video while Audio only (save data) is on. */
  async play(item: VideoItem, queue?: VideoItem[], opts: { audioOnly?: boolean; expand?: boolean; queueTitle?: string | null; startAt?: number } = {}) {
    this.applySavedVolume(); // saved volume level on every play
    if (opts.queueTitle !== undefined) this.queueTitle = opts.queueTitle;
    else if (queue) this.queueTitle = null;
    if (queue) { this.queue = queue.some((v) => v.id === item.id) ? queue : [item, ...queue]; }
    else if (!this.queue.some((v) => v.id === item.id)) this.queue = [item];
    this.index = this.queue.findIndex((v) => v.id === item.id);
    // A video the user clicked always opens BIG (YouTube-like): the small
    // window (mini player or floating PiP) goes away. Only explicit
    // expand:false callers stay small (Shorts, music quick picks, audio-only).
    // Autoplay next/previous does not come through here, so PiP/mini continue.
    this.exitPip();
    this.expanded = opts.expand ?? true;
    this.clientIdx = 0; this.userPaused = false; this.sleepPaused = false;
    // No video (picture or sound) before the cold-start splash has fully finished.
    await afterSplash();
    await this.load(item, opts.audioOnly ?? (settings.value.audioOnly || !!item.isMusic), opts.startAt);
  }

  private teardown() {
    this.dash?.reset(); this.dash = null;
    this.hls?.destroy(); this.hls = null;
    if (this.mpdUrl) { URL.revokeObjectURL(this.mpdUrl); this.mpdUrl = null; }
    this.video.removeAttribute("src"); this.video.load();
  }

  private async load(item: VideoItem, audioOnly: boolean, resumeAt?: number, height?: number, trackId?: string | null, keepErrors = false) {
    // 2.1.6: a fresh load starts at the last client that worked (innertube
    // rotates its list); only media-error retries advance the offset.
    if (!keepErrors) { this.attemptErrors = []; this.lastMediaErrorSrc = ""; this.clientIdx = 0; }
    this.clearStall();
    const token = ++this.loadToken;
    const h = height ?? settings.value.quality;
    this.now = { item, info: null, audioOnly, loading: true, error: null, height: h };
    this.emit();
    this.teardown();
    try {
      const info = await yt.player(item.id, this.clientIdx, this.attemptErrors);
      if (token !== this.loadToken) return;
      const full: VideoItem = { ...item, title: item.title || info.title, channel: item.channel || info.author, channelId: item.channelId ?? info.channelId, durationSec: item.durationSec || info.lengthSec };
      this.now = { item: full, info, audioOnly, loading: true, error: null, height: h };
      // Continue watching: resumeAt undefined = a fresh open, so pick up the saved
      // spot; an explicit number (quality/client retry, "Play from start") is exact.
      const start = resumeAt ?? (full.isMusic || info.isLive ? 0 : resumePosition(full.id, info.lengthSec || full.durationSec));
      addHistory(full, start);
      await this.attach(info, audioOnly, h, start, trackId);
      if (token !== this.loadToken) return;
      this.armStall(token);
      this.video.playbackRate = settings.value.speed;
      this.autoStart();
      this.now = { ...this.now!, loading: false };
      this.updateMediaSession();
      this.emit();
      this.deferRelated(full, token);
    } catch (e: any) {
      if (token !== this.loadToken) return;
      // 2.1.4: an attach failure (e.g. "No playable stream") after earlier
      // clients already failed at the media element must list those too.
      // (yt.player's own StreamError already carries them via priorErrors.)
      const msg = e?.message ?? "Error";
      const full = this.attemptErrors.length && !msg.includes(this.attemptErrors[0])
        ? `${msg} (${[...this.attemptErrors, this.now?.info ? `${this.now.info.client}: ${msg}` : msg].join("; ")})` : msg;
      this.now = { item, info: null, audioOnly, loading: false, error: full, height: h };
      this.emit();
    }
  }

  private async attach(info: StreamInfo, audioOnly: boolean, height: number, start: number, trackId?: string | null) {
    if (info.isLive && info.hlsUrl) {
      // 2.1.4 phone: direct https HLS, no local relay (see the HLS branch below).
      if (isPhone && this.video.canPlayType("application/vnd.apple.mpegurl")) {
        this.video.src = info.hlsUrl;
        if (this.now) this.now = { ...this.now, height: 0 }; // adaptive only on phone
        this.video.autoplay = !this.sleepPaused;
        return;
      }
      // Audio only on a live stream: the relay keeps only the lowest variant
      // (&h=144), so almost no video data is downloaded; artwork covers it.
      const src = (await streamUrl(info.hlsUrl, info.userAgent)) + (audioOnly ? "&h=144" : "");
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
    // 1.0.11 phone: YouTube's own HLS stream played by the system player (all qualities incl. above 1080p,
    // works where there is no MediaSource for dash.js).
    // 2.1.4 phone: video.src is the DIRECT https googlevideo HLS URL, bypassing
    // the http://127.0.0.1 relay. On the owner's phone the first three clients
    // (IOS_PRODUCER/VISIONOS HLS, ANDROID_VR muxed) all returned streams but the
    // media element errored on each relay URL, while the same URLs fetch fine
    // directly with an AVPlayer UA (not UA-bound) — AVPlayer/WKWebView refuses
    // the plain-http loopback relay (ATS/mixed content). Desktop keeps the relay.
    // Trade-off: the relay's fixed-height (&h=) master filtering cannot apply
    // direct, so phone HLS is Auto/adaptive and the Quality menu offers Auto
    // only (availableHeights); height is reset to 0 so the label stays honest.
    if (isPhone && !audioOnly && info.hlsUrl && this.video.canPlayType("application/vnd.apple.mpegurl")) {
      this.video.src = info.hlsUrl;
      if (this.now) this.now = { ...this.now, height: 0 };
      if (start > 0) { const s = start; const f = () => { this.video.currentTime = s; this.video.removeEventListener("loadedmetadata", f); }; this.video.addEventListener("loadedmetadata", f); }
      this.video.autoplay = !this.sleepPaused;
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
          abr: { autoSwitchBitrate: { video: height <= 0, audio: false }, initialBitrate: { video: height <= 0 ? 1000 : -1, audio: -1 } /* 2.1.6: Auto starts at 1000kbps so the first frame comes sooner; ABR steps up from there. Fixed quality unchanged. */, limitBitrateByPortal: false },
          retryAttempts: { MediaSegment: 4, InitializationSegment: 4, IndexSegment: 4 },
        },
      } as any);
      p.on(dashjs.MediaPlayer.events.ERROR, (e: any) => { if (e?.error?.code !== 25 /* download errors are retried */) this.onMediaError(); });
      p.initialize(this.video, mpd, !this.sleepPaused, start);
      this.dash = p;
      return;
    }
    // progressive fallback (muxed 360p) or audio-only file
    const f = audioOnly
      ? (settings.value.audioOnly ? dataSaverAudio(audioPool(info, trackId))[0] ?? null : bestAudio(info, false, trackId))
      : info.formats.filter((x) => !x.audioOnly && !x.videoOnly).sort((a, b) => b.height - a.height)[0];
    if (!f) throw new Error("No playable stream");
    // 2.1.4 phone: muxed/audio file direct over https too (same relay refusal);
    // desktop keeps the relay (UA + small-range reads).
    this.video.src = isPhone ? f.url : await streamUrl(f.url, info.userAgent);
    if (isPhone && this.now) this.now = { ...this.now, height: 0 };
    if (start > 0) this.video.currentTime = start;
    this.video.autoplay = !this.sleepPaused;
  }

  private clearStall() { if (this.stallTimer !== null) { clearTimeout(this.stallTimer); this.stallTimer = null; } }
  private armStall(token: number) {
    this.clearStall();
    if (this.video.readyState >= 2) return; // metadata already in
    this.stallTimer = window.setTimeout(() => {
      this.stallTimer = null;
      if (token !== this.loadToken || !this.now || this.now.error) return;
      if (this.video.readyState >= 2 || !this.video.paused) return;
      console.warn("[NexaTube] stall watchdog: no metadata in 10s, next client");
      this.attemptErrors.push(`${this.now.info?.client ?? `client ${this.clientIdx}`}: stall (no metadata in 10s)`);
      this.advanceClient();
    }, 10_000);
  }
  /** Move to the next player client after a media failure, keeping position. */
  private advanceClient() {
    if (!this.now) return;
    if (this.clientIdx + 1 < yt.playerClientCount) {
      this.clientIdx++;
      this.load(this.now.item, this.now.audioOnly, this.video.currentTime || 0, this.now.height, undefined, true);
    } else {
      this.now = { ...this.now, loading: false, error: `Playback failed (${this.attemptErrors.join("; ")})` };
      this.emit();
    }
  }

  /** Stream failed mid-way (expired / refused URL): try the next player client, keep the position.
   *  2.1.4: record "CLIENT: media error CODE" for every attempt; the final error
   *  lists all clients tried (media failures included), so one screenshot shows
   *  the whole chain instead of only the last slice's "No direct streams". */
  private onMediaError() {
    if (!this.now || this.now.loading) return;
    const src = `${this.clientIdx}|${this.video.currentSrc || this.video.src}`; // per-client: identical URL from next client must still advance
    if (src && src === this.lastMediaErrorSrc) return; // same failure reported twice
    this.lastMediaErrorSrc = src;
    const code = this.video.error?.code;
    const name = code === 1 ? "ABORTED" : code === 2 ? "NETWORK" : code === 3 ? "DECODE" : code === 4 ? "SRC_NOT_SUPPORTED" : "unknown";
    this.clearStall();
    this.attemptErrors.push(`${this.now.info?.client ?? `client ${this.clientIdx}`}: media error ${code ?? "?"} (${name})`);
    this.advanceClient();
  }

  setQuality(height: number) {
    if (!this.now) return;
    settings.set((s) => ({ ...s }));
    this.load(this.now.item, this.now.audioOnly, this.video.currentTime, height);
  }
  /** Player toggle: the choice is remembered — Audio only (save data) stays on
   *  for the next videos too, until it is turned off again. */
  setAudioOnly(audioOnly: boolean) { this.setAudioOnlySetting(audioOnly); }
  /** Settings switch: remembered, and applied to the playing video at once
   *  (a music track is never forced back to video by turning the setting off). */
  setAudioOnlySetting(audioOnly: boolean) {
    settings.set((s) => ({ ...s, audioOnly }));
    if (this.now && this.now.audioOnly !== audioOnly && (audioOnly || !this.now.item.isMusic))
      this.load(this.now.item, audioOnly, this.video.currentTime, this.now.height);
    else this.emit();
  }
  setAudioTrack(id: string) { if (this.now) this.load(this.now.item, this.now.audioOnly, this.video.currentTime, this.now.height, id); }
  toggle() {
    if (this.video.paused) { this.userPaused = false; this.sleepPaused = false; if (this.now?.blocked) { this.now = { ...this.now, blocked: false }; } this.video.play().catch(() => {}); }
    else { this.userPaused = true; this.video.pause(); }
    this.emit();
  }
  /** Starts playback when the stream is ready (autoplay). If the system web view refuses
   *  sound without a click, the big play button stays on screen (one click starts it). */
  private autoStart() {
    if (!this.now || this.userPaused || this.sleepPaused || !this.video.paused || this.video.ended) return;
    if (!this.video.currentSrc && !this.video.src) return;
    this.video.play().then(() => { if (this.sleepPaused) { this.video.pause(); return; } if (this.now?.blocked) { this.now = { ...this.now, blocked: false }; this.emit(); } }).catch((e: any) => {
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
  // ---------------------------------------------------------------- 2.1.3: Picture-in-Picture
  /** True when this webview can put the video in a floating PiP window (button hides otherwise).
   *  Desktop: video.requestPictureInPicture (WebView2/Chromium) or Document PiP; macOS WKWebView
   *  and phone: webkitSetPresentationMode. Some desktop webviews support none of these. */
  pipSupported(): boolean {
    if (isTauri) return true; // desktop app: native always-on-top PiP window (3.0.6)
    const v: any = this.video;
    return !!((document as any).pictureInPictureEnabled && typeof v.requestPictureInPicture === "function")
      || (typeof v.webkitSetPresentationMode === "function" && (typeof v.webkitSupportsPresentationMode !== "function" || v.webkitSupportsPresentationMode("picture-in-picture")))
      || typeof (window as any).documentPictureInPicture?.requestWindow === "function";
  }
  pipActive(): boolean {
    const v: any = this.video;
    return pipWindowActive() || !!(document as any).pictureInPictureElement || v.webkitPresentationMode === "picture-in-picture" || !!this.docPipWin;
  }
  private docPipWin: any = null;
  private docPipExpand = false;
  /** Leaves the floating PiP window (the video comes back into the app). */
  exitPip() {
    const v: any = this.video;
    if (pipWindowActive()) { void setPipWindow(false).then(() => this.emit()); return; }
    try {
      if ((document as any).pictureInPictureElement) void (document as any).exitPictureInPicture().catch(() => {});
      else if (v.webkitPresentationMode === "picture-in-picture") v.webkitSetPresentationMode("inline");
      else if (this.docPipWin) { this.docPipExpand = true; this.docPipWin.close(); }
    } catch { /* already inline */ }
  }
  async togglePip(): Promise<boolean> {
    const v: any = this.video;
    // Desktop app first: its webviews have no reliable video PiP, so the app
    // window itself shrinks into the floating PiP window (web keeps browser PiP).
    if (isTauri) {
      const ok = await setPipWindow(!pipWindowActive());
      this.pipOn = pipWindowActive();
      this.emit();
      return ok;
    }
    try {
      if (this.docPipWin) { this.docPipExpand = true; this.docPipWin.close(); return true; }
      if ((document as any).pictureInPictureElement) { await (document as any).exitPictureInPicture(); return true; }
      if (v.webkitPresentationMode === "picture-in-picture") { v.webkitSetPresentationMode("inline"); return true; }
      // web41 (owner): Document PiP first where the browser has it (desktop
      // Chrome) — it carries OUR controls, so the X button really closes
      // (stops) instead of expanding, pause really freezes the seconds and
      // progress, and the expand button brings the big player back. The
      // native video PiP cannot tell its X from its back-to-tab button.
      const dpip = (window as any).documentPictureInPicture;
      if (typeof dpip?.requestWindow === "function") {
        const home = v.parentElement as HTMLElement | null;
        const win = await dpip.requestWindow({ width: 480, height: 270 });
        this.docPipWin = win; this.docPipExpand = false; this.pipOn = true; 
        const d = win.document;
        d.body.style.cssText = "margin:0;background:#000;overflow:hidden;font-family:system-ui,sans-serif";
        const wrap = d.createElement("div");
        wrap.style.cssText = "position:relative;width:100vw;height:100vh;background:#000";
        v.style.cssText = "width:100%;height:100%;object-fit:contain;background:#000";
        wrap.appendChild(v);
        const bar = d.createElement("div");
        bar.style.cssText = "position:absolute;left:0;right:0;bottom:0;padding:6px 10px 8px;background:linear-gradient(transparent,rgba(0,0,0,.75));color:#fff";
        const line = d.createElement("div");
        line.style.cssText = "height:4px;background:rgba(255,255,255,.35);border-radius:2px;cursor:pointer;margin-bottom:6px";
        const fill = d.createElement("div");
        fill.style.cssText = "height:100%;width:0;background:#f03;border-radius:2px";
        line.appendChild(fill);
        const row = d.createElement("div");
        row.style.cssText = "display:flex;align-items:center;gap:10px";
        const btn = (label: string, title: string) => { const b = d.createElement("button"); b.textContent = label; b.title = title;
          b.style.cssText = "background:rgba(0,0,0,.55);color:#fff;border:0;border-radius:50%;width:34px;height:34px;font-size:15px;cursor:pointer;flex:none"; return b; };
        const playBtn = btn("❚❚", "Pause");
        const time = d.createElement("span"); time.style.cssText = "font-size:12px;flex:1";
        const expandBtn = btn("⛶", "Back to tab");
        row.append(playBtn, time, expandBtn);
        bar.append(line, row);
        const closeBtn = btn("✕", "Close");
        closeBtn.style.cssText += ";position:absolute;top:8px;right:8px";
        wrap.append(bar, closeBtn);
        d.body.appendChild(wrap);
        const fmt = (t: number) => { t = Math.max(0, Math.floor(t || 0)); const h = Math.floor(t / 3600), m = Math.floor(t % 3600 / 60), sec = t % 60;
          return (h ? h + ":" + String(m).padStart(2, "0") : m) + ":" + String(sec).padStart(2, "0"); };
        const paint = () => { const dur = isFinite(v.duration) ? v.duration : 0;
          fill.style.width = (dur ? Math.min(100, v.currentTime / dur * 100) : 0) + "%";
          time.textContent = fmt(v.currentTime) + " / " + fmt(dur);
          playBtn.textContent = v.paused ? "▶" : "❚❚"; playBtn.title = v.paused ? "Play" : "Pause"; };
        paint();
        const iv = win.setInterval(paint, 250);
        playBtn.onclick = (e: any) => { e.stopPropagation(); this.toggle(); paint(); };
        expandBtn.onclick = (e: any) => { e.stopPropagation(); this.docPipExpand = true; win.close(); };
        closeBtn.onclick = (e: any) => { e.stopPropagation(); this.docPipExpand = false; win.close(); };
        line.onclick = (e: any) => { const r = line.getBoundingClientRect(); const dur = isFinite(v.duration) ? v.duration : 0;
          if (dur) this.seek(dur * Math.min(1, Math.max(0, (e.clientX - r.left) / r.width))); paint(); };
        v.onclick = () => { this.toggle(); paint(); };
        win.addEventListener("pagehide", () => {
          win.clearInterval(iv);
          const expand = this.docPipExpand; this.docPipExpand = false;
          this.docPipWin = null; this.pipOn = false;
          v.style.cssText = ""; v.onclick = null;
          (home?.isConnected ? home : document.getElementById("video-park"))?.appendChild(v);
          // X (ours or the window's own) closes for good; only expand/back
          // brings the big player back.
          if (expand) { if (expand) this.expanded = true; this.emit(); }
          else this.stop();
        });
        this.emit(); return true;
      }
      if ((document as any).pictureInPictureEnabled && typeof v.requestPictureInPicture === "function") { await v.requestPictureInPicture(); return true; }
      if (typeof v.webkitSetPresentationMode === "function"
          && (typeof v.webkitSupportsPresentationMode !== "function" || v.webkitSupportsPresentationMode("picture-in-picture"))) {
        v.webkitSetPresentationMode("picture-in-picture"); return true;
      }
    } catch (e) { console.warn("[NexaTube] Picture-in-Picture failed:", e); }
    return false;
  }
  stop() { this.exitPip(); if (this.now && !this.video.ended && this.video.currentTime > 2) savePosition(this.now.item.id, this.video.currentTime); this.loadToken++; this.teardown(); this.now = null; this.queue = []; this.queueTitle = null; this.index = -1; this.expanded = false; this.syncAwake(); this.emit(); }

  hasNext() { return this.index + 1 < this.queue.length || (!!this.now && settings.value.autoplay && !!this.relatedCache.get(this.now.item.id)?.length); }
  async next() {
    if (!this.now) return;
    this.sleepPaused = false; this.userPaused = false;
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
    this.userPaused = true; this.sleepPaused = true; this.video.pause();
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
    // 2.1.6: one shared promise — the watch page and autoplay no longer ask twice.
    let p = this.relatedInFlight.get(item.id);
    if (!p) {
      p = (async () => {
        try {
          const list = item.isMusic ? (await yt.musicQueue(item.id)).filter((v) => v.id !== item.id) : (await yt.next(item.id)).related;
          this.relatedCache.set(item.id, list); return list;
        } catch { return []; } finally { this.relatedInFlight.delete(item.id); }
      })();
      this.relatedInFlight.set(item.id, p);
    }
    return p;
  }
  /* 2.1.6: extras/related wait until the video is actually playing (+2s), so
     they never compete with the stream for bandwidth/CPU at startup. A 12s
     fallback still fills Up next if playback never starts. */
  private deferRelated(item: VideoItem, token: number) {
    let done = false;
    const go = () => { if (done || token !== this.loadToken) return; done = true; cleanup(); this.related(item).then(() => this.emit()); };
    const onPlaying = () => { window.setTimeout(go, 2000); };
    const fallback = window.setTimeout(go, 12_000);
    const cleanup = () => { clearTimeout(fallback); this.video.removeEventListener("playing", onPlaying); };
    if (!this.video.paused && this.video.readyState >= 3) onPlaying();
    else this.video.addEventListener("playing", onPlaying);
  }

  // Media keys / OS media controls (play, pause, next, previous) where the system web view supports them.
  private setupMediaSession() {
    const ms = (navigator as any).mediaSession; if (!ms) return;
    const h = (a: string, f: () => void) => { try { ms.setActionHandler(a, f); } catch { /* unsupported */ } };
    h("play", () => { this.sleepPaused = false; this.userPaused = false; this.video.play().catch(() => {}); }); h("pause", () => this.video.pause());
    h("nexttrack", () => this.next()); h("previoustrack", () => this.previous());
    h("seekto", (d?: any) => d?.seekTime != null && this.seek(d.seekTime));
    h("seekforward", () => this.seek(this.video.currentTime + 10));
    h("seekbackward", () => this.seek(Math.max(0, this.video.currentTime - 10)));
  }
  private updateMediaSession() {
    const ms = (navigator as any).mediaSession;
    if (ms && this.now && typeof (window as any).MediaMetadata !== "undefined") {
      ms.metadata = new (window as any).MediaMetadata({ title: this.now.item.title, artist: this.now.item.channel, artwork: [{ src: this.now.item.thumbnail, sizes: "480x360" }] });
      try { ms.setPositionState?.({ duration: this.video.duration || this.now.item.durationSec || 0, playbackRate: this.video.playbackRate, position: Math.min(this.video.currentTime || 0, this.video.duration || 0) }); } catch { /* older webview */ }
    }
    this.pushNowPlaying();
  }
  /** Now-playing info for the lock screen (title/artist/duration/elapsed/rate). */
  private pushNowPlaying() {
    if (!isPhone || !this.now) return;
    call("now_playing", {
      title: this.now.item.title, artist: this.now.item.channel,
      duration: this.video.duration || this.now.item.durationSec || 0,
      elapsed: this.video.currentTime || 0,
      rate: this.video.paused ? 0 : this.video.playbackRate,
    }).catch(() => {});
  }
}

export const player = new Controller();
// debugging hook (dev preview and diagnostics)
(globalThis as any).__nexaPlayer = player;
