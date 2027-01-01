// 1.0.6: YouTube comments on the watch page (read: anyone; write: signed in with Google).
// Read path = the `next` endpoint: the watch response has a "comment-item-section" with a
// continuation token; that token returns the header (count, sort menu, the "add a comment" box)
// and the first comment threads, then more pages, each ending with a new continuation.
// Two data shapes are supported:
//   new  - commentThreadRenderer.commentViewModel.commentViewModel {commentKey, toolbarSurfaceKey}
//          whose data sits in frameworkUpdates.entityBatchUpdate.mutations (commentEntityPayload,
//          engagementToolbarSurfaceEntityPayload with the reply command)
//   old  - commentThreadRenderer.comment.commentRenderer (everything inline)
// Write path = comment/create_comment (createCommentParams from the simplebox) and
// comment/create_comment_reply (createReplyParams from the comment's reply button), with the
// same signed-in session as "Import subscriptions".
import { http } from "./bridge";
import { anonCookieHeader, captureAnonCookies, locale, refreshAnonCookies, text } from "./innertube";
import { accountPost, NotSignedIn, savedCookie, signedOut } from "./services";
import { library } from "./store";

type J = any;

export interface Comment {
  id: string; author: string; authorAvatar: string | null; channelId: string | null; text: string; published: string;
  likes: string; replyCount: number; replyLabel: string | null; repliesToken: string | null; replyParams: string | null;
  isCreator: boolean; isVerified: boolean; pinned: string | null; hearted: boolean; mine?: boolean; pending?: boolean;
}
export interface CommentsHeader { countText: string | null; createParams: string | null; myAvatar: string | null; sort: { title: string; token: string; selected: boolean }[] }
export interface CommentsPage { header: CommentsHeader | null; items: Comment[]; continuation: string | null; message: string | null; signedIn: boolean }

const WEB_VERSION = "2.20251120.01.00";
const WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

function findAll(root: J, key: string, out: J[] = []): J[] {
  if (root == null || typeof root !== "object") return out;
  if (Array.isArray(root)) { for (const v of root) findAll(v, key, out); return out; }
  for (const k of Object.keys(root)) { const v = root[k]; if (k === key && v && typeof v === "object") out.push(v); findAll(v, key, out); }
  return out;
}
const findFirst = (root: J, key: string): J | null => findAll(root, key)[0] ?? null;
function findString(root: J, key: string): string | null {
  if (root == null || typeof root !== "object") return null;
  if (Array.isArray(root)) { for (const v of root) { const r = findString(v, key); if (r) return r; } return null; }
  for (const k of Object.keys(root)) { const v = root[k]; if (k === key && typeof v === "string") return v; const r = findString(v, key); if (r) return r; }
  return null;
}
const best = (arr: J): string | null => {
  if (!Array.isArray(arr) || !arr.length) return null;
  let u: string = [...arr].sort((a, b) => (b.width ?? 0) - (a.width ?? 0))[0]?.url ?? null; if (u?.startsWith("//")) u = "https:" + u; return u;
};
const contToken = (c: J): string | null =>
  c?.continuationEndpoint?.continuationCommand?.token ?? c?.button?.buttonRenderer?.command?.continuationCommand?.token ?? findString(c, "token");
const toCount = (s: string | null | undefined) => { if (!s) return 0; const m = /([\d.,]+)\s*([KkMm])?/.exec(s); if (!m) return 0; const n = parseFloat(m[1].replace(/,/g, "")); return Math.round(n * (m[2] ? (/k/i.test(m[2]) ? 1e3 : 1e6) : 1)); };
/** Token that opens a comment's replies: rr.contents' continuation item, or
 *  (new shape) the "View replies" button's own continuation command. */
const repliesTokenOf = (thread: J): string | null => {
  const rr = thread?.replies?.commentRepliesRenderer; if (!rr) return null;
  return contToken(findFirst(rr.contents, "continuationItemRenderer"))
    ?? contToken(rr.viewReplies?.buttonRenderer?.command)
    ?? contToken(rr.viewReplies);
};

/** Anonymous `next` (no account). */
async function anonNext(body: J): Promise<J> {
  const send = async () => {
    const h: Record<string,string> = { "User-Agent": WEB_UA, "Content-Type": "application/json", Origin: "https://www.youtube.com", Referer: "https://www.youtube.com/" };
    const ck = anonCookieHeader(); if (ck) h["Cookie"] = ck; // 3.0.2 anonymous visitor cookies
    const r = await http("POST", "https://www.youtube.com/youtubei/v1/next?prettyPrint=false", h,
      JSON.stringify({ context: { client: { clientName: "WEB", clientVersion: WEB_VERSION, hl: locale.hl, gl: locale.gl } }, ...body }));
    captureAnonCookies(r.headers); return r;
  };
  let r = await send();
  if (r.status === 403 && await refreshAnonCookies()) r = await send();
  if (r.status < 200 || r.status >= 300) throw new Error(`HTTP ${r.status}`);
  return JSON.parse(r.body);
}

