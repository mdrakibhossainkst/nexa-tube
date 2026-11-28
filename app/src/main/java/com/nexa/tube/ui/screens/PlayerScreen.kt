package com.nexa.tube.ui.screens

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.view.LayoutInflater
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.nexa.tube.NexaApp
import com.nexa.tube.data.*
import com.nexa.tube.player.NowPlaying
import com.nexa.tube.player.PlayerController
import com.nexa.tube.player.StreamPicker
import com.nexa.tube.ui.Nav
import com.nexa.tube.ui.Screen
import com.nexa.tube.ui.components.*
import com.nexa.tube.util.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.gestures.detectDragGestures

/** Live position/duration/playing state of the shared player, refreshed ~4x a second. */
data class Progress(val pos: Long, val dur: Long, val buffered: Long, val playing: Boolean, val speed: Float, val buffering: Boolean)

@Composable
fun rememberProgress(): State<Progress> {
    val p = PlayerController.player
    val st = remember { mutableStateOf(Progress(0, 0, 0, false, 1f, false)) }
    LaunchedEffect(Unit) {
        while (true) {
            st.value = Progress(p.currentPosition, p.duration.coerceAtLeast(0), p.bufferedPosition, p.isPlaying, p.playbackParameters.speed, p.playbackState == Player.STATE_BUFFERING)
            delay(250)
        }
    }
    return st
}

@OptIn(UnstableApi::class)
@Composable
fun VideoSurface(modifier: Modifier = Modifier, zoom: Boolean = false) {
    AndroidView(
        modifier = modifier.background(Color.Black),
        factory = { c ->
            PlayerView(c).apply {
                useController = false
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                setKeepContentOnPlayerReset(true)
                player = PlayerController.player
            }
        },
        update = { v ->
            v.resizeMode = if (zoom) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
            if (v.player !== PlayerController.player) v.player = PlayerController.player
        },
        onRelease = { it.player = null },
    )
}

/** Ember glass mini player floating above the capsule bottom bar (swipe up or tap = open, swipe down = close). */
@Composable
fun MiniPlayer(modifier: Modifier = Modifier) {
    val now by PlayerController.now.collectAsState()
    val n = now ?: return
    val prog by rememberProgress()
    val g = com.nexa.tube.ui.theme.LocalGlass.current
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier.fillMaxWidth().height(62.dp)
            .shadow(16.dp, shape, ambientColor = Color.Black.copy(alpha = 0.3f), spotColor = Color.Black.copy(alpha = 0.3f))
            .clip(shape).background(g.glass).border(1.dp, g.glassLine, shape)
            .clickable { Nav.playerExpanded.value = true }
            .pointerInput(Unit) {
                var total = 0f
                detectVerticalDragGestures(onDragStart = { total = 0f }, onDragEnd = {
                    if (total < -40.dp.toPx()) Nav.playerExpanded.value = true
                    else if (total > 40.dp.toPx()) PlayerController.stop()
                }) { _, dy -> total += dy }
            },
    ) {
        Row(Modifier.fillMaxSize().padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(78.dp).height(44.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black)) {
                if (!n.audioOnly && !n.loading && n.error == null) VideoSurface(Modifier.fillMaxSize())
                else Thumb(n.item.thumbnail, Modifier.fillMaxSize(), corner = 12.dp)
            }
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(n.deArrowTitle ?: n.item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), color = cs.onSurface)
                Text(if (n.loading) tr("লোড হচ্ছে…", "Loading…") else n.error?.let { tr("চালানো যায়নি", "Couldn't play") } ?: n.item.channel,
                    maxLines = 1, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            IconButton(onClick = { PlayerController.togglePlay() }) {
                Icon(if (prog.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, tr("চালান/থামান", "Play/Pause"), tint = cs.onSurface, modifier = Modifier.size(28.dp))
            }
            IconButton(onClick = { PlayerController.stop() }) { Icon(Icons.Rounded.Close, tr("বন্ধ", "Close"), tint = cs.onSurface) }
        }
        if (prog.dur > 0) Box(Modifier.align(Alignment.BottomStart).padding(horizontal = 18.dp).fillMaxWidth().height(2.dp).background(g.glassLine)) {
            Box(Modifier.fillMaxWidth((prog.pos.toFloat() / prog.dur).coerceIn(0f, 1f)).fillMaxHeight().background(g.hGrad))
        }
    }
}

/** Width / height of the playing video (from the decoder), 16:9 until the first frame is known. */
@Composable
fun rememberVideoAspect(): State<Float> {
    val st = remember { mutableStateOf(16f / 9f) }
    DisposableEffect(PlayerController.player) {
        val p = PlayerController.player
        fun upd(vs: androidx.media3.common.VideoSize) { if (vs.width > 0 && vs.height > 0) st.value = vs.width * vs.pixelWidthHeightRatio / vs.height }
        upd(p.videoSize)
        val l = object : androidx.media3.common.Player.Listener {
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) = upd(videoSize)
        }
        p.addListener(l)
        onDispose { p.removeListener(l) }
    }
    return st
}

/** Which corner the floating mini player is docked in: 0 top-left, 1 top-right, 2 bottom-left, 3 bottom-right. */
object MiniDock { val corner = androidx.compose.runtime.mutableIntStateOf(3) }

/**
 * YouTube-style floating mini player: a live 16:9 video window (~48 % of the screen width) docked in a
 * corner above the bottom bar while the app stays usable behind it. Tap = back to the full player,
 * play/pause and × on the window, drag to another corner, fling it off the side = stop.
 */
