package com.nexa.tube.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexa.tube.NexaApp
import androidx.compose.ui.graphics.Color
import com.nexa.tube.data.InnerTube
import com.nexa.tube.data.VideoItem
import com.nexa.tube.player.PlayerController
import com.nexa.tube.ui.Nav
import com.nexa.tube.ui.components.*
import com.nexa.tube.util.num
import com.nexa.tube.util.tr
import kotlinx.coroutines.launch

/** Simple cache so going back to Home does not reload everything. */
object HomeCache {
    var feed: List<VideoItem>? = null
    var subs: List<VideoItem>? = null
    val topicFeeds = HashMap<String, List<VideoItem>>()
    var topic by mutableStateOf<String?>(null)
}

/** Topic chips in the Liquid Glass top bar on Home. Label (bn, en) + English search query. */
val homeTopics = listOf(
    Triple("মিউজিক", "Music", "music"),
    Triple("গেমিং", "Gaming", "gaming"),
    Triple("খবর", "News", "news today"),
    Triple("লাইভ", "Live", "live now"),
    Triple("রান্না", "Cooking", "cooking recipe"),
    Triple("খেলা", "Sports", "sports highlights"),
    Triple("কমেডি", "Comedy", "comedy"),
    Triple("শিক্ষা", "Learning", "learn tutorial"),
    Triple("প্রযুক্তি", "Tech", "tech review"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(contentPadding: PaddingValues) {
    val scope = rememberCoroutineScope()
    var feed by remember { mutableStateOf(HomeCache.feed) }
    var topicFeed by remember { mutableStateOf(HomeCache.topic?.let { HomeCache.topicFeeds[it] }) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val lib by NexaApp.library.state.collectAsState()
    val settings by NexaApp.settings.state.collectAsState()
    val state = rememberLazyListState()
    val topic = HomeCache.topic

    fun load(force: Boolean = false) {
        scope.launch {
            refreshing = true; error = null
            try {
                val t = HomeCache.topic
                if (t == null) { feed = NexaApp.recommender.homeFeed(); HomeCache.feed = feed }
                else {
                    if (force || HomeCache.topicFeeds[t] == null) HomeCache.topicFeeds[t] = InnerTube.search(t).items.filter { !it.isShort && it.id !in lib.hiddenIds }
                    topicFeed = HomeCache.topicFeeds[t]
                }
            } catch (e: Exception) { error = com.nexa.tube.util.Net.message(e) }
            refreshing = false
        }
    }
    LaunchedEffect(topic) {
        if (topic == null) { if (feed == null) load() } else { topicFeed = HomeCache.topicFeeds[topic]; if (topicFeed == null) load() }
    }

    PullToRefreshBox(isRefreshing = refreshing, onRefresh = { load(force = true) }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(state = state, contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
            // (Channel-circles row removed by the owner's order for 1.0.1; topic chips live in the glass top bar.)
            item { Spacer(Modifier.height(8.dp)) }
            if (settings.kidsMode) item {
                GlassCard(Modifier.padding(horizontal = 14.dp, vertical = 8.dp).fillMaxWidth()) {
                    Text(tr("কিডস মোড চালু আছে", "Kids mode is on"), style = MaterialTheme.typography.titleSmall)
                    val used = (NexaApp.settings.kidsUsedTodayMs() / 60000).toInt()
                    Text(tr("আজ দেখা হয়েছে ${num(used)} / ${num(settings.kidsLimitMin)} মিনিট", "Watched today: $used / ${settings.kidsLimitMin} min"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val list = (if (topic == null) feed else topicFeed)?.filter { it.id !in lib.hiddenIds }
            val play: (VideoItem) -> Unit = { v -> PlayerController.play(v); Nav.playerExpanded.value = true }
            when {
                list == null && error == null -> item { Loading() }
                error != null && list.isNullOrEmpty() -> item { ErrorBox(error!!) { load(force = true) } }
                list.isNullOrEmpty() -> item { EmptyState(Icons.Rounded.VideoLibrary, tr("কিছু পাওয়া যায়নি", "Nothing here yet")) }
                else -> {
                    val all = list.orEmpty()
                    val first = all.first()
                    item(key = "h" + first.id, contentType = "video") { VideoCard(first, onClick = { play(first) }, onMenu = { Nav.menuFor.value = first }) }
                    // ("Continue watching" row removed by the owner's order — history lives in Library › History.)
                    items(all.drop(1), key = { "h" + it.id }, contentType = { "video" }) { v ->
                        VideoCard(v, onClick = { play(v) }, onMenu = { Nav.menuFor.value = v })
                    }
                }
            }
        }
    }
}

@Composable
fun VideoCardMini(v: VideoItem, progress: Float, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Box {
            Thumb(v.thumbnail, Modifier.fillMaxWidth().aspectRatio(16f / 9f), corner = 12.dp)
            v.durationText?.let { com.nexa.tube.ui.components.Badge(num(it), Modifier.align(Alignment.BottomEnd).padding(6.dp)) }
            if (progress > 0.01f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 6.dp).height(3.dp)
                .background(cs.outline)) {
                Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(com.nexa.tube.ui.theme.NexaRed))
            }
        }
        Text(v.title, maxLines = 2, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
            color = cs.onBackground, modifier = Modifier.padding(top = 8.dp), overflow = TextOverflow.Ellipsis)
        if (v.channel.isNotBlank()) Text(v.channel, maxLines = 1, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, overflow = TextOverflow.Ellipsis)
    }
}
