// Downloads (video MP4 / MP3 / M4A), update check, anonymous usage ping and "Import from YouTube".
import { appInfo, call, http, notify, on, storeGet, storeSet } from "./bridge";
import * as yt from "./innertube";
import type { ChannelItem, StreamInfo, VideoItem } from "./innertube";
import { audioPool, bestAudio, bestVideo, qh } from "./player";
import type { StreamFormat } from "./innertube";
import { DownloadRow, library, settings } from "./store";
import { tr } from "./i18n";
import { activeOnStart, removeAccount, signInMode, sortAccounts, upsertAccount, SignInMode, YtAccount } from "./accounts";
export type { SignInMode, YtAccount } from "./accounts";

// ------------------------------------------------------------------ downloads
let listening = false;
export function initDownloads() {
  if (listening) return; listening = true;
  on<{ key: string; state: DownloadRow["state"]; progress: number; path?: string; error?: string; size?: number }>("download-progress", (p) => {
    const row = library.value.downloads.find((d) => d.key === p.key);
    // 2.1.6: progress ticks used to rewrite the whole library store to disk
    // several times a second. Only
    // persist on a state change or a >=1% progress step.
    if (row && row.state === p.state && Math.abs((row.progress ?? 0) - p.progress) < 0.01) return;
    library.set((l) => ({ ...l, downloads: l.downloads.map((d) => (d.key === p.key ? { ...d, state: p.state, progress: p.progress, path: p.path ?? d.path, error: p.error, size: p.size ?? d.size } : d)) }));
    if (row && p.state === "done" && row.state !== "done") notify(tr("ডাউনলোড শেষ", "Download finished"), row.title);
    if (row && p.state === "failed" && row.state !== "failed") notify(tr("ডাউনলোড ব্যর্থ", "Download failed"), row.title);
  });
}

/** 1.0.11: one line of the download dialog — EVERY resolution the video really has (2160p, 1440p, …). */
export interface DlOption {
  kind: "video" | "mp3" | "m4a"; height: number; fps: number; container: "mp4" | "webm" | "mp3" | "m4a";
  video: StreamFormat | null; audio: StreamFormat | null; size: number;
}
const durSec = (info: StreamInfo) => (Math.max(0, ...info.formats.map((f) => f.approxDurationMs)) / 1000) || info.lengthSec;
const bytesOf = (f: StreamFormat | null, info: StreamInfo) => !f ? 0 : f.contentLength > 0 ? f.contentLength : Math.round((f.bitrate * durSec(info)) / 8);
const best = (fs: StreamFormat[]) => [...fs].sort((a, b) => b.fps - a.fps || b.bitrate - a.bitrate)[0] ?? null;
/** Which streams make a download of exactly `h`p:
 *  up to 1080p with H.264 → MP4 (H.264 + AAC, plays everywhere);
 *  above 1080p (or no H.264 at that height) → WebM (VP9 + Opus — YouTube's own 4K format), else AV1 MP4 + AAC. */
export function downloadPlan(info: StreamInfo, h: number): DlOption | null {
  const v = info.formats.filter((f) => f.videoOnly && f.height > 0 && qh(f) === h);
  const avc = v.filter((f) => f.mime.startsWith("video/mp4") && f.codecs.startsWith("avc1"));
  const vp9 = v.filter((f) => f.mime.startsWith("video/webm") && (f.codecs.startsWith("vp9") || f.codecs.startsWith("vp09")));
  const av1mp4 = v.filter((f) => f.mime.startsWith("video/mp4") && f.codecs.startsWith("av01"));
  const opus = audioPool(info).filter((f) => f.mime.startsWith("audio/webm")).sort((a, b) => b.bitrate - a.bitrate)[0] ?? null;
  const m4a = bestAudio(info, true);
  let video: StreamFormat | null = null, audio: StreamFormat | null = null, container: "mp4" | "webm" = "mp4";
  if (avc.length && h <= 1080 && m4a) { video = best(avc); audio = m4a; }
  else if (vp9.length && opus) { video = best(vp9); audio = opus; container = "webm"; }
  else if (av1mp4.length && m4a) { video = best(av1mp4); audio = m4a; }
  else if (avc.length && m4a) { video = best(avc); audio = m4a; }
  if (!video || !audio) return null;
  return { kind: "video", height: h, fps: video.fps, container, video, audio, size: bytesOf(video, info) + bytesOf(audio, info) };
}
export function downloadOptions(info: StreamInfo): DlOption[] {
  const hs = [...new Set(info.formats.filter((f) => f.videoOnly && f.height > 0).map(qh))].sort((a, b) => b - a);
  const out = hs.map((h) => downloadPlan(info, h)).filter((x): x is DlOption => !!x);
  const m4a = bestAudio(info, true);
  if (m4a) {
    out.push({ kind: "mp3", height: 0, fps: 0, container: "mp3", video: null, audio: m4a, size: Math.round((durSec(info) * 192000) / 8) });
    out.push({ kind: "m4a", height: 0, fps: 0, container: "m4a", video: null, audio: m4a, size: bytesOf(m4a, info) });
  }
  return out;
}

