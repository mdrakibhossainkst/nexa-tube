import { useEffect, useRef, useState } from "react";
import { Icon } from "../components/Icon";
import { Empty, ErrorBox, GridSkeleton, Loading, VideoCard, VideoGrid, VideoRow, openMenu, toast, videoMenu } from "../components/common";
import { usePlayer } from "../components/Player";
import * as yt from "../lib/innertube";
import type { ChannelItem, ChannelTab, MusicShelf, PlaylistItem, VideoItem } from "../lib/innertube";
import { FeedSource, homeSource, homeTopics, kidsOn, kidsTopics, querySource, shortsFeed, subsSource } from "../lib/feeds";
import { tr, num } from "../lib/i18n";
import { nav } from "../lib/nav";
import { player } from "../lib/player";
import { addSearch, isFavorite, isSubscribed, library, moveInPlaylist, newPlaylist, removeFromPlaylist, renamePlaylist, settings, toggleFavorite, toggleSubscribe, useStore } from "../lib/store";
import { accountCookie, accountHistory, accountHome, cancelDownload, NotSignedIn, removeDownload, savedCookie, startGoogleSignIn } from "../lib/services";
import { Comments } from "../components/Comments";
import { openPath, revealPath } from "../lib/bridge";
import { shareVideo } from "../lib/watchurl";

// Simple in-memory caches so switching tabs never reloads (like the Android app).
const cache: { home?: VideoItem[]; topic: Record<string, VideoItem[]>; subs?: VideoItem[]; music?: MusicShelf[]; quick?: VideoItem[]; shorts?: VideoItem[] } = { topic: {} };
export const homeState = { topic: null as string | null };

function useLoader<T>(key: string, load: () => Promise<T>, initial?: T) {
  const [data, setData] = useState<T | undefined>(initial);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const run = async () => { setBusy(true); setError(null); try { setData(await load()); } catch (e: any) { setError(e?.message ?? "Error"); } setBusy(false); };
  useEffect(() => { if (initial === undefined) run(); }, [key]);
  return { data, error, busy, reload: run };
}

// ------------------------------------------------------------------ 1.0.5: endless feeds (keep loading while you scroll, like YouTube)
interface FeedState { src: FeedSource; items: VideoItem[]; busy: boolean; error: string | null; account?: boolean }
const feeds: Record<string, FeedState> = {};

function useEndless(key: string, make: () => FeedSource | Promise<FeedSource>) {
  const [, force] = useState(0);
  const st = feeds[key];
  const loadMore = async (k = key) => {
    let f = feeds[k];
    if (!f) { const src = await make(); f = feeds[k] = { src, items: [], busy: false, error: null, account: src.account }; }
    if (f.busy) return;
    f.busy = true; f.error = null; force((n) => n + 1);
    try {
      const more = await f.src.next();
      const have = new Set(f.items.map((v) => v.id));
      f.items = [...f.items, ...more.filter((v) => !have.has(v.id))];
      f.account = f.src.account;
    } catch (e: any) { f.error = e?.message ?? "Error"; }
    f.busy = false; force((n) => n + 1);
  };
  useEffect(() => { if (!feeds[key]) loadMore(key); }, [key]);
  const reset = () => { delete feeds[key]; force((n) => n + 1); loadMore(key); };
  return { items: st?.items ?? [], busy: st ? st.busy : true, error: st?.error ?? null, account: !!st?.account, loadMore: () => loadMore(key), reset };
}

/** Grid that asks for more as the bottom comes near (also when the screen is taller than the first page). */
function EndlessGrid({ feed, rows }: { feed: ReturnType<typeof useEndless>; rows?: boolean }) {
  const lib = useStore(library);
  const sentinel = useRef<HTMLDivElement>(null);
  const f = useRef(feed); f.current = feed;
  useEffect(() => {
    const el = sentinel.current; if (!el) return;
    const io = new IntersectionObserver((es) => { if (es.some((e) => e.isIntersecting) && !f.current.busy && !f.current.error) f.current.loadMore(); }, { root: el.closest(".scroll"), rootMargin: "0px 0px 900px 0px" });
    io.observe(el); return () => io.disconnect();
  }, [feed.items.length, feed.busy]);
  const items = feed.items.filter((v) => !lib.hiddenIds.includes(v.id));
  if (!items.length && feed.busy) return <GridSkeleton />;
  if (!items.length && feed.error) return <ErrorBox msg={feed.error} retry={feed.reset} />;
  return (
    <>
      {rows ? <div className="row-list">{items.map((v) => <VideoRow key={v.id} v={v} list={items} />)}</div> : <VideoGrid items={items} />}
      <div ref={sentinel} className="feed-foot">
        {feed.busy ? <div className="spinner dark" style={{ width: 32, height: 32, borderWidth: 3 }} />
          : feed.error ? <button className="btn" onClick={() => feed.loadMore()}><Icon name="refresh" />{tr("আরও আনা যায়নি — আবার চেষ্টা করুন", "Could not load more — try again")}</button> : null}
      </div>
    </>
  );
}

// ------------------------------------------------------------------ Home
export function HomeScreen() {
  const [topic, setTopic] = useState<string | null>(homeState.topic);
  const s = useStore(settings); const lib = useStore(library);
  // the "For you" feed is per account mode, so switching the account option / signing in reloads it
  const kids = !!s.kidsMode; // 2.1.3 Kids mode: kids topics + kids-safe feed, never the account feed
  const acc = !kids && s.useAccount && lib.ytSignedIn;
  const topics = kids ? kidsTopics : homeTopics;
  const activeTopic = topic && topics.some((t) => t[2] === topic) ? topic : null;
  const key = (kids ? "kids:" : "") + (activeTopic ? "topic:" + activeTopic : "home:" + (acc ? "account:" + lib.ytActive : "device"));
  const feed = useEndless(key, async () => activeTopic ? querySource(activeTopic) : homeSource({ cookie: acc ? await accountCookie() : null, page: accountHome }));
  // 1.0.7: Home clicked again while on Home → back to the top + a fresh feed
  const scrollRef = useRef<HTMLDivElement>(null);
  const feedRef = useRef(feed); feedRef.current = feed;
  useEffect(() => nav.onRefresh((t) => { if (t !== "home") return; scrollRef.current?.scrollTo({ top: 0, behavior: "smooth" }); feedRef.current.reset(); }), []);
  return (
    <>
      <div className="chips">
        <button className={`chip${!activeTopic ? " on" : ""}`} onClick={() => { setTopic(null); homeState.topic = null; }}>{kids ? tr("শিশুদের জন্য", "For kids") : tr("আপনার জন্য", "For you")}</button>
        {topics.map(([bn, en, q]) => <button key={q} className={`chip${activeTopic === q ? " on" : ""}`} onClick={() => { setTopic(q); homeState.topic = q; }}>{tr(bn, en)}</button>)}
      </div>
      <div className="scroll" ref={scrollRef}>
        {!activeTopic && <ContinueWatching />}
        {!activeTopic && feed.account && feed.items.length > 0 && <div className="feed-note"><Icon name="account" size={16} />{tr("আপনার YouTube অ্যাকাউন্টের সুপারিশ", "Recommended from your YouTube account")}</div>}
        <EndlessGrid feed={feed} />
      </div>
    </>
  );
}

