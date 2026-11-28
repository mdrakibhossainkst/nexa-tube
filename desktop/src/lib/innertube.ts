// NexaTube's own InnerTube client (desktop port of the Android app's InnerTube.kt).
// No account, no cookies, no tracking: each request only carries a locale.
import { http } from "./bridge";

export interface VideoItem {
  id: string; title: string; channel: string; channelId?: string | null; thumbnail: string;
  durationText?: string | null; durationSec: number; viewsText?: string | null; publishedText?: string | null;
  isShort?: boolean; isLive?: boolean; isMusic?: boolean; album?: string | null; channelAvatar?: string | null;
}
export interface ChannelItem { id: string; name: string; avatar?: string | null; subscribers?: string | null }
export interface Page<T> { items: T[]; continuation: string | null }
export interface StreamFormat {
  itag: number; url: string; mime: string; width: number; height: number; fps: number; bitrate: number;
  contentLength: number; audioOnly: boolean; videoOnly: boolean; qualityLabel?: string;
  audioTrackId?: string; audioTrackName?: string; audioIsDefault: boolean;
  initRange?: [number, number]; indexRange?: [number, number]; codecs: string; approxDurationMs: number; isDrc: boolean;
}
export interface StreamInfo {
  id: string; title: string; author: string; channelId?: string; lengthSec: number; viewCount: number;
  description: string; thumbnail: string; formats: StreamFormat[]; isLive: boolean; hlsUrl?: string; userAgent: string;
}
export interface WatchExtras {
  related: VideoItem[]; channelAvatar?: string | null; subscribersText?: string | null; publishedText?: string | null;
  title?: string | null; channelName?: string | null; channelId?: string | null;
}
export interface MusicCard { title: string; subtitle: string; thumbnail?: string | null; videoId?: string | null; browseId?: string | null }
export interface MusicShelf { title: string; cards: MusicCard[] }

const WEB_VERSION = "2.20251120.01.00";
const REMIX_VERSION = "1.20251117.01.00";
const WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
const SONGS_FILTER = "EgWKAQIIAWoKEAkQBRAKEAMQBA==";
const CHANNEL_VIDEOS = "EgZ2aWRlb3PyBgQKAjoA";
const CHANNEL_SHORTS = "EgZzaG9ydHPyBgUKA5oBAA==";

const IOS_VERSION = "21.26.4";
const IOS_UA = `com.google.ios.youtube/${IOS_VERSION} (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)`;
const VISION_VERSION = "1.02";
const VISION_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15";
const PRODUCER_VERSION = "0.147.945";
const PRODUCER_UA = `com.google.ios.youtubeproducer/${PRODUCER_VERSION} (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)`;

export const locale = { hl: "en", gl: "BD" };

type J = any;
const client = (name: string, version: string) => ({ clientName: name, clientVersion: version, hl: locale.hl, gl: locale.gl });

async function post(base: string, endpoint: string, body: J, ua: string, opts: { origin?: string; visitor?: string | null; clientId?: string; clientVersion?: string } = {}): Promise<J> {
  const h: Record<string, string> = { "User-Agent": ua, "Content-Type": "application/json" };
  if (opts.origin) { h["Origin"] = opts.origin; h["Referer"] = opts.origin + "/"; }
  if (opts.visitor) h["X-Goog-Visitor-Id"] = opts.visitor;
  if (opts.clientId) { h["X-YouTube-Client-Name"] = opts.clientId; h["X-YouTube-Client-Version"] = opts.clientVersion ?? ""; }
  const r = await http("POST", `${base}/youtubei/v1/${endpoint}?prettyPrint=false`, h, JSON.stringify(body));
  if (r.status < 200 || r.status >= 300) throw new Error(`HTTP ${r.status}`);
  return JSON.parse(r.body);
}
const web = (endpoint: string, extra: J) =>
  post("https://www.youtube.com", endpoint, { context: { client: client("WEB", WEB_VERSION) }, ...extra }, WEB_UA, { origin: "https://www.youtube.com" });