export async function startDownload(item: VideoItem, kind: "video" | "mp3" | "m4a", height = 1080, given?: StreamInfo, opt?: DlOption) {
  const key = `${item.id}-${kind}-${height}-${Date.now()}`;
  const container = kind === "video" ? (opt?.container === "webm" ? "webm" : "mp4") : kind;
  const row: DownloadRow = { key, id: item.id, title: item.title, channel: item.channel, thumbnail: item.thumbnail, kind, height, container, state: "queued", progress: 0, at: Date.now() };
  library.set((l) => ({ ...l, downloads: [row, ...l.downloads] }));
  notify(tr("ডাউনলোড শুরু হয়েছে", "Download started"), item.title);
  try {
    const info = given ?? (await yt.player(item.id));
    const plan = kind === "video" ? (opt ?? downloadPlan(info, height)) : null;
    const a = plan ? plan.audio : bestAudio(info, true);
    const v = plan ? plan.video : kind === "video" ? bestVideo(info, height, true) : null;
    const muxed = info.formats.filter((f) => !f.audioOnly && !f.videoOnly && f.mime.startsWith("video/mp4")).sort((x, y) => y.height - x.height)[0];
    const part = (f: any) => (f ? { url: f.url, size: f.contentLength || 0 } : null);
    await call("download_start", {
      job: { key, kind, title: item.title || info.title, artist: item.channel || info.author, userAgent: info.userAgent,
        video: part(v), audio: part(a), muxed: part(muxed), container: plan?.container ?? "mp4" },
    });
  } catch (e: any) {
    library.set((l) => ({ ...l, downloads: l.downloads.map((d) => (d.key === key ? { ...d, state: "failed", error: e?.message ?? "Error" } : d)) }));
  }
}
export const cancelDownload = (key: string) => call("download_cancel", { key }).catch(() => {});
export function removeDownload(row: DownloadRow, deleteFile: boolean) {
  if (deleteFile && row.path) call("delete_file", { path: row.path }).catch(() => {});
  library.set((l) => ({ ...l, downloads: l.downloads.filter((d) => d.key !== row.key) }));
}

// ------------------------------------------------------------------ updates
export const REPO = "mdrakibhossainkst/nexa-tube";
export interface Release { version: string; notes: string; url: string; assetName: string; assetUrl: string; size: number }

export function newer(a: string, b: string): boolean {
  const pa = a.split(".").map((x) => parseInt(x) || 0), pb = b.split(".").map((x) => parseInt(x) || 0);
  for (let i = 0; i < Math.max(pa.length, pb.length); i++) { const d = (pa[i] ?? 0) - (pb[i] ?? 0); if (d) return d > 0; }
  return false;
}

/** 1.0.6: where the update information comes from — never api.github.com (60 requests per hour per
 *  internet address; shared addresses hit that limit and 1.0.5 then said "no internet").
 *  1) the website's cached copy of the release's latest.json, 2) GitHub's own latest.json,
 *  3) the website's summary (/api/latest). The same list is used by the installer (Rust, signed). */
export const UPDATE_SOURCES = [
  "https://nexatube.pages.dev/api/latest.json",
  `https://github.com/${REPO}/releases/latest/download/latest.json`,
  "https://nexatube.pages.dev/api/latest",
];

/** Error with a reason the user can read ("offline", "server", "invalid"). */
export class UpdateCheckError extends Error { constructor(msg: string, public kind: "offline" | "unreachable" | "server" | "invalid") { super(msg); } }