/** web17: Continue watching — videos stopped midway, with a progress bar; tap resumes
 *  from the saved position (player.play reads it). Finished/short/live never appear. */
function ContinueWatching() {
  const lib = useStore(library);
  const rows = lib.history.filter((h) => !h.item.isShort && !h.item.isLive && !h.item.isMusic
    && h.pos > 10 && h.item.durationSec > 0 && h.pos < h.item.durationSec - 15).slice(0, 12);
  if (!rows.length) return null;
  return (
    <section className="cw" aria-label={tr("দেখা চালিয়ে যান", "Continue watching")}>
      <div className="section-title">{tr("দেখা চালিয়ে যান", "Continue watching")}</div>
      <div className="cw-row">
        {rows.map((h) => (
          <div key={h.item.id} className="cw-card" data-testid="continue-card" onClick={() => player.play(h.item)}
            onContextMenu={(e) => { e.preventDefault(); openMenu(e, videoMenu(h.item)); }}>
            <div className="thumb">
              <img src={h.item.thumbnail} loading="lazy" decoding="async" alt="" onError={(e) => { (e.target as HTMLImageElement).src = `https://i.ytimg.com/vi/${h.item.id}/mqdefault.jpg`; }} />
              <span className="badge">{num(yt.formatDuration(h.item.durationSec))}</span>
              <div className="cw-bar"><div style={{ width: `${Math.min(100, (h.pos / h.item.durationSec) * 100)}%` }} /></div>
            </div>
            <div className="cw-t">{h.item.title}</div>
            <div className="cw-s">{h.item.channel} · {num(yt.formatDuration(h.pos))} {tr("থেকে", "of")} {num(yt.formatDuration(h.item.durationSec))}</div>
          </div>
        ))}
      </div>
    </section>
  );
}

// ------------------------------------------------------------------ Shorts (vertical, one at a time; wheel / arrow keys = next)
/** 1.0.11: open the Shorts player on a given list (a channel's Shorts tab). */
let pendingShorts: { items: VideoItem[]; index: number } | null = null;
export function openShorts(items: VideoItem[], index: number) { pendingShorts = { items, index }; nav.go({ name: "shorts" }); }
export function ShortsScreen() {
  const [start] = useState(() => { const x = pendingShorts; pendingShorts = null; return x; });
  const [items, setItems] = useState<VideoItem[]>(start?.items ?? cache.shorts ?? []);
  const [i, setI] = useState(start?.index ?? 0);
  const [error, setError] = useState<string | null>(null);
  const p = usePlayer();
  const lock = useRef(0);
  const load = async () => {
    if (start) return; // a channel's Shorts: only that list
    try { const more = await shortsFeed(); setItems((old) => { const ids = new Set(old.map((v) => v.id)); const n = [...old, ...more.filter((v) => !ids.has(v.id))]; cache.shorts = n; return n; }); if (!more.length && !items.length) setError(tr("এখন কোনো শর্টস পাওয়া যায়নি", "No Shorts found right now")); }
    catch (e: any) { if (!items.length) setError(e?.message ?? "Error"); }
  };
  useEffect(() => { if (!items.length) load(); }, []);
  // 1.0.7: Shorts clicked again while on Shorts → a new set of Shorts from the top
  useEffect(() => nav.onRefresh(async (t) => {
    if (t !== "shorts") return;
    setPanel(null); setError(null);
    try {
      const fresh = await shortsFeed();
      if (fresh.length) { cache.shorts = fresh; setItems(fresh); setI(0); toast(tr("নতুন শর্টস", "New Shorts")); }
    } catch (e: any) { toast(e?.message ?? "Error"); }
  }), []);
  const [panel, setPanel] = useState<string | null>(null); // id of the Short whose comments are open
  const cur = items[i];
  useEffect(() => {
    if (!cur) return;
    player.repeatOne = true;
    player.play(cur, items, { expand: false });
    if (i >= items.length - 3) load();
  }, [cur?.id]);
  // leaving the Shorts tab stops the short (like YouTube) instead of leaving it in the mini player
  useEffect(() => () => { player.repeatOne = false; if (player.now?.item.isShort) player.stop(); }, []);
  const go = (d: number) => { const t = Date.now(); if (t - lock.current < 450) return; lock.current = t; setI((x) => Math.max(0, Math.min(items.length - 1, x + d))); };
  useEffect(() => {
    const k = (e: KeyboardEvent) => { if ((e.target as HTMLElement)?.closest?.("input, textarea")) return; if (e.key === "ArrowDown") go(1); else if (e.key === "ArrowUp") go(-1); else if (e.code === "Space") { e.preventDefault(); player.toggle(); } };
    window.addEventListener("keydown", k); return () => window.removeEventListener("keydown", k);
  });
  // the comments panel follows the Short on screen
  useEffect(() => { if (panel && cur && panel !== cur.id) setPanel(cur.id); }, [cur?.id]);
  const share = async (v: VideoItem) => {
    const r = await shareVideo({ ...v, isShort: true }).catch(() => null);
    if (r === "copied") toast(tr("শর্টসের লিংক কপি হয়েছে", "Shorts link copied"));
  };
  const hostRef = useRef<HTMLDivElement>(null);
  const swipeY = useRef<number | null>(null); // phone: swipe up / down = next / previous Short
  const ready = items.length > 0;
  useEffect(() => { const el = hostRef.current; if (el) el.prepend(player.video); return () => { document.getElementById("video-park")?.appendChild(player.video); }; }, [ready]);
  if (!ready) return <div className="scroll">{error ? <ErrorBox msg={error} retry={load} /> : <Loading />}</div>;
  const fav = cur && isFavorite(cur.id);
  return (
    <div className={`shorts${panel ? " with-panel" : ""}`} onWheel={(e) => { if ((e.target as HTMLElement).closest(".short-comments")) return; go(e.deltaY > 0 ? 1 : -1); }}
      onTouchStart={(e) => { swipeY.current = (e.target as HTMLElement).closest(".short-comments") ? null : e.touches[0].clientY; }}
      onTouchEnd={(e) => { const y0 = swipeY.current; swipeY.current = null; if (y0 == null) return; const dy = e.changedTouches[0].clientY - y0; if (Math.abs(dy) > 70) go(dy < 0 ? 1 : -1); }}>
      <div className="short-stage" ref={hostRef} onClick={() => player.toggle()}>
        {p.now?.loading && <div className="center-msg" style={{ pointerEvents: "none" }}><div className="spinner" /></div>}
        {p.now?.error && <div className="center-msg">{p.now.error}</div>}
        <div className="info"><div className="t">{cur?.title}</div><div style={{ fontSize: 13, opacity: .8, marginTop: 4 }}>{cur?.viewsText}</div></div>
      </div>
      <div className="short-side">
        <button className="icon-btn" onClick={() => go(-1)} disabled={i === 0} title={tr("আগের (↑)", "Previous (↑)")}><Icon name="up" /></button>
        <button className="icon-btn" onClick={() => go(1)} title={tr("পরের (↓)", "Next (↓)")}><Icon name="down" /></button>
        {cur && <button className="icon-btn" onClick={() => toggleFavorite(cur)} title={tr("পছন্দ", "Favourite")}><Icon name={fav ? "heart" : "heartOutline"} /></button>}
        {cur && !settings.value.kidsMode && <button className={`icon-btn${panel ? " on" : ""}`} data-testid="short-comments" onClick={() => setPanel(panel ? null : cur.id)} title={tr("কমেন্ট", "Comments")}><Icon name="comment" /></button>}
        {cur && <button className="icon-btn" data-testid="short-share" onClick={() => share(cur)} title={tr("শেয়ার (লিংক কপি)", "Share (copy link)")}><Icon name="share" /></button>}
        {cur && <button className="icon-btn" onClick={(e) => openMenu(e, videoMenu(cur))} title={tr("আরও", "More")}><Icon name="more" /></button>}
      </div>
      {panel && cur && !settings.value.kidsMode && <aside className="short-comments">
        <div className="sc-head"><b>{tr("কমেন্ট", "Comments")}</b><span className="grow" /><button className="icon-btn" onClick={() => setPanel(null)} title={tr("বন্ধ", "Close")}><Icon name="close" /></button></div>
        <div className="sc-body"><Comments key={cur.id} videoId={cur.id} /></div>
      </aside>}
    </div>
  );
}