const remix = (endpoint: string, extra: J) =>
  post("https://music.youtube.com", endpoint, { context: { client: client("WEB_REMIX", REMIX_VERSION) }, ...extra }, WEB_UA, { origin: "https://music.youtube.com" });

// ------------------------------------------------------------------ JSON helpers
export function text(o: J): string | null {
  if (!o) return null;
  if (typeof o === "string") return o;
  if (typeof o.simpleText === "string") return o.simpleText;
  if (Array.isArray(o.runs)) return o.runs.map((r: J) => r.text ?? "").join("") || null;
  if (typeof o.content === "string") return o.content;
  return null;
}
function findAll(root: J, key: string, out: J[] = []): J[] {
  if (root == null || typeof root !== "object") return out;
  if (Array.isArray(root)) { for (const v of root) findAll(v, key, out); return out; }
  for (const k of Object.keys(root)) {
    const v = root[k];
    if (k === key && v && typeof v === "object" && !Array.isArray(v)) out.push(v);
    findAll(v, key, out);
  }
  return out;
}
const findFirst = (root: J, key: string): J | null => findAll(root, key)[0] ?? null;
function bestThumb(arr: J): string | null {
  if (!Array.isArray(arr) || !arr.length) return null;
  const best = [...arr].sort((a, b) => (b.width ?? 0) - (a.width ?? 0))[0];
  let u: string = best.url ?? null; if (u && u.startsWith("//")) u = "https:" + u;
  return u;
}
export const thumbFor = (id: string) => `https://i.ytimg.com/vi/${id}/hqdefault.jpg`;
export function parseDuration(t?: string | null): number {
  if (!t || !/^\d+(:\d{1,2})+$/.test(t)) return 0;
  return t.split(":").map(Number).reduce((a, b) => a * 60 + b, 0);
}
export function formatDuration(sec: number): string {
  sec = Math.max(0, Math.floor(sec)); const h = Math.floor(sec / 3600), m = Math.floor((sec % 3600) / 60), s = sec % 60;
  return (h ? h + ":" + String(m).padStart(2, "0") : String(m)) + ":" + String(s).padStart(2, "0");
}

// ------------------------------------------------------------------ player
interface PlayerClient { name: string; ua: string; id: string; version: string; ctx: () => J }
const playerClients: PlayerClient[] = [
  { name: "VISIONOS", ua: VISION_UA, id: "101", version: VISION_VERSION, ctx: () => ({ ...client("VISIONOS", VISION_VERSION), deviceMake: "Apple", deviceModel: "RealityDevice17,1", userAgent: VISION_UA, osName: "visionOS", osVersion: "26.5.23O471" }) },
  { name: "IOS_PRODUCER", ua: PRODUCER_UA, id: "92", version: PRODUCER_VERSION, ctx: () => ({ ...client("IOS_PRODUCER", PRODUCER_VERSION), deviceMake: "Apple", deviceModel: "iPhone16,2", userAgent: PRODUCER_UA, osName: "iPhone", osVersion: "18.3.2.22D82" }) },
  { name: "IOS", ua: IOS_UA, id: "5", version: IOS_VERSION, ctx: () => ({ ...client("IOS", IOS_VERSION), deviceMake: "Apple", deviceModel: "iPhone16,2", userAgent: IOS_UA, osName: "iPhone", osVersion: "18.3.2.22D82" }) },
];
export const playerClientCount = playerClients.length;

let visitorData: string | null = null, visitorAt = 0;
async function visitor(fresh = false): Promise<string | null> {
  const now = Date.now();
  if (!fresh && visitorData && now - visitorAt < 3 * 3600_000) return visitorData;
  try { const j = await web("visitor_id", {}); visitorData = j?.responseContext?.visitorData ?? null; visitorAt = now; } catch { /* keep old */ }
  return visitorData;
}
const isBotCheck = (r?: string | null) => !!r && (/bot/i.test(r) || /sign in/i.test(r));