function assetNames(ver: string) {
  return {
    exe: `NexaTube-${ver}-windows-x64-setup.exe`, msi: `NexaTube-${ver}-windows-x64.msi`,
    arm: `NexaTube-${ver}-mac-arm64.dmg`, intel: `NexaTube-${ver}-mac-intel.dmg`,
    appimage: `NexaTube-${ver}-linux-x86_64.AppImage`, deb: `NexaTube-${ver}-linux-amd64.deb`, rpm: `NexaTube-${ver}-linux-x86_64.rpm`,
  };
}

async function fromSource(url: string): Promise<{ version: string; notes: string }> {
  let r;
  try { r = await http("GET", url, { "User-Agent": "NexaTube-Desktop", Accept: "application/json", "Cache-Control": "no-cache" }); }
  catch (e: any) { throw new UpdateCheckError(String(e?.message ?? e), "unreachable"); }
  if (r.status === 0) throw new UpdateCheckError(r.body || "no connection", "unreachable");
  if (r.status < 200 || r.status >= 300) throw new UpdateCheckError(`HTTP ${r.status}`, "server");
  let j: any; try { j = JSON.parse(r.body); } catch { throw new UpdateCheckError("not JSON", "invalid"); }
  const version = String(j?.version ?? "").replace(/^v/, "");
  if (!/^\d+\.\d+\.\d+/.test(version)) throw new UpdateCheckError("no version in the answer", "invalid");
  if (j.released === false) throw new UpdateCheckError("not released", "invalid");
  return { version, notes: typeof j.notes === "string" ? j.notes : "" };
}

/** The newest Latest release and the installer that fits this computer (first source that answers). */
export async function latestRelease(): Promise<Release | null> {
  if (typeof navigator !== "undefined" && navigator.onLine === false) throw new UpdateCheckError("offline", "offline");
  const errs: UpdateCheckError[] = [];
  for (const url of UPDATE_SOURCES) {
    try {
      const { version, notes } = await fromSource(url);
      const info = await appInfo(); const n = assetNames(version);
      const name = info.os === "windows" ? n.exe : info.os === "macos" ? (info.arch === "aarch64" ? n.arm : n.intel)
        : info.installKind === "appimage" ? n.appimage : info.installKind === "rpm" ? n.rpm : n.deb;
      const base = `https://github.com/${REPO}/releases/download/v${version}/`;
      return { version, notes: /^NexaTube \d/.test(notes.trim()) ? "" : notes, url: `https://github.com/${REPO}/releases/tag/v${version}`, assetName: name, assetUrl: base + name, size: 0 };
    } catch (e: any) { errs.push(e instanceof UpdateCheckError ? e : new UpdateCheckError(String(e?.message ?? e), "invalid")); console.warn("[nexatube] update source failed:", url, e?.message ?? e); }
  }
  if (typeof navigator !== "undefined" && navigator.onLine === false) throw new UpdateCheckError("offline", "offline");
  // every source failed: "unreachable" only when none of them could be reached at all
  const kind = errs.every((e) => e.kind === "unreachable") ? "unreachable" : errs.some((e) => e.kind === "server") ? "server" : "invalid";
  throw new UpdateCheckError(errs.map((e) => e.message).join(" · "), kind);
}

// ------------------------------------------------------------------ usage stats (anonymous, once a day)
export async function pingStats() {
  const s = settings.value; if (!s.usageStats) return;
  const today = new Date().toISOString().slice(0, 10); if (s.lastPingDay === today) return;
  const info = await appInfo(); if (info.installKind === "dev") return;
  try {
    const r = await http("POST", "https://nexatube-stats.nexa-tg-drive.workers.dev/stats/ping", { "Content-Type": "application/json", "User-Agent": `NexaTube/${info.version}` },
      JSON.stringify({ install_id: s.installId, os: info.os, app_version: info.version, version_code: 11, os_version: info.osVersion.replace(/[^A-Za-z0-9 ._()-]/g, "").slice(0, 40), arch: info.arch, lang: s.language }));
    if (r.status >= 200 && r.status < 300) settings.set((x) => ({ ...x, lastPingDay: today }));
  } catch { /* offline: try again next start */ }
}