// ------------------------------------------------------------------ Music
export function MusicScreen() {
  const { data, error, busy, reload } = useLoader("music", async () => (cache.music = await yt.musicHome()), cache.music);
  const [quick, setQuick] = useState<VideoItem[]>(cache.quick ?? []);
  useEffect(() => {
    if (quick.length) return;
    const seed = library.value.history.map((h) => h.item).find((v) => v.isMusic);
    (seed ? yt.musicQueue(seed.id).then((l) => l.slice(1, 21)) : yt.musicSearch(settings.value.language === "bn" ? "বাংলা গান" : "top hits"))
      .then((l) => { cache.quick = l; setQuick(l); }).catch(() => {});
  }, []);
  const playCard = async (c: yt.MusicCard) => {
    try {
      const q = c.browseId && (c.browseId.startsWith("VL") || c.browseId.startsWith("RD") || c.browseId.startsWith("PL")) ? await yt.musicQueue(c.videoId, c.browseId)
        : c.videoId ? await yt.musicQueue(c.videoId) : await yt.musicSearch(c.title + " " + c.subtitle);
      const first = q.find((v) => v.id === c.videoId) ?? q[0];
      if (first) player.play(first, q, { audioOnly: true, expand: false }); else toast(tr("কিছু পাওয়া যায়নি", "Nothing found"));
    } catch (e: any) { toast(e?.message ?? "Error"); }
  };
  return (
    <div className="scroll">
      {quick.length > 0 && <>
        <div className="section-title">{tr("দ্রুত বাছাই", "Quick picks")}</div>
        <div className="quick">{quick.slice(0, 12).map((v) => <VideoRow key={v.id} v={v} square list={quick} onPlay={() => player.play(v, quick, { audioOnly: true, expand: false })} />)}</div>
      </>}
      {busy && !data ? <Loading /> : error && !data ? <ErrorBox msg={error} retry={reload} /> : (data ?? []).map((s) => (
        <div key={s.title}>
          <div className="section-title">{s.title}</div>
          <div className="shelf">{s.cards.map((c, k) => (
            <button key={k} className="mcard" onClick={() => playCard(c)}>
              <img src={c.thumbnail ?? ""} alt="" loading="lazy" /><div className="t">{c.title}</div><div className="s">{c.subtitle}</div>
            </button>))}
          </div>
        </div>
      ))}
    </div>
  );
}

// ------------------------------------------------------------------ Subscriptions
export function SubsScreen() {
  const lib = useStore(library);
  const feed = useEndless("subs:" + lib.subscriptions.length, () => subsSource());
  if (!lib.subscriptions.length) return (
    <div className="scroll"><div className="empty"><Icon name="subs" /><div>{tr("এখনো কোনো সাবস্ক্রিপশন নেই। চ্যানেলে সাবস্ক্রাইব করুন বা YouTube থেকে ইমপোর্ট করুন।", "No subscriptions yet. Subscribe to channels or import them from YouTube.")}</div>
      <button className="btn primary" style={{ marginTop: 16 }} onClick={() => window.dispatchEvent(new CustomEvent("nexatube-import-subs"))}><Icon name="import" />{tr("YouTube থেকে ইমপোর্ট", "Import from YouTube")}</button></div></div>);
  return (
    <div className="scroll">
      <div className="section-title">{tr("নতুন ভিডিও", "Latest videos")}<span className="grow" /><button className="icon-btn" onClick={() => feed.reset()}><Icon name="refresh" /></button></div>
      <EndlessGrid feed={feed} />
    </div>
  );
}

/** 1.0.5: "On this computer" / "YouTube history" switch (only when signed in and the account option is on). */
function HistoryHeader({ which, set }: { which: "local" | "yt"; set: (w: "local" | "yt") => void }) {
  const lib = useStore(library); const st = useStore(settings);
  if (!lib.ytSignedIn || !st.useAccount) return null;
  return (
    <div className="tabs" style={{ marginBottom: 10 }}>
      <button className={`chip${which === "local" ? " on" : ""}`} onClick={() => set("local")}>{tr("এই কম্পিউটারে", "On this computer")}</button>
      <button className={`chip${which === "yt" ? " on" : ""}`} onClick={() => set("yt")}><Icon name="account" size={20} />{tr("YouTube ইতিহাস", "YouTube history")}</button>
    </div>
  );
}

function YtHistory() {
  const [expired, setExpired] = useState(false);
  const feed = useEndless("ythistory:" + library.value.ytActive, async () => {
    const cookie = await savedCookie();
    let cont: string | null | undefined = undefined;
    return { async next() {
      if (cont === null) return [];
      try { const p = await accountHistory(cookie, cont); cont = p.continuation; return p.items; }
      catch (e) { if (e instanceof NotSignedIn) setExpired(true); throw e; }
    } };
  });
  if (expired) return (
    <div className="empty"><Icon name="account" /><div>{tr("YouTube সাইন-ইনের মেয়াদ শেষ। আবার সাইন ইন করুন।", "Your YouTube sign-in has expired. Please sign in again.")}</div>
      <button className="btn primary" style={{ marginTop: 16 }} onClick={async () => { const c = await startGoogleSignIn(); if (c) { setExpired(false); feed.reset(); } }}><Icon name="account" />{tr("Google দিয়ে সাইন ইন", "Sign in with Google")}</button></div>);
  return <>
    <button className="btn" style={{ marginBottom: 10 }} onClick={() => feed.reset()}><Icon name="refresh" />{tr("রিলোড", "Reload")}</button>
    {!feed.busy && !feed.error && !feed.items.length ? <Empty icon="history" text={tr("YouTube ইতিহাস খালি", "Your YouTube history is empty")} /> : <EndlessGrid feed={feed} rows />}
  </>;
}

