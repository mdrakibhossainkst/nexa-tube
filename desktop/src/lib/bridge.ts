// Thin wrapper around the Rust side of the desktop app (Tauri commands + events).
// Every network request goes through Rust (no browser CORS limits, our own User-Agent).
import { invoke } from "@tauri-apps/api/core";
import { listen, UnlistenFn } from "@tauri-apps/api/event";

export const isTauri = typeof (window as any).__TAURI_INTERNALS__ !== "undefined";

export interface HttpResponse { status: number; body: string; headers: Record<string, string> }

/** HTTP request made by the Rust side. In a plain browser (dev preview only) it goes to a local dev proxy. */
export async function http(method: string, url: string, headers: Record<string, string> = {}, body?: string): Promise<HttpResponse> {
  if (isTauri) return invoke<HttpResponse>("http_request", { method, url, headers, body: body ?? null });
  const r = await fetch("/__nexa_proxy", { method: "POST", body: JSON.stringify({ method, url, headers, body }) });
  return r.json();
}

let proxyBase: string | null = null;
/** Local stream relay (127.0.0.1) — adds CORS + Range support for the video element / MSE player. */
export async function streamUrl(url: string, ua: string): Promise<string> {
  if (!proxyBase) proxyBase = isTauri ? await invoke<string>("proxy_base") : location.origin + "/__nexa_stream"; // absolute: dash.js resolves BaseURL against the blob: MPD
  return `${proxyBase}/s?u=${encodeURIComponent(url)}&ua=${encodeURIComponent(ua)}`;
}

export async function storeGet<T>(key: string, fallback: T): Promise<T> {
  try {
    if (isTauri) { const v = await invoke<string | null>("store_get", { key }); return v == null ? fallback : JSON.parse(v); }
    const v = localStorage.getItem("nexa:" + key); return v == null ? fallback : JSON.parse(v);
  } catch { return fallback; }
}
export async function storeSet(key: string, value: unknown): Promise<void> {
  const s = JSON.stringify(value);
  if (isTauri) await invoke("store_set", { key, value: s }).catch(() => {});
  else localStorage.setItem("nexa:" + key, s);
}

export async function openExternal(url: string) {
  if (isTauri) { const { openUrl } = await import("@tauri-apps/plugin-opener"); await openUrl(url).catch(() => window.open(url, "_blank")); }
  else window.open(url, "_blank");
}
export async function openPath(path: string) {
  if (isTauri) { const { openPath } = await import("@tauri-apps/plugin-opener"); await openPath(path).catch(() => {}); }
}
export async function revealPath(path: string) {
  if (isTauri) { const { revealItemInDir } = await import("@tauri-apps/plugin-opener"); await revealItemInDir(path).catch(() => {}); }
}

export async function notify(title: string, body: string) {
  if (!isTauri) return;
  try {
    const n = await import("@tauri-apps/plugin-notification");
    let ok = await n.isPermissionGranted();
    if (!ok) ok = (await n.requestPermission()) === "granted";
    if (ok) n.sendNotification({ title, body });
  } catch { /* notifications are optional */ }
}

export function on<T>(event: string, cb: (payload: T) => void): Promise<UnlistenFn> {
  if (!isTauri) return Promise.resolve(() => {});
  return listen<T>(event, (e) => cb(e.payload));
}

export function call<T>(cmd: string, args: Record<string, unknown> = {}): Promise<T> {
  if (!isTauri) {
    // browser preview only (screenshots): canned answers set by the preview script, e.g. window.__nexaPreview = { cache_info: {...} }
    const m = (window as any).__nexaPreview?.[cmd];
    return m !== undefined ? Promise.resolve(m as T) : Promise.reject(new Error("desktop only"));
  }
  return invoke<T>(cmd, args);
}

export interface AppInfo { version: string; os: string; arch: string; osVersion: string; videosDir: string; musicDir: string; installKind: string }
let infoCache: AppInfo | null = null;
export async function appInfo(): Promise<AppInfo> {
  if (infoCache) return infoCache;
  infoCache = isTauri ? await invoke<AppInfo>("app_info")
    : { version: "1.0.6", os: "linux", arch: "x86_64", osVersion: "", videosDir: "~/Videos/NexaTube", musicDir: "~/Music/NexaTube", installKind: "dev" };
  return infoCache;
}
