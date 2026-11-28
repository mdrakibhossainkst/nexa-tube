import { useEffect, useRef, useState } from "react";
import { Icon } from "./components/Icon";
import { MenuHost, PlaylistPickerHost, ToastHost } from "./components/common";
import { MiniPlayer, PlayerPage, usePlayer } from "./components/Player";
import { ChannelScreen, HomeScreen, LibraryScreen, MusicScreen, PlaylistScreen, SearchScreen, ShortsScreen, SubsScreen } from "./screens/Screens";
import { AboutScreen, SettingsScreen, UpdatePopup, WhatsNew, checkUpdate } from "./screens/Settings";
import { nav, TABS, Tab, useNav } from "./lib/nav";
import { tr } from "./lib/i18n";
import { library, settings, useStore } from "./lib/store";
import * as yt from "./lib/innertube";
import { initDownloads, pingStats } from "./lib/services";
import mark from "./assets/nexatube_mark.png";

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
    case "library": return <LibraryScreen />;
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
  useTheme(); useStore(settings);
  const n = useNav(); const p = usePlayer();
  useEffect(() => { initDownloads(); checkUpdate(); pingStats(); }, []);
  useEffect(() => {
    const k = (e: KeyboardEvent) => { if (e.altKey && e.key === "ArrowLeft") n.back(); };
    const m = (e: MouseEvent) => { if (e.button === 3) n.back(); };
    window.addEventListener("keydown", k); window.addEventListener("mouseup", m);
    return () => { window.removeEventListener("keydown", k); window.removeEventListener("mouseup", m); };
  }, []);
  const onShorts = n.current.name === "shorts";
  const t = title();
  return (
    <>
      <div className="ambient"><i /><i /><i /></div>
      <div className="app">
        <nav className="rail glass">
          <img className="logo" src={mark} alt="NexaTube" />
          {TABS.map((tab) => (
            <button key={tab} className={`rail-btn${n.tab === tab && (TABS as string[]).includes(n.current.name) ? " on" : ""}`} onClick={() => { p.expanded = false; p.emit(); n.tabTo(tab); }}>
              <Icon name={TAB_LABEL[tab][2]} /><span>{tr(TAB_LABEL[tab][0], TAB_LABEL[tab][1])}</span>
            </button>
          ))}
          <span className="spacer" />
          <button className={`rail-btn${n.current.name === "settings" ? " on" : ""}`} onClick={() => { p.expanded = false; p.emit(); n.go({ name: "settings" }); }}><Icon name="settings" /><span>{tr("সেটিংস", "Settings")}</span></button>
          <button className={`rail-btn${n.current.name === "about" ? " on" : ""}`} onClick={() => { p.expanded = false; p.emit(); n.go({ name: "about" }); }}><Icon name="info" /><span>{tr("সম্পর্কে", "About")}</span></button>
        </nav>
        <main className="main">
          <header className="topbar glass">
            {n.stack.length > 1 && <button className="icon-btn" onClick={() => n.back()} title={tr("পেছনে", "Back")}><Icon name="back" /></button>}
            {t ? <h1>{t}</h1> : n.stack.length <= 1 ? <h1>NexaTube</h1> : null}
            <SearchBox />
          </header>
          <Page />
          {p.now && p.expanded && <PlayerPage />}
        </main>
      </div>
      {!(onShorts && p.now?.item.isShort) && <MiniPlayer />}
      <div id="video-park" style={{ position: "fixed", width: 1, height: 1, left: -10, top: -10, overflow: "hidden", opacity: 0, pointerEvents: "none" }} />
      <MenuHost /><PlaylistPickerHost /><ToastHost />
      <WhatsNew /><UpdatePopup />
    </>
  );
}
