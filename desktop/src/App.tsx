import { useEffect, useRef, useState } from "react";
import { Icon } from "./components/Icon";
import { DownloadHost, MenuHost, PlaylistPickerHost, ToastHost } from "./components/common";
import { MiniPlayer, PlayerPage, usePlayer } from "./components/Player";
import { AccountMenu } from "./components/AccountMenu";
import { ReportProblemHost, openReportProblem } from "./components/ReportProblem";
import { libraryOpen, ChannelScreen, HomeScreen, LibraryScreen, MusicScreen, PlaylistScreen, SearchScreen, ShortsScreen, SubsScreen, YtPlaylistScreen } from "./screens/Screens";
import { AboutScreen, SettingsScreen, UpdatePopup, WhatsNew, checkUpdate } from "./screens/Settings";
import { AnnounceHost } from "./components/AnnounceHost";
import splashVideo from "./assets/nexa_splash.mp4";
import { beginSplash, finishSplash, splashShown } from "./lib/splash";
import { nav, TABS, Tab, useNav } from "./lib/nav";
import { installHistoryKeys, useHistory } from "./lib/history";
import { tr } from "./lib/i18n";
import { library, settings, useStore } from "./lib/store";
import * as yt from "./lib/innertube";
import { initDownloads, pingStats } from "./lib/services";
import mark from "./assets/nexatube_mark.webp";
import { isPhone, isTauri } from "./lib/bridge";

const isMac = /Mac/i.test(navigator.platform || navigator.userAgent);

const TAB_LABEL: Record<Tab, [string, string, string]> = {
  home: ["হোম", "Home", "home"], shorts: ["শর্টস", "Shorts", "shorts"], music: ["মিউজিক", "Music", "music"],
  subs: ["সাবস্ক্রিপশন", "Subs", "subs"], library: ["লাইব্রেরি", "Library", "library"],
};

function useTheme() {
  const s = useStore(settings);
  const [sysDark, setSysDark] = useState(window.matchMedia?.("(prefers-color-scheme: dark)").matches ?? true);
  useEffect(() => { const m = window.matchMedia?.("(prefers-color-scheme: dark)"); const h = () => setSysDark(m.matches); m?.addEventListener("change", h); return () => m?.removeEventListener("change", h); }, []);
  const theme = s.theme === "system" ? (sysDark ? "dark" : "light") : s.theme;
  useEffect(() => { document.documentElement.dataset.theme = theme; }, [theme]);
  useEffect(() => { document.documentElement.dataset.accent = s.accent || "classic"; }, [s.accent]); // 2.1.3 accent theme
}