/** The signed-in session when there is one (so the "add a comment" box and reply buttons come back usable). */
async function session(): Promise<string | null> { if (!library.value.ytSignedIn) return null; const c = await savedCookie();
  // web41: a Google profile sign-in (oauth-access:, name/photo/mail only) has no
  // YouTube session — sending it to youtubei/next answered HTTP 400 and hid the
  // comments behind "sign-in expired" while the profile showed signed in.
  // Read comments anonymously then; only a real YouTube session can post.
  return c && !c.startsWith("oauth-access:") ? c : null; }

async function nextRequest(body: J, videoId?: string): Promise<{ j: J; signedIn: boolean }> {
  const cookie = await session();
  if (cookie) {
    try {
      const j = await accountPost(cookie, "next", body, videoId ? `https://www.youtube.com/watch?v=${videoId}` : "https://www.youtube.com/");
      return { j, signedIn: !signedOut(j) };
    } catch { /* expired/refused session: read anonymously, comments still show */ }
  }
  return { j: await anonNext(body), signedIn: false };
}

/** Finds the comment section of a watch response: its first token, or the message shown instead (comments off). */
export function commentsEntry(watch: J): { token: string | null; message: string | null } {
  const secs = findAll(watch, "itemSectionRenderer").filter((s) => s.sectionIdentifier === "comment-item-section" || /comment/.test(String(s.targetId ?? "")));
  // the section in the page body first (targetId comments-section), then the engagement panel
  secs.sort((a, b) => Number(b.targetId === "comments-section") - Number(a.targetId === "comments-section"));
  for (const s of secs) {
    const c = findFirst(s.contents, "continuationItemRenderer"); const t = c ? contToken(c) : null;
    if (t) return { token: t, message: null };
  }
  const clean = (t: string | null) => t ? t.replace(/\s*Learn more\s*$/i, "").trim() : null;
  for (const s of secs) { const m = findFirst(s.contents, "messageRenderer"); if (m) return { token: null, message: clean(text(m.text) ?? text(m.subtext)) }; }
  const panelMsg = findAll(watch, "engagementPanelSectionListRenderer").filter((p) => /comment/i.test(String(p.panelIdentifier ?? p.targetId ?? ""))).map((p) => findFirst(p, "messageRenderer")).find(Boolean);
  if (panelMsg) return { token: null, message: clean(text(panelMsg.text)) };
  return { token: null, message: null };
}

function entityMap(j: J): Map<string, J> {
  const m = new Map<string, J>();
  for (const mu of j?.frameworkUpdates?.entityBatchUpdate?.mutations ?? []) {
    const p = mu.payload; if (!p) continue;
    const v = p[Object.keys(p)[0]]; if (v && mu.entityKey) m.set(mu.entityKey, v);
  }
  return m;
}

function fromViewModel(vm: J, ents: Map<string, J>, thread: J | null): Comment | null {
  const e = ents.get(vm.commentKey); if (!e) return null;
  const p = e.properties ?? {}, a = e.author ?? {}, tb = e.toolbar ?? {};
  const surface = ents.get(vm.toolbarSurfaceKey) ?? null;
  const state = ents.get(vm.toolbarStateKey ?? p.toolbarStateKey) ?? null;
  const rr = thread?.replies?.commentRepliesRenderer;
  const replyLabel = text(rr?.viewReplies?.buttonRenderer?.text) ?? null;
  return {
    id: p.commentId ?? vm.commentId ?? "", author: a.displayName ?? "", authorAvatar: a.avatarThumbnailUrl ?? best(e.avatar?.image?.sources) ?? null,
    channelId: a.channelId ?? null, text: p.content?.content ?? "", published: p.publishedTime ?? "",
    likes: tb.likeCountNotliked ?? "", replyCount: toCount(tb.replyCount) || toCount(replyLabel), replyLabel,
    repliesToken: repliesTokenOf(thread),
    replyParams: findString(surface?.replyCommand, "createReplyParams") ?? findString(surface, "createReplyParams") ?? findString(thread, "createReplyParams"),
    isCreator: !!a.isCreator, isVerified: !!a.isVerified, pinned: text(vm.pinnedText) ?? (typeof vm.pinnedText === "string" ? vm.pinnedText : null),
    hearted: state?.heartState === "TOOLBAR_HEART_STATE_HEARTED",
  };
}

function fromRenderer(c: J, thread: J | null): Comment | null {
  if (!c?.commentId) return null;
  const rr = thread?.replies?.commentRepliesRenderer;
  return {
    id: c.commentId, author: text(c.authorText) ?? "", authorAvatar: best(c.authorThumbnail?.thumbnails), channelId: c.authorEndpoint?.browseEndpoint?.browseId ?? null,
    text: text(c.contentText) ?? "", published: text(c.publishedTimeText) ?? "", likes: text(c.voteCount) ?? "",
    replyCount: Number(c.replyCount ?? 0) || toCount(text(rr?.viewReplies?.buttonRenderer?.text)), replyLabel: text(rr?.viewReplies?.buttonRenderer?.text) ?? null,
    repliesToken: repliesTokenOf(thread),
    replyParams: findString(c.actionButtons, "createReplyParams"),
    isCreator: !!c.authorIsChannelOwner, isVerified: !!c.authorCommentBadge, pinned: text(c.pinnedCommentBadge?.pinnedCommentBadgeRenderer?.label) ?? null,
    hearted: !!c.actionButtons?.commentActionButtonsRenderer?.creatorHeart?.creatorHeartRenderer?.isHearted,
  };
}