export class StreamError extends Error {}

export async function player(videoId: string, startClient = 0): Promise<StreamInfo> {
  let firstError: string | null = null;
  let vd = await visitor();
  for (const pc of playerClients.slice(Math.min(Math.max(startClient, 0), playerClients.length - 1))) {
    for (let attempt = 0; attempt < 2; attempt++) {
      const ctx = pc.ctx(); if (vd) ctx.visitorData = vd;
      let j: J;
      try {
        j = await post("https://www.youtube.com", "player", { context: { client: ctx }, videoId, contentCheckOk: true, racyCheckOk: true }, pc.ua, { visitor: vd, clientId: pc.id, clientVersion: pc.version });
      } catch (e: any) { firstError ??= e.message; break; }
      const status = j.playabilityStatus, st = status?.status;
      if (st !== "OK") {
        const reason = status?.reason ?? st ?? "UNPLAYABLE";
        if (attempt === 0 && isBotCheck(reason)) { vd = await visitor(true); continue; }
        firstError ??= reason;
        if (st === "ERROR") throw new StreamError(reason);
        break;
      }
      const sd = j.streamingData ?? {};
      const all = [...(sd.adaptiveFormats ?? []), ...(sd.formats ?? [])];
      if (!all.some((f: J) => f.url) && !sd.hlsManifestUrl) { firstError ??= "No direct streams"; break; }
      return parsePlayer(j, videoId, pc.ua);
    }
  }
  throw new StreamError(firstError ?? "UNPLAYABLE");
}

const range = (o: J): [number, number] | undefined => {
  if (!o) return undefined; const a = Number(o.start), b = Number(o.end);
  return Number.isFinite(a) && Number.isFinite(b) && b >= a ? [a, b] : undefined;
};

function parsePlayer(j: J, videoId: string, ua: string): StreamInfo {
  const vd = j.videoDetails ?? {}, sd = j.streamingData ?? {};
  const formats: StreamFormat[] = [];
  const add = (arr: J[] | undefined, adaptive: boolean) => {
    for (const f of arr ?? []) {
      if (!f.url) continue;
      const mime: string = f.mimeType ?? ""; const audio = mime.startsWith("audio/");
      formats.push({
        itag: f.itag, url: f.url, mime, width: f.width ?? 0, height: f.height ?? 0, fps: f.fps ?? 0, bitrate: f.bitrate ?? 0,
        contentLength: Number(f.contentLength ?? 0) || 0, audioOnly: audio, videoOnly: adaptive && !audio, qualityLabel: f.qualityLabel,
        audioTrackId: f.audioTrack?.id, audioTrackName: f.audioTrack?.displayName, audioIsDefault: f.audioTrack?.audioIsDefault ?? true,
        initRange: range(f.initRange), indexRange: range(f.indexRange), codecs: (/codecs="([^"]+)"/.exec(mime)?.[1]) ?? "",
        approxDurationMs: Number(f.approxDurationMs ?? 0) || 0, isDrc: !!f.isDrc,
      });
    }
  };
  add(sd.formats, false); add(sd.adaptiveFormats, true);
  const id = vd.videoId ?? videoId;
  return {
    id, title: vd.title ?? "", author: vd.author ?? "", channelId: vd.channelId, lengthSec: Number(vd.lengthSeconds ?? 0) || 0,
    viewCount: Number(vd.viewCount ?? 0) || 0, description: vd.shortDescription ?? "",
    thumbnail: bestThumb(vd.thumbnail?.thumbnails) ?? thumbFor(id), formats,
    isLive: !!vd.isLive || (!!vd.isLiveContent && !!sd.hlsManifestUrl), hlsUrl: sd.hlsManifestUrl, userAgent: ua,
  };
}

// ------------------------------------------------------------------ search
export async function search(query: string, continuation?: string | null): Promise<Page<VideoItem>> {
  const j = await web("search", continuation ? { continuation } : { query });
  return { items: parseVideoList(j), continuation: findContinuation(j) };
}