// 2.1.0: voice search. The web view's speech recognition (Web Speech API) is used where it
// exists; it starts in the app's language (Bengali for Bangladesh) and the listening panel
// lets the user switch বাংলা / English with one tap. Where the web view has no speech
// recognition, the mic shows an honest note instead of doing nothing.
const speechCtor = () => (window as any).SpeechRecognition || (window as any).webkitSpeechRecognition || null;
export const voiceSupported = () => !!speechCtor();
const scriptLang = (t: string) => /[\u0980-\u09FF]/.test(t) ? "bn" : /[A-Za-z]/.test(t) ? "en" : null;
function SearchBox() {
  const [q, setQ] = useState(""); const [sugs, setSugs] = useState<string[]>([]); const [open, setOpen] = useState(false); const [sel, setSel] = useState(-1); const [focus, setFocus] = useState(false);
  const st = useStore(settings);
  const [voice, setVoice] = useState<null | { lang: string; text: string; err?: string }>(null);
  const recRef = useRef<any>(null);
  const lib = useStore(library); const ref = useRef<HTMLInputElement>(null);
  useEffect(() => { if (!q.trim()) { setSugs([]); return; } const t = setTimeout(() => yt.suggestions(q).then(setSugs), 220); return () => clearTimeout(t); }, [q]);
  useEffect(() => { const k = (e: KeyboardEvent) => { if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "k") { e.preventDefault(); ref.current?.focus(); } }; window.addEventListener("keydown", k); return () => window.removeEventListener("keydown", k); }, []);
  const list = q.trim() ? sugs : lib.searchHistory.slice(0, 8);
  const stopVoice = () => { try { recRef.current?.stop(); } catch { /* already stopped */ } recRef.current = null; setVoice(null); };
  const startVoice = (lang?: string) => {
    const Ctor = speechCtor();
    const use = lang ?? (st.language === "bn" || st.region === "BD" ? "bn-BD" : "en-US");
    if (!Ctor) { setVoice({ lang: use, text: "", err: "unsupported" }); return; }
    try { recRef.current?.abort(); } catch { /* ignore */ }
    const rec = new Ctor();
    rec.lang = use; rec.interimResults = true; rec.continuous = false; rec.maxAlternatives = 5;
    rec.onresult = (e: any) => {
      let interim = "", final = "";
      for (let i = e.resultIndex; i < e.results.length; i++) { const r = e.results[i];
        const alts = Array.from({ length: r.length }, (_, k) => r[k].transcript as string);
        const best = alts.find((t) => /[\u0980-\u09FF]/.test(t)) ?? alts[0] ?? "";
        if (r.isFinal) final += best; else interim += best; }
      const text = (final || interim).trim();
      if (text) { setQ(text); setVoice({ lang: use, text }); }
      if (final.trim()) { recRef.current = null; setVoice(null); submit(final.trim()); }
    };
    rec.onerror = (e: any) => {
      if ((e?.error === "no-speech" || e?.error === "language-not-supported") && !lang) { startVoice(use.startsWith("bn") ? "en-US" : "bn-BD"); return; }
      recRef.current = null; setVoice({ lang: use, text: "", err: e?.error === "not-allowed" || e?.error === "service-not-allowed" ? "denied" : e?.error === "no-speech" ? "nospeech" : "failed" }); };
    rec.onend = () => { if (recRef.current === rec) { recRef.current = null; setVoice((v) => v && !v.err && !v.text ? { ...v, err: "nospeech" } : v?.err ? v : null); } };
    recRef.current = rec;
    setVoice({ lang: use, text: "" });
    try { rec.start(); } catch { setVoice({ lang: use, text: "", err: "failed" }); }
  };
  useEffect(() => () => { try { recRef.current?.abort(); } catch { /* ignore */ } }, []);
  const submit = (text: string) => { const t = text.trim(); if (!t) return; setQ(t); setOpen(false); const inp = ref.current; if (inp) { try { inp.setSelectionRange(t.length, t.length); } catch { /* ignore */ } inp.scrollLeft = inp.scrollWidth; inp.blur(); } const cur = nav.current; if (cur.name === "search") nav.replace({ name: "search", q: t, music: nav.tab === "music" }); else nav.go({ name: "search", q: t, music: nav.tab === "music" }); };
  return (
    <div className={`search${focus ? " focus" : ""}`}>
      <div className="sbox">
        <svg className="lead" viewBox="0 0 24 24" fill="currentColor"><path d="M15.5 14h-.79l-.28-.27A6.47 6.47 0 0 0 16 9.5 6.5 6.5 0 1 0 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z" /></svg>
        <input ref={ref} value={q} enterKeyHint="search" autoComplete="off" placeholder={tr("খুঁজুন", "Search")} onChange={(e) => { setQ(e.target.value); setOpen(true); setSel(-1); }}
          onFocus={() => { setOpen(true); setFocus(true); }} onBlur={() => { setFocus(false); setTimeout(() => setOpen(false), 150); }}
          onKeyDown={(e) => {
            if (e.key === "Enter") submit(sel >= 0 ? list[sel] : q);
            else if (e.key === "ArrowDown") { e.preventDefault(); setSel((s) => Math.min(list.length - 1, s + 1)); }
            else if (e.key === "ArrowUp") { e.preventDefault(); setSel((s) => Math.max(-1, s - 1)); }
            else if (e.key === "Escape") ref.current?.blur();
          }} />
        {q && <button className="sclear" onMouseDown={(e) => e.preventDefault()} onClick={() => { setQ(""); ref.current?.focus(); }} aria-label={tr("মুছুন", "Clear")}><Icon name="close" size={22} /></button>}
      </div>
      {voice && <div className="voice-panel" data-testid={voice.err ? "voice-fallback" : "voice-listening"} role="dialog" aria-label={tr("ভয়েস সার্চ", "Voice search")}>
        {voice.err === "unsupported" ? <>
          <div className="vp-title"><Icon name="mic" />{tr("এই ডিভাইসে ভয়েস সার্চ এখনো চলছে না", "Voice search does not work on this device yet")}</div>
          <p>{tr("এই অ্যাপের ওয়েব ভিউতে কথা শোনার সুবিধা নেই, তাই মাইক দিয়ে খোঁজা যাচ্ছে না। লিখে খুঁজুন।", "This app's web view has no speech recognition, so searching by voice is not possible here. Please type your search.")}</p>
        </> : voice.err ? <>
          <div className="vp-title"><Icon name="mic" />{voice.err === "denied" ? tr("মাইক্রোফোনের অনুমতি দেওয়া হয়নি", "Microphone permission was not given") : voice.err === "nospeech" ? tr("কিছু শোনা যায়নি — আবার বলুন", "Nothing was heard — please speak again") : tr("ভয়েস সার্চ চলল না — আবার চেষ্টা করুন", "Voice search failed — please try again")}</div>
        </> : <>
          <div className="vp-title"><span className="vp-pulse"><Icon name="mic" /></span>{tr("শুনছি… বলুন", "Listening… speak now")}</div>
          <div className="vp-text">{voice.text || tr("বাংলা বা ইংরেজিতে বলুন", "Speak in Bengali or English")}</div>
          {voice.text && scriptLang(voice.text) && <div className="vp-lang">{scriptLang(voice.text) === "bn" ? tr("ভাষা বোঝা গেছে: বাংলা", "Language detected: Bengali") : tr("ভাষা বোঝা গেছে: English", "Language detected: English")}</div>}
        </>}
        <div className="vp-btns">
          <span className="grow" />
          <button className="btn" onClick={stopVoice}>{tr("বন্ধ করুন", "Close")}</button>
        </div>
      </div>}
      <button className="sbtn" onClick={() => submit(q)} title={tr("খুঁজুন", "Search")} aria-label={tr("খুঁজুন", "Search")}><Icon name="search" /></button>
      <button className={`smic${voice && !voice.err ? " listening" : ""}`} data-testid="voice-mic" onMouseDown={(e) => e.preventDefault()}
          onClick={() => voice && !voice.err ? stopVoice() : startVoice()} title={tr("ভয়েস সার্চ — বলুন, বাংলা বা ইংরেজি", "Voice search — speak Bengali or English")} aria-label={tr("ভয়েস সার্চ", "Voice search")}><Icon name="mic" size={24} /></button>
      {open && list.length > 0 && <div className="suggest">{list.map((s, i) => <button key={s} className={i === sel ? "sel" : ""} onMouseDown={() => submit(s)}><Icon name={q.trim() ? "search" : "history"} size={20} />{s}</button>)}</div>}
    </div>
  );
}

