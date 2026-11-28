package com.nexa.tube.ui.components

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexa.tube.NexaApp
import com.nexa.tube.data.VideoItem
import com.nexa.tube.download.Downloads
import com.nexa.tube.player.PlayerController
import com.nexa.tube.ui.Nav
import com.nexa.tube.util.num
import com.nexa.tube.util.tr

@Composable
private fun MenuRow(icon: ImageVector, text: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 22.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(18.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

fun shareVideo(ctx: android.content.Context, v: VideoItem) {
    val url = if (v.isShort) "https://youtube.com/shorts/${v.id}" else "https://youtu.be/${v.id}"
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "${v.title}\n$url"), tr("শেয়ার করুন", "Share")))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemMenuSheet() {
    val v = Nav.menuFor.value ?: return
    val ctx = LocalContext.current
    val lib by NexaApp.library.state.collectAsState()
    var showDownload by remember(v.id) { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = { Nav.menuFor.value = null }) {
        if (showDownload) {
            DownloadOptions(v) { Nav.menuFor.value = null }
            return@ModalBottomSheet
        }
        Row(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Thumb(v.thumbnail, Modifier.width(96.dp).aspectRatio(16f / 9f), corner = 10.dp)
            Column(Modifier.padding(start = 12.dp)) {
                Text(v.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                Text(v.channel, maxLines = 1, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        fun close() { Nav.menuFor.value = null }
        MenuRow(Icons.Rounded.PlaylistPlay, tr("এরপরে চালান", "Play next")) { PlayerController.addNext(v); Nav.toast(tr("এরপরে চলবে", "Will play next")); close() }
        MenuRow(Icons.Rounded.QueueMusic, tr("কিউতে যোগ করুন", "Add to queue")) { PlayerController.addToQueue(v); Nav.toast(tr("কিউতে যোগ হয়েছে", "Added to queue")); close() }
        MenuRow(Icons.Rounded.Headphones, tr("শুধু অডিও চালান", "Play as audio only")) { PlayerController.play(v, audio = true); close() }
        val fav = lib.favorites.any { it.id == v.id }
        MenuRow(if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (fav) tr("প্রিয় থেকে সরান", "Remove from favourites") else tr("প্রিয়তে রাখুন", "Add to favourites")) {
            NexaApp.library.toggleFavorite(v); close()
        }
        MenuRow(Icons.Rounded.PlaylistAdd, tr("প্লেলিস্টে রাখুন", "Save to playlist")) { Nav.playlistPickerFor.value = v; close() }
        MenuRow(Icons.Rounded.Download, tr("ডাউনলোড", "Download")) { showDownload = true }
        v.channelId?.let { cid -> MenuRow(Icons.Rounded.AccountCircle, tr("চ্যানেলে যান", "Go to channel")) { close(); Nav.go(com.nexa.tube.ui.Screen.Channel(cid, v.channel)) } }
        MenuRow(Icons.Rounded.Share, tr("শেয়ার", "Share")) { shareVideo(ctx, v); close() }
        MenuRow(Icons.Rounded.Block, tr("আগ্রহী নই", "Not interested")) { NexaApp.library.hide(v.id); Nav.toast(tr("আর দেখানো হবে না", "Won't be shown again")); close() }
        Spacer(Modifier.height(18.dp))
    }
}

@Composable
fun DownloadOptions(v: VideoItem, onDone: () -> Unit) {
    val qualities = listOf(1080, 720, 480, 360)
    Column(Modifier.padding(bottom = 24.dp)) {
        Text(tr("ডাউনলোড করুন", "Download"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp))
        Text(tr("ভিডিও সরাসরি গ্যালারিতে (Movies/NexaTube), অডিও Music/NexaTube ফোল্ডারে যাবে।", "Videos go straight to your Gallery (Movies/NexaTube), audio to Music/NexaTube."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 22.dp))
        Spacer(Modifier.height(6.dp))
        MenuRow(Icons.Rounded.MusicNote, tr("অডিও MP3 (১৯২ kbps)", "Audio MP3 (192 kbps)")) {
            Downloads.enqueue(v.id, v.title, v.channel, v.thumbnail, true, Downloads.AUDIO_MP3); if (!Downloads.notificationsOn()) Nav.toast(tr("MP3 ডাউনলোড শুরু হয়েছে", "MP3 download started")); onDone()
        }
        MenuRow(Icons.Rounded.AudioFile, tr("অডিও M4A (আসল মান)", "Audio M4A (original quality)")) {
            Downloads.enqueue(v.id, v.title, v.channel, v.thumbnail, true, Downloads.AUDIO_M4A); if (!Downloads.notificationsOn()) Nav.toast(tr("অডিও ডাউনলোড শুরু হয়েছে", "Audio download started")); onDone()
        }
        qualities.forEach { q ->
            MenuRow(Icons.Rounded.Movie, tr("ভিডিও ${num(q)}p (MP4)", "Video ${q}p (MP4)")) {
                Downloads.enqueue(v.id, v.title, v.channel, v.thumbnail, false, q); if (!Downloads.notificationsOn()) Nav.toast(tr("ডাউনলোড শুরু হয়েছে", "Download started")); onDone()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistPickerSheet() {
    val v = Nav.playlistPickerFor.value ?: return
    val lib by NexaApp.library.state.collectAsState()
    var name by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = { Nav.playlistPickerFor.value = null }) {
        Text(tr("প্লেলিস্টে রাখুন", "Save to playlist"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp))
        LazyColumn(Modifier.heightIn(max = 320.dp)) {
            items(lib.playlists, key = { it.id }) { p ->
                val has = p.items.any { it.id == v.id }
                MenuRow(if (has) Icons.Rounded.CheckCircle else Icons.Rounded.PlaylistAdd, "${p.name}  ·  ${num(p.items.size)}") {
                    if (has) NexaApp.library.removeFromPlaylist(p.id, v.id) else NexaApp.library.addToPlaylist(p.id, v)
                }
            }
        }
        Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(name, { name = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text(tr("নতুন প্লেলিস্টের নাম", "New playlist name")) })
            Spacer(Modifier.width(10.dp))
            FilledTonalButton(enabled = name.isNotBlank(), onClick = { NexaApp.library.createPlaylist(name, v); name = ""; Nav.toast(tr("প্লেলিস্ট তৈরি হয়েছে", "Playlist created")) }) {
                Text(tr("তৈরি", "Create"))
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
