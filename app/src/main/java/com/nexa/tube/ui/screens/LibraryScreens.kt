package com.nexa.tube.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexa.tube.NexaApp
import com.nexa.tube.data.ChannelItem
import com.nexa.tube.data.InnerTube
import com.nexa.tube.data.NotSignedInException
import com.nexa.tube.data.VideoItem
import com.nexa.tube.data.YouTubeAccount
import com.nexa.tube.download.DlState
import com.nexa.tube.download.Downloads
import com.nexa.tube.player.PlayerController
import com.nexa.tube.ui.Nav
import com.nexa.tube.ui.Screen
import com.nexa.tube.ui.components.*
import com.nexa.tube.util.num
import com.nexa.tube.util.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun TopBar(title: String, contentPadding: PaddingValues, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = contentPadding.calculateTopPadding()).padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { Nav.back() }) { Icon(Icons.Rounded.ArrowBack, tr("পেছনে", "Back")) }
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }
}

private fun playFrom(list: List<VideoItem>, i: Int) {
    val allMusic = list.all { it.isMusic }
    PlayerController.playList(list, i, audio = if (allMusic) true else null)
    Nav.playerExpanded.value = true
}

/** Big screen header like Flow's tab pages: bold title on the left, icons on the right. */
@Composable
fun TabHeader(title: String, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 4.dp, top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f), maxLines = 1)
        actions()
    }
}

@Composable
private fun SmallHeading(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 4.dp))
}

/**
 * 1.0.6: the ONE place for the Google / YouTube account (owner: he uses Library most).
 * Signed out → "Sign in with Google". Signed in → status, "Import subscriptions" and "Sign out of Google".
 */
@Composable
fun YouTubeAccountCard(channels: Int) {
    val yt = com.nexa.tube.ui.components.YouTubeImport
    val ctx = LocalContext.current
    val g = com.nexa.tube.ui.theme.LocalGlass.current
    val cs = MaterialTheme.colorScheme
    val signedIn = yt.signedIn.value
    var confirmOut by remember { mutableStateOf(false) }
    GlassCard(Modifier.padding(horizontal = 14.dp, vertical = 6.dp).fillMaxWidth().semantics { contentDescription = "YouTube account card" }, corner = 22.dp, padding = PaddingValues(0.dp)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(androidx.compose.foundation.shape.CircleShape).background(g.selGrad)
                    .border(1.dp, g.selLine, androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
                    Icon(if (signedIn) Icons.Rounded.AccountCircle else Icons.Rounded.PersonOutline, null, tint = g.accent)
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(tr("YouTube অ্যাকাউন্ট", "YouTube account"), style = MaterialTheme.typography.titleMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = cs.onSurface)
                    Text(if (signedIn) tr("Google দিয়ে সাইন ইন করা আছে · ${num(channels)}টি চ্যানেল", "Signed in with Google · $channels channels")
                        else tr("Gmail / Google দিয়ে একবার সাইন ইন করুন — সাবস্ক্রিপশন, YouTube ইতিহাস ও সুপারিশ চলে আসবে, আর কমেন্ট করতে পারবেন।",
                            "Sign in once with Gmail / Google — your subscriptions, YouTube history and recommendations come in, and you can comment."),
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(12.dp))
            if (!signedIn) {
                GradientButton(tr("Google দিয়ে সাইন ইন", "Sign in with Google"), Modifier.fillMaxWidth(), icon = Icons.AutoMirrored.Rounded.Login) { yt.open.value = true }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    GradientButton(tr("সাবস্ক্রিপশন আনুন", "Import subscriptions"), Modifier.weight(1f), icon = Icons.Rounded.Subscriptions) { yt.open.value = true }
                    OutlinedButton(onClick = { confirmOut = true }, modifier = Modifier.weight(1f).height(40.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Text(tr("Google থেকে সাইন আউট", "Sign out of Google"), maxLines = 1, overflow = TextOverflow.Ellipsis, color = cs.onSurface)
                    }
                }
            }
        }
    }
    if (confirmOut) AlertDialog(
        onDismissRequest = { confirmOut = false },
        title = { Text(tr("Google থেকে সাইন আউট করবেন?", "Sign out of Google?")) },
        text = { Text(tr("এই ফোন থেকে YouTube সাইন-ইন মুছে যাবে। আনা চ্যানেলগুলো থেকে যাবে; হোম আবার সাধারণ ফিডে ফিরবে।", "The YouTube sign-in is removed from this phone. Imported channels stay; Home goes back to the normal feed.")) },
        confirmButton = { TextButton(onClick = { confirmOut = false; yt.signOut(ctx); Nav.toast(tr("সাইন আউট হয়েছে", "Signed out")) }) { Text(tr("সাইন আউট", "Sign out")) } },
        dismissButton = { TextButton(onClick = { confirmOut = false }) { Text(tr("বাতিল", "Cancel")) } },
    )
}