function Page() {
  const r = useNav().current;
  switch (r.name) {
    case "home": return <HomeScreen />;
    case "shorts": return <ShortsScreen />;
    case "music": return <MusicScreen />;
    case "subs": return <SubsScreen />;
    case "library": return <LibraryScreen key={libraryOpen.tab} />;
    case "search": return <SearchScreen key={r.q + r.music} q={r.q} music={r.music} />;
    case "channel": return <ChannelScreen key={r.id} id={r.id} title={r.title} />;
    case "playlist": return <PlaylistScreen id={r.id} />;
    case "ytplaylist": return <YtPlaylistScreen key={r.id} id={r.id} title={r.title} />;
    case "settings": return <SettingsScreen />;
    case "about": return <AboutScreen />;
  }
}

function title(): string {
  const r = nav.current;
  if (r.name === "settings") return tr("সেটিংস", "Settings");
  if (r.name === "about") return tr("অ্যাপ সম্পর্কে", "About");
  if (r.name === "search") return "";
  return "";
}

/** Phone layout like the Android app — slim top bar, page, bottom tab bar
 *  (Home · Shorts · Music · Subs · Library); the watch page covers everything. */
function PhoneApp() {
  const n = useNav(); const p = usePlayer();
  const [searching, setSearching] = useState(false);
  useEffect(() => { initDownloads(); checkUpdate(); pingStats(); const t = setInterval(() => checkUpdate(), 6 * 3600_000); return () => clearInterval(t); }, []);
  const onShorts = n.current.name === "shorts";
  const watching = !!p.now && p.expanded;
  const isTab = (TABS as string[]).includes(n.current.name);
  const tabClick = (tab: Tab) => { p.expanded = false; p.emit(); setSearching(false); if (n.current.name === tab) n.refresh(tab); else n.tabTo(tab); };
  const pushed = !isTab;
  const t = title();
  useEffect(() => { if (n.current.name === "search") setSearching(true); }, [n.current]);
  // Web/mobile: tapping the round search button must open the keyboard at once.
  // The SearchBox stays mounted (hidden) so the tap itself can focus its input —
  // browsers only open the keyboard for a focus inside the tap, not after a re-render.
  const openSearch = () => {
    const input = document.querySelector<HTMLInputElement>(".phone-top .search input");
    input?.focus({ preventScroll: true });
    setSearching(true);
  };
  return (
    <>
      <div className={`app phone-app${watching ? " watching" : ""}${onShorts ? " on-shorts" : ""}`}>
        <header className="masthead phone-top">
          {searching
            ? <button className="icon-btn" onClick={() => { setSearching(false); if (n.current.name === "search") n.back(); }} aria-label={tr("পেছনে", "Back")}><Icon name="back" size={27} /></button>
            : pushed ? <button className="icon-btn" onClick={() => n.back()} aria-label={tr("পেছনে", "Back")}><Icon name="back" size={27} /></button>
              : <button className="brand" onClick={() => tabClick("home")} title="NexaTube"><img src={mark} alt="" /><span>Nexa<b className="brand-tube">Tube</b></span></button>}
          <div className={`mh-center${searching ? "" : " search-off"}`} aria-hidden={!searching}><SearchBox /></div>
          {!searching && <>
            {pushed && t && <span className="mh-title">{t}</span>}
            <span className="grow" />
            <button className="icon-btn landscape-search" onClick={openSearch} aria-label={tr("খুঁজুন", "Search")} title={tr("খুঁজুন", "Search")}><Icon name="search" size={27} /></button>
            <button className="icon-btn" data-testid="report-problem" onClick={openReportProblem} title={tr("সমস্যা জানান", "Report a problem")} aria-label={tr("সমস্যা জানান", "Report a problem")}><Icon name="bug" size={27} /></button>
            <button className="icon-btn" onClick={() => n.go({ name: "settings" })} aria-label={tr("সেটিংস", "Settings")}><Icon name="settings" size={27} /></button>
            <button className="icon-btn" onClick={() => n.go({ name: "about" })} aria-label={tr("সম্পর্কে", "About")}><Icon name="info" size={27} /></button>
            <AccountMenu />
          </>}
        </header>
        <div className="body">
          <main className="main">
            <Page />
            {watching && <PlayerPage />}
          </main>
        </div>
        {!watching && <div className="tabbar-wrap">
          <nav className="tabbar">
            {TABS.map((tab) => <button key={tab} data-tab={tab} className={`tb-item${n.tab === tab && isTab ? " on" : ""}`} onClick={() => tabClick(tab)}><Icon name={TAB_LABEL[tab][2]} /><span className="tb-label">{tr(TAB_LABEL[tab][0], TAB_LABEL[tab][1])}</span>{tab === "library" && <span className="tb-you">{tr("আপনি", "You")}</span>}</button>)}
          </nav>
          <button className="tb-search" onClick={openSearch} aria-label={tr("খুঁজুন", "Search")} title={tr("খুঁজুন", "Search")}><Icon name="search" /></button>
        </div>}
      </div>
      {!(onShorts && p.now?.item.isShort) && <MiniPlayer />}
      <div id="video-park" style={{ position: "fixed", width: 1, height: 1, left: -10, top: -10, overflow: "hidden", opacity: 0, pointerEvents: "none" }} />
      <MenuHost /><PlaylistPickerHost /><DownloadHost /><ToastHost /><ReportProblemHost /><AnnounceHost />
      <WhatsNew /><UpdatePopup />
    </>
  );
}

