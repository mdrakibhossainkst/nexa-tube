import { useEffect, useRef, useState } from "react";
import { Icon } from "./components/Icon";
import { MenuHost, PlaylistPickerHost, ToastHost } from "./components/common";
import { MiniPlayer, PlayerPage, usePlayer } from "./components/Player";
import { libraryOpen, ChannelScreen, HomeScreen, LibraryScreen, MusicScreen, PlaylistScreen, SearchScreen, ShortsScreen, SubsScreen } from "./screens/Screens";
import { AboutScreen, SettingsScreen, UpdatePopup, WhatsNew, checkUpdate } from "./screens/Settings";
import { nav, TABS, Tab, useNav } from "./lib/nav";
import { installHistoryKeys, useHistory } from "./lib/history";
import { tr } from "./lib/i18n";
import { library, settings, useStore } from "./lib/store";
import * as yt from "./lib/innertube";
import { initDownloads, pingStats } from "./lib/services";
import mark from "./assets/nexatube_mark.webp";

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
}

function SearchBox() {
  const [q, setQ] = useState(""); const [sugs, setSugs] = useState<string[]>([]); const [open, setOpen] = useState(false); const [sel, setSel] = useState(-1);
  const lib = useStore(library); const ref = useRef<HTMLInputElement>(null);
  useEffect(() => { if (!q.trim()) { setSugs([]); return; } const t = setTimeout(() => yt.suggestions(q).then(setSugs), 220); return () => clearTimeout(t); }, [q]);
  useEffect(() => { const k = (e: KeyboardEvent) => { if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "k") { e.preventDefault(); ref.current?.focus(); } }; window.addEventListener("keydown", k); return () => window.removeEventListener("keydown", k); }, []);
  const list = q.trim() ? sugs : lib.searchHistory.slice(0, 8);
  const submit = (text: string) => { const t = text.trim(); if (!t) return; setQ(t); setOpen(false); ref.current?.blur(); const cur = nav.current; if (cur.name === "search") nav.replace({ name: "search", q: t, music: nav.tab === "music" }); else nav.go({ name: "search", q: t, music: nav.tab === "music" }); };
  return (
    <div className="search">
      <Icon name="search" />
      <input ref={ref} value={q} placeholder={tr("ইউটিউবে খুঁজুন (Ctrl+K)", "Search YouTube (Ctrl+K)")} onChange={(e) => { setQ(e.target.value); setOpen(true); setSel(-1); }}
        onFocus={() => setOpen(true)} onBlur={() => setTimeout(() => setOpen(false), 150)}
        onKeyDown={(e) => {
          if (e.key === "Enter") submit(sel >= 0 ? list[sel] : q);
          else if (e.key === "ArrowDown") { e.preventDefault(); setSel((s) => Math.min(list.length - 1, s + 1)); }
          else if (e.key === "ArrowUp") { e.preventDefault(); setSel((s) => Math.max(-1, s - 1)); }
          else if (e.key === "Escape") ref.current?.blur();
        }} />
      {q && <button className="icon-btn" style={{ position: "absolute", right: 2, top: 1 }} onClick={() => setQ("")}><Icon name="close" size={18} /></button>}
      {open && list.length > 0 && <div className="suggest glass">{list.map((s, i) => <button key={s} className={i === sel ? "sel" : ""} onMouseDown={() => submit(s)}><Icon name={q.trim() ? "search" : "history"} />{s}</button>)}</div>}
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
    case "settings": return <SettingsScreen />;
    case "about": return <AboutScreen />;
  }
}

function title(): string {
  const r = nav.current;
  if (r.name === "settings") return tr("সেটিংস", "Settings");
  if (r.name === "about") return tr("অ্যাপ সম্পর্কে", "About");
  if (r.name === "channel") return r.title ?? "";
  if (r.name === "search") return "";
  return "";
}