@Composable
fun LibraryScreen(contentPadding: PaddingValues) {
    val lib by NexaApp.library.state.collectAsState()
    val tasks by Downloads.tasks.collectAsState()
    var newName by remember { mutableStateOf<String?>(null) }
    val cs = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item {
            TabHeader(tr("লাইব্রেরি", "Library")) {
                IconButton(onClick = { SearchCache.music = false; Nav.go(Screen.Search) }) { Icon(Icons.Rounded.Search, tr("খুঁজুন", "Search"), tint = cs.onBackground) }
                IconButton(onClick = { Nav.go(Screen.Settings) }) { Icon(Icons.Rounded.Settings, tr("সেটিংস", "Settings"), tint = cs.onBackground) }
            }
        }
        val recent = lib.history.take(10)
        if (recent.isNotEmpty()) {
            item {
                Row(Modifier.fillMaxWidth().clickable { Nav.go(Screen.History) }.padding(start = 18.dp, end = 8.dp, top = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("সম্প্রতি দেখা", "Recently watched"), style = MaterialTheme.typography.titleMedium, color = cs.onBackground, modifier = Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = cs.onSurfaceVariant)
                }
            }
            item {
                androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(recent, key = { "lr" + it.item.id }) { h ->
                        Column(Modifier.width(168.dp)) {
                            VideoCardMini(h.item, if (h.item.durationSec > 0) h.positionMs / (h.item.durationSec * 1000f) else 0f) {
                                PlayerController.play(h.item, audio = if (h.item.isMusic) true else null); Nav.playerExpanded.value = true
                            }
                        }
                    }
                }
            }
        }
        if (!NexaApp.settings.value.kidsMode) item(key = "ytaccount") { YouTubeAccountCard(lib.subscriptions.size) }
        item { SmallHeading(tr("আপনার কনটেন্ট", "Your content")) }
        item { SettingRow(Icons.Rounded.History, tr("দেখার ইতিহাস", "History"), tr("${num(lib.history.size)}টি ভিডিও", "${lib.history.size} videos"), onClick = { Nav.go(Screen.History) }) }
        item { SettingRow(Icons.Rounded.Favorite, tr("প্রিয়", "Liked videos & music"), tr("${num(lib.favorites.size)}টি", "${lib.favorites.size} items"), onClick = { Nav.go(Screen.Favorites) }) }
        item { SettingRow(Icons.Rounded.Download, tr("ডাউনলোড", "Downloads"), tr("${num(tasks.count { it.state == DlState.DONE })}টি ফাইল", "${tasks.count { it.state == DlState.DONE }} files"), onClick = { Nav.go(Screen.Downloads) }) }
        if (!NexaApp.settings.value.kidsMode) item {
            SettingRow(Icons.Rounded.Subscriptions, tr("সাবস্ক্রিপশন", "Subscriptions"), tr("${num(lib.subscriptions.size)}টি চ্যানেল", "${lib.subscriptions.size} channels"), onClick = { Nav.go(Screen.Subscriptions) })
        }
        item { SmallHeading(tr("প্লেলিস্ট", "Playlists")) }
        items(lib.playlists, key = { "pl" + it.id }) { p ->
            SettingRow(Icons.Rounded.QueueMusic, p.name, tr("${num(p.items.size)}টি ভিডিও", "${p.items.size} videos"), onClick = { Nav.go(Screen.Playlist(p.id)) })
        }
        item { SettingRow(Icons.Rounded.Add, tr("নতুন প্লেলিস্ট", "New playlist"), onClick = { newName = "" }) }
        item { SmallHeading(tr("অ্যাপ আপডেট", "App update")) }
        item { Column(Modifier.padding(horizontal = 14.dp).fillMaxWidth().liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(20.dp), tint = com.nexa.tube.ui.theme.LocalGlass.current.glass, blur = false)) { com.nexa.tube.update.UpdateSettingsCard() } }
        item { SmallHeading(tr("সেটিংস ও তথ্য", "Settings & data")) }
        item { SettingRow(Icons.Rounded.Settings, tr("সেটিংস", "Settings"), tr("থিম, ভাষা, প্লেব্যাক, অ্যাপ লক, কিডস মোড", "Theme, playback, app lock, kids mode"), onClick = { Nav.go(Screen.Settings) }) }
        item { SettingRow(Icons.Rounded.Equalizer, tr("ইকুয়ালাইজার", "Equalizer"), tr("শব্দ নিজের মতো করে নিন", "Shape the sound"), onClick = { Nav.go(Screen.Equalizer) }) }
        item { SettingRow(Icons.Rounded.Info, tr("অ্যাপ সম্পর্কে", "About"), tr("ডেভেলপার, ডোনেট, ভার্সন", "Developer, donate, version"), onClick = { Nav.go(Screen.About) }) }
        item { Spacer(Modifier.height(12.dp)) }
    }
    newName?.let { name ->
        AlertDialog(
            onDismissRequest = { newName = null },
            title = { Text(tr("নতুন প্লেলিস্ট", "New playlist")) },
            text = { OutlinedTextField(name, { newName = it }, singleLine = true, placeholder = { Text(tr("নাম", "Name")) }) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { NexaApp.library.createPlaylist(name); newName = null }) { Text(tr("তৈরি", "Create")) } },
            dismissButton = { TextButton(onClick = { newName = null }) { Text(tr("বাতিল", "Cancel")) } },
        )
    }
}

