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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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

private fun playFrom(list: List<VideoItem>, i: Int, title: String? = null) {
    val allMusic = list.all { it.isMusic }
    PlayerController.playList(list, i, audio = if (allMusic) true else null, title = title)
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
 * 1.0.7: signed in, the card shows the account's own profile picture, name and @handle (like YouTube);
 * tapping the picture opens Sign out / Add account / Switch account.
 */
@Composable
fun YouTubeAccountCard(channels: Int) {
    val yt = com.nexa.tube.ui.components.YouTubeImport
    val ctx = LocalContext.current
    val g = com.nexa.tube.ui.theme.LocalGlass.current
    val cs = MaterialTheme.colorScheme
    val signedIn = yt.signedIn.value
    val accounts = YouTubeAccount.accounts.value
    val active = if (signedIn) accounts.firstOrNull { it.key == YouTubeAccount.activeKey.value } ?: accounts.firstOrNull() else null
    // Name/photo missing (profile showed only "Google"): fetch again now.
    LaunchedEffect(active?.key, active?.name, active?.photo) {
        if (active != null && (active.name == null || active.photo == null)) yt.refreshProfiles()
    }
    var confirmOut by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var switching by remember { mutableStateOf(false) }
    GlassCard(Modifier.padding(horizontal = 14.dp, vertical = 6.dp).fillMaxWidth().semantics { contentDescription = "YouTube account card" }, corner = 12.dp, padding = PaddingValues(0.dp)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (active != null) {
                    Box {
                        Box(Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape)
                            .clickable { menu = true }.semantics { contentDescription = "Account picture" }, contentAlignment = Alignment.Center) {
                            Avatar(active.photo, active.label, 48.dp)
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 260.dp)) {
                                Text(active.label, style = MaterialTheme.typography.titleSmall, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                active.handle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            }
                            HorizontalDivider(color = cs.outlineVariant)
                            DropdownMenuItem(text = { Text(tr("অ্যাকাউন্ট বদলান", "Switch account")) }, leadingIcon = { Icon(Icons.Rounded.SwitchAccount, null) },
                                onClick = { menu = false; switching = true })
                            DropdownMenuItem(text = { Text(tr("আরেকটি অ্যাকাউন্ট যোগ করুন", "Add another account")) }, leadingIcon = { Icon(Icons.Rounded.PersonAdd, null) },
                                onClick = { menu = false; yt.addAccount() })
                            DropdownMenuItem(text = { Text(tr("সাইন আউট", "Sign out")) }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Logout, null) },
                                onClick = { menu = false; confirmOut = true })
                        }
                    }
                } else {
                    Box(Modifier.size(44.dp).clip(androidx.compose.foundation.shape.CircleShape).background(cs.background), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.PersonOutline, null, tint = cs.onSurface)
                    }
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    if (active != null) {
                        Text(active.label, style = MaterialTheme.typography.titleMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = cs.onSurface,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        active.email?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        Text(listOfNotNull(active.handle, tr("${num(channels)}টি চ্যানেল", "$channels channels")).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(tr("YouTube অ্যাকাউন্ট · ছবিতে চাপ দিন: বদলান / যোগ করুন / সাইন আউট", "YouTube account · tap the picture: switch / add / sign out"),
                            style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 2)
                    } else {
                        Text(tr("YouTube অ্যাকাউন্ট", "YouTube account"), style = MaterialTheme.typography.titleMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = cs.onSurface)
                        Text(tr("Google দিয়ে একবার সাইন ইন করুন — এরপর এই অ্যাকাউন্ট NexaTube-এ নিজে থেকেই সাইন ইন থাকবে, অ্যাকাউন্ট বদলাতে পাসওয়ার্ড লাগবে না। সাবস্ক্রিপশন, YouTube ইতিহাস ও সুপারিশ চলে আসবে, আর কমেন্ট করতে পারবেন।",
                                "Sign in with Google once — after that this account stays signed in to NexaTube by itself, and switching accounts needs no password. Your subscriptions, YouTube history and recommendations come in, and you can comment."),
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            if (!signedIn) {
                GradientButton(tr("Google দিয়ে সাইন ইন", "Sign in with Google"), Modifier.fillMaxWidth(), icon = Icons.AutoMirrored.Rounded.Login) { yt.openSignIn() }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    GradientButton(tr("সাবস্ক্রিপশন আনুন", "Import subscriptions"), Modifier.weight(1f), icon = Icons.Rounded.Subscriptions) { yt.addMode.value = false; yt.open.value = true }
                    OutlinedButton(onClick = { confirmOut = true }, modifier = Modifier.weight(1f).height(40.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Text(tr("Google থেকে সাইন আউট", "Sign out of Google"), maxLines = 1, overflow = TextOverflow.Ellipsis, color = cs.onSurface)
                    }
                }
            }
        }
    }
    if (switching) AlertDialog(
        onDismissRequest = { switching = false },
        title = { Text(tr("অ্যাকাউন্ট বদলান", "Switch account")) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                accounts.forEach { a ->
                    val isActive = a.key == active?.key
                    Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).clickable {
                        switching = false
                        if (!isActive) { yt.switchTo(a.key); Nav.toast(tr("${a.label} অ্যাকাউন্টে বদলানো হয়েছে", "Switched to ${a.label}")) }
                    }.padding(vertical = 8.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(a.photo, a.label, 40.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(a.label, style = MaterialTheme.typography.bodyLarge, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            (a.email ?: a.handle)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                        if (isActive) Icon(Icons.Rounded.CheckCircle, tr("চালু", "Active"), tint = cs.primary)
                    }
                }
                Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).clickable { switching = false; yt.addAccount() }
                    .padding(vertical = 10.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.PersonAdd, null, tint = cs.primary) }
                    Text(tr("আরেকটি অ্যাকাউন্ট যোগ করুন", "Add another account"), style = MaterialTheme.typography.bodyLarge, color = cs.primary, modifier = Modifier.padding(horizontal = 12.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = { switching = false }) { Text(tr("বন্ধ", "Close")) } },
    )
    if (confirmOut) AlertDialog(
        onDismissRequest = { confirmOut = false },
        title = { Text(tr("Google থেকে সাইন আউট করবেন?", "Sign out of Google?")) },
        text = {
            Text(if (accounts.size > 1) tr("${active?.label ?: ""} এই ফোন থেকে সাইন আউট হবে; আপনার অন্য অ্যাকাউন্টটি চালু হবে। আনা চ্যানেলগুলো থেকে যাবে।",
                    "${active?.label ?: ""} is signed out of this phone; your other account becomes active. Imported channels stay.")
                else tr("এই ফোন থেকে YouTube সাইন-ইন মুছে যাবে। আনা চ্যানেলগুলো থেকে যাবে; হোম আবার সাধারণ ফিডে ফিরবে।", "The YouTube sign-in is removed from this phone. Imported channels stay; Home goes back to the normal feed."))
        },
        confirmButton = { TextButton(onClick = {
            confirmOut = false; yt.signOut(ctx)
            val now = YouTubeAccount.active
            Nav.toast(if (now != null) tr("সাইন আউট হয়েছে · এখন ${now.label}", "Signed out · now ${now.label}") else tr("সাইন আউট হয়েছে", "Signed out"))
        }) { Text(tr("সাইন আউট", "Sign out")) } },
        dismissButton = { TextButton(onClick = { confirmOut = false }) { Text(tr("বাতিল", "Cancel")) } },
    )
}

@Composable
fun LibraryScreen(contentPadding: PaddingValues) {
    val lib by NexaApp.library.state.collectAsState()
    val tasks by Downloads.tasks.collectAsState()
    var newName by remember { mutableStateOf<String?>(null) }
    val cs = MaterialTheme.colorScheme
    val dragState1 = rememberLazyListState()
    LazyColumn(Modifier.fillMaxSize().mouseDragScroll(dragState1), state = dragState1, contentPadding = contentPadding) {
        item {
            TabHeader(tr("লাইব্রেরি", "Library")) {
                IconButton(onClick = { SearchCache.music = false; Nav.go(Screen.Search) }) { Icon(Icons.Rounded.Search, tr("খুঁজুন", "Search"), tint = cs.onBackground) }
                IconButton(onClick = { Nav.go(Screen.Settings) }) { Icon(Icons.Rounded.Settings, tr("সেটিংস", "Settings"), tint = cs.onBackground) }
            }
        }
        // Prominent "Report a problem" at the very top of Library — never buried in Settings.
        item(key = "reportproblem") { ReportProblemCard() }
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
        item { SettingRow(Icons.Rounded.WatchLater, tr("পরে দেখুন", "Watch Later"), tr("${num(lib.watchLater.size)}টি ভিডিও", "${lib.watchLater.size} videos"), onClick = { Nav.go(Screen.WatchLater) }) }
        item { SettingRow(Icons.Rounded.Download, tr("ডাউনলোড", "Downloads"), tr("${num(tasks.count { it.state == DlState.DONE })}টি ফাইল", "${tasks.count { it.state == DlState.DONE }} files"), onClick = { Nav.go(Screen.Downloads) }) }
        if (!NexaApp.settings.value.kidsMode) item {
            SettingRow(Icons.Rounded.Subscriptions, tr("সাবস্ক্রিপশন", "Subscriptions"), tr("${num(lib.subscriptions.size)}টি চ্যানেল", "${lib.subscriptions.size} channels"), onClick = { Nav.go(Screen.Subscriptions) })
        }
        item { SmallHeading(tr("প্লেলিস্ট", "Playlists")) }
        items(lib.playlists, key = { "pl" + it.id }) { p ->
            Row(Modifier.fillMaxWidth().clickable { Nav.go(Screen.Playlist(p.id)) }
                .semantics { contentDescription = "Playlist ${p.name}" }
                .padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(112.dp).aspectRatio(16f / 9f)) {
                    Thumb(p.items.firstOrNull()?.thumbnail, Modifier.fillMaxSize(), corner = 12.dp)
                    Row(Modifier.align(Alignment.BottomEnd).padding(4.dp)
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                        .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.8f))
                        .padding(horizontal = 5.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.PlaylistPlay, null, Modifier.size(14.dp), tint = androidx.compose.ui.graphics.Color.White)
                        Spacer(Modifier.width(3.dp))
                        Text(num(p.items.size), color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.labelSmall)
                    }
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(p.name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onBackground, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(tr("প্লেলিস্ট · ${num(p.items.size)}টি ভিডিও", "Playlist · ${p.items.size} videos"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 3.dp))
                }
                IconButton(onClick = { if (p.items.isNotEmpty()) playFrom(p.items, 0, p.name) }) {
                    Icon(Icons.Rounded.PlayArrow, tr("সব চালান", "Play all"))
                }
            }
        }
        item { SettingRow(Icons.Rounded.Add, tr("নতুন প্লেলিস্ট", "New playlist"), onClick = { newName = "" }) }
        item { SmallHeading(tr("অ্যাপ আপডেট", "App update")) }
        item { Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) { com.nexa.tube.update.UpdateSettingsCard() } }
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
            val dragState2 = rememberLazyListState()
            LazyColumn(state = dragState2, modifier = Modifier.mouseDragScroll(dragState2), contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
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

    LazyColumn(modifier = Modifier.mouseDragScroll(listState), state = listState, contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
        when {
            hist == null && error == null -> items(4) { SkeletonVideoRow() }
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
        val dragState3 = rememberLazyListState()
        LazyColumn(state = dragState3, modifier = Modifier.mouseDragScroll(dragState3), contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
            items(list, key = { "fv" + it.id }) { v -> VideoRow(v, onClick = { playFrom(list, list.indexOf(v)) }, onMenu = { Nav.menuFor.value = v }, square = v.isMusic) }
        }
    }
}

/** 2.1.3: Watch Later list — play all, tap to play from there, ✕ removes. */
@Composable
fun WatchLaterScreen(contentPadding: PaddingValues) {
    val lib by NexaApp.library.state.collectAsState()
    val list = lib.watchLater
    var confirm by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopBar(tr("পরে দেখুন", "Watch Later"), contentPadding) {
            if (list.isNotEmpty()) {
                IconButton(onClick = { playFrom(list, 0, tr("পরে দেখুন", "Watch Later")) }) { Icon(Icons.Rounded.PlayArrow, tr("সব চালান", "Play all")) }
                IconButton(onClick = { confirm = true }) { Icon(Icons.Rounded.DeleteSweep, tr("সব মুছুন", "Clear all")) }
            }
        }
        if (list.isEmpty()) EmptyState(Icons.Rounded.WatchLater, tr("পরে দেখার তালিকা খালি", "Nothing saved for later"),
            tr("যেকোনো ভিডিওর ⋯ মেনু থেকে 'পরে দেখুন' চাপুন।", "Tap ⋯ on any video and choose 'Save to Watch Later'."))
        val dragState4 = rememberLazyListState()
        LazyColumn(state = dragState4, modifier = Modifier.mouseDragScroll(dragState4), contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
            items(list, key = { "wl" + it.id }) { v ->
                VideoRow(v, onClick = { playFrom(list, list.indexOf(v), tr("পরে দেখুন", "Watch Later")) },
                    onMenu = { Nav.menuFor.value = v }, square = v.isMusic,
                    trailing = { IconButton(onClick = { NexaApp.library.removeWatchLater(v.id) }) { Icon(Icons.Rounded.Close, tr("সরান", "Remove")) } })
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(tr("সব মুছে ফেলবেন?", "Clear Watch Later?")) },
        text = { Text(tr("পরে দেখার তালিকার সব ভিডিও সরিয়ে ফেলা হবে।", "Every video in Watch Later will be removed.")) },
        confirmButton = { TextButton(onClick = { NexaApp.library.clearWatchLater(); confirm = false }) { Text(tr("মুছুন", "Clear")) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(tr("বাতিল", "Cancel")) } },
    )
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
            if (p.items.isNotEmpty()) IconButton(onClick = { playFrom(p.items, 0, p.name) }) { Icon(Icons.Rounded.PlayArrow, tr("সব চালান", "Play all")) }
            if (p.items.isNotEmpty()) IconButton(onClick = { playFrom(p.items.shuffled(), 0, p.name) }) { Icon(Icons.Rounded.Shuffle, tr("এলোমেলো", "Shuffle")) }
            IconButton(onClick = { rename = p.name }) { Icon(Icons.Rounded.Edit, tr("নাম বদলান", "Rename")) }
            IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Rounded.Delete, tr("মুছুন", "Delete")) }
        }
        if (p.items.isEmpty()) EmptyState(Icons.Rounded.QueueMusic, tr("প্লেলিস্ট খালি", "This playlist is empty"), tr("ভিডিওর মেনু থেকে 'প্লেলিস্টে রাখুন' চাপুন।", "Use 'Save to playlist' from a video's menu."))
        val nowPlaying by PlayerController.now.collectAsState()
        val dragState5 = rememberLazyListState()
        LazyColumn(state = dragState5, modifier = Modifier.mouseDragScroll(dragState5), contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
            if (p.items.isNotEmpty()) item(key = "plhead") {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    p.items.firstOrNull()?.thumbnail?.let { Thumb(it, Modifier.fillMaxWidth().aspectRatio(16f / 9f), corner = 18.dp) }
                    Text(p.name, style = MaterialTheme.typography.titleLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 12.dp))
                    Text(tr("${num(p.items.size)}টি ভিডিও", "${p.items.size} videos") +
                        if (p.items.size > 1) tr(" · ↑ ↓ দিয়ে সাজান", " · use ↑ ↓ to arrange") else "",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp))
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GradientButton(tr("সব চালান", "Play all"), Modifier.weight(1f), icon = Icons.Rounded.PlayArrow) { playFrom(p.items, 0, p.name) }
                        ActionPill(Icons.Rounded.Shuffle, tr("এলোমেলো", "Shuffle")) { playFrom(p.items.shuffled(), 0, p.name) }
                    }
                }
            }
            itemsIndexed(p.items, key = { _, v -> "pl" + v.id }) { i, v ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(num(i + 1), style = MaterialTheme.typography.labelMedium,
                        color = if (nowPlaying?.item?.id == v.id) com.nexa.tube.ui.theme.YtRed else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(34.dp).padding(start = 12.dp))
                    Box(Modifier.weight(1f)) {
                        VideoRow(v, onClick = { playFrom(p.items, i, p.name) }, onMenu = null, square = v.isMusic,
                            highlight = nowPlaying?.item?.id == v.id)
                    }
                    // Arrange the playlist: move this video up / down (saved at once).
                    Column {
                        IconButton(onClick = { NexaApp.library.moveInPlaylist(p.id, i, i - 1) }, enabled = i > 0,
                            modifier = Modifier.size(40.dp).semantics { contentDescription = "Move up in playlist" }) {
                            Icon(Icons.Rounded.KeyboardArrowUp, tr("উপরে তুলুন", "Move up"))
                        }
                        IconButton(onClick = { NexaApp.library.moveInPlaylist(p.id, i, i + 1) }, enabled = i < p.items.lastIndex,
                            modifier = Modifier.size(40.dp).semantics { contentDescription = "Move down in playlist" }) {
                            Icon(Icons.Rounded.KeyboardArrowDown, tr("নিচে নামান", "Move down"))
                        }
                    }
                    IconButton(onClick = { NexaApp.library.removeFromPlaylist(p.id, v.id) }) { Icon(Icons.Rounded.RemoveCircleOutline, tr("সরান", "Remove")) }
                }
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
            com.nexa.tube.ui.components.GradientButton(tr("YouTube থেকে আনুন", "Import from YouTube"), Modifier.align(Alignment.CenterHorizontally)) {
                com.nexa.tube.ui.components.YouTubeImport.openSignIn()
            }
        }
        return
    }
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(isRefreshing = refreshing, onRefresh = { load() }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().mouseDragScroll(listState), state = listState, contentPadding = contentPadding) {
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
                feed == null -> items(3) { SkeletonVideoCard() }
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
private fun ChannelTab(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(modifier.heightIn(min = 48.dp).clickable(onClick = onClick).semantics { contentDescription = "Channel tab $label" }.padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = if (selected) cs.onBackground else cs.onSurfaceVariant, maxLines = 1,
            modifier = Modifier.padding(top = 14.dp, bottom = 12.dp))
        Box(Modifier.width(tabLineWidth(label)).height(2.dp).background(if (selected) cs.onBackground else androidx.compose.ui.graphics.Color.Transparent))
    }
}

