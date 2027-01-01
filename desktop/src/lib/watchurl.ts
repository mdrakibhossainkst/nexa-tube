// Video links like YouTube: playing a video puts its own address in the URL
// (web-nexatube.pages.dev/watch?v=…), opening such a link plays that video,
// and Share copies this NexaTube link — with the NexaTube app installed the
// phone opens it in the app, otherwise it opens here on the web.
import { player } from "./player";
import type { VideoItem } from "./innertube";

export const shareUrl = (item: Pick<VideoItem, "id" | "isShort">) =>
  item.isShort ? `https://web-nexatube.pages.dev/shorts/${item.id}` : `https://web-nexatube.pages.dev/watch?v=${item.id}`;

/** Share this video's own NexaTube link: the system share sheet where the
 *  browser has one, otherwise copy the link. Returns "shared" | "copied". */
export async function shareVideo(item: Pick<VideoItem, "id" | "isShort" | "title">): Promise<"shared" | "copied"> {
  const url = shareUrl(item);
  const nav = navigator as any;
  if (typeof nav.share === "function") {
    try { await nav.share({ title: item.title || "NexaTube", url }); return "shared"; }
    catch (e: any) { if (e?.name === "AbortError") return "shared"; }
  }
  await navigator.clipboard.writeText(url);
  return "copied";
}

/** Android: open this video in the installed NexaTube app (intent). The
 *  https link itself also opens in the app via App Links (assetlinks.json);
 *  this is for when the link was opened in the browser anyway. */
export const appIntentUrl = (item: Pick<VideoItem, "id" | "isShort">) =>
  `intent://web-nexatube.pages.dev${item.isShort ? `/shorts/${item.id}` : `/watch?v=${item.id}`}#Intent;scheme=https;package=com.nexa.tube;end`;
export const isAndroid = /Android/i.test(navigator.userAgent);

const pathFor = (item: Pick<VideoItem, "id" | "isShort">) =>
  item.isShort ? `/shorts/${item.id}` : `/watch?v=${item.id}`;

let installed = false;
export function installWatchUrl() {
  if (installed) return; installed = true;
  // Opening a shared link: play that video straight away.
  const m = /^\/(?:watch|shorts\/([A-Za-z0-9_-]{11}))\/?$/.exec(location.pathname);
  const v = new URLSearchParams(location.search).get("v");
  const id = m?.[1] || (location.pathname.startsWith("/watch") && v && /^[A-Za-z0-9_-]{11}$/.test(v) ? v : null);
  if (id) {
    player.play({ id, title: "", channel: "", thumbnail: `https://i.ytimg.com/vi/${id}/hqdefault.jpg`, durationSec: 0, isShort: !!m?.[1] },
      undefined, { expand: true }).catch(() => {});
  }
  // While a video plays expanded, the address bar shows its link; closing it
  // (mini player / back) returns to the plain address.
  const sync = () => {
    const want = player.now && player.expanded ? pathFor(player.now.item) : "/";
    if (location.pathname + location.search !== want) {
      try { history.replaceState(history.state, "", want); } catch { /* webview */ }
    }
  };
  player.subscribe(sync);
}
