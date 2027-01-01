// 1.0.6: comments under the description on the watch page (YouTube website layout, Liquid Glass look).
// 1.0.7: also in the Shorts comments panel.
import { useEffect, useRef, useState } from "react";
import { Icon } from "./Icon";
import { openMenu, toast } from "./common";
import { tr, num } from "../lib/i18n";
import { library, useStore } from "../lib/store";
import { Comment, CommentsHeader, loadComments, morePage, postComment, postReply } from "../lib/comments";
import { NotSignedIn } from "../lib/services";
import { goSignIn } from "../lib/signin";
import { isBengali, translateToBengali } from "../lib/translate";

const errText = (e: any) => (e instanceof NotSignedIn ? tr("Google সাইন-ইনের মেয়াদ শেষ — লাইব্রেরি থেকে আবার সাইন ইন করুন", "Your Google sign-in has expired — sign in again from Library") : String(e?.message ?? e));

function Avatar({ src, name }: { src: string | null; name: string }) {
  return src ? <img className="c-av" src={src} alt="" loading="lazy" referrerPolicy="no-referrer" /> : <div className="c-av c-av-l">{(name.replace(/^@/, "")[0] ?? "?").toUpperCase()}</div>;
}

function Composer({ avatar, placeholder, onSend, onCancel, autoFocus }: { avatar: string | null; placeholder: string; onSend: (t: string) => Promise<void>; onCancel?: () => void; autoFocus?: boolean }) {
  const [v, setV] = useState(""); const [open, setOpen] = useState(!!autoFocus); const [busy, setBusy] = useState(false);
  const send = async () => { const t = v.trim(); if (!t || busy) return; setBusy(true); try { await onSend(t); setV(""); setOpen(!!onCancel ? false : false); onCancel?.(); } catch (e: any) { toast(tr("পাঠানো যায়নি: ", "Could not post: ") + errText(e)); } setBusy(false); };
  return (
    <div className="c-compose">
      <Avatar src={avatar} name="" />
      <div className="grow">
        <textarea className="c-input" rows={open ? 2 : 1} value={v} placeholder={placeholder} autoFocus={autoFocus} onFocus={() => setOpen(true)}
          onChange={(e) => setV(e.target.value)} onKeyDown={(e) => { if (e.key === "Enter" && (e.ctrlKey || e.metaKey)) send(); }} />
        {open && <div className="c-compose-btns">
          <button className="btn" onClick={() => { setV(""); setOpen(false); onCancel?.(); }}>{tr("বাতিল", "Cancel")}</button>
          <button className="btn primary" disabled={!v.trim() || busy} onClick={send}><Icon name="send" />{busy ? tr("পাঠানো হচ্ছে…", "Posting…") : onCancel ? tr("রিপ্লাই", "Reply") : tr("কমেন্ট", "Comment")}</button>
        </div>}
      </div>
    </div>
  );
}

