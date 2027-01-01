import { useEffect, useState } from "react";
import { Icon } from "../components/Icon";
import { Dialog, openMenu, toast } from "../components/common";
import { tr, num } from "../lib/i18n";
import { ACCENTS, library, settings, useStore } from "../lib/store";
import { SUBTITLE_LANGS, subtitleLangName } from "../lib/translate";
import { locale } from "../lib/innertube";
import { player } from "../lib/player";
import { appInfo, AppInfo, call, on, openExternal, openPath } from "../lib/bridge";
import { latestRelease, newer, Release, UpdateCheckError } from "../lib/services";
import logo from "../assets/nexatube_logo.webp";
import hubLogo from "../assets/nexa_software_hub.png";
import devPhoto from "../assets/developer_photo.webp";
import bkash from "../assets/donate_bkash.webp";
import nagad from "../assets/donate_nagad.webp";
import rocket from "../assets/donate_rocket.webp";

export const WEBSITE_URL = "https://nexatube.pages.dev/";
export const HUB_URL = "https://nexasoftwarehub.pages.dev/";
export const ISSUES_URL = "https://github.com/mdrakibhossainkst/nexa-tube/issues";
export const DEVELOPER_NAME = "Md. Rakib Hossain";
const DONATE = [
  { name: "bKash", number: "01920363264", color: "#E2136E", logo: bkash },
  { name: "Nagad", number: "01920363264", color: "#EC1C24", logo: nagad },
  { name: "Rocket", number: "016192685013", color: "#8C3494", logo: rocket },
];
const group = (d: string) => d.length === 11 ? d.slice(0, 5) + "-" + d.slice(5) : d.length === 12 ? `${d.slice(0, 4)}-${d.slice(4, 8)}-${d.slice(8)}` : d;

function useInfo() { const [i, setI] = useState<AppInfo | null>(null); useEffect(() => { appInfo().then(setI); }, []); return i; }

