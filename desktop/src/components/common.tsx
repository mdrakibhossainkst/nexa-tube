import { ReactNode, useEffect, useRef, useState } from "react";
import { Icon } from "./Icon";
import type { StreamInfo, VideoItem } from "../lib/innertube";
import * as yt from "../lib/innertube";
import { formatDuration } from "../lib/innertube";
import { tr, num } from "../lib/i18n";
import { nav } from "../lib/nav";
import { player } from "../lib/player";
import { addToPlaylist, hideVideo, isFavorite, isWatchLater, library, newPlaylist, toggleFavorite, toggleWatchLater } from "../lib/store";
import { DlOption, downloadOptions, startDownload } from "../lib/services";
import { shareVideo } from "../lib/watchurl";

// ------------------------------------------------------------------ toast
let toastSet: ((s: string | null) => void) | null = null;
export function toast(msg: string) { toastSet?.(msg); }
export function ToastHost() {
  const [msg, setMsg] = useState<string | null>(null);
  useEffect(() => { toastSet = setMsg; return () => { toastSet = null; }; }, []);
  useEffect(() => { if (!msg) return; const t = setTimeout(() => setMsg(null), 2200); return () => clearTimeout(t); }, [msg]);
  return msg ? <div className="toast">{msg}</div> : null;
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
    <div className="menu" style={{ left: Math.max(10, x), top: Math.max(10, y), width: w, maxHeight: window.innerHeight - 20, overflowY: "auto" }} onClick={(e) => e.stopPropagation()}>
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
    { label: isWatchLater(item.id) ? tr("পরে দেখুন থেকে সরান", "Remove from Watch Later") : tr("পরে দেখুনে যোগ করুন", "Save to Watch Later"), icon: "watchLater", action: () => { toggleWatchLater(item); toast(isWatchLater(item.id) ? tr("পরে দেখুনে যোগ হয়েছে", "Saved to Watch Later") : tr("পরে দেখুন থেকে সরানো হয়েছে", "Removed from Watch Later")); } },
    { label: tr("প্লেলিস্টে যোগ করুন", "Add to playlist"), icon: "playlistAdd", action: () => playlistPicker(item) },
    { label: tr("শেয়ার (লিংক কপি)", "Share (copy link)"), icon: "share", action: async () => { const r = await shareVideo(item).catch(() => null); if (r === "copied") toast(tr("লিংক কপি হয়েছে", "Link copied")); } },
    { label: tr("ডাউনলোড…", "Download…"), icon: "download", action: () => openDownload(item) },
    { label: tr("MP3 হিসেবে ডাউনলোড", "Download as MP3"), icon: "mp3", action: () => startDownload(item, "mp3") },
    ...(item.channelId ? [{ label: tr("চ্যানেলে যান", "Go to channel"), icon: "subs", action: () => nav.go({ name: "channel", id: item.channelId!, title: item.channel }) }] : []),
    { label: tr("আগ্রহী নই", "Not interested"), icon: "notInterested", action: () => { hideVideo(item.id); toast(tr("এই ভিডিও আর দেখানো হবে না", "You won't see this video again")); } },
  ];
}

let pickerSet: ((v: VideoItem | null) => void) | null = null;
export function playlistPicker(v: VideoItem) { pickerSet?.(v); }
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
        <button className="row" onClick={() => { if (!isWatchLater(v.id)) toggleWatchLater(v); toast(tr("পরে দেখুনে যোগ হয়েছে", "Saved to Watch Later")); setV(null); }}>
          <Icon name="watchLater" size={22} /><div className="grow"><div className="t">{tr("পরে দেখুন", "Watch Later")}</div><div className="s">{num((library.value.watchLater ?? []).length)} {tr("টি ভিডিও", "videos")}</div></div>
          {isWatchLater(v.id) && <Icon name="check" size={20} />}
        </button>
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