function CommentView({ c, videoId, myAvatar, signedIn, reply }: { c: Comment; videoId: string; myAvatar: string | null; signedIn: boolean; reply?: boolean }) {
  const [open, setOpen] = useState(false);
  const [replies, setReplies] = useState<Comment[]>([]);
  const [mine, setMine] = useState<Comment[]>([]);
  const [token, setToken] = useState<string | null>(c.repliesToken);
  const [loading, setLoading] = useState(false);
  const [err, setErr] = useState<string | null>(null);
  const [writing, setWriting] = useState(false);
  const [long, setLong] = useState(false);
  // 2.1.0: one-tap Bengali translation, original stays one tap away (cached in lib/translate)
  const [bn, setBn] = useState<string | null>(null);
  const [showBn, setShowBn] = useState(false);
  const [bnBusy, setBnBusy] = useState(false);
  const toggleBn = async () => {
    if (showBn) { setShowBn(false); return; }
    if (bn) { setShowBn(true); return; }
    setBnBusy(true);
    try { setBn(await translateToBengali(c.text)); setShowBn(true); }
    catch { toast(tr("অনুবাদ করা যায়নি — ইন্টারনেট দেখে আবার চেষ্টা করুন", "Could not translate — check the internet and try again")); }
    setBnBusy(false);
  };
  const more = async () => {
    if (!token || loading) return; setLoading(true); setErr(null);
    try { const pg = await morePage(token, videoId); setReplies((r) => [...r, ...pg.items.filter((x) => !r.some((y) => y.id === x.id))]); setToken(pg.continuation); }
    catch (e) { setErr(errText(e)); }
    setLoading(false);
  };
  const toggle = () => { if (!open && !replies.length) more(); setOpen(!open); };
  const replyCount = c.replyCount + mine.length;
  return (
    <div className={`c-item${reply ? " reply" : ""}${c.pending ? " pending" : ""}`}>
      <Avatar src={c.authorAvatar} name={c.author} />
      <div className="c-body">
        {c.pinned && <div className="c-pin"><Icon name="pin" size={13} />{c.pinned}</div>}
        <div className="c-head"><span className={`c-author${c.isCreator ? " creator" : ""}`}>{c.author || tr("আপনি", "You")}</span>{c.isVerified && <Icon name="check" size={13} />}<span className="c-time">{c.mine && !c.published ? tr("এইমাত্র", "just now") : c.published}</span></div>
        <div className={`c-text selectable${long ? " open" : ""}`}>{showBn && bn ? bn : c.text}</div>
        {showBn && bn && <div className="c-translated">{tr("বাংলায় অনুবাদ করা হয়েছে", "Translated into Bengali")}</div>}
        {c.text.length > 400 && <div className="c-more" onClick={() => setLong(!long)}>{long ? tr("কম দেখান", "Show less") : tr("আরও দেখুন", "Read more")}</div>}
        <div className="c-tools">
          <span className="c-like"><Icon name="thumbUp" size={18} />{c.likes ? num(c.likes) : ""}</span>
          {c.hearted && <span className="c-heart" title={tr("নির্মাতার পছন্দ", "Loved by the creator")}><Icon name="heart" size={14} /></span>}
          {!isBengali(c.text) && <button className="c-link c-translate" disabled={bnBusy} onClick={toggleBn}>{bnBusy ? tr("অনুবাদ হচ্ছে…", "Translating…") : showBn ? tr("মূল লেখা দেখুন", "Show original") : tr("বাংলায় অনুবাদ", "Translate to Bengali")}</button>}
          {!c.mine && (signedIn && c.replyParams
            ? <button className="c-link" onClick={() => setWriting(!writing)}>{tr("রিপ্লাই", "Reply")}</button>
            : !signedIn ? <button className="c-link" onClick={goSignIn}>{tr("রিপ্লাই", "Reply")}</button> : null)}
        </div>
        {writing && c.replyParams && <Composer autoFocus avatar={myAvatar} placeholder={tr("রিপ্লাই লিখুন…", "Add a reply…")} onCancel={() => setWriting(false)}
          onSend={async (t) => { const r = await postReply(videoId, c.replyParams!, t, myAvatar); setMine((m) => [r, ...m]); setOpen(true); toast(tr("রিপ্লাই পোস্ট হয়েছে", "Reply posted")); }} />}
        {!!mine.length && <div className="c-replies">{mine.map((r) => <CommentView key={r.id} c={r} reply videoId={videoId} myAvatar={myAvatar} signedIn={signedIn} />)}</div>}
        {replyCount > mine.length && !reply && (token || replies.length > 0 || open) && <button className="c-repl-btn" data-testid="replies-toggle" aria-expanded={open} onClick={toggle}><Icon name={open ? "up" : "down"} size={18} />
          {open ? tr("রিপ্লাই লুকান", "Hide replies") : tr(`${num(replyCount)}টি রিপ্লাই`, c.replyCount === 1 ? "1 reply" : `${c.replyCount} replies`)}</button>}
        {open && <div className="c-replies">
          {replies.map((r) => <CommentView key={r.id} c={r} reply videoId={videoId} myAvatar={myAvatar} signedIn={signedIn} />)}
          {loading && <div className="spinner dark sm" />}
          {!loading && !err && !replies.length && <div className="c-err">{tr("রিপ্লাই আনা যায়নি", "Replies could not be loaded")} {token && <button className="c-link" onClick={more}>{tr("আবার চেষ্টা", "Retry")}</button>}</div>}
          {err && <div className="c-err">{err} <button className="c-link" onClick={more}>{tr("আবার চেষ্টা", "Retry")}</button></div>}
          {token && !loading && !err && replies.length > 0 && <button className="c-repl-btn" onClick={more}><Icon name="down" size={18} />{tr("আরও রিপ্লাই", "Show more replies")}</button>}
        </div>}
      </div>
    </div>
  );
}

