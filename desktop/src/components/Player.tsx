// Watch page (YouTube-website layout: big player + details on the left, "Up next" on the right)
// and the floating mini player. Both host the SAME <video> element (player.video), so moving
// between them never interrupts playback (background play while browsing).
//
// 1.0.4 (owner's Mac + Windows test): the player controls are drawn by us on top of the video
// and shown by JavaScript on mouse movement (not only by a CSS :hover, which the system web
// views did not apply over the video layer). Every option lives inside the player itself — the
// settings panel opens INSIDE the video, so it also works in full screen.
import { useEffect, useRef, useState } from "react";
import { Icon } from "./Icon";
import { ErrorBox, VideoRow, openMenu, toast } from "./common";
import { player, availableHeights, audioTracks } from "../lib/player";
import { formatDuration } from "../lib/innertube";
import type { VideoItem, WatchExtras } from "../lib/innertube";
import * as yt from "../lib/innertube";
import { tr, num } from "../lib/i18n";
import { isFavorite, isSubscribed, settings, toggleFavorite, toggleSubscribe, useStore } from "../lib/store";
import { nav } from "../lib/nav";
import { startDownload } from "../lib/services";
import { Comments } from "./Comments";

export function usePlayer() {
  const [, f] = useState(0);
  useEffect(() => player.subscribe(() => f((n) => n + 1)), []);
  return player;
}

/** Theater mode (wide player) — remembered for the session, like YouTube's "t". */
export const view = { theater: false, subs: new Set<() => void>(), set(t: boolean) { this.theater = t; this.subs.forEach((f) => f()); } };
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
function toggleFs() {
  if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
  else stageEl()?.requestFullscreen?.().catch(() => {});
}
function minimise() { if (document.fullscreenElement) document.exitFullscreen().catch(() => {}); player.expanded = false; player.emit(); }