/** Owner-approved splash: supplied video alone, muted, cold start only. */
function Splash() {
  const [gone, setGone] = useState(false);
  const [hide, setHide] = useState(() => splashShown());
  useEffect(() => {
    if (!beginSplash()) { setHide(true); finishSplash(); return; }
    yt.warmAnonCookies();
    const start = Date.now();
    const a = setTimeout(() => setGone(true), 3000);
    const b = setTimeout(() => { setHide(true); finishSplash(); }, 3450);
    const onVis = () => { if (document.visibilityState === "visible" && Date.now() - start >= 3450) { setGone(true); setHide(true); finishSplash(); } };
    document.addEventListener("visibilitychange", onVis);
    window.addEventListener("focus", onVis);
    return () => { clearTimeout(a); clearTimeout(b); document.removeEventListener("visibilitychange", onVis); window.removeEventListener("focus", onVis); };
  }, []);
  if (hide) return null;
  return (<div className={`nexa-splash${gone ? " out" : ""}`} aria-hidden="true">
    <video className="ns-video" src={splashVideo} autoPlay muted playsInline preload="auto" onEnded={() => setGone(true)} onError={() => setGone(true)} />
  </div>);
}

export default function App() {
  useTheme();
  const [,force]=useState(0);
  useEffect(()=>{ const f=()=>force(x=>x+1); window.addEventListener("resize",f); window.addEventListener("orientationchange",f); document.addEventListener("fullscreenchange",f); return ()=>{window.removeEventListener("resize",f);window.removeEventListener("orientationchange",f);document.removeEventListener("fullscreenchange",f)} },[]);
  return <>{isPhone ? <PhoneApp /> : <DesktopApp />}<Splash /></>;
}