/** 1.0.5: the signed-in account's YouTube watch history (kept while the app runs). */
object YtHistoryCache {
    var items by mutableStateOf<List<VideoItem>?>(null)
    var cont: String? = null
    fun clear() { items = null; cont = null }
}

@Composable
fun HistoryScreen(contentPadding: PaddingValues) {
    val lib by NexaApp.library.state.collectAsState()
    val settings by NexaApp.settings.state.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    // 1.0.5: "YouTube history" tab when signed in with Google and account use is on.
    val ytOn = com.nexa.tube.ui.components.YouTubeImport.signedIn.value && settings.useYouTubeAccount && !settings.kidsMode
    var tab by remember { mutableIntStateOf(0) }
    val showYt = ytOn && tab == 1
    Column(Modifier.fillMaxSize()) {
        TopBar(tr("দেখার ইতিহাস", "History"), contentPadding) {
            if (showYt) IconButton(onClick = { YtHistoryCache.clear() }) { Icon(Icons.Rounded.Refresh, tr("আবার লোড করুন", "Reload")) }
            else if (lib.history.isNotEmpty()) IconButton(onClick = { confirm = true }) { Icon(Icons.Rounded.DeleteSweep, tr("সব মুছুন", "Clear all")) }
        }
        if (ytOn) Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(tr("এই ফোনে", "On this phone"), tab == 0, { tab = 0 }, Icons.Rounded.History)
            Pill(tr("YouTube ইতিহাস", "YouTube history"), tab == 1, { tab = 1 }, Icons.Rounded.AccountCircle)
        }
        if (showYt) {
            YouTubeHistoryList(contentPadding)
        } else {
            val list = lib.history
            if (list.isEmpty()) EmptyState(Icons.Rounded.History, tr("এখনো কিছু দেখা হয়নি", "Nothing watched yet"))
            LazyColumn(contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
                items(list, key = { "hi" + it.item.id }) { h ->
                    VideoRow(h.item, onClick = { PlayerController.play(h.item); Nav.playerExpanded.value = true }, onMenu = null,
                        square = h.item.isMusic,
                        progress = if (h.item.durationSec > 0) h.positionMs / (h.item.durationSec * 1000f) else null,
                        trailing = { IconButton(onClick = { NexaApp.library.removeHistory(h.item.id) }) { Icon(Icons.Rounded.Close, tr("সরান", "Remove")) } })
                }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(tr("সব ইতিহাস মুছবেন?", "Clear all history?")) },
        confirmButton = { TextButton(onClick = { NexaApp.library.clearHistory(); confirm = false }) { Text(tr("মুছুন", "Clear")) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(tr("বাতিল", "Cancel")) } },
    )
}