export default function App() {
  useTheme(); const s = useStore(settings);
  const n = useNav(); const p = usePlayer();
  const [drawer, setDrawer] = useState(false);
  // 1.0.5: follow the window size — below 1000 px the wide guide floats over the page (like youtube.com)
  const [winW, setWinW] = useState(window.innerWidth);
  useEffect(() => { const r = () => setWinW(window.innerWidth); window.addEventListener("resize", r); return () => window.removeEventListener("resize", r); }, []);
  const narrow = winW < 1000;
  useEffect(() => { initDownloads(); checkUpdate(); pingStats(); const t = setInterval(() => checkUpdate(), 6 * 3600_000); return () => clearInterval(t); }, []);
  const h = useHistory();
  useEffect(() => installHistoryKeys(), []);
  const onShorts = n.current.name === "shorts";
  const watching = !!p.now && p.expanded;
  const t = title();
  // Hamburger: wide guide <-> slim rail (like youtube.com). On the watch page the guide slides in over the page.
  const burger = () => { if (watching || narrow) setDrawer(!drawer); else settings.set((x) => ({ ...x, guideOpen: !x.guideOpen })); };
  const goto = (f: () => void) => { p.expanded = false; p.emit(); setDrawer(false); f(); };
  const floating = !watching && narrow && drawer;
  const wide = watching || narrow ? drawer : s.guideOpen;
  const item = (key: string, icon: string, label: string, on: boolean, action: () => void) => (
    <button key={key} className={`g-item${on ? " on" : ""}`} onClick={() => goto(action)} title={label}><Icon name={icon} /><span>{label}</span></button>
  );
  const isTab = (TABS as string[]).includes(n.current.name);
  const guide = (
    <nav className={`guide${wide ? " wide" : " slim"}${watching ? (drawer ? " drawer open" : " drawer") : ""}${floating ? " float" : ""}`}>
      {(watching || floating) && <div className="g-brand"><button className="icon-btn" onClick={() => setDrawer(false)}><Icon name="menu" /></button><img src={mark} alt="" /><b>NexaTube</b></div>}
      {TABS.map((tab) => item(tab, TAB_LABEL[tab][2], tr(TAB_LABEL[tab][0], TAB_LABEL[tab][1]), !watching && n.tab === tab && isTab, () => n.tabTo(tab)))}
      {wide && <div className="g-sep" />}
      {wide && <div className="g-title">{tr("আপনার", "You")}</div>}
      {wide && item("hist", "history", tr("ইতিহাস", "History"), false, () => { libraryOpen.tab = "history"; n.tabTo("library"); })}
      {wide && item("dl", "download", tr("ডাউনলোড", "Downloads"), false, () => { libraryOpen.tab = "downloads"; n.tabTo("library"); })}
      <span className="spacer" />
      {wide && <div className="g-sep" />}
      {item("settings", "settings", tr("সেটিংস", "Settings"), !watching && n.current.name === "settings", () => n.go({ name: "settings" }))}
      {item("about", "info", tr("সম্পর্কে", "About"), !watching && n.current.name === "about", () => n.go({ name: "about" }))}
    </nav>
  );
  return (
    <>
      <div className="ambient"><i /><i /><i /></div>
      <div className={`app${watching ? " watching" : ""}`}>
        <header className="masthead glass">
          <div className="mh-start">
            <button className="icon-btn" onClick={burger} title={tr("মেনু", "Menu")}><Icon name="menu" /></button>
            <button className="icon-btn nav-btn" disabled={!h.canBack} onClick={() => h.back()} title={tr("পেছনে", "Back") + (isMac ? " (⌘[)" : " (Alt+←)")} aria-label={tr("পেছনে", "Back")}><Icon name="back" /></button>
            <button className="icon-btn nav-btn" disabled={!h.canForward} onClick={() => h.forward()} title={tr("সামনে", "Forward") + (isMac ? " (⌘])" : " (Alt+→)")} aria-label={tr("সামনে", "Forward")}><Icon name="forward" /></button>
            <button className="brand" onClick={() => goto(() => n.tabTo("home"))} title="NexaTube"><img src={mark} alt="" /><span>NexaTube</span></button>
          </div>
          <div className="mh-center"><SearchBox /></div>
          <div className="mh-end">
            {t && !watching && <span className="mh-title">{t}</span>}
            <button className="icon-btn" onClick={() => goto(() => n.go({ name: "settings" }))} title={tr("সেটিংস", "Settings")}><Icon name="settings" /></button>
          </div>
        </header>
        <div className="body">
          {floating && <div className="guide-ph" />}
          {guide}
          {(watching || floating) && drawer && <div className="g-scrim" onClick={() => setDrawer(false)} />}
          <main className="main">
            <Page />
            {watching && <PlayerPage />}
          </main>
        </div>
      </div>
      {!(onShorts && p.now?.item.isShort) && <MiniPlayer />}
      <div id="video-park" style={{ position: "fixed", width: 1, height: 1, left: -10, top: -10, overflow: "hidden", opacity: 0, pointerEvents: "none" }} />
      <MenuHost /><PlaylistPickerHost /><ToastHost />
      <WhatsNew /><UpdatePopup />
    </>
  );
}