function Row({ icon, title, sub, onClick, right, className }: { icon: string; title: string; sub?: string; onClick?: (e: React.MouseEvent) => void; right?: React.ReactNode; className?: string }) {
  return <button className={`setting${className ? " " + className : ""}`} onClick={onClick}><Icon name={icon} /><div className="grow"><div className="t">{title}</div>{sub && <div className="s">{sub}</div>}</div>{right}</button>;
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
    // 1.0.9 (Windows): the installer runs by itself (progress bar only, no Next buttons) and opens the new NexaTube
    if (os === "windows") { await call("update_run_installer", { path }).catch(async () => { await openPath(path); setTimeout(() => call("quit"), 1500); }); }
    else { await openPath(path); }
    if (os !== "windows") toast(tr("ইনস্টলার খোলা হয়েছে — নতুন ভার্সন ইনস্টল করুন", "Installer opened — install the new version"));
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
  ["Your account name and picture now show in the profile everywhere — phone, computer and web — instead of just Google.", "Your account name and picture now show in the profile everywhere — phone, computer and web — instead of just Google."],
  ["Desktop design now truly matches the web version — same home, same side menu under the hamburger, same watch page and same search — with only the Back and Forward buttons kept in the software.", "Desktop design now truly matches the web version — same home, same side menu under the hamburger, same watch page and same search — with only the Back and Forward buttons kept in the software."],
  ["Comments fixed: when you are signed in, comments load under the video instead of showing a sign-in expired message or an error.", "Comments fixed: when you are signed in, comments load under the video instead of showing a sign-in expired message or an error."],
  ["Picture-in-picture fixed: pausing in the small window really pauses — the seconds and progress bar stop — and the X button closes it for good instead of opening the big player again.", "Picture-in-picture fixed: pausing in the small window really pauses — the seconds and progress bar stop — and the X button closes it for good instead of opening the big player again."],
  ["Chapters show on the web and in the apps the same way: Bengali digits and chapter titles written before or after the time are recognised too.", "Chapters show on the web and in the apps the same way: Bengali digits and chapter titles written before or after the time are recognised too."],
  ["Special thanks to everyone who uses NexaTube, reports issues, and shares it with friends. Thank you for your support!", "Special thanks to everyone who uses NexaTube, reports issues, and shares it with friends. Thank you for your support!"],
  ["Volume remembered: leave the volume where you like it and NexaTube keeps that level next time you open it or play anything \u2014 change it and the new level is remembered, mute included.", "Volume remembered: leave the volume where you like it and NexaTube keeps that level next time you open it or play anything \u2014 change it and the new level is remembered, mute included."],
  ["Tapping the next video no longer closes the app: while one video loads, tapping another now safely replaces it and plays.", "Tapping the next video no longer closes the app: while one video loads, tapping another now safely replaces it and plays."],
  ["Scrolling fixed everywhere: Search, Home, Library, comments and every list now swipe and drag smoothly, including with a mouse or air mouse. Shorts move to the next one with a drag too.", "Scrolling fixed everywhere: Search, Home, Library, comments and every list now swipe and drag smoothly, including with a mouse or air mouse. Shorts move to the next one with a drag too."],
  ["Topic chips fixed: Tech, Cooking and the other chips on top now load videos instead of showing an empty page.", "Topic chips fixed: Tech, Cooking and the other chips on top now load videos instead of showing an empty page."],
  ["Mini player handle: pull the small player's handle up to make it bigger \u2014 pull far enough and it opens full screen. The corner grip works the same way.", "Mini player handle: pull the small player's handle up to make it bigger \u2014 pull far enough and it opens full screen. The corner grip works the same way."],
  ["Search like YouTube: All now shows mostly full/long videos with a Shorts shelf now and then, instead of a page full of Shorts \u2014 on phone, computer and web.", "Search like YouTube: All now shows mostly full/long videos with a Shorts shelf now and then, instead of a page full of Shorts \u2014 on phone, computer and web."],
  ["Picture-in-picture on desktop: the PiP button now shrinks NexaTube into a small always-on-top window that keeps playing while you work, just like on the web.", "Picture-in-picture on desktop: the PiP button now shrinks NexaTube into a small always-on-top window that keeps playing while you work, just like on the web."],
  ["Desktop matches the web version with all changes, keeping only its Back and Forward buttons. The mobile design follows the web too.", "Desktop matches the web version with all changes, keeping only its Back and Forward buttons. The mobile design follows the web too."],
  ["Share makes a NexaTube link everywhere: sharing from any device copies web-nexatube.pages.dev/watch?v=... \u2014 it plays on the web, or in the app when NexaTube is installed.", "Share makes a NexaTube link everywhere: sharing from any device copies web-nexatube.pages.dev/watch?v=... \u2014 it plays on the web, or in the app when NexaTube is installed."],
  ["Special thanks to everyone who uses NexaTube, reports issues, and shares it with friends. Thank you for your support!", "Special thanks to everyone who uses NexaTube, reports issues, and shares it with friends. Thank you for your support!"],
  ["Picture-in-picture fixed everywhere: shrink a video, then tap another video and it opens big and plays; tap the small video itself and it grows back. No more two screens at once.", "Picture-in-picture fixed everywhere: shrink a video, then tap another video and it opens big and plays; tap the small video itself and it grows back. No more two screens at once."],
  ["Returning from picture-in-picture no longer shows the splash screen, and no video ever plays over the splash. Coming back from the background shows no splash either.", "Returning from picture-in-picture no longer shows the splash screen, and no video ever plays over the splash. Coming back from the background shows no splash either."],
  ["Sign-in with mail and password, like before: Google's own sign-in page opens everywhere — phone, computer and web — and your account stays signed in after that.", "Sign-in with mail and password, like before: Google's own sign-in page opens everywhere — phone, computer and web — and your account stays signed in after that."],
  ["Desktop now matches the web version exactly — same home, same menu, same player — with Back and Forward buttons kept in the software.", "Desktop now matches the web version exactly — same home, same menu, same player — with Back and Forward buttons kept in the software."],
  ["Special thanks to everyone who uses NexaTube, reports issues, and shares it with friends. Thank you for your support!", "Special thanks to everyone who uses NexaTube, reports issues, and shares it with friends. Thank you for your support!"],
  ["Search results like YouTube: long videos show with big thumbnails and the channel name, and Shorts appear the way YouTube shows them \u2014 on phone and computer.", "Search results like YouTube: long videos show with big thumbnails and the channel name, and Shorts appear the way YouTube shows them \u2014 on phone and computer."],
  ["News from NexaTube now shows only once: an admin notification appears one time and never repeats.", "News from NexaTube now shows only once: an admin notification appears one time and never repeats."],
  ["NexaTube on the web has a new address: web-nexatube.pages.dev \u2014 open it in any browser, no install needed.", "NexaTube on the web has a new address: web-nexatube.pages.dev \u2014 open it in any browser, no install needed."],
  ["Accounts, like YouTube: the first account you signed in with on this device continues automatically every time NexaTube opens — no sign-in press. Tap your profile picture to switch to another saved account, add an account (Google shows the accounts it remembers here, one tap to continue), or sign an account out.", "Accounts, like YouTube: the first account you signed in with on this device continues automatically every time NexaTube opens — no sign-in press. Tap your profile picture to switch to another saved account, add an account (Google shows the accounts it remembers here, one tap to continue), or sign an account out."],
  ["Your own playlists: create playlists in Library, add or remove videos from any video's Save menu, rename them, and drag videos \u2014 or use the up/down arrows \u2014 to arrange them in your order.", "Your own playlists: create playlists in Library, add or remove videos from any video's Save menu, rename them, and drag videos \u2014 or use the up/down arrows \u2014 to arrange them in your order."],
  ["Audio only to save data: turn on Audio only in Settings or in the player and NexaTube plays just the sound for every video, with no video data downloaded, until you turn it off.", "Audio only to save data: turn on Audio only in Settings or in the player and NexaTube plays just the sound for every video, with no video data downloaded, until you turn it off."],
  ["Chapters: when a video has chapters, the current chapter name shows in the player and the full chapter list appears below it \u2014 tap any chapter to jump straight to that part.", "Chapters: when a video has chapters, the current chapter name shows in the player and the full chapter list appears below it \u2014 tap any chapter to jump straight to that part."],
  ["Search filters: narrow any search with All, Today, This week, This month, Long videos, Shorts or Live.", "Search filters: narrow any search with All, Today, This week, This month, Long videos, Shorts or Live."],
  ["Continue watching: unfinished videos wait for you on Home with a red progress line, and reopen exactly where you left off. Use \u201cPlay from start\u201d in a video's menu to begin again.", "Continue watching: unfinished videos wait for you on Home with a red progress line, and reopen exactly where you left off. Use \u201cPlay from start\u201d in a video's menu to begin again."],
  ["Channel pages: Videos, Shorts and Playlists tabs now load reliably, even when YouTube refuses the first request.", "Channel pages: Videos, Shorts and Playlists tabs now load reliably, even when YouTube refuses the first request."],
  ["Comment replies: tap \u201cView replies\u201d under any comment to open its replies, with more loading as you go.", "Comment replies: tap \u201cView replies\u201d under any comment to open its replies, with more loading as you go."],
  ["YouTube links now open in NexaTube: tap a shared YouTube link and the video opens here. NexaTube asks once for your phone's permission and takes you straight to the right setting — you can also turn it on any time in Settings.", "YouTube links now open in NexaTube: tap a shared YouTube link and the video opens here. NexaTube asks once for your phone's permission and takes you straight to the right setting — you can also turn it on any time in Settings."],
  ["Opening a video from a link now waits for the splash screen to finish, then the video appears.", "Opening a video from a link now waits for the splash screen to finish, then the video appears."],
  ["Links in video descriptions are now highlighted and tappable — YouTube links open inside NexaTube, other links open in your browser.", "Links in video descriptions are now highlighted and tappable — YouTube links open inside NexaTube, other links open in your browser."],
  ["Hashtags, mentions and timestamps in descriptions are highlighted and tappable too.", "Hashtags, mentions and timestamps in descriptions are highlighted and tappable too."],
  ["Special thanks to everyone who uses NexaTube, reports issues, and shares it with friends. Thank you for your support!", "Special thanks to everyone who uses NexaTube, reports issues, and shares it with friends. Thank you for your support!"],
  ["Home fixed for good: videos load when you open NexaTube — the \"Couldn't load\" screen is gone.", "Home fixed for good: videos load when you open NexaTube — the \"Couldn't load\" screen is gone."],
  ["Home fixed properly: videos now load when you open NexaTube — the \"Couldn't load\" screen that appeared most of the time is gone, and your last videos stay on screen while new ones load.", "Home fixed properly: videos now load when you open NexaTube — the \"Couldn't load\" screen that appeared most of the time is gone, and your last videos stay on screen while new ones load."],
  ["New splash screen: NexaTube now opens with the new splash video on every device.", "New splash screen: NexaTube now opens with the new splash video on every device."],
  ["Home fixed: videos now load reliably when you open NexaTube — the empty screen no longer stays.", "Home fixed: videos now load reliably when you open NexaTube — the empty screen no longer stays."],
  ["Splash screen fixed: NexaTube now opens straight into the animated splash on solid black — no big logo appears before it.", "Splash screen fixed: NexaTube now opens straight into the animated splash on solid black — no big logo appears before it."],
  ["New animated splash screen: the NexaTube logo moves aside and the NexaTube name appears beside it on solid black.", "New animated splash screen: the NexaTube logo moves aside and the NexaTube name appears beside it on solid black."],
  ["Search fixed: searching no longer fails with an error — NexaTube now tries another way automatically if YouTube refuses the first one.", "Search fixed: searching no longer fails with an error — NexaTube now tries another way automatically if YouTube refuses the first one."],
  ["Search is much faster: results load quickly and repeat searches open instantly.", "Search is much faster: results load quickly and repeat searches open instantly."],
  ["Voice search now hears Bangla and English automatically — just tap the mic and speak, there is no language to pick.", "Voice search now hears Bangla and English automatically — just tap the mic and speak, there is no language to pick."],
  ["Long search text fixed: a long search now stays visible and can be scrolled in the search box, and tapping search opens the keyboard at once.", "Long search text fixed: a long search now stays visible and can be scrolled in the search box, and tapping search opens the keyboard at once."],
  ["NexaTube news: important news from NexaTube can now reach you as a notification with the NexaTube logo.", "NexaTube news: important news from NexaTube can now reach you as a notification with the NexaTube logo."],
  ["Special thanks to the user who reported these TV and phone issues and helped us improve NexaTube.", "Special thanks to the user who reported these TV and phone issues and helped us improve NexaTube."],
  ["Mini player: the centre play/pause button now hides by itself while playing — tap the mini player to show it again.", "Mini player: the centre play/pause button now hides by itself while playing — tap the mini player to show it again."],
  ["TV queue: the queue side panel now scrolls with an air-mouse pointer swipe, and the highlighted item shows at once with the remote.", "TV queue: the queue side panel now scrolls with an air-mouse pointer swipe, and the highlighted item shows at once with the remote."],
  ["TV popup player: changing the video in the popup queue no longer leaves a black screen.", "TV popup player: changing the video in the popup queue no longer leaves a black screen."],
  ["Phone: the bottom menu bar now sits close to the bottom edge.", "Phone: the bottom menu bar now sits close to the bottom edge."],
  ["TV: items below the comments bar scroll properly again — scrolling no longer closes the app.", "TV: items below the comments bar scroll properly again — scrolling no longer closes the app."],
  ["স্মার্ট টিভির রিমোটে স্ক্রল করা ঠিক করা হয়েছে, আর পিকচার-ইন-পিকচার (PiP) ঠিক করা হয়েছে", "Smart TV remote scrolling fixed, and picture-in-picture (PiP) fixed"],
  ["এয়ার মাউস ও রিমোট নেভিগেশন ঠিক করা হয়েছে — দিকের বোতামে লাল রিং দেখা যাবে, OK চাপলেই খুলবে (Android)", "Air mouse and remote navigation fixed — direction keys show a clear red ring, OK opens it (Android)"],
  ["নতুন স্প্ল্যাশ স্ক্রিন — নিচের দিকে Nexa Software Hub-এর ব্র্যান্ডিং; ডার্ক/লাইট ডিভাইসের সঙ্গে নিজে নিজে মিলবে, চাইলে Settings থেকে নিজে ঠিক করা যাবে", "New splash screen with Nexa Software Hub branding near the bottom; dark/light follows your device automatically, or set it yourself in Settings"],
  ["নতুন স্প্ল্যাশ স্ক্রিন — NexaTube লোগোর সঙ্গে Nexa Software Hub লোগো: A product of Nexa Software Hub", "New splash screen: the NexaTube logo with the Nexa Software Hub logo — A product of Nexa Software Hub"],
  ["About-এ ডেভেলপারের নতুন ছবি", "New developer photo in About"],
  ["প্রতিটি নোটিফিকেশনে NexaTube-এর নিজের লোগো", "Every notification now carries NexaTube's own logo"],
  ["ভিডিও অনেক তাড়াতাড়ি শুরু হয় — প্রথম ছবি আসার আগের অপেক্ষা অনেক কমেছে", "Videos start much faster, with far less waiting before the first frame"],
  ["স্ক্রল ও প্লেব্যাক আরও মসৃণ — ভারী গ্লাস-ব্লার লেয়ার সরানো হয়েছে, ছবি সঠিক মাপে লোড হয়", "Smoother scrolling and playback: heavy glass-blur layers removed, images decoded at the right size"],
  ["সব জায়গায় বড় ও পরিষ্কার আইকন — ওপরের বার, কার্ড, সার্চ, প্লেয়ার ও সেটিংসে", "Bigger, clearer icons everywhere — top bar, cards, search, player and settings"],
  ["স্ক্রল করার সময় নিচের বার আর ভিডিও ঢেকে রাখে না", "The bottom bar no longer covers videos while you scroll"],
  ["লম্বা (পোর্ট্রেট) ফুলস্ক্রিনে পুরো ভিডিও কালো বারসহ দেখা যায়, জুম বা কাটা হয় না", "Portrait fullscreen shows the whole video with black bars, never zoomed or cropped"],
  ["সমস্যা জানান — যেকোনো সমস্যা স্ক্রিনশটসহ সরাসরি ডেভেলপারকে জানানো যায়", "Report a problem — send any problem, with a screenshot, straight to the developer"],
  ["নতুন Crystal Clear ডিজাইন — পরিষ্কার কাঁচের মতো গ্লাস, ডার্ক ও লাইট দুটোতেই", "New Crystal Clear design — clear liquid glass in dark and light"],
  ["ছোট প্লেয়ার এখন শুধু ভিডিওর পপআপ — যেকোনো জায়গায় টেনে নেওয়া যায়, কোণা টেনে ছোট-বড়ও করা যায়", "The mini player is now a video-only popup — drag it anywhere, and drag its corner to resize it"],
  ["বামদিকের মেনু এখন শুধু আইকনের সরু রেল — লোগো বা মেনুতে ক্লিক করলেই নামসহ বড় হয়", "The left menu is now a slim icon rail — click the logo or menu to expand it with names"],
  ["হোমে এখন এক সারিতে ৪টি ভিডিও", "Home now shows 4 videos side by side"],
  ["ভয়েস সার্চ — বাংলা বা ইংরেজিতে বললেই খুঁজবে (যে ডিভাইসে চলে)", "Voice search — speak Bengali or English to search (where the device supports it)"],
  ["কমেন্ট এক ট্যাপে বাংলায় অনুবাদ, মূল লেখাও দেখা যায়", "Comments translate into Bengali with one tap; the original stays one tap away"],
  ["স্লিপ টাইমার — সময় ঠিক করে দিলে প্লেব্যাক নিজে থেমে যাবে", "Sleep timer — playback stops by itself after the time you set"],
  ["অ্যাম্বিয়েন্ট মোড — ভিডিওর রঙের নরম আভা ভিডিওর পেছনে", "Ambient mode — a soft glow of the video's colours behind the player"],
  ["প্লেলিস্ট পুরোটা একটানা চালানো যায়, কিউতে চলমান ভিডিও চিহ্নিত থাকে", "Play a whole playlist in order, with the current video highlighted in the queue"],
];
export function WhatsNew() {
  const s = useStore(settings); const info = useInfo();
  if (!info || info.installKind === "dev" || s.seenWhatsNew === info.version) return null;
  const close = () => settings.set((x) => ({ ...x, seenWhatsNew: info.version }));
  return (
    <Dialog onClose={close}>
      <h2>{`What's new — ${info.version}`}</h2>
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
    <div className="group">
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
      <div className="group">
        <Row className="setting-seg" icon="theme" title={tr("থিম", "Theme")} right={<div className="seg" onClick={(e) => e.stopPropagation()}>
          {(["dark", "light", "system"] as const).map((m) => <button key={m} className={s.theme === m ? "on" : ""} onClick={() => set({ theme: m })}>{m === "dark" ? tr("ডার্ক", "Dark") : m === "light" ? tr("লাইট", "Light") : tr("সিস্টেম", "System")}</button>)}
        </div>} />
        <Row icon="language" title={tr("ভাষা", "Language")} sub={s.language === "bn" ? "বাংলা" : "English"} onClick={(e) => openMenu(e, [
          { label: "English", on: s.language === "en", action: () => { set({ language: "en" }); locale.hl = "en"; } },
          { label: "বাংলা", on: s.language === "bn", action: () => { set({ language: "bn" }); locale.hl = "bn"; } }])} />
        <Row className="setting-accent" icon="palette" title={tr("রঙের থিম", "Colour accent")} sub={tr("বোতাম, সুইচ ও প্লেয়ারের রঙ", "Buttons, switches and player colour")} right={<div className="accent-swatches" onClick={(e) => e.stopPropagation()}>
          {ACCENTS.map((a) => <button key={a.id} title={tr(a.bn, a.en)} aria-label={tr(a.bn, a.en)} className={(s.accent || "classic") === a.id ? "on" : ""}
            style={{ background: a.color }} onClick={() => set({ accent: a.id })} />)}
        </div>} />
        <Row icon="region" title={tr("অঞ্চল", "Region")} sub={s.region} onClick={(e) => openMenu(e, [["BD", "Bangladesh"], ["IN", "India"], ["US", "United States"], ["GB", "United Kingdom"], ["SA", "Saudi Arabia"], ["AE", "UAE"], ["MY", "Malaysia"], ["PK", "Pakistan"]]
          .map(([c, n]) => ({ label: n, on: s.region === c, action: () => { set({ region: c }); locale.gl = c; } })))} />
      </div>
      <div className="group-title">{tr("প্লেব্যাক", "Playback")}</div>
      <div className="group">
        <Row icon="hd" title={tr("ভিডিও কোয়ালিটি", "Video quality")} sub={s.quality ? `${num(s.quality)}p` : tr("অটো (নেটওয়ার্ক অনুযায়ী)", "Auto (follows your connection)")} onClick={(e) => openMenu(e, [{ label: tr("অটো (নেটওয়ার্ক অনুযায়ী)", "Auto (follows your connection)"), on: s.quality === 0, action: () => set({ quality: 0 }) }, ...[2160, 1440, 1080, 720, 480, 360, 240].map((h) => ({ label: `${num(h)}p`, on: s.quality === h, action: () => set({ quality: h }) }))])} />
        <Row icon="autoplay" title={tr("অটোপ্লে", "Autoplay")} sub={tr("ভিডিও শেষ হলে পরেরটা চালাবে", "Play the next video when one ends")} onClick={() => set({ autoplay: !s.autoplay })} right={<Switch on={s.autoplay} />} />
        <Row icon="headphones" title={tr("শুধু অডিও (ডেটা বাঁচান)", "Audio only (save data)")}
          sub={tr("চালু থাকলে প্রতিটি ভিডিওতে শুধু শব্দ চলবে, ভিডিওর ডেটা নামবে না। প্লেয়ার থেকেও চালু/বন্ধ করা যায়।", "When on, every video plays sound only and no video data is downloaded. You can also switch it in the player.")}
          onClick={() => player.setAudioOnlySetting(!s.audioOnly)} right={<Switch on={!!s.audioOnly} />} />
        <Row icon="ambient" title={tr("অ্যাম্বিয়েন্ট মোড", "Ambient mode")} sub={tr("ভিডিওর রঙের নরম আভা প্লেয়ারের পেছনে দেখাবে", "A soft glow of the video's colours behind the player")} onClick={() => set({ ambient: !s.ambient })} right={<Switch on={s.ambient} />} />
        <Row icon="cc" title={tr("সাবটাইটেল অনুবাদের ভাষা", "Subtitle translation language")}
          sub={tr(`সাবটাইটেল যেকোনো ভাষা থেকে ${subtitleLangName(s.subtitleLang || "bn", true)} ভাষায় অনুবাদ হবে (প্লেয়ারের CC বোতাম)`, `Subtitles in any language are translated into ${subtitleLangName(s.subtitleLang || "bn", false)} (CC button in the player)`)}
          onClick={(e) => openMenu(e, SUBTITLE_LANGS.map(([code, bn, en]) => ({ label: tr(bn, en), on: (s.subtitleLang || "bn") === code, action: () => set({ subtitleLang: code }) })))} />
      </div>
      <div className="group-title">{tr("পরিবার", "Family")}</div>
      <div className="group">
        <Row icon="shield" title={tr("শিশু মোড (Kids mode)", "Kids mode")}
          sub={tr("হোম ও সার্চে শুধু শিশুদের উপযোগী ভিডিও, কমেন্ট দেখাবে না", "Home and search show only kids-safe videos; comments are hidden")}
          onClick={() => set({ kidsMode: !s.kidsMode })} right={<Switch on={!!s.kidsMode} />} />
      </div>
      <div className="group-title">{tr("YouTube অ্যাকাউন্ট", "YouTube account")}</div>
      <div className="group">
        <Row icon="account" title={tr("আমার YouTube অ্যাকাউন্ট ব্যবহার করুন (ইতিহাস ও সুপারিশ)", "Use my YouTube account (history & recommendations)")}
          sub={lib.ytSignedIn
            ? tr("চালু থাকলে হোমে আপনার অ্যাকাউন্টের সুপারিশ আর লাইব্রেরিতে YouTube ইতিহাস দেখাবে। এই ডিভাইসে প্রথম সাইন ইন করা অ্যাকাউন্টটি প্রতিবার নিজে থেকে চলবে; অন্য অ্যাকাউন্টে যেতে ওপরে ডানদিকে আপনার ছবিতে চাপ দিন।", "When on, Home shows your account's recommendations and Library your YouTube history. The first account signed in on this device continues automatically every time; tap your picture at the top right to switch to another account.")
            : tr("ওপরে ডানদিকের \"সাইন ইন\" বোতাম দিয়ে একবার Google অ্যাকাউন্টে সাইন ইন করুন — তারপর প্রতিবার সেই অ্যাকাউন্ট নিজে থেকে চলবে", "Sign in once with your Google account with the \"Sign in\" button at the top right — after that, that account continues automatically every time")}
          onClick={() => set({ useAccount: !s.useAccount })} right={<Switch on={s.useAccount} />} />
      </div>
      <div className="group-title">{tr("ডাউনলোড", "Downloads")}</div>
      <div className="group">
        <Row icon="folder" title={tr("ভিডিও ফোল্ডার", "Videos folder")} sub={info?.videosDir} onClick={() => info && call("ensure_dir", { path: info.videosDir }).then(() => openPath(info.videosDir))} />
        <Row icon="folder" title={tr("মিউজিক ফোল্ডার (MP3/M4A)", "Music folder (MP3/M4A)")} sub={info?.musicDir} onClick={() => info && call("ensure_dir", { path: info.musicDir }).then(() => openPath(info.musicDir))} />
      </div>
      <StorageGroup />
      <div className="group-title">{tr("প্রাইভেসি", "Privacy")}</div>
      <div className="group">
        <Row icon="chart" title={tr("বেনামি ব্যবহার গণনা", "Anonymous usage count")} sub={tr("দিনে একবার: র‍্যান্ডম আইডি, ভার্সন, সিস্টেম, ভাষা। কোনো নাম বা ইতিহাস নয়।", "Once a day: random id, version, system, language. No name, no history.")} onClick={() => set({ usageStats: !s.usageStats })} right={<Switch on={s.usageStats} />} />
        <Row icon="history" title={tr("দেখার ইতিহাস মুছুন", "Clear watch history")} onClick={() => { library.set((l) => ({ ...l, history: [] })); toast(tr("ইতিহাস মুছে ফেলা হয়েছে", "History cleared")); }} />
        <Row icon="search" title={tr("সার্চ ইতিহাস মুছুন", "Clear search history")} onClick={() => { library.set((l) => ({ ...l, searchHistory: [] })); toast(tr("মুছে ফেলা হয়েছে", "Cleared")); }} />
      </div>
      <div className="group-title">{tr("আপডেট", "Updates")}</div>
      <div className="group">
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
      <div className="hero">
        <img className="logo" src={logo} alt="NexaTube" />
        <p className="vsub" style={{ margin: "10px 0 14px" }}>{tr("বিজ্ঞাপন ছাড়া ইউটিউব ও ইউটিউব মিউজিক", "YouTube and YouTube Music without ads")}</p>
        <div style={{ display: "flex", gap: 8, justifyContent: "center", flexWrap: "wrap" }}>
          <span className="pill">v{num(info?.version ?? "")}</span>
          <button className="pill" onClick={() => openExternal(WEBSITE_URL)}>{tr("ওয়েবসাইট", "Website")} <Icon name="open" size={20} /></button>
          <button className="pill" style={{ color: "var(--pink)", borderColor: "var(--pink)" }} onClick={() => setSupport(true)}><Icon name="heart" size={20} /> {tr("সহায়তা", "Support")}</button>
        </div>
        <div style={{ height: 1, background: "var(--line)", margin: "24px 0" }} />
        <img className="dev-photo" src={devPhoto} alt={DEVELOPER_NAME} />
        <div style={{ fontSize: 11, fontWeight: 600, letterSpacing: 1.2, color: "var(--muted)", marginTop: 12 }}>{tr("ডেভেলপার", "DEVELOPER")}</div>
        <div style={{ fontSize: 18, fontWeight: 600, marginTop: 2 }}>{DEVELOPER_NAME}</div>
        {/* 2.1.4 brand: Nexa Software Hub is the master brand — About carries only
            the Hub logo, slogan and link (one-door rule, no other-app links). */}
        <div style={{ height: 1, background: "var(--line)", margin: "24px 0" }} />
        <button onClick={() => openExternal(HUB_URL)} aria-label="Nexa Software Hub" style={{ display: "block", margin: "0 auto" }}>
          <img src={hubLogo} alt="Nexa Software Hub logo" style={{ width: 72, height: 72, borderRadius: 18, display: "block" }} />
        </button>
        <div style={{ fontSize: 17, fontWeight: 600, marginTop: 10 }}>Nexa Software Hub</div>
        <p className="vsub" style={{ margin: "4px 0 8px" }}>Making everyday work easier.</p>
        <button className="pill" onClick={() => openExternal(HUB_URL)}>nexasoftwarehub.pages.dev <Icon name="open" size={20} /></button>
      </div>
      <div className="group-title">{tr("লিংক", "Links")}</div>
      <div className="group">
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
          <li>Material Symbols, Roboto — Apache-2.0 · Outfit, Noto Sans Bengali — SIL OFL 1.1</li>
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
        <p>{tr(`NexaTube-এ কোনো বিজ্ঞাপন নেই। এটি আপনার কাজে এলে যেকোনো পরিমাণ দিয়ে ${DEVELOPER_NAME}-এর কাজে সহায়তা করতে পারেন — এতে নতুন আপডেট আসতে থাকবে।`,
          `NexaTube has no ads. If it helps you, you can support ${DEVELOPER_NAME}'s work with any amount you like — it keeps the updates coming.`)}</p>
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