// ------------------------------------------------------------------ Import from YouTube (Google sign-in)
async function sha1hex(s: string) {
  const d = await crypto.subtle.digest("SHA-1", new TextEncoder().encode(s));
  return [...new Uint8Array(d)].map((b) => b.toString(16).padStart(2, "0")).join("");
}
async function sidAuth(cookie: string): Promise<string | null> {
  const jar = Object.fromEntries(cookie.split(";").map((c) => c.trim().split(/=(.*)/s)).filter((p) => p.length >= 2).map((p) => [p[0], p[1]]));
  const sapisid = jar["SAPISID"] ?? jar["__Secure-3PAPISID"]; if (!sapisid) return null;
  const t = Math.floor(Date.now() / 1000), o = "https://www.youtube.com";
  const one = async (scheme: string, sid: string) => `${scheme} ${t}_${await sha1hex(`${t} ${sid} ${o}`)}`;
  const parts = [await one("SAPISIDHASH", sapisid)];
  if (jar["__Secure-1PAPISID"]) parts.push(await one("SAPISID1PHASH", jar["__Secure-1PAPISID"]));
  if (jar["__Secure-3PAPISID"]) parts.push(await one("SAPISID3PHASH", jar["__Secure-3PAPISID"]));
  return parts.join(" ");
}

export class NotSignedIn extends Error {}

/** Subscribed channels of the signed-in account (the youtube.com/feed/channels list). */
export async function fetchSubscriptions(cookie: string, onProgress: (n: number) => void): Promise<ChannelItem[]> {
  const out = new Map<string, ChannelItem>(); let cont: string | null = null; let pages = 0;
  do {
    const auth = await sidAuth(cookie); if (!auth) throw new NotSignedIn();
    const body: any = { context: { client: { clientName: "WEB", clientVersion: "2.20251120.01.00", hl: "en", gl: settings.value.region } } };
    if (cont) body.continuation = cont; else body.browseId = "FEchannels";
    const r = await http("POST", "https://www.youtube.com/youtubei/v1/browse?prettyPrint=false", {
      "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
      "Content-Type": "application/json", Origin: "https://www.youtube.com", Referer: "https://www.youtube.com/feed/channels", "X-Origin": "https://www.youtube.com",
      Cookie: cookie, Authorization: auth, "X-Goog-AuthUser": "0", "X-Youtube-Bootstrap-Logged-In": "true", "X-YouTube-Client-Name": "1", "X-YouTube-Client-Version": "2.20251120.01.00",
    }, JSON.stringify(body));
    if (r.status === 401 || r.status === 403) throw new NotSignedIn();
    if (r.status !== 200) throw new Error(`HTTP ${r.status}`);
    const j = JSON.parse(r.body);
    if (pages === 0 && JSON.stringify(j.responseContext?.serviceTrackingParams ?? []).includes('"key":"logged_in","value":"0"')) throw new NotSignedIn();
    yt.extractChannels(j).forEach((c) => out.set(c.id, c));
    onProgress(out.size); cont = yt.findContinuation(j); pages++;
  } while (cont && pages < 60);
  return [...out.values()];
}

// ------------------------------------------------------------------ 1.0.5: the signed-in account's own feed
const WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
const WEB_VER = "2.20251120.01.00";
export const signedOut = (j: any) => JSON.stringify(j?.responseContext?.serviceTrackingParams ?? []).includes('"key":"logged_in","value":"0"');

/** 1.0.6: one authenticated youtube.com InnerTube request (browse / next / comment/create_comment …)
 *  with the session of the Google sign-in (the same session as "Import subscriptions"). */
export async function accountPost(cookie: string, endpoint: string, extra: any, referer = "https://www.youtube.com/"): Promise<any> {
  const auth = await sidAuth(cookie); if (!auth) throw new NotSignedIn();
  const body: any = { context: { client: { clientName: "WEB", clientVersion: WEB_VER, hl: settings.value.language === "bn" ? "bn" : "en", gl: settings.value.region } }, ...extra };
  const r = await http("POST", `https://www.youtube.com/youtubei/v1/${endpoint}?prettyPrint=false`, {
    "User-Agent": WEB_UA, "Content-Type": "application/json", Origin: "https://www.youtube.com", Referer: referer, "X-Origin": "https://www.youtube.com",
    Cookie: cookie, Authorization: auth, "X-Goog-AuthUser": "0", "X-Youtube-Bootstrap-Logged-In": "true", "X-YouTube-Client-Name": "1", "X-YouTube-Client-Version": WEB_VER,
  }, JSON.stringify(body));
  if (r.status === 401 || r.status === 403) throw new NotSignedIn();
  let j: any = null; try { j = JSON.parse(r.body); } catch { /* not JSON */ }
  if (r.status !== 200) throw new Error(j?.error?.message ? `${j.error.message} (HTTP ${r.status})` : `HTTP ${r.status}`);
  return j;
}

