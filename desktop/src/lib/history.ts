// 1.0.5 (owner's request): Back / Forward like a web browser, for the whole app.
// One history entry = the page stack + the video open on the watch page (if any), so
// "open a video -> Back" returns to the page you came from and "Forward" opens the video again.
// Recorded automatically from every page change and every open / close of the watch page.
import { useEffect, useState } from "react";
import { nav, Route } from "./nav";
import { player } from "./player";
import type { VideoItem } from "./innertube";

interface Snap { stack: Route[]; watch: VideoItem | null }

const LIMIT = 100;
const snapshot = (): Snap => ({ stack: nav.stack, watch: player.now && player.expanded ? player.now.item : null });
const same = (a: Snap, b: Snap) => (a.watch?.id ?? null) === (b.watch?.id ?? null) && JSON.stringify(a.stack) === JSON.stringify(b.stack);

class History {
  past: Snap[] = [];
  future: Snap[] = [];
  private cur: Snap = snapshot();
  private restoring = false;
  private subs = new Set<() => void>();

  constructor() {
    nav.subscribe(() => this.observe());
    player.subscribe(() => this.observe());
  }

  get canBack() { return this.past.length > 0; }
  get canForward() { return this.future.length > 0; }

  private observe() {
    if (this.restoring) return;
    const s = snapshot();
    if (same(s, this.cur)) { this.cur = s; return; }
    this.past.push(this.cur); if (this.past.length > LIMIT) this.past.shift();
    this.future = [];
    this.cur = s; this.emit();
  }

  private apply(t: Snap) {
    this.restoring = true;
    try {
      nav.restore(t.stack);
      if (!t.watch) {
        if (player.expanded) { if (document.fullscreenElement) document.exitFullscreen().catch(() => {}); player.expanded = false; player.emit(); }
      } else if (player.now?.item.id === t.watch.id) {
        if (!player.expanded) { player.expanded = true; player.emit(); }
      } else {
        void player.play(t.watch, undefined, { expand: true, audioOnly: false });
      }
    } finally {
      this.restoring = false;
    }
    // player.play() sets `expanded` synchronously before its first await, so this snapshot is right
    this.cur = { stack: t.stack, watch: t.watch };
    this.emit();
  }

  back() { const t = this.past.pop(); if (!t) return; this.future.push(this.cur); this.apply(t); }
  forward() { const t = this.future.pop(); if (!t) return; this.past.push(this.cur); this.apply(t); }

  private emit() { this.subs.forEach((s) => s()); }
  subscribe(cb: () => void) { this.subs.add(cb); return () => { this.subs.delete(cb); }; }
}

export const navHistory = new History();

export function useHistory() {
  const [, f] = useState(0);
  useEffect(() => navHistory.subscribe(() => f((n) => n + 1)), []);
  return navHistory;
}

/** Mouse back/forward buttons, Alt+Left/Right (Windows, Linux) and Cmd+[ / Cmd+] (Mac). */
export function installHistoryKeys(): () => void {
  const typing = (e: Event) => { const t = e.target as HTMLElement | null; return !!t && (t.tagName === "INPUT" || t.tagName === "TEXTAREA" || t.isContentEditable); };
  const k = (e: KeyboardEvent) => {
    if (e.altKey && !e.ctrlKey && !e.metaKey && (e.key === "ArrowLeft" || e.key === "ArrowRight")) {
      if (typing(e)) return;
      e.preventDefault(); e.key === "ArrowLeft" ? navHistory.back() : navHistory.forward();
    } else if (e.metaKey && !e.altKey && !e.ctrlKey && (e.key === "[" || e.key === "]")) {
      e.preventDefault(); e.key === "[" ? navHistory.back() : navHistory.forward();
    } else if (e.key === "BrowserBack") { e.preventDefault(); navHistory.back(); }
    else if (e.key === "BrowserForward") { e.preventDefault(); navHistory.forward(); }
  };
  // mouse buttons 3 (back) and 4 (forward); stop the web view's own navigation
  const down = (e: MouseEvent) => { if (e.button === 3 || e.button === 4) e.preventDefault(); };
  const up = (e: MouseEvent) => { if (e.button === 3) { e.preventDefault(); navHistory.back(); } else if (e.button === 4) { e.preventDefault(); navHistory.forward(); } };
  window.addEventListener("keydown", k); window.addEventListener("mousedown", down); window.addEventListener("mouseup", up);
  return () => { window.removeEventListener("keydown", k); window.removeEventListener("mousedown", down); window.removeEventListener("mouseup", up); };
}
