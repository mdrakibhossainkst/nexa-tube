// Full player page and floating mini player. Both host the SAME <video> element (player.video),
// so moving between them never interrupts playback (background play while browsing).
import { useEffect, useRef, useState } from "react";
import { Icon } from "./Icon";
import { ErrorBox, VideoRow, openMenu, toast, MenuItem } from "./common";
import { player, availableHeights, audioTracks } from "../lib/player";
import { formatDuration } from "../lib/innertube";
import type { VideoItem, WatchExtras } from "../lib/innertube";
import * as yt from "../lib/innertube";
import { tr, num } from "../lib/i18n";
import { isFavorite, isSubscribed, settings, toggleFavorite, toggleSubscribe } from "../lib/store";
import { nav } from "../lib/nav";
import { startDownload } from "../lib/services";

export function usePlayer() {
  const [, f] = useState(0);
  useEffect(() => player.subscribe(() => f((n) => n + 1)), []);
  return player;
}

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
function VideoHost({ className }: { className?: string }) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = ref.current; if (el) el.appendChild(player.video);
    // park the element (still in the document, keeps playing) when this host goes away
    return () => { document.getElementById("video-park")?.appendChild(player.video); };
  }, []);
  return <div ref={ref} className={className} style={{ width: "100%", height: "100%" }} onClick={() => player.toggle()} onDoubleClick={() => toggleFs()} />;
}

function toggleFs() {
  const stage = document.querySelector(".player-page .stage") as HTMLElement | null;
  if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
  else stage?.requestFullscreen?.().catch(() => {});
}

function Controls() {
  const p = usePlayer(); const { t, dur, buf } = useTime(); const v = p.video;
  const [fs, setFs] = useState(!!document.fullscreenElement);
  useEffect(() => { const h = () => setFs(!!document.fullscreenElement); document.addEventListener("fullscreenchange", h); return () => document.removeEventListener("fullscreenchange", h); }, []);
  const seekAt = (e: React.MouseEvent<HTMLDivElement>) => { const r = e.currentTarget.getBoundingClientRect(); p.seek(((e.clientX - r.left) / r.width) * dur); };
  const info = p.now?.info;
  const qualityMenu = (e: React.MouseEvent) => {
    if (!info) return;
    const items: MenuItem[] = [{ label: tr("ভিডিও কোয়ালিটি", "Video quality"), header: true },
      ...availableHeights(info).map((h) => ({ label: `${num(h)}p`, on: p.now?.height === h, action: () => p.setQuality(h) }))];
    const tracks = audioTracks(info);
    if (tracks.length) items.push({ label: tr("অডিও ভাষা", "Audio language"), header: true }, ...tracks.map((a) => ({ label: a.name + (a.original ? tr(" (মূল)", " (original)") : ""), action: () => p.setAudioTrack(a.id) })));
    openMenu(e, items);
  };
  const speedMenu = (e: React.MouseEvent) => openMenu(e, [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2].map((s) => ({ label: s === 1 ? tr("স্বাভাবিক", "Normal") : `${num(s)}×`, on: v.playbackRate === s, action: () => { v.playbackRate = s; settings.set((x) => ({ ...x, speed: s })); } })));
  return (
    <div className="controls" onClick={(e) => e.stopPropagation()}>
      <div className="seek" onClick={seekAt}>
        <div className="buf" style={{ width: `${dur ? (buf / dur) * 100 : 0}%` }} />
        <div className="pos" style={{ width: `${dur ? (t / dur) * 100 : 0}%` }} />
        <div className="knob" style={{ left: `${dur ? (t / dur) * 100 : 0}%` }} />
      </div>
      <div className="ctl-row">
        <button className="icon-btn" onClick={() => p.previous()} title={tr("আগের", "Previous")}><Icon name="prev" /></button>
        <button className="icon-btn" onClick={() => p.toggle()} title={tr("চালান/থামান (Space)", "Play/Pause (Space)")}><Icon name={v.paused ? "play" : "pause"} /></button>
        <button className="icon-btn" onClick={() => p.next()} title={tr("পরের", "Next")}><Icon name="next" /></button>
        <button className="icon-btn" onClick={() => { v.muted = !v.muted; }}><Icon name={v.muted || v.volume === 0 ? "mute" : "volume"} /></button>
        <input type="range" min={0} max={1} step={0.02} value={v.muted ? 0 : v.volume} onChange={(e) => { v.muted = false; v.volume = +e.target.value; settings.set((s) => ({ ...s, volume: v.volume })); }} />
        <span className="time">{info?.isLive ? "LIVE" : `${num(formatDuration(t))} / ${num(formatDuration(dur))}`}</span>
        <span className="grow" />
        <button className="icon-btn" onClick={() => { p.repeatOne = !p.repeatOne; p.emit(); toast(p.repeatOne ? tr("রিপিট চালু", "Repeat on") : tr("রিপিট বন্ধ", "Repeat off")); }} style={{ color: p.repeatOne ? "var(--brand)" : undefined }}><Icon name="repeat" /></button>
        <button className="icon-btn" onClick={speedMenu} title={tr("গতি", "Speed")}><Icon name="speed" /></button>
        {!p.now?.audioOnly && <button className="icon-btn" onClick={qualityMenu} title={tr("কোয়ালিটি", "Quality")}><Icon name="hd" /></button>}
        <button className="icon-btn" onClick={() => p.setAudioOnly(!p.now?.audioOnly)} title={p.now?.audioOnly ? tr("ভিডিও দেখুন", "Show video") : tr("শুধু অডিও", "Audio only")}><Icon name={p.now?.audioOnly ? "video" : "headphones"} /></button>
        {!p.now?.audioOnly && <button className="icon-btn" onClick={toggleFs} title={tr("ফুল স্ক্রিন (F)", "Full screen (F)")}><Icon name={fs ? "fullscreenExit" : "fullscreen"} /></button>}
      </div>
    </div>
  );
}

