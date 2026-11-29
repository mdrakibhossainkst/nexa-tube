import { useEffect, useRef, useState } from "react";
import { Icon } from "../components/Icon";
import { Empty, ErrorBox, Loading, VideoCard, VideoGrid, VideoRow, openMenu, toast, videoMenu } from "../components/common";
import { usePlayer } from "../components/Player";
import * as yt from "../lib/innertube";
import type { ChannelItem, MusicShelf, VideoItem } from "../lib/innertube";
import { FeedSource, homeSource, homeTopics, querySource, shortsFeed, subsSource } from "../lib/feeds";
import { tr, num } from "../lib/i18n";
import { nav } from "../lib/nav";
import { player } from "../lib/player";
import { addSearch, isFavorite, isSubscribed, library, settings, toggleFavorite, toggleSubscribe, useStore } from "../lib/store";
import { accountCookie, accountHistory, accountHome, cancelDownload, fetchSubscriptions, googleSignIn, NotSignedIn, removeDownload, savedCookie, signOutOfYouTube, startGoogleSignIn } from "../lib/services";
import { openPath, revealPath } from "../lib/bridge";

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
  if (!items.length && feed.busy) return <Loading />;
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
  const acc = s.useAccount && lib.ytSignedIn;
  const key = topic ? "topic:" + topic : "home:" + (acc ? "account" : "device");
  const feed = useEndless(key, async () => topic ? querySource(topic) : homeSource({ cookie: await accountCookie(), page: accountHome }));
  return (
    <>
      <div className="chips">
        <button className={`chip${!topic ? " on" : ""}`} onClick={() => { setTopic(null); homeState.topic = null; }}>{tr("আপনার জন্য", "For you")}</button>
        {homeTopics.map(([bn, en, q]) => <button key={q} className={`chip${topic === q ? " on" : ""}`} onClick={() => { setTopic(q); homeState.topic = q; }}>{tr(bn, en)}</button>)}
        <span className="grow" />
        <button className="chip" onClick={() => feed.reset()} title={tr("রিফ্রেশ", "Refresh")}><Icon name="refresh" size={15} /></button>
      </div>
      <div className="scroll">
        {!topic && feed.account && feed.items.length > 0 && <div className="feed-note"><Icon name="account" size={16} />{tr("আপনার YouTube অ্যাকাউন্টের সুপারিশ", "Recommended from your YouTube account")}</div>}
        <EndlessGrid feed={feed} />
      </div>
    </>
  );
}