// ------------------------------------------------------------------ Library (history, favourites, playlists, downloads, channels, import)
export type LibTab = "downloads" | "history" | "watchLater" | "favorites" | "playlists" | "channels";
/** Which Library tab opens next (the left guide's History / Downloads entries set it). */
export const libraryOpen: { tab: LibTab } = { tab: "downloads" };
export function LibraryScreen() {
  const lib = useStore(library);
  const [tab, setTab0] = useState<LibTab>(libraryOpen.tab);
  const setTab = (t: LibTab) => { libraryOpen.tab = t; setTab0(t); };
  const st = useStore(settings);
  const [histWhich0, setHistWhich] = useState<"local" | "yt">("local");
  const [newPlName, setNewPlName] = useState("");
  const createPlaylist = () => { const n = newPlName.trim(); if (!n) return; const pid = newPlaylist(n); setNewPlName(""); toast(tr(`"${n}" প্লেলিস্ট তৈরি হয়েছে`, `Playlist "${n}" created`)); nav.go({ name: "playlist", id: pid }); };
  const histWhich = lib.ytSignedIn && st.useAccount ? histWhich0 : "local";
  const T = (id: typeof tab, bn: string, en: string, n: number) => <button className={`chip${tab === id ? " on" : ""}`} onClick={() => setTab(id)}>{tr(bn, en)} · {num(n)}</button>;
  return (
    <div className="scroll">
      <div className="tabs">
        {T("downloads", "ডাউনলোড", "Downloads", lib.downloads.length)}
        {T("history", "ইতিহাস", "History", lib.history.length)}
        {T("watchLater", "পরে দেখুন", "Watch Later", (lib.watchLater ?? []).length)}
        {T("favorites", "পছন্দের", "Favourites", lib.favorites.length)}
        {T("playlists", "প্লেলিস্ট", "Playlists", lib.playlists.length)}
        {T("channels", "চ্যানেল", "Channels", lib.subscriptions.length)}
      </div>
      {tab === "downloads" && (lib.downloads.length ? <div className="row-list">{lib.downloads.map((d) => (
        <div key={d.key} className="row dl-row" onClick={() => d.state === "done" && d.path ? openPath(d.path) : undefined}>
          <img className="sq" style={{ width: 96, height: 54 }} src={d.thumbnail} alt="" />
          <div className="grow">
            <div className="t">{d.title}</div>
            <div className="s">{d.kind === "video" ? `${d.container === "webm" ? "WebM" : "MP4"} · ${num(d.height)}p` : d.kind.toUpperCase()} · {d.state === "done" ? tr("সম্পন্ন", "Done") + (d.size ? ` · ${num((d.size / 1048576).toFixed(1))} MB` : "")
              : d.state === "failed" ? <span className="err">{tr("ব্যর্থ", "Failed")}{d.error ? `: ${d.error}` : ""}</span> : d.state === "cancelled" ? tr("বাতিল", "Cancelled")
              : d.state === "merging" ? tr("প্রস্তুত করা হচ্ছে…", "Finishing…") + ` ${num(Math.round(d.progress * 100))}%` : `${num(Math.round(d.progress * 100))}%`}</div>
            {(d.state === "running" || d.state === "merging" || d.state === "queued") && <div className="progress bar"><div style={{ width: `${d.progress * 100}%` }} /></div>}
          </div>
          {d.state === "done" && d.path && <button className="icon-btn" title={tr("ফোল্ডারে দেখান", "Show in folder")} onClick={(e) => { e.stopPropagation(); revealPath(d.path!); }}><Icon name="folder" /></button>}
          {(d.state === "running" || d.state === "queued") ? <button className="icon-btn" title={tr("বাতিল", "Cancel")} onClick={(e) => { e.stopPropagation(); cancelDownload(d.key); }}><Icon name="close" /></button>
            : <button className="icon-btn" title={tr("তালিকা থেকে সরান", "Remove")} onClick={(e) => { e.stopPropagation(); openMenu(e, [
              { label: tr("তালিকা থেকে সরান", "Remove from list"), icon: "close", action: () => removeDownload(d, false) },
              ...(d.path ? [{ label: tr("ফাইলও মুছে ফেলুন", "Delete the file too"), icon: "delete", action: () => removeDownload(d, true) }] : [])]); }}><Icon name="more" /></button>}
        </div>))}</div> : <Empty icon="download" text={tr("কোনো ডাউনলোড নেই। ভিডিওর ⋮ মেনু বা প্লেয়ার থেকে ডাউনলোড করুন।", "No downloads yet. Download from a video's ⋮ menu or from the player.")} />)}
      {tab === "history" && <HistoryHeader which={histWhich} set={setHistWhich} />}
      {tab === "history" && histWhich === "yt" && <YtHistory />}
      {tab === "history" && histWhich === "local" && (lib.history.length ? <>
        <button className="btn" style={{ marginBottom: 10 }} onClick={() => library.set((l) => ({ ...l, history: [] }))}><Icon name="delete" />{tr("ইতিহাস মুছুন", "Clear history")}</button>
        <div className="row-list">{lib.history.map((h) => <VideoRow key={h.item.id} v={h.item} square={!!h.item.isMusic} onPlay={() => player.play(h.item, undefined, { audioOnly: h.item.isMusic ? true : undefined, expand: !h.item.isMusic })} />)}</div>
      </> : <Empty icon="history" text={tr("দেখার ইতিহাস খালি", "Your watch history is empty")} />)}
      {tab === "watchLater" && ((lib.watchLater ?? []).length ? <>
        <button className="btn primary" style={{ marginBottom: 10 }} onClick={() => player.play(lib.watchLater[0], lib.watchLater, { queueTitle: tr("পরে দেখুন", "Watch Later"), expand: true })}><Icon name="play" />{tr("সব চালান", "Play all")}</button>
        <div className="row-list">{lib.watchLater.map((v) => <VideoRow key={v.id} v={v} list={lib.watchLater} square={!!v.isMusic}
          onPlay={() => player.play(v, lib.watchLater, { queueTitle: tr("পরে দেখুন", "Watch Later"), audioOnly: v.isMusic ? true : undefined, expand: !v.isMusic })}
          right={<button className="icon-btn" title={tr("সরান", "Remove")} onClick={(e) => { e.stopPropagation(); library.set((l) => ({ ...l, watchLater: (l.watchLater ?? []).filter((x) => x.id !== v.id) })); }}><Icon name="close" /></button>} />)}</div>
      </> : <Empty icon="watchLater" text={tr("পরে দেখুন খালি। ভিডিওর ⋮ মেনু বা সেভ বোতাম থেকে যোগ করুন।", "Watch Later is empty. Add videos from a video's ⋮ menu or the Save button.")} />)}
      {tab === "favorites" && (lib.favorites.length ? <VideoGrid items={lib.favorites} /> : <Empty icon="heartOutline" text={tr("এখনো কিছু পছন্দে যোগ করা হয়নি", "Nothing in favourites yet")} />)}
      {tab === "playlists" && <>
        <div className="pl-create">
          <input className="search-in" data-testid="new-playlist-name" placeholder={tr("নতুন প্লেলিস্টের নাম", "New playlist name")} value={newPlName}
            onChange={(e) => setNewPlName(e.target.value)} onKeyDown={(e) => { if (e.key === "Enter") createPlaylist(); }} />
          <button className="btn primary" data-testid="create-playlist" disabled={!newPlName.trim()} onClick={createPlaylist}><Icon name="playlistAdd" />{tr("প্লেলিস্ট বানান", "Create playlist")}</button>
        </div>
        {lib.playlists.length ? <div className="row-list">{lib.playlists.map((pl) => (
        <div key={pl.id} className="row" onClick={() => nav.go({ name: "playlist", id: pl.id })}>
          <img className="sq" src={pl.items[0]?.thumbnail ?? ""} alt="" /><div className="grow"><div className="t">{pl.name}</div><div className="s">{num(pl.items.length)} {tr("টি ভিডিও", "videos")}</div></div>
          {pl.items.length > 0 && <button className="btn primary" onClick={(e) => { e.stopPropagation(); player.play(pl.items[0], pl.items, { queueTitle: pl.name, expand: true }); }}><Icon name="play" />{tr("সব চালান", "Play all")}</button>}
        </div>))}</div> : <Empty icon="library" text={tr("কোনো প্লেলিস্ট নেই। ওপরে নাম দিয়ে বানান, তারপর ভিডিওর ⋮ মেনু বা সেভ বোতাম থেকে ভিডিও যোগ করুন।", "No playlists yet. Create one above, then add videos from a video's ⋮ menu or the Save button.")} />}
      </>}
      {tab === "channels" && (lib.subscriptions.length ? <div className="grid" style={{ gridTemplateColumns: "repeat(auto-fill, minmax(220px, 1fr))" }}>{lib.subscriptions.map((c) => (
        <div key={c.id} className="row" onClick={() => nav.go({ name: "channel", id: c.id, title: c.name })}>
          <img className="avatar" style={{ width: 48, height: 48 }} src={c.avatar ?? ""} alt="" /><div className="grow"><div className="t">{c.name}</div></div>
        </div>))}</div> : <Empty icon="subs" text={tr("কোনো চ্যানেল নেই", "No channels yet")} />)}
    </div>
  );
}

