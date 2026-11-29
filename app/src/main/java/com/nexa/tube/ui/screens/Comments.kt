package com.nexa.tube.ui.screens

import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.nexa.tube.NexaApp
import com.nexa.tube.data.*
import com.nexa.tube.ui.Nav
import com.nexa.tube.ui.components.*
import com.nexa.tube.util.num
import com.nexa.tube.util.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 1.0.6 — comments under videos, like YouTube:
 *  - a "Comments · 1.2K" card under the video (tap = comments sheet);
 *  - top comments with endless loading, replies per comment;
 *  - signed in with Google (Library › YouTube account): write a comment or a reply — it appears
 *    at the top at once. Signed out or kids mode: read-only + "Sign in to comment".
 */
class RepliesState(val items: List<Comment> = emptyList(), val next: String? = null, val loading: Boolean = false, val error: String? = null)

class CommentsModel(val videoId: String, val entry: CommentsEntry) {
    var list by mutableStateOf<List<Comment>>(emptyList())
    var next by mutableStateOf<String?>(null)
    var createParams by mutableStateOf<String?>(null)
    var countText by mutableStateOf(entry.countText)
    var loading by mutableStateOf(false)
    var loadingMore by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var moreError by mutableStateOf<String?>(null)
    var loaded by mutableStateOf(false)
    /** Which session the first page was loaded with (sign-in changes → reload, to get posting rights). */
    var session = -1
    val replies = mutableStateMapOf<String, RepliesState>()
    val open = mutableStateMapOf<String, Boolean>()
}

/** Keeps the loaded comments of the last few videos, so re-opening the sheet is instant. */
object CommentsCache {
    private val map = LinkedHashMap<String, CommentsModel>()
    fun get(videoId: String, entry: CommentsEntry): CommentsModel {
        map[videoId]?.let { return it }
        val m = CommentsModel(videoId, entry)
        map[videoId] = m
        while (map.size > 6) map.remove(map.keys.first())
        return m
    }
}

private fun canPost(): Boolean = com.nexa.tube.ui.components.YouTubeImport.signedIn.value && !NexaApp.settings.value.kidsMode

private fun postError(e: Throwable): String = when (e) {
    is NotSignedInException -> tr("Google সাইন-ইনের মেয়াদ শেষ — লাইব্রেরি › YouTube অ্যাকাউন্ট থেকে আবার সাইন ইন করুন।", "Your Google sign-in has expired — sign in again in Library › YouTube account.")
    is CommentPostException -> tr("YouTube কমেন্টটি নেয়নি: ${e.message}", "YouTube didn't accept the comment: ${e.message}")
    else -> com.nexa.tube.util.Net.message(e)
}