// ------------------------------------------------------------------ Shorts (vertical, one at a time; wheel / arrow keys = next)
export function ShortsScreen() {
  const [items, setItems] = useState<VideoItem[]>(cache.shorts ?? []);
  const [i, setI] = useState(0);
  const [error, setError] = useState<string | null>(null);
  const p = usePlayer();
  const lock = useRef(0);
  const load = async () => {
    try { const more = await shortsFeed(); setItems((old) => { const ids = new Set(old.map((v) => v.id)); const n = [...old, ...more.filter((v) => !ids.has(v.id))]; cache.shorts = n; return n; }); if (!more.length && !items.length) setError(tr("এখন কোনো শর্টস পাওয়া যায়নি", "No Shorts found right now")); }
    catch (e: any) { if (!items.length) setError(e?.message ?? "Error"); }
  };
  useEffect(() => { if (!items.length) load(); }, []);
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
    const k = (e: KeyboardEvent) => { if (e.key === "ArrowDown") go(1); else if (e.key === "ArrowUp") go(-1); else if (e.code === "Space") { e.preventDefault(); player.toggle(); } };
    window.addEventListener("keydown", k); return () => window.removeEventListener("keydown", k);
  });
  const hostRef = useRef<HTMLDivElement>(null);
  const ready = items.length > 0;
  useEffect(() => { const el = hostRef.current; if (el) el.prepend(player.video); return () => { document.getElementById("video-park")?.appendChild(player.video); }; }, [ready]);
  if (!ready) return <div className="scroll">{error ? <ErrorBox msg={error} retry={load} /> : <Loading />}</div>;
  const fav = cur && isFavorite(cur.id);
  return (
    <div className="shorts" onWheel={(e) => go(e.deltaY > 0 ? 1 : -1)}>
      <div className="short-stage" ref={hostRef} onClick={() => player.toggle()}>
        {p.now?.loading && <div className="center-msg" style={{ pointerEvents: "none" }}><div className="spinner" /></div>}
        {p.now?.error && <div className="center-msg">{p.now.error}</div>}
        <div className="info"><div className="t">{cur?.title}</div><div style={{ fontSize: 13, opacity: .8, marginTop: 4 }}>{cur?.viewsText}</div></div>
      </div>
      <div className="short-side">
        <button className="icon-btn" onClick={() => go(-1)} disabled={i === 0} title={tr("আগের (↑)", "Previous (↑)")}><Icon name="up" /></button>
        <button className="icon-btn" onClick={() => go(1)} title={tr("পরের (↓)", "Next (↓)")}><Icon name="down" /></button>
        {cur && <button className="icon-btn" onClick={() => toggleFavorite(cur)}><Icon name={fav ? "heart" : "heartOutline"} /></button>}
        {cur && <button className="icon-btn" onClick={(e) => openMenu(e, videoMenu(cur))}><Icon name="more" /></button>}
      </div>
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
      <button className="btn primary" style={{ marginTop: 16 }} onClick={() => nav.tabTo("library")}><Icon name="import" />{tr("YouTube থেকে ইমপোর্ট", "Import from YouTube")}</button></div></div>);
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
      <button className={`chip${which === "yt" ? " on" : ""}`} onClick={() => set("yt")}><Icon name="account" size={15} />{tr("YouTube ইতিহাস", "YouTube history")}</button>
    </div>
  );
}