export function PlaylistScreen({ id }: { id: string }) {
  const lib = useStore(library); const p = usePlayer(); const pl = lib.playlists.find((x) => x.id === id);
  const [renaming, setRenaming] = useState<string | null>(null);
  const dragFrom = useRef<number | null>(null);
  if (!pl) return <div className="scroll"><Empty icon="library" text={tr("প্লেলিস্ট পাওয়া যায়নি", "Playlist not found")} /></div>;
  return (
    <div className="scroll">
      <div className="section-title">
        {renaming !== null ? <>
          <input className="search-in pl-rename" data-testid="rename-playlist" autoFocus value={renaming} onChange={(e) => setRenaming(e.target.value)}
            onKeyDown={(e) => { if (e.key === "Enter") { renamePlaylist(id, renaming); setRenaming(null); } if (e.key === "Escape") setRenaming(null); }} />
          <button className="btn primary" onClick={() => { renamePlaylist(id, renaming); setRenaming(null); }}>{tr("সেভ", "Save")}</button>
          <button className="btn" onClick={() => setRenaming(null)}>{tr("বাতিল", "Cancel")}</button>
        </> : <>{pl.name}
          <button className="icon-btn" data-testid="rename-playlist-btn" title={tr("নাম বদলান", "Rename")} onClick={() => setRenaming(pl.name)}><Icon name="edit" size={20} /></button>
        </>}
        <span className="grow" />
        {pl.items.length > 0 && <button className="btn primary" onClick={() => player.play(pl.items[0], pl.items, { queueTitle: pl.name, expand: true })}><Icon name="play" />{tr("সব চালান", "Play all")}</button>}
        <button className="btn" onClick={() => { library.set((l) => ({ ...l, playlists: l.playlists.filter((p) => p.id !== id) })); nav.back(); }}><Icon name="delete" />{tr("মুছুন", "Delete")}</button>
      </div>
      {pl.items.length > 1 && <div className="pl-hint">{tr("সাজাতে টেনে ধরুন, অথবা ওপরে/নিচে বোতাম চাপুন", "Drag to reorder, or use the up/down buttons")}</div>}
      {!pl.items.length ? <Empty icon="library" text={tr("প্লেলিস্টটি খালি। ভিডিওর ⋮ মেনু বা প্লেয়ারের সেভ বোতাম থেকে ভিডিও যোগ করুন।", "This playlist is empty. Add videos from a video's ⋮ menu or the player's Save button.")} />
      : <div className="row-list pl-rows">{pl.items.map((v, i) => (
        <div key={v.id} className="pl-drag" draggable
          onDragStart={(e) => { dragFrom.current = i; e.dataTransfer.effectAllowed = "move"; }}
          onDragOver={(e) => { e.preventDefault(); e.dataTransfer.dropEffect = "move"; }}
          onDrop={(e) => { e.preventDefault(); if (dragFrom.current !== null) moveInPlaylist(id, dragFrom.current, i); dragFrom.current = null; }}
          onDragEnd={() => { dragFrom.current = null; }}>
          <VideoRow v={v} index={i} active={p.now?.item.id === v.id} onPlay={() => player.play(v, pl.items, { queueTitle: pl.name, expand: true })} right={<>
            <button className="icon-btn" data-testid="pl-up" disabled={i === 0} title={tr("ওপরে নিন", "Move up")} onClick={(e) => { e.stopPropagation(); moveInPlaylist(id, i, i - 1); }}><Icon name="up" /></button>
            <button className="icon-btn" data-testid="pl-down" disabled={i === pl.items.length - 1} title={tr("নিচে নিন", "Move down")} onClick={(e) => { e.stopPropagation(); moveInPlaylist(id, i, i + 1); }}><Icon name="down" /></button>
            <button className="icon-btn" data-testid="pl-remove" title={tr("সরান", "Remove")} onClick={(e) => { e.stopPropagation(); removeFromPlaylist(id, v.id); }}><Icon name="close" /></button>
          </>} />
        </div>))}</div>}
    </div>
  );
}

