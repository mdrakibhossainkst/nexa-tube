// On-device recommendations (port of the Android Recommender). Nothing leaves the computer except
// ordinary anonymous "related videos" / search / channel requests.
import * as yt from "./innertube";
import type { VideoItem } from "./innertube";
import { library, settings } from "./store";

const shuffle = <T,>(a: T[]) => { const b = [...a]; for (let i = b.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [b[i], b[j]] = [b[j], b[i]]; } return b; };
const safe = async <T,>(p: Promise<T>, d: T) => { try { return await p; } catch { return d; } };

function starterQueries(): string[] {
  return settings.value.language === "bn"
    ? ["বাংলা নতুন গান", "বাংলা নাটক", "বাংলা খবর আজকের", "রান্নার রেসিপি", "ইসলামিক ওয়াজ", "বাংলা কার্টুন"]
    : ["new music video", "trending today", "tech review", "funny videos", "documentary", "cooking recipe"];
}

export async function homeFeed(): Promise<VideoItem[]> {
  const st = library.value;
  const seeds = [...st.history.map((h) => h.item), ...st.favorites].filter((v) => !v.isShort && !v.isMusic).filter((v, i, a) => a.findIndex((x) => x.id === v.id) === i).slice(0, 6);
  const watched = new Set(st.history.map((h) => h.item.id));
  const scores = new Map<string, number>(); const items = new Map<string, VideoItem>();
  const related = await Promise.all(seeds.map((s, i) => safe(yt.next(s.id).then((x) => [i, x.related] as const), [i, [] as VideoItem[]] as const)));
  const subs = await Promise.all(shuffle(st.subscriptions).slice(0, 4).map((c) => safe(yt.channel(c.id).then(([, p]) => p.items.slice(0, 6)), [] as VideoItem[])));
  for (const [rank, list] of related) {
    const w = 1 / (1 + rank);
    list.forEach((v, pos) => { if (!items.has(v.id)) items.set(v.id, v); scores.set(v.id, (scores.get(v.id) ?? 0) + w * Math.max(0.2, 1 - pos / 40)); });
  }
  for (const list of subs) for (const v of list) { if (!items.has(v.id)) items.set(v.id, v); scores.set(v.id, (scores.get(v.id) ?? 0) + 0.8); }
  if (items.size < 12) {
    const r = await Promise.all(shuffle(starterQueries()).slice(0, 3).map((q) => safe(yt.search(q).then((p) => p.items), [] as VideoItem[])));
    r.flat().forEach((v) => { if (!items.has(v.id)) items.set(v.id, v); if (!scores.has(v.id)) scores.set(v.id, 0.3 + Math.random() * 0.2); });
  }
  if (!items.size) throw new Error("Could not load videos. Check your internet connection.");
  return [...items.values()].filter((v) => !st.hiddenIds.includes(v.id) && !v.isShort)
    .map((v) => [v, (scores.get(v.id) ?? 0) * (watched.has(v.id) ? 0.25 : 1) + Math.random() * 0.15] as const)
    .sort((a, b) => b[1] - a[1]).map(([v]) => v);
}

export async function shortsFeed(): Promise<VideoItem[]> {
  const st = library.value;
  const base = shuffle([...st.history.slice(0, 5).map((h) => h.item.title.split(" ").slice(0, 3).join(" ") + " #shorts"), ...starterQueries().map((q) => q + " #shorts")]).slice(0, 4);
  const r = await Promise.all(base.map((q) => safe(yt.search(q).then((p) => p.items), [] as VideoItem[])));
  return shuffle(r.flat().filter((v) => v.isShort && !st.hiddenIds.includes(v.id)).filter((v, i, a) => a.findIndex((x) => x.id === v.id) === i));
}

export async function subscriptionFeed(): Promise<VideoItem[]> {
  const chans = library.value.subscriptions; const out: VideoItem[][] = []; let i = 0;
  // at most 6 channels at a time (imported lists can hold hundreds)
  async function worker() { while (i < chans.length) { const c = chans[i++]; out.push(await safe(yt.channel(c.id).then(([, p]) => p.items.slice(0, 10)), [])); } }
  await Promise.all(Array.from({ length: Math.min(6, chans.length) }, worker));
  return out.flat().filter((v) => !v.isShort).filter((v, k, a) => a.findIndex((x) => x.id === v.id) === k);
}

export const homeTopics: [string, string, string][] = [
  ["মিউজিক", "Music", "music"], ["গেমিং", "Gaming", "gaming"], ["খবর", "News", "news today"], ["লাইভ", "Live", "live now"],
  ["রান্না", "Cooking", "cooking recipe"], ["খেলা", "Sports", "sports highlights"], ["কমেডি", "Comedy", "comedy"],
  ["শিক্ষা", "Learning", "learn tutorial"], ["প্রযুক্তি", "Tech", "tech review"],
];