/** One authenticated youtube.com browse request (the same session as "Import from YouTube"). */
async function accountBrowse(cookie: string, browseId: string, continuation?: string | null): Promise<any> {
  const ref = browseId === "FEhistory" ? "https://www.youtube.com/feed/history" : "https://www.youtube.com/";
  const j = await accountPost(cookie, "browse", continuation ? { continuation } : { browseId }, ref);
  if (!continuation && signedOut(j)) throw new NotSignedIn();
  return j;
}

/** True when the account feed should be used (signed in + the Settings switch is on). */
export async function accountCookie(): Promise<string | null> {
  if (!settings.value.useAccount || !library.value.ytSignedIn) return null;
  const c = await savedCookie(); return c || null;
}

/** The account's personalised YouTube Home (what YouTube recommends to this person), page by page. */
export async function accountHome(cookie: string, continuation?: string | null): Promise<yt.Page<VideoItem>> {
  const j = await accountBrowse(cookie, "FEwhat_to_watch", continuation);
  return { items: yt.parseVideoList(j).filter((v) => !v.isShort), continuation: yt.findContinuation(j) };
}

/** The account's YouTube watch history, page by page. */
export async function accountHistory(cookie: string, continuation?: string | null): Promise<yt.Page<VideoItem>> {
  const j = await accountBrowse(cookie, "FEhistory", continuation);
  return { items: yt.parseVideoList(j), continuation: yt.findContinuation(j) };
}

// ------------------------------------------------------------------ 1.0.7: YouTube accounts (top-right Sign in / profile picture)
// 2026-12-31: like YouTube — the first account signed in on this device continues
// automatically on every start (accounts.ts activeOnStart); the profile picture
// switches to another saved account for the session. A browser sign-in cannot be
// brought into the app (browser cookies are encrypted and unreadable, and Google
// refuses sign-in in a browser started with a debugging port — tried in 1.0.7),
// so sign-in stays inside NexaTube; its own remembered Google session makes
// "continue" / the account chooser one tap, with no password again.
interface AccountsFile { active: string; list: YtAccount[] }
/** Saved accounts (store key "ytaccounts"); `ytsession` keeps the active cookie for older code. */
export const accounts = { list: [] as YtAccount[], active: "", loaded: false, subs: new Set<() => void>() };
const accEmit = () => accounts.subs.forEach((f) => f());
export const activeAccount = (): YtAccount | null => accounts.list.find((a) => a.id === accounts.active) ?? null;
let loading: Promise<void> | null = null;
async function persist() {
  await storeSet("ytaccounts", { active: accounts.active, list: accounts.list } satisfies AccountsFile);
  await storeSet("ytsession", activeAccount()?.cookie ?? "");
  const a = activeAccount();
  library.set((l) => ({ ...l, ytSignedIn: !!a, ytActive: a?.id ?? "" }));
  accEmit();
}
/** Loads the saved accounts once (1.0.6 single sign-in is taken over as the first account). */
export function loadAccounts(): Promise<void> {
  if (!loading) loading = (async () => {
    const f = await storeGet<AccountsFile>("ytaccounts", { active: "", list: [] });
    accounts.list = sortAccounts(Array.isArray(f.list) ? f.list.filter((a) => a && a.cookie) : []);
    // the first account signed in on this device continues automatically
    accounts.active = activeOnStart(accounts.list);
    if (!accounts.list.length && library.value.ytSignedIn) {
      const old = await storeGet<string>("ytsession", "");
      if (old) accounts.list = [{ id: "a" + Date.now().toString(36), name: "", handle: null, photo: null, cookie: old, added: Date.now() }];
      accounts.active = accounts.list[0]?.id ?? "";
    }
    accounts.loaded = true;
    const a = activeAccount();
    if (f.active !== accounts.active || library.value.ytSignedIn !== !!a || library.value.ytActive !== (a?.id ?? "")) await persist();
    else accEmit();
    // name / picture for an account taken over from 1.0.6
    if (a && (!a.name || !a.photo || !a.email)) refreshAccountInfo(a.id);
  })();
  return loading;
}