// ------------------------------------------------------------------ Search
// Web search results like original YouTube (owner rules): thumbnail (audio
// thumbnail for songs), title, channel name/picture, views/time. All is ONE
// page with long videos and Shorts mixed in order — never separate shelves.
// Newest + most-viewed on top (same score as the software); scrolling down
// keeps loading more.
function viewsLabel(v: VideoItem): string | null {
  const t = v.viewsText?.trim(); if (!t) return null;
  return /^[0-9][0-9.,]*\s*[KMB]?$/i.test(t) ? `${t} views` : t;
}
function sortSearch(list: VideoItem[]): VideoItem[] {
  return list.map((v, i) => ({ v, s: searchScore(v) - i * 0.001 })).sort((a, b) => b.s - a.s).map((x) => x.v);
}
function searchScore(v: VideoItem): number {
  const views = parseCount(v.viewsText); const age = parseAgeDays(v.publishedText);
  const fresh = age == null ? 0 : age <= 1 ? 3 : age <= 7 ? 2 : age <= 30 ? 1 : age <= 365 ? 0.4 : 0;
  return Math.log10(views + 10) + fresh;
}
function bnDigits(t: string): string { return t.replace(/[০-৯]/g, (c) => String("০১২৩৪৫৬৭৮৯".indexOf(c))); }
function parseCount(t?: string | null): number {
  if (!t) return 0; const s = bnDigits(t).replace(/,/g, ""); const m = s.match(/[0-9]+(\.[0-9]+)?/); if (!m) return 0;
  const mult = /B|বিলিয়ন/.test(s) ? 1e9 : /M|মিলিয়ন|লক্ষ/.test(s) ? 1e6 : /K|হাজার/.test(s) ? 1e3 : 1;
  return parseFloat(m[0]) * mult;
}
function parseAgeDays(t?: string | null): number | null {
  if (!t) return null; const s = bnDigits(t).toLowerCase(); const m = s.match(/[0-9]+/); if (!m) return null;
  const n = parseInt(m[0], 10);
  if (/hour|ঘণ্টা|minute|মিনিট/.test(s)) return 0;
  if (/day|দিন/.test(s)) return n;
  if (/week|সপ্তাহ/.test(s)) return n * 7;
  if (/month|মাস/.test(s)) return n * 30;
  if (/year|বছর/.test(s)) return n * 365;
  return null;
}
function SearchVideoCard({ v, list }: { v: VideoItem; list: VideoItem[] }) {
  const sub = [viewsLabel(v), v.publishedText].filter(Boolean).join(" • ");
  const goChannel = (e: React.MouseEvent) => { if (v.channelId) { e.stopPropagation(); nav.go({ name: "channel", id: v.channelId, title: v.channel }); } };
  const avatar = (cls: string) => v.channelAvatar
    ? <img className={cls} src={v.channelAvatar} alt="" loading="lazy" decoding="async" />
    : <span className={`${cls} sr-av-letter`}>{(v.channel[0] ?? "?").toUpperCase()}</span>;
  return (
    <div className="sr-card" onClick={() => player.play(v, list)} onContextMenu={(e) => { e.preventDefault(); openMenu(e, videoMenu(v)); }}>
      <div className="thumb sr-thumb">
        <img src={`https://i.ytimg.com/vi/${v.id}/maxresdefault.jpg`} loading="lazy" decoding="async" alt=""
          onError={(e) => { const img = e.target as HTMLImageElement; if (!img.src.includes("hqdefault")) img.src = `https://i.ytimg.com/vi/${v.id}/hqdefault.jpg`; }} />
        {v.isLive ? <span className="badge live">LIVE</span> : v.durationSec > 0 ? <span className="badge">{num(v.durationText ?? yt.formatDuration(v.durationSec))}</span> : null}
      </div>
      <div className="sr-body">
        <button className="sr-av-wrap" onClick={goChannel} aria-label={v.channel}>{avatar("avatar sr-av")}</button>
        <div className="sr-text">
          <div className="sr-title">{v.title}</div>
          {sub && <div className="sr-sub">{sub}</div>}
          <button className="sr-channel" onClick={goChannel}>{avatar("avatar sr-av-sm")}<span>{v.channel}</span></button>
          <div className="sr-subline">{[v.channel, viewsLabel(v), v.publishedText].filter(Boolean).join(" • ")}</div>
        </div>
        <button className="icon-btn card-more" onClick={(e) => { e.stopPropagation(); openMenu(e, videoMenu(v)); }} aria-label={tr("আরও", "More")}><Icon name="more" size={24} /></button>
      </div>
    </div>
  );
}
function SearchShortCard({ v, shorts }: { v: VideoItem; shorts: VideoItem[] }) {
  const i = shorts.findIndex((x) => x.id === v.id);
  const sub = [v.channel, viewsLabel(v), v.publishedText].filter(Boolean).join(" • ");
  return (
    <div className="sr-card" onClick={() => openShorts(shorts, Math.max(0, i))} onContextMenu={(e) => { e.preventDefault(); openMenu(e, videoMenu(v)); }}>
      <div className="thumb sr-thumb sr-short-thumb">
        <img src={v.thumbnail} loading="lazy" decoding="async" alt=""
          onError={(e) => { const img = e.target as HTMLImageElement; if (!img.src.includes("hqdefault")) img.src = `https://i.ytimg.com/vi/${v.id}/hqdefault.jpg`; }} />
        <span className="badge">Shorts</span>
      </div>
      <div className="sr-body"><div className="sr-text">
        <div className="sr-title">{v.title}</div>
        {sub && <div className="sr-subline">{sub}</div>}
      </div>
      <button className="icon-btn card-more" onClick={(e) => { e.stopPropagation(); openMenu(e, videoMenu(v)); }} aria-label={tr("আরও", "More")}><Icon name="more" size={24} /></button>
      </div>
    </div>
  );
}
/** Owner rule (2026-12-31): All search is mostly full/long videos like
 * YouTube, with a Shorts shelf now and then — never a page of Shorts.
 * Shelves of up to 8 Shorts, one after every 6 long videos. */
function searchBlocks(results: VideoItem[]): ({ kind: "long"; video: VideoItem } | { kind: "shelf"; videos: VideoItem[] })[] {
  const longs = results.filter((v) => !v.isShort);
  const shorts = results.filter((v) => v.isShort);
  const blocks: ({ kind: "long"; video: VideoItem } | { kind: "shelf"; videos: VideoItem[] })[] = [];
  let si = 0;
  const shelf = () => { if (si < shorts.length) { blocks.push({ kind: "shelf", videos: shorts.slice(si, si + 8) }); si += 8; } };
  longs.forEach((video, i) => { blocks.push({ kind: "long", video }); if ((i + 1) % 6 === 0) shelf(); });
  while (si < shorts.length) shelf();
  return blocks;
}
function ShortsShelf({ shorts }: { shorts: VideoItem[] }) {
  return (
    <section className="sr-shorts" aria-label="Shorts">
      <div className="sr-shorts-head"><Icon name="shorts" size={24} /><span>Shorts</span></div>
      <div className="sr-shorts-row">
        {shorts.map((v, i) => (
          <div key={v.id} className="sr-short" onClick={() => openShorts(shorts, i)} onContextMenu={(e) => { e.preventDefault(); openMenu(e, videoMenu(v)); }}>
            <div className="sr-sthumb"><img src={v.thumbnail} loading="lazy" decoding="async" alt=""
              onError={(e) => { const img = e.target as HTMLImageElement; if (!img.src.includes("hqdefault")) img.src = `https://i.ytimg.com/vi/${v.id}/hqdefault.jpg`; }} /></div>
            <div className="sr-short-meta">
              <div className="grow">
                <div className="sr-short-t">{v.title}</div>
                {viewsLabel(v) && <div className="sr-short-s">{viewsLabel(v)}</div>}
              </div>
              <button className="icon-btn card-more" onClick={(e) => { e.stopPropagation(); openMenu(e, videoMenu(v)); }} aria-label={tr("আরও", "More")}><Icon name="more" size={20} /></button>
            </div>
          </div>
        ))}
      </div>
    </section>
  );
}
/** web17: YouTube-style search filter chips. params = YouTube's sp filter;
 *  Shorts has no sp, so it searches "<q> #shorts" and keeps only Shorts. */
