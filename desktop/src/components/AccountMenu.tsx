// 1.0.7 (desktop): top-right "Sign in" button (YouTube style) → after signing in, the account's profile
// picture with a menu: account header, Switch account, Add account, Import subscriptions, Sign out.
// 2026-12-31: the first account signed in on this device continues automatically on
// every start; this menu lists every saved account (tick = the one in use), tapping
// another switches to it, and each can be signed out on its own.
// Also the small sign-in dialog ("Finish signing in in the browser window that opened…").
// (NexaTube web replaces this file's place in the masthead with its own web/AccountButton.tsx.)
import { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { listen } from "@tauri-apps/api/event";
import { Icon } from "./Icon";
import { toast } from "./common";
import { tr, num } from "../lib/i18n";
import { library, useStore } from "../lib/store";
import {
  accounts, activeAccount, cancelGoogleSignIn, googleSignIn, importSubscriptions, loadAccounts, signOutOfYouTube,
  startGoogleSignIn, switchAccount, restartGoogleSignIn, placeGoogleSignIn, YtAccount,
} from "../lib/services";

function useAccounts() {
  const [, f] = useState(0);
  useEffect(() => { const s = () => f((n) => n + 1); accounts.subs.add(s); loadAccounts(); return () => { accounts.subs.delete(s); }; }, []);
  return accounts;
}
function useSignIn() {
  const [, f] = useState(0);
  useEffect(() => { const s = () => f((n) => n + 1); googleSignIn.subs.add(s); return () => { googleSignIn.subs.delete(s); }; }, []);
  return googleSignIn;
}

export function Avatar({ a, size }: { a: YtAccount | null; size: number }) {
  const [bad, setBad] = useState(false);
  useEffect(() => setBad(false), [a?.photo]);
  const letter = (a?.name || a?.handle?.replace(/^@/, "") || "G").trim().slice(0, 1).toUpperCase();
  // the letter shows at once (and stays if the picture cannot load); the picture covers it when it arrives
  return (
    <span className="av" style={{ width: size, height: size, fontSize: size * 0.46 }}>
      {letter}
      {a?.photo && !bad && <img src={a.photo} alt="" referrerPolicy="no-referrer" onError={() => setBad(true)} />}
    </span>
  );
}

let importing = false;
async function runImport() {
  if (importing) return; importing = true;
  toast(tr("সাবস্ক্রিপশন আনা হচ্ছে…", "Getting your subscriptions…"));
  try {
    const n = await importSubscriptions((t) => toast(t));
    if (n >= 0) toast(tr(`${num(n)}টি নতুন চ্যানেল ইমপোর্ট হয়েছে`, `${n} new channels imported`));
  } catch (e: any) { toast(tr("তালিকা আনা যায়নি: ", "Could not get the list: ") + (e?.message ?? "")); }
  importing = false;
}

export function AccountMenu() {
  const acc = useAccounts(); useStore(library); const g = useSignIn();
  const [open, setOpen] = useState(false);
  const box = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!open) return;
    const close = (e: MouseEvent) => { if (!box.current?.contains(e.target as Node)) setOpen(false); };
    const esc = (e: KeyboardEvent) => { if (e.key === "Escape") setOpen(false); };
    window.addEventListener("mousedown", close); window.addEventListener("keydown", esc);
    return () => { window.removeEventListener("mousedown", close); window.removeEventListener("keydown", esc); };
  }, [open]);
  // "Import from YouTube" on the empty Subscriptions page
  useEffect(() => { const h = () => runImport(); window.addEventListener("nexatube-import-subs", h); return () => window.removeEventListener("nexatube-import-subs", h); }, []);
  const signIn = async (intent?: "continue" | "add") => { setOpen(false); const c = await startGoogleSignIn(intent); if (c) toast(tr("সাইন ইন হয়েছে", "Signed in")); };
  const cur = activeAccount();
  // CI self-test only (the app emits this when NEXATUBE_SELFTEST=signin; never in normal use)
  useEffect(() => { const u = listen("selftest-signin", () => { signIn(); }); return () => { u.then((f) => f()).catch(() => {}); }; }, []);
  const dialog = g.busy ? createPortal(<SignInDialog />, document.body) : null;
  if (!cur) {
    return (
      <>
        <button className="signin-btn" data-testid="signin" onClick={() => signIn("continue")} disabled={g.busy} title={tr("Google দিয়ে সাইন ইন", "Sign in with Google")}>
          <Icon name="account" size={24} /><span>{g.busy ? tr("সাইন ইন হচ্ছে…", "Signing in…") : tr("সাইন ইন", "Sign in")}</span>
        </button>
        {dialog}
      </>
    );
  }
  const all = acc.list;
  return (
    <div className="acct-wrap" ref={box}>
      <button className="av-btn" data-testid="avatar" onClick={() => setOpen(!open)} title={cur.name || tr("আপনার অ্যাকাউন্ট", "Your account")} aria-label={tr("অ্যাকাউন্ট", "Account")}>
        <Avatar a={cur} size={32} />
      </button>
      {open && (
        <div className="acct-menu" role="menu">
          <div className="acct-head">
            <Avatar a={cur} size={44} />
            <div className="grow">
              <div className="t">{cur.name || tr("YouTube অ্যাকাউন্ট", "YouTube account")}</div>
              {cur.email && <div className="s">{cur.email}</div>}
              {cur.handle && cur.handle !== cur.email && <div className="s">{cur.handle}</div>}
            </div>
          </div>
          <div className="acct-sep" /><div className="acct-h">{tr("অ্যাকাউন্ট বদলান", "Switch account")}</div>
          {all.map((a) => (
            <div key={a.id} className="acct-row">
              <button className="acct-item grow" aria-current={a.id === cur.id || undefined}
                onClick={async () => { if (a.id === cur.id) { setOpen(false); return; } setOpen(false); await switchAccount(a.id); toast(tr(`${a.name || "অ্যাকাউন্ট"}-এ বদলানো হয়েছে`, `Switched to ${a.name || "the account"}`)); }}>
                <Avatar a={a} size={28} /><span className="grow"><span className="t">{a.name || tr("YouTube অ্যাকাউন্ট", "YouTube account")}</span>{a.email && <span className="s">{a.email}</span>}{a.handle && a.handle !== a.email && <span className="s">{a.handle}</span>}</span>
                {a.id === cur.id && <span className="acct-on" title={tr("এখন এই অ্যাকাউন্ট চলছে", "This account is in use")}><Icon name="check" size={20} /></span>}
              </button>
              <button className="acct-remove" title={tr("এই অ্যাকাউন্ট সাইন আউট করুন", "Sign out this account")} aria-label={tr("এই অ্যাকাউন্ট সাইন আউট করুন", "Sign out this account")}
                onClick={async () => { await signOutOfYouTube(a.id); toast(tr("সাইন আউট হয়েছে", "Signed out")); }}><Icon name="close" size={18} /></button>
            </div>))}
          <div className="acct-sep" />
          <button className="acct-item" onClick={() => signIn("add")}><span className="acct-plus">+</span><span className="grow">{tr("অ্যাকাউন্ট যোগ করুন", "Add account")}</span></button>
          <button className="acct-item" onClick={() => { setOpen(false); runImport(); }}><Icon name="import" size={24} /><span className="grow">{tr("সাবস্ক্রিপশন ইমপোর্ট", "Import subscriptions")}</span></button>
          <button className="acct-item" data-testid="signout" onClick={async () => { setOpen(false); await signOutOfYouTube(); toast(tr("সাইন আউট হয়েছে", "Signed out")); }}>
            <Icon name="close" size={24} /><span className="grow">{tr("সাইন আউট", "Sign out")}</span>
          </button>
        </div>
      )}
      {dialog}
    </div>
  );
}