function DesktopApp() { const s = useStore(settings); const lib = useStore(library);
  const n = useNav(); const p = usePlayer();
  // 2.1.0 Design A: the left side is a floating glass rail — icon-only by default (logo +
  // menu button at the top, no names); clicking the logo or the menu expands it with full
  // names. On the watch page / a narrow window the expanded guide floats over the page.
  const [winW, setWinW] = useState(window.innerWidth);
  useEffect(() => { const r = () => setWinW(window.innerWidth); window.addEventListener("resize", r); return () => window.removeEventListener("resize", r); }, []);
  const narrow = winW < 1000;
  useEffect(() => { initDownloads(); checkUpdate(); pingStats(); const t = setInterval(() => checkUpdate(), 6 * 3600_000); return () => clearInterval(t); }, []);
  const h = useHistory();
  useEffect(() => { if (isTauri) return installHistoryKeys(); }, []);
  const onShorts = n.current.name === "shorts";
  const watching = !!p.now && p.expanded;
  const t = title();
  // web31: on the watch page the guide collapses to the slim rail (YouTube
  // style) instead of floating open over the video; the hamburger opens it
  // as a drawer only when the user asks, and it closes again on navigation.
  const [watchDrawer, setWatchDrawer] = useState(false);
  useEffect(() => { setWatchDrawer(false); }, [watching, n.current]);
  // web33 (owner): side buttons sit under the hamburger icon-only by default,
  // NexaTube name beside the hamburger; hamburger click shows them with names,
  // click again they go away. On the watch page there are no side buttons at
  // all, only the hamburger, and clicking it brings the icons (drawer).
  const [guideWide, setGuideWide] = useState(false);
  const wide = watching ? watchDrawer : guideWide;
  const overlay = wide && (watching || narrow);
  const toggleGuide = () => { if (watching) setWatchDrawer((x) => !x); else setGuideWide((x) => !x); };
  const goto = (f: () => void) => { p.expanded = false; p.emit(); setWatchDrawer(false); if (narrow) setGuideWide(false); f(); };
  const item = (key: string, icon: string, label: string, on: boolean, action: () => void) => (
    <button key={key} className={`g-item g-${key}${on ? " on" : ""}`} onClick={() => goto(action)} title={label}><Icon name={icon} /><span>{label}</span></button>
  );
  const isTab = (TABS as string[]).includes(n.current.name);
  // 1.0.7: clicking the tab you are already on refreshes it (Home: back to the top + a fresh feed; Shorts: a new set)
  const tabClick = (tab: Tab) => { if (!watching && n.current.name === tab) n.refresh(tab); else n.tabTo(tab); };
  const subs = lib.subscriptions.slice(0, 10);
  const guide = (
    <nav className={`guide${wide ? " wide" : " slim"}${overlay ? " drawer open" : ""}`} data-testid="guide">
      <div className="g-top">
        <button className="g-logo" onClick={toggleGuide} title={wide ? tr("মেনু ছোট করুন", "Collapse menu") : tr("মেনু বড় করুন", "Expand menu")} aria-label="NexaTube">
          <img src={mark} alt="" />{wide && <b>NexaTube</b>}
        </button>
      </div>
      {TABS.map((tab) => item(tab, TAB_LABEL[tab][2], tab === "subs" ? tr("সাবস্ক্রিপশন", "Subscriptions") : tr(TAB_LABEL[tab][0], TAB_LABEL[tab][1]), !watching && n.tab === tab && isTab, () => tabClick(tab)))}
      <div className="g-sep" />
      {wide && <div className="g-title">{tr("আপনার", "You")}</div>}
      {item("fav", "heartOutline", tr("পছন্দের", "Favourites"), false, () => { libraryOpen.tab = "favorites"; n.tabTo("library"); })}
      {item("dl", "download", tr("ডাউনলোড", "Downloads"), false, () => { libraryOpen.tab = "downloads"; n.tabTo("library"); })}
      {item("hist", "history", tr("ইতিহাস", "History"), false, () => { libraryOpen.tab = "history"; n.tabTo("library"); })}
      {item("later", "watchLater", tr("পরে দেখুন", "Watch Later"), false, () => { libraryOpen.tab = "watchLater"; n.tabTo("library"); })}
      {item("settings", "settings", tr("সেটিংস", "Settings"), !watching && n.current.name === "settings", () => n.go({ name: "settings" }))}
      <button className="g-item g-report" data-testid="report-problem" onClick={() => { if (narrow) setGuideWide(false); openReportProblem(); }} title={tr("সমস্যা জানান", "Report a problem")}><Icon name="bug" /><span>{wide ? tr("সমস্যা জানান", "Report a problem") : tr("সমস্যা", "Report")}</span></button>
      {subs.length > 0 && <>
        <div className="g-sep" />
        {wide && <div className="g-title">{tr("সাবস্ক্রিপশন", "Subscriptions")}</div>}
        {subs.map((c) => (
          <button key={c.id} className="g-item g-sub" title={c.name} onClick={() => goto(() => n.go({ name: "channel", id: c.id, title: c.name }))}>
            {c.avatar ? <img className="g-av" src={c.avatar} alt="" loading="lazy" /> : <span className="g-av g-av-l">{(c.name[0] ?? "?").toUpperCase()}</span>}
            <span>{c.name}</span>
          </button>
        ))}
      </>}
      <span className="spacer" />
      {item("about", "info", tr("সম্পর্কে", "About"), !watching && n.current.name === "about", () => n.go({ name: "about" }))}
    </nav>
  );
  return (
    <>
      <div className={`app${watching ? " watching" : ""}`}>
        <div className="body">
          {(!watching || watchDrawer) && guide}
          {overlay && <div className="g-scrim" onClick={toggleGuide} />}
          <div className="main-col">
            <header className="masthead">
              <div className="mh-start">
                {/* Same design/system as web; ONLY difference: back/forward here. */}
                {isTauri && <>
                  <button className="icon-btn nav-btn" disabled={!h.canBack} onClick={() => h.back()} title={tr("পেছনে", "Back")} aria-label={tr("পেছনে", "Back")}><Icon name="back" size={24} /></button>
                  <button className="icon-btn nav-btn" disabled={!h.canForward} onClick={() => h.forward()} title={tr("সামনে", "Forward")} aria-label={tr("সামনে", "Forward")}><Icon name="forward" size={24} /></button>
                </>}
                <button className="icon-btn" data-testid="guide-toggle" onClick={toggleGuide} title={wide ? tr("মেনু লুকান", "Hide menu") : tr("মেনু দেখান", "Show menu")} aria-label={tr("মেনু", "Menu")}><Icon name="menu" size={24} /></button>
                <button className="brand mh-brand" onClick={() => goto(() => tabClick("home"))} title="NexaTube"><img src={mark} alt="" /><span>Nexa<b className="brand-tube">Tube</b></span></button>
              </div>
              <div className="mh-center"><SearchBox /></div>
              <div className="mh-end">
                {t && !watching && <span className="mh-title">{t}</span>}
                <button className="icon-btn" data-testid="report-problem-top" onClick={openReportProblem} title={tr("সমস্যা জানান", "Report a problem")} aria-label={tr("সমস্যা জানান", "Report a problem")}><Icon name="bug" size={24} /></button>
                <AccountMenu />
              </div>
            </header>
            <main className="main">
              <Page />
              {watching && <PlayerPage />}
            </main>
          </div>
        </div>
      </div>
      {!(onShorts && p.now?.item.isShort) && <MiniPlayer />}
      <div id="video-park" style={{ position: "fixed", width: 1, height: 1, left: -10, top: -10, overflow: "hidden", opacity: 0, pointerEvents: "none" }} />
      <MenuHost /><PlaylistPickerHost /><DownloadHost /><ToastHost /><ReportProblemHost /><AnnounceHost />
      <WhatsNew /><UpdatePopup />
    </>
  );
}