type SearchFilter = "all" | "today" | "week" | "month" | "long" | "shorts" | "live";
const SEARCH_FILTERS: { id: SearchFilter; bn: string; en: string; params?: string }[] = [
  { id: "all", bn: "সব", en: "All" },
  { id: "today", bn: "আজ", en: "Today", params: "EgIIAg==" },
  { id: "week", bn: "এই সপ্তাহ", en: "This week", params: "EgIIAw==" },
  { id: "month", bn: "এই মাস", en: "This month", params: "EgIIBA==" },
  { id: "long", bn: "লম্বা ভিডিও", en: "Long videos", params: "EgIYAg==" },
  { id: "shorts", bn: "শর্টস", en: "Shorts" },
  { id: "live", bn: "লাইভ", en: "Live", params: "EgJAAQ==" },
];
export function SearchScreen({ q, music }: { q: string; music?: boolean }) {
  const [items, setItems] = useState<VideoItem[] | null>(null);
  const [cont, setCont] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [isMusic, setIsMusic] = useState(!!music);
  const [filter, setFilter] = useState<SearchFilter>("all");
  const runGen = useRef(0);
  // 2.1.3 Kids mode: the search itself is made kids-safe, whatever was typed
  const baseQ = kidsOn() ? `${q} ${isMusic ? "kids song" : "for kids cartoon"}` : q;
  const effQ = !isMusic && filter === "shorts" ? `${baseQ} #shorts` : baseQ;
  const params = SEARCH_FILTERS.find((f) => f.id === filter)?.params;
  const keep = (list: VideoItem[]) => list.filter((v) => !library.value.hiddenIds.includes(v.id))
    .filter((v) => isMusic || filter === "all" ? true
      : filter === "shorts" ? !!v.isShort
      : filter === "live" ? !!v.isLive
      : filter === "long" ? !v.isShort && (v.durationSec === 0 || v.durationSec >= 1200)
      : !v.isShort);
  const run = async () => {
    const g = ++runGen.current;
    setItems(null); setError(null); setCont(null);
    try {
      if (isMusic) { const r = await yt.musicSearch(effQ); if (g === runGen.current) setItems(r); }
      else { const p = await yt.search(effQ, null, filter); if (g !== runGen.current) return; setItems(sortSearch(keep(p.items))); setCont(p.continuation); }
    } catch (e: any) { if (g === runGen.current) setError(e?.message ?? "Error"); }
  };
  useEffect(() => { addSearch(q); run(); }, [q, isMusic, filter]);
  const scrollRef = useRef<HTMLDivElement>(null);
  useEffect(() => { const el = scrollRef.current; if (el && cont && el.scrollHeight <= el.clientHeight + 600) more(); });
  const more = async () => { if (!cont) return; const c = cont; const g = runGen.current; setCont(null); try { const p = await yt.search(effQ, c, filter); if (g !== runGen.current) return; setItems((o) => [...(o ?? []), ...sortSearch(keep(p.items).filter((v) => !(o ?? []).some((x) => x.id === v.id)))]); setCont(p.continuation); } catch { if (g === runGen.current) setCont(c); } };
  const longs = (items ?? []).filter((v) => !v.isShort);
  const shorts = (items ?? []).filter((v) => v.isShort);
  return (
    <div className="scroll" ref={scrollRef} onScroll={(e) => { const el = e.currentTarget; if (el.scrollTop + el.clientHeight > el.scrollHeight - 600) more(); }}>
      <div className="tabs sr-filters" role="tablist" aria-label={tr("খোঁজার ফিল্টার", "Search filters")}>
        {SEARCH_FILTERS.map((f) => (
          <button key={f.id} data-testid={`search-filter-${f.id}`} role="tab" aria-selected={!isMusic && filter === f.id}
            className={`chip${!isMusic && filter === f.id ? " on" : ""}`}
            onClick={() => { setIsMusic(false); setFilter(f.id); }}>{tr(f.bn, f.en)}</button>
        ))}
        <button className={`chip${isMusic ? " on" : ""}`} onClick={() => setIsMusic(true)}>{tr("গান", "Songs")}</button>
      </div>
      {error ? <ErrorBox msg={error} retry={run} /> : !items ? <GridSkeleton shorts={filter === "shorts" && !isMusic} /> : !items.length ? <Empty icon="search" text={tr("কিছু পাওয়া যায়নি", "No results")} />
        : isMusic ? <div className="quick">{items.map((v) => <VideoRow key={v.id} v={v} square list={items} onPlay={() => player.play(v, items, { audioOnly: true, expand: false })} />)}</div>
        : filter === "shorts" ? <div className="short-grid">{shorts.map((v, i) => (
            <div key={v.id} className="short-card" onClick={() => openShorts(shorts, i)} onContextMenu={(e) => { e.preventDefault(); openMenu(e, videoMenu(v)); }}>
              <div className="sthumb"><img src={v.thumbnail} alt="" loading="lazy" onError={(e) => { (e.target as HTMLImageElement).src = `https://i.ytimg.com/vi/${v.id}/hqdefault.jpg`; }} /></div>
              <div className="t">{v.title}</div><div className="s">{viewsLabel(v) ? num(viewsLabel(v)!) : ""}</div>
            </div>))}</div>
        : <div className="sr-list">
            {searchBlocks(items ?? []).map((b) => b.kind === "shelf"
              ? <ShortsShelf key={"shelf" + b.videos[0].id} shorts={b.videos} />
              : <SearchVideoCard key={b.video.id} v={b.video} list={longs} />)}
          </div>}
    </div>
  );
}

