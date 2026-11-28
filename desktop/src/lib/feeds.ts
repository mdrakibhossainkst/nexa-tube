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

// ------------------------------------------------------------------ 1.0.5: endless feeds (like YouTube, they never run out)
/** A feed that keeps giving more videos as the user scrolls. */
export interface FeedSource { next(): Promise<VideoItem[]>; account?: boolean }

const fresh = (seen: Set<string>, list: VideoItem[]) => {
  const hidden = new Set(library.value.hiddenIds);
  return list.filter((v) => !v.isShort && !hidden.has(v.id) && !seen.has(v.id) && (seen.add(v.id), true));
};

/** More on-device recommendations: related videos of what was already shown + more search pages. */
function moreLocal(seen: Set<string>, shown: VideoItem[]) {
  const expanded = new Set<string>(); const conts = new Map<string, string | null>();
  return async (): Promise<VideoItem[]> => {
    for (let attempt = 0; attempt < 4; attempt++) {
      const st = library.value;
      const pool = [...shown.slice(-60), ...st.history.slice(0, 30).map((h) => h.item), ...st.favorites].filter((v) => !v.isMusic && !v.isShort && !expanded.has(v.id));
      const seeds = shuffle(pool).slice(0, 3); seeds.forEach((s) => expanded.add(s.id));
      const queries = shuffle([...starterQueries(), ...homeTopics.map((t) => t[2])]).slice(0, 2);
      const related = await Promise.all(seeds.map((s) => safe(yt.next(s.id).then((x) => x.related), [] as VideoItem[])));
      const searched = await Promise.all(queries.map(async (q) => {
        if (conts.has(q) && conts.get(q) === null) return [] as VideoItem[];
        const p = await safe(yt.search(q, conts.get(q) ?? undefined), { items: [] as VideoItem[], continuation: null });
        conts.set(q, p.continuation); return p.items;
      }));
      const out = fresh(seen, shuffle([...related.flat(), ...searched.flat()]));
      if (out.length) { shown.push(...out); return out; }
      if (conts.size > 40) conts.clear(); // start the search pages over rather than ever ending
    }
    return [];
  };
}

/** Home "For you": the signed-in account's own YouTube recommendations (if switched on), otherwise on-device. */
export function homeSource(account: { cookie: string | null; page: (cookie: string, c?: string | null) => Promise<yt.Page<VideoItem>> }): FeedSource {
  const seen = new Set<string>(); const shown: VideoItem[] = [];
  const local = moreLocal(seen, shown);
  let first = true; let cont: string | null = null; let useAcc = !!account.cookie;
  const src: FeedSource = {
    account: useAcc,
    async next() {
      if (useAcc && account.cookie && (first || cont)) {
        try {
          const p = await account.page(account.cookie, first ? null : cont);
          first = false; cont = p.continuation;
          const out = fresh(seen, p.items); shown.push(...out);
          if (out.length) return out;
        } catch (e) { console.warn("[nexatube] account home feed failed, using the on-device feed:", e); useAcc = false; src.account = false; }
      }
      if (first) { first = false; const out = fresh(seen, await homeFeed()); shown.push(...out); if (out.length) return out; }
      return local();
    },
  };
  return src;
}

/** A topic chip / search query, page after page; when YouTube's pages end, related videos keep it going. */
export function querySource(q: string): FeedSource {
  const seen = new Set<string>(); const shown: VideoItem[] = [];
  const local = moreLocal(seen, shown);
  let cont: string | null | undefined = undefined;
  return {
    async next() {
      if (cont !== null) {
        const p = await yt.search(q, cont ?? undefined); cont = p.continuation;
        const out = fresh(seen, p.items); shown.push(...out);
        if (out.length || cont) return out;
      }
      return local();
    },
  };
}

/** Subscriptions: newest videos of every channel first, then older pages channel by channel. */
export function subsSource(): FeedSource {
  const seen = new Set<string>(); const shown: VideoItem[] = [];
  const local = moreLocal(seen, shown);
  let first = true; const conts = new Map<string, string | null>();
  return {
    async next() {
      if (first) { first = false; const out = fresh(seen, await subscriptionFeed()); shown.push(...out); return out; }
      const chans = shuffle(library.value.subscriptions).filter((c) => conts.get(c.id) !== null).slice(0, 4);
      const lists = await Promise.all(chans.map(async (c) => {
        const [, p] = await safe(yt.channel(c.id, conts.get(c.id) ?? undefined), [null, { items: [] as VideoItem[], continuation: null }] as [null, yt.Page<VideoItem>]);
        // the first call (no token) returns page 1 again; dedupe drops those, the token moves on to page 2
        conts.set(c.id, p.continuation); return p.items;
      }));
      const out = fresh(seen, lists.flat()); shown.push(...out);
      return out.length ? out : local();
    },
  };
}