function Stage() {
  const p = usePlayer(); const n = p.now!;
  return (
    <div className={`stage${n.audioOnly ? " audio" : ""}${p.video.paused ? " paused" : ""}`}>
      <VideoHost />
      {n.audioOnly && <div className="art" style={{ backgroundImage: `url(${n.item.thumbnail})` }} onClick={() => p.toggle()}><img src={n.item.thumbnail} alt="" /></div>}
      {n.loading && <div className="center-msg" style={{ pointerEvents: "none" }}><div className="spinner" /></div>}
      {n.error && <div className="center-msg" style={{ background: "rgba(0,0,0,.7)" }}><div>{tr("ভিডিওটি চালানো যায়নি", "This video could not be played")}</div><div style={{ opacity: .7, fontSize: 13 }}>{n.error}</div>
        <button className="btn" onClick={() => p.play(n.item)}>{tr("আবার চেষ্টা করুন", "Try again")}</button></div>}
      <Controls />
    </div>
  );
}

export function PlayerPage() {
  const p = usePlayer(); const n = p.now;
  const [extras, setExtras] = useState<WatchExtras | null>(null);
  const [upNext, setUpNext] = useState<VideoItem[]>([]);
  const [descOpen, setDescOpen] = useState(false);
  const id = n?.item.id;
  useEffect(() => {
    if (!n) return; setExtras(null); setDescOpen(false);
    if (!n.item.isMusic) yt.next(n.item.id).then(setExtras).catch(() => {});
    p.related(n.item).then(setUpNext);
  }, [id]);
  useEffect(() => {
    const k = (e: KeyboardEvent) => {
      if ((e.target as HTMLElement)?.tagName === "INPUT") return;
      if (e.code === "Space" || e.key === "k") { e.preventDefault(); p.toggle(); }
      else if (e.key === "ArrowRight") p.seek(p.video.currentTime + 5);
      else if (e.key === "ArrowLeft") p.seek(p.video.currentTime - 5);
      else if (e.key === "f") toggleFs();
      else if (e.key === "Escape" && !document.fullscreenElement) { p.expanded = false; p.emit(); }
    };
    window.addEventListener("keydown", k); return () => window.removeEventListener("keydown", k);
  }, []);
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
  return (
    <div className="player-page">
      <div className="player-head">
        <button className="icon-btn" onClick={() => { p.expanded = false; p.emit(); }} title={tr("ছোট করুন (Esc)", "Minimise (Esc)")}><Icon name="down" /></button>
        <div className="grow" style={{ fontWeight: 600, whiteSpace: "nowrap", overflow: "hidden", textOverflow: "ellipsis" }}>{item.title}</div>
        <button className="icon-btn" onClick={() => p.stop()} title={tr("বন্ধ করুন", "Close")}><Icon name="close" /></button>
      </div>
      <div className="player-body">
        <div>
          <Stage />
          <div className="vtitle selectable">{item.title}</div>
          <div className="vsub">{[n.info ? `${num(n.info.viewCount.toLocaleString())} ${tr("বার দেখা হয়েছে", "views")}` : null, extras?.publishedText].filter(Boolean).join(" · ")}</div>
          <div className="chan-row">
            {extras?.channelAvatar && <img className="avatar" src={extras.channelAvatar} alt="" />}
            <div className="grow" style={{ cursor: chId ? "pointer" : undefined }} onClick={() => chId && (p.expanded = false, p.emit(), nav.go({ name: "channel", id: chId, title: item.channel }))}>
              <div style={{ fontWeight: 700 }}>{extras?.channelName ?? item.channel}</div>
              <div className="vsub">{extras?.subscribersText ?? ""}</div>
            </div>
            {chId && <button className={`btn${sub ? "" : " primary"}`} onClick={() => toggleSubscribe({ id: chId, name: extras?.channelName ?? item.channel, avatar: extras?.channelAvatar })}>{sub ? tr("সাবস্ক্রাইব করা হয়েছে", "Subscribed") : tr("সাবস্ক্রাইব", "Subscribe")}</button>}
          </div>
          <div className="actions">
            <button className="btn" onClick={() => toggleFavorite(item)}><Icon name={fav ? "heart" : "heartOutline"} />{fav ? tr("পছন্দের", "Favourite") : tr("পছন্দে যোগ", "Favourite")}</button>
            <button className="btn" onClick={dlMenu}><Icon name="download" />{tr("ডাউনলোড", "Download")}</button>
            <button className="btn" onClick={() => { navigator.clipboard?.writeText(`https://youtu.be/${item.id}`); toast(tr("লিংক কপি হয়েছে", "Link copied")); }}><Icon name="share" />{tr("লিংক কপি", "Copy link")}</button>
            <button className="btn" onClick={() => { settings.set((s) => ({ ...s, autoplay: !s.autoplay })); }}><Icon name="autoplay" />{tr("অটোপ্লে", "Autoplay")}: {settings.value.autoplay ? tr("চালু", "On") : tr("বন্ধ", "Off")}</button>
          </div>
          {n.info?.description && <div className={`desc${descOpen ? " open" : ""}`} onClick={() => setDescOpen(!descOpen)}>{n.info.description}</div>}
        </div>
        <div>
          <div className="section-title" style={{ marginTop: 0 }}>{queueRest.length ? tr("কিউ", "Up next in queue") : tr("পরবর্তী ভিডিও", "Up next")}</div>
          {n.error && !list.length ? <ErrorBox msg={n.error} /> : null}
          <div className="row-list">
            {list.slice(0, 30).map((v) => <VideoRow key={v.id} v={v} square={!!v.isMusic} onPlay={() => p.play(v, queueRest.length ? p.queue : [...p.queue.slice(0, p.index + 1), ...list], { audioOnly: n.audioOnly, expand: true })} />)}
          </div>
        </div>
      </div>
    </div>
  );
}

/** Floating mini player (bottom-right, like YouTube): video, title, play/pause, close, red progress line. */
export function MiniPlayer() {
  const p = usePlayer(); const { t, dur } = useTime(); const n = p.now;
  if (!n || p.expanded) return null;
  return (
    <div className="mini glass" onClick={() => { p.expanded = true; p.emit(); }}>
      {!n.audioOnly && <div className="stage"><VideoHost />{n.loading && <div className="center-msg" style={{ pointerEvents: "none" }}><div className="spinner" /></div>}</div>}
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