/** One page of comments (or replies): header (first page only), comments, next token. */
export function parsePage(j: J, signedIn: boolean): CommentsPage {
  const ents = entityMap(j);
  const items: J[] = [];
  for (const ep of [...(j?.onResponseReceivedEndpoints ?? []), ...(j?.onResponseReceivedActions ?? [])]) {
    const cmd = ep.reloadContinuationItemsCommand ?? ep.appendContinuationItemsAction;
    if (cmd?.continuationItems) items.push(...cmd.continuationItems);
  }
  let header: CommentsHeader | null = null; let continuation: string | null = null; const out: Comment[] = [];
  for (const it of items) {
    if (it.commentsHeaderRenderer) {
      const h = it.commentsHeaderRenderer; const box = findFirst(h.createRenderer, "commentSimpleboxRenderer");
      header = {
        countText: text(h.countText) ?? text(h.commentsCount),
        createParams: findString(box?.submitButton, "createCommentParams") ?? findString(h.createRenderer, "createCommentParams"),
        myAvatar: best(box?.authorThumbnail?.thumbnails),
        sort: (h.sortMenu?.sortFilterSubMenuRenderer?.subMenuItems ?? []).map((s: J) => ({ title: s.title ?? "", token: s.serviceEndpoint?.continuationCommand?.token ?? "", selected: !!s.selected })).filter((s: J) => s.token),
      };
    } else if (it.commentThreadRenderer) {
      const t = it.commentThreadRenderer;
      const vm = t.commentViewModel?.commentViewModel;
      const c = vm ? fromViewModel(vm, ents, t) : fromRenderer(t.comment?.commentRenderer, t);
      if (c) out.push(c);
    } else if (it.commentViewModel) {
      const c = fromViewModel(it.commentViewModel, ents, null); if (c) out.push(c);
    } else if (it.commentRenderer) {
      const c = fromRenderer(it.commentRenderer, null); if (c) out.push(c);
    } else if (it.continuationItemRenderer) {
      continuation = contToken(it.continuationItemRenderer);
    }
  }
  return { header, items: out, continuation, message: null, signedIn };
}

/** First page for a video (header + top comments). */
export async function loadComments(videoId: string, token?: string | null): Promise<CommentsPage> {
  let t = token ?? null;
  if (!t) {
    const { j } = await nextRequest({ videoId }, videoId);
    const e = commentsEntry(j);
    if (!e.token) return { header: null, items: [], continuation: null, message: e.message ?? "off", signedIn: !!(await session()) };
    t = e.token;
  }
  const { j, signedIn } = await nextRequest({ continuation: t }, videoId);
  return parsePage(j, signedIn);
}

/** Next page of comments or replies. */
export async function morePage(token: string, videoId?: string): Promise<CommentsPage> {
  const { j, signedIn } = await nextRequest({ continuation: token }, videoId);
  return parsePage(j, signedIn);
}

/** The comment YouTube sends back after posting (new or old shape), else null. */
function postedComment(j: J): Comment | null {
  const ents = entityMap(j);
  const vm = findFirst(j, "commentViewModel"); const inner = vm?.commentViewModel ?? vm;
  if (inner?.commentKey) { const c = fromViewModel(inner, ents, findFirst(j, "commentThreadRenderer")); if (c) return c; }
  const r = findFirst(j, "commentRenderer"); return r ? fromRenderer(r, null) : null;
}
function postError(j: J): string | null {
  const st = findString(j, "status");
  if (st && st !== "STATUS_SUCCEEDED") return text(findFirst(j, "feedbackMessage") ?? findFirst(j, "errorMessage")) ?? st;
  return null;
}

async function post(endpoint: string, body: J, videoId: string, mine: Partial<Comment>): Promise<Comment> {
  const cookie = await session(); if (!cookie) throw new NotSignedIn();
  const j = await accountPost(cookie, endpoint, body, `https://www.youtube.com/watch?v=${videoId}`);
  const err = postError(j); if (err) throw new Error(err);
  const c = postedComment(j);
  const base: Comment = { id: "mine-" + Date.now(), author: "", authorAvatar: null, channelId: null, text: body.commentText, published: "", likes: "", replyCount: 0,
    replyLabel: null, repliesToken: null, replyParams: null, isCreator: false, isVerified: false, pinned: null, hearted: false, ...mine };
  return { ...base, ...(c ?? {}), text: c?.text || body.commentText, mine: true };
}

export const postComment = (videoId: string, createParams: string, textValue: string, myAvatar: string | null) =>
  post("comment/create_comment", { createCommentParams: createParams, commentText: textValue }, videoId, { authorAvatar: myAvatar });
export const postReply = (videoId: string, replyParams: string, textValue: string, myAvatar: string | null) =>
  post("comment/create_comment_reply", { createReplyParams: replyParams, commentText: textValue }, videoId, { authorAvatar: myAvatar });