/** 1.0.5: YouTube watch history of the signed-in account (FEhistory), endless with continuations. */
@Composable
private fun YouTubeHistoryList(contentPadding: PaddingValues) {
    val scope = rememberCoroutineScope()
    val hist = YtHistoryCache.items
    var firstLoading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var needSignIn by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var moreError by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    fun loadFirst() {
        if (firstLoading) return
        firstLoading = true; error = null; needSignIn = false; moreError = null
        scope.launch {
            try {
                val cookie = YouTubeAccount.cookie() ?: throw NotSignedInException()
                val p = InnerTube.accountHistory(cookie)
                YtHistoryCache.cont = p.continuation
                YtHistoryCache.items = p.items.distinctBy { it.id }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                YouTubeAccount.log("history", e)
                needSignIn = e is NotSignedInException
                error = if (e is NotSignedInException) tr("YouTube সাইন-ইনের মেয়াদ শেষ — আবার সাইন ইন করুন", "Your YouTube sign-in has expired — please sign in again")
                else com.nexa.tube.util.Net.message(e)
            } finally {
                firstLoading = false
            }
        }
    }

    fun loadMore() {
        val c = YtHistoryCache.cont ?: return
        val cur = YtHistoryCache.items ?: return
        if (loadingMore || firstLoading || moreError != null) return
        loadingMore = true
        scope.launch {
            try {
                val cookie = YouTubeAccount.cookie() ?: throw NotSignedInException()
                val p = InnerTube.accountHistory(cookie, c)
                if (YtHistoryCache.items !== cur) return@launch   // reloaded meanwhile
                val ids = cur.map { it.id }.toHashSet()
                YtHistoryCache.items = cur + p.items.filter { ids.add(it.id) }
                YtHistoryCache.cont = p.continuation
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                YouTubeAccount.log("history (more)", e)
                moreError = com.nexa.tube.util.Net.message(e)
            } finally {
                loadingMore = false
            }
        }
    }

    val session = com.nexa.tube.ui.components.YouTubeImport.session.intValue
    LaunchedEffect(hist == null, session) { if (YtHistoryCache.items == null) loadFirst() }
    LoadMoreOnScroll(listState) { loadMore() }

    LazyColumn(state = listState, contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
        when {
            hist == null && error == null -> item { Loading() }
            hist == null && needSignIn -> item {
                EmptyState(Icons.Rounded.AccountCircle, error ?: "", null) {
                    Button(onClick = { com.nexa.tube.ui.components.YouTubeImport.openSignIn() }) { Text(tr("Google দিয়ে সাইন ইন", "Sign in with Google")) }
                }
            }
            hist == null -> item { ErrorBox(error ?: "") { loadFirst() } }
            hist.isEmpty() -> item { EmptyState(Icons.Rounded.History, tr("YouTube ইতিহাসে কিছু নেই", "Your YouTube history is empty"), tr("YouTube-এ ইতিহাস বন্ধ থাকলে এখানে কিছু দেখা যায় না।", "If watch history is paused on YouTube, nothing shows here.")) }
            else -> {
                items(hist, key = { "yh" + it.id }) { v ->
                    VideoRow(v, onClick = { PlayerController.play(v); Nav.playerExpanded.value = true }, onMenu = { Nav.menuFor.value = v }, square = v.isMusic)
                }
                if (loadingMore || moreError != null || YtHistoryCache.cont != null) item(key = "yhmore") {
                    FeedFooter(loadingMore, moreError) { moreError = null; loadMore() }
                }
            }
        }
    }
}

