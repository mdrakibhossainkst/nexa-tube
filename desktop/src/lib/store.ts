// App state: settings + library (history, favourites, playlists, subscriptions, downloads).
// Saved as JSON by the Rust side (app data folder). Tiny subscribe/notify store, no extra library.
import { useEffect, useState } from "react";
import { storeGet, storeSet } from "./bridge";
import type { ChannelItem, VideoItem } from "./innertube";
import { locale } from "./innertube";

export type ThemeMode = "dark" | "light" | "system";
export interface Settings {
  theme: ThemeMode; language: "en" | "bn"; region: string; quality: number; autoplay: boolean;
  usageStats: boolean; installId: string; lastPingDay: string; seenWhatsNew: string; volume: number; speed: number;
  /** Left guide: false = slim icon rail (default), true = wide guide with names (hamburger button). */
  guideOpen: boolean;
  /** 1.0.5: when signed in to YouTube, Home shows the account's own recommendations and Library its YouTube history. */
  useAccount: boolean;
}
export interface HistoryEntry { item: VideoItem; at: number; pos: number }
export interface Playlist { id: string; name: string; items: VideoItem[] }
export interface DownloadRow {
  key: string; id: string; title: string; channel: string; thumbnail: string; kind: "video" | "mp3" | "m4a"; height: number;
  state: "queued" | "running" | "merging" | "done" | "failed" | "cancelled"; progress: number; path?: string; error?: string; at: number; size?: number;
}
export interface LibraryState {
  history: HistoryEntry[]; favorites: VideoItem[]; playlists: Playlist[]; subscriptions: ChannelItem[]; hiddenIds: string[];
  downloads: DownloadRow[]; searchHistory: string[]; ytSignedIn: boolean; lastYtSync: number;
}

const rnd = () => Array.from(crypto.getRandomValues(new Uint8Array(16)), (b) => b.toString(16).padStart(2, "0")).join("");
/** UUID v4 (the stats server only accepts this form). */
const uuid = () => (crypto.randomUUID ? crypto.randomUUID() : rnd().replace(/^(.{8})(.{4}).(.{3}).(.{3})(.{12})$/, "$1-$2-4$3-a$4-$5"));

export const defaultSettings: Settings = {
  theme: "dark", language: "en", region: "BD", quality: 1080, autoplay: true, usageStats: true, installId: uuid(),
  lastPingDay: "", seenWhatsNew: "", volume: 1, speed: 1, guideOpen: false, useAccount: true,
};
const defaultLibrary: LibraryState = { history: [], favorites: [], playlists: [], subscriptions: [], hiddenIds: [], downloads: [], searchHistory: [], ytSignedIn: false, lastYtSync: 0 };

class Store<T> {
  private subs = new Set<() => void>();
  constructor(public value: T, private key: string) {}
  set(next: T | ((v: T) => T)) {
    this.value = typeof next === "function" ? (next as (v: T) => T)(this.value) : next;
    this.subs.forEach((s) => s());
    clearTimeout(this.timer); this.timer = setTimeout(() => storeSet(this.key, this.value), 250);
  }
  private timer: any;
  subscribe(cb: () => void) { this.subs.add(cb); return () => { this.subs.delete(cb); }; }
  async load(fallback: T) { this.value = { ...fallback, ...(await storeGet<Partial<T>>(this.key, {})) }; this.subs.forEach((s) => s()); }
}

export const settings = new Store<Settings>(defaultSettings, "settings");
export const library = new Store<LibraryState>(defaultLibrary, "library");

export async function loadStores() {
  await settings.load(defaultSettings);
  await library.load(defaultLibrary);
  // downloads that were running when the app closed are shown as failed (can be retried)
  library.set((l) => ({ ...l, downloads: l.downloads.map((d) => (d.state === "running" || d.state === "queued" || d.state === "merging" ? { ...d, state: "failed", error: "Stopped when the app closed" } : d)) }));
  if (!/^[0-9a-f-]{36}$/.test(settings.value.installId)) settings.set((s) => ({ ...s, installId: uuid() }));
  locale.hl = settings.value.language; locale.gl = settings.value.region;
}

export function useStore<T>(s: Store<T>): T {
  const [, force] = useState(0);
  useEffect(() => s.subscribe(() => force((n) => n + 1)), [s]);
  return s.value;
}

// ------------------------------------------------------------------ library actions
export function addHistory(item: VideoItem, pos = 0) {
  library.set((l) => ({ ...l, history: [{ item, at: Date.now(), pos }, ...l.history.filter((h) => h.item.id !== item.id)].slice(0, 500) }));
}
export function savePosition(id: string, pos: number) {
  library.set((l) => ({ ...l, history: l.history.map((h) => (h.item.id === id ? { ...h, pos } : h)) }));
}
export const isFavorite = (id: string) => library.value.favorites.some((v) => v.id === id);
export function toggleFavorite(item: VideoItem) {
  library.set((l) => ({ ...l, favorites: isFavorite(item.id) ? l.favorites.filter((v) => v.id !== item.id) : [item, ...l.favorites] }));
}
export const isSubscribed = (id?: string | null) => !!id && library.value.subscriptions.some((c) => c.id === id);
export function toggleSubscribe(ch: ChannelItem) {
  library.set((l) => ({ ...l, subscriptions: isSubscribed(ch.id) ? l.subscriptions.filter((c) => c.id !== ch.id) : [ch, ...l.subscriptions] }));
}
export function hideVideo(id: string) { library.set((l) => ({ ...l, hiddenIds: [...new Set([id, ...l.hiddenIds])].slice(0, 2000) })); }
export function addToPlaylist(pid: string, item: VideoItem) {
  library.set((l) => ({ ...l, playlists: l.playlists.map((p) => (p.id === pid ? { ...p, items: [...p.items.filter((v) => v.id !== item.id), item] } : p)) }));
}
export function newPlaylist(name: string, first?: VideoItem): string {
  const id = rnd().slice(0, 10);
  library.set((l) => ({ ...l, playlists: [...l.playlists, { id, name, items: first ? [first] : [] }] }));
  return id;
}
export function addSearch(q: string) {
  library.set((l) => ({ ...l, searchHistory: [q, ...l.searchHistory.filter((x) => x !== q)].slice(0, 30) }));
}