/** Shown while a sign-in runs: NexaTube's own sign-in window is open on top; Start again, Cancel. */
export function SignInDialog() {
  const g = useSignIn();
  if (g.embedded && g.open && !g.error) return <EmbeddedSignIn />;
  return (
    <div className="scrim signin-scrim">
      <div className="dialog signin-dialog" role="dialog" aria-modal="true">
        <div className="signin-ic">{g.error ? <Icon name="info" size={26} /> : <div className="spinner dark" />}</div>
        <h2>{tr("YouTube-এ সাইন ইন", "Sign in to YouTube")}</h2>
        {g.error ? <p className="err">{g.error}</p>
          : !g.open ? <p>{tr("সাইন ইন খোলা হচ্ছে…", "Opening the sign-in…")}</p>
          : <p>{tr("NexaTube-এর সাইন-ইন উইন্ডোতে আপনার Google অ্যাকাউন্টে সাইন ইন করুন। শেষ হলে উইন্ডোটি নিজে থেকেই বন্ধ হবে।", "Sign in to your Google account in the NexaTube sign-in window. It closes by itself when you are done.")}</p>}
        <p className="fine">{tr("সাইন ইন NexaTube-এর ভেতরেই হয় — কোনো ব্রাউজার খোলে না। আপনার পাসওয়ার্ড শুধু Google-এর নিজের পেজে যায়, NexaTube সেটি দেখে না।", "Sign-in happens inside NexaTube — no browser opens. Your password only goes to Google's own page; NexaTube never sees it.")}</p>
        <div className="btns">
          <button className="btn" onClick={() => restartGoogleSignIn()}>{tr("আবার শুরু করুন", "Start again")}</button>
          <button className="btn primary" onClick={() => cancelGoogleSignIn()}>{tr("বাতিল", "Cancel")}</button>
        </div>
      </div>
    </div>
  );
}