export async function suggestions(query: string): Promise<string[]> {
  if (!query.trim()) return [];
  try {
    const u = `https://suggestqueries-clients6.youtube.com/complete/search?client=youtube&ds=yt&hl=${locale.hl}&q=${encodeURIComponent(query)}`;
    const r = await http("GET", u, { "User-Agent": WEB_UA });
    const t = r.body; const s = t.indexOf("["), e = t.lastIndexOf("]");
    if (s < 0 || e <= s) return [];
    const arr = JSON.parse(t.slice(s, e + 1))[1] ?? [];
    return arr.map((x: J) => x?.[0]).filter((x: J) => typeof x === "string" && x.trim()).slice(0, 8);
  } catch { return []; }
}

// ------------------------------------------------------------------ watch/next
export async function next(videoId: string): Promise<WatchExtras> {
  const j = await web("next", { videoId });
  const owner = findFirst(j, "videoOwnerRenderer"), primary = findFirst(j, "videoPrimaryInfoRenderer");
  return {
    related: parseVideoList(j).filter((v) => v.id !== videoId),
    channelAvatar: bestThumb(owner?.thumbnail?.thumbnails),
    subscribersText: text(owner?.subscriberCountText),
    publishedText: text(primary?.relativeDateText) ?? text(primary?.dateText),
    title: text(primary?.title), channelName: text(owner?.title),
    channelId: findFirst(owner, "browseEndpoint")?.browseId ?? null,
  };
}

// ------------------------------------------------------------------ channel
export async function channel(channelId: string, continuation?: string | null, shorts = false): Promise<[ChannelItem | null, Page<VideoItem>]> {
  const j = await web("browse", continuation ? { continuation } : { browseId: channelId, params: shorts ? CHANNEL_SHORTS : CHANNEL_VIDEOS });
  let info: ChannelItem | null = null;
  if (!continuation) {
    const meta = findFirst(j, "channelMetadataRenderer"), header = findFirst(j, "pageHeaderViewModel");
    const name = meta?.title ?? header?.title?.dynamicTextViewModel?.text?.content ?? "";
    const avatar = bestThumb(meta?.avatar?.thumbnails) ?? bestThumb(findFirst(header, "avatarViewModel")?.image?.sources);
    let subs: string | null = null;
    if (header) {
      const parts: string[] = [];
      const collect = (n: J) => {
        if (Array.isArray(n)) n.forEach(collect);
        else if (n && typeof n === "object") { if (typeof n.text?.content === "string") parts.push(n.text.content); Object.values(n).forEach(collect); }
      };
      collect(header.metadata);
      subs = parts.find((p) => /subscriber/i.test(p) || p.includes("সাবস্ক্রাইবার")) ?? null;
    }
    info = { id: channelId, name, avatar, subscribers: subs };
  }
  const items = parseVideoList(j).map((v) => (!v.channel && info ? { ...v, channel: info.name, channelId } : v));
  return [info, { items, continuation: findContinuation(j) }];
}

// ------------------------------------------------------------------ music
export async function musicSearch(query: string): Promise<VideoItem[]> {
  const j = await remix("search", { query, params: SONGS_FILTER });
  return findAll(j, "musicResponsiveListItemRenderer").map(parseMusicRow).filter(Boolean) as VideoItem[];
}

