// Watch page (YouTube-website layout: big player + details on the left, "Up next" on the right)
// and the floating mini player. Both host the SAME <video> element (player.video), so moving
// between them never interrupts playback (background play while browsing).
//
// 1.0.4 (owner's Mac + Windows test): the player controls are drawn by us on top of the video
// and shown by JavaScript on mouse movement (not only by a CSS :hover, which the system web
// views did not apply over the video layer). Every option lives inside the player itself — the
// settings panel opens INSIDE the video, so it also works in full screen.
import { useEffect, useMemo, useRef, useState } from "react";
import { Icon } from "./Icon";
import { ErrorBox, VideoRow, openDownload, playlistPicker, toast } from "./common";
import { player, availableHeights, audioTracks } from "../lib/player";
import { formatDuration } from "../lib/innertube";
import type { CaptionTrack, Cue, VideoItem, WatchExtras } from "../lib/innertube";
import { subtitleLangName, translateLines } from "../lib/translate";
import * as yt from "../lib/innertube";
import { tr, num } from "../lib/i18n";
import { hideVideo, isFavorite, isSubscribed, isWatchLater, settings, toggleFavorite, toggleSubscribe, toggleWatchLater, useStore } from "../lib/store";
import { nav } from "../lib/nav";
import { isPhone } from "../lib/bridge";
import { Comments } from "./Comments";
import { shareVideo, appIntentUrl, isAndroid } from "../lib/watchurl";

// web41: same chapter parser as desktop software (Bengali digits, title
// before or after the time, no forced 0:00 first line) — the old web parser
// missed chapters the software showed.
export interface Chapter { start: number; title: string }

const BN_DIGITS = "০১২৩৪৫৬৭৮৯";
const toAsciiDigits = (s: string) => s.replace(/[০-৯]/g, (d) => String(BN_DIGITS.indexOf(d)));

/** One timestamp token: m:ss or h:mm:ss (minutes may be one digit, seconds always two). */
const TS = /(?<![\d:])(?:(\d{1,2}):)?([0-5]?\d):([0-5]\d)(?![\d:])/g;