/** Width of the underline under a tab label (roughly the text width). */
private fun tabLineWidth(label: String) = (label.length * 8 + 8).coerceIn(32, 120).dp

/**
 * 1.0.11: YouTube-style channel page — banner, avatar, name, "@handle · subscribers · videos", Subscribe,
 * then the tab row Videos / Shorts / Playlists.
 */
@Composable
fun ChannelScreen(id: String, name: String, contentPadding: PaddingValues) {
    val scope = rememberCoroutineScope()
    // Keyed by channel id: opening another channel from here must not keep
    // showing the previous channel's Videos / Shorts / Playlists.
    var info by remember(id) { mutableStateOf<ChannelItem?>(null) }
    var header by remember(id) { mutableStateOf(InnerTube.channelHeaders[id]) }
    var tab by remember(id) { mutableIntStateOf(0) }            // 0 Videos, 1 Shorts, 2 Playlists
    val videos = remember(id) { mutableStateListOf<List<VideoItem>>(emptyList(), emptyList()) }
    val conts = remember(id) { mutableStateListOf<String?>(null, null, null) }
    val loaded = remember(id) { mutableStateListOf(false, false, false) }
    var playlists by remember(id) { mutableStateOf<List<com.nexa.tube.data.PlaylistItem>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    val lib by NexaApp.library.state.collectAsState()
    val listState = rememberLazyListState()

    fun load(t: Int) = scope.launch {
        loading = true; error = null
        if (t == 2) runCatching { InnerTube.channelPlaylists(id) }
            .onSuccess { p -> playlists = p.items; conts[2] = p.continuation; loaded[2] = true }
            .onFailure { error = com.nexa.tube.util.Net.message(it) }
        else runCatching { InnerTube.channel(id, shorts = t == 1) }
            .onSuccess { (i, p) ->
                if (i != null && i.name.isNotEmpty()) info = i
                InnerTube.channelHeaders[id]?.let { header = it }
                videos[t] = p.items; conts[t] = p.continuation; loaded[t] = true
            }
            .onFailure { error = com.nexa.tube.util.Net.message(it) }
        loading = false
    }
    LaunchedEffect(tab) { if (!loaded[tab]) load(tab) }
    val nearEnd by remember { derivedStateOf { val li = listState.layoutInfo; li.totalItemsCount > 0 && (li.visibleItemsInfo.lastOrNull()?.index ?: 0) >= li.totalItemsCount - 3 } }
    LaunchedEffect(nearEnd, tab) {
        val t = tab
        val c = conts[t]
        if (nearEnd && c != null && !loading) {
            loading = true
            if (t == 2) runCatching { InnerTube.channelPlaylists(id, c) }.onSuccess { p ->
                val ids = playlists.map { it.id }.toSet(); playlists = playlists + p.items.filter { it.id !in ids }; conts[2] = p.continuation
            }.onFailure { conts[2] = null }
            else runCatching { InnerTube.channel(id, c, t == 1) }.onSuccess { (_, p) ->
                val ids = videos[t].map { it.id }.toSet(); videos[t] = videos[t] + p.items.filter { it.id !in ids }; conts[t] = p.continuation
            }.onFailure { conts[t] = null }
            loading = false
        }
    }
    val ch = info ?: ChannelItem(id, name)
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize()) {
        TopBar(ch.name.ifEmpty { name }, contentPadding)
        LazyColumn(modifier = Modifier.mouseDragScroll(listState), state = listState, contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
            header?.banner?.let { b ->
                item("banner") { Thumb(b, Modifier.padding(horizontal = 16.dp).fillMaxWidth().aspectRatio(6.2f), corner = 12.dp) }
            }
            item("head") {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (ch.avatar != null) Thumb(ch.avatar, Modifier.size(72.dp), corner = 36.dp) else SkeletonBox(Modifier.size(72.dp), 36.dp)
                        Column(Modifier.weight(1f).padding(start = 16.dp)) {
                            Text(ch.name.ifEmpty { name }, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                                color = cs.onBackground, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            header?.handle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = cs.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            val meta = listOfNotNull(ch.subscribers?.let { num(it) }, header?.videos?.let { num(it) }).joinToString(" · ")
                            if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (!NexaApp.settings.value.kidsMode) {
                        Spacer(Modifier.height(14.dp))
                        val subbed = lib.subscriptions.any { it.id == id }
                        if (subbed) Box(Modifier.fillMaxWidth().height(36.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp)).background(cs.surfaceVariant)
                            .clickable { NexaApp.library.toggleSubscription(ch) }, contentAlignment = Alignment.Center) {
                            Text(tr("সাবস্ক্রাইব করা", "Subscribed"), style = MaterialTheme.typography.labelLarge, color = cs.onSurface)
                        }
                        else GradientButton(tr("সাবস্ক্রাইব", "Subscribe"), Modifier.fillMaxWidth()) { NexaApp.library.toggleSubscription(ch.copy(name = ch.name.ifEmpty { name })) }
                    }
                }
            }
            item("tabs") {
                Column {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        ChannelTab(tr("ভিডিও", "Videos"), tab == 0) { tab = 0 }
                        ChannelTab(tr("শর্টস", "Shorts"), tab == 1) { tab = 1 }
                        ChannelTab(tr("প্লেলিস্ট", "Playlists"), tab == 2) { tab = 2 }
                    }
                    HorizontalDivider(thickness = 1.dp, color = cs.outlineVariant)
                    Spacer(Modifier.height(8.dp))
                }
            }
            val t = tab
            when {
                error != null && !loaded[t] -> item("err") { ErrorBox(error!!) { load(t) } }
                t == 0 -> items(videos[0], key = { "chv" + it.id }) { v ->
                    VideoCard(v, onClick = { PlayerController.play(v); Nav.playerExpanded.value = true }, onMenu = { Nav.menuFor.value = v })
                }
                t == 1 -> {
                    val list = videos[1]
                    items(list.chunked(3), key = { "chs" + it.first().id }) { row ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            row.forEach { v ->
                                ShortCard(v, onClick = { ShortsState.start(list.map { x -> x.copy(isShort = true) }, v.copy(isShort = true)); Nav.go(Screen.Shorts) }, modifier = Modifier.weight(1f))
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                else -> {
                    if (loaded[2] && playlists.isEmpty()) item("nopl") { EmptyState(Icons.Rounded.PlaylistPlay, tr("কোনো প্লেলিস্ট নেই", "No playlists")) }
                    items(playlists, key = { "chp" + it.id }) { p -> ChannelPlaylistRow(p) }
                }
            }
            if (loading) {
                if (t == 1) item("sks") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        repeat(3) { SkeletonBox(Modifier.weight(1f).aspectRatio(9f / 16f), 8.dp) }
                    }
                } else if (t == 2) items(3, key = { "skp$it" }) { SkeletonVideoRow() }
                else items(2, key = { "skv$it" }) { SkeletonVideoCard() }
            }
        }
    }
}