export async function musicHome(): Promise<MusicShelf[]> {
  const j = await remix("browse", { browseId: "FEmusic_home" });
  const out: MusicShelf[] = [];
  for (const shelf of findAll(j, "musicCarouselShelfRenderer")) {
    const title = text(shelf.header?.musicCarouselShelfBasicHeaderRenderer?.title); if (!title) continue;
    const cards: MusicCard[] = [];
    for (const c of shelf.contents ?? []) {
      const r = c.musicTwoRowItemRenderer;
      if (r) {
        cards.push({
          title: text(r.title) ?? "", subtitle: text(r.subtitle) ?? "",
          thumbnail: bestThumb(findFirst(r.thumbnailRenderer, "thumbnail")?.thumbnails),
          videoId: r.navigationEndpoint?.watchEndpoint?.videoId ?? null, browseId: r.navigationEndpoint?.browseEndpoint?.browseId ?? null,
        });
      } else if (c.musicResponsiveListItemRenderer) {
        const v = parseMusicRow(c.musicResponsiveListItemRenderer);
        if (v) cards.push({ title: v.title, subtitle: v.channel, thumbnail: v.thumbnail, videoId: v.id, browseId: null });
      }
    }
    if (cards.length) out.push({ title, cards });
  }
  return out;
}

export async function musicQueue(videoId?: string | null, playlistId?: string | null): Promise<VideoItem[]> {
  const pl = playlistId?.replace(/^VL/, "") ?? (videoId ? `RDAMVM${videoId}` : null);
  const extra: J = { isAudioOnly: true }; if (videoId) extra.videoId = videoId; if (pl) extra.playlistId = pl;
  const j = await remix("next", extra);
  const seen = new Set<string>(); const out: VideoItem[] = [];
  for (const r of findAll(j, "playlistPanelVideoRenderer")) {
    const id = r.videoId; if (!id || seen.has(id)) continue; seen.add(id);
    const by = text(r.longBylineText) ?? text(r.shortBylineText) ?? ""; const len = text(r.lengthText);
    out.push({ id, title: text(r.title) ?? "", channel: by.split(" • ")[0] ?? "", thumbnail: bestThumb(r.thumbnail?.thumbnails) ?? thumbFor(id),
      durationText: len, durationSec: parseDuration(len), isMusic: true, album: by.split(" • ")[1] ?? null });
  }
  return out;
}

function parseMusicRow(r: J): VideoItem | null {
  const cols = (r.flexColumns ?? []).map((c: J) => c.musicResponsiveListItemFlexColumnRenderer?.text);
  const id = r.playlistItemData?.videoId ?? findFirst(cols[0], "watchEndpoint")?.videoId; if (!id) return null;
  const title = text(cols[0]); if (!title) return null;
  const sub: string[] = (cols[1]?.runs ?? []).map((x: J) => x.text ?? "").filter((t: string) => t !== " • " && t.trim());
  const last = sub[sub.length - 1]; const dur = last && /^\d+(:\d{2})+$/.test(last) ? last : null;
  const meta = dur ? sub.slice(0, -1) : sub;
  const th = bestThumb(findFirst(r.thumbnail, "thumbnail")?.thumbnails);
  return { id, title, channel: meta[0] ?? "", thumbnail: th ? th.replace(/=w\d+-h\d+/, "=w400-h400") : thumbFor(id),
    durationText: dur, durationSec: parseDuration(dur), isMusic: true, album: meta[1] ?? null };
}

// ------------------------------------------------------------------ parsing
export function parseVideoList(root: J): VideoItem[] {
  const out = new Map<string, VideoItem>();
  const put = (v: VideoItem | null) => { if (v && !out.has(v.id)) out.set(v.id, v); };
  findAll(root, "videoRenderer").forEach((v) => put(parseVideoRenderer(v)));
  findAll(root, "compactVideoRenderer").forEach((v) => put(parseVideoRenderer(v)));
  findAll(root, "lockupViewModel").forEach((v) => put(parseLockup(v)));
  findAll(root, "shortsLockupViewModel").forEach((v) => put(parseShort(v)));
  findAll(root, "reelItemRenderer").forEach((v) => {
    if (v.videoId) put({ id: v.videoId, title: text(v.headline) ?? "", channel: "", thumbnail: `https://i.ytimg.com/vi/${v.videoId}/oardefault.jpg`, durationSec: 0, isShort: true, viewsText: text(v.viewCountText) });
  });
  return [...out.values()];
}

