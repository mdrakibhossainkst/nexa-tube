package com.nexa.tube.data

import com.nexa.tube.util.*
import org.json.JSONArray
import org.json.JSONObject

/** 1.0.6 — one YouTube comment or reply. */
data class Comment(
    val id: String,
    val author: String,
    val authorAvatar: String? = null,
    val authorChannelId: String? = null,
    val text: String,
    val published: String? = null,
    val likes: String? = null,
    val replyCount: Int = 0,
    /** Continuation token that loads this comment's replies (top-level comments only). */
    val repliesToken: String? = null,
    /** Present when the signed-in user may reply (comment/create_comment_reply). */
    val replyParams: String? = null,
    val pinned: Boolean = false,
    val byOwner: Boolean = false,
    /** Added by this phone right now (shown at the top immediately after posting). */
    val local: Boolean = false,
)

/** One page of comments (or replies). */
data class CommentPage(
    val comments: List<Comment>,
    val next: String?,
    val countText: String? = null,
    /** Present when the signed-in user may comment (comment/create_comment). */
    val createParams: String? = null,
)

/** What the watch page (`next`) says about comments: the first-page token, the count, or "turned off". */
data class CommentsEntry(
    val token: String?,
    val countText: String?,
    val disabledText: String?,
    val teaserText: String? = null,
    val teaserAvatar: String? = null,
)

/**
 * Parser for YouTube's comment responses. Supports BOTH formats YouTube serves:
 *  - new: `commentThreadRenderer.commentViewModel.commentViewModel` with keys that point into
 *    `frameworkUpdates.entityBatchUpdate.mutations[].payload.commentEntityPayload` (+ toolbar /
 *    surface payloads that hold the reply command);
 *  - old: `commentThreadRenderer.comment.commentRenderer` / `commentRenderer`.
 * Pure JSON code (no Android), unit-tested in OfflineTest.
 */
object CommentParser {
    private const val PANEL_ID = "engagement-panel-comments-section"

    /** Comments entry of a `next` (watch page) response. */
    fun watchEntry(j: JSONObject): CommentsEntry {
        val panel = findAll(j, "engagementPanelSectionListRenderer").firstOrNull {
            it.optString("panelIdentifier") == PANEL_ID || it.optString("targetId").contains("comments")
        }
        val section = findAll(j, "itemSectionRenderer").firstOrNull { it.optString("sectionIdentifier") == "comment-item-section" }
        val token = findFirstObj(section, "continuationCommand")?.str("token")
            ?: findFirstObj(panel?.optJSONObject("content"), "continuationCommand")?.str("token")
        val entryHeader = findFirstObj(j, "commentsEntryPointHeaderRenderer")
        val count = panel?.obj("header", "engagementPanelTitleHeaderRenderer")?.optJSONObject("contextualInfo").text()
            ?: entryHeader?.optJSONObject("commentCount").text()
        val teaser = findFirstObj(entryHeader, "commentsEntryPointTeaserRenderer")
        var disabled: String? = null
        if (token == null) {
            disabled = findFirstObj(section, "messageRenderer")?.let { m -> m.optJSONObject("text").text() ?: m.optJSONObject("subtext").text() }
                ?: findAll(j, "messageRenderer").map { it.optJSONObject("text").text().orEmpty() }.firstOrNull { it.contains("comment", true) }
        }
        return CommentsEntry(
            token = token,
            countText = count?.trim()?.takeIf { it.isNotEmpty() },
            disabledText = disabled?.trim()?.takeIf { it.isNotEmpty() },
            teaserText = teaser?.optJSONObject("teaserContent").text(),
            teaserAvatar = bestThumb(teaser?.obj("teaserAvatar")?.optJSONArray("thumbnails")),
        )
    }

    /** Every entity payload of `frameworkUpdates`, by entity key. */
    private fun entities(root: JSONObject): Map<String, JSONObject> {
        val out = HashMap<String, JSONObject>()
        val muts = root.obj("frameworkUpdates", "entityBatchUpdate")?.optJSONArray("mutations")
        for (m in muts.objects()) {
            val key = m.str("entityKey") ?: continue
            val payload = m.optJSONObject("payload") ?: continue
            val k = payload.keys()
            if (k.hasNext()) payload.optJSONObject(k.next())?.let { out[key] = it }
        }
        return out
    }