function YtHistory() {
  const [expired, setExpired] = useState(false);
  const feed = useEndless("ythistory", async () => {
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

// ------------------------------------------------------------------ 1.0.6: the ONE place for Google sign-in (Library › YouTube account)
export function useGoogleSignIn() {
  const [, f] = useState(0);
  useEffect(() => { const s = () => f((n) => n + 1); googleSignIn.subs.add(s); return () => { googleSignIn.subs.delete(s); }; }, []);
  return googleSignIn;
}
function AccountCard({ importing, onImport }: { importing: string | null; onImport: () => void }) {
  const lib = useStore(library); const g = useGoogleSignIn();
  const signIn = async () => { const c = await startGoogleSignIn(); if (c) toast(tr("সাইন ইন হয়েছে", "Signed in")); };
  return (
    <div className="acct glass">
      <div className="acct-ic"><Icon name="account" size={26} /></div>
      <div className="grow">
        <div className="t">{tr("YouTube অ্যাকাউন্ট", "YouTube account")}</div>
        <div className="s">{lib.ytSignedIn
          ? tr("Google দিয়ে সাইন ইন করা আছে — সাবস্ক্রিপশন ইমপোর্ট, YouTube ইতিহাস, আপনার সুপারিশ আর কমেন্ট করা চালু।", "Signed in with Google — subscription import, YouTube history, your recommendations and commenting are on.")
            + (lib.lastYtSync ? " " + tr(`শেষ ইমপোর্ট: ${new Date(lib.lastYtSync).toLocaleDateString()}`, `Last import: ${new Date(lib.lastYtSync).toLocaleDateString()}`) : "")
          : g.busy ? tr("নতুন উইন্ডোতে আপনার Google অ্যাকাউন্টে সাইন ইন করুন…", "Sign in to your Google account in the new window…")
          : tr("সাবস্ক্রিপশন ইমপোর্ট, YouTube ইতিহাস ও সুপারিশ আর কমেন্ট করার জন্য Google দিয়ে সাইন ইন করুন। ছাড়াও সব ভিডিও দেখা যায়।", "Sign in with Google to import your subscriptions, see your YouTube history and recommendations, and comment. Everything else works without it.")}</div>
      </div>
      <div className="acct-btns">
        {lib.ytSignedIn ? <>
          <button className="btn primary" disabled={!!importing} onClick={onImport}><Icon name="import" />{importing ?? tr("সাবস্ক্রিপশন ইমপোর্ট", "Import subscriptions")}</button>
          <button className="btn" onClick={async () => { await signOutOfYouTube(); toast(tr("সাইন আউট হয়েছে", "Signed out")); }}><Icon name="close" />{tr("Google থেকে সাইন আউট", "Sign out of Google")}</button>
        </> : <button className="btn primary" onClick={signIn}><Icon name="account" />{g.busy ? tr("সাইন ইন হচ্ছে…", "Signing in…") : tr("Google দিয়ে সাইন ইন", "Sign in with Google")}</button>}
      </div>
    </div>
  );
}

// ------------------------------------------------------------------ Library (history, favourites, playlists, downloads, channels, import)
export type LibTab = "downloads" | "history" | "favorites" | "playlists" | "channels";
/** Which Library tab opens next (the left guide's History / Downloads entries set it). */
export const libraryOpen: { tab: LibTab } = { tab: "downloads" };
export function LibraryScreen() {
  const lib = useStore(library);
  const [tab, setTab0] = useState<LibTab>(libraryOpen.tab);
  const setTab = (t: LibTab) => { libraryOpen.tab = t; setTab0(t); };
  const [importing, setImporting] = useState<string | null>(null);
  const st = useStore(settings);
  const [histWhich0, setHistWhich] = useState<"local" | "yt">("local");
  const histWhich = lib.ytSignedIn && st.useAccount ? histWhich0 : "local";
  const doImport = async () => {
    try {
      let cookie = await savedCookie();
      setImporting(tr("সাবস্ক্রিপশন আনা হচ্ছে…", "Getting your subscriptions…"));
      let list: ChannelItem[];
      try { if (!cookie) throw new NotSignedIn(); list = await fetchSubscriptions(cookie, (n) => setImporting(tr(`${num(n)}টি চ্যানেল পাওয়া গেছে…`, `${n} channels found…`))); }
      catch (e) {
        if (!(e instanceof NotSignedIn)) throw e;
        setImporting(tr("নতুন উইন্ডোতে Google অ্যাকাউন্টে সাইন ইন করুন…", "Sign in to your Google account in the new window…"));
        const c = await startGoogleSignIn(); if (!c) { setImporting(null); return; }
        cookie = c; list = await fetchSubscriptions(cookie, (n) => setImporting(tr(`${num(n)}টি চ্যানেল পাওয়া গেছে…`, `${n} channels found…`)));
      }
      const have = new Set(library.value.subscriptions.map((c) => c.id));
      const added = list.filter((c) => !have.has(c.id));
      library.set((l) => ({ ...l, subscriptions: [...l.subscriptions, ...added], lastYtSync: Date.now(), ytSignedIn: true }));
      cache.subs = undefined;
      toast(tr(`${num(added.length)}টি নতুন চ্যানেল ইমপোর্ট হয়েছে`, `${added.length} new channels imported`));
    } catch (e: any) { toast(tr("তালিকা আনা যায়নি: ", "Could not get the list: ") + (e?.message ?? "")); }
    setImporting(null);
  };
  const T = (id: typeof tab, bn: string, en: string, n: number) => <button className={`chip${tab === id ? " on" : ""}`} onClick={() => setTab(id)}>{tr(bn, en)} · {num(n)}</button>;
  return (
    <div className="scroll">
      <AccountCard importing={importing} onImport={doImport} />
      <div className="tabs">
        {T("downloads", "ডাউনলোড", "Downloads", lib.downloads.length)}
        {T("history", "ইতিহাস", "History", lib.history.length)}
        {T("favorites", "পছন্দের", "Favourites", lib.favorites.length)}
        {T("playlists", "প্লেলিস্ট", "Playlists", lib.playlists.length)}
        {T("channels", "চ্যানেল", "Channels", lib.subscriptions.length)}
      </div>
      {tab === "downloads" && (lib.downloads.length ? <div className="row-list">{lib.downloads.map((d) => (
        <div key={d.key} className="row dl-row" onClick={() => d.state === "done" && d.path ? openPath(d.path) : undefined}>
          <img className="sq" style={{ width: 96, height: 54 }} src={d.thumbnail} alt="" />
          <div className="grow">
            <div className="t">{d.title}</div>
            <div className="s">{d.kind === "video" ? `MP4 · ${num(d.height)}p` : d.kind.toUpperCase()} · {d.state === "done" ? tr("সম্পন্ন", "Done") + (d.size ? ` · ${num((d.size / 1048576).toFixed(1))} MB` : "")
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
        <div className="row-list">{lib.history.map((h) => <VideoRow key={h.item.id} v={h.item} square={!!h.item.isMusic} onPlay={() => player.play(h.item, undefined, { audioOnly: !!h.item.isMusic, expand: !h.item.isMusic })} />)}</div>
      </> : <Empty icon="history" text={tr("দেখার ইতিহাস খালি", "Your watch history is empty")} />)}
      {tab === "favorites" && (lib.favorites.length ? <VideoGrid items={lib.favorites} /> : <Empty icon="heartOutline" text={tr("এখনো কিছু পছন্দে যোগ করা হয়নি", "Nothing in favourites yet")} />)}
      {tab === "playlists" && (lib.playlists.length ? <div className="row-list">{lib.playlists.map((pl) => (
        <div key={pl.id} className="row" onClick={() => nav.go({ name: "playlist", id: pl.id })}>
          <img className="sq" src={pl.items[0]?.thumbnail ?? ""} alt="" /><div className="grow"><div className="t">{pl.name}</div><div className="s">{num(pl.items.length)} {tr("টি ভিডিও", "videos")}</div></div>
        </div>))}</div> : <Empty icon="library" text={tr("কোনো প্লেলিস্ট নেই। ভিডিওর ⋮ মেনু থেকে তৈরি করুন।", "No playlists yet. Create one from a video's ⋮ menu.")} />)}
      {tab === "channels" && (lib.subscriptions.length ? <div className="grid" style={{ gridTemplateColumns: "repeat(auto-fill, minmax(220px, 1fr))" }}>{lib.subscriptions.map((c) => (
        <div key={c.id} className="row" onClick={() => nav.go({ name: "channel", id: c.id, title: c.name })}>
          <img className="avatar" style={{ width: 48, height: 48 }} src={c.avatar ?? ""} alt="" /><div className="grow"><div className="t">{c.name}</div></div>
        </div>))}</div> : <Empty icon="subs" text={tr("কোনো চ্যানেল নেই", "No channels yet")} />)}
    </div>
  );
}

export function PlaylistScreen({ id }: { id: string }) {
  const lib = useStore(library); const pl = lib.playlists.find((p) => p.id === id);
  if (!pl) return <div className="scroll"><Empty icon="library" text={tr("প্লেলিস্ট পাওয়া যায়নি", "Playlist not found")} /></div>;
  return (
    <div className="scroll">
      <div className="section-title">{pl.name}<span className="grow" />
        {pl.items.length > 0 && <button className="btn primary" onClick={() => player.play(pl.items[0], pl.items)}><Icon name="play" />{tr("সব চালান", "Play all")}</button>}
        <button className="btn" onClick={() => { library.set((l) => ({ ...l, playlists: l.playlists.filter((p) => p.id !== id) })); nav.back(); }}><Icon name="delete" />{tr("মুছুন", "Delete")}</button>
      </div>
      <div className="row-list">{pl.items.map((v) => <VideoRow key={v.id} v={v} list={pl.items} right={
        <button className="icon-btn" title={tr("সরান", "Remove")} onClick={(e) => { e.stopPropagation(); library.set((l) => ({ ...l, playlists: l.playlists.map((p) => p.id === id ? { ...p, items: p.items.filter((x) => x.id !== v.id) } : p) })); }}><Icon name="close" /></button>} />)}</div>
    </div>
  );
}

// ------------------------------------------------------------------ Search
export function SearchScreen({ q, music }: { q: string; music?: boolean }) {
  const [items, setItems] = useState<VideoItem[] | null>(null);
  const [cont, setCont] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [isMusic, setIsMusic] = useState(!!music);
  const run = async () => {
    setItems(null); setError(null);
    try {
      if (isMusic) { setItems(await yt.musicSearch(q)); setCont(null); }
      else { const p = await yt.search(q); setItems(p.items.filter((v) => !library.value.hiddenIds.includes(v.id))); setCont(p.continuation); }
    } catch (e: any) { setError(e?.message ?? "Error"); }
  };
  useEffect(() => { addSearch(q); run(); }, [q, isMusic]);
  const more = async () => { if (!cont) return; const c = cont; setCont(null); try { const p = await yt.search(q, c); setItems((o) => [...(o ?? []), ...p.items.filter((v) => !(o ?? []).some((x) => x.id === v.id))]); setCont(p.continuation); } catch { setCont(c); } };
  return (
    <div className="scroll" onScroll={(e) => { const el = e.currentTarget; if (el.scrollTop + el.clientHeight > el.scrollHeight - 600) more(); }}>
      <div className="tabs">
        <button className={`chip${!isMusic ? " on" : ""}`} onClick={() => setIsMusic(false)}>{tr("ভিডিও", "Videos")}</button>
        <button className={`chip${isMusic ? " on" : ""}`} onClick={() => setIsMusic(true)}>{tr("গান", "Songs")}</button>
      </div>
      {error ? <ErrorBox msg={error} retry={run} /> : !items ? <Loading /> : !items.length ? <Empty icon="search" text={tr("কিছু পাওয়া যায়নি", "No results")} />
        : isMusic ? <div className="quick">{items.map((v) => <VideoRow key={v.id} v={v} square list={items} onPlay={() => player.play(v, items, { audioOnly: true, expand: false })} />)}</div>
        : <div className="grid">{items.filter((v) => !v.isShort).map((v) => <VideoCard key={v.id} v={v} list={items.filter((x) => !x.isShort)} />)}</div>}
    </div>
  );
}

// ------------------------------------------------------------------ Channel
export function ChannelScreen({ id, title }: { id: string; title?: string }) {
  const [info, setInfo] = useState<ChannelItem | null>(null);
  const [items, setItems] = useState<VideoItem[] | null>(null);
  const [cont, setCont] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  useStore(library);
  const run = async () => { setError(null); try { const [i, p] = await yt.channel(id); setInfo(i); setItems(p.items); setCont(p.continuation); } catch (e: any) { setError(e?.message ?? "Error"); } };
  useEffect(() => { run(); }, [id]);
  const more = async () => { if (!cont) return; const c = cont; setCont(null); try { const [, p] = await yt.channel(id, c); setItems((o) => [...(o ?? []), ...p.items]); setCont(p.continuation); } catch { setCont(c); } };
  const sub = isSubscribed(id);
  return (
    <div className="scroll" onScroll={(e) => { const el = e.currentTarget; if (el.scrollTop + el.clientHeight > el.scrollHeight - 600) more(); }}>
      <div className="hero glass" style={{ display: "flex", alignItems: "center", gap: 18, textAlign: "left", padding: 20 }}>
        {info?.avatar && <img className="avatar" style={{ width: 84, height: 84 }} src={info.avatar} alt="" />}
        <div className="grow"><div style={{ fontSize: 24, fontWeight: 700 }}>{info?.name ?? title}</div><div className="vsub">{info?.subscribers ?? ""}</div></div>
        <button className={`btn${sub ? "" : " primary"}`} onClick={() => toggleSubscribe({ id, name: info?.name ?? title ?? "", avatar: info?.avatar })}>{sub ? tr("সাবস্ক্রাইব করা হয়েছে", "Subscribed") : tr("সাবস্ক্রাইব", "Subscribe")}</button>
      </div>
      {error ? <ErrorBox msg={error} retry={run} /> : !items ? <Loading /> : <VideoGrid items={items} />}
    </div>
  );
}
