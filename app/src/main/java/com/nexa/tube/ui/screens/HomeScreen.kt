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
import com.nexa.tube.data.SearchChain
import com.nexa.tube.data.VideoItem
import com.nexa.tube.player.PlayerController
import com.nexa.tube.ui.Nav
import com.nexa.tube.ui.components.*
import com.nexa.tube.util.num
import com.nexa.tube.util.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Simple cache so going back to Home does not reload everything. */
object HomeCache {
    var feed: List<VideoItem>? = null
    var subs: List<VideoItem>? = null
    val topicFeeds = HashMap<String, List<VideoItem>>()
    /** 1.0.5: endless paging of each topic chip (search continuations). */
    val topicChains = HashMap<String, SearchChain>()
    var topic by mutableStateOf<String?>(null)
    /** 1.0.5: whether [feed] was loaded with the YouTube account on (a sign-in / toggle change reloads Home). */
    var feedAccountKey: String? = null
    /** 1.0.5: [feed] came from the signed-in YouTube account. */
    var feedFromAccount = false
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
    var activeLoads by remember { mutableIntStateOf(0) }
    val refreshing = activeLoads > 0
    // 1.0.5 infinite scroll
    var loadingMore by remember { mutableStateOf(false) }
    var moreError by remember { mutableStateOf<String?>(null) }
    var generation by remember { mutableIntStateOf(0) }
    var fromAccount by remember { mutableStateOf(HomeCache.feedFromAccount) }
    val lib by NexaApp.library.state.collectAsState()
    val settings by NexaApp.settings.state.collectAsState()
    val signedIn = YouTubeImport.signedIn.value
    val session = YouTubeImport.session.intValue
    val accountKey = if (signedIn && settings.useYouTubeAccount && !settings.kidsMode) "on:$session" else "off"
    val state = rememberLazyListState()
    val topic = HomeCache.topic

    fun load(force: Boolean = false) {
        generation++
        loadingMore = false; moreError = null
        val t = HomeCache.topic
        val key = accountKey
        scope.launch {
            activeLoads++; error = null
            try {
                if (t == null) {
                    val f = NexaApp.recommender.homeFeed()
                    HomeCache.feed = f; HomeCache.feedAccountKey = key; HomeCache.feedFromAccount = NexaApp.recommender.homeFromAccount
                    feed = f; fromAccount = HomeCache.feedFromAccount
                } else {
                    if (force || HomeCache.topicFeeds[t] == null) {
                        val chain = SearchChain.forTopic(t)
                        HomeCache.topicChains[t] = chain
                        HomeCache.topicFeeds[t] = chain.next().filter { !it.isShort && it.id !in NexaApp.library.state.value.hiddenIds }.distinctBy { it.id }
                    }
                    if (HomeCache.topic == t) topicFeed = HomeCache.topicFeeds[t]
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (HomeCache.topic == t) error = com.nexa.tube.util.Net.message(e)
            } finally {
                activeLoads = (activeLoads - 1).coerceAtLeast(0)
            }
        }
    }

    /** Appends the next page (never runs out). Duplicates are dropped by video id. */
    fun loadMore() {
        if (loadingMore || activeLoads > 0) return
        val t = HomeCache.topic
        val current = (if (t == null) feed else topicFeed) ?: return
        if (current.isEmpty()) return
        val gen = generation
        loadingMore = true; moreError = null
        scope.launch {
            try {
                val seen = current.map { it.id }.toHashSet()
                val hidden = NexaApp.library.state.value.hiddenIds
                val more = if (t == null) NexaApp.recommender.homeMore(current)
                else HomeCache.topicChains.getOrPut(t) { SearchChain.forTopic(t) }.nextFresh(seen, { !it.isShort && it.id !in hidden })
                if (gen != generation || HomeCache.topic != t) return@launch
                val fresh = more.filter { !it.isShort && it.id !in seen && it.id !in hidden }.distinctBy { it.id }
                if (fresh.isEmpty()) {
                    moreError = tr("এই মুহূর্তে আর নতুন ভিডিও পাওয়া যায়নি", "No more new videos right now")
                } else if (t == null) {
                    val n = current + fresh; feed = n; HomeCache.feed = n
                } else {
                    val n = current + fresh; topicFeed = n; HomeCache.topicFeeds[t] = n
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == generation) moreError = com.nexa.tube.util.Net.message(e)
            } finally {
                if (gen == generation) loadingMore = false
            }
        }
    }

    LaunchedEffect(topic, accountKey) {
        if (topic == null) { if (feed == null || HomeCache.feedAccountKey != accountKey) load() }
        else { topicFeed = HomeCache.topicFeeds[topic]; if (topicFeed == null) load() }
    }
    LoadMoreOnScroll(state) { if (moreError == null) loadMore() }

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
                    if (topic == null && fromAccount) item(key = "acct", contentType = "label") {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.AccountCircle, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(6.dp))
                            Text(tr("আপনার YouTube অ্যাকাউন্টের সুপারিশ", "Recommended from your YouTube account"),
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    val first = all.first()
                    item(key = "h" + first.id, contentType = "video") { VideoCard(first, onClick = { play(first) }, onMenu = { Nav.menuFor.value = first }) }
                    // ("Continue watching" row removed by the owner's order — history lives in Library › History.)
                    items(all.drop(1), key = { "h" + it.id }, contentType = { "video" }) { v ->
                        VideoCard(v, onClick = { play(v) }, onMenu = { Nav.menuFor.value = v })
                    }
                    item(key = "more", contentType = "footer") { FeedFooter(loadingMore, moreError) { moreError = null; loadMore() } }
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