@Composable
fun FloatingMiniPlayer(bottomInset: androidx.compose.ui.unit.Dp) {
    val now by PlayerController.now.collectAsState()
    val n = now ?: return
    val prog by rememberProgress()
    val g = com.nexa.tube.ui.theme.LocalGlass.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val scope = rememberCoroutineScope()
    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 64.dp, bottom = bottomInset),
    ) {
        val w = maxWidth * 0.48f; val h = w * 9f / 16f
        val maxX = with(density) { (maxWidth - w).toPx() }; val maxY = with(density) { (maxHeight - h).toPx() }
        val wPx = with(density) { w.toPx() }
        var corner by MiniDock.corner
        fun target(c: Int) = Offset(if (c % 2 == 1) maxX else 0f, if (c >= 2) maxY else 0f)
        val pos = remember { Animatable(target(corner), Offset.VectorConverter) }
        LaunchedEffect(maxX, maxY) { pos.snapTo(target(corner)) }
        val shape = RoundedCornerShape(16.dp)
        Box(
            Modifier.offset { androidx.compose.ui.unit.IntOffset(pos.value.x.toInt(), pos.value.y.toInt()) }
                .size(w, h)
                .shadow(18.dp, shape, ambientColor = Color.Black.copy(alpha = 0.45f), spotColor = Color.Black.copy(alpha = 0.45f))
                .clip(shape).background(Color.Black).border(1.dp, g.glassLine, shape)
                .pointerInput(maxX, maxY) {
                    detectDragGestures(
                        onDragEnd = {
                            val p = pos.value
                            if (p.x < -wPx * 0.45f || p.x > maxX + wPx * 0.45f) {
                                PlayerController.stop()
                            } else {
                                corner = (if (p.y > maxY / 2) 2 else 0) + (if (p.x > maxX / 2) 1 else 0)
                                scope.launch { pos.animateTo(target(corner)) }
                            }
                        },
                        onDragCancel = { scope.launch { pos.animateTo(target(corner)) } },
                    ) { ch, d -> ch.consume(); scope.launch { pos.snapTo(pos.value + d) } }
                }
                .clickable { Nav.playerExpanded.value = true }
                .semantics { contentDescription = "Mini player" },
        ) {
            if (!n.audioOnly && !n.loading && n.error == null) VideoSurface(Modifier.fillMaxSize())
            else Thumb(n.item.thumbnail, Modifier.fillMaxSize(), corner = 0.dp)
            if (n.loading || prog.buffering) CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), color = Color.White, strokeWidth = 3.dp)
            // controls
            Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(28.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))
                .clickable { PlayerController.stop() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, tr("বন্ধ", "Close"), tint = Color.White, modifier = Modifier.size(18.dp))
            }
            if (!n.loading) Box(Modifier.align(Alignment.BottomStart).padding(5.dp).size(32.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))
                .clickable { PlayerController.togglePlay() }, contentAlignment = Alignment.Center) {
                Icon(if (prog.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, tr("চালান/থামান", "Play/Pause"), tint = Color.White, modifier = Modifier.size(22.dp))
            }
            if (prog.dur > 0) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.25f))) {
                Box(Modifier.fillMaxWidth((prog.pos.toFloat() / prog.dur).coerceIn(0f, 1f)).fillMaxHeight().background(g.hGrad))
            }
        }
    }
}

// ---------------------------------------------------------------- full player

@Composable
fun PlayerScreen(fullscreen: Boolean, onFullscreen: (Boolean) -> Unit, onPip: () -> Unit) {
    val now by PlayerController.now.collectAsState()
    val n = now ?: run { Nav.playerExpanded.value = false; return }
    val isMusicMode = n.audioOnly
    if (fullscreen && !isMusicMode) {
        Box(Modifier.fillMaxSize().background(Color.Black)) { VideoArea(n, true, onFullscreen, onPip, Modifier.fillMaxSize()) }
        return
    }
    GlassBackground {
        if (isMusicMode) MusicPlayerBody(n) else VideoPlayerBody(n, onFullscreen, onPip)
    }
}