const cleanTitle = (s: string) => s
  .replace(/^[\s\-–—:|·•()[\]{}<>#*]+/, "")
  .replace(/[\s\-–—:|·•()[\]{}<>]+$/, "")
  .replace(/\s+/g, " ")
  .trim();

interface Hit { start: number; title: string }

/** Every timestamp on one description line, with the title written beside it. */
function lineHits(line: string): Hit[] {
  const norm = toAsciiDigits(line);
  const matches = [...norm.matchAll(TS)];
  if (!matches.length) return [];
  const hits: Hit[] = [];
  matches.forEach((m, i) => {
    const start = (m[1] ? +m[1] * 3600 : 0) + +m[2] * 60 + +m[3];
    const after = norm.slice(m.index! + m[0].length, i + 1 < matches.length ? matches[i + 1].index! : undefined);
    // Title after the timestamp is the norm; a lone timestamp may carry its title before it.
    let title = cleanTitle(after);
    if (!title && matches.length === 1) title = cleanTitle(norm.slice(0, m.index!));
    if (!title && i === 0) title = cleanTitle(norm.slice(0, m.index!));
    if (title) hits.push({ start, title });
  });
  return hits;
}

/**
 * Chapters of a video, or [] when the description has none.
 * Chapter-like means (like YouTube): at least three, in order, each kept chapter
 * at least 10 seconds after the previous, all inside the video. A stray list of
 * timestamps that is not in order is not chapters and shows nothing.
 */
export function parseChapters(description: string, durationSec = 0): Chapter[] {
  if (!description) return [];
  const hits: Hit[] = [];
  for (const line of description.split(/\r?\n/)) hits.push(...lineHits(line));
  // Not in order = not a chapter list (random timestamps in the text).
  for (let i = 1; i < hits.length; i++) if (hits[i].start < hits[i - 1].start) return [];
  const out: Chapter[] = [];
  for (const h of hits) {
    if (durationSec > 0 && h.start >= durationSec) continue;
    // Same chapter listed twice, or one starting <10 s after the last kept
    // chapter (YouTube's minimum chapter length): keep the first, skip it.
    if (out.length && h.start - out[out.length - 1].start < 10) continue;
    out.push(h);
    if (out.length >= 200) break;
  }
  return out.length < 3 ? [] : out;
}

/** Index of the chapter playing at time t (-1 before the first chapter). */
export function currentChapter(chapters: Chapter[], t: number): number {
  let idx = -1;
  for (let i = 0; i < chapters.length && chapters[i].start <= t; i++) idx = i;
  return idx;
}

function Chapters({ description, durationSec }: { description: string; durationSec: number }) {
  const chapters = useMemo(() => parseChapters(description, durationSec), [description, durationSec]);
  const [open, setOpen] = useState(false);
  const [now, setNow] = useState(0);
  useEffect(() => {
    const v = player.video;
    const u = () => setNow(v.currentTime || 0);
    u(); v.addEventListener("timeupdate", u); v.addEventListener("seeked", u);
    const iv = window.setInterval(u, 1000); // a stalled stream may not fire timeupdate after a chapter tap
    return () => { window.clearInterval(iv); v.removeEventListener("timeupdate", u); v.removeEventListener("seeked", u); };
  }, []);
  if (!chapters.length) return null;
  let active = Math.max(0, currentChapter(chapters, now));
  const go = (c: Chapter) => { setNow(c.start); player.seek(c.start); if (player.video.paused) player.toggle(); };
  return (
    <section className="chapters" aria-label={tr("অধ্যায়", "Chapters")}>
      <button className="ch-head" data-testid="chapters-toggle" aria-expanded={open} onClick={() => setOpen(!open)}>
        <Icon name="chapters" size={22} />
        <span className="grow"><b>{tr("অধ্যায়", "Chapters")}</b> · {chapters[active].title}</span>
        <span className="ch-count">{num(active + 1)} / {num(chapters.length)}</span>
        <Icon name={open ? "up" : "down"} size={20} />
      </button>
      {open && <div className="ch-list">
        {chapters.map((c, i) => (
          <button key={c.start + c.title} data-testid="chapter-row" className={`ch-row${i === active ? " on" : ""}`} onClick={() => go(c)}>
            <span className="ch-time">{num(yt.formatDuration(c.start))}</span>
            <span className="grow">{c.title}</span>
            {i === active && <Icon name="play" size={18} />}
          </button>
        ))}
      </div>}
    </section>
  );
}


// 3.0.3-web: description links / hashtags / mentions / timestamps highlighted and tappable.
function DescText({ text }: { text: string }) {
  const parts = text.split(/(https?:\/\/[^\s]+|www\.[^\s]+|#[^\s#]+|@[^\s@]+|\b\d{1,2}:\d{2}(?::\d{2})?\b)/g);
  const open = (tok: string) => (e: React.MouseEvent) => {
    e.stopPropagation();
    if (/^\d{1,2}:\d{2}/.test(tok)) { const a = tok.split(":").map(Number); player.seek(a.length === 3 ? a[0]*3600+a[1]*60+a[2] : a[0]*60+a[1]); return; }
    if (tok.startsWith("#") || tok.startsWith("@")) { player.expanded = false; player.emit(); nav.go({ name: "search", q: tok }); return; }
    const url = tok.startsWith("www.") ? "https://" + tok : tok;
    const vid = url.match(/(?:youtube\.com\/(?:watch\?[^\s]*v=|shorts\/|live\/|embed\/)|youtu\.be\/)([\w-]{11})/)?.[1];
    const pl = url.match(/[?&]list=([\w-]+)/)?.[1];
    const ch = url.match(/youtube\.com\/channel\/(UC[\w-]+)/)?.[1];
    if (vid) { const t = url.match(/[?&](?:t|start)=([0-9hms]+)/)?.[1]; player.play({ id: vid, title: "", channel: "", thumbnail: `https://i.ytimg.com/vi/${vid}/hqdefault.jpg`, durationSec: 0 }); if (t) setTimeout(() => { const m = t.match(/(?:(\d+)h)?(?:(\d+)m)?(\d+)?s?/); if (m) player.seek(+(m[1]||0)*3600 + +(m[2]||0)*60 + +(m[3]||0)); }, 1500); }
    else if (pl) { player.expanded = false; player.emit(); nav.go({ name: "playlist", id: pl }); }
    else if (ch) { player.expanded = false; player.emit(); nav.go({ name: "channel", id: ch, title: "" }); }
    else window.open(url, "_blank", "noopener");
  };
  return <div className="desc-text selectable">{parts.map((tok, i) =>
    /^(https?:\/\/|www\.|#|@|\d{1,2}:\d{2})/.test(tok)
      ? <a key={i} className="desc-link" href="#" onClick={(e) => { e.preventDefault(); open(tok)(e); }}>{tok}</a>
      : <span key={i}>{tok}</span>)}</div>;
}

export function usePlayer() {
  const [, f] = useState(0);
  useEffect(() => player.subscribe(() => f((n) => n + 1)), []);
  return player;
}

/** Theater mode (wide player) — remembered for the session, like YouTube's "t". */
export const view = { theater: false, subs: new Set<() => void>(), set(t: boolean) { this.theater = t; this.subs.forEach((f) => f()); },
  /** 1.0.11 phone: full screen drawn by the app itself (phone has no element full screen) — edge to edge */
  fs: false,
  setFs(on: boolean) { this.fs = on; document.documentElement.classList.toggle("pfs", on); try { if (on) (screen.orientation as any)?.lock?.("landscape").catch(() => {}); else (screen.orientation as any)?.unlock?.(); } catch { /* not on phone */ } this.subs.forEach((f) => f()); },
  /** 2.1.3 phone: vertical (portrait) full screen — drag down from the title area
   *  below the video, like the official YouTube app; drag up on the video exits. */
  vfs: false,
  setVfs(on: boolean) { this.vfs = on; document.documentElement.classList.toggle("vfs", on); this.subs.forEach((f) => f()); } };
function useView() { const [, f] = useState(0); useEffect(() => { const s = () => f((n) => n + 1); view.subs.add(s); return () => { view.subs.delete(s); }; }, []); return view; }

function useTime() {
  const [, f] = useState(0);
  useEffect(() => {
    const v = player.video; const u = () => f((n) => n + 1);
    v.addEventListener("timeupdate", u); v.addEventListener("progress", u);
    return () => { v.removeEventListener("timeupdate", u); v.removeEventListener("progress", u); };
  }, []);
  const v = player.video;
  const dur = isFinite(v.duration) && v.duration > 0 ? v.duration : player.now?.info?.lengthSec ?? 0;
  let buf = 0; for (let i = 0; i < v.buffered.length; i++) if (v.buffered.start(i) <= v.currentTime + 1) buf = Math.max(buf, v.buffered.end(i));
  return { t: v.currentTime, dur, buf };
}

/** Puts player.video inside this element while mounted. */
function VideoHost() {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = ref.current; if (el) el.appendChild(player.video);
    // park the element (still in the document, keeps playing) when this host goes away
    return () => { document.getElementById("video-park")?.appendChild(player.video); };
  }, []);
  return <div ref={ref} className="vhost" />;
}

const stageEl = () => document.querySelector(".watch .stage") as HTMLElement | null;
const isSafarphone = /phone|iPod/i.test(navigator.userAgent); // Safari on a phone has no element fullscreen
async function toggleFs() {
  // Web/mobile: real fullscreen first, then lock to landscape — orientation lock
  // only works inside fullscreen on Android, so the old drawn portrait fullscreen
  // never turned. Safari on a phone has no element fullscreen: keep the drawn one.
  if (document.fullscreenElement) {
    try { (screen.orientation as any)?.unlock?.(); } catch { /* ignore */ }
    document.exitFullscreen().catch(() => {});
    return;
  }
  if (view.fs) { view.setFs(false); return; }
  const stage = stageEl();
  if (stage?.requestFullscreen && !isSafarphone) {
    try {
      await stage.requestFullscreen({ navigationUI: "hide" } as any);
      try { await (screen.orientation as any)?.lock?.("landscape"); } catch { /* desktop / unsupported */ }
      return;
    } catch { /* fall through to the drawn fullscreen */ }
  }
  view.setFs(true);
}
function minimise() { if (isPhone && view.fs) view.setFs(false); if (isPhone && view.vfs) view.setVfs(false); if (document.fullscreenElement) document.exitFullscreen().catch(() => {}); player.expanded = false; player.emit(); }

/** 1.0.11 phone full-screen zoom levels (like the Android app): 0 = Original (fit), 1 = Zoomed to fill, then steps. */
const ZOOM = [1, 1, 1.25, 1.5, 1.75, 2, 2.5, 3];
const SPEEDS = [0.25, 0.5, 0.75, 1, 1.25, 1.5, 1.75, 2];
type Panel = null | "main" | "quality" | "speed" | "audio" | "sleep" | "captions" | "zoom";

/** 2.1.3 subtitles: caption tracks of the current video, cues fetched as timedtext json3,
 *  optionally translated cue-by-cue into the Settings target language (any source language). */
const cueCache = new Map<string, Cue[]>();
const trackKey = (t: CaptionTrack) => t.vssId ?? t.url;
const langBase = (c: string) => (c || "").toLowerCase().split("-")[0];
function useCaptions() {
  const p = usePlayer(); const s = useStore(settings);
  const info = p.now?.info; const itemId = p.now?.item.id;
  const tracks = info?.captions ?? [];
  const target = s.subtitleLang || "bn";
  const [sel, setSel] = useState<string | null>(null);
  const [translated, setTranslated] = useState(true);
  const [cues, setCues] = useState<Cue[]>([]);
  const [lines, setLines] = useState<string[]>([]);
  const [loading, setLoading] = useState(false);
  useEffect(() => { setSel(null); setCues([]); setLines([]); }, [itemId]);
  const def = tracks.find((t) => langBase(t.languageCode) === langBase(target) && !t.auto)
    ?? tracks.find((t) => langBase(t.languageCode) === langBase(target))
    ?? tracks.find((t) => !t.auto) ?? tracks[0] ?? null;
  const track = tracks.find((t) => trackKey(t) === sel) ?? def;
  const on = !!s.captionsOn && !!track;
  const needTranslate = !!track && langBase(track.languageCode) !== langBase(target);
  useEffect(() => {
    if (!on || !track) { setCues([]); setLines([]); return; }
    let dead = false; setLoading(true);
    const cached = cueCache.get(track.url);
    (cached ? Promise.resolve(cached) : yt.fetchCaptions(track).then((c) => { cueCache.set(track.url, c); return c; }))
      .then(async (c) => {
        if (dead) return;
        setCues(c); setLines(c.map((x) => x.text)); setLoading(false);
        if (translated && needTranslate && c.length) {
          // 2.1.6: translation waits until the video is playing (+2s) so it
          // never competes with stream startup; original cues show meanwhile.
          await new Promise<void>((resolve) => {
            const v = player.video;
            if (!v.paused && v.readyState >= 3) { setTimeout(resolve, 2000); return; }
            const on = () => { v.removeEventListener("playing", on); setTimeout(resolve, 2000); };
            v.addEventListener("playing", on);
            setTimeout(() => { v.removeEventListener("playing", on); resolve(); }, 12_000);
          });
          if (dead) return;
          await translateLines(c.map((x) => x.text), target, track.languageCode || "auto",
            (done) => { if (!dead) setLines(done); });
        }
      })
      .catch((e) => { if (!dead) { setLoading(false); toast(tr("সাবটাইটেল আনা যায়নি", "Subtitles could not be loaded")); console.warn("[NexaTube] captions:", e); } });
    return () => { dead = true; };
  }, [on, track?.url, translated, target]);
  const textAt = (t: number): string | null => {
    if (!on || !cues.length) return null;
    let lo = 0, hi = cues.length - 1, idx = -1;
    while (lo <= hi) { const mid = (lo + hi) >> 1; if (cues[mid].start <= t) { idx = mid; lo = mid + 1; } else hi = mid - 1; }
    return idx >= 0 && t <= cues[idx].end ? (lines[idx] ?? cues[idx].text) : null;
  };
  return {
    tracks, track, on, translated, needTranslate, target, loading, textAt,
    select: (t: CaptionTrack) => { setSel(trackKey(t)); settings.set((x) => ({ ...x, captionsOn: true })); },
    setTranslated,
    toggle: () => {
      if (!tracks.length) { toast(tr("এই ভিডিওতে সাবটাইটেল নেই", "This video has no subtitles")); return; }
      settings.set((x) => ({ ...x, captionsOn: !x.captionsOn }));
    },
    off: () => settings.set((x) => ({ ...x, captionsOn: false })),
  };
}
type Cc = ReturnType<typeof useCaptions>;
const SLEEP = [0, 5, 10, 15, 30, 45, 60, 90, -1];
const mmss = (ms: number) => { const s = Math.ceil(ms / 1000); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`; };
export const sleepLabel = (p: { sleepAt: number | "end" | null; sleepLeft: () => number }) => p.sleepAt === "end" ? tr("ভিডিও শেষে", "End of video") : p.sleepAt ? num(mmss(p.sleepLeft())) : tr("বন্ধ", "Off");

/** Settings panel inside the video (gear button): quality, speed, audio language, audio only, repeat, autoplay. */
function SettingsPanel({ panel, setPanel, cc, zoom, setZoom }: { panel: Panel; setPanel: (p: Panel) => void; cc: Cc; zoom: number; setZoom: (z: number) => void }) {
  const p = usePlayer(); const s = useStore(settings); const n = p.now; const info = n?.info;
  if (!panel || !n) return null;
  const v = p.video;
  const heights = info ? availableHeights(info) : [];
  const tracks = info ? audioTracks(info) : [];
  const playing = p.playingHeight();
  const qLabel = n.height ? `${num(n.height)}p` : tr("অটো", "Auto") + (playing ? ` (${num(playing)}p)` : "");
  const back = <button className="sp-head" onClick={() => setPanel("main")}><Icon name="back" size={18} />{panel === "quality" ? tr("কোয়ালিটি", "Quality") : panel === "speed" ? tr("গতি", "Playback speed") : panel === "sleep" ? tr("স্লিপ টাইমার", "Sleep timer") : panel === "captions" ? tr("সাবটাইটেল", "Subtitles") : panel === "zoom" ? tr("জুম", "Zoom") : tr("অডিও ভাষা", "Audio language")}</button>;
  return (
    <div className="spanel" onClick={(e) => e.stopPropagation()} onMouseDown={(e) => e.stopPropagation()}>
      {panel === "main" && <>
        {!n.audioOnly && <button className="sp-row" onClick={() => setPanel("quality")}><Icon name="hd" size={24} /><span className="grow">{tr("কোয়ালিটি", "Quality")}</span><span className="sp-val">{qLabel}</span><Icon name="chevron" size={18} /></button>}
        {!n.audioOnly && <button className="sp-row" data-testid="zoom-row" onClick={() => setPanel("zoom")}><Icon name="fullscreen" size={24} /><span className="grow">{tr("জুম", "Zoom")}</span><span className="sp-val">{zoom === 0 ? tr("আসল মাপ", "Original") : zoom === 1 ? tr("পুরো স্ক্রিন জুড়ে", "Zoomed to fill") : `${num(String(ZOOM[zoom]))}x`}</span><Icon name="chevron" size={18} /></button>}
        <button className="sp-row" onClick={() => setPanel("speed")}><Icon name="speed" size={24} /><span className="grow">{tr("গতি", "Playback speed")}</span><span className="sp-val">{v.playbackRate === 1 ? tr("স্বাভাবিক", "Normal") : `${num(v.playbackRate)}×`}</span><Icon name="chevron" size={18} /></button>
        {tracks.length > 0 && <button className="sp-row" onClick={() => setPanel("audio")}><Icon name="language" size={24} /><span className="grow">{tr("অডিও ভাষা", "Audio language")}</span><Icon name="chevron" size={18} /></button>}
        <button className="sp-row" onClick={() => p.setAudioOnly(!n.audioOnly)}><Icon name="headphones" size={24} /><span className="grow">{tr("শুধু অডিও (ডেটা বাঁচান)", "Audio only (save data)")}</span><span className={`switch sm${n.audioOnly ? " on" : ""}`} /></button>
        <button className="sp-row" onClick={() => { p.repeatOne = !p.repeatOne; p.emit(); }}><Icon name="repeat" size={24} /><span className="grow">{tr("রিপিট", "Repeat")}</span><span className={`switch sm${p.repeatOne ? " on" : ""}`} /></button>
        <button className="sp-row" onClick={() => settings.set((x) => ({ ...x, autoplay: !x.autoplay }))}><Icon name="autoplay" size={24} /><span className="grow">{tr("অটোপ্লে (পরের ভিডিও)", "Autoplay next video")}</span><span className={`switch sm${s.autoplay ? " on" : ""}`} /></button>
        <button className="sp-row" onClick={() => setPanel("sleep")}><Icon name="timer" size={24} /><span className="grow">{tr("স্লিপ টাইমার", "Sleep timer")}</span><span className="sp-val">{sleepLabel(p)}</span><Icon name="chevron" size={18} /></button>
        {cc.tracks.length > 0 && <button className="sp-row" onClick={() => setPanel("captions")}><Icon name="cc" size={24} /><span className="grow">{tr("সাবটাইটেল", "Subtitles")}</span><span className="sp-val">{cc.on && cc.track ? cc.track.name + (cc.translated && cc.needTranslate ? ` → ${subtitleLangName(cc.target, s.language === "bn")}` : "") : tr("বন্ধ", "Off")}</span><Icon name="chevron" size={18} /></button>}
        <button className="sp-row" data-testid="ambient-toggle" onClick={() => settings.set((x) => ({ ...x, ambient: !x.ambient }))}><Icon name="ambient" size={24} /><span className="grow">{tr("অ্যাম্বিয়েন্ট মোড (ভিডিওর রঙের আভা)", "Ambient mode (video colour glow)")}</span><span className={`switch sm${s.ambient ? " on" : ""}`} /></button>
      </>}
      {panel === "sleep" && <>{back}
        {SLEEP.map((m) => { const on = m === 0 ? p.sleepAt === null : m < 0 ? p.sleepAt === "end" : false;
          return <button key={m} className={`sp-row${on ? " on" : ""}`} onClick={() => { p.setSleep(m); setPanel(null); toast(m === 0 ? tr("স্লিপ টাইমার বন্ধ", "Sleep timer off") : m < 0 ? tr("এই ভিডিও শেষ হলে থেমে যাবে", "Playback pauses when this video ends") : tr(`${num(m)} মিনিট পরে থেমে যাবে`, `Playback pauses in ${m} min`)); }}>
            <span className="tick">{on && <Icon name="check" size={18} />}</span><span className="grow">{m === 0 ? tr("বন্ধ", "Off") : m < 0 ? tr("ভিডিও শেষে", "End of video") : tr(`${num(m)} মিনিট`, `${m} minutes`)}</span></button>; })}
      </>}
      {panel === "captions" && <>{back}
        <button className={`sp-row${!cc.on ? " on" : ""}`} onClick={() => { cc.off(); setPanel(null); }}><span className="tick">{!cc.on && <Icon name="check" size={18} />}</span><span className="grow">{tr("বন্ধ", "Off")}</span></button>
        {cc.tracks.map((t) => { const on = cc.on && cc.track && trackKey(cc.track) === trackKey(t);
          return <button key={trackKey(t)} className={`sp-row${on ? " on" : ""}`} onClick={() => cc.select(t)}>
            <span className="tick">{on && <Icon name="check" size={18} />}</span>
            <span className="grow">{t.name}{t.auto ? tr(" (অটো)", " (auto)") : ""}</span></button>; })}
        {cc.needTranslate && <button className="sp-row" onClick={() => { cc.setTranslated(!cc.translated); if (!cc.on && cc.track) cc.select(cc.track); }}>
          <Icon name="language" size={24} /><span className="grow">{tr(`${subtitleLangName(cc.target, true)} ভাষায় অনুবাদ`, `Translate into ${subtitleLangName(cc.target, false)}`)}</span>
          <span className={`switch sm${cc.translated ? " on" : ""}`} /></button>}
      </>}
      {panel === "quality" && <>{back}
        <button className={`sp-row${n.height === 0 ? " on" : ""}`} onClick={() => { p.setQuality(0); setPanel(null); }}><span className="tick">{n.height === 0 && <Icon name="check" size={18} />}</span><span className="grow">{tr("অটো (নেটওয়ার্ক অনুযায়ী)", "Auto (follows your connection)")}</span></button>
        {heights.map((h) => <button key={h} className={`sp-row${n.height === h ? " on" : ""}`} onClick={() => { p.setQuality(h); setPanel(null); }}><span className="tick">{n.height === h && <Icon name="check" size={18} />}</span><span className="grow">{num(h)}p{h >= 720 && <sup className="hdtag">{h >= 2160 ? "4K" : "HD"}</sup>}</span></button>)}
      </>}
      {panel === "speed" && <>{back}
        {SPEEDS.map((x) => <button key={x} className={`sp-row${v.playbackRate === x ? " on" : ""}`} onClick={() => { v.playbackRate = x; settings.set((st) => ({ ...st, speed: x })); setPanel(null); }}><span className="tick">{v.playbackRate === x && <Icon name="check" size={18} />}</span><span className="grow">{x === 1 ? tr("স্বাভাবিক", "Normal") : `${num(x)}×`}</span></button>)}
      </>}
      {panel === "zoom" && <>{back}
        {ZOOM.map((z, i) => <button key={i} data-testid={`zoom-${i}`} className={`sp-row${zoom === i ? " on" : ""}`} onClick={() => { setZoom(i); setPanel(null); }}>
          <span className="tick">{zoom === i && <Icon name="check" size={18} />}</span>
          <span className="grow">{i === 0 ? tr("আসল মাপ", "Original") : i === 1 ? tr("পুরো স্ক্রিন জুড়ে", "Zoomed to fill") : `${num(String(z))}x`}</span></button>)}
      </>}
      {panel === "audio" && <>{back}
        {tracks.map((a) => <button key={a.id} className="sp-row" onClick={() => { p.setAudioTrack(a.id); setPanel(null); }}><span className="tick" /><span className="grow">{a.name}{a.original ? tr(" (মূল)", " (original)") : ""}</span></button>)}
      </>}
    </div>
  );
}

function SeekBar() {
  const p = usePlayer(); const { t, dur, buf } = useTime();
  const [hover, setHover] = useState<{ x: number; t: number } | null>(null);
  const [drag, setDrag] = useState<number | null>(null);
  const ref = useRef<HTMLDivElement>(null);
  const at = (clientX: number) => { const r = ref.current!.getBoundingClientRect(); const f = Math.max(0, Math.min(1, (clientX - r.left) / r.width)); return { x: f * r.width, t: f * dur }; };
  useEffect(() => {
    if (drag === null) return;
    // 1.0.11: pointer events = the same for a mouse and a finger (phone)
    const mv = (e: PointerEvent) => setDrag(at(e.clientX).t);
    const up = (e: PointerEvent) => { p.seek(at(e.clientX).t); setDrag(null); };
    window.addEventListener("pointermove", mv); window.addEventListener("pointerup", up); window.addEventListener("pointercancel", up);
    return () => { window.removeEventListener("pointermove", mv); window.removeEventListener("pointerup", up); window.removeEventListener("pointercancel", up); };
  }, [drag !== null]);
  const shown = drag ?? t;
  const pct = (x: number) => `${dur ? Math.min(100, (x / dur) * 100) : 0}%`;
  return (
    <div className={`seek${drag !== null ? " drag" : ""}`} ref={ref}
      onMouseMove={(e) => { if (!isPhone) setHover(at(e.clientX)); }} onMouseLeave={() => setHover(null)}
      onPointerDown={(e) => { if (e.button === 0) { e.preventDefault(); setDrag(at(e.clientX).t); } }}>
      <div className="rail-bg" />
      <div className="buf" style={{ width: pct(buf) }} />
      {hover && <div className="hov" style={{ width: hover.x }} />}
      <div className="pos" style={{ width: pct(shown) }} />
      <div className="knob" style={{ left: pct(shown) }} />
      {hover && dur > 0 && <div className="tip" style={{ left: Math.max(24, Math.min(hover.x, (ref.current?.clientWidth ?? 0) - 24)) }}>{num(formatDuration(hover.t))}</div>}
    </div>
  );
}

function Volume() {
  const p = usePlayer(); const v = p.video;
  return (
    <div className="vol">
      <button className="pbtn" onClick={() => { v.muted = !v.muted; }} title={tr("মিউট (M)", "Mute (M)")}><Icon name={v.muted || v.volume === 0 ? "mute" : "volume"} /></button>
      <input type="range" min={0} max={1} step={0.02} value={v.muted ? 0 : v.volume} aria-label={tr("ভলিউম", "Volume")}
        style={{ ["--v" as any]: `${(v.muted ? 0 : v.volume) * 100}%` }}
        onChange={(e) => { v.muted = false; v.volume = +e.target.value; settings.set((s) => ({ ...s, volume: v.volume })); }} />
    </div>
  );
}

/** 2.1.0 ambient mode: a soft glow of the video's own colours behind the player.
 *  Colours are sampled from the playing frame; if the frame cannot be read (the relay is
 *  another origin on some platforms) the thumbnail's colours are used instead.
 *  Desktop: the glow stays contained behind the video (approved sample 2026-12-14) —
 *  it never spills over the rail, the title or Up next. phone: it spreads softly into
 *  the background below the player, like the approved mobile compare picture. */
function AmbientGlow() {
  const p = usePlayer(); const id = p.now?.item.id; const thumb = p.now?.item.thumbnail;
  const [bg, setBg] = useState<string>("");
  useEffect(() => {
    let dead = false; let videoOk = true;
    const cv = document.createElement("canvas"); cv.width = 24; cv.height = 14;
    const avg = (d: Uint8ClampedArray, x0: number, x1: number) => {
      let r = 0, g = 0, b = 0, n = 0;
      for (let y = 0; y < 14; y++) for (let x = x0; x < x1; x++) { const i = (y * 24 + x) * 4; r += d[i]; g += d[i + 1]; b += d[i + 2]; n++; }
      return `rgb(${Math.round(r / n)},${Math.round(g / n)},${Math.round(b / n)})`;
    };
    const paint = (src: CanvasImageSource) => {
      const ctx = cv.getContext("2d", { willReadFrequently: true }); if (!ctx) return false;
      ctx.drawImage(src, 0, 0, 24, 14);
      const d = ctx.getImageData(0, 0, 24, 14).data;
      if (!dead) setBg(`radial-gradient(60% 90% at 18% 45%, ${avg(d, 0, 8)} 0%, transparent 70%), radial-gradient(60% 90% at 82% 45%, ${avg(d, 16, 24)} 0%, transparent 70%), radial-gradient(70% 100% at 50% 55%, ${avg(d, 8, 16)} 0%, transparent 75%)`);
      return true;
    };
    const fromThumb = () => {
      if (!thumb) return;
      const img = new Image(); img.crossOrigin = "anonymous";
      img.onload = () => { try { paint(img); } catch { /* no glow then */ } };
      img.src = thumb;
    };
    const tick = () => {
      const v = p.video;
      if (videoOk && v.readyState >= 2 && v.videoWidth > 0 && !v.paused) {
        try { if (paint(v)) return; } catch { videoOk = false; fromThumb(); }
      }
    };
    fromThumb(); tick();
    const t = window.setInterval(tick, 3500); // 2.1.6: ambient sampling throttled (was 1.2s) — a canvas read + repaint every second hurt smoothness
    return () => { dead = true; clearInterval(t); };
  }, [id, thumb]);
  return <div className="ambient" data-testid="ambient" aria-hidden="true" style={bg ? { background: bg } : undefined} />;
}

/** The player: video + our own controls on top (shown on mouse movement, always while paused). */
function Stage() {
  const p = usePlayer(); const n = p.now!; const vw = useView(); const s = useStore(settings);
  const cc = useCaptions(); const ccRef = useRef(cc); ccRef.current = cc;
  const { t, dur } = useTime(); const v = p.video;
  const cueText = cc.textAt(t);
  const pipBtn = p.pipSupported() ? (
    <button className={`pbtn${p.pipActive() ? " lit" : ""}`} data-testid="pip"
      onClick={() => p.togglePip().then((ok) => { if (!ok) toast(tr("এই ডিভাইসে Picture-in-Picture চলবে না", "Picture-in-Picture is not supported on this device")); })}
      title={tr("Picture-in-Picture (ভাসমান ছোট উইন্ডো)", "Picture-in-Picture")} aria-label="Picture-in-Picture"><Icon name="pip" /></button>
  ) : null;
  const [active, setActive] = useState(true);
  const [panel, setPanel] = useState<Panel>(null);
  useEffect(() => { if (p.sleptAt && Date.now() - p.sleptAt < 3000) toast(tr("স্লিপ টাইমার: ভিডিও থামানো হয়েছে", "Sleep timer: playback paused")); }, [p.sleptAt]);
  const [fsEl, setFs] = useState(!!document.fullscreenElement);
  const fs = vw.fs || fsEl;
  const [flash, setFlash] = useState<{ icon: string; k: number } | null>(null);
  const timer = useRef<number>(0); const clickT = useRef<number>(0);
  // 1.0.5: the control bar adapts to the player's real width (any window size / screen resolution);
  // less-used buttons step aside first, and full screen / settings are never cut off.
  const stageRef = useRef<HTMLDivElement>(null); const [w, setW] = useState(1000);
  useEffect(() => {
    const el = stageRef.current; if (!el) return;
    const upd = () => setW(el.clientWidth || 1000); upd();
    const ro = typeof ResizeObserver !== "undefined" ? new ResizeObserver(upd) : null; ro?.observe(el);
    window.addEventListener("resize", upd); document.addEventListener("fullscreenchange", upd);
    return () => { ro?.disconnect(); window.removeEventListener("resize", upd); document.removeEventListener("fullscreenchange", upd); };
  }, []);
  const size = w < 400 ? " w-xxs w-xs w-sm w-md" : w < 520 ? " w-xs w-sm w-md" : w < 660 ? " w-sm w-md" : w < 860 ? " w-md" : "";
  const wake = () => { setActive(true); clearTimeout(timer.current); timer.current = window.setTimeout(() => setActive(false), 2600); };
  useEffect(() => { wake(); return () => clearTimeout(timer.current); }, [n.item.id]);
  useEffect(() => { const h = () => setFs(!!document.fullscreenElement); document.addEventListener("fullscreenchange", h); return () => document.removeEventListener("fullscreenchange", h); }, []);
  useEffect(() => {
    const k = (e: KeyboardEvent) => {
      const tg = e.target as HTMLElement; if (tg?.tagName === "INPUT" && (tg as HTMLInputElement).type !== "range") return;
      if (e.ctrlKey || e.metaKey || e.altKey) return;
      const key = e.key;
      const show = (icon: string) => { setFlash({ icon, k: Date.now() }); wake(); };
      if (e.code === "Space" || key === "k") { e.preventDefault(); p.toggle(); show(v.paused ? "pause" : "play"); }
      else if (key === "ArrowRight") { e.preventDefault(); p.seek(v.currentTime + 5); show("next"); }
      else if (key === "ArrowLeft") { e.preventDefault(); p.seek(v.currentTime - 5); show("prev"); }
      else if (key === "l") { p.seek(v.currentTime + 10); show("next"); }
      else if (key === "j") { p.seek(v.currentTime - 10); show("prev"); }
      else if (key === "ArrowUp") { e.preventDefault(); v.muted = false; v.volume = Math.min(1, v.volume + 0.05); show("volume"); }
      else if (key === "ArrowDown") { e.preventDefault(); v.volume = Math.max(0, v.volume - 0.05); show(v.volume === 0 ? "mute" : "volume"); }
      else if (key === "m") { v.muted = !v.muted; show(v.muted ? "mute" : "volume"); }
      else if (key === "f") toggleFs();
      else if (key === "c") ccRef.current.toggle();
      else if (key === "t" && !document.fullscreenElement) vw.set(!vw.theater);
      else if (key === "i") minimise();
      else if (key === "N" && e.shiftKey) p.next();
      else if (key === "P" && e.shiftKey) p.previous();
      else if (key === ">") { const i = SPEEDS.indexOf(v.playbackRate); if (i >= 0 && i < SPEEDS.length - 1) v.playbackRate = SPEEDS[i + 1]; show("speed"); }
      else if (key === "<") { const i = SPEEDS.indexOf(v.playbackRate); if (i > 0) v.playbackRate = SPEEDS[i - 1]; show("speed"); }
      else if (/^[0-9]$/.test(key) && dur > 0) p.seek((+key / 10) * dur);
      else if (key === "Escape") { if (panel) setPanel(null); else if (!document.fullscreenElement) minimise(); }
    };
    window.addEventListener("keydown", k); return () => window.removeEventListener("keydown", k);
  }, [panel, dur]);
  // single click = play/pause, double click = full screen (the single click waits a moment so a double click doesn't pause)
  const onClick = () => {
    if (panel) { setPanel(null); return; }
    if (clickT.current) { clearTimeout(clickT.current); clickT.current = 0; toggleFs(); return; }
    clickT.current = window.setTimeout(() => { clickT.current = 0; p.toggle(); setFlash({ icon: p.video.paused ? "pause" : "play", k: Date.now() }); }, 220);
  };
  // 1.0.11: HOLD the left button on the video = 2x while held (after 0.35 s), back to the previous speed on
  // release. Hold + drag left/right = move the position (target time + "+0:25" shown); playback continues
  // from there at normal speed on release. A short click keeps play/pause; releasing a hold never pauses.
  const [hold, setHold] = useState<null | { speed: boolean; seek: number | null; from: number }>(null);
  const onHitDown = (e: React.MouseEvent) => {
    if (e.button !== 0) return;
    if (panel) { setPanel(null); return; }
    e.preventDefault();
    const x0 = e.clientX; const t0 = v.currentTime; const width = stageRef.current?.clientWidth || 1000;
    const total = isFinite(v.duration) && v.duration > 0 ? v.duration : dur;
    // seconds per pixel: the whole player width covers the whole video for short ones, max 0.5 s per px
    const spp = Math.max(0.05, Math.min(0.5, total / width));
    let held = false, seek: number | null = null, prevRate = v.playbackRate;
    const startHold = () => {
      held = true;
      if (!v.paused && !n.loading) { prevRate = v.playbackRate; v.playbackRate = 2; setHold({ speed: true, seek: null, from: t0 }); }
      else setHold({ speed: false, seek: null, from: t0 });
    };
    const ht = window.setTimeout(startHold, 350);
    const mv = (ev: MouseEvent) => {
      const dx = ev.clientX - x0;
      if (!held && Math.abs(dx) > 12) { clearTimeout(ht); startHold(); }
      if (!held || !total || info?.isLive) return;
      if (seek === null && Math.abs(dx) < 12) return;
      seek = Math.max(0, Math.min(total - 0.5, t0 + dx * spp));
      setHold((h) => h && { ...h, seek });
    };
    const up = () => {
      window.removeEventListener("mousemove", mv); window.removeEventListener("mouseup", up); window.removeEventListener("blur", up);
      clearTimeout(ht);
      if (!held) { onClick(); return; }
      if (v.playbackRate === 2 && prevRate !== 2) v.playbackRate = prevRate;
      if (seek !== null) { if (v.playbackRate === 2) v.playbackRate = 1; p.seek(seek); }
      setHold(null); wake();
    };
    window.addEventListener("mousemove", mv); window.addEventListener("mouseup", up); window.addEventListener("blur", up);
  };
  // ---- 1.0.11 phone: finger gestures on the video (no volume / brightness swipes — item 9) ----
  // tap = show/hide the controls · double-tap left/right = −/+10 s (more taps add 10 s each; the label
  // always clears itself, item 5) · hold = 2x · hold + drag = seek · pinch (full screen) = zoom steps (item 4)
  const [zoom, setZoom] = useState(0);
  const [zoomTip, setZoomTip] = useState<{ t: string; k: number } | null>(null);
  const [dtap, setDtap] = useState<{ dir: -1 | 1; sec: number; k: number } | null>(null);
  const dtapTimer = useRef(0); const zoomTimer = useRef(0); const singleTimer = useRef(0);
  const lastTap = useRef<{ at: number; dir: -1 | 1 } | null>(null);
  const ptrs = useRef(new Map<number, { x: number; y: number }>());
  const g = useRef<{ mode: number; x0: number; y0: number; t0: number; held: boolean; seek: number | null; prevRate: number; ht: number; span0: number; lvl0: number } | null>(null);
  useEffect(() => { setZoom(0); }, [n.item.id]); // web31: zoom applies in the page too, resets per video
  useEffect(() => () => { clearTimeout(dtapTimer.current); clearTimeout(zoomTimer.current); clearTimeout(singleTimer.current); }, []);
  const zoomLabel = (l: number) => l === 0 ? tr("আসল মাপ", "Original") : l === 1 ? tr("পুরো স্ক্রিন জুড়ে", "Zoomed to fill") : `${num(String(ZOOM[l]))}x`;
  const span = () => { const a = [...ptrs.current.values()]; return a.length < 2 ? 0 : Math.hypot(a[0].x - a[1].x, a[0].y - a[1].y); };
  const endHold = (st: NonNullable<typeof g.current>) => {
    clearTimeout(st.ht);
    if (st.held) {
      if (v.playbackRate === 2 && st.prevRate !== 2) v.playbackRate = st.prevRate;
      if (st.seek !== null) { if (v.playbackRate === 2) v.playbackRate = 1; p.seek(st.seek); }
      setHold(null); wake();
    }
  };
  const doubleTap = (dir: -1 | 1) => {
    p.seek(Math.max(0, Math.min((isFinite(v.duration) ? v.duration : dur) - 0.3, v.currentTime + dir * 10)));
    setDtap((d) => ({ dir, sec: d && d.dir === dir ? d.sec + 10 : 10, k: Date.now() }));
    clearTimeout(dtapTimer.current); dtapTimer.current = window.setTimeout(() => setDtap(null), 700);
  };
  const onTap = (x: number) => {
    const width = stageRef.current?.clientWidth || 400; const left = stageRef.current?.getBoundingClientRect().left ?? 0;
    const dir: -1 | 1 = x - left < width / 2 ? -1 : 1; const t = Date.now();
    if (lastTap.current && t - lastTap.current.at < 320) { clearTimeout(singleTimer.current); lastTap.current = { at: t, dir }; doubleTap(dir); return; }
    lastTap.current = { at: t, dir };
    if (dtap) { doubleTap(dir); return; } // a tap right after a double-tap keeps adding 10 s
    singleTimer.current = window.setTimeout(() => { if (active && !v.paused) { setActive(false); clearTimeout(timer.current); } else wake(); }, 260);
  };
  const onTouchDown = (e: React.PointerEvent) => {
    if (panel) { setPanel(null); return; }
    ptrs.current.set(e.pointerId, { x: e.clientX, y: e.clientY });
    try { (e.target as HTMLElement).setPointerCapture(e.pointerId); } catch { /* ok */ }
    if (ptrs.current.size === 2 && g.current) {
      endHold(g.current); g.current.held = false;
      g.current.mode = 3; // web31: pinch zoom works outside fullscreen too g.current.span0 = span(); g.current.lvl0 = zoom;
      return;
    }
    if (ptrs.current.size > 2) return;
    const st = { mode: 0, x0: e.clientX, y0: e.clientY, t0: v.currentTime, held: false, seek: null as number | null, prevRate: v.playbackRate, ht: 0, span0: 0, lvl0: zoom };
    st.ht = window.setTimeout(() => {
      if (g.current !== st || st.mode !== 0) return;
      st.mode = 1; st.held = true;
      if (!v.paused && !n.loading) { st.prevRate = v.playbackRate; v.playbackRate = 2; setHold({ speed: true, seek: null, from: st.t0 }); }
      else setHold({ speed: false, seek: null, from: st.t0 });
    }, 350);
    g.current = st;
  };
  const onTouchMove = (e: React.PointerEvent) => {
    const st = g.current; if (!st || !ptrs.current.has(e.pointerId)) return;
    ptrs.current.set(e.pointerId, { x: e.clientX, y: e.clientY });
    if (st.mode === 3) {
      const s0 = st.span0, s1 = span(); if (s0 <= 0 || s1 <= 0) return;
      const lvl = Math.max(0, Math.min(ZOOM.length - 1, st.lvl0 + Math.round(Math.log(s1 / s0) / Math.log(1.2))));
      if (lvl !== zoom) { setZoom(lvl); setZoomTip({ t: zoomLabel(lvl), k: Date.now() }); clearTimeout(zoomTimer.current); zoomTimer.current = window.setTimeout(() => setZoomTip(null), 900); }
      return;
    }
    const dx = e.clientX - st.x0, dy = e.clientY - st.y0;
    if (st.mode === 0 && (Math.abs(dx) > 12 || Math.abs(dy) > 12)) {
      if (Math.abs(dy) > Math.abs(dx)) { clearTimeout(st.ht); st.mode = 4; return; } // vertical: nothing (no volume/brightness)
      clearTimeout(st.ht); st.mode = 1; st.held = true; st.prevRate = v.playbackRate;
      setHold({ speed: false, seek: null, from: st.t0 });
    }
    if (st.mode !== 1 || info?.isLive) return;
    const total = isFinite(v.duration) && v.duration > 0 ? v.duration : dur; if (!total) return;
    if (st.seek === null && Math.abs(dx) < 12) return;
    const width = stageRef.current?.clientWidth || 400;
    const spp = Math.max(0.05, Math.min(0.5, total / width));
    st.seek = Math.max(0, Math.min(total - 0.5, st.t0 + dx * spp));
    if (v.playbackRate === 2 && st.prevRate !== 2) v.playbackRate = st.prevRate;
    const sk = st.seek; setHold((h) => h && { ...h, speed: false, seek: sk });
  };
  const onTouchUp = (e: React.PointerEvent) => {
    ptrs.current.delete(e.pointerId);
    const st = g.current; if (!st) return;
    if (ptrs.current.size > 0) return;
    g.current = null;
    if (st.mode === 0 && e.type === "pointerup") { clearTimeout(st.ht); onTap(e.clientX); return; }
    // vertical swipe DOWN (phone, 1.0.11 hotfix): leave full screen, or shrink to the mini player
    if (st.mode === 4 && e.type === "pointerup" && e.clientY - st.y0 > 70 && Math.abs(e.clientX - st.x0) < e.clientY - st.y0) {
      if (view.vfs) view.setVfs(false);
      else if (fs) toggleFs(); else minimise();
      return;
    }
    // 2.1.3: vertical swipe UP leaves portrait full screen back to the watch page
    if (st.mode === 4 && e.type === "pointerup" && view.vfs && st.y0 - e.clientY > 70 && Math.abs(e.clientX - st.x0) < st.y0 - e.clientY) {
      view.setVfs(false);
      return;
    }
    endHold(st);
  };
  const paused = v.paused;
  const show = active || paused || !!panel || n.loading || !!n.error;
  const info = n.info;
  const dl = () => { if (document.fullscreenElement) document.exitFullscreen().catch(() => {}); openDownload(n.item, info); };
  const delta = (sec: number) => `${sec < 0 ? "−" : "+"}${formatDuration(Math.round(Math.abs(sec)))}`;
  return (
    <div ref={stageRef} style={{ ["--z" as any]: String(ZOOM[zoom]) }} className={`stage${isPhone && vw.fs ? " pfs" : ""}${zoom >= 1 ? " zfill" : ""}${isPhone && vw.vfs ? " vfs" : ""}${n.audioOnly ? " audio" : ""}${show && !hold ? " show" : " idle"}${hold ? " holding" : ""}${size}`} onMouseMove={wake} onMouseEnter={wake} onMouseLeave={() => { if (!paused) setActive(false); }}>
      <VideoHost />
      {n.audioOnly && <div className="art" style={{ backgroundImage: `url(${n.item.thumbnail})` }}><img src={n.item.thumbnail} alt="" /></div>}
      {isPhone
        ? <div className="hit touch" onPointerDown={onTouchDown} onPointerMove={onTouchMove} onPointerUp={onTouchUp} onPointerCancel={onTouchUp} onContextMenu={(e) => e.preventDefault()} />
        : <div className="hit" onMouseDown={onHitDown} />}
      {isPhone && show && !hold && <div className="ptop-phone">
        <button className="pbtn" onClick={(e) => { e.stopPropagation(); minimise(); }} aria-label={tr("ছোট প্লেয়ার", "Mini player")} title={tr("ছোট প্লেয়ার", "Mini player")}><Icon name="down" /></button>
        <span className="grow" />
      </div>}
      {cueText && <div className="caption-overlay" data-testid="caption"><span>{cueText}</span></div>}
      {dtap && <div key={dtap.k} className={`dtap ${dtap.dir < 0 ? "l" : "r"}`}><div className="dt-in"><Icon name={dtap.dir < 0 ? "prev" : "next"} /><b>{num(String(dtap.sec))} {tr("সেকেন্ড", "seconds")}</b></div></div>}
      {zoomTip && <div key={zoomTip.k} className="zoom-pill">{zoomTip.t}</div>}
      {isPhone && show && !hold && !n.loading && !n.error && <div className="mcenter">
        <button className="pbtn" onClick={(e) => { e.stopPropagation(); p.previous(); wake(); }} aria-label={tr("আগের", "Previous")}><Icon name="prev" /></button>
        <button className="pbtn big" onClick={(e) => { e.stopPropagation(); p.toggle(); wake(); }} aria-label={tr("চালান/থামান", "Play/Pause")}><Icon name={paused ? "play" : "pause"} /></button>
        <button className="pbtn" onClick={(e) => { e.stopPropagation(); p.next(); wake(); }} aria-label={tr("পরের", "Next")}><Icon name="next" /></button>
      </div>}
      {hold?.speed && hold.seek === null && <div className="speed-pill">2x <svg viewBox="0 0 24 24" fill="currentColor"><path d="M4 18l8.5-6L4 6v12zm9-12v12l8.5-6L13 6z" /></svg></div>}
      {hold && hold.seek !== null && <div className="seek-pill"><b>{num(formatDuration(hold.seek))}</b><span>{num(delta(hold.seek - hold.from))}</span></div>}
      {(fs || vw.theater) && <div className="ptop"><div className="pt-title">{n.item.title}</div><div className="pt-sub">{n.item.channel}</div></div>}
      {n.loading && <div className="center-msg" style={{ pointerEvents: "none" }}><div className="spinner" /></div>}
      {!isPhone && !n.loading && !n.error && (paused || n.blocked) && <button className="bigplay" onClick={(e) => { e.stopPropagation(); p.toggle(); }} aria-label={tr("চালান", "Play")}><Icon name="play" /></button>}
      {flash && !paused && !hold && <div key={flash.k} className="flash"><Icon name={flash.icon} /></div>}
      {n.error && <div className="center-msg" style={{ background: "rgba(0,0,0,.72)" }}><div>{tr("ভিডিওটি চালানো যায়নি", "This video could not be played")}</div><div style={{ opacity: .7, fontSize: 13 }}>{n.error}</div>
        <button className="btn" onClick={() => p.play(n.item)}>{tr("আবার চেষ্টা করুন", "Try again")}</button></div>}
      <SettingsPanel panel={panel} setPanel={setPanel} cc={cc} zoom={zoom} setZoom={(z) => { setZoom(z); setZoomTip({ t: zoomLabel(z), k: Date.now() }); clearTimeout(zoomTimer.current); zoomTimer.current = window.setTimeout(() => setZoomTip(null), 900); }} />
      <div className="controls" onClick={(e) => e.stopPropagation()} onDoubleClick={(e) => e.stopPropagation()}>
        <SeekBar />
        <div className="ctl-row">
          <div className="ctl-left">
          <button className="pbtn opt-b" onClick={() => p.previous()} title={tr("আগের (Shift+P)", "Previous (Shift+P)")}><Icon name="prev" /></button>
          <button className="pbtn big" onClick={() => p.toggle()} title={tr("চালান/থামান (K)", "Play/Pause (K)")}><Icon name={paused ? "play" : "pause"} /></button>
          <button className="pbtn opt-c" onClick={() => p.next()} title={tr("পরের (Shift+N)", "Next (Shift+N)")}><Icon name="next" /></button>
          <Volume />
          <span className="time">{info?.isLive ? <span className="live-dot">LIVE</span> : `${num(formatDuration(t))} / ${num(formatDuration(dur))}`}</span>
          {p.sleepAt !== null && <button className="sleep-chip" onClick={() => setPanel("sleep")} title={tr("স্লিপ টাইমার", "Sleep timer")}><Icon name="timer" size={15} />{sleepLabel(p)}</button>}
          </div>
          <span className="grow" />
          <div className="ctl-right">
          <button className={`pbtn auto opt-b${s.autoplay ? " on" : ""}`} onClick={() => { settings.set((x) => ({ ...x, autoplay: !x.autoplay })); toast(!s.autoplay ? tr("অটোপ্লে চালু", "Autoplay is on") : tr("অটোপ্লে বন্ধ", "Autoplay is off")); }} title={tr("অটোপ্লে", "Autoplay")}><span className="ap-track"><span className="ap-knob"><Icon name={s.autoplay ? "play" : "pause"} size={11} /></span></span></button>
          <button className={`pbtn opt-b${p.repeatOne ? " lit" : ""}`} onClick={() => { p.repeatOne = !p.repeatOne; p.emit(); toast(p.repeatOne ? tr("রিপিট চালু", "Repeat on") : tr("রিপিট বন্ধ", "Repeat off")); }} title={tr("রিপিট", "Repeat")}><Icon name="repeat" /></button>
          <button className={`pbtn opt-a${n.audioOnly ? " lit" : ""}`} onClick={() => p.setAudioOnly(!n.audioOnly)} title={n.audioOnly ? tr("ভিডিও দেখুন", "Show video") : tr("শুধু অডিও", "Audio only")}><Icon name={n.audioOnly ? "video" : "headphones"} /></button>
          <button className="pbtn opt-b" onClick={dl} title={tr("ডাউনলোড", "Download")}><Icon name="download" /></button>
          <button className={`pbtn${cc.on ? " lit" : ""}`} data-testid="cc" onClick={cc.toggle} title={tr("সাবটাইটেল (C)", "Subtitles (C)")} aria-label={tr("সাবটাইটেল", "Subtitles")}><Icon name="cc" /></button>
          {pipBtn}
          <button className={`pbtn gear${panel ? " spin" : ""}`} onClick={() => setPanel(panel ? null : "main")} title={tr("সেটিংস", "Settings")}>
            <Icon name="settings" />{!n.audioOnly && (n.height >= 720 || p.playingHeight() >= 720) && <span className="hd-badge">HD</span>}
          </button>
          <button className="pbtn opt-c" onClick={minimise} title={tr("মিনি প্লেয়ার (I)", "Miniplayer (I)")}><Icon name="miniplayer" /></button>
          {!fs && <button className={`pbtn opt-b${vw.theater ? " lit" : ""}`} onClick={() => vw.set(!vw.theater)} title={tr("থিয়েটার মোড (T)", "Theater mode (T)")}><Icon name="theater" /></button>}
          <button className="pbtn" onClick={toggleFs} title={tr("ফুল স্ক্রিন (F)", "Full screen (F)")}><Icon name={fs ? "fullscreenExit" : "fullscreen"} /></button>
          </div>
        </div>
      </div>
    </div>
  );
}

/** Watch page, laid out like youtube.com on a computer. */
export function PlayerPage() {
  const p = usePlayer(); const n = p.now; const vw = useView(); const st = useStore(settings);
  const [extras, setExtras] = useState<WatchExtras | null>(null);
  const [upNext, setUpNext] = useState<VideoItem[]>([]);
  const [descOpen, setDescOpen] = useState(false);
  const id = n?.item.id;
  useEffect(() => {
    if (!n) return; setExtras(null); setDescOpen(false);
    document.querySelector(".watch")?.scrollTo({ top: 0 });
    // 2.1.6: extras + Up next wait until playback is running (+2s); one shared
    // next() promise serves both (innertube dedupe). 12s fallback if it never plays.
    let dead = false; let timer = 0;
    const go = () => {
      if (dead) return;
      if (!n.item.isMusic) yt.next(n.item.id).then((x) => { if (!dead) setExtras(x); }).catch(() => {});
      p.related(n.item).then((x) => { if (!dead) setUpNext(x); });
    };
    const v = p.video;
    const onPlaying = () => { timer = window.setTimeout(go, 2000); };
    if (!v.paused && v.readyState >= 3) onPlaying();
    else v.addEventListener("playing", onPlaying);
    const fallback = window.setTimeout(go, 12_000);
    return () => { dead = true; clearTimeout(timer); clearTimeout(fallback); v.removeEventListener("playing", onPlaying); };
  }, [id]);
  if (!n) return null;
  const item = n.item; const fav = isFavorite(item.id);
  const chId = extras?.channelId ?? item.channelId;
  const sub = isSubscribed(chId);
  const openCh = () => { if (chId) { p.expanded = false; p.emit(); nav.go({ name: "channel", id: chId, title: item.channel }); } };
  const queueRest = p.queue.slice(p.index + 1);
  const list = queueRest.length ? queueRest : upNext;
  // 2.1.0: playing a playlist shows the whole queue with the current video highlighted
  const inPlaylist = !!p.queueTitle && p.queue.length > 1;
  const queueRef = useRef<HTMLDivElement>(null);
  useEffect(() => { const box = queueRef.current; const row = box?.querySelector(".now-playing") as HTMLElement | null;
    if (box && row) box.scrollTop = Math.max(0, row.offsetTop - box.clientHeight / 2 + row.clientHeight / 2); }, [p.index, inPlaylist]);
  const stage = vw.theater ? <Stage /> : <div className="stage-wrap">{st.ambient && !n.audioOnly && <AmbientGlow />}<Stage /></div>;
  // 2.1.3 phone: drag DOWN from the title area below the video -> portrait full
  // screen (official YouTube gesture). Only a clear downward drag counts, so taps
  // on Subscribe/Like/etc and normal page scroll (drag up) are untouched.
  const titleDrag = useRef<{ y0: number; x0: number } | null>(null);
  const titleHandlers = isPhone ? {
    onPointerDown: (e: React.PointerEvent) => { titleDrag.current = { y0: e.clientY, x0: e.clientX }; },
    onPointerMove: (e: React.PointerEvent) => {
      const d = titleDrag.current; if (!d) return;
      const dy = e.clientY - d.y0;
      if (dy > 60 && Math.abs(e.clientX - d.x0) < dy) { titleDrag.current = null; if (!vw.vfs && !vw.fs) vw.setVfs(true); }
    },
    onPointerUp: () => { titleDrag.current = null; },
    onPointerCancel: () => { titleDrag.current = null; },
  } : {};
  return (
    <div className={`watch${vw.theater ? " theater" : ""}`}>
      {vw.theater && <div className="theater-box">{stage}</div>}
      <div className="watch-cols">
        <div className="watch-primary">
          {!vw.theater && stage}
          <div className="title-drag" {...titleHandlers}><div className="vtitle selectable">{item.title}</div>
          <div className="owner-row">
            <div className="owner-left">
              {extras?.channelAvatar ? <img className="avatar" src={extras.channelAvatar} alt="" style={{ cursor: chId ? "pointer" : undefined }} onClick={openCh} /> : <div className="avatar" />}
              <div className="owner" style={{ cursor: chId ? "pointer" : undefined }} onClick={openCh}>
                <div className="on">{extras?.channelName ?? item.channel}</div>
                <div className="vsub">{extras?.subscribersText ?? ""}</div>
              </div>
              {chId && <button className={`btn${sub ? "" : " primary"}`} onClick={() => toggleSubscribe({ id: chId, name: extras?.channelName ?? item.channel, avatar: extras?.channelAvatar })}>{sub ? <><Icon name="bell" size={22} />{tr("সাবস্ক্রাইব করা হয়েছে", "Subscribed")}</> : tr("সাবস্ক্রাইব", "Subscribe")}</button>}
            </div>
            <div className="actions">
              <button className={`act-btn${fav ? " on" : ""}`} onClick={() => { toggleFavorite(item); toast(fav ? tr("পছন্দ থেকে সরানো হয়েছে", "Removed from liked videos") : tr("পছন্দের ভিডিওতে যোগ হয়েছে", "Added to liked videos")); }} title={tr("পছন্দ", "I like this")}><span className="act-ic"><Icon name={fav ? "likeFilled" : "like"} /></span><span className="act-lb">{tr("পছন্দ", "Like")}</span></button>
              <button className="act-btn" onClick={() => { hideVideo(item.id); toast(tr("এমন ভিডিও কম দেখানো হবে", "You won't see this video in your feed again")); }} title={tr("পছন্দ নয়", "I dislike this")} aria-label={tr("পছন্দ নয়", "Dislike")}><span className="act-ic"><Icon name="dislike" /></span><span className="act-lb">{tr("পছন্দ নয়", "Dislike")}</span></button>
              <button className="act-btn" data-testid="share" onClick={async () => { const r = await shareVideo(item).catch(() => null); if (r === "copied") toast(tr("লিংক কপি হয়েছে", "Link copied")); }}><span className="act-ic"><Icon name="share" /></span><span className="act-lb">{tr("শেয়ার", "Share")}</span></button>
              {isAndroid && <button className="act-btn" data-testid="open-in-app" onClick={() => { location.href = appIntentUrl(item); }}><span className="act-ic"><Icon name="open" /></span><span className="act-lb">{tr("অ্যাপে খুলুন", "Open in app")}</span></button>}
              <button className="act-btn" onClick={() => openDownload(item, n.info)}><span className="act-ic"><Icon name="download" /></span><span className="act-lb">{tr("ডাউনলোড", "Download")}</span></button>
              <button className="act-btn" onClick={() => playlistPicker(item)}><span className="act-ic"><Icon name="playlistAdd" /></span><span className="act-lb">{tr("সেভ", "Save")}</span></button>
              <button className={`act-btn${isWatchLater(item.id) ? " on" : ""}`} onClick={() => { toggleWatchLater(item); toast(isWatchLater(item.id) ? tr("পরে দেখুনে যোগ হয়েছে", "Saved to Watch Later") : tr("পরে দেখুন থেকে সরানো হয়েছে", "Removed from Watch Later")); }} title={tr("পরে দেখুন", "Watch Later")}><span className="act-ic"><Icon name="watchLater" /></span><span className="act-lb">{tr("পরে দেখুন", "Watch Later")}</span></button>
            </div>
          </div>
          </div>
          {n.info?.description && !item.isMusic && <Chapters description={n.info.description} durationSec={n.info.lengthSec || item.durationSec} />}
          <div className={`desc${descOpen ? " open" : ""}`} onClick={() => setDescOpen(!descOpen)}>
            <div className="desc-meta">{[n.info ? `${num(n.info.viewCount.toLocaleString())} ${tr("বার দেখা হয়েছে", "views")}` : null, extras?.publishedText].filter(Boolean).join("  ·  ")}</div>
            {n.info?.description ? <DescText text={n.info.description} /> : null}
            {n.info?.description && <div className="desc-more">{descOpen ? tr("কম দেখান", "Show less") : tr("…আরও দেখুন", "...more")}</div>}
          </div>
          {!item.isMusic && !st.kidsMode && <Comments videoId={item.id} />}
        </div>
        <div className="watch-secondary">
          {inPlaylist ? <div className="queue-panel" data-testid="queue-panel">
            <div className="queue-head">
              <div className="grow"><div className="queue-title">{p.queueTitle}</div>
              <div className="queue-sub">{tr("প্লেলিস্ট", "Playlist")} · {num(p.index + 1)} / {num(p.queue.length)}</div></div>
              <Icon name="library" />
            </div>
            <div className="row-list compact queue-list" ref={queueRef}>
              {p.queue.slice(0, 300).map((v, i) => <VideoRow key={v.id + i} v={v} index={i} active={i === p.index} square={!!v.isMusic}
                onPlay={() => p.play(v, p.queue, { audioOnly: n.audioOnly, expand: true, queueTitle: p.queueTitle })} />)}
            </div>
          </div> : <>
          <div className="upnext-head">{queueRest.length ? tr("কিউ", "Up next in queue") : tr("পরবর্তী ভিডিও", "Up next")}</div>
          {n.error && !list.length ? <ErrorBox msg={n.error} /> : null}
          <div className="row-list compact">
            {list.slice(0, 30).map((v) => <VideoRow key={v.id} v={v} square={!!v.isMusic} onPlay={() => p.play(v, queueRest.length ? p.queue : [...p.queue.slice(0, p.index + 1), ...list], { audioOnly: n.audioOnly, expand: true })} />)}
          </div>
          </>}
        </div>
      </div>
    </div>
  );
}

/** 2.1.0 mini player popup (Design A, owner rules 2026-12-14): a small floating window with
 *  the VIDEO ONLY — no title, no channel name. Drag it anywhere (mouse or finger); drag its
 *  bottom corner to make it smaller or bigger; a tap/click reopens the full player.
 *  Pulling the handle/grip past the biggest popup size opens full screen (report 30). Pause, close and a thin progress line stay. */
const miniState = { x: -1, y: -1, w: 0 };
try { const m = JSON.parse(localStorage.getItem("nexa:mini") ?? "null"); if (m) Object.assign(miniState, m); } catch { /* first run */ }
const saveMini = () => { try { localStorage.setItem("nexa:mini", JSON.stringify(miniState)); } catch { /* ignore */ } };
const miniW = () => miniState.w > 0 ? miniState.w : (isPhone ? Math.min(300, Math.round(window.innerWidth * 0.72)) : 360);
export function MiniPlayer() {
  const p = usePlayer(); const { t, dur } = useTime(); const n = p.now;
  const [, force] = useState(0);
  const drag = useRef<{ id: number; mode: "move" | "resize" | "handle"; sx: number; sy: number; bx: number; by: number; bw: number; moved: boolean } | null>(null);
  const suppress = useRef(false);
  const ref = useRef<HTMLDivElement>(null);
  // keep the popup on screen when the window changes size / the phone rotates
  useEffect(() => {
    const clamp = () => {
      const el = ref.current; if (!el || miniState.x < 0) return;
      const r = el.getBoundingClientRect();
      miniState.x = Math.max(4, Math.min(miniState.x, window.innerWidth - r.width - 4));
      miniState.y = Math.max(4, Math.min(miniState.y, window.innerHeight - r.height - 4));
      force((k) => k + 1);
    };
    window.addEventListener("resize", clamp);
    return () => window.removeEventListener("resize", clamp);
  }, []);
  if (!n || p.expanded || p.pipOn) return null; // web32: PiP popup is the only small screen, no mini player beside it
  const w = Math.max(140, Math.min(miniW(), window.innerWidth - 16));
  const h = Math.round(w * 9 / 16);
  if (miniState.x < 0) { // first time: bottom-right, above the tab bar on phone
    miniState.x = window.innerWidth - w - (isPhone ? 12 : 20);
    miniState.y = window.innerHeight - h - (isPhone ? 96 : 20); // 2.1.6: mini is position:fixed, so it still docks above the (now layout-reserved) tab bar
  }
  const x = Math.max(4, Math.min(miniState.x, window.innerWidth - w - 4));
  const y = Math.max(4, Math.min(miniState.y, window.innerHeight - h - 4));
  const onDown = (mode: "move" | "resize" | "handle") => (e: React.PointerEvent<HTMLDivElement>) => {
    if ((e.target as HTMLElement).closest("button")) return;
    e.preventDefault(); e.stopPropagation();
    drag.current = { id: e.pointerId, mode, sx: e.clientX, sy: e.clientY, bx: x, by: y, bw: w, moved: false };
    try { (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId); } catch { /* ok */ }
  };
  const onMove = (e: React.PointerEvent<HTMLDivElement>) => {
    const d = drag.current; if (!d || d.id !== e.pointerId) return;
    const dx = e.clientX - d.sx, dy = e.clientY - d.sy;
    if (!d.moved && Math.hypot(dx, dy) < 6) return;
    d.moved = true;
    if (d.mode === "move") {
      miniState.x = Math.max(4, Math.min(d.bx + dx, window.innerWidth - w - 4));
      miniState.y = Math.max(4, Math.min(d.by + dy, window.innerHeight - h - 4));
    } else {
      // corner grip / top handle: width follows the finger/mouse (height keeps
      // 16:9); pulled well past the biggest popup size it opens full screen.
      const maxW = Math.min(window.innerWidth - d.bx - 4, Math.round((window.innerHeight - d.by - 4) * 16 / 9), isPhone ? window.innerWidth - 16 : 760);
      const raw = d.bw + (d.mode === "handle" ? -dy : dx);
      if (raw > Math.max(160, maxW) + 56) {
        miniState.w = Math.round(Math.max(160, maxW)); saveMini();
        drag.current = null; suppress.current = true;
        window.setTimeout(() => { suppress.current = false; }, 350);
        if (isPhone && view.fs) view.setFs(false);
        p.expanded = true; p.emit();
        return;
      }
      miniState.w = Math.round(Math.max(isPhone ? 140 : 180, Math.min(raw, Math.max(160, maxW))));
      miniState.x = d.bx; miniState.y = d.by;
    }
    force((k) => k + 1);
  };
  const onUp = (e: React.PointerEvent<HTMLDivElement>) => {
    const d = drag.current; if (!d || d.id !== e.pointerId) return;
    drag.current = null;
    if (d.moved) { suppress.current = true; window.setTimeout(() => { suppress.current = false; }, 350); saveMini(); }
  };
  const open = () => { if (suppress.current) return; if (isPhone && view.fs) view.setFs(false); p.expanded = true; p.emit(); };
  return (
    <div className="mini" ref={ref} data-testid="mini" style={{ left: x, top: y, width: w, height: h, touchAction: "none" }}
      onPointerDown={onDown("move")} onPointerMove={onMove} onPointerUp={onUp} onPointerCancel={onUp} onClick={open}>
      <div className="mstage">
        {n.audioOnly ? <img className="mart" src={n.item.thumbnail} alt="" /> : <VideoHost />}
        {n.loading && <div className="center-msg" style={{ pointerEvents: "none" }}><div className="spinner" /></div>}
        {n.error && <button className="mini-err" title={n.error} onClick={(e) => { e.stopPropagation(); p.play(n.item); }}><Icon name="refresh" /></button>}
      </div>
      <button className="mini-btn mini-play" data-testid="mini-play" aria-label={p.video.paused ? tr("চালান", "Play") : tr("থামান", "Pause")}
        onClick={(e) => { e.stopPropagation(); p.toggle(); }}><Icon name={p.video.paused ? "play" : "pause"} /></button>
      <button className="mini-btn mini-close" data-testid="mini-close" aria-label={tr("বন্ধ করুন", "Close")}
        onClick={(e) => { e.stopPropagation(); p.stop(); }}><Icon name="close" size={22} /></button>
      <div className="line"><div style={{ width: `${dur ? Math.min(100, (t / dur) * 100) : 0}%` }} /></div>
      <div className="mini-handle" data-testid="mini-handle" title={tr("উপরে টেনে বড় করুন — পুরো স্ক্রিন পর্যন্ত", "Pull up to enlarge — all the way to full screen")}
        onPointerDown={onDown("handle")} onPointerMove={onMove} onPointerUp={onUp} onPointerCancel={onUp} onClick={(e) => e.stopPropagation()}><span /></div>
      <div className="mini-grip" data-testid="mini-grip" title={tr("কোণা টেনে ছোট-বড় করুন — পুরো স্ক্রিন পর্যন্ত", "Drag the corner to resize — all the way to full screen")}
        onPointerDown={onDown("resize")} onPointerMove={onMove} onPointerUp={onUp} onPointerCancel={onUp} onClick={(e) => e.stopPropagation()} />
    </div>
  );
}