    /** Items of a continuation response (reload + append), in order. */
    private fun items(root: JSONObject): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        for (key in listOf("onResponseReceivedEndpoints", "onResponseReceivedActions", "onResponseReceivedCommands")) {
            for (ep in root.optJSONArray(key).objects()) {
                val c = ep.obj("reloadContinuationItemsCommand") ?: ep.obj("appendContinuationItemsAction") ?: continue
                out += c.optJSONArray("continuationItems").objects()
            }
        }
        // older shape: continuationContents.itemSectionContinuation.contents / commentRepliesContinuation
        root.optJSONObject("continuationContents")?.let { cc ->
            val k = cc.keys()
            while (k.hasNext()) cc.optJSONObject(k.next())?.let { sec -> sec.optJSONObject("header")?.let { h -> out += h }; out += sec.optJSONArray("contents").objects() }
        }
        return out
    }

    private fun contToken(cir: JSONObject): String? =
        cir.obj("continuationEndpoint", "continuationCommand")?.str("token")
            ?: findFirstObj(cir.optJSONObject("button"), "continuationCommand")?.str("token")
            ?: findFirstObj(cir, "continuationCommand")?.str("token")
            ?: findFirstObj(cir, "nextContinuationData")?.str("continuation")

    private fun count(s: String?): Int {
        if (s.isNullOrBlank()) return 0
        val t = s.replace(",", "").trim()
        Regex("""^(\d+(?:\.\d+)?)\s*([KkMm])?""").find(t)?.let { m ->
            val n = m.groupValues[1].toDoubleOrNull() ?: return 0
            return (n * when (m.groupValues[2].lowercase()) { "k" -> 1_000; "m" -> 1_000_000; else -> 1 }).toInt()
        }
        return 0
    }

    /** New entity format: a commentViewModel + its referenced payloads. */
    private fun fromViewModel(vm: JSONObject, ent: Map<String, JSONObject>, repliesToken: String?, threadReplies: Int): Comment? {
        val linked = ArrayList<JSONObject>()
        val keys = vm.keys()
        while (keys.hasNext()) { val k = keys.next(); if (k.endsWith("Key")) vm.str(k)?.let { ent[it] }?.let { linked += it } }
        val c = linked.firstOrNull { it.has("properties") && it.optJSONObject("properties")?.has("content") == true }
            ?: vm.str("commentKey")?.let { ent[it] } ?: return null
        val p = c.optJSONObject("properties") ?: JSONObject()
        val author = c.optJSONObject("author") ?: JSONObject()
        val toolbar = c.optJSONObject("toolbar") ?: JSONObject()
        val id = p.str("commentId") ?: vm.str("commentId") ?: return null
        val text = p.optJSONObject("content").text() ?: ""
        val avatar = author.str("avatarThumbnailUrl") ?: bestThumb(c.obj("avatar", "image")?.optJSONArray("sources"))
        val replyParams = findFirstString(JSONArray(linked), "createReplyParams") ?: findFirstString(vm, "createReplyParams")
        val replies = maxOf(count(toolbar.str("replyCount")), threadReplies)
        return Comment(
            id = id, author = author.str("displayName") ?: "", authorAvatar = avatar?.let { if (it.startsWith("//")) "https:$it" else it },
            authorChannelId = author.str("channelId"), text = text, published = p.str("publishedTime"),
            likes = toolbar.str("likeCountNotliked")?.trim()?.takeIf { it.isNotEmpty() && it != "0" },
            replyCount = replies, repliesToken = repliesToken, replyParams = replyParams,
            pinned = vm.has("pinnedText"), byOwner = author.optBoolean("isCreator"),
        )
    }

    /** Old format: commentRenderer. */
    private fun fromRenderer(r: JSONObject, repliesToken: String?): Comment? {
        val id = r.str("commentId") ?: return null
        return Comment(
            id = id,
            author = r.optJSONObject("authorText").text() ?: "",
            authorAvatar = bestThumb(r.obj("authorThumbnail")?.optJSONArray("thumbnails")),
            authorChannelId = r.obj("authorEndpoint", "browseEndpoint")?.str("browseId"),
            text = r.optJSONObject("contentText").text() ?: "",
            published = r.optJSONObject("publishedTimeText").text(),
            likes = r.optJSONObject("voteCount").text()?.trim()?.takeIf { it.isNotEmpty() && it != "0" },
            replyCount = r.optInt("replyCount", 0),
            repliesToken = repliesToken,
            replyParams = findFirstString(r.optJSONObject("actionButtons"), "createReplyParams"),
            pinned = r.has("pinnedCommentBadge"),
            byOwner = r.optBoolean("authorIsChannelOwner"),
        )
    }

    private fun thread(t: JSONObject, ent: Map<String, JSONObject>): Comment? {
        val repliesR = t.obj("replies", "commentRepliesRenderer")
        val token = repliesR?.let { r -> findFirstObj(r, "continuationCommand")?.str("token") ?: findFirstObj(r, "nextContinuationData")?.str("continuation") }
        val threadReplies = repliesR?.let { r -> count(r.obj("viewReplies", "buttonRenderer")?.optJSONObject("text").text()) } ?: 0
        t.obj("commentViewModel", "commentViewModel")?.let { return fromViewModel(it, ent, token, threadReplies) }
        t.obj("comment", "commentRenderer")?.let { return fromRenderer(it, token) }
        return null
    }

    /** A page of comments or replies (`next` continuation response). */
    fun page(root: JSONObject): CommentPage {
        val ent = entities(root)
        val out = LinkedHashMap<String, Comment>()
        var next: String? = null
        var countText: String? = null
        var create: String? = null
        for (item in items(root)) {
            when {
                item.has("commentThreadRenderer") -> thread(item.getJSONObject("commentThreadRenderer"), ent)?.let { c -> out.putIfAbsent(c.id, c) }
                item.has("commentViewModel") -> (item.obj("commentViewModel", "commentViewModel") ?: item.optJSONObject("commentViewModel"))
                    ?.let { vm -> fromViewModel(vm, ent, null, 0) }?.let { c -> out.putIfAbsent(c.id, c) }
                item.has("commentRenderer") -> fromRenderer(item.getJSONObject("commentRenderer"), null)?.let { c -> out.putIfAbsent(c.id, c) }
                item.has("continuationItemRenderer") -> next = contToken(item.getJSONObject("continuationItemRenderer")) ?: next
                item.has("commentsHeaderRenderer") -> {
                    val h = item.getJSONObject("commentsHeaderRenderer")
                    countText = h.optJSONObject("countText").text() ?: h.optJSONObject("commentsCount").text()
                    create = findFirstString(h, "createCommentParams")
                }
            }
        }
        if (create == null) create = findFirstString(root.opt("onResponseReceivedEndpoints"), "createCommentParams")
        return CommentPage(out.values.toList(), next, countText?.trim(), create)
    }

    /**
     * The comment returned by comment/create_comment or comment/create_comment_reply, in either format.
     * Returns null when the response has none (the caller then shows the text it sent).
     */
    fun posted(root: JSONObject): Comment? {
        val ent = entities(root)
        findAll(root, "commentThreadRenderer").firstOrNull()?.let { t -> thread(t, ent)?.let { return it.copy(local = true) } }
        findAll(root, "commentViewModel").map { it.optJSONObject("commentViewModel") ?: it }.firstOrNull { it.has("commentKey") || it.has("commentId") }
            ?.let { vm -> fromViewModel(vm, ent, null, 0)?.let { return it.copy(local = true) } }
        findAll(root, "commentRenderer").firstOrNull()?.let { r -> fromRenderer(r, null)?.let { return it.copy(local = true) } }
        // entity payload only
        ent.values.firstOrNull { it.optJSONObject("properties")?.has("content") == true }?.let { c ->
            fromViewModel(JSONObject().put("commentKey", c.optString("key")), mapOf(c.optString("key") to c), null, 0)?.let { return it.copy(local = true) }
        }
        return null
    }

    /** Throws with YouTube's own message when a post was refused. */
    fun checkPostResult(root: JSONObject) {
        val status = findFirstObj(root, "actionResult")?.str("status")
        if (status != null && status != "STATUS_SUCCEEDED") {
            val msg = findFirstObj(root, "actionResult")?.optJSONArray("feedback").objects().firstNotNullOfOrNull { it.str("message") ?: it.optJSONObject("text").text() }
            throw CommentPostException(msg ?: status)
        }
        root.optJSONObject("error")?.let { e -> throw CommentPostException(e.optString("message").ifEmpty { "Error ${e.optInt("code")}" }) }
    }
}

class CommentPostException(message: String) : java.io.IOException(message)