@Composable
private fun VideoPlayerBody(n: NowPlaying, onFullscreen: (Boolean) -> Unit, onPip: () -> Unit) {
    var extras by remember(n.item.id) { mutableStateOf<WatchExtras?>(null) }
    LaunchedEffect(n.item.id) { extras = runCatching { InnerTube.next(n.item.id) }.getOrNull() }
    val queue by PlayerController.queue.collectAsState()
    val idx by PlayerController.index.collectAsState()
    var tab by remember { mutableIntStateOf(0) }
    val prog by rememberProgress()
    val g = com.nexa.tube.ui.theme.LocalGlass.current
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // Edge-to-edge video, no rounded box: the container follows the video's real aspect ratio
        // (16:9, 4:3, vertical…) so there are no black bars above/below the picture.
        val aspect by rememberVideoAspect()
        val maxH = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp * 0.6f
        Box((if (aspect >= 1f) Modifier.fillMaxWidth().heightIn(max = maxH) else Modifier.height(maxH)).aspectRatio(aspect.coerceIn(0.5f, 2.4f), matchHeightConstraintsFirst = aspect < 1f)
            .align(Alignment.CenterHorizontally).background(Color.Black)) {
            VideoArea(n, false, onFullscreen, onPip, Modifier.fillMaxSize())
        }
        if (n.error == null) Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(num(formatDuration(prog.pos / 1000)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.weight(1f).padding(horizontal = 10.dp)) { SeekBar(prog, n.segments, n.info?.chapters.orEmpty(), onDark = false) {} }
            Text(num(formatDuration(prog.dur / 1000)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { VideoInfo(n, extras) }
            item {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(tr("পরবর্তী", "Up next"), tab == 0, { tab = 0 }, Icons.Rounded.Recommend)
                    Pill(tr("কিউ", "Queue") + " · " + num(queue.size), tab == 1, { tab = 1 }, Icons.Rounded.QueueMusic)
                    if (n.info?.chapters?.isNotEmpty() == true) Pill(tr("অধ্যায়", "Chapters"), tab == 2, { tab = 2 }, Icons.Rounded.List)
                }
            }
            when (tab) {
                0 -> {
                    val rel = extras?.related.orEmpty().filter { it.id !in NexaApp.library.state.value.hiddenIds && !it.isShort }
                    if (extras == null) item { Loading() }
                    items(rel, key = { "rel" + it.id }) { v -> VideoRow(v, onClick = { PlayerController.play(v) }, onMenu = { Nav.menuFor.value = v }) }
                }
                1 -> itemsIndexed(queue, key = { i, v -> "q$i" + v.id }) { i, v ->
                    VideoRow(v, onClick = { PlayerController.playAt(i) }, onMenu = null, highlight = i == idx, trailing = {
                        if (i != idx) IconButton(onClick = { PlayerController.removeFromQueue(i) }) { Icon(Icons.Rounded.RemoveCircleOutline, tr("সরান", "Remove")) }
                    })
                }
                else -> items(n.info?.chapters.orEmpty(), key = { "c" + it.startSec }) { c ->
                    Row(Modifier.fillMaxWidth().clickable { PlayerController.seekTo(c.startSec * 1000L) }.padding(horizontal = 18.dp, vertical = 12.dp)) {
                        Text(num(formatDuration(c.startSec.toLong())), color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(72.dp))
                        Text(c.title, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoInfo(n: NowPlaying, extras: WatchExtras?) {
    val ctx = LocalContext.current
    val lib by NexaApp.library.state.collectAsState()
    var descOpen by remember { mutableStateOf(false) }
    val info = n.info
    val cs = MaterialTheme.colorScheme
    Column(Modifier.padding(top = 12.dp, bottom = 6.dp)) {
        Column(Modifier.padding(horizontal = 16.dp).clickable { descOpen = !descOpen }) {
            Text(n.deArrowTitle ?: n.item.title.ifBlank { extras?.title.orEmpty() }, style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp, lineHeight = 25.sp),
                color = cs.onBackground, maxLines = if (descOpen) 6 else 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            val meta = listOfNotNull(
                info?.viewCount?.takeIf { it > 0 }?.let { num(compactNumber(it)) + tr(" বার দেখা", " views") },
                extras?.publishedText?.let { num(it) },
            ).joinToString(" • ")
            Text(meta + (if (descOpen) "" else tr("  …আরও", "  ...more")), style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = cs.onSurfaceVariant)
        }
        Spacer(Modifier.height(14.dp))
        // channel row
        val cid = n.item.channelId ?: info?.channelId ?: extras?.channelId
        val chName = n.item.channel.ifBlank { extras?.channelName.orEmpty() }
        val gl = com.nexa.tube.ui.theme.LocalGlass.current
        Row(Modifier.padding(horizontal = 14.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(gl.glass)
            .border(1.dp, gl.glassLine, RoundedCornerShape(18.dp)).padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Avatar(extras?.channelAvatar, chName, 40.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp).clickable(enabled = cid != null) { cid?.let { Nav.go(Screen.Channel(it, chName)) } }) {
                Text(chName, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = cs.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                extras?.subscribersText?.let { Text(num(it), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1) }
            }
            if (cid != null && !NexaApp.settings.value.kidsMode) {
                val subbed = lib.subscriptions.any { it.id == cid }
                if (subbed) Row(Modifier.height(36.dp).clip(RoundedCornerShape(50)).background(cs.surfaceContainerHigh)
                    .clickable { NexaApp.library.toggleSubscription(ChannelItem(cid, chName, extras?.channelAvatar)) }.padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.NotificationsNone, null, Modifier.size(18.dp), tint = cs.onSurface); Spacer(Modifier.width(6.dp))
                    Text(tr("সাবস্ক্রাইব করা", "Subscribed"), style = MaterialTheme.typography.labelLarge, color = cs.onSurface)
                }
                else GradientButton(tr("সাবস্ক্রাইব", "Subscribe"), Modifier.height(36.dp)) { NexaApp.library.toggleSubscription(ChannelItem(cid, chName, extras?.channelAvatar, extras?.subscribersText)) }
            }
        }
        Spacer(Modifier.height(14.dp))
        // actions: horizontally scrolling pills like Flow / YouTube
        androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val d = n.dislikes
            val fav = lib.favorites.any { it.id == n.item.id }
            item { ActionPill(if (fav) Icons.Rounded.ThumbUp else Icons.Rounded.ThumbUpOffAlt, d?.likes?.let { num(compactNumber(it)) } ?: tr("লাইক", "Like"), active = fav) { NexaApp.library.toggleFavorite(n.item) } }
            if (NexaApp.settings.value.showDislikes) item { ActionPill(Icons.Rounded.ThumbDownOffAlt, d?.dislikes?.let { num(compactNumber(it)) } ?: "—") {} }
            item { ActionPill(Icons.Rounded.Download, tr("ডাউনলোড", "Download")) { Nav.menuFor.value = n.item } }
            item { ActionPill(Icons.Rounded.PlaylistAdd, tr("সেভ", "Save")) { Nav.playlistPickerFor.value = n.item } }
            item { ActionPill(Icons.Rounded.Share, tr("শেয়ার", "Share")) { shareVideo(ctx, n.item) } }
            item { ActionPill(Icons.Rounded.Headphones, tr("শুধু অডিও", "Audio only"), active = n.audioOnly) { PlayerController.reloadCurrent(audio = !n.audioOnly) } }
        }
        if (!info?.description.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.padding(horizontal = 14.dp).fillMaxWidth(), corner = 18.dp, padding = PaddingValues(14.dp), onClick = { descOpen = !descOpen }) {
                Text(tr("বিবরণ", "Description"), style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                Spacer(Modifier.height(4.dp))
                Text(info!!.description, style = MaterialTheme.typography.bodySmall, color = cs.onSurface, maxLines = if (descOpen) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
                Text(if (descOpen) tr("কম দেখান", "Show less") else tr("আরও দেখুন", "Show more"), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

// ---------------------------------------------------------------- video area + controls

@SuppressLint("SourceLockedOrientationActivity")
@Composable
private fun VideoArea(n: NowPlaying, fullscreen: Boolean, onFullscreen: (Boolean) -> Unit, onPip: () -> Unit, modifier: Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prog by rememberProgress()
    var controls by remember { mutableStateOf(true) }
    var lastTouch by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var sheet by remember { mutableStateOf<String?>(null) }
    val castReq by Nav.castRequest
    LaunchedEffect(castReq) { if (castReq && !fullscreen) { sheet = "cast"; Nav.castRequest.value = false } }
    val castOn by com.nexa.tube.cast.Cast.active.collectAsState()
    var gestureHint by remember { mutableStateOf<String?>(null) }
    var seekFlash by remember { mutableStateOf<String?>(null) }
    val skipped by PlayerController.skipped.collectAsState()
    val settings by NexaApp.settings.state.collectAsState()

    LaunchedEffect(lastTouch, controls, prog.playing) { if (controls && prog.playing) { delay(3500); if (System.currentTimeMillis() - lastTouch >= 3400) controls = false } }
    LaunchedEffect(skipped) { if (skipped != null) { delay(2500); PlayerController.clearSkipped() } }
    LaunchedEffect(gestureHint) { if (gestureHint != null) { delay(900); gestureHint = null } }
    LaunchedEffect(seekFlash) { if (seekFlash != null) { delay(700); seekFlash = null } }

    Box(modifier.background(Color.Black)) {
        when {
            n.error != null -> Spacer(Modifier.fillMaxSize())
            n.audioOnly -> Thumb(n.item.thumbnail, Modifier.fillMaxSize(), corner = 0.dp)
            else -> VideoSurface(Modifier.fillMaxSize())
        }
        // captions
        if (n.captions.isNotEmpty()) {
            val cue = n.captions.lastOrNull { it.timeMs <= prog.pos }?.text.orEmpty()
            if (cue.isNotBlank()) Text(
                cue, color = Color.White, fontSize = if (fullscreen) 18.sp else 14.sp, textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = if (controls) 56.dp else 18.dp, start = 24.dp, end = 24.dp)
                    .clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        // gesture layer: tap = show/hide, double tap left/right = -10/+10 s, vertical drag = brightness (left) / volume (right)
        Box(Modifier.fillMaxSize()
            .pointerInput(settings.gestures) {
                detectTapGestures(
                    onTap = { controls = !controls; lastTouch = System.currentTimeMillis() },
                    onDoubleTap = { o ->
                        if (o.x < size.width / 2) { PlayerController.seekBy(-10_000); seekFlash = "−10" } else { PlayerController.seekBy(10_000); seekFlash = "+10" }
                    },
                )
            }
            .pointerInput(settings.gestures, fullscreen) {
                // Like the original YouTube app. Normal player: swipe DOWN = in-app mini player,
                // swipe UP = fullscreen. Fullscreen: a downward swipe ANYWHERE (centre or edges) exits
                // fullscreen back to the normal player and never touches volume/brightness. Only a drag
                // that starts UPWARD on the outer edges adjusts brightness (left) / volume (right).
                var zone = 0 // 0 = middle, 1 = left edge, 2 = right edge
                var mode = -1 // -1 undecided, 0 = swipe, 1 = adjust
                var total = 0f
                val threshold = 56.dp.toPx()
                val decide = 14.dp.toPx()
                detectVerticalDragGestures(
                    onDragStart = { o: Offset ->
                        total = 0f; mode = -1
                        zone = if (fullscreen && settings.gestures && o.x < size.width * 0.28f) 1
                            else if (fullscreen && settings.gestures && o.x > size.width * 0.72f) 2 else 0
                    },
                    onDragEnd = {
                        if (mode != 1) {
                            if (total > threshold) { if (fullscreen) onFullscreen(false) else Nav.playerExpanded.value = false }
                            else if (total < -threshold && !fullscreen) onFullscreen(true)
                        }
                        total = 0f; mode = -1
                    },
                    onDragCancel = { total = 0f; mode = -1 },
                ) { _, dy ->
                    total += dy
                    if (mode == -1 && kotlin.math.abs(total) > decide) mode = if (total < 0 && zone != 0) 1 else 0
                    if (mode == 1) {
                        val delta = -dy / size.height
                        gestureHint = if (zone == 1) adjustBrightness(ctx, delta) else adjustVolume(ctx, delta)
                    }
                }
            })
        if (prog.buffering || n.loading) CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
        seekFlash?.let { Text(num(it) + tr(" সে.", " s"), color = Color.White, fontSize = 22.sp, modifier = Modifier.align(Alignment.Center).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).padding(14.dp)) }
        gestureHint?.let { Text(it, color = Color.White, modifier = Modifier.align(Alignment.TopCenter).padding(top = 24.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 12.dp, vertical = 6.dp)) }
        skipped?.let {
            Text(tr("বাদ দেওয়া হলো: ", "Skipped: ") + sbCategoryName(it), color = Color.White, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 60.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.7f)).padding(horizontal = 10.dp, vertical = 6.dp))
        }

        // error message sits above the gesture layer so "Retry" stays tappable
        n.error?.let { err ->
            Column(Modifier.align(Alignment.Center).padding(horizontal = 24.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.Rounded.ErrorOutline, null, tint = Color.White)
                Text(tr("ভিডিওটি চালানো যায়নি", "This video couldn't be played"), color = Color.White)
                Text(err, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, maxLines = 2)
                OutlinedButton(onClick = { PlayerController.reloadCurrent() }, border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.6f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)) { Text(tr("আবার চেষ্টা", "Retry")) }
            }
        }

        // Thin YouTube-style progress line along the bottom edge while the controls are hidden.
        if (false && !controls && !fullscreen && n.error == null && prog.dur > 0) {
            val accent = MaterialTheme.colorScheme.primary
            Canvas(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp)) {
                drawRect(Color.White.copy(alpha = 0.25f))
                drawRect(accent, size = androidx.compose.ui.geometry.Size(size.width * (prog.pos.toFloat() / prog.dur).coerceIn(0f, 1f), size.height))
            }
        }
        AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))) {
                Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { if (fullscreen) onFullscreen(false) else Nav.playerExpanded.value = false }) {
                        Icon(if (fullscreen) Icons.Rounded.ArrowBack else Icons.Rounded.KeyboardArrowDown, tr("ছোট করুন", "Minimise"), tint = Color.White)
                    }
                    Text(if (fullscreen) (n.deArrowTitle ?: n.item.title) else "", color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IconButton(onClick = { PlayerController.reloadCurrent(audio = true) }) { Icon(Icons.Rounded.Headphones, tr("শুধু অডিও", "Audio only"), tint = Color.White) }
                    if (n.info?.captions?.isNotEmpty() == true) IconButton(onClick = { sheet = "cc" }) {
                        Icon(if (n.captionLang != null) Icons.Rounded.ClosedCaption else Icons.Rounded.ClosedCaptionDisabled, tr("সাবটাইটেল", "Subtitles"), tint = Color.White)
                    }
                    IconButton(onClick = { sheet = "cast" }) {
                        Icon(if (castOn != null) Icons.Rounded.CastConnected else Icons.Rounded.Cast, tr("টিভিতে চালান", "Cast to TV"), tint = Color.White)
                    }
                    IconButton(onClick = onPip) { Icon(Icons.Rounded.PictureInPictureAlt, tr("ছোট জানালা", "Picture-in-picture"), tint = Color.White) }
                    IconButton(onClick = { sheet = "settings" }) { Icon(Icons.Rounded.Settings, tr("সেটিংস", "Settings"), tint = Color.White) }
                }
                if (n.error == null) Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    IconButton(onClick = { PlayerController.previous() }) { Icon(Icons.Rounded.SkipPrevious, tr("আগেরটি", "Previous"), tint = Color.White, modifier = Modifier.size(34.dp)) }
                    IconButton(onClick = { PlayerController.togglePlay(); lastTouch = System.currentTimeMillis() }, modifier = Modifier.size(64.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.35f))) {
                        Icon(if (prog.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, tr("চালান/থামান", "Play/Pause"), tint = Color.White, modifier = Modifier.size(44.dp))
                    }
                    IconButton(onClick = { PlayerController.next() }) { Icon(Icons.Rounded.SkipNext, tr("পরেরটি", "Next"), tint = Color.White, modifier = Modifier.size(34.dp)) }
                }
                // No seek bar while an error is shown, so it never runs into the Retry button.
                if (n.error == null) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    val chapter = n.info?.chapters?.lastOrNull { it.startSec * 1000L <= prog.pos }
                    if (chapter != null) Text(chapter.title, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    // Normal mode: the Ember seek bar sits under the video (always visible). Fullscreen: inside the video.
                    if (fullscreen) SeekBar(prog, n.segments, n.info?.chapters.orEmpty()) { lastTouch = System.currentTimeMillis() }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(num(formatDuration(prog.pos / 1000)) + " / " + num(formatDuration(prog.dur / 1000)), color = Color.White, style = MaterialTheme.typography.labelSmall)
                        if (prog.speed != 1f) Text("  " + num(prog.speed.toString()) + "x", color = Color.White, style = MaterialTheme.typography.labelSmall)
                        if (n.height > 0) Text("  " + num(n.height) + "p", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { onFullscreen(!fullscreen) }) {
                            Icon(if (fullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen, tr("পূর্ণ স্ক্রিন", "Fullscreen"), tint = Color.White)
                        }
                    }
                }
            }
        }
    }
    when (sheet) {
        "settings" -> PlayerSettingsSheet(n) { sheet = null }
        "cc" -> CaptionSheet(n) { sheet = null }
        "cast" -> CastSheet(n) { sheet = null }
    }
}

/** Thin seek bar like the original YouTube app: 3 dp line, small round thumb, grows while dragging. */
@Composable
private fun SeekBar(prog: Progress, segments: List<Segment>, chapters: List<Chapter>, onDark: Boolean = true, onTouch: () -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val dur = prog.dur.coerceAtLeast(1)
    val value = (dragging ?: (prog.pos.toFloat() / dur)).coerceIn(0f, 1f)
    val buffered = (prog.buffered.toFloat() / dur).coerceIn(0f, 1f)
    val g = com.nexa.tube.ui.theme.LocalGlass.current
    val cs = MaterialTheme.colorScheme
    val accent = g.accent
    val track = if (onDark) Color.White.copy(alpha = 0.3f) else cs.onSurface.copy(alpha = 0.14f)
    val buf = if (onDark) Color.White.copy(alpha = 0.5f) else cs.onSurface.copy(alpha = 0.24f)
    val segColor = Color(0xFFFFD600)
    Box(Modifier.fillMaxWidth().height(24.dp)
        .pointerInput(dur) {
            detectTapGestures { o -> onTouch(); PlayerController.seekTo(((o.x / size.width).coerceIn(0f, 1f) * dur).toLong()) }
        }
        .pointerInput(dur) {
            detectHorizontalDragGestures(
                onDragStart = { o -> dragging = (o.x / size.width).coerceIn(0f, 1f); onTouch() },
                onDragEnd = { dragging?.let { PlayerController.seekTo((it * dur).toLong()) }; dragging = null },
                onDragCancel = { dragging = null },
            ) { change, _ -> dragging = (change.position.x / size.width).coerceIn(0f, 1f); onTouch() }
        }) {
        Canvas(Modifier.fillMaxWidth().height(24.dp).align(Alignment.Center)) {
            val h = if (dragging != null) 5.dp.toPx() else 3.dp.toPx()
            val y = (size.height - h) / 2
            val r = androidx.compose.ui.geometry.CornerRadius(h / 2, h / 2)
            fun bar(c: Color, from: Float, to: Float) = drawRoundRect(c, topLeft = Offset(from * size.width, y), size = androidx.compose.ui.geometry.Size(((to - from) * size.width).coerceAtLeast(0f), h), cornerRadius = r)
            bar(track, 0f, 1f)
            bar(buf, 0f, buffered)
            drawRoundRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(g.g1, g.g2), 0f, (value * size.width).coerceAtLeast(1f)),
                topLeft = Offset(0f, y), size = androidx.compose.ui.geometry.Size(value * size.width, h), cornerRadius = r)
            for (sg in segments) bar(segColor, sg.startMs.toFloat() / dur, sg.endMs.toFloat() / dur)
            for (c in chapters.drop(1)) {
                val x = c.startSec * 1000f / dur * size.width
                drawRect(if (onDark) Color.Black else cs.background, topLeft = Offset(x - 1f, y), size = androidx.compose.ui.geometry.Size(2f, h))
            }
            val center = Offset(value * size.width, size.height / 2)
            // glowing dot
            drawCircle(accent.copy(alpha = 0.28f), radius = if (dragging != null) 12.dp.toPx() else 9.5.dp.toPx(), center = center)
            drawCircle(accent, radius = if (dragging != null) 7.dp.toPx() else 5.5.dp.toPx(), center = center)
        }
    }
}