const SPEEDS = [0.25, 0.5, 0.75, 1, 1.25, 1.5, 1.75, 2];
type Panel = null | "main" | "quality" | "speed" | "audio" | "sleep";
const SLEEP = [0, 5, 10, 15, 30, 45, 60, 90, -1];
const mmss = (ms: number) => { const s = Math.ceil(ms / 1000); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`; };
export const sleepLabel = (p: { sleepAt: number | "end" | null; sleepLeft: () => number }) => p.sleepAt === "end" ? tr("ভিডিও শেষে", "End of video") : p.sleepAt ? num(mmss(p.sleepLeft())) : tr("বন্ধ", "Off");

/** Settings panel inside the video (gear button): quality, speed, audio language, audio only, repeat, autoplay. */
function SettingsPanel({ panel, setPanel }: { panel: Panel; setPanel: (p: Panel) => void }) {
  const p = usePlayer(); const s = useStore(settings); const n = p.now; const info = n?.info;
  if (!panel || !n) return null;
  const v = p.video;
  const heights = info ? availableHeights(info) : [];
  const tracks = info ? audioTracks(info) : [];
  const playing = p.playingHeight();
  const qLabel = n.height ? `${num(n.height)}p` : tr("অটো", "Auto") + (playing ? ` (${num(playing)}p)` : "");
  const back = <button className="sp-head" onClick={() => setPanel("main")}><Icon name="back" size={18} />{panel === "quality" ? tr("কোয়ালিটি", "Quality") : panel === "speed" ? tr("গতি", "Playback speed") : panel === "sleep" ? tr("স্লিপ টাইমার", "Sleep timer") : tr("অডিও ভাষা", "Audio language")}</button>;
  return (
    <div className="spanel" onClick={(e) => e.stopPropagation()} onMouseDown={(e) => e.stopPropagation()}>
      {panel === "main" && <>
        {!n.audioOnly && <button className="sp-row" onClick={() => setPanel("quality")}><Icon name="hd" size={20} /><span className="grow">{tr("কোয়ালিটি", "Quality")}</span><span className="sp-val">{qLabel}</span><Icon name="chevron" size={18} /></button>}
        <button className="sp-row" onClick={() => setPanel("speed")}><Icon name="speed" size={20} /><span className="grow">{tr("গতি", "Playback speed")}</span><span className="sp-val">{v.playbackRate === 1 ? tr("স্বাভাবিক", "Normal") : `${num(v.playbackRate)}×`}</span><Icon name="chevron" size={18} /></button>
        {tracks.length > 0 && <button className="sp-row" onClick={() => setPanel("audio")}><Icon name="language" size={20} /><span className="grow">{tr("অডিও ভাষা", "Audio language")}</span><Icon name="chevron" size={18} /></button>}
        <button className="sp-row" onClick={() => p.setAudioOnly(!n.audioOnly)}><Icon name="headphones" size={20} /><span className="grow">{tr("শুধু অডিও", "Audio only")}</span><span className={`switch sm${n.audioOnly ? " on" : ""}`} /></button>
        <button className="sp-row" onClick={() => { p.repeatOne = !p.repeatOne; p.emit(); }}><Icon name="repeat" size={20} /><span className="grow">{tr("রিপিট", "Repeat")}</span><span className={`switch sm${p.repeatOne ? " on" : ""}`} /></button>
        <button className="sp-row" onClick={() => settings.set((x) => ({ ...x, autoplay: !x.autoplay }))}><Icon name="autoplay" size={20} /><span className="grow">{tr("অটোপ্লে (পরের ভিডিও)", "Autoplay next video")}</span><span className={`switch sm${s.autoplay ? " on" : ""}`} /></button>
        <button className="sp-row" onClick={() => setPanel("sleep")}><Icon name="timer" size={20} /><span className="grow">{tr("স্লিপ টাইমার", "Sleep timer")}</span><span className="sp-val">{sleepLabel(p)}</span><Icon name="chevron" size={18} /></button>
      </>}
      {panel === "sleep" && <>{back}
        {SLEEP.map((m) => { const on = m === 0 ? p.sleepAt === null : m < 0 ? p.sleepAt === "end" : false;
          return <button key={m} className={`sp-row${on ? " on" : ""}`} onClick={() => { p.setSleep(m); setPanel(null); toast(m === 0 ? tr("স্লিপ টাইমার বন্ধ", "Sleep timer off") : m < 0 ? tr("এই ভিডিও শেষ হলে থেমে যাবে", "Playback pauses when this video ends") : tr(`${num(m)} মিনিট পরে থেমে যাবে`, `Playback pauses in ${m} min`)); }}>
            <span className="tick">{on && <Icon name="check" size={18} />}</span><span className="grow">{m === 0 ? tr("বন্ধ", "Off") : m < 0 ? tr("ভিডিও শেষে", "End of video") : tr(`${num(m)} মিনিট`, `${m} minutes`)}</span></button>; })}
      </>}
      {panel === "quality" && <>{back}
        <button className={`sp-row${n.height === 0 ? " on" : ""}`} onClick={() => { p.setQuality(0); setPanel(null); }}><span className="tick">{n.height === 0 && <Icon name="check" size={18} />}</span><span className="grow">{tr("অটো (নেটওয়ার্ক অনুযায়ী)", "Auto (follows your connection)")}</span></button>
        {heights.map((h) => <button key={h} className={`sp-row${n.height === h ? " on" : ""}`} onClick={() => { p.setQuality(h); setPanel(null); }}><span className="tick">{n.height === h && <Icon name="check" size={18} />}</span><span className="grow">{num(h)}p{h >= 720 && <sup className="hdtag">{h >= 2160 ? "4K" : "HD"}</sup>}</span></button>)}
      </>}
      {panel === "speed" && <>{back}
        {SPEEDS.map((x) => <button key={x} className={`sp-row${v.playbackRate === x ? " on" : ""}`} onClick={() => { v.playbackRate = x; settings.set((st) => ({ ...st, speed: x })); setPanel(null); }}><span className="tick">{v.playbackRate === x && <Icon name="check" size={18} />}</span><span className="grow">{x === 1 ? tr("স্বাভাবিক", "Normal") : `${num(x)}×`}</span></button>)}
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
    const mv = (e: MouseEvent) => setDrag(at(e.clientX).t);
    const up = (e: MouseEvent) => { p.seek(at(e.clientX).t); setDrag(null); };
    window.addEventListener("mousemove", mv); window.addEventListener("mouseup", up);
    return () => { window.removeEventListener("mousemove", mv); window.removeEventListener("mouseup", up); };
  }, [drag !== null]);
  const shown = drag ?? t;
  const pct = (x: number) => `${dur ? Math.min(100, (x / dur) * 100) : 0}%`;
  return (
    <div className={`seek${drag !== null ? " drag" : ""}`} ref={ref}
      onMouseMove={(e) => setHover(at(e.clientX))} onMouseLeave={() => setHover(null)}
      onMouseDown={(e) => { if (e.button === 0) { e.preventDefault(); setDrag(at(e.clientX).t); } }}>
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

/** The player: video + our own controls on top (shown on mouse movement, always while paused). */
function Stage() {
  const p = usePlayer(); const n = p.now!; const vw = useView(); const s = useStore(settings);
  const { t, dur } = useTime(); const v = p.video;
  const [active, setActive] = useState(true);
  const [panel, setPanel] = useState<Panel>(null);
  useEffect(() => { if (p.sleptAt && Date.now() - p.sleptAt < 3000) toast(tr("স্লিপ টাইমার: ভিডিও থামানো হয়েছে", "Sleep timer: playback paused")); }, [p.sleptAt]);
  const [fs, setFs] = useState(!!document.fullscreenElement);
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
  const paused = v.paused;
  const show = active || paused || !!panel || n.loading || !!n.error;
  const info = n.info;
  const dl = (e: React.MouseEvent) => {
    const hs = info ? availableHeights(info).filter((h) => h <= 2160) : [1080, 720, 480, 360];
    openMenu(e, [{ label: tr("ভিডিও (MP4)", "Video (MP4)"), header: true }, ...hs.map((h) => ({ label: `${num(h)}p`, icon: "video", action: () => startDownload(n.item, "video", h, info ?? undefined) })),
      { label: tr("অডিও", "Audio"), header: true },
      { label: "MP3 (192 kbps)", icon: "mp3", action: () => startDownload(n.item, "mp3", 0, info ?? undefined) },
      { label: "M4A (AAC)", icon: "headphones", action: () => startDownload(n.item, "m4a", 0, info ?? undefined) }]);
  };
  return (
    <div ref={stageRef} className={`stage${n.audioOnly ? " audio" : ""}${show ? " show" : " idle"}${size}`} onMouseMove={wake} onMouseEnter={wake} onMouseLeave={() => { if (!paused) setActive(false); }}>
      <VideoHost />
      {n.audioOnly && <div className="art" style={{ backgroundImage: `url(${n.item.thumbnail})` }}><img src={n.item.thumbnail} alt="" /></div>}
      <div className="hit" onClick={onClick} />
      {(fs || vw.theater) && <div className="ptop"><div className="pt-title">{n.item.title}</div><div className="pt-sub">{n.item.channel}</div></div>}
      {n.loading && <div className="center-msg" style={{ pointerEvents: "none" }}><div className="spinner" /></div>}
      {!n.loading && !n.error && (paused || n.blocked) && <button className="bigplay" onClick={(e) => { e.stopPropagation(); p.toggle(); }} aria-label={tr("চালান", "Play")}><Icon name="play" /></button>}
      {flash && !paused && <div key={flash.k} className="flash"><Icon name={flash.icon} /></div>}
      {n.error && <div className="center-msg" style={{ background: "rgba(0,0,0,.72)" }}><div>{tr("ভিডিওটি চালানো যায়নি", "This video could not be played")}</div><div style={{ opacity: .7, fontSize: 13 }}>{n.error}</div>
        <button className="btn" onClick={() => p.play(n.item)}>{tr("আবার চেষ্টা করুন", "Try again")}</button></div>}
      <SettingsPanel panel={panel} setPanel={setPanel} />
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
          <button className={`pbtn opt-a${p.repeatOne ? " lit" : ""}`} onClick={() => { p.repeatOne = !p.repeatOne; p.emit(); toast(p.repeatOne ? tr("রিপিট চালু", "Repeat on") : tr("রিপিট বন্ধ", "Repeat off")); }} title={tr("রিপিট", "Repeat")}><Icon name="repeat" /></button>
          <button className={`pbtn opt-a${n.audioOnly ? " lit" : ""}`} onClick={() => p.setAudioOnly(!n.audioOnly)} title={n.audioOnly ? tr("ভিডিও দেখুন", "Show video") : tr("শুধু অডিও", "Audio only")}><Icon name={n.audioOnly ? "video" : "headphones"} /></button>
          <button className="pbtn opt-a" onClick={dl} title={tr("ডাউনলোড", "Download")}><Icon name="download" /></button>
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
  const p = usePlayer(); const n = p.now; const vw = useView();
  const [extras, setExtras] = useState<WatchExtras | null>(null);
  const [upNext, setUpNext] = useState<VideoItem[]>([]);
  const [descOpen, setDescOpen] = useState(false);
  const id = n?.item.id;
  useEffect(() => {
    if (!n) return; setExtras(null); setDescOpen(false);
    document.querySelector(".watch")?.scrollTo({ top: 0 });
    if (!n.item.isMusic) yt.next(n.item.id).then(setExtras).catch(() => {});
    p.related(n.item).then(setUpNext);
  }, [id]);
  if (!n) return null;
  const item = n.item; const fav = isFavorite(item.id);
  const chId = extras?.channelId ?? item.channelId;
  const sub = isSubscribed(chId);
  const queueRest = p.queue.slice(p.index + 1);
  const list = queueRest.length ? queueRest : upNext;
  const dlMenu = (e: React.MouseEvent) => {
    const hs = n.info ? availableHeights(n.info).filter((h) => h <= 2160) : [1080, 720, 480, 360];
    openMenu(e, [{ label: tr("ভিডিও (MP4)", "Video (MP4)"), header: true }, ...hs.map((h) => ({ label: `${num(h)}p`, icon: "video", action: () => startDownload(item, "video", h, n.info ?? undefined) })),
      { label: tr("অডিও", "Audio"), header: true },
      { label: "MP3 (192 kbps)", icon: "mp3", action: () => startDownload(item, "mp3", 0, n.info ?? undefined) },
      { label: "M4A (AAC)", icon: "headphones", action: () => startDownload(item, "m4a", 0, n.info ?? undefined) }]);
  };
  const stage = <Stage />;
  return (
    <div className={`watch${vw.theater ? " theater" : ""}`}>
      {vw.theater && <div className="theater-box">{stage}</div>}
      <div className="watch-cols">
        <div className="watch-primary">
          {!vw.theater && stage}
          <div className="vtitle selectable">{item.title}</div>
          <div className="owner-row">
            {extras?.channelAvatar ? <img className="avatar" src={extras.channelAvatar} alt="" /> : <div className="avatar" />}
            <div className="owner" style={{ cursor: chId ? "pointer" : undefined }} onClick={() => chId && (p.expanded = false, p.emit(), nav.go({ name: "channel", id: chId, title: item.channel }))}>
              <div className="on">{extras?.channelName ?? item.channel}</div>
              <div className="vsub">{extras?.subscribersText ?? ""}</div>
            </div>
            {chId && <button className={`btn${sub ? "" : " primary"}`} onClick={() => toggleSubscribe({ id: chId, name: extras?.channelName ?? item.channel, avatar: extras?.channelAvatar })}>{sub ? tr("সাবস্ক্রাইব করা হয়েছে", "Subscribed") : tr("সাবস্ক্রাইব", "Subscribe")}</button>}
            <span className="grow" />
            <div className="actions">
              <button className="btn" onClick={() => toggleFavorite(item)}><Icon name={fav ? "heart" : "heartOutline"} />{tr("পছন্দের", "Favourite")}</button>
              <button className="btn" onClick={() => { navigator.clipboard?.writeText(`https://youtu.be/${item.id}`); toast(tr("লিংক কপি হয়েছে", "Link copied")); }}><Icon name="share" />{tr("শেয়ার", "Share")}</button>
              <button className="btn" onClick={dlMenu}><Icon name="download" />{tr("ডাউনলোড", "Download")}</button>
            </div>
          </div>
          <div className={`desc${descOpen ? " open" : ""}`} onClick={() => setDescOpen(!descOpen)}>
            <div className="desc-meta">{[n.info ? `${num(n.info.viewCount.toLocaleString())} ${tr("বার দেখা হয়েছে", "views")}` : null, extras?.publishedText].filter(Boolean).join("  ·  ")}</div>
            {n.info?.description ? <div className="desc-text selectable">{n.info.description}</div> : null}
            {n.info?.description && <div className="desc-more">{descOpen ? tr("কম দেখান", "Show less") : tr("…আরও দেখুন", "...more")}</div>}
          </div>
          {!item.isMusic && <Comments videoId={item.id} />}
        </div>
        <div className="watch-secondary">
          <div className="upnext-head">{queueRest.length ? tr("কিউ", "Up next in queue") : tr("পরবর্তী ভিডিও", "Up next")}</div>
          {n.error && !list.length ? <ErrorBox msg={n.error} /> : null}
          <div className="row-list compact">
            {list.slice(0, 30).map((v) => <VideoRow key={v.id} v={v} square={!!v.isMusic} onPlay={() => p.play(v, queueRest.length ? p.queue : [...p.queue.slice(0, p.index + 1), ...list], { audioOnly: n.audioOnly, expand: true })} />)}
          </div>
        </div>
      </div>
    </div>
  );
}