@Composable
fun FavoritesScreen(contentPadding: PaddingValues) {
    val lib by NexaApp.library.state.collectAsState()
    val list = lib.favorites
    Column(Modifier.fillMaxSize()) {
        TopBar(tr("প্রিয়", "Favourites"), contentPadding) {
            if (list.isNotEmpty()) IconButton(onClick = { playFrom(list, 0) }) { Icon(Icons.Rounded.PlayArrow, tr("সব চালান", "Play all")) }
        }
        if (list.isEmpty()) EmptyState(Icons.Rounded.FavoriteBorder, tr("প্রিয় তালিকা খালি", "No favourites yet"), tr("যেকোনো ভিডিওতে ♥ চাপুন।", "Tap ♥ on any video."))
        LazyColumn(contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
            items(list, key = { "fv" + it.id }) { v -> VideoRow(v, onClick = { playFrom(list, list.indexOf(v)) }, onMenu = { Nav.menuFor.value = v }, square = v.isMusic) }
        }
    }
}

@Composable
fun PlaylistScreen(id: String, contentPadding: PaddingValues) {
    val lib by NexaApp.library.state.collectAsState()
    val p = lib.playlists.firstOrNull { it.id == id }
    var rename by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    if (p == null) { LaunchedEffect(Unit) { Nav.back() }; return }
    Column(Modifier.fillMaxSize()) {
        TopBar(p.name, contentPadding) {
            if (p.items.isNotEmpty()) IconButton(onClick = { playFrom(p.items, 0) }) { Icon(Icons.Rounded.PlayArrow, tr("সব চালান", "Play all")) }
            if (p.items.isNotEmpty()) IconButton(onClick = { playFrom(p.items.shuffled(), 0) }) { Icon(Icons.Rounded.Shuffle, tr("এলোমেলো", "Shuffle")) }
            IconButton(onClick = { rename = p.name }) { Icon(Icons.Rounded.Edit, tr("নাম বদলান", "Rename")) }
            IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Rounded.Delete, tr("মুছুন", "Delete")) }
        }
        if (p.items.isEmpty()) EmptyState(Icons.Rounded.QueueMusic, tr("প্লেলিস্ট খালি", "This playlist is empty"), tr("ভিডিওর মেনু থেকে 'প্লেলিস্টে রাখুন' চাপুন।", "Use 'Save to playlist' from a video's menu."))
        LazyColumn(contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
            items(p.items, key = { "pl" + it.id }) { v ->
                VideoRow(v, onClick = { playFrom(p.items, p.items.indexOf(v)) }, onMenu = null, square = v.isMusic,
                    trailing = { IconButton(onClick = { NexaApp.library.removeFromPlaylist(p.id, v.id) }) { Icon(Icons.Rounded.RemoveCircleOutline, tr("সরান", "Remove")) } })
            }
        }
    }
    rename?.let { name ->
        AlertDialog(
            onDismissRequest = { rename = null },
            title = { Text(tr("নাম বদলান", "Rename")) },
            text = { OutlinedTextField(name, { rename = it }, singleLine = true) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { NexaApp.library.renamePlaylist(p.id, name.trim()); rename = null }) { Text(tr("ঠিক আছে", "OK")) } },
            dismissButton = { TextButton(onClick = { rename = null }) { Text(tr("বাতিল", "Cancel")) } },
        )
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(tr("প্লেলিস্টটি মুছবেন?", "Delete this playlist?")) },
        confirmButton = { TextButton(onClick = { confirmDelete = false; NexaApp.library.deletePlaylist(p.id) }) { Text(tr("মুছুন", "Delete")) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(tr("বাতিল", "Cancel")) } },
    )
}

