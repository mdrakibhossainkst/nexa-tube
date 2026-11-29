import { useEffect, useState } from "react";
import { Icon } from "../components/Icon";
import { Dialog, openMenu, toast } from "../components/common";
import { tr, num } from "../lib/i18n";
import { library, settings, useStore } from "../lib/store";
import { locale } from "../lib/innertube";
import { appInfo, AppInfo, call, on, openExternal, openPath } from "../lib/bridge";
import { latestRelease, newer, Release, UpdateCheckError } from "../lib/services";
import logo from "../assets/nexatube_logo.webp";
import devPhoto from "../assets/developer_photo.webp";
import bkash from "../assets/donate_bkash.webp";
import nagad from "../assets/donate_nagad.webp";
import rocket from "../assets/donate_rocket.webp";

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
export const updateState = { checking: false, latest: null as Release | null, error: null as string | null, errorKind: null as string | null, lastCheck: 0, progress: -1, phase: "" };
const updSubs = new Set<() => void>();
const updEmit = () => updSubs.forEach((f) => f());
function useUpdate() { const [, f] = useState(0); useEffect(() => { const s = () => f((n) => n + 1); updSubs.add(s); return () => { updSubs.delete(s); }; }, []); return updateState; }

/** 1.0.6: the real reason, not always "no internet". */
export function updateErrorText(u: typeof updateState): string {
  const d = u.error ? ` (${u.error})` : "";
  switch (u.errorKind) {
    case "offline": return tr("এই কম্পিউটার এখন ইন্টারনেটে যুক্ত নেই", "This computer is offline right now");
    case "unreachable": return tr("আপডেট সার্ভারে পৌঁছানো যায়নি — ইন্টারনেট বা ফায়ারওয়াল দেখুন", "Could not reach the update server — check the internet or a firewall") + d;
    case "server": return tr("আপডেট সার্ভার এখন উত্তর দিচ্ছে না, একটু পরে নিজেই আবার দেখবে", "The update server is not answering right now; NexaTube will try again by itself") + d;
    default: return tr("আপডেটের তথ্য পড়া যায়নি, একটু পরে নিজেই আবার দেখবে", "The update information could not be read; NexaTube will try again by itself") + d;
  }
}