/** Floating mini player (bottom-right, like YouTube): video, title, play/pause, next, close, red progress line. */
export function MiniPlayer() {
  const p = usePlayer(); const { t, dur } = useTime(); const n = p.now;
  if (!n || p.expanded) return null;
  return (
    <div className="mini glass" onClick={() => { p.expanded = true; p.emit(); }}>
      {!n.audioOnly && <div className="mstage"><VideoHost />{n.loading && <div className="center-msg" style={{ pointerEvents: "none" }}><div className="spinner" /></div>}</div>}
      <div className="line"><div style={{ width: `${dur ? (t / dur) * 100 : 0}%` }} /></div>
      <div className="mrow">
        {n.audioOnly && <img src={n.item.thumbnail} alt="" />}
        <div className="grow"><div className="t">{n.item.title}</div><div className="s">{n.error ? <span className="err">{n.error}</span> : n.item.channel}</div></div>
        <button className="icon-btn" onClick={(e) => { e.stopPropagation(); p.toggle(); }}><Icon name={p.video.paused ? "play" : "pause"} /></button>
        <button className="icon-btn" onClick={(e) => { e.stopPropagation(); p.next(); }}><Icon name="next" /></button>
        <button className="icon-btn" onClick={(e) => { e.stopPropagation(); p.stop(); }}><Icon name="close" /></button>
      </div>
    </div>
  );
}