/** Card under the video: count + first comment teaser; tap opens the sheet. */
@Composable
fun CommentsEntryCard(videoId: String, entry: CommentsEntry?, onOpen: () -> Unit) {
    val e = entry ?: return
    val cs = MaterialTheme.colorScheme
    val disabled = e.token == null
    GlassCard(Modifier.padding(horizontal = 14.dp).fillMaxWidth().semantics { contentDescription = "Comments" }, corner = 18.dp, padding = PaddingValues(14.dp),
        onClick = if (disabled) null else onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("কমেন্ট", "Comments"), style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = cs.onSurface)
            e.countText?.let { Text("  " + num(it), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
            Spacer(Modifier.weight(1f))
            if (!disabled) Icon(Icons.Rounded.UnfoldMore, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.height(6.dp))
        when {
            disabled -> Text(e.disabledText ?: tr("এই ভিডিওতে কমেন্ট বন্ধ করা আছে।", "Comments are turned off for this video."),
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            e.teaserText != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(e.teaserAvatar, "?", 24.dp)
                Spacer(Modifier.width(8.dp))
                Text(e.teaserText, style = MaterialTheme.typography.bodySmall, color = cs.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            else -> Text(if (canPost()) tr("কমেন্ট পড়ুন ও লিখুন", "Read and write comments") else tr("কমেন্ট পড়ুন", "Read the comments"),
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}

/** Full comments panel (bottom sheet style dialog). */
@Composable
fun CommentsSheet(videoId: String, entry: CommentsEntry, onClose: () -> Unit) {
    val m = remember(videoId) { CommentsCache.get(videoId, entry) }
    val scope = rememberCoroutineScope()
    val session = com.nexa.tube.ui.components.YouTubeImport.session.intValue
    val signedIn = canPost()
    val listState = rememberLazyListState()
    var draft by remember { mutableStateOf("") }
    var replyTo by remember { mutableStateOf<Comment?>(null) }
    var posting by remember { mutableStateOf(false) }
    var postErr by remember { mutableStateOf<String?>(null) }
    val cs = MaterialTheme.colorScheme
    val g = com.nexa.tube.ui.theme.LocalGlass.current

    fun loadFirst() {
        val token = entry.token ?: return
        if (m.loading) return
        m.loading = true; m.error = null
        scope.launch {
            try {
                val cookie = if (canPost()) YouTubeAccount.cookie() else null
                val p = InnerTube.comments(videoId, token, cookie)
                val locals = m.list.filter { it.local }
                m.list = locals + p.comments.filter { c -> locals.none { it.id == c.id } }
                m.next = p.next; m.createParams = p.createParams; p.countText?.let { m.countText = it }
                m.loaded = true; m.session = session
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                m.error = com.nexa.tube.util.Net.message(e)
            } finally { m.loading = false }
        }
    }

    fun loadMore() {
        val token = m.next ?: return
        if (m.loadingMore || m.loading) return
        m.loadingMore = true; m.moreError = null
        scope.launch {
            try {
                val cookie = if (canPost()) YouTubeAccount.cookie() else null
                val p = InnerTube.comments(videoId, token, cookie)
                val have = m.list.map { it.id }.toHashSet()
                m.list = m.list + p.comments.filter { it.id !in have }
                m.next = p.next
                if (m.createParams == null) m.createParams = p.createParams
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                m.moreError = com.nexa.tube.util.Net.message(e)
            } finally { m.loadingMore = false }
        }
    }

    fun loadReplies(c: Comment, token: String?) {
        val t = token ?: return
        val cur = m.replies[c.id] ?: RepliesState()
        if (cur.loading) return
        m.replies[c.id] = RepliesState(cur.items, cur.next, true, null)
        scope.launch {
            try {
                val cookie = if (canPost()) YouTubeAccount.cookie() else null
                val p = InnerTube.comments(videoId, t, cookie)
                val now = m.replies[c.id] ?: RepliesState()
                val have = now.items.map { it.id }.toHashSet()
                m.replies[c.id] = RepliesState(now.items + p.comments.filter { it.id !in have }, p.next, false, null)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                val now = m.replies[c.id] ?: RepliesState()
                m.replies[c.id] = RepliesState(now.items, now.next ?: t, false, com.nexa.tube.util.Net.message(e))
            }
        }
    }

    fun send() {
        val text = draft.trim()
        if (text.isEmpty() || posting) return
        val target = replyTo
        posting = true; postErr = null
        scope.launch {
            try {
                val cookie = YouTubeAccount.cookie() ?: throw NotSignedInException()
                if (target == null) {
                    val params = m.createParams ?: throw CommentPostException(tr("এই ভিডিওতে নতুন কমেন্ট নেওয়া হচ্ছে না", "this video doesn't take new comments"))
                    val c = InnerTube.postComment(videoId, cookie, params, text)
                        ?: Comment(id = "local-" + System.currentTimeMillis(), author = tr("আপনি", "You"), text = text, published = tr("এইমাত্র", "just now"), local = true)
                    m.list = listOf(c.copy(local = true)) + m.list.filter { it.id != c.id }
                    scope.launch { listState.animateScrollToItem(0) }
                } else {
                    val params = target.replyParams ?: throw CommentPostException(tr("এই কমেন্টে উত্তর দেওয়া যাচ্ছে না", "replies are not possible on this comment"))
                    val c = InnerTube.postReply(videoId, cookie, params, text)
                        ?: Comment(id = "local-" + System.currentTimeMillis(), author = tr("আপনি", "You"), text = text, published = tr("এইমাত্র", "just now"), local = true)
                    val cur = m.replies[target.id] ?: RepliesState()
                    m.replies[target.id] = RepliesState(listOf(c.copy(local = true)) + cur.items.filter { it.id != c.id }, cur.next ?: if (cur.items.isEmpty()) target.repliesToken else null, false, null)
                    m.open[target.id] = true
                    m.list = m.list.map { if (it.id == target.id) it.copy(replyCount = it.replyCount + 1) else it }
                }
                draft = ""; replyTo = null
                Nav.toast(tr("কমেন্ট পোস্ট হয়েছে", "Comment posted"))
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                postErr = postError(e)
            } finally { posting = false }
        }
    }

    LaunchedEffect(videoId, session) { if (!m.loaded || (m.session != session)) loadFirst() }
    LoadMoreOnScroll(listState) { loadMore() }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // keyboard pushes the panel up instead of covering the text box
        (LocalView.current.parent as? DialogWindowProvider)?.window?.let { w ->
            SideEffect { w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE); w.setDimAmount(0.45f) }
        }
        Box(Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClose() }) {
            Surface(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.82f)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                    .semantics { contentDescription = "Comments sheet" },
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = MaterialTheme.colorScheme.background,
            ) {
                Column(Modifier.fillMaxSize().navigationBarsPadding()) {
                    Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).size(width = 36.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(cs.onSurfaceVariant.copy(alpha = 0.4f)))
                    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("কমেন্ট", "Comments"), style = MaterialTheme.typography.titleLarge, color = cs.onBackground)
                        m.countText?.let { Text("  " + num(it), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant) }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, tr("বন্ধ", "Close")) }
                    }
                    HorizontalDivider(color = g.glassLine)
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 12.dp)) {
                            when {
                                m.list.isEmpty() && m.loading -> item { Loading() }
                                m.list.isEmpty() && m.error != null -> item { ErrorBox(m.error ?: "") { loadFirst() } }
                                m.list.isEmpty() && m.loaded -> item { EmptyState(Icons.Rounded.ChatBubbleOutline, tr("এখনো কোনো কমেন্ট নেই", "No comments yet"), if (signedIn) tr("প্রথম কমেন্টটি আপনিই লিখুন।", "Be the first to comment.") else null) }
                                else -> {
                                    items(m.list, key = { "c" + it.id }) { c ->
                                        val rs = m.replies[c.id]
                                        val isOpen = m.open[c.id] == true
                                        CommentRow(c, canReply = signedIn && c.replyParams != null, onReply = { replyTo = c; postErr = null })
                                        if (c.replyCount > 0 || (rs?.items?.isNotEmpty() == true)) {
                                            val n = maxOf(c.replyCount, rs?.items?.size ?: 0)
                                            Row(Modifier.padding(start = 52.dp, bottom = 4.dp).clip(RoundedCornerShape(50)).clickable {
                                                val o = !isOpen
                                                m.open[c.id] = o
                                                if (o && (rs == null || (rs.items.isEmpty() && rs.error == null))) loadReplies(c, c.repliesToken)
                                            }.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Icon(if (isOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, Modifier.size(18.dp), tint = cs.primary)
                                                Spacer(Modifier.width(4.dp))
                                                Text(if (isOpen) tr("উত্তর লুকান", "Hide replies") else tr("${num(n)}টি উত্তর", if (n == 1) "1 reply" else "$n replies"),
                                                    style = MaterialTheme.typography.labelLarge, color = cs.primary)
                                            }
                                        }
                                        if (isOpen && rs != null) Column(Modifier.padding(start = 44.dp)) {
                                            rs.items.forEach { r -> CommentRow(r, small = true, canReply = false, onReply = {}) }
                                            when {
                                                rs.loading -> Loading()
                                                rs.error != null -> TextButton(onClick = { loadReplies(c, rs.next) }, modifier = Modifier.padding(start = 14.dp)) { Text(tr("আবার চেষ্টা করুন", "Try again")) }
                                                rs.next != null -> TextButton(onClick = { loadReplies(c, rs.next) }, modifier = Modifier.padding(start = 14.dp)) { Text(tr("আরও উত্তর দেখুন", "Show more replies")) }
                                            }
                                        }
                                    }
                                    if (m.loadingMore || m.moreError != null || m.next != null) item(key = "cmore") {
                                        FeedFooter(m.loadingMore, m.moreError) { m.moreError = null; loadMore() }
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = g.glassLine)
                    // composer / sign-in prompt
                    if (!signedIn) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.AccountCircle, null, tint = cs.onSurfaceVariant)
                            Spacer(Modifier.width(10.dp))
                            Text(if (NexaApp.settings.value.kidsMode) tr("কিডস মোডে কমেন্ট লেখা যায় না", "Commenting is off in kids mode")
                                else tr("কমেন্ট করতে Google দিয়ে সাইন ইন করুন", "Sign in with Google to comment"),
                                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
                            if (!NexaApp.settings.value.kidsMode) GradientButton(tr("সাইন ইন", "Sign in")) {
                                onClose(); Nav.playerExpanded.value = false
                                com.nexa.tube.ui.components.YouTubeImport.openSignIn()
                            }
                        }
                    } else {
                        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
                            replyTo?.let { r ->
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 6.dp, bottom = 4.dp)) {
                                    Text(tr("${r.author}-কে উত্তর", "Replying to ${r.author}"), style = MaterialTheme.typography.labelMedium, color = cs.primary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    TextButton(onClick = { replyTo = null }) { Text(tr("বাতিল", "Cancel")) }
                                }
                            }
                            postErr?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.error, modifier = Modifier.padding(start = 6.dp, bottom = 4.dp)) }
                            if (m.loaded && m.createParams == null && replyTo == null) Text(
                                tr("এই ভিডিওতে YouTube নতুন কমেন্ট নিচ্ছে না (চ্যানেল কমেন্ট সীমিত রেখেছে)।", "YouTube isn't taking new comments on this video (the channel limits comments)."),
                                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp, bottom = 4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = draft, onValueChange = { draft = it.take(10_000) },
                                    modifier = Modifier.weight(1f).heightIn(max = 140.dp),
                                    placeholder = { Text(if (replyTo != null) tr("উত্তর লিখুন…", "Add a reply…") else tr("কমেন্ট লিখুন…", "Add a comment…")) },
                                    shape = RoundedCornerShape(22.dp), maxLines = 5,
                                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                                    enabled = !posting && (replyTo != null || m.createParams != null || !m.loaded),
                                )
                                Spacer(Modifier.width(6.dp))
                                if (posting) CircularProgressIndicator(Modifier.size(28.dp).padding(2.dp), strokeWidth = 2.5.dp)
                                else IconButton(onClick = { send() }, enabled = draft.isNotBlank() && (replyTo != null || m.createParams != null)) {
                                    Icon(Icons.AutoMirrored.Rounded.Send, tr("পাঠান", "Send"), tint = if (draft.isNotBlank()) cs.primary else cs.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentRow(c: Comment, small: Boolean = false, canReply: Boolean, onReply: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var expanded by remember(c.id) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(horizontal = 14.dp, vertical = 9.dp)) {
        Avatar(c.authorAvatar, c.author.removePrefix("@"), if (small) 26.dp else 34.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            if (c.pinned) Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.PushPin, null, Modifier.size(13.dp), tint = cs.onSurfaceVariant)
                Spacer(Modifier.width(3.dp))
                Text(tr("পিন করা", "Pinned"), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val nameMod = if (c.byOwner) Modifier.clip(RoundedCornerShape(50)).background(cs.surfaceContainerHighest).padding(horizontal = 6.dp, vertical = 1.dp) else Modifier
                Text(c.author, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = nameMod.weight(1f, fill = false))
                c.published?.let { Text("  ·  " + num(it), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1) }
            }
            Spacer(Modifier.height(2.dp))
            Text(c.text, style = MaterialTheme.typography.bodyMedium.copy(fontSize = if (small) 13.sp else 14.sp), color = cs.onSurface,
                maxLines = if (expanded) Int.MAX_VALUE else 5, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                Icon(Icons.Rounded.ThumbUpOffAlt, null, Modifier.size(15.dp), tint = cs.onSurfaceVariant)
                Spacer(Modifier.width(4.dp))
                Text(c.likes?.let { num(it) } ?: "", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                if (canReply) {
                    Spacer(Modifier.width(14.dp))
                    Text(tr("উত্তর দিন", "Reply"), style = MaterialTheme.typography.labelMedium, color = cs.primary,
                        modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onReply).padding(horizontal = 8.dp, vertical = 4.dp))
                }
            }
        }
    }
}