@Composable
private fun ChannelPlaylistRow(p: com.nexa.tube.data.PlaylistItem) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable { Nav.go(Screen.YtPlaylist(p.id, p.title)) }.semantics { contentDescription = "Channel playlist ${p.title}" }
        .padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.width(160.dp).aspectRatio(16f / 9f)) {
            Thumb(p.thumbnail, Modifier.fillMaxSize(), corner = 8.dp)
            p.videoCount?.let { c ->
                Row(Modifier.align(Alignment.BottomEnd).padding(4.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.8f)).padding(horizontal = 4.dp, vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.PlaylistPlay, null, Modifier.size(14.dp), tint = androidx.compose.ui.graphics.Color.White)
                    Spacer(Modifier.width(2.dp))
                    Text(num(c.substringBefore(' ')), color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, top = 2.dp)) {
            Text(p.title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = cs.onBackground, maxLines = 2, overflow = TextOverflow.Ellipsis)
            p.videoCount?.let { Text(num(it), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, modifier = Modifier.padding(top = 4.dp)) }
        }
    }
}

/** 1.0.11: a YouTube playlist (opened from a channel's Playlists tab): Play all, or tap a video to play from there. */
@Composable
fun YtPlaylistScreen(id: String, title: String, contentPadding: PaddingValues) {
    val scope = rememberCoroutineScope()
    var videos by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var cont by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loaded by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    fun load() = scope.launch {
        loading = true; error = null
        runCatching { InnerTube.playlist(id) }
            .onSuccess { p -> videos = p.items; cont = p.continuation; loaded = true; com.nexa.tube.ui.screens.glog("ytPlaylist id=$id videos=${p.items.size} more=${p.continuation != null}") }
            .onFailure { error = com.nexa.tube.util.Net.message(it) }
        loading = false
    }
    LaunchedEffect(id) { load() }
    val nearEnd by remember { derivedStateOf { val li = listState.layoutInfo; li.totalItemsCount > 0 && (li.visibleItemsInfo.lastOrNull()?.index ?: 0) >= li.totalItemsCount - 3 } }
    LaunchedEffect(nearEnd) {
        val c = cont
        if (nearEnd && c != null && !loading) {
            loading = true
            runCatching { InnerTube.playlist(id, c) }.onSuccess { p ->
                val ids = videos.map { it.id }.toSet(); videos = videos + p.items.filter { it.id !in ids }; cont = p.continuation
            }.onFailure { cont = null }
            loading = false
        }
    }
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize()) {
        TopBar(title, contentPadding)
        LazyColumn(modifier = Modifier.mouseDragScroll(listState), state = listState, contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
            item("head") {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    val first = videos.firstOrNull()
                    if (first != null) Thumb(first.thumbnail, Modifier.fillMaxWidth().aspectRatio(16f / 9f), corner = 12.dp)
                    else SkeletonBox(Modifier.fillMaxWidth().aspectRatio(16f / 9f), 12.dp)
                    Text(title, style = MaterialTheme.typography.titleLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = cs.onBackground,
                        maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp))
                    if (loaded) Text(tr("${num(videos.size)}${if (cont != null) "+" else ""}টি ভিডিও", "${videos.size}${if (cont != null) "+" else ""} videos"),
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GradientButton(tr("সব চালান", "Play all"), Modifier.weight(1f).semantics { contentDescription = "Play all" }, icon = Icons.Rounded.PlayArrow) {
                            if (videos.isNotEmpty()) playFrom(videos, 0, title)
                        }
                        ActionPill(Icons.Rounded.Shuffle, tr("এলোমেলো", "Shuffle")) {
                            if (videos.isNotEmpty()) playFrom(videos.shuffled(), 0, title)
                        }
                    }
                }
            }
            if (error != null && videos.isEmpty()) item("err") { ErrorBox(error!!) { load() } }
            itemsIndexed(videos, key = { _, v -> "ytp" + v.id }) { i, v ->
                val nowPlaying by PlayerController.now.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(num(i + 1), style = MaterialTheme.typography.labelMedium,
                        color = if (nowPlaying?.item?.id == v.id) com.nexa.tube.ui.theme.YtRed else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(34.dp).padding(start = 12.dp))
                    Box(Modifier.weight(1f)) {
                        VideoRow(v, onClick = { playFrom(videos, i, title) }, onMenu = { Nav.menuFor.value = v },
                            highlight = nowPlaying?.item?.id == v.id)
                    }
                }
            }
            if (loading) items(4, key = { "skr$it" }) { SkeletonVideoRow() }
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
        val dragState6 = rememberLazyListState()
        LazyColumn(state = dragState6, modifier = Modifier.mouseDragScroll(dragState6), contentPadding = PaddingValues(top = 8.dp, bottom = contentPadding.calculateBottomPadding())) {
            items(tasks, key = { it.key }) { t ->
                Row(Modifier.fillMaxWidth().clickable(enabled = t.state == DlState.DONE && t.uri != null) {
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(t.uri), if (t.audioOnly) (if (t.height == com.nexa.tube.download.Downloads.AUDIO_M4A) "audio/mp4" else "audio/mpeg") else (runCatching { ctx.contentResolver.getType(Uri.parse(t.uri)) }.getOrNull() ?: if (t.uri!!.endsWith(".webm")) "video/webm" else "video/mp4")).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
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