// ------------------------------------------------------------------ Channel (1.0.11: header + Videos / Shorts / Playlists tabs)
export function ChannelScreen({ id, title }: { id: string; title?: string }) {
  const [info, setInfo] = useState<ChannelItem | null>(null);
  const [tab, setTab] = useState<ChannelTab>("videos");
  const [items, setItems] = useState<VideoItem[] | null>(null);
  const [lists, setLists] = useState<PlaylistItem[] | null>(null);
  const [cont, setCont] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const busy = useRef(false); const gen = useRef(0);
  useStore(library);
  const load = async (t: ChannelTab) => {
    const g = ++gen.current; setError(null); setItems(null); setLists(null); setCont(null);
    try {
      if (t === "playlists") { const p = await yt.channelPlaylists(id, null, info?.tabs?.playlists); if (g !== gen.current) return; setLists(p.items); setCont(p.continuation); }
      else { const [i, p] = await yt.channelTab(id, t, null, info?.tabs?.[t]); if (g !== gen.current) return; if (i && (!info || t === "videos")) setInfo(i); setItems(p.items); setCont(p.continuation); }
    } catch (e: any) { if (g === gen.current) setError(e?.message ?? "Error"); }
  };
  useEffect(() => { setTab("videos"); load("videos"); }, [id]);
  const pick = (t: ChannelTab) => { if (t === tab) return; setTab(t); load(t); };
  const more = async () => {
    if (!cont || busy.current) return; const c = cont; const g = gen.current; busy.current = true;
    try {
      if (tab === "playlists") { const p = await yt.channelPlaylists(id, c); if (g !== gen.current) return; setLists((o) => [...(o ?? []), ...p.items.filter((x) => !(o ?? []).some((y) => y.id === x.id))]); setCont(p.continuation); }
      else { const [, p] = await yt.channelTab(id, tab, c); if (g !== gen.current) return; setItems((o) => [...(o ?? []), ...p.items.filter((x) => !(o ?? []).some((y) => y.id === x.id))]); setCont(p.continuation); }
    } catch { /* keep the token: the next scroll tries again */ } finally { busy.current = false; }
  };
  const sub = isSubscribed(id);
  const name = info?.name ?? title ?? "";
  const meta = [info?.handle, info?.subscribers, info?.videosText].filter(Boolean) as string[];
  const TABS_: [ChannelTab, string, string][] = [["videos", "ভিডিও", "Videos"], ["shorts", "শর্টস", "Shorts"], ["playlists", "প্লেলিস্ট", "Playlists"]];
  return (
    <div className="scroll" onScroll={(e) => { const el = e.currentTarget; if (el.scrollTop + el.clientHeight > el.scrollHeight - 800) more(); }}>
      <div className="channel-page">
        {info?.banner && <div className="ch-banner"><img src={info.banner} alt="" /></div>}
        <div className="ch-head">
          {info?.avatar ? <img className="ch-av" src={info.avatar} alt="" /> : <div className="ch-av" />}
          <div className="grow">
            <h1 title={name}>{name}</h1>
            <div className="ch-meta">{meta.map((m, i) => <span key={i}>{i > 0 && " · "}{i === 0 && m.startsWith("@") ? <b>{m}</b> : num(m)}</span>)}</div>
            <button className={`btn${sub ? "" : " primary"}`} onClick={() => toggleSubscribe({ id, name, avatar: info?.avatar })}>{sub ? <><Icon name="bell" />{tr("সাবস্ক্রাইব করা হয়েছে", "Subscribed")}</> : tr("সাবস্ক্রাইব", "Subscribe")}</button>
          </div>
        </div>
        <div className="ch-tabs" role="tablist">
          {TABS_.map(([t, bn, en]) => <button key={t} role="tab" aria-selected={tab === t} className={`ch-tab${tab === t ? " on" : ""}`} onClick={() => pick(t)}>{tr(bn, en)}</button>)}
        </div>
        {error ? <ErrorBox msg={error} retry={() => load(tab)} />
          : tab === "playlists" ? (!lists ? <GridSkeleton /> : !lists.length ? <Empty icon="library" text={tr("এই চ্যানেলে কোনো প্লেলিস্ট নেই", "This channel has no playlists")} />
            : <div className="grid">{lists.map((l) => <PlaylistCard key={l.id} l={l} />)}</div>)
          : !items ? <GridSkeleton shorts={tab === "shorts"} />
          : !items.length ? <Empty icon={tab === "shorts" ? "shorts" : "video"} text={tab === "shorts" ? tr("এই চ্যানেলে কোনো শর্টস নেই", "This channel has no Shorts") : tr("এই চ্যানেলে কোনো ভিডিও নেই", "This channel has no videos")} />
          : tab === "shorts" ? <div className="short-grid">{items.map((v, i) => (
              <div key={v.id} className="short-card" onClick={() => openShorts(items, i)} onContextMenu={(e) => { e.preventDefault(); openMenu(e, videoMenu(v)); }}>
                <div className="sthumb"><img src={v.thumbnail} alt="" loading="lazy" onError={(e) => { (e.target as HTMLImageElement).src = `https://i.ytimg.com/vi/${v.id}/hqdefault.jpg`; }} /></div>
                <div className="t">{v.title}</div><div className="s">{v.viewsText ? num(v.viewsText) : ""}</div>
              </div>))}</div>
          : <VideoGrid items={items} />}
        {cont && (items?.length || lists?.length) ? <div className="feed-foot"><div className="spinner dark sm" /></div> : null}
      </div>
    </div>
  );
}

function PlaylistCard({ l }: { l: PlaylistItem }) {
  const open = () => nav.go({ name: "ytplaylist", id: l.id, title: l.title });
  return (
    <div className="pl-card" onClick={open}>
      <div className="pthumb"><div>{l.thumbnail && <img src={l.thumbnail} alt="" loading="lazy" />}
        {l.countText && <span className="badge"><svg viewBox="0 0 24 24" fill="currentColor"><path d="M3 10h11v2H3v-2zm0-4h11v2H3V6zm0 8h7v2H3v-2zm13-1v8l6-4-6-4z" /></svg>{num(l.countText)}</span>}</div></div>
      <div className="t">{l.title}</div>
      <div className="s link">{tr("পুরো প্লেলিস্ট দেখুন", "View full playlist")}</div>
    </div>
  );
}

/** 1.0.11: a YouTube playlist — Play all, or click any video. */
export function YtPlaylistScreen({ id, title }: { id: string; title?: string }) {
  const [head, setHead] = useState<{ title: string | null; owner: string | null; countText: string | null } | null>(null);
  const [items, setItems] = useState<VideoItem[] | null>(null);
  const [cont, setCont] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const busy = useRef(false);
  const run = async () => { setError(null); try { const r = await yt.ytPlaylist(id); setHead(r); setItems(r.page.items); setCont(r.page.continuation); } catch (e: any) { setError(e?.message ?? "Error"); } };
  useEffect(() => { run(); }, [id]);
  const more = async () => {
    if (!cont || busy.current) return; busy.current = true; const c = cont;
    try { const r = await yt.ytPlaylist(id, c); setItems((o) => [...(o ?? []), ...r.page.items.filter((x) => !(o ?? []).some((y) => y.id === x.id))]); setCont(r.page.continuation); }
    catch { /* retry on next scroll */ } finally { busy.current = false; }
  };
  const all = items ?? [];
  const p = usePlayer();
  const play = (i: number, shuffle = false) => {
    if (!all.length) return;
    const list = shuffle ? [...all].sort(() => Math.random() - 0.5) : all;
    player.play(list[shuffle ? 0 : i], list, { expand: true, queueTitle: head?.title ?? title ?? tr("প্লেলিস্ট", "Playlist") });
  };
  return (
    <div className="scroll" onScroll={(e) => { const el = e.currentTarget; if (el.scrollTop + el.clientHeight > el.scrollHeight - 800) more(); }}>
      <div className="channel-page">
        <div className="pl-head">
          <div className="pl-cover">{all[0] && <img src={all[0].thumbnail} alt="" />}</div>
          <div className="grow">
            <h1>{head?.title ?? title}</h1>
            <div className="ch-meta">{[head?.owner, head?.countText ? num(head.countText) : null].filter(Boolean).join(" · ")}</div>
            <div className="btns">
              <button className="btn primary" disabled={!all.length} onClick={() => play(0)}><Icon name="play" />{tr("সব চালান", "Play all")}</button>
              <button className="btn" disabled={!all.length} onClick={() => play(0, true)}><Icon name="repeat" />{tr("এলোমেলো", "Shuffle")}</button>
            </div>
          </div>
        </div>
        {error ? <ErrorBox msg={error} retry={run} /> : !items ? <Loading /> : !items.length ? <Empty icon="library" text={tr("প্লেলিস্টটি খালি", "This playlist is empty")} /> : (
          <div className="row-list pl-rows">
            {items.map((v, i) => <VideoRow key={v.id + i} v={v} index={i} active={p.now?.item.id === v.id} onPlay={() => play(i)} right={null} />)}
          </div>
        )}
        {cont && items?.length ? <div className="feed-foot"><div className="spinner dark sm" /></div> : null}
      </div>
    </div>
  );
}
