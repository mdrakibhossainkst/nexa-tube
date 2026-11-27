package com.nexa.tube.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexa.tube.NexaApp
import com.nexa.tube.data.InnerTube
import com.nexa.tube.data.MusicCard
import com.nexa.tube.data.MusicShelf
import com.nexa.tube.data.VideoItem
import com.nexa.tube.player.PlayerController
import com.nexa.tube.ui.Nav
import com.nexa.tube.ui.Screen
import com.nexa.tube.ui.components.*
import com.nexa.tube.util.tr
import kotlinx.coroutines.launch

object MusicCache { var shelves: List<MusicShelf>? = null; var quick: List<VideoItem>? = null }

@Composable
fun MusicScreen(contentPadding: PaddingValues) {
    val scope = rememberCoroutineScope()
    var shelves by remember { mutableStateOf(MusicCache.shelves) }
    var quick by remember { mutableStateOf(MusicCache.quick) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    val lib by NexaApp.library.state.collectAsState()

    fun load() = scope.launch {
        error = null
        runCatching { InnerTube.musicHome() }.onSuccess { shelves = it; MusicCache.shelves = it }.onFailure { error = it.message ?: "Error" }
        // Quick picks from what you listened to (on-device).
        val seed = lib.history.firstOrNull { it.item.isMusic }?.item
        val q = runCatching {
            if (seed != null) InnerTube.musicQueue(seed.id).drop(1).take(20)
            else InnerTube.musicSearch(if (NexaApp.settings.value.language == "bn") "বাংলা গান" else "top hits")
        }.getOrDefault(emptyList())
        quick = q; MusicCache.quick = q
    }
    LaunchedEffect(Unit) { if (shelves == null) load() }

    fun openCard(c: MusicCard) {
        scope.launch {
            busy = c.title
            val list = runCatching {
                when {
                    c.browseId != null && (c.browseId.startsWith("VL") || c.browseId.startsWith("RD") || c.browseId.startsWith("PL") || c.browseId.startsWith("OLAK")) ->
                        InnerTube.musicQueue(c.videoId, c.browseId)
                    c.videoId != null -> InnerTube.musicQueue(c.videoId)
                    else -> InnerTube.musicSearch(c.title + " " + c.subtitle)
                }
            }.getOrDefault(emptyList())
            busy = null
            if (list.isNotEmpty()) { PlayerController.playList(list, 0, audio = true); Nav.playerExpanded.value = true }
            else Nav.toast(tr("এটি চালানো যায়নি", "Couldn't open this"))
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item {
            TabHeader(tr("মিউজিক", "Music")) {
                IconButton(onClick = { com.nexa.tube.ui.screens.SearchCache.music = true; Nav.go(Screen.Search) }) {
                    Icon(Icons.Rounded.Search, tr("গান খুঁজুন", "Search music"), tint = MaterialTheme.colorScheme.onBackground)
                }
                IconButton(onClick = { Nav.go(Screen.Equalizer) }) { Icon(Icons.Rounded.Equalizer, tr("ইকুয়ালাইজার", "Equalizer"), tint = MaterialTheme.colorScheme.onBackground) }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val cs = MaterialTheme.colorScheme
                Row(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(cs.primary).clickable {
                    val q = quick.orEmpty().ifEmpty { lib.favorites.filter { it.isMusic } }
                    if (q.isNotEmpty()) { PlayerController.playList(q.shuffled(), 0, audio = true); Nav.playerExpanded.value = true }
                }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Shuffle, null, tint = cs.onPrimary); Spacer(Modifier.width(10.dp))
                    Text(tr("শাফল চালান", "Shuffle play"), color = cs.onPrimary, style = MaterialTheme.typography.titleSmall)
                }
                Row(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHigh).clickable { Nav.go(Screen.Favorites) }
                    .padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Favorite, null, tint = cs.onSurface); Spacer(Modifier.width(10.dp))
                    Text(tr("পছন্দের গান", "Liked music"), color = cs.onSurface, style = MaterialTheme.typography.titleSmall)
                }
            }
        }
        val favMusic = lib.favorites.filter { it.isMusic }
        if (favMusic.isNotEmpty()) {
            item { SectionTitle(tr("আপনার প্রিয় গান", "Your liked songs")) { TextButton(onClick = { PlayerController.playList(favMusic, 0, audio = true); Nav.playerExpanded.value = true }) { Text(tr("সব চালান", "Play all")) } } }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(favMusic, key = { "fm" + it.id }) { v -> SongCard(v.title, v.channel, v.thumbnail) { PlayerController.playList(favMusic, favMusic.indexOf(v), audio = true); Nav.playerExpanded.value = true } }
                }
            }
        }
        quick?.takeIf { it.isNotEmpty() }?.let { q ->
            item { SectionTitle(tr("দ্রুত বাছাই", "Quick picks")) { TextButton(onClick = { PlayerController.playList(q, 0, audio = true); Nav.playerExpanded.value = true }) { Text(tr("সব চালান", "Play all")) } } }
            items(q.take(8), key = { "qp" + it.id }) { v ->
                VideoRow(v, onClick = { PlayerController.playList(q, q.indexOf(v), audio = true); Nav.playerExpanded.value = true }, onMenu = { Nav.menuFor.value = v }, square = true)
            }
        }
        when {
            shelves == null && error == null -> item { Loading() }
            error != null && shelves.isNullOrEmpty() -> item { ErrorBox(error!!) { load() } }
            else -> shelves.orEmpty().forEachIndexed { si, shelf ->
                item(key = "sh$si") { SectionTitle(shelf.title) }
                item(key = "shr$si") {
                    LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(shelf.cards) { c -> SongCard(c.title, c.subtitle, c.thumbnail, busy == c.title) { openCard(c) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun SongCard(title: String, subtitle: String, thumb: String?, busy: Boolean = false, onClick: () -> Unit) {
    Column(Modifier.width(150.dp).clickable(onClick = onClick)) {
        androidx.compose.foundation.layout.Box {
            Thumb(thumb, Modifier.size(150.dp), corner = 10.dp)
            if (busy) CircularProgressIndicator(Modifier.align(androidx.compose.ui.Alignment.Center))
        }
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(top = 6.dp))
        Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
