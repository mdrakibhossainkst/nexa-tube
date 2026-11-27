package com.nexa.tube.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nexa.tube.NexaApp
import com.nexa.tube.data.VideoItem
import com.nexa.tube.player.PlayerController
import com.nexa.tube.ui.Nav
import com.nexa.tube.ui.Screen
import com.nexa.tube.ui.components.*
import com.nexa.tube.util.tr
import kotlinx.coroutines.launch

/** Simple cache so going back to Home does not reload everything. */
object HomeCache {
    var feed: List<VideoItem>? = null
    var subs: List<VideoItem>? = null
    var tab by mutableIntStateOf(0)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(contentPadding: PaddingValues) {
    val scope = rememberCoroutineScope()
    var feed by remember { mutableStateOf(HomeCache.feed) }
    var subsFeed by remember { mutableStateOf(HomeCache.subs) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val lib by NexaApp.library.state.collectAsState()
    val settings by NexaApp.settings.state.collectAsState()
    val state = rememberLazyListState()

    fun load() {
        scope.launch {
            refreshing = true; error = null
            try {
                if (HomeCache.tab == 0) { feed = NexaApp.recommender.homeFeed(); HomeCache.feed = feed }
                else { subsFeed = NexaApp.recommender.subscriptionFeed(); HomeCache.subs = subsFeed }
            } catch (e: Exception) { error = e.message ?: "Error" }
            refreshing = false
        }
    }
    LaunchedEffect(HomeCache.tab) { if ((HomeCache.tab == 0 && feed == null) || (HomeCache.tab == 1 && subsFeed == null)) load() }

    PullToRefreshBox(isRefreshing = refreshing, onRefresh = { load() }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(state = state, contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
            item {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(tr("আপনার জন্য", "For you"), HomeCache.tab == 0, { HomeCache.tab = 0 }, Icons.Rounded.AutoAwesome)
                    if (!settings.kidsMode) Pill(tr("সাবস্ক্রিপশন", "Subscriptions"), HomeCache.tab == 1, { HomeCache.tab = 1 }, Icons.Rounded.Subscriptions)
                }
            }
            if (settings.kidsMode) item {
                GlassCard(Modifier.padding(horizontal = 14.dp, vertical = 6.dp).fillMaxWidth()) {
                    Text(tr("কিডস মোড চালু আছে", "Kids mode is on"), style = MaterialTheme.typography.titleSmall)
                    val used = (NexaApp.settings.kidsUsedTodayMs() / 60000).toInt()
                    Text(tr("আজ দেখা হয়েছে ${com.nexa.tube.util.num(used)} / ${com.nexa.tube.util.num(settings.kidsLimitMin)} মিনিট", "Watched today: $used / ${settings.kidsLimitMin} min"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (HomeCache.tab == 0 && lib.history.isNotEmpty() && !settings.kidsMode) {
                item { SectionTitle(tr("আবার দেখুন", "Continue watching")) }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(lib.history.filter { !it.item.isMusic }.take(12), key = { it.item.id }) { h ->
                            Column(Modifier.width(220.dp)) {
                                VideoCardMini(h.item, if (h.item.durationSec > 0) h.positionMs / (h.item.durationSec * 1000f) else 0f) { PlayerController.play(h.item); Nav.playerExpanded.value = true }
                            }
                        }
                    }
                }
                item { SectionTitle(tr("আপনার জন্য বাছাই", "Picked for you")) }
            }
            val list = if (HomeCache.tab == 0) feed else subsFeed
            when {
                list == null && error == null -> item { Loading() }
                error != null && list.isNullOrEmpty() -> item { ErrorBox(error!!) { load() } }
                HomeCache.tab == 1 && lib.subscriptions.isEmpty() -> item {
                    EmptyState(Icons.Rounded.Subscriptions, tr("কোনো সাবস্ক্রিপশন নেই", "No subscriptions yet"),
                        tr("চ্যানেলের পাতায় 'সাবস্ক্রাইব' চাপুন — সব আপনার ফোনেই থাকে, কোনো অ্যাকাউন্ট লাগে না।", "Tap 'Subscribe' on a channel page — it stays on your phone, no account needed."))
                }
                list.isNullOrEmpty() -> item { EmptyState(Icons.Rounded.VideoLibrary, tr("কিছু পাওয়া যায়নি", "Nothing here yet")) }
                else -> items(list.filter { it.id !in lib.hiddenIds }, key = { "h" + it.id }) { v ->
                    VideoCard(v, onClick = { PlayerController.play(v); Nav.playerExpanded.value = true }, onMenu = { Nav.menuFor.value = v })
                }
            }
        }
    }
}

@Composable
fun VideoCardMini(v: VideoItem, progress: Float, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Box {
            Thumb(v.thumbnail, Modifier.fillMaxWidth().aspectRatio(16f / 9f), corner = 14.dp)
            if (progress > 0.01f) LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp).height(3.dp),
            )
        }
        Text(v.title, maxLines = 2, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp), overflow = TextOverflow.Ellipsis)
    }
}