function parseVideoRenderer(v: J): VideoItem | null {
  const id = v.videoId; if (!id) return null;
  const title = text(v.title); if (!title) return null;
  const len = text(v.lengthText);
  const owner = v.ownerText ?? v.shortBylineText ?? v.longBylineText;
  const live = (v.badges ?? []).some((b: J) => String(b.metadataBadgeRenderer?.style ?? "").includes("LIVE"));
  return {
    id, title, channel: text(owner) ?? "", channelId: findFirst(owner, "browseEndpoint")?.browseId ?? null, thumbnail: thumbFor(id),
    durationText: len, durationSec: parseDuration(len), viewsText: text(v.shortViewCountText) ?? text(v.viewCountText),
    publishedText: text(v.publishedTimeText), isLive: live || (!len && /watching/.test(text(v.viewCountText) ?? "")),
    channelAvatar: bestThumb(findFirst(v.channelThumbnailSupportedRenderers, "thumbnail")?.thumbnails) ?? bestThumb(v.channelThumbnail?.thumbnails),
  };
}

function parseLockup(v: J): VideoItem | null {
  if (v.contentType !== "LOCKUP_CONTENT_TYPE_VIDEO") return null;
  const id = v.contentId; if (!id) return null;
  const meta = v.metadata?.lockupMetadataViewModel; if (!meta) return null;
  const title = meta.title?.content; if (!title) return null;
  const rows: string[][] = (meta.metadata?.contentMetadataViewModel?.metadataRows ?? []).map((r: J) => (r.metadataParts ?? []).map((p: J) => p.text?.content).filter(Boolean));
  const badge: string | undefined = findFirst(v.contentImage, "thumbnailBadgeViewModel")?.text;
  const dur = badge && badge.includes(":") ? badge : null;
  return {
    id, title, channel: rows[0]?.[0] ?? "", channelId: findFirst(meta.image, "browseEndpoint")?.browseId ?? null, thumbnail: thumbFor(id),
    durationText: dur, durationSec: parseDuration(dur), viewsText: rows[1]?.[0] ?? null, publishedText: rows[1]?.[1] ?? null,
    isLive: badge?.toUpperCase() === "LIVE", channelAvatar: bestThumb(findFirst(meta.image, "avatarViewModel")?.image?.sources),
  };
}

function parseShort(v: J): VideoItem | null {
  const id = findFirst(v.onTap, "reelWatchEndpoint")?.videoId ?? (String(v.entityId ?? "").replace("shorts-shelf-item-", "").length === 11 ? String(v.entityId).replace("shorts-shelf-item-", "") : null);
  if (!id) return null;
  return { id, title: v.overlayMetadata?.primaryText?.content ?? "", channel: "", viewsText: v.overlayMetadata?.secondaryText?.content ?? null,
    thumbnail: `https://i.ytimg.com/vi/${id}/oardefault.jpg`, durationSec: 0, isShort: true };
}

export function findContinuation(root: J): string | null {
  const c = findAll(root, "continuationCommand"); if (c.length) return c[c.length - 1].token ?? null;
  const n = findAll(root, "nextContinuationData"); return n.length ? n[n.length - 1].continuation ?? null : null;
}

// ------------------------------------------------------------------ signed-in subscriptions (Import from YouTube)
const CHANNEL_ID = /^UC[A-Za-z0-9_-]{22}$/;
export function extractChannels(root: J): ChannelItem[] {
  const out = new Map<string, ChannelItem>();
  for (const key of ["channelRenderer", "gridChannelRenderer", "compactChannelRenderer", "channelListItemRenderer"]) {
    for (const c of findAll(root, key)) {
      const id = c.channelId ?? c.navigationEndpoint?.browseEndpoint?.browseId;
      if (!id || !CHANNEL_ID.test(id)) continue;
      const name = text(c.title) ?? text(c.displayName); if (!name) continue;
      out.set(id, { id, name, avatar: bestThumb(c.thumbnail?.thumbnails) });
    }
  }
  return [...out.values()];
}