export function Comments({ videoId }: { videoId: string }) {
  const lib = useStore(library);
  const [header, setHeader] = useState<CommentsHeader | null>(null);
  const [items, setItems] = useState<Comment[]>([]);
  const [mine, setMine] = useState<Comment[]>([]);
  const [token, setToken] = useState<string | null>(null);
  const [state, setState] = useState<"loading" | "ok" | "off" | "error">("loading");
  const [msg, setMsg] = useState<string | null>(null);
  const [more, setMore] = useState(false);
  const [moreErr, setMoreErr] = useState<string | null>(null);
  const [signedIn, setSignedIn] = useState(false);
  const [sortTok, setSortTok] = useState<string | null>(null);
  const run = useRef(0);
  const sentinel = useRef<HTMLDivElement>(null);

  const first = (tok?: string | null) => {
    const my = ++run.current; setState("loading"); setItems([]); setToken(null); setMoreErr(null); if (!tok) setMine([]);
    loadComments(videoId, tok).then((pg) => {
      if (my !== run.current) return;
      if (pg.message) { setState("off"); setMsg(pg.message === "off" ? null : pg.message); setSignedIn(pg.signedIn); return; }
      if (pg.header) setHeader(pg.header);
      setItems(pg.items); setToken(pg.continuation); setSignedIn(pg.signedIn); setState("ok");
    }).catch((e) => { if (my === run.current) { setState("error"); setMsg(errText(e)); } });
  };
  useEffect(() => { setHeader(null); setSortTok(null); first(); }, [videoId, lib.ytSignedIn, lib.ytActive]); // 1.0.7: and when the account is switched

  const loadMore = async () => {
    if (!token || more) return; const my = run.current; setMore(true); setMoreErr(null);
    try { const pg = await morePage(token, videoId); if (my !== run.current) return; setItems((it) => [...it, ...pg.items.filter((c) => !it.some((x) => x.id === c.id))]); setToken(pg.continuation); }
    catch (e) { if (my === run.current) setMoreErr(errText(e)); }
    setMore(false);
  };
  // endless loading: the watch page is the scroll container
  useEffect(() => {
    const el = sentinel.current; if (!el || !token || moreErr) return;
    const io = new IntersectionObserver((es) => { if (es.some((e) => e.isIntersecting)) loadMore(); }, { root: el.closest(".watch, .sc-body"), rootMargin: "600px" });
    io.observe(el); return () => io.disconnect();
  }, [token, more, moreErr, state]);

  const count = header?.countText ?? null;
  const sort = header?.sort ?? [];
  const canPost = signedIn && !!header?.createParams;
  return (
    <section className="comments">
      <div className="c-top">
        <div className="c-count">{state === "off" ? tr("কমেন্ট", "Comments") : count ? num(count) : tr("কমেন্ট", "Comments")}</div>
        {sort.length > 1 && <button className="btn" onClick={(e) => openMenu(e, sort.map((s) => ({
          label: /top/i.test(s.title) ? tr("সেরা কমেন্ট", "Top comments") : /new/i.test(s.title) ? tr("নতুনগুলো আগে", "Newest first") : s.title,
          on: sortTok ? s.token === sortTok : s.selected, action: () => { setSortTok(s.token); first(s.token); } })))}><Icon name="sort" />{tr("সাজান", "Sort by")}</button>}
      </div>
      {state !== "off" && (canPost
        ? <Composer avatar={header?.myAvatar ?? null} placeholder={tr("একটি কমেন্ট লিখুন…", "Add a comment…")}
            onSend={async (t) => { const c = await postComment(videoId, header!.createParams!, t, header?.myAvatar ?? null); setMine((m) => [c, ...m]); toast(tr("কমেন্ট পোস্ট হয়েছে", "Comment posted")); }} />
        : !lib.ytSignedIn ? <div className="c-signin">
            <Icon name="account" size={22} />
            <div className="grow">{lib.ytSignedIn ? tr("Google সাইন-ইনের মেয়াদ শেষ — কমেন্ট করতে আবার সাইন ইন করুন", "Your Google sign-in has expired — sign in again to comment") : tr("কমেন্ট ও রিপ্লাই করতে Google দিয়ে সাইন ইন করুন", "Sign in with Google to comment and reply")}</div>
            <button className="btn primary" onClick={goSignIn}>{tr("কমেন্ট করতে সাইন ইন", "Sign in to comment")}</button>
          </div> : null)}
      {state === "loading" && <div className="c-loading"><div className="spinner dark" /></div>}
      {state === "off" && <div className="c-empty"><Icon name="comment" size={22} />{msg ?? tr("এই ভিডিওতে কমেন্ট বন্ধ রাখা হয়েছে", "Comments are turned off for this video")}</div>}
      {state === "error" && <div className="c-empty"><Icon name="info" size={22} /><div className="grow">{tr("কমেন্ট আনা যায়নি: ", "Could not load comments: ")}{msg}</div><button className="btn" onClick={() => first(sortTok)}>{tr("আবার চেষ্টা", "Retry")}</button></div>}
      {state === "ok" && <>
        {mine.map((c) => <CommentView key={c.id} c={c} videoId={videoId} myAvatar={header?.myAvatar ?? null} signedIn={signedIn} />)}
        {items.map((c) => <CommentView key={c.id} c={c} videoId={videoId} myAvatar={header?.myAvatar ?? null} signedIn={signedIn} />)}
        {!items.length && !mine.length && <div className="c-empty"><Icon name="comment" size={22} />{tr("এখনো কোনো কমেন্ট নেই", "No comments yet")}</div>}
        <div ref={sentinel} />
        {more && <div className="c-loading"><div className="spinner dark" /></div>}
        {moreErr && <div className="c-empty"><Icon name="info" size={22} /><div className="grow">{moreErr}</div><button className="btn" onClick={loadMore}>{tr("আবার চেষ্টা", "Retry")}</button></div>}
      </>}
    </section>
  );
}