// ------------------------------------------------------------------ download dialog (1.0.11)
let dlSet: ((x: { item: VideoItem; info?: StreamInfo } | null) => void) | null = null;
/** Opens the download dialog: every resolution the video has (incl. 1440p / 2160p) with its size, plus audio. */
export function openDownload(item: VideoItem, info?: StreamInfo | null) { dlSet?.({ item, info: info ?? undefined }); }
const mb = (b: number) => b >= 1073741824 ? `${num((b / 1073741824).toFixed(2))} GB` : `${num(Math.max(0.1, b / 1048576).toFixed(b < 10485760 ? 1 : 0))} MB`;
export function DownloadHost() {
  const [x, setX] = useState<{ item: VideoItem; info?: StreamInfo } | null>(null);
  const [opts, setOpts] = useState<DlOption[] | null>(null); const [err, setErr] = useState<string | null>(null);
  useEffect(() => { dlSet = setX; return () => { dlSet = null; }; }, []);
  useEffect(() => {
    if (!x) return; setOpts(null); setErr(null); let live = true;
    (x.info ? Promise.resolve(x.info) : yt.player(x.item.id)).then((info) => { if (live) { setX((c) => c && { ...c, info }); setOpts(downloadOptions(info)); } })
      .catch((e) => live && setErr(String(e?.message ?? e)));
    return () => { live = false; };
  }, [x?.item.id]);
  if (!x) return null;
  const pick = (o: DlOption) => { startDownload(x.item, o.kind, o.height, x.info, o); toast(tr("ডাউনলোড শুরু হয়েছে", "Download started")); setX(null); };
  const vids = opts?.filter((o) => o.kind === "video") ?? []; const auds = opts?.filter((o) => o.kind !== "video") ?? [];
  const tag = (h: number) => h >= 4320 ? "8K" : h >= 2160 ? "4K" : h >= 1440 ? "QHD" : h >= 720 ? "HD" : null;
  return (
    <div className="scrim" onMouseDown={(e) => { if (e.target === e.currentTarget) setX(null); }}>
      <div className="dialog dl-dialog" role="dialog">
        <h2>{tr("ডাউনলোড", "Download")}</h2>
        <div className="dl-sub">{x.item.title}</div>
        {err ? <p className="err" style={{ padding: "0 24px" }}>{err}</p> : !opts ? <div className="center"><div className="spinner dark" /></div> : <>
          <div className="dl-h">{tr("ভিডিও", "Video")}</div>
          {vids.map((o) => <button key={o.height} className="dl-opt" onClick={() => pick(o)}>
            <Icon name="video" /><b>{num(o.height)}p{o.fps > 30 ? num(o.fps) : ""}</b>{tag(o.height) && <span className="tag">{tag(o.height)}</span>}
            <span className="fmt">{o.container === "webm" ? "WebM" : "MP4"}</span><span className="size">≈ {mb(o.size)}</span></button>)}
          {!vids.length && <p style={{ padding: "0 24px" }}>{tr("কোনো ভিডিও পাওয়া যায়নি", "No video streams found")}</p>}
          <div className="dl-h">{tr("অডিও", "Audio")}</div>
          {auds.map((o) => <button key={o.kind} className="dl-opt" onClick={() => pick(o)}>
            <Icon name={o.kind === "mp3" ? "mp3" : "headphones"} /><b>{o.kind === "mp3" ? "MP3" : "M4A"}</b><span className="fmt">{o.kind === "mp3" ? "192 kbps" : "AAC"}</span><span className="size">≈ {mb(o.size)}</span></button>)}
        </>}
        <div className="btns"><button className="btn" onClick={() => setX(null)}>{tr("বাতিল", "Cancel")}</button></div>
      </div>
    </div>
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
        <img src={v.thumbnail} loading="lazy" decoding="async" alt="" onError={(e) => { (e.target as HTMLImageElement).src = `https://i.ytimg.com/vi/${v.id}/mqdefault.jpg`; }} />
        {v.isLive ? <span className="badge live">LIVE</span> : v.durationSec > 0 ? <span className="badge">{num(v.durationText ?? formatDuration(v.durationSec))}</span> : null}
      </div>
      <div className="meta">
        {v.channelAvatar ? <img className="avatar" src={v.channelAvatar} alt="" loading="lazy" decoding="async" /> : null}
        <div className="grow">
          <div className="t">{v.title}</div>
          <div className="s">{[v.channel, v.viewsText, v.publishedText].filter(Boolean).join(" · ")}</div>
        </div>
        <button className="icon-btn card-more" onClick={(e) => { e.stopPropagation(); openMenu(e, videoMenu(v)); }} aria-label={tr("আরও", "More")}><Icon name="more" size={24} /></button>
      </div>
    </div>
  );
}

export function VideoGrid({ items }: { items: VideoItem[] }) {
  return <div className="grid">{items.map((v) => <VideoCard key={v.id} v={v} list={items} />)}</div>;
}

export function VideoRow({ v, list, square, right, onPlay, active, index }: { v: VideoItem; list?: VideoItem[]; square?: boolean; right?: ReactNode; onPlay?: () => void; active?: boolean; index?: number }) {
  return (
    <div className={`row${active ? " now-playing" : ""}`} data-active={active ? "1" : undefined} onClick={onPlay ?? (() => player.play(v, list))} onContextMenu={(e) => { e.preventDefault(); openMenu(e, videoMenu(v)); }}>
      {index !== undefined && <span className="idx">{active ? <span className="eq" aria-label={tr("এখন চলছে", "Now playing")}><i /><i /><i /></span> : num(index + 1)}</span>}
      {square ? <img className="sq" src={v.thumbnail} alt="" loading="lazy" decoding="async" /> : (
        <div className="thumb"><img src={v.thumbnail} alt="" loading="lazy" decoding="async" />{v.durationSec > 0 && <span className="badge">{num(v.durationText ?? formatDuration(v.durationSec))}</span>}</div>
      )}
      <div className="grow">
        <div className="t">{v.title}</div>
        <div className="s">{[v.channel, v.album, v.viewsText].filter(Boolean).join(" · ")}</div>
      </div>
      {right}
      <button className="icon-btn card-more" onClick={(e) => { e.stopPropagation(); openMenu(e, videoMenu(v)); }} aria-label={tr("আরও", "More")}><Icon name="more" size={24} /></button>
    </div>
  );
}

/** 1.0.11: youtube.com-style grey placeholders while a grid loads. */
export function GridSkeleton({ n = 12, shorts = false }: { n?: number; shorts?: boolean }) {
  return (
    <div className={`${shorts ? "short-grid" : "grid"} skel-wrap`} aria-busy="true">
      {Array.from({ length: n }, (_, i) => shorts ? <div key={i}><div className="skel-short" /><div className="skel-line w90" style={{ marginTop: 10 }} /><div className="skel-line w40" /></div> : (
        <div key={i} className="card skel-card"><div className="thumb" /><div className="meta"><div className="skel-av" /><div className="grow"><div className="skel-line w90" /><div className="skel-line w60" /></div></div></div>
      ))}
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