export const savedCookie = async () => { await loadAccounts(); return activeAccount()?.cookie ?? ""; };
export const saveCookie = async (c: string) => { await loadAccounts(); const a = activeAccount(); if (a) { a.cookie = c; await persist(); } };

/** Name, @handle and picture of the account a cookie belongs to (InnerTube WEB account/account_menu). */
export async function fetchAccountInfo(cookie: string): Promise<{ name: string; handle: string | null; photo: string | null; email?: string | null } | null> {
  try {
    const j = await accountPost(cookie, "account/account_menu", {});
    return parseAccountMenu(j);
  } catch { return null; }
}
const txt = (o: any): string | null => !o ? null : typeof o === "string" ? o : typeof o.simpleText === "string" ? o.simpleText : Array.isArray(o.runs) ? o.runs.map((r: any) => r?.text ?? "").join("") || null : null;
/** account/account_menu → header.activeAccountHeaderRenderer {accountName, accountPhoto, channelHandle}. */
export function parseAccountMenu(j: any): { name: string; handle: string | null; photo: string | null; email?: string | null } | null {
  const find = (o: any): any => { if (!o || typeof o !== "object") return null; if (o.activeAccountHeaderRenderer) return o.activeAccountHeaderRenderer; for (const k of Object.keys(o)) { const r = find(o[k]); if (r) return r; } return null; };
  const h = find(j); if (!h) return null;
  const name = txt(h.accountName); if (!name) return null;
  const thumbs: any[] = h.accountPhoto?.thumbnails ?? [];
  let photo: string | null = [...thumbs].sort((a, b) => (b?.width ?? 0) - (a?.width ?? 0))[0]?.url ?? null;
  if (photo?.startsWith("//")) photo = "https:" + photo;
  if (photo && !/^https:\/\//.test(photo)) photo = null;
  return { name, handle: txt(h.channelHandle), photo, email: txt(h.email) ?? txt(h.accountEmail) };
}
async function refreshAccountInfo(id: string) {
  const a = accounts.list.find((x) => x.id === id); if (!a) return;
  const info = await fetchAccountInfo(a.cookie); if (!info) return;
  Object.assign(a, info); await persist();
}

/** A new sign-in finished: add the account (or refresh it when it is already saved) and make it active. */
export async function addSignedInAccount(cookie: string): Promise<YtAccount> {
  await loadAccounts();
  const info = await fetchAccountInfo(cookie);
  const r = upsertAccount(accounts.list, info, cookie, Date.now(), "a" + Date.now().toString(36));
  accounts.list = r.list; accounts.active = r.acc.id; await persist();
  return r.acc;
}
/** Makes another saved account the active one (Home, History and comments follow it). */
export async function switchAccount(id: string) {
  await loadAccounts(); if (!accounts.list.some((a) => a.id === id)) return;
  accounts.active = id; await persist();
}
/** Signs one saved account out of NexaTube (the active one when no id is given);
 *  the first remaining account becomes active when the active one goes. */
export async function signOutOfYouTube(id?: string) {
  await loadAccounts();
  const r = removeAccount(accounts.list, accounts.active, id ?? accounts.active);
  accounts.list = r.list; accounts.active = r.active; await persist();
}

// ------------------------------------------------------------------ 1.0.8: Google sign-in INSIDE NexaTube (its own sign-in window)
/** Shared state of a running sign-in (the sign-in dialog shows it). */
export const googleSignIn = { busy: false, open: false, embedded: false, error: null as string | null, subs: new Set<() => void>() };
const gsEmit = () => googleSignIn.subs.forEach((f) => f());
let gen = 0;
let curMode: SignInMode = "continue";
let waiter: ((c: string | null) => void) | null = null;
interface LoginPoll { state: "idle" | "waiting" | "done" | "closed"; cookie: string | null; visible?: boolean }

async function begin(mode: SignInMode = curMode) {
  curMode = mode;
  const my = ++gen; googleSignIn.error = null; googleSignIn.open = false; googleSignIn.embedded = false; gsEmit();
  try {
    // 1.0.10: "embedded" (macOS) = the Google page is shown INSIDE the dialog in the main window
    const how = await call<string>("yt_login_start", { hl: settings.value.language === "bn" ? "bn" : "en", mode });
    if (my !== gen) return;
    googleSignIn.embedded = how === "embedded";
    googleSignIn.open = true; gsEmit();
  } catch (e: any) {
    if (my !== gen) return;
    googleSignIn.error = tr("সাইন-ইন উইন্ডো খোলা যায়নি: ", "Could not open the sign-in window: ") + String(e?.message ?? e);
    gsEmit(); return;
  }
  // watch until the sign-in ends (up to 30 minutes)
  // 1.0.9: if the sign-in window is not on screen for 8 s in a row, the dialog says so (Start again)
  let hidden = 0;
  for (let i = 0; i < 2000 && my === gen; i++) {
    await new Promise((r) => setTimeout(r, 1000));
    if (my !== gen) return;
    const p = await call<LoginPoll>("yt_login_poll").catch(() => null);
    if (!p || my !== gen) continue;
    if (p.state === "waiting") {
      hidden = p.visible === false ? hidden + 1 : 0;
      const msg = tr("সাইন-ইন উইন্ডো দেখা যাচ্ছে না। \"আবার শুরু করুন\" চাপুন।", "The sign-in window is not showing. Press \"Start again\".");
      if (hidden >= 8 && googleSignIn.error !== msg) { googleSignIn.error = msg; gsEmit(); }
      else if (hidden === 0 && googleSignIn.error === msg) { googleSignIn.error = null; gsEmit(); }
      continue;
    }
    if (p.state === "done" && p.cookie) {
      await addSignedInAccount(p.cookie);
      if (my === gen) finish(p.cookie);
      return;
    }
    if (p.state === "closed" || p.state === "idle") { finish(null); return; }
  }
}
function finish(c: string | null) {
  gen++; googleSignIn.busy = false; googleSignIn.open = false; googleSignIn.embedded = false; googleSignIn.error = null; gsEmit();
  const w = waiter; waiter = null; w?.(c);
}

/** Starts the Google sign-in inside NexaTube. "continue" (no account saved yet, or
 *  an expired one): an account Google still remembers on this device continues by
 *  itself. "add" (accounts already saved): Google's account chooser — one tap on a
 *  remembered account, or another account. Resolves with the account's cookie, or
 *  null when the user closed / cancelled it. */
export function startGoogleSignIn(intent?: SignInMode): Promise<string | null> {
  if (googleSignIn.busy) return new Promise((r) => { const old = waiter; waiter = (c) => { old?.(c); r(c); }; });
  googleSignIn.busy = true; googleSignIn.open = false; gsEmit();
  const p = new Promise<string | null>((r) => { waiter = r; });
  loadAccounts().then(() => begin(signInMode(accounts.list.length, intent)));
  return p;
}
/** "Start again": closes the sign-in window and opens a fresh one. */
export function restartGoogleSignIn() {
  if (!googleSignIn.busy) return;
  begin();
}
/** 1.0.10 (macOS): puts the Google page exactly over the dialog's page area (CSS px of the main window). */
export function placeGoogleSignIn(r: { x: number; y: number; w: number; h: number; tb?: number }) {
  if (!googleSignIn.busy || !googleSignIn.embedded) return;
  call("yt_login_place", r).catch(() => {});
}
/** Cancel: closes the sign-in window. */
export function cancelGoogleSignIn() {
  if (!googleSignIn.busy) return;
  call("yt_login_cancel").catch(() => {});
  finish(null);
}

/** 1.0.7: Import subscriptions of the active account (signs in first when needed). */
export async function importSubscriptions(onProgress: (text: string) => void): Promise<number> {
  let cookie = await savedCookie();
  let list: ChannelItem[];
  try { if (!cookie) throw new NotSignedIn(); list = await fetchSubscriptions(cookie, (n) => onProgress(tr(`${n}টি চ্যানেল পাওয়া গেছে…`, `${n} channels found…`))); }
  catch (e) {
    if (!(e instanceof NotSignedIn)) throw e;
    const c = await startGoogleSignIn(); if (!c) return -1;
    cookie = c; list = await fetchSubscriptions(cookie, (n) => onProgress(tr(`${n}টি চ্যানেল পাওয়া গেছে…`, `${n} channels found…`)));
  }
  const have = new Set(library.value.subscriptions.map((c) => c.id));
  const added = list.filter((c) => !have.has(c.id));
  library.set((l) => ({ ...l, subscriptions: [...l.subscriptions, ...added], lastYtSync: Date.now() }));
  return added.length;
}
