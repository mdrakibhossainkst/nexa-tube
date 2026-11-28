// Simple navigation stack (tabs + pushed pages such as search, channel, settings, about).
import { useEffect, useState } from "react";

export type Tab = "home" | "shorts" | "music" | "subs" | "library";
export type Route =
  | { name: Tab }
  | { name: "search"; q: string; music?: boolean }
  | { name: "channel"; id: string; title?: string }
  | { name: "playlist"; id: string }
  | { name: "settings" }
  | { name: "about" };

/** Bottom/left tabs in the owner's order (1.0.3): Home, Shorts, Music, Subs, Library. */
export const TABS: Tab[] = ["home", "shorts", "music", "subs", "library"];

class Nav {
  stack: Route[] = [{ name: "home" }];
  private subs = new Set<() => void>();
  get current() { return this.stack[this.stack.length - 1]; }
  get tab(): Tab { for (let i = this.stack.length - 1; i >= 0; i--) { const n = this.stack[i].name; if ((TABS as string[]).includes(n)) return n as Tab; } return "home"; }
  go(r: Route) { this.stack = [...this.stack, r]; this.emit(); }
  tabTo(t: Tab) { this.stack = [{ name: t }]; this.emit(); }
  back() { if (this.stack.length > 1) { this.stack = this.stack.slice(0, -1); this.emit(); } }
  /** Back/Forward (history.ts) puts a whole earlier page stack back. */
  restore(stack: Route[]) { this.stack = stack.length ? stack : [{ name: "home" }]; this.emit(); }
  replace(r: Route) { this.stack = [...this.stack.slice(0, -1), r]; this.emit(); }
  private emit() { this.subs.forEach((s) => s()); }
  subscribe(cb: () => void) { this.subs.add(cb); return () => { this.subs.delete(cb); }; }
}
export const nav = new Nav();

export function useNav() {
  const [, f] = useState(0);
  useEffect(() => nav.subscribe(() => f((n) => n + 1)), []);
  return nav;
}