export async function checkUpdate(): Promise<Release | null> {
  if (updateState.checking) return updateState.latest;
  updateState.checking = true; updateState.error = null; updateState.errorKind = null; updEmit();
  // 1.0.6: several sources (website copy, GitHub) and retries with growing pauses (3 s, 8 s, 20 s);
  // offline = wait for the "online" event instead of retrying
  const waits = [3000, 8000, 20000];
  for (let i = 0; i <= waits.length; i++) {
    try { updateState.latest = await latestRelease(); updateState.error = null; updateState.errorKind = null; break; }
    catch (e: any) {
      updateState.error = String(e?.message ?? "Error"); updateState.errorKind = e instanceof UpdateCheckError ? e.kind : "invalid";
      if (updateState.errorKind === "offline" || i === waits.length) break;
      await new Promise((r) => setTimeout(r, waits[i]));
    }
  }
  updateState.lastCheck = Date.now(); updateState.checking = false; updEmit();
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
    // 1.0.6: after a failed check, coming back to the window checks again after 1 minute (else 10 minutes)
    const again = () => { const gap = updateState.error ? 60_000 : 10 * 60_000; if (Date.now() - updateState.lastCheck > gap) checkUpdate(); };
    const online = () => checkUpdate();
    const t = setInterval(() => checkUpdate(), 45 * 60_000);
    window.addEventListener("focus", again); window.addEventListener("online", online);
    document.addEventListener("visibilitychange", again);
    return () => { clearInterval(t); window.removeEventListener("focus", again); window.removeEventListener("online", online); document.removeEventListener("visibilitychange", again); };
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
  ["ভিডিওর নিচে কমেন্ট: সেরা কমেন্ট, স্ক্রল করলেই আরও, রিপ্লাই খুলে দেখা — আর Google দিয়ে সাইন ইন থাকলে নিজে কমেন্ট ও রিপ্লাই করা", "Comments under every video: top comments, more as you scroll, open the replies — and, signed in with Google, write your own comments and replies"],
  ["Google সাইন-ইন এখন এক জায়গায়: লাইব্রেরির \"YouTube অ্যাকাউন্ট\" কার্ড (সাইন ইন, সাবস্ক্রিপশন ইমপোর্ট, সাইন আউট)", "Google sign-in now lives in one place: the \"YouTube account\" card in Library (sign in, import subscriptions, sign out)"],
  ["স্লিপ টাইমার: প্লেয়ারের ⚙ থেকে সময় বেছে নিন — সময় শেষ হলে ভিডিও থেমে যায়", "Sleep timer: pick a time in the player's ⚙ menu — playback pauses when the time is up"],
  ["সেটিংস › স্টোরেজ: ক্যাশ কত জায়গা নিচ্ছে দেখুন আর এক চাপে মুছুন (সাইন-ইন ও ডাউনলোড থাকে)", "Settings › Storage: see how much space the cache takes and clear it in one click (sign-in and downloads stay)"],
  ["আপডেট চেক আরও নির্ভরযোগ্য: ওয়েবসাইট ও GitHub দুই জায়গা থেকে দেখে, আর না পারলে আসল কারণটা দেখায়", "More reliable update check: it asks the website and GitHub, and shows the real reason when it can't check"],
  ["Mac-এ টাইটেল বার, Finder আর DMG-র ছোট লোগো এখন পরিষ্কার দেখায়; Windows ও Linux আইকনও নতুন করে তৈরি", "The small logo in the Mac title bar, Finder and the DMG is sharp now; Windows and Linux icons were rebuilt too"],
  ["অ্যাপ আরও হালকা: ছবিগুলো ছোট ফরম্যাটে, একটি অপ্রয়োজনীয় ফন্ট বাদ", "Lighter app: smaller pictures and one unneeded font removed"],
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

// ------------------------------------------------------------------ 1.0.6: Storage (cache size + Clear cache)
const mb = (n: number) => n >= 1073741824 ? `${num((n / 1073741824).toFixed(2))} GB` : `${num((n / 1048576).toFixed(n < 10485760 ? 1 : 0))} MB`;
function StorageGroup() {
  const [size, setSize] = useState<number | null>(null);
  const [busy, setBusy] = useState(false);
  const [ask, setAsk] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const load = () => { setErr(null); call<{ bytes: number }>("cache_info").then((r) => setSize(r.bytes)).catch((e) => { setSize(null); setErr(String(e?.message ?? e)); }); };
  useEffect(load, []);
  const clear = async () => {
    setAsk(false); setBusy(true);
    try {
      const r = await call<{ freed: number; left: number; pendingNextStart: boolean; skippedDownloads: boolean }>("cache_clear");
      toast(tr(`${mb(r.freed)} খালি হয়েছে`, `${mb(r.freed)} freed`)
        + (r.pendingNextStart ? tr(" — বাকি " + mb(r.left) + " (এখন ব্যবহার হচ্ছে) অ্যাপ আবার খুললে মুছে যাবে", ` — the other ${mb(r.left)} is in use and is cleared the next time NexaTube starts`) : "")
        + (r.skippedDownloads ? tr(" · চলমান ডাউনলোড রেখে দেওয়া হয়েছে", " · running downloads were left alone") : ""));
    } catch (e: any) { toast(tr("ক্যাশ মোছা যায়নি: ", "Could not clear the cache: ") + (e?.message ?? e)); }
    setBusy(false); load();
  };
  return <>
    <div className="group-title">{tr("স্টোরেজ", "Storage")}</div>
    <div className="group glass">
      <Row icon="storage" title={tr("ক্যাশ", "Cache")}
        sub={busy ? tr("মোছা হচ্ছে…", "Clearing…") : err ? tr("মাপা যায়নি: ", "Could not measure: ") + err : size === null ? tr("মাপা হচ্ছে…", "Measuring…")
          : `${mb(size)} · ` + tr("থাম্বনেইল, ছবি ও ওয়েব ক্যাশ, অসম্পূর্ণ ডাউনলোডের অংশ। ডাউনলোড, সাইন-ইন, ইতিহাস ও সেটিংস থাকবে।", "Thumbnails, pictures and web cache, unfinished download parts. Downloads, sign-in, history and settings stay.")}
        right={<span className="btn" onClick={(e) => { e.stopPropagation(); if (!busy) setAsk(true); }}><Icon name="delete" />{tr("ক্যাশ মুছুন", "Clear cache")}</span>}
        onClick={() => load()} />
    </div>
    {ask && <Dialog onClose={() => setAsk(false)}>
      <h2>{tr("ক্যাশ মুছবেন?", "Clear the cache?")}</h2>
      <p>{tr("সেভ করা থাম্বনেইল, ছবি ও ওয়েব ক্যাশ মুছে যাবে (পরে দরকার হলে আবার নামবে)। আপনার ডাউনলোড, Google সাইন-ইন, ইতিহাস, প্লেলিস্ট ও সেটিংস যেমন আছে থাকবে।",
        "Saved thumbnails, pictures and web cache are removed (they are fetched again when needed). Your downloads, Google sign-in, history, playlists and settings stay as they are.")}</p>
      <div className="btns"><button className="btn" onClick={() => setAsk(false)}>{tr("বাতিল", "Cancel")}</button><button className="btn primary" onClick={clear}><Icon name="delete" />{tr("মুছুন", "Clear")}</button></div>
    </Dialog>}
  </>;
}

// ------------------------------------------------------------------ Settings
export function SettingsScreen() {
  const s = useStore(settings); const lib = useStore(library); const info = useInfo(); const u = useUpdate();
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
          sub={lib.ytSignedIn
            ? tr("চালু থাকলে হোমে আপনার অ্যাকাউন্টের সুপারিশ আর লাইব্রেরিতে YouTube ইতিহাস দেখাবে। সাইন ইন / সাইন আউট: লাইব্রেরি।", "When on, Home shows your account's recommendations and Library your YouTube history. Sign in / sign out: Library.")
            : tr("লাইব্রেরি থেকে Google দিয়ে সাইন ইন করুন", "Sign in with Google from Library")}
          onClick={() => set({ useAccount: !s.useAccount })} right={<Switch on={s.useAccount} />} />
      </div>
      <div className="group-title">{tr("ডাউনলোড", "Downloads")}</div>
      <div className="group glass">
        <Row icon="folder" title={tr("ভিডিও ফোল্ডার", "Videos folder")} sub={info?.videosDir} onClick={() => info && call("ensure_dir", { path: info.videosDir }).then(() => openPath(info.videosDir))} />
        <Row icon="folder" title={tr("মিউজিক ফোল্ডার (MP3/M4A)", "Music folder (MP3/M4A)")} sub={info?.musicDir} onClick={() => info && call("ensure_dir", { path: info.musicDir }).then(() => openPath(info.musicDir))} />
      </div>
      <StorageGroup />
      <div className="group-title">{tr("প্রাইভেসি", "Privacy")}</div>
      <div className="group glass">
        <Row icon="chart" title={tr("বেনামি ব্যবহার গণনা", "Anonymous usage count")} sub={tr("দিনে একবার: র‍্যান্ডম আইডি, ভার্সন, সিস্টেম, ভাষা। কোনো নাম বা ইতিহাস নয়।", "Once a day: random id, version, system, language. No name, no history.")} onClick={() => set({ usageStats: !s.usageStats })} right={<Switch on={s.usageStats} />} />
        <Row icon="history" title={tr("দেখার ইতিহাস মুছুন", "Clear watch history")} onClick={() => { library.set((l) => ({ ...l, history: [] })); toast(tr("ইতিহাস মুছে ফেলা হয়েছে", "History cleared")); }} />
        <Row icon="search" title={tr("সার্চ ইতিহাস মুছুন", "Clear search history")} onClick={() => { library.set((l) => ({ ...l, searchHistory: [] })); toast(tr("মুছে ফেলা হয়েছে", "Cleared")); }} />
      </div>
      <div className="group-title">{tr("আপডেট", "Updates")}</div>
      <div className="group glass">
        <Row icon="update" title={tr("বর্তমান ভার্সন", "Current version") + ` ${num(info?.version ?? "")}`}
          sub={u.progress >= 0 ? phaseText(u) : u.checking ? tr("খোঁজা হচ্ছে…", "Checking…") : u.error ? updateErrorText(u) : upToDate ? tr("আপনার কাছে সর্বশেষ ভার্সন আছে", "You have the latest version") : u.latest ? tr(`নতুন ভার্সন ${num(u.latest.version)} পাওয়া যাচ্ছে`, `New version ${u.latest.version} available`) : ""}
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
