import { useEffect, useState } from "react";
import { Icon } from "../components/Icon";
import { Dialog, openMenu, toast } from "../components/common";
import { tr, num } from "../lib/i18n";
import { library, settings, useStore } from "../lib/store";
import { locale } from "../lib/innertube";
import { appInfo, AppInfo, call, on, openExternal, openPath } from "../lib/bridge";
import { latestRelease, newer, Release, signInToYouTube, signOutOfYouTube } from "../lib/services";
import logo from "../assets/nexatube_logo.png";
import devPhoto from "../assets/developer_photo.png";
import bkash from "../assets/donate_bkash.png";
import nagad from "../assets/donate_nagad.png";
import rocket from "../assets/donate_rocket.png";

export const WEBSITE_URL = "https://nexatube.pages.dev/";
export const ISSUES_URL = "https://github.com/mdrakibhossainkst/nexa-tube/issues";
export const DEVELOPER_NAME = "Md. Rakib Hossain";
const DONATE = [
  { name: "bKash", number: "01920363264", color: "#E2136E", logo: bkash },
  { name: "Nagad", number: "01920363264", color: "#EC1C24", logo: nagad },
  { name: "Rocket", number: "016192685013", color: "#8C3494", logo: rocket },
];
const group = (d: string) => d.length === 11 ? d.slice(0, 5) + "-" + d.slice(5) : d.length === 12 ? `${d.slice(0, 4)}-${d.slice(4, 8)}-${d.slice(8)}` : d;

function useInfo() { const [i, setI] = useState<AppInfo | null>(null); useEffect(() => { appInfo().then(setI); }, []); return i; }

function Row({ icon, title, sub, onClick, right }: { icon: string; title: string; sub?: string; onClick?: (e: React.MouseEvent) => void; right?: React.ReactNode }) {
  return <button className="setting" onClick={onClick}><Icon name={icon} /><div className="grow"><div className="t">{title}</div>{sub && <div className="s">{sub}</div>}</div>{right}</button>;
}
const Switch = ({ on }: { on: boolean }) => <span className={`switch${on ? " on" : ""}`} />;

// ------------------------------------------------------------------ update state (shared with the popup)
export const updateState = { checking: false, latest: null as Release | null, error: null as string | null, progress: -1, phase: "" };
const updSubs = new Set<() => void>();
const updEmit = () => updSubs.forEach((f) => f());
function useUpdate() { const [, f] = useState(0); useEffect(() => { const s = () => f((n) => n + 1); updSubs.add(s); return () => { updSubs.delete(s); }; }, []); return updateState; }

export async function checkUpdate(): Promise<Release | null> {
  if (updateState.checking) return updateState.latest;
  updateState.checking = true; updateState.error = null; updEmit();
  // 1.0.4: retried a few times so a slow network at start-up does not hide the update popup
  for (let i = 0; i < 3; i++) {
    try { updateState.latest = await latestRelease(); updateState.error = null; break; }
    catch (e: any) { updateState.error = e?.message ?? "Error"; await new Promise((r) => setTimeout(r, 4000 * (i + 1))); }
  }
  updateState.checking = false; updEmit();
  return updateState.latest;
}

/** 1.0.5: the old way (download the installer, open it) — only for .deb / .rpm installs, and as a fallback. */
async function installByDownload(r: Release, os: string) {
  updateState.progress = 0; updateState.phase = "downloading"; updEmit();
  const un = await on<number>("update-progress", (p) => { updateState.progress = p; updEmit(); });
  try {
    const path = await call<string>("update_download", { url: r.assetUrl, fileName: r.assetName });
    updateState.progress = 1; updEmit();
    await openPath(path);
    if (os === "windows") setTimeout(() => call("quit"), 1500); // the installer replaces the app
    else toast(tr("ইনস্টলার খোলা হয়েছে — নতুন ভার্সন ইনস্টল করুন", "Installer opened — install the new version"));
  } catch (e: any) { toast(tr("আপডেট ডাউনলোড ব্যর্থ: ", "Update download failed: ") + (e?.message ?? "")); updateState.progress = -1; updateState.phase = ""; updEmit(); }
  un();
}

