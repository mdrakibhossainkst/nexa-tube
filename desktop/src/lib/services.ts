// Downloads (video MP4 / MP3 / M4A), update check, anonymous usage ping and "Import from YouTube".
import { appInfo, call, http, notify, on, storeGet, storeSet } from "./bridge";
import * as yt from "./innertube";
import type { ChannelItem, StreamInfo, VideoItem } from "./innertube";
import { bestAudio, bestVideo } from "./player";
import { DownloadRow, library, settings } from "./store";
import { tr } from "./i18n";

// ------------------------------------------------------------------ downloads
let listening = false;
export function initDownloads() {
  if (listening) return; listening = true;
  on<{ key: string; state: DownloadRow["state"]; progress: number; path?: string; error?: string; size?: number }>("download-progress", (p) => {
    const row = library.value.downloads.find((d) => d.key === p.key);
    library.set((l) => ({ ...l, downloads: l.downloads.map((d) => (d.key === p.key ? { ...d, state: p.state, progress: p.progress, path: p.path ?? d.path, error: p.error, size: p.size ?? d.size } : d)) }));
    if (row && p.state === "done" && row.state !== "done") notify(tr("ডাউনলোড শেষ", "Download finished"), row.title);
    if (row && p.state === "failed" && row.state !== "failed") notify(tr("ডাউনলোড ব্যর্থ", "Download failed"), row.title);
  });
}

export async function startDownload(item: VideoItem, kind: "video" | "mp3" | "m4a", height = 1080, given?: StreamInfo) {
  const key = `${item.id}-${kind}-${height}-${Date.now()}`;
  const row: DownloadRow = { key, id: item.id, title: item.title, channel: item.channel, thumbnail: item.thumbnail, kind, height, state: "queued", progress: 0, at: Date.now() };
  library.set((l) => ({ ...l, downloads: [row, ...l.downloads] }));
  notify(tr("ডাউনলোড শুরু হয়েছে", "Download started"), item.title);
  try {
    const info = given ?? (await yt.player(item.id));
    const a = bestAudio(info, true);
    const v = kind === "video" ? bestVideo(info, height, true) : null;
    const muxed = info.formats.filter((f) => !f.audioOnly && !f.videoOnly && f.mime.startsWith("video/mp4")).sort((x, y) => y.height - x.height)[0];
    const part = (f: any) => (f ? { url: f.url, size: f.contentLength || 0 } : null);
    await call("download_start", {
      job: { key, kind, title: item.title || info.title, artist: item.channel || info.author, userAgent: info.userAgent,
        video: part(v), audio: part(a), muxed: part(muxed) },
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

/** The newest Latest release and the installer that fits this computer. */
export async function latestRelease(): Promise<Release | null> {
  const r = await http("GET", `https://api.github.com/repos/${REPO}/releases/latest`, { "User-Agent": "NexaTube-Desktop", Accept: "application/vnd.github+json" });
  if (r.status !== 200) throw new Error(`HTTP ${r.status}`);
  const j = JSON.parse(r.body); const info = await appInfo();
  const assets: any[] = j.assets ?? [];
  const find = (re: RegExp) => assets.find((a) => re.test(a.name));
  let a: any;
  // asset names made by .github/workflows/desktop.yml
  if (info.os === "windows") a = find(/windows-x64-setup\.exe$/i) ?? find(/\.exe$/i) ?? find(/\.msi$/i);
  else if (info.os === "macos") a = info.arch === "aarch64" ? find(/mac-arm64\.dmg$/i) : find(/mac-intel\.dmg$/i);
  else a = info.installKind === "appimage" ? find(/\.AppImage$/i) : info.installKind === "rpm" ? find(/\.rpm$/i) : find(/\.deb$/i);
  return { version: String(j.tag_name ?? "").replace(/^v/, ""), notes: j.body ?? "", url: j.html_url, assetName: a?.name ?? "", assetUrl: a?.browser_download_url ?? "", size: a?.size ?? 0 };
}

// ------------------------------------------------------------------ usage stats (anonymous, once a day)
export async function pingStats() {
  const s = settings.value; if (!s.usageStats) return;
  const today = new Date().toISOString().slice(0, 10); if (s.lastPingDay === today) return;
  const info = await appInfo(); if (info.installKind === "dev") return;
  try {
    const r = await http("POST", "https://nexatube-stats.nexa-tg-drive.workers.dev/stats/ping", { "Content-Type": "application/json", "User-Agent": `NexaTube/${info.version}` },
      JSON.stringify({ install_id: s.installId, os: info.os, app_version: info.version, version_code: 9, os_version: info.osVersion.replace(/[^A-Za-z0-9 ._()-]/g, "").slice(0, 40), arch: info.arch, lang: s.language }));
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
/** One authenticated youtube.com browse request (the same session as "Import from YouTube"). */
async function accountBrowse(cookie: string, browseId: string, continuation?: string | null): Promise<any> {
  const auth = await sidAuth(cookie); if (!auth) throw new NotSignedIn();
  const body: any = { context: { client: { clientName: "WEB", clientVersion: "2.20251120.01.00", hl: settings.value.language === "bn" ? "bn" : "en", gl: settings.value.region } } };
  if (continuation) body.continuation = continuation; else body.browseId = browseId;
  const ref = browseId === "FEhistory" ? "https://www.youtube.com/feed/history" : "https://www.youtube.com/";
  const r = await http("POST", "https://www.youtube.com/youtubei/v1/browse?prettyPrint=false", {
    "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
    "Content-Type": "application/json", Origin: "https://www.youtube.com", Referer: ref, "X-Origin": "https://www.youtube.com",
    Cookie: cookie, Authorization: auth, "X-Goog-AuthUser": "0", "X-Youtube-Bootstrap-Logged-In": "true", "X-YouTube-Client-Name": "1", "X-YouTube-Client-Version": "2.20251120.01.00",
  }, JSON.stringify(body));
  if (r.status === 401 || r.status === 403) throw new NotSignedIn();
  if (r.status !== 200) throw new Error(`HTTP ${r.status}`);
  const j = JSON.parse(r.body);
  if (!continuation && JSON.stringify(j.responseContext?.serviceTrackingParams ?? []).includes('"key":"logged_in","value":"0"')) throw new NotSignedIn();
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

export async function signOutOfYouTube() {
  await saveCookie(""); library.set((l) => ({ ...l, ytSignedIn: false }));
}

export const savedCookie = () => storeGet<string>("ytsession", "");
export const saveCookie = (c: string) => storeSet("ytsession", c);

/** Opens Google sign-in (once), waits until the user is signed in, returns the YouTube cookie. */
export async function signInToYouTube(): Promise<string | null> {
  await call("yt_login_open");
  for (let i = 0; i < 900; i++) { // up to 30 minutes
    await new Promise((r) => setTimeout(r, 2000));
    const c = await call<string | null>("yt_login_cookies").catch(() => null);
    if (c === "closed") return null;
    if (c) { await saveCookie(c); library.set((l) => ({ ...l, ytSignedIn: true })); return c; }
  }
  return null;
}
