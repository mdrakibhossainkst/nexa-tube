package com.nexa.tube.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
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
import com.nexa.tube.data.VideoItem
import com.nexa.tube.download.DlState
import com.nexa.tube.download.Downloads
import com.nexa.tube.player.PlayerController
import com.nexa.tube.ui.Nav
import com.nexa.tube.ui.Screen
import com.nexa.tube.ui.components.*
import com.nexa.tube.util.num
import com.nexa.tube.util.tr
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

@Composable
fun LibraryScreen(contentPadding: PaddingValues) {
    val lib by NexaApp.library.state.collectAsState()
    val tasks by Downloads.tasks.collectAsState()
    var newName by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item { Text(tr("লাইব্রেরি", "Library"), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)) }
        item {
            SettingsGroup(tr("আপনার জিনিস (শুধু এই ফোনে)", "Your stuff (on this phone only)")) {
                SettingRow(Icons.Rounded.History, tr("দেখার ইতিহাস", "History"), num(lib.history.size), onClick = { Nav.go(Screen.History) })
                SettingRow(Icons.Rounded.Favorite, tr("প্রিয়", "Favourites"), num(lib.favorites.size), onClick = { Nav.go(Screen.Favorites) })
                if (!NexaApp.settings.value.kidsMode) SettingRow(Icons.Rounded.Subscriptions, tr("সাবস্ক্রিপশন", "Subscriptions"), num(lib.subscriptions.size), onClick = { Nav.go(Screen.Subscriptions) })
                SettingRow(Icons.Rounded.Download, tr("ডাউনলোড", "Downloads"), num(tasks.count { it.state == DlState.DONE }), onClick = { Nav.go(Screen.Downloads) })
            }
        }
        item {
            SettingsGroup(tr("প্লেলিস্ট", "Playlists")) {
                lib.playlists.forEach { p ->
                    SettingRow(Icons.Rounded.QueueMusic, p.name, tr("${num(p.items.size)}টি ভিডিও", "${p.items.size} videos"), onClick = { Nav.go(Screen.Playlist(p.id)) })
                }
                SettingRow(Icons.Rounded.Add, tr("নতুন প্লেলিস্ট", "New playlist"), onClick = { newName = "" })
            }
        }
        item {
            SettingsGroup(tr("অ্যাপ", "App")) {
                SettingRow(Icons.Rounded.Settings, tr("সেটিংস", "Settings"), onClick = { Nav.go(Screen.Settings) })
                SettingRow(Icons.Rounded.Equalizer, tr("ইকুয়ালাইজার", "Equalizer"), onClick = { Nav.go(Screen.Equalizer) })
                SettingRow(Icons.Rounded.Info, tr("অ্যাপ সম্পর্কে", "About"), onClick = { Nav.go(Screen.About) })
            }
        }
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

@Composable
fun HistoryScreen(contentPadding: PaddingValues) {
    val lib by NexaApp.library.state.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopBar(tr("দেখার ইতিহাস", "History"), contentPadding) {
            if (lib.history.isNotEmpty()) IconButton(onClick = { confirm = true }) { Icon(Icons.Rounded.DeleteSweep, tr("সব মুছুন", "Clear all")) }
        }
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
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(tr("সব ইতিহাস মুছবেন?", "Clear all history?")) },
        confirmButton = { TextButton(onClick = { NexaApp.library.clearHistory(); confirm = false }) { Text(tr("মুছুন", "Clear")) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(tr("বাতিল", "Cancel")) } },
    )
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

@Composable
fun SubscriptionsScreen(contentPadding: PaddingValues) {
    val lib by NexaApp.library.state.collectAsState()
    Column(Modifier.fillMaxSize()) {
        TopBar(tr("সাবস্ক্রিপশন", "Subscriptions"), contentPadding)
        if (lib.subscriptions.isEmpty()) EmptyState(Icons.Rounded.Subscriptions, tr("কোনো সাবস্ক্রিপশন নেই", "No subscriptions yet"))
        LazyColumn(contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
            items(lib.subscriptions, key = { "sub" + it.id }) { c ->
                Row(Modifier.fillMaxWidth().clickable { Nav.go(Screen.Channel(c.id, c.name)) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Thumb(c.avatar, Modifier.size(46.dp), corner = 23.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(c.name, style = MaterialTheme.typography.bodyLarge)
                        c.subscribers?.let { Text(num(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    TextButton(onClick = { NexaApp.library.toggleSubscription(c) }) { Text(tr("বাদ দিন", "Unsubscribe")) }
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
            .onFailure { error = it.message ?: "Error" }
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
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(t.uri), if (t.audioOnly) "audio/mp4" else "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                }.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Thumb(t.thumbnail, Modifier.width(110.dp).aspectRatio(16f / 9f), corner = 10.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(t.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        val kind = if (t.audioOnly) tr("অডিও", "Audio") else num(t.height) + "p"
                        val st = when (t.state) {
                            DlState.QUEUED -> tr("অপেক্ষায়", "Waiting")
                            DlState.RUNNING -> num((t.progress * 100).toInt()) + "%" + if (t.total > 0) " · " + num("%.1f".format(t.total / 1048576.0)) + " MB" else ""
                            DlState.MUXING -> tr("জোড়া লাগানো হচ্ছে…", "Merging…")
                            DlState.DONE -> tr("সম্পন্ন — গ্যালারিতে আছে", "Done — in your Gallery")
                            DlState.FAILED -> tr("ব্যর্থ", "Failed") + (t.error?.let { ": $it" } ?: "")
                            DlState.CANCELED -> tr("বাতিল", "Cancelled")
                        }
                        Text("$kind · $st", style = MaterialTheme.typography.bodySmall, color = if (t.state == DlState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                        if (t.state == DlState.RUNNING) LinearProgressIndicator(progress = { t.progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                        if (t.state == DlState.MUXING) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                    when (t.state) {
                        DlState.RUNNING, DlState.QUEUED, DlState.MUXING -> IconButton(onClick = { Downloads.cancel(t.key) }) { Icon(Icons.Rounded.Close, tr("বাতিল", "Cancel")) }
                        DlState.FAILED, DlState.CANCELED -> IconButton(onClick = { Downloads.retry(t) }) { Icon(Icons.Rounded.Refresh, tr("আবার", "Retry")) }
                        DlState.DONE -> IconButton(onClick = { Downloads.remove(t.key) }) { Icon(Icons.Rounded.Close, tr("তালিকা থেকে সরান", "Remove from list")) }
                    }
                }
            }
        }
    }
}
