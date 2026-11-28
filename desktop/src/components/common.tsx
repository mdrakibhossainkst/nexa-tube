import { ReactNode, useEffect, useRef, useState } from "react";
import { Icon } from "./Icon";
import type { VideoItem } from "../lib/innertube";
import { formatDuration } from "../lib/innertube";
import { tr, num } from "../lib/i18n";
import { nav } from "../lib/nav";
import { player } from "../lib/player";
import { addToPlaylist, hideVideo, isFavorite, library, newPlaylist, toggleFavorite } from "../lib/store";
import { startDownload } from "../lib/services";

// ------------------------------------------------------------------ toast
let toastSet: ((s: string | null) => void) | null = null;
export function toast(msg: string) { toastSet?.(msg); }
export function ToastHost() {
  const [msg, setMsg] = useState<string | null>(null);
  useEffect(() => { toastSet = setMsg; return () => { toastSet = null; }; }, []);
  useEffect(() => { if (!msg) return; const t = setTimeout(() => setMsg(null), 2200); return () => clearTimeout(t); }, [msg]);
  return msg ? <div className="toast glass">{msg}</div> : null;
}

// ------------------------------------------------------------------ menus
export interface MenuItem { label: string; icon?: string; on?: boolean; header?: boolean; action?: () => void }
let menuSet: ((m: { x: number; y: number; items: MenuItem[] } | null) => void) | null = null;
export function openMenu(e: { clientX: number; clientY: number }, items: MenuItem[]) { menuSet?.({ x: e.clientX, y: e.clientY, items }); }
export function MenuHost() {
  const [m, setM] = useState<{ x: number; y: number; items: MenuItem[] } | null>(null);
  useEffect(() => { menuSet = setM; return () => { menuSet = null; }; }, []);
  useEffect(() => {
    if (!m) return;
    const close = () => setM(null);
    const t = setTimeout(() => { window.addEventListener("click", close); window.addEventListener("contextmenu", close); window.addEventListener("blur", close); }, 0);
    return () => { clearTimeout(t); window.removeEventListener("click", close); window.removeEventListener("contextmenu", close); window.removeEventListener("blur", close); };
  }, [m]);
  if (!m) return null;
  const h = m.items.length * 38 + 12, w = 250;
  const x = Math.min(m.x, window.innerWidth - w - 10), y = Math.min(m.y, window.innerHeight - h - 10);
  return (
    <div className="menu glass" style={{ left: Math.max(10, x), top: Math.max(10, y), width: w, maxHeight: window.innerHeight - 20, overflowY: "auto" }} onClick={(e) => e.stopPropagation()}>
      {m.items.map((it, i) => it.header ? <div key={i} className="hdr">{it.label}</div> : (
        <button key={i} className={it.on ? "on" : ""} onClick={() => { setM(null); it.action?.(); }}>
          {it.icon && <Icon name={it.icon} />}<span className="grow">{it.label}</span>{it.on && <Icon name="check" />}
        </button>
      ))}
    </div>
  );
}

export function videoMenu(item: VideoItem): MenuItem[] {
  const fav = isFavorite(item.id);
  return [
    { label: tr("প্লে করুন", "Play"), icon: "play", action: () => player.play(item) },
    { label: tr("শুধু অডিও চালান", "Play audio only"), icon: "headphones", action: () => player.play(item, undefined, { audioOnly: true, expand: false }) },
    { label: tr("পরে চালান (কিউতে যোগ)", "Play next"), icon: "next", action: () => { player.queue.splice(player.index + 1, 0, item); player.emit(); toast(tr("কিউতে যোগ হয়েছে", "Added to queue")); } },
    { label: fav ? tr("পছন্দ থেকে সরান", "Remove from favourites") : tr("পছন্দে যোগ করুন", "Add to favourites"), icon: fav ? "heart" : "heartOutline", action: () => toggleFavorite(item) },
    { label: tr("প্লেলিস্টে যোগ করুন", "Add to playlist"), icon: "playlistAdd", action: () => playlistPicker(item) },
    { label: tr("ভিডিও ডাউনলোড (MP4)", "Download video (MP4)"), icon: "download", action: () => startDownload(item, "video", 1080) },
    { label: tr("MP3 হিসেবে ডাউনলোড", "Download as MP3"), icon: "mp3", action: () => startDownload(item, "mp3") },
    ...(item.channelId ? [{ label: tr("চ্যানেলে যান", "Go to channel"), icon: "subs", action: () => nav.go({ name: "channel", id: item.channelId!, title: item.channel }) }] : []),
    { label: tr("আগ্রহী নই", "Not interested"), icon: "notInterested", action: () => { hideVideo(item.id); toast(tr("এই ভিডিও আর দেখানো হবে না", "You won't see this video again")); } },
  ];
}