/** 1.0.5 — like Nexa TG Drive: Update → progress bar 0→100 % (download + install) → the app closes and opens again on the new version. */
export async function installUpdate(r: Release) {
  const info = await appInfo();
  if (updateState.progress >= 0 && updateState.progress < 1) return;
  const debOrRpm = info.os === "linux" && info.installKind !== "appimage";
  if (debOrRpm) { if (r.assetUrl) openExternal(r.assetUrl); else openExternal(WEBSITE_URL); return; } // the system installer opens it
  updateState.progress = 0; updateState.phase = "downloading"; updateState.error = null; updEmit();
  const un = await on<{ phase: string; downloaded?: number; total?: number | null }>("updater-progress", (e) => {
    updateState.phase = e.phase;
    if (e.phase === "downloading" && e.total) updateState.progress = Math.min(0.99, (e.downloaded ?? 0) / e.total);
    if (e.phase === "installing" || e.phase === "restarting") updateState.progress = 1;
    updEmit();
  });
  try {
    await call("updater_install"); // on success the app restarts and never comes back here
  } catch (e: any) {
    un();
    const msg = String(e?.message ?? e ?? "");
    console.warn("[nexatube] in-app update failed, falling back to the installer:", msg);
    updateState.progress = -1; updateState.phase = ""; updEmit();
    if (r.assetUrl) await installByDownload(r, info.os);
    else { toast(tr("আপডেট ব্যর্থ: ", "Update failed: ") + msg); openExternal(WEBSITE_URL); }
    return;
  }
  un();
}

const phaseText = (u: typeof updateState) => u.phase === "restarting" ? tr("আপডেট শেষ — অ্যাপ নতুন করে চালু হচ্ছে…", "Update installed — restarting NexaTube…")
  : u.phase === "installing" ? tr("ইনস্টল হচ্ছে…", "Installing…")
  : tr(`ডাউনলোড হচ্ছে… ${num(Math.round(Math.max(0, u.progress) * 100))}%`, `Downloading… ${Math.round(Math.max(0, u.progress) * 100)}%`);