object SubsCache { var feed: List<VideoItem>? = null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubscriptionsScreen(contentPadding: PaddingValues) {
    val lib by NexaApp.library.state.collectAsState()
    val scope = rememberCoroutineScope()
    var feed by remember { mutableStateOf(SubsCache.feed) }
    var refreshing by remember { mutableStateOf(false) }
    var manage by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    // 1.0.5 infinite scroll
    var loadingMore by remember { mutableStateOf(false) }
    var moreError by remember { mutableStateOf<String?>(null) }
    var hasMore by remember { mutableStateOf(NexaApp.recommender.subsHasMore) }
    var generation by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    fun load() {
        if (refreshing) return
        generation++
        loadingMore = false; moreError = null
        scope.launch {
            refreshing = true
            try {
                val f = runCatching { NexaApp.recommender.subscriptionFeed() }.getOrDefault(emptyList())
                feed = f; SubsCache.feed = f
                hasMore = NexaApp.recommender.subsHasMore
            } finally {
                refreshing = false
            }
        }
    }
    fun loadMore() {
        val cur = feed ?: return
        if (cur.isEmpty() || loadingMore || refreshing || moreError != null || !hasMore) return
        val gen = generation
        loadingMore = true
        scope.launch {
            try {
                val seen = cur.map { it.id }.toHashSet()
                var more = NexaApp.recommender.subscriptionMore(seen)
                // a batch can be all duplicates: try a couple more batches while there are pages left
                var tries = 0
                while (more.isEmpty() && NexaApp.recommender.subsHasMore && tries < 2) { tries++; more = NexaApp.recommender.subscriptionMore(seen) }
                if (gen != generation) return@launch
                val fresh = more.filter { seen.add(it.id) }
                if (fresh.isNotEmpty()) { val n = cur + fresh; feed = n; SubsCache.feed = n }
                hasMore = NexaApp.recommender.subsHasMore
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == generation) moreError = com.nexa.tube.util.Net.message(e)
            } finally {
                if (gen == generation) loadingMore = false
            }
        }
    }
    LoadMoreOnScroll(listState) { loadMore() }
    LaunchedEffect(lib.subscriptions.size) { if (feed == null || feed!!.isEmpty() && lib.subscriptions.isNotEmpty()) load() }
    if (lib.subscriptions.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(contentPadding)) {
            EmptyState(Icons.Rounded.Subscriptions, tr("কোনো সাবস্ক্রিপশন নেই", "No subscriptions yet"),
                tr("চ্যানেলের পাতায় 'সাবস্ক্রাইব' চাপুন — সব আপনার ফোনেই থাকে, কোনো অ্যাকাউন্ট লাগে না।", "Tap 'Subscribe' on a channel page — it stays on your phone, no account needed."))
            Button(onClick = { com.nexa.tube.ui.components.YouTubeImport.openSignIn() }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(tr("YouTube থেকে আনুন", "Import from YouTube"))
            }
        }
        return
    }
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(isRefreshing = refreshing, onRefresh = { load() }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = contentPadding) {
            item {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("দ্রুত যান", "Quick access"), style = MaterialTheme.typography.titleMedium, color = cs.onBackground, modifier = Modifier.weight(1f))
                    TextButton(onClick = { manage = !manage }) { Text(if (manage) tr("শেষ", "Done") else tr("সব", "All"), color = cs.primary) }
                }
            }
            if (manage) items(lib.subscriptions, key = { "sub" + it.id }) { c ->
                Row(Modifier.fillMaxWidth().clickable { Nav.go(Screen.Channel(c.id, c.name)) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(c.avatar, c.name, 46.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(c.name, style = MaterialTheme.typography.bodyLarge, color = cs.onBackground)
                        c.subscribers?.let { Text(num(it), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
                    }
                    FilledTonalButton(onClick = { NexaApp.library.toggleSubscription(c) }) { Text(tr("বাদ দিন", "Unsubscribe")) }
                }
            } else item {
                androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(lib.subscriptions, key = { "qa" + it.id }) { c ->
                        Column(Modifier.width(68.dp).clickable { Nav.go(Screen.Channel(c.id, c.name)) }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Avatar(c.avatar, c.name, 60.dp)
                            Text(c.name, style = MaterialTheme.typography.labelMedium, color = cs.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }
            }
            item { HorizontalDivider(Modifier.padding(vertical = 8.dp), color = cs.outlineVariant) }
            when {
                feed == null -> item { Loading() }
                feed!!.isEmpty() -> item { EmptyState(Icons.Rounded.VideoLibrary, tr("নতুন ভিডিও পাওয়া যায়নি", "No new videos")) }
                else -> {
                    items(feed!!.filter { it.id !in lib.hiddenIds }, key = { "sf" + it.id }) { v ->
                        VideoCard(v, onClick = { PlayerController.play(v); Nav.playerExpanded.value = true }, onMenu = { Nav.menuFor.value = v })
                    }
                    if (loadingMore || moreError != null || hasMore) item(key = "sfmore") {
                        FeedFooter(loadingMore, moreError) { moreError = null; loadMore() }
                    }
                }
            }
        }
    }
}

@Composable
fun ChannelScreen(id: String, name: String, contentPadding: PaddingValues) {
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<ChannelItem?>(null) }
    var videos by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var cont by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var shorts by remember { mutableStateOf(false) }
    val lib by NexaApp.library.state.collectAsState()
    val listState = rememberLazyListState()

    fun load() = scope.launch {
        loading = true; error = null
        runCatching { InnerTube.channel(id, shorts = shorts) }
            .onSuccess { (i, p) -> if (i != null && i.name.isNotEmpty()) info = i; videos = p.items; cont = p.continuation }
            .onFailure { error = com.nexa.tube.util.Net.message(it) }
        loading = false
    }
    LaunchedEffect(shorts) { load() }
    val nearEnd by remember { derivedStateOf { val li = listState.layoutInfo; li.totalItemsCount > 0 && (li.visibleItemsInfo.lastOrNull()?.index ?: 0) >= li.totalItemsCount - 3 } }
    LaunchedEffect(nearEnd) {
        val c = cont
        if (nearEnd && c != null && !loading) {
            loading = true
            runCatching { InnerTube.channel(id, c, shorts) }.onSuccess { (_, p) ->
                val ids = videos.map { it.id }.toSet(); videos = videos + p.items.filter { it.id !in ids }; cont = p.continuation
            }
            loading = false
        }
    }
    val ch = info ?: ChannelItem(id, name)
    Column(Modifier.fillMaxSize()) {
        TopBar(ch.name.ifEmpty { name }, contentPadding)
        LazyColumn(state = listState, contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
            item {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Thumb(ch.avatar, Modifier.size(64.dp), corner = 32.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(ch.name.ifEmpty { name }, style = MaterialTheme.typography.titleLarge)
                        ch.subscribers?.let { Text(num(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    if (!NexaApp.settings.value.kidsMode) {
                        val subbed = lib.subscriptions.any { it.id == id }
                        if (subbed) OutlinedButton(onClick = { NexaApp.library.toggleSubscription(ch) }) { Text(tr("সাবস্ক্রাইব করা", "Subscribed")) }
                        else Button(onClick = { NexaApp.library.toggleSubscription(ch.copy(name = ch.name.ifEmpty { name })) }) { Text(tr("সাবস্ক্রাইব", "Subscribe")) }
                    }
                }
            }
            item {
                Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(tr("ভিডিও", "Videos"), !shorts, { shorts = false })
                    Pill(tr("শর্টস", "Shorts"), shorts, { shorts = true })
                }
            }
            when {
                error != null && videos.isEmpty() -> item { ErrorBox(error!!) { load() } }
                else -> items(videos, key = { "ch" + it.id }) { v ->
                    if (shorts || v.isShort) VideoRow(v, onClick = { ShortsState.start(videos.filter { it.isShort }.ifEmpty { videos.map { x -> x.copy(isShort = true) } }, v.copy(isShort = true)); Nav.go(Screen.Shorts) }, onMenu = { Nav.menuFor.value = v })
                    else VideoCard(v, onClick = { PlayerController.play(v); Nav.playerExpanded.value = true }, onMenu = { Nav.menuFor.value = v })
                }
            }
            if (loading) item { Loading() }
        }
    }
}

@Composable
fun DownloadsScreen(contentPadding: PaddingValues) {
    val tasks by Downloads.tasks.collectAsState()
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        TopBar(tr("ডাউনলোড", "Downloads"), contentPadding)
        Text(tr("ভিডিও ফোনের গ্যালারিতে (Movies/NexaTube), অডিও Music/NexaTube ফোল্ডারে জমা হয়।", "Videos are saved to your Gallery (Movies/NexaTube), audio to Music/NexaTube."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 18.dp))
        if (tasks.isEmpty()) EmptyState(Icons.Rounded.Download, tr("কোনো ডাউনলোড নেই", "No downloads yet"), tr("যেকোনো ভিডিওর মেনু থেকে 'ডাউনলোড' চাপুন।", "Tap 'Download' in any video's menu."))
        LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = contentPadding.calculateBottomPadding())) {
            items(tasks, key = { it.key }) { t ->
                Row(Modifier.fillMaxWidth().clickable(enabled = t.state == DlState.DONE && t.uri != null) {
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(t.uri), if (t.audioOnly) (if (t.height == com.nexa.tube.download.Downloads.AUDIO_M4A) "audio/mp4" else "audio/mpeg") else "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                }.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Thumb(t.thumbnail, Modifier.width(110.dp).aspectRatio(16f / 9f), corner = 10.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(t.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        val kind = if (t.audioOnly) (if (t.height == com.nexa.tube.download.Downloads.AUDIO_M4A) "M4A" else "MP3") else num(t.height) + "p"
                        val st = com.nexa.tube.download.DownloadService.statusLine(t)
                        Text("$kind · $st", style = MaterialTheme.typography.bodySmall, color = if (t.state == DlState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                        if (t.state == DlState.RUNNING || t.state == DlState.PAUSED) LinearProgressIndicator(progress = { t.progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                        if (t.state == DlState.MUXING && !t.audioOnly) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                    when (t.state) {
                        DlState.RUNNING -> Row {
                            IconButton(onClick = { Downloads.pause(t.key) }) { Icon(Icons.Rounded.Pause, tr("থামান", "Pause")) }
                            IconButton(onClick = { Downloads.cancel(t.key) }) { Icon(Icons.Rounded.Close, tr("বাতিল", "Cancel")) }
                        }
                        DlState.PAUSED -> Row {
                            IconButton(onClick = { Downloads.resume(t.key) }) { Icon(Icons.Rounded.PlayArrow, tr("চালু করুন", "Resume")) }
                            IconButton(onClick = { Downloads.cancel(t.key) }) { Icon(Icons.Rounded.Close, tr("বাতিল", "Cancel")) }
                        }
                        DlState.QUEUED, DlState.MUXING -> IconButton(onClick = { Downloads.cancel(t.key) }) { Icon(Icons.Rounded.Close, tr("বাতিল", "Cancel")) }
                        DlState.FAILED, DlState.CANCELED -> IconButton(onClick = { Downloads.retry(t) }) { Icon(Icons.Rounded.Refresh, tr("আবার", "Retry")) }
                        DlState.DONE -> IconButton(onClick = { Downloads.remove(t.key) }) { Icon(Icons.Rounded.Close, tr("তালিকা থেকে সরান", "Remove from list")) }
                    }
                }
            }
        }
    }
}