let pickerSet: ((v: VideoItem | null) => void) | null = null;
function playlistPicker(v: VideoItem) { pickerSet?.(v); }
export function PlaylistPickerHost() {
  const [v, setV] = useState<VideoItem | null>(null);
  const [name, setName] = useState("");
  useEffect(() => { pickerSet = setV; return () => { pickerSet = null; }; }, []);
  if (!v) return null;
  const lists = library.value.playlists;
  return (
    <Dialog onClose={() => setV(null)}>
      <h2>{tr("প্লেলিস্টে যোগ করুন", "Add to playlist")}</h2>
      <div className="row-list" style={{ margin: "10px 0" }}>
        {lists.map((p) => (
          <button key={p.id} className="row" onClick={() => { addToPlaylist(p.id, v); toast(tr(`"${p.name}"-এ যোগ হয়েছে`, `Added to "${p.name}"`)); setV(null); }}>
            <Icon name="library" size={22} /><div className="grow"><div className="t">{p.name}</div><div className="s">{num(p.items.length)} {tr("টি ভিডিও", "videos")}</div></div>
          </button>
        ))}
      </div>
      <div style={{ display: "flex", gap: 8 }}>
        <input className="search-in" placeholder={tr("নতুন প্লেলিস্টের নাম", "New playlist name")} value={name} onChange={(e) => setName(e.target.value)}
          style={{ flex: 1, height: 40, borderRadius: 20, border: "1px solid var(--glass-line)", background: "var(--surface-hi)", padding: "0 14px", outline: "none" }} />
        <button className="btn primary" disabled={!name.trim()} onClick={() => { newPlaylist(name.trim(), v); toast(tr("প্লেলিস্ট তৈরি হয়েছে", "Playlist created")); setName(""); setV(null); }}>{tr("তৈরি করুন", "Create")}</button>
      </div>
    </Dialog>
  );
}

// ------------------------------------------------------------------ dialogs
export function Dialog({ children, onClose }: { children: ReactNode; onClose?: () => void }) {
  return (
    <div className="scrim" onMouseDown={(e) => { if (e.target === e.currentTarget) onClose?.(); }}>
      <div className="dialog">{children}</div>
    </div>
  );
}

// ------------------------------------------------------------------ cards
export function VideoCard({ v, list, onPlay }: { v: VideoItem; list?: VideoItem[]; onPlay?: () => void }) {
  const play = onPlay ?? (() => player.play(v, list));
  return (
    <div className="card" onClick={play} onContextMenu={(e) => { e.preventDefault(); openMenu(e, videoMenu(v)); }}>
      <div className="thumb">
        <img src={v.thumbnail} loading="lazy" alt="" onError={(e) => { (e.target as HTMLImageElement).src = `https://i.ytimg.com/vi/${v.id}/mqdefault.jpg`; }} />
        {v.isLive ? <span className="badge live">LIVE</span> : v.durationSec > 0 ? <span className="badge">{num(v.durationText ?? formatDuration(v.durationSec))}</span> : null}
      </div>
      <div className="meta">
        {v.channelAvatar ? <img className="avatar" src={v.channelAvatar} alt="" loading="lazy" /> : null}
        <div className="grow">
          <div className="t">{v.title}</div>
          <div className="s">{[v.channel, v.viewsText, v.publishedText].filter(Boolean).join(" · ")}</div>
        </div>
        <button className="icon-btn" style={{ width: 32, height: 32 }} onClick={(e) => { e.stopPropagation(); openMenu(e, videoMenu(v)); }}><Icon name="more" size={20} /></button>
      </div>
    </div>
  );
}

export function VideoGrid({ items }: { items: VideoItem[] }) {
  return <div className="grid">{items.map((v) => <VideoCard key={v.id} v={v} list={items} />)}</div>;
}

export function VideoRow({ v, list, square, right, onPlay }: { v: VideoItem; list?: VideoItem[]; square?: boolean; right?: ReactNode; onPlay?: () => void }) {
  return (
    <div className="row" onClick={onPlay ?? (() => player.play(v, list))} onContextMenu={(e) => { e.preventDefault(); openMenu(e, videoMenu(v)); }}>
      {square ? <img className="sq" src={v.thumbnail} alt="" loading="lazy" /> : (
        <div className="thumb"><img src={v.thumbnail} alt="" loading="lazy" />{v.durationSec > 0 && <span className="badge">{num(v.durationText ?? formatDuration(v.durationSec))}</span>}</div>
      )}
      <div className="grow">
        <div className="t">{v.title}</div>
        <div className="s">{[v.channel, v.album, v.viewsText].filter(Boolean).join(" · ")}</div>
      </div>
      {right}
      <button className="icon-btn" onClick={(e) => { e.stopPropagation(); openMenu(e, videoMenu(v)); }}><Icon name="more" size={20} /></button>
    </div>
  );
}

export function Loading() { return <div style={{ display: "flex", justifyContent: "center", padding: 60 }}><div className="spinner dark" /></div>; }
let lastAutoRetry = 0;
export function ErrorBox({ msg, retry }: { msg: string; retry?: () => void }) {
  // 1.0.4: a short network hiccup at start-up no longer leaves the error on screen — try again by
  // itself after 4 s (once) and whenever the connection comes back.
  const r = useRef(retry); r.current = retry;
  useEffect(() => {
    if (!retry) return;
    const t = setTimeout(() => { if (Date.now() - lastAutoRetry > 15000) { lastAutoRetry = Date.now(); r.current?.(); } }, 4000);
    const on = () => r.current?.();
    window.addEventListener("online", on);
    return () => { clearTimeout(t); window.removeEventListener("online", on); };
  }, [msg, !!retry]);
  return (
    <div className="empty">
      <Icon name="info" /><div>{msg}</div>
      {retry && <button className="btn" style={{ marginTop: 14 }} onClick={retry}><Icon name="refresh" />{tr("আবার চেষ্টা করুন", "Try again")}</button>}
    </div>
  );
}
export function Empty({ icon, text }: { icon: string; text: string }) { return <div className="empty"><Icon name={icon} /><div>{text}</div></div>; }