/** Shown on EVERY app start while a newer version exists (1.0.3: no "once only"). */
export function UpdatePopup() {
  const u = useUpdate(); const info = useInfo();
  // "Later" hides it for this session only; it comes back on the next app start, and at once if an even newer version appears.
  const [closed, setClosed0] = useState<string | null>(null);
  const setClosed = (_: boolean) => setClosed0(u.latest?.version ?? null);
  useEffect(() => {
    // 1.0.4: also checks while the app stays open (every 45 minutes and when the window comes back to the front)
    let last = Date.now();
    const again = () => { if (Date.now() - last > 10 * 60_000) { last = Date.now(); checkUpdate(); } };
    const t = setInterval(() => { last = Date.now(); checkUpdate(); }, 45 * 60_000);
    window.addEventListener("focus", again); window.addEventListener("online", () => checkUpdate());
    return () => { clearInterval(t); window.removeEventListener("focus", again); };
  }, []);
  const busy = u.progress >= 0;
  if (!u.latest || !info || (closed === u.latest.version && !busy) || !newer(u.latest.version, info.version)) return null;
  return (
    <Dialog onClose={() => { if (!busy) setClosed(true); }}>
      <h2>{tr("নতুন আপডেট এসেছে", "A new update is available")}</h2>
      <p>{tr(`NexaTube ${num(u.latest.version)} এখন পাওয়া যাচ্ছে (আপনার আছে ${num(info.version)})।`, `NexaTube ${u.latest.version} is available (you have ${info.version}).`)}</p>
      {u.latest.notes && <p className="selectable" style={{ whiteSpace: "pre-wrap", maxHeight: 220, overflowY: "auto", background: "var(--surface-hi)", borderRadius: 14, padding: 12 }}>{u.latest.notes.replace(/[#*`]/g, "").trim()}</p>}
      {u.progress >= 0 && <>
        <div className="progress" style={{ marginTop: 10 }}><div style={{ width: `${Math.max(2, u.progress * 100)}%` }} /></div>
        <p style={{ marginTop: 8, fontWeight: 600 }}>{phaseText(u)}</p>
      </>}
      <div className="btns">
        {u.progress < 0 && <button className="btn" onClick={() => setClosed(true)}>{tr("পরে", "Later")}</button>}
        <button className="btn primary" disabled={u.progress >= 0} onClick={() => installUpdate(u.latest!)}><Icon name="update" />{tr("এখনই আপডেট করুন", "Update now")}</button>
      </div>
    </Dialog>
  );
}

const WHATS_NEW: [string, string][] = [
  ["পুরো অ্যাপ এখন যেকোনো স্ক্রিন বা উইন্ডো সাইজে নিজে থেকে মানিয়ে নেয় — কোনো বাটন আর কেটে যায় না", "The whole app now fits any screen or window size — no button gets cut off any more"],
  ["ওপরে বাঁ দিকে পেছনে / সামনে যাওয়ার বাটন (মাউসের সাইড বাটন, Alt+← / Alt+→ ও ⌘[ / ⌘] -ও কাজ করে)", "Back / Forward buttons at the top left (mouse side buttons, Alt+← / Alt+→ and ⌘[ / ⌘] work too)"],
  ["অটো আপডেট: Update চাপলে 0 থেকে 100% পর্যন্ত দেখায়, তারপর অ্যাপ নিজেই বন্ধ হয়ে নতুন ভার্সনে খোলে", "Automatic updates: press Update, watch it go from 0 to 100 %, then NexaTube closes and opens again on the new version"],
  ["অসীম ফিড: হোম, টপিক, সাবস্ক্রিপশন — নিচে স্ক্রল করলেই আরও ভিডিও আসে, কখনো শেষ হয় না", "Endless feed: Home, topics and Subscriptions keep loading more videos as you scroll — they never stop"],
  ["আপনার YouTube অ্যাকাউন্ট: Google দিয়ে সাইন ইন থাকলে হোমে আপনার নিজস্ব সুপারিশ আর লাইব্রেরিতে YouTube ইতিহাস — সেটিংসে চালু/বন্ধ", "Your YouTube account: signed in with Google, Home shows your own recommendations and Library your YouTube history — on/off in Settings"],
  ["Mac DMG-তে নতুন লাল ব্যাকগ্রাউন্ড এখন ঠিকমতো দেখা যায়", "The new red Mac DMG background now really shows"],
  ["ঠিক করা হয়েছে: ভিডিও চলার সময় ছবি কালো হয়ে যেত, শব্দ চলত — এখন নিজে থেকেই একই জায়গা থেকে ছবি ফিরে আসে", "Fixed: the picture sometimes turned black while the sound went on — it now comes back by itself, at the same spot"],
];
export function WhatsNew() {
  const s = useStore(settings); const info = useInfo();
  if (!info || info.installKind === "dev" || s.seenWhatsNew === info.version) return null;
  const close = () => settings.set((x) => ({ ...x, seenWhatsNew: info.version }));
  return (
    <Dialog onClose={close}>
      <h2>{tr(`নতুন কী আছে — ${num(info.version)}`, `What's new — ${info.version}`)}</h2>
      <ul>{WHATS_NEW.map(([bn, en]) => <li key={en}>{tr(bn, en)}</li>)}</ul>
      <div className="btns"><button className="btn primary" onClick={close}>{tr("ঠিক আছে", "OK")}</button></div>
    </Dialog>
  );
}

// ------------------------------------------------------------------ Settings
export function SettingsScreen() {
  const s = useStore(settings); const lib = useStore(library); const info = useInfo(); const u = useUpdate();
  const [signing, setSigning] = useState(false);
  const set = (p: Partial<typeof s>) => settings.set((x) => ({ ...x, ...p }));
  const upToDate = u.latest && info && !newer(u.latest.version, info.version);
  return (
    <div className="scroll"><div className="settings">
      <div className="group-title">{tr("চেহারা", "Appearance")}</div>
      <div className="group glass">
        <Row icon="theme" title={tr("থিম", "Theme")} right={<div className="seg" onClick={(e) => e.stopPropagation()}>
          {(["dark", "light", "system"] as const).map((m) => <button key={m} className={s.theme === m ? "on" : ""} onClick={() => set({ theme: m })}>{m === "dark" ? tr("ডার্ক", "Dark") : m === "light" ? tr("লাইট", "Light") : tr("সিস্টেম", "System")}</button>)}
        </div>} />
        <Row icon="language" title={tr("ভাষা", "Language")} sub={s.language === "bn" ? "বাংলা" : "English"} onClick={(e) => openMenu(e, [
          { label: "English", on: s.language === "en", action: () => { set({ language: "en" }); locale.hl = "en"; } },
          { label: "বাংলা", on: s.language === "bn", action: () => { set({ language: "bn" }); locale.hl = "bn"; } }])} />
        <Row icon="region" title={tr("অঞ্চল", "Region")} sub={s.region} onClick={(e) => openMenu(e, [["BD", "Bangladesh"], ["IN", "India"], ["US", "United States"], ["GB", "United Kingdom"], ["SA", "Saudi Arabia"], ["AE", "UAE"], ["MY", "Malaysia"], ["PK", "Pakistan"]]
          .map(([c, n]) => ({ label: n, on: s.region === c, action: () => { set({ region: c }); locale.gl = c; } })))} />
      </div>
      <div className="group-title">{tr("প্লেব্যাক", "Playback")}</div>
      <div className="group glass">
        <Row icon="hd" title={tr("ভিডিও কোয়ালিটি", "Video quality")} sub={s.quality ? `${num(s.quality)}p` : tr("অটো (নেটওয়ার্ক অনুযায়ী)", "Auto (follows your connection)")} onClick={(e) => openMenu(e, [{ label: tr("অটো (নেটওয়ার্ক অনুযায়ী)", "Auto (follows your connection)"), on: s.quality === 0, action: () => set({ quality: 0 }) }, ...[2160, 1440, 1080, 720, 480, 360, 240].map((h) => ({ label: `${num(h)}p`, on: s.quality === h, action: () => set({ quality: h }) }))])} />
        <Row icon="autoplay" title={tr("অটোপ্লে", "Autoplay")} sub={tr("ভিডিও শেষ হলে পরেরটা চালাবে", "Play the next video when one ends")} onClick={() => set({ autoplay: !s.autoplay })} right={<Switch on={s.autoplay} />} />
      </div>
      <div className="group-title">{tr("YouTube অ্যাকাউন্ট", "YouTube account")}</div>
      <div className="group glass">
        <Row icon="account" title={tr("আমার YouTube অ্যাকাউন্ট ব্যবহার করুন (ইতিহাস ও সুপারিশ)", "Use my YouTube account (history & recommendations)")}
          sub={lib.ytSignedIn ? tr("চালু থাকলে হোমে আপনার অ্যাকাউন্টের সুপারিশ আর লাইব্রেরিতে YouTube ইতিহাস দেখাবে। বন্ধ করলে সাধারণ ফিড।", "When on, Home shows your account's recommendations and Library shows your YouTube history. Off = the normal feed.") : tr("প্রথমে Google দিয়ে সাইন ইন করুন", "Sign in with Google first")}
          onClick={() => set({ useAccount: !s.useAccount })} right={<Switch on={s.useAccount} />} />
        {lib.ytSignedIn
          ? <Row icon="close" title={tr("Google থেকে সাইন আউট", "Sign out of Google")} sub={tr("সাইন আউট করলে সাধারণ জনপ্রিয় ফিড দেখাবে", "Signed out = the normal popular feed")} onClick={async () => { await signOutOfYouTube(); toast(tr("সাইন আউট হয়েছে", "Signed out")); }} />
          : <Row icon="account" title={signing ? tr("নতুন উইন্ডোতে সাইন ইন করুন…", "Sign in in the new window…") : tr("Google দিয়ে সাইন ইন", "Sign in with Google")} onClick={async () => { if (signing) return; setSigning(true); try { const c = await signInToYouTube(); if (c) toast(tr("সাইন ইন হয়েছে", "Signed in")); } finally { setSigning(false); } }} />}
      </div>
      <div className="group-title">{tr("ডাউনলোড", "Downloads")}</div>
      <div className="group glass">
        <Row icon="folder" title={tr("ভিডিও ফোল্ডার", "Videos folder")} sub={info?.videosDir} onClick={() => info && call("ensure_dir", { path: info.videosDir }).then(() => openPath(info.videosDir))} />
        <Row icon="folder" title={tr("মিউজিক ফোল্ডার (MP3/M4A)", "Music folder (MP3/M4A)")} sub={info?.musicDir} onClick={() => info && call("ensure_dir", { path: info.musicDir }).then(() => openPath(info.musicDir))} />
      </div>
      <div className="group-title">{tr("প্রাইভেসি", "Privacy")}</div>
      <div className="group glass">
        <Row icon="chart" title={tr("বেনামি ব্যবহার গণনা", "Anonymous usage count")} sub={tr("দিনে একবার: র‍্যান্ডম আইডি, ভার্সন, সিস্টেম, ভাষা। কোনো নাম বা ইতিহাস নয়।", "Once a day: random id, version, system, language. No name, no history.")} onClick={() => set({ usageStats: !s.usageStats })} right={<Switch on={s.usageStats} />} />
        <Row icon="history" title={tr("দেখার ইতিহাস মুছুন", "Clear watch history")} onClick={() => { library.set((l) => ({ ...l, history: [] })); toast(tr("ইতিহাস মুছে ফেলা হয়েছে", "History cleared")); }} />
        <Row icon="search" title={tr("সার্চ ইতিহাস মুছুন", "Clear search history")} onClick={() => { library.set((l) => ({ ...l, searchHistory: [] })); toast(tr("মুছে ফেলা হয়েছে", "Cleared")); }} />
      </div>
      <div className="group-title">{tr("আপডেট", "Updates")}</div>
      <div className="group glass">
        <Row icon="update" title={tr("বর্তমান ভার্সন", "Current version") + ` ${num(info?.version ?? "")}`}
          sub={u.progress >= 0 ? phaseText(u) : u.checking ? tr("খোঁজা হচ্ছে…", "Checking…") : u.error ? tr("দেখা যায়নি: ", "Could not check: ") + u.error : upToDate ? tr("আপনার কাছে সর্বশেষ ভার্সন আছে", "You have the latest version") : u.latest ? tr(`নতুন ভার্সন ${num(u.latest.version)} পাওয়া যাচ্ছে`, `New version ${u.latest.version} available`) : ""}
          right={u.latest && info && newer(u.latest.version, info.version)
            ? <span className="btn primary" onClick={(e) => { e.stopPropagation(); installUpdate(u.latest!); }}>{tr("আপডেট", "Update")}</span>
            : <span className="btn" onClick={(e) => { e.stopPropagation(); checkUpdate(); }}>{tr("চেক করুন", "Check")}</span>} />
      </div>
    </div></div>
  );
}

// ------------------------------------------------------------------ About
export function AboutScreen() {
  const info = useInfo(); useStore(settings);
  const [support, setSupport] = useState(false);
  const [licence, setLicence] = useState(false);
  return (
    <div className="scroll"><div className="settings">
      <div className="hero glass">
        <img className="logo" src={logo} alt="NexaTube" />
        <p className="vsub" style={{ margin: "10px 0 14px" }}>{tr("বিজ্ঞাপন ছাড়া ইউটিউব ও ইউটিউব মিউজিক", "YouTube and YouTube Music without ads")}</p>
        <div style={{ display: "flex", gap: 8, justifyContent: "center", flexWrap: "wrap" }}>
          <span className="pill">v{num(info?.version ?? "")}</span>
          <button className="pill" onClick={() => openExternal(WEBSITE_URL)}>{tr("ওয়েবসাইট", "Website")} <Icon name="open" size={13} /></button>
          <button className="pill" style={{ color: "var(--pink)", borderColor: "var(--pink)" }} onClick={() => setSupport(true)}><Icon name="heart" size={13} /> {tr("সহায়তা", "Support")}</button>
        </div>
        <div style={{ height: 1, background: "var(--line)", margin: "24px 0" }} />
        <img className="dev-photo" src={devPhoto} alt={DEVELOPER_NAME} />
        <div style={{ fontSize: 11, fontWeight: 600, letterSpacing: 1.2, color: "var(--muted)", marginTop: 12 }}>{tr("ডেভেলপার", "DEVELOPER")}</div>
        <div style={{ fontSize: 18, fontWeight: 600, marginTop: 2 }}>{DEVELOPER_NAME}</div>
      </div>
      <div className="group-title">{tr("লিংক", "Links")}</div>
      <div className="group glass">
        <Row icon="language" title={tr("ওয়েবসাইট", "Website")} sub="nexatube.pages.dev" onClick={() => openExternal(WEBSITE_URL)} right={<Icon name="open" size={18} />} />
        <Row icon="heart" title={tr("ডেভেলপারকে সহায়তা করুন", "Support the developer")} sub={tr("বিকাশ · নগদ · রকেট", "bKash · Nagad · Rocket")} onClick={() => setSupport(true)} />
        <Row icon="bug" title={tr("সমস্যা জানান", "Report an issue")} sub={tr("কী ভুল হয়েছে আমাদের জানান", "Tell us what went wrong")} onClick={() => openExternal(ISSUES_URL)} right={<Icon name="open" size={18} />} />
        <Row icon="info" title={tr("ওপেন-সোর্স লাইসেন্স", "Open-source licences")} onClick={() => setLicence(true)} />
      </div>
      <p className="vsub" style={{ textAlign: "center", padding: 20 }}>{tr("NexaTube কোনো অ্যাকাউন্ট চায় না, বিজ্ঞাপন দেখায় না, আপনার ইতিহাস কোথাও পাঠায় না। এটি Google বা YouTube-এর তৈরি বা অনুমোদিত নয়।",
        "NexaTube needs no account, shows no ads and never uploads your history. It is not made or endorsed by Google or YouTube.")}</p>
      {support && <SupportDialog onClose={() => setSupport(false)} />}
      {licence && <Dialog onClose={() => setLicence(false)}>
        <h2>{tr("ওপেন-সোর্স লাইসেন্স", "Open-source licences")}</h2>
        <ul>
          <li>Tauri, tokio, reqwest, hyper, serde — MIT / Apache-2.0</li>
          <li>React — MIT · dash.js — BSD-3-Clause · hls.js — Apache-2.0</li>
          <li>Symphonia (AAC decoder) — MPL-2.0</li>
          <li>LAME MP3 encoder (mp3lame-encoder / mp3lame-sys) — GNU LGPL. {tr("সোর্স কোড:", "Source code:")} lame.sourceforge.io · github.com/DoumanAsh/mp3lame-encoder</li>
          <li>Material Symbols — Apache-2.0 · Outfit, Noto Sans Bengali — SIL OFL 1.1</li>
        </ul>
        <p>{tr("NexaTube-এর নিজের সোর্স কোড GitHub-এ আছে, তাই LGPL লাইব্রেরি বদলে আবার বিল্ড করা যায়।", "NexaTube's own source code is on GitHub, so the LGPL library can be replaced and the app rebuilt.")}</p>
        <div className="btns"><button className="btn primary" onClick={() => setLicence(false)}>{tr("ঠিক আছে", "OK")}</button></div>
      </Dialog>}
    </div></div>
  );
}

export function SupportDialog({ onClose }: { onClose: () => void }) {
  return (
    <Dialog onClose={onClose}>
      <div style={{ textAlign: "center" }}>
        <div style={{ width: 56, height: 56, borderRadius: 28, margin: "0 auto", display: "flex", alignItems: "center", justifyContent: "center", background: "rgba(255,122,156,.14)", color: "var(--pink)" }}><Icon name="heart" size={26} /></div>
        <h2 style={{ marginTop: 10 }}>{tr("NexaTube ভালো লাগছে?", "Enjoying NexaTube?")}</h2>
        <p>{tr(`NexaTube সম্পূর্ণ ফ্রি, কোনো বিজ্ঞাপন নেই। এটি আপনার কাজে এলে যেকোনো পরিমাণ দিয়ে ${DEVELOPER_NAME}-এর কাজে সহায়তা করতে পারেন — এতে নতুন আপডেট আসতে থাকবে।`,
          `NexaTube is free, with no ads. If it helps you, you can support ${DEVELOPER_NAME}'s work with any amount you like — it keeps the updates coming.`)}</p>
      </div>
      {DONATE.map((m) => (
        <div key={m.name} className="donate" style={{ background: m.color + "12" }}>
          <div className="lg"><img src={m.logo} alt={m.name} /></div>
          <div className="grow"><div className="vsub">{m.name} · {tr("পার্সোনাল · সেন্ড মানি", "Personal · Send Money")}</div><div className="num">{group(m.number)}</div></div>
          <button className="btn" onClick={() => { navigator.clipboard?.writeText(m.number); toast(tr(`${m.name} নম্বর কপি হয়েছে`, `${m.name} number copied`)); }}><Icon name="copy" />{tr("কপি", "Copy")}</button>
        </div>
      ))}
      <div className="btns"><button className="btn" onClick={onClose}>{tr("বন্ধ করুন", "Close")}</button></div>
    </Dialog>
  );
}