/** 1.0.10 (macOS): Google's sign-in page sits INSIDE this panel, in NexaTube's main window — it can
 *  never open somewhere out of sight (another desktop / behind full screen). The panel's page area
 *  tells the app where to put the page, also after the window is resized. */
function EmbeddedSignIn() {
  const slot = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = slot.current; if (!el) return;
    let last = "";
    const send = () => {
      const r = el.getBoundingClientRect();
      const z = (window.visualViewport?.scale ?? 1);
      const tb = Math.max(0, window.outerHeight - window.innerHeight);
      const box = { x: Math.round(r.left * z), y: Math.round(r.top * z), w: Math.round(r.width * z), h: Math.round(r.height * z), tb };
      const k = JSON.stringify(box); if (k === last) return; last = k;
      placeGoogleSignIn(box);
    };
    send();
    const t = [setTimeout(send, 150), setTimeout(send, 600)];
    const ro = new ResizeObserver(send); ro.observe(el);
    window.addEventListener("resize", send);
    return () => { t.forEach(clearTimeout); ro.disconnect(); window.removeEventListener("resize", send); };
  }, []);
  return (
    <div className="scrim signin-scrim">
      <div className="dialog signin-embed" role="dialog" aria-modal="true">
        <div className="se-head">
          <h2>{tr("YouTube-এ সাইন ইন", "Sign in to YouTube")}</h2>
          <div className="se-btns">
            <button className="btn" onClick={() => restartGoogleSignIn()}>{tr("আবার শুরু করুন", "Start again")}</button>
            <button className="btn primary" onClick={() => cancelGoogleSignIn()}>{tr("বাতিল", "Cancel")}</button>
          </div>
        </div>
        <div className="se-slot" ref={slot} data-testid="signin-slot"><div className="spinner dark" /></div>
        <p className="fine">{tr("সাইন ইন NexaTube-এর ভেতরেই হয় — কোনো ব্রাউজার খোলে না। আপনার পাসওয়ার্ড শুধু Google-এর নিজের পেজে যায়, NexaTube সেটি দেখে না।", "Sign-in happens inside NexaTube — no browser opens. Your password only goes to Google's own page; NexaTube never sees it.")}</p>
      </div>
    </div>
  );
}