private fun adjustVolume(ctx: Context, delta: Float): String {
    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
    val stepAcc = (delta * max * 1.6f)
    val next = (cur + if (stepAcc > 0.3f) 1 else if (stepAcc < -0.3f) -1 else 0).coerceIn(0, max)
    if (next != cur) am.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
    return tr("শব্দ ", "Volume ") + num(next * 100 / max) + "%"
}

private fun adjustBrightness(ctx: Context, delta: Float): String {
    val act = ctx as? Activity ?: return ""
    val lp = act.window.attributes
    val cur = if (lp.screenBrightness < 0) 0.5f else lp.screenBrightness
    lp.screenBrightness = (cur + delta * 1.2f).coerceIn(0.02f, 1f)
    act.window.attributes = lp
    return tr("আলো ", "Brightness ") + num((lp.screenBrightness * 100).toInt()) + "%"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerSettingsSheet(n: NowPlaying, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var page by remember { mutableStateOf("main") }
    val sleepAt by PlayerController.sleepAt.collectAsState()
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.padding(bottom = 28.dp)) {
            when (page) {
                "main" -> {
                    SettingRow(Icons.Rounded.Speed, tr("গতি", "Speed"), num(PlayerController.player.playbackParameters.speed.toString()) + "x", onClick = { page = "speed" })
                    if (!n.audioOnly) SettingRow(Icons.Rounded.HighQuality, tr("মান (কোয়ালিটি)", "Quality"), if (n.height > 0) num(n.height) + "p" else tr("অটো", "Auto"), onClick = { page = "quality" })
                    SettingRow(Icons.Rounded.Headphones, if (n.audioOnly) tr("ভিডিও দেখান", "Show video") else tr("শুধু অডিও", "Audio only"), onClick = { PlayerController.reloadCurrent(audio = !n.audioOnly); onClose() })
                    SettingRow(Icons.Rounded.Bedtime, tr("স্লিপ টাইমার", "Sleep timer"), sleepAt?.let { tr("চালু", "On") } ?: tr("বন্ধ", "Off"), onClick = { page = "sleep" })
                    SettingRow(Icons.Rounded.Equalizer, tr("ইকুয়ালাইজার", "Equalizer"), onClick = { onClose(); Nav.playerExpanded.value = false; Nav.go(Screen.Equalizer) })
                }
                "speed" -> {
                    val speeds = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
                    speeds.forEach { sp ->
                        SettingRow(Icons.Rounded.Speed, num(sp.toString()) + "x" + if (sp == 1f) tr(" (স্বাভাবিক)", " (normal)") else "", onClick = { PlayerController.setSpeed(sp); onClose() })
                    }
                }
                "quality" -> {
                    val hs = n.info?.let { StreamPicker.availableHeights(it) }.orEmpty().filter { it in 144..2160 }
                    hs.forEach { h -> SettingRow(Icons.Rounded.HighQuality, num(h) + "p", if (h == n.height) tr("চলছে", "Current") else null, onClick = { PlayerController.reloadCurrent(audio = false, height = h); onClose() }) }
                    if (StreamPicker.isMetered(ctx)) Text(tr("মোবাইল ডেটায় আছেন — শুরুর মান Settings থেকে বদলানো যায়, আর এখান থেকে যেকোনো সময়।", "You're on mobile data — the starting quality is set in Settings; change it here any time."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
                }
                "sleep" -> {
                    listOf(0, 15, 30, 45, 60, 90).forEach { m ->
                        SettingRow(Icons.Rounded.Bedtime, if (m == 0) tr("বন্ধ", "Off") else num(m) + tr(" মিনিট", " min"), onClick = { PlayerController.sleepTimer(m); onClose() })
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CastSheet(n: NowPlaying, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val devices by com.nexa.tube.cast.Cast.devices.collectAsState()
    val searching by com.nexa.tube.cast.Cast.searching.collectAsState()
    val active by com.nexa.tube.cast.Cast.active.collectAsState()
    val status by com.nexa.tube.cast.Cast.status.collectAsState()
    LaunchedEffect(Unit) { com.nexa.tube.cast.Cast.discover(ctx) }
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.padding(bottom = 28.dp)) {
            Text(tr("টিভিতে চালান", "Cast to TV"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            Text(tr("ফোন আর টিভি একই Wi-Fi-তে থাকতে হবে। স্মার্ট টিভি (Samsung, LG, Sony ইত্যাদি) এখানে দেখা যাবে।", "Phone and TV must be on the same Wi-Fi. Smart TVs (Samsung, LG, Sony…) appear here."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
            active?.let { d ->
                SettingRow(Icons.Rounded.CastConnected, tr("চলছে: ", "Playing on ") + d.name, null, onClick = null)
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { com.nexa.tube.cast.Cast.pause() }) { Text(tr("থামান", "Pause")) }
                    OutlinedButton(onClick = { com.nexa.tube.cast.Cast.play() }) { Text(tr("চালান", "Play")) }
                    Button(onClick = { com.nexa.tube.cast.Cast.stop(); onClose() }) { Text(tr("কাস্ট বন্ধ", "Stop casting")) }
                }
            }
            status?.takeIf { it.startsWith("error:") }?.let {
                Text(tr("টিভিতে পাঠানো যায়নি: ", "Couldn't send to the TV: ") + it.removePrefix("error:"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp, 8.dp))
            }
            if (status == "connecting") LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp, 8.dp))
            devices.forEach { d ->
                SettingRow(Icons.Rounded.Tv, d.name, if (d == active) tr("সংযুক্ত", "Connected") else null, onClick = {
                    val info = n.info ?: return@SettingRow
                    PlayerController.player.pause()
                    com.nexa.tube.cast.Cast.castTo(ctx, d, info, PlayerController.player.currentPosition)
                })
            }
            if (searching) Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(12.dp)); Text(tr("টিভি খোঁজা হচ্ছে…", "Looking for TVs…"))
            } else if (devices.isEmpty()) {
                Text(tr("কোনো টিভি পাওয়া যায়নি।", "No TV found."), modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!searching) TextButton(onClick = { com.nexa.tube.cast.Cast.discover(ctx) }, modifier = Modifier.padding(horizontal = 8.dp)) { Text(tr("আবার খুঁজুন", "Search again")) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CaptionSheet(n: NowPlaying, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.padding(bottom = 28.dp)) {
            SettingRow(Icons.Rounded.ClosedCaptionDisabled, tr("বন্ধ", "Off"), onClick = { PlayerController.selectCaption(null); onClose() })
            n.info?.captions.orEmpty().forEach { c ->
                SettingRow(Icons.Rounded.ClosedCaption, c.name + if (c.auto) tr(" (স্বয়ংক্রিয়)", " (auto)") else "", if (c.lang == n.captionLang) tr("চলছে", "Current") else null,
                    onClick = { PlayerController.selectCaption(c.lang); onClose() })
            }
        }
    }
}

// ---------------------------------------------------------------- music player

@Composable
private fun MusicPlayerBody(n: NowPlaying) {
    val prog by rememberProgress()
    val queue by PlayerController.queue.collectAsState()
    val idx by PlayerController.index.collectAsState()
    val lib by NexaApp.library.state.collectAsState()
    var tab by remember { mutableIntStateOf(0) } // 0 cover, 1 lyrics, 2 queue
    LaunchedEffect(tab, n.item.id) { if (tab == 1) PlayerController.loadLyrics() }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { Nav.playerExpanded.value = false }) { Icon(Icons.Rounded.KeyboardArrowDown, tr("ছোট করুন", "Minimise")) }
            Text(tr("এখন বাজছে", "NOW PLAYING"), style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 1.5.sp, fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            IconButton(onClick = { Nav.menuFor.value = n.item }) { Icon(Icons.Rounded.MoreVert, tr("আরও", "More")) }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            Pill(tr("গান", "Song"), tab == 0, { tab = 0 })
            Pill(tr("লিরিক্স", "Lyrics"), tab == 1, { tab = 1 })
            Pill(tr("কিউ", "Queue"), tab == 2, { tab = 2 })
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                0 -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Thumb(n.item.thumbnail, Modifier.fillMaxWidth(0.92f).aspectRatio(1f), corner = 16.dp)
                }
                1 -> LyricsView(n, prog.pos)
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    itemsIndexed(queue, key = { i, v -> "mq$i" + v.id }) { i, v ->
                        VideoRow(v, onClick = { PlayerController.playAt(i) }, onMenu = null, square = true, highlight = i == idx, trailing = {
                            Row {
                                if (i > 0 && i != idx) IconButton(onClick = { PlayerController.moveInQueue(i, i - 1) }) { Icon(Icons.Rounded.KeyboardArrowUp, tr("উপরে", "Up")) }
                                if (i != idx) IconButton(onClick = { PlayerController.removeFromQueue(i) }) { Icon(Icons.Rounded.Close, tr("সরান", "Remove")) }
                            }
                        })
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(n.item.title, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(n.item.channel.removeSuffix(" - Topic"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            val fav = lib.favorites.any { it.id == n.item.id }
            IconButton(onClick = { NexaApp.library.toggleFavorite(n.item) }) { Icon(if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, tr("প্রিয়", "Favourite"), tint = if (fav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
        }
        SeekBarSimple(prog)
        Row(Modifier.fillMaxWidth()) {
            Text(num(formatDuration(prog.pos / 1000)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text(num(formatDuration(prog.dur / 1000)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (!n.item.isMusic) PlayerController.reloadCurrent(audio = false) }) { Icon(Icons.Rounded.SmartDisplay, tr("ভিডিও", "Video"), tint = if (n.item.isMusic) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f) else MaterialTheme.colorScheme.onSurface) }
            IconButton(onClick = { PlayerController.previous() }) { Icon(Icons.Rounded.SkipPrevious, tr("আগেরটি", "Previous"), Modifier.size(36.dp)) }
            Box(Modifier.width(104.dp).height(68.dp).clip(RoundedCornerShape(34.dp)).background(MaterialTheme.colorScheme.primary).clickable { PlayerController.togglePlay() },
                contentAlignment = Alignment.Center) {
                if (n.loading || prog.buffering) CircularProgressIndicator(Modifier.size(28.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 3.dp)
                else Icon(if (prog.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, tr("চালান/থামান", "Play/Pause"), Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
            IconButton(onClick = { PlayerController.next() }) { Icon(Icons.Rounded.SkipNext, tr("পরেরটি", "Next"), Modifier.size(36.dp)) }
            IconButton(onClick = { Nav.playerExpanded.value = false; Nav.go(Screen.Equalizer) }) { Icon(Icons.Rounded.Equalizer, tr("ইকুয়ালাইজার", "Equalizer")) }
        }
        n.error?.let { Text(tr("চালানো যায়নি: ", "Couldn't play: ") + it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SeekBarSimple(prog: Progress) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val dur = prog.dur.coerceAtLeast(1)
    Slider(
        value = (dragging ?: (prog.pos.toFloat() / dur)).coerceIn(0f, 1f),
        onValueChange = { dragging = it },
        onValueChangeFinished = { dragging?.let { PlayerController.seekTo((it * dur).toLong()) }; dragging = null },
    )
}

@Composable
private fun LyricsView(n: NowPlaying, pos: Long) {
    val l = n.lyrics
    when {
        l == null -> Loading()
        l.synced.isEmpty() && l.plain == null -> EmptyState(Icons.Rounded.MusicNote, tr("লিরিক্স পাওয়া যায়নি", "No lyrics found"))
        l.synced.isEmpty() -> LazyColumn(Modifier.fillMaxSize()) { item { Text(l.plain!!, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(8.dp)) } }
        else -> {
            val state = rememberLazyListState()
            val cur = l.synced.indexOfLast { it.timeMs <= pos + 300 }.coerceAtLeast(0)
            LaunchedEffect(cur) { runCatching { state.animateScrollToItem((cur - 3).coerceAtLeast(0)) } }
            LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 40.dp)) {
                itemsIndexed(l.synced) { i, line ->
                    Text(
                        line.text.ifBlank { "♪" },
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = if (i == cur) FontWeight.Bold else FontWeight.Medium, fontSize = 22.sp),
                        color = if (i == cur) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth().clickable { PlayerController.seekTo(line.timeMs) }.padding(vertical = 8.dp),
                    )
                }
            }
        }
    }
}
