package com.nexa.tube.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import coil.compose.AsyncImage
import com.nexa.tube.NexaApp
import com.nexa.tube.data.VideoItem
import com.nexa.tube.player.PlayerController
import com.nexa.tube.ui.Nav
import com.nexa.tube.ui.components.*
import com.nexa.tube.util.num
import com.nexa.tube.util.tr
import kotlinx.coroutines.launch

object ShortsState {
    var items by mutableStateOf<List<VideoItem>>(emptyList())
    var startAt by mutableIntStateOf(0)
    fun start(list: List<VideoItem>, first: VideoItem) {
        val l = (listOf(first) + list.filter { it.id != first.id })
        items = l; startAt = 0
    }
}

@Composable
fun ShortsScreen(contentPadding: PaddingValues) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var error by remember { mutableStateOf<String?>(null) }
    val lib by NexaApp.library.state.collectAsState()

    // 1.0.5: endless Shorts — one request at a time; later pages follow search continuations.
    var loadingMore by remember { mutableStateOf(false) }
    var moreFailed by remember { mutableStateOf(false) }
    fun loadMore() {
        if (loadingMore) return
        loadingMore = true; moreFailed = false
        scope.launch {
            try {
                val first = ShortsState.items.isEmpty()
                val ids = ShortsState.items.map { it.id }.toHashSet()
                var more = if (first) NexaApp.recommender.shorts() else emptyList()
                if (more.none { it.id !in ids }) more = NexaApp.recommender.shortsMore(ids)
                val now = ShortsState.items
                val have = now.map { it.id }.toHashSet()
                val fresh = more.filter { have.add(it.id) }
                if (fresh.isNotEmpty()) ShortsState.items = now + fresh
                if (ShortsState.items.isEmpty()) error = tr("এখন কোনো শর্টস পাওয়া যায়নি", "No Shorts found right now")
                else { error = null; if (fresh.isEmpty()) moreFailed = true }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (ShortsState.items.isEmpty()) error = com.nexa.tube.util.Net.message(e) else moreFailed = true
            } finally {
                loadingMore = false
            }
        }
    }
    LaunchedEffect(Unit) { if (ShortsState.items.isEmpty()) loadMore() }

    val items = ShortsState.items
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize().background(Color.Black).padding(contentPadding)) { if (error != null) ErrorBox(error!!) { loadMore() } else Loading(Modifier.align(Alignment.Center)) }
        return
    }
    val pager = rememberPagerState(initialPage = ShortsState.startAt.coerceIn(0, items.lastIndex)) { items.size }
    DisposableEffect(Unit) {
        PlayerController.player.repeatMode = Player.REPEAT_MODE_ONE
        onDispose {
            PlayerController.player.repeatMode = Player.REPEAT_MODE_OFF; ShortsState.startAt = pager.currentPage
            // Leaving the Shorts tab stops the short (like YouTube) instead of leaving it in the mini player.
            val cur = PlayerController.now.value?.item
            if (cur != null && ShortsState.items.any { it.id == cur.id }) PlayerController.stop()
        }
    }
    LaunchedEffect(pager.settledPage, items.size) {
        val v = items.getOrNull(pager.settledPage) ?: return@LaunchedEffect
        if (PlayerController.now.value?.item?.id != v.id) PlayerController.playList(items, pager.settledPage, audio = false)
        if (pager.settledPage >= items.size - 3) loadMore()
    }
    val now by PlayerController.now.collectAsState()

    VerticalPager(state = pager, modifier = Modifier.fillMaxSize().background(Color.Black), key = { items[it].id }) { page ->
        val v = items[page]
        Box(Modifier.fillMaxSize()) {
            if (page == pager.settledPage && now?.item?.id == v.id && now?.loading == false) {
                VideoSurface(Modifier.fillMaxSize().clickable { PlayerController.togglePlay() }, zoom = true)
            } else {
                AsyncImage(v.thumbnail, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                if (page == pager.settledPage) CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.6f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.7f))))
            if (page == items.lastIndex && (loadingMore || moreFailed)) {
                // 1.0.5: last Short — next ones are loading, or a retry button when loading failed.
                Box(Modifier.align(Alignment.Center).padding(top = 140.dp)) {
                    if (loadingMore) CircularProgressIndicator(Modifier.size(28.dp), color = Color.White, strokeWidth = 2.5.dp)
                    else Button(onClick = { loadMore() }) { Text(tr("আরও শর্টস আনুন", "Load more Shorts")) }
                }
            }
            Column(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 80.dp, bottom = contentPadding.calculateBottomPadding() + 16.dp)) {
                if (now?.item?.id == v.id && now?.item?.channel?.isNotEmpty() == true) {
                    Text("@" + now!!.item.channel, color = Color.White, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(6.dp))
                Text(v.title, color = Color.White, maxLines = 3, style = MaterialTheme.typography.bodyMedium)
                v.viewsText?.let { Text(num(it), color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall) }
            }
            Column(Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = contentPadding.calculateBottomPadding() + 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val fav = lib.favorites.any { it.id == v.id }
                ShortAction(if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, tr("প্রিয়", "Like")) { NexaApp.library.toggleFavorite(v) }
                ShortAction(Icons.Rounded.Download, tr("ডাউনলোড", "Save")) { Nav.menuFor.value = v }
                ShortAction(Icons.Rounded.Share, tr("শেয়ার", "Share")) { shareVideo(ctx, v) }
                ShortAction(Icons.Rounded.MoreHoriz, tr("আরও", "More")) { Nav.menuFor.value = v }
            }
            Row(Modifier.statusBarsPadding().padding(top = contentPadding.calculateTopPadding() + 10.dp, start = 16.dp, end = 8.dp).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Bolt, null, tint = Color.White, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(6.dp))
                Text(tr("শর্টস", "Shorts"), color = Color.White, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), modifier = Modifier.weight(1f))
                IconButton(onClick = { SearchCache.music = false; Nav.go(com.nexa.tube.ui.Screen.Search) }) { Icon(Icons.Rounded.Search, tr("খুঁজুন", "Search"), tint = Color.White) }
            }
        }
    }
}

@Composable
private fun ShortAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
            Icon(icon, label, tint = Color.White)
        }
        Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}
