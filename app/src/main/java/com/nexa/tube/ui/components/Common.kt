package com.nexa.tube.ui.components

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import com.nexa.tube.ui.theme.LocalGlass
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.nexa.tube.data.VideoItem
import com.nexa.tube.ui.theme.NexaRed
import com.nexa.tube.util.num
import com.nexa.tube.util.tr

/**
 * The page content records itself into this state (Modifier.haze in Root); floating glass on top of
 * the page (top bar, tab bar, search button, mini player) blurs what is behind it. null = no live
 * page behind (sheets, the player) — glass then uses a translucent fill.
 */
val LocalHaze = staticCompositionLocalOf<HazeState?> { null }

/**
 * Makes the whole area of a floating bar a touch target of its own: Compose then stops hit-testing
 * there, so taps on the logo or on empty parts of the bar never reach the page scrolling behind it.
 * Events are only observed, not consumed, so the bar's own buttons and chips keep working normally.
 */
fun Modifier.consumeAllTouches(): Modifier = this.then(
    Modifier.pointerInput(Unit) {
        awaitPointerEventScope { while (true) awaitPointerEvent() }
    }
)

/** Real background blur works on Android 12 (API 31) and newer; older phones get a denser translucent tint. */
val blurSupported: Boolean get() = android.os.Build.VERSION.SDK_INT >= 31

/**
 * Liquid Glass surface: blurred backdrop (Android 12+) + tint + diagonal sheen + bright rim.
 * [tint] defaults to the floating-bar tint; [blur] = false for glass that sits inside the page.
 */
@Composable
fun Modifier.liquidGlass(
    shape: androidx.compose.ui.graphics.Shape,
    tint: Color? = null,
    blur: Boolean = true,
    elevation: Dp = 0.dp,
    rim: Boolean = true,
): Modifier {
    val g = LocalGlass.current
    val haze = LocalHaze.current
    val t = tint ?: g.barTint
    var m = this
    if (elevation > 0.dp) m = m.shadow(elevation, shape, ambientColor = g.shadow, spotColor = g.shadow)
    m = m.clip(shape)
    m = if (blur && haze != null) {
        // Fallback (no blur): a nearly opaque tint, so text under the glass never shows through.
        val dense = t.copy(alpha = maxOf(t.alpha, 0.93f))
        m.then(Modifier.hazeChildCompat(haze, t, dense))
    } else m.background(if (blur) t.copy(alpha = maxOf(t.alpha, 0.93f)) else t)
    val sheen = g.sheen
    m = m.drawBehind { drawRect(sheen) }
    if (rim) m = m.border(1.dp, g.rim, shape)
    return m
}

private fun Modifier.hazeChildCompat(state: HazeState, tint: Color, fallback: Color): Modifier =
    hazeChild(
        state,
        HazeStyle(
            backgroundColor = Color.Transparent,
            tints = listOf(HazeTint(tint)),
            blurRadius = 24.dp,
            noiseFactor = 0.06f,
            fallbackTint = HazeTint(fallback),
        ),
    ) { blurEnabled = blurSupported }

/** Liquid Glass card (inside the page): translucent fill + sheen + rim. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    corner: Dp = 18.dp,
    padding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val g = LocalGlass.current
    val shape = RoundedCornerShape(corner)
    CompositionLocalProvider(LocalContentColor provides cs.onSurface) {
        Column(
            modifier
                .liquidGlass(shape, tint = g.glass, blur = false)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(padding),
            content = content,
        )
    }
}

/** Theme background. [ambient] = the player's soft teal / ember / violet light behind the glass. */
@Composable
fun GlassBackground(ambient: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    val g = LocalGlass.current
    CompositionLocalProvider(LocalContentColor provides cs.onBackground) {
        Box(Modifier.fillMaxSize().background(cs.background).drawBehind {
            if (ambient) {
                drawRect(Brush.radialGradient(listOf(g.ambient1, Color.Transparent), center = Offset(0f, size.height * 0.40f), radius = size.width * 0.75f))
                drawRect(Brush.radialGradient(listOf(g.ambient2, Color.Transparent), center = Offset(size.width, size.height * 0.62f), radius = size.width * 0.72f))
                drawRect(Brush.radialGradient(listOf(g.ambient3, Color.Transparent), center = Offset(size.width * 0.3f, size.height * 0.95f), radius = size.width * 0.75f))
            } else {
                drawRect(Brush.radialGradient(listOf(g.glow, Color.Transparent), center = Offset(0f, 0f), radius = size.width * 1.1f))
            }
        }, content = content)
    }
}

/** Round glass icon button (top bar). [onVideo] = light glass over the video picture. */
@Composable
fun GlassIconButton(icon: ImageVector, label: String, size: Dp = 38.dp, tint: Color? = null, onVideo: Boolean = false, onClick: () -> Unit) {
    val g = LocalGlass.current
    val mod = if (onVideo) Modifier.size(size).clip(CircleShape).background(Color.White.copy(alpha = 0.16f))
        .drawBehind { drawRect(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.30f), Color.Transparent), end = Offset(this.size.width, this.size.height))) }
        .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.25f))), CircleShape)
        else Modifier.size(size).liquidGlass(CircleShape, tint = g.glass, blur = false)
    Box(mod.clickable(onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(size * 0.52f), tint = tint ?: if (onVideo) Color.White else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
fun Thumb(url: String?, modifier: Modifier = Modifier, corner: Dp = 12.dp, contentScale: ContentScale = ContentScale.Crop, fallback: String? = null) {
    // If the given image fails (e.g. a Shorts oardefault that doesn't exist), retry once with the standard YouTube thumbnail.
    var model by androidx.compose.runtime.remember(url, fallback) { androidx.compose.runtime.mutableStateOf(url ?: fallback) }
    AsyncImage(
        model = model, contentDescription = null, contentScale = contentScale,
        onError = { if (fallback != null && model != fallback) model = fallback },
        modifier = modifier.clip(RoundedCornerShape(corner)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
    )
}

@Composable
fun Avatar(url: String?, name: String, size: Dp = 36.dp) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.size(size).clip(CircleShape).background(cs.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        Text(name.trim().firstOrNull()?.uppercase() ?: "", color = cs.onSurface, fontWeight = FontWeight.SemiBold, fontSize = (size.value * 0.42f).sp)
        if (url != null) AsyncImage(url, null, Modifier.matchParentSize().clip(CircleShape), contentScale = ContentScale.Crop)
    }
}

/** Duration / LIVE label on a thumbnail: always white text on a dark (or red) chip. */
@Composable
fun Badge(text: String, modifier: Modifier = Modifier, color: Color = Color.Black.copy(alpha = 0.8f)) {
    Text(
        text, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium,
        modifier = modifier.clip(RoundedCornerShape(6.dp)).background(color).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

fun metaLine(v: VideoItem): String = listOfNotNull(
    v.channel.takeIf { it.isNotBlank() }, v.viewsText?.let { num(it) }, v.publishedText?.let { num(it) },
).joinToString(" • ")

/** Ember feed card: large rounded thumbnail with the title, avatar and meta laid over a dark fade. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoCard(v: VideoItem, onClick: () -> Unit, onMenu: () -> Unit, modifier: Modifier = Modifier, progress: Float? = null) {
    // Like original YouTube: no card/box per video — thumbnail (small rounded corners), then avatar + title + meta.
    val cs = MaterialTheme.colorScheme
    val g = LocalGlass.current
    Column(modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onMenu).padding(bottom = 18.dp)) {
        Box(Modifier.padding(horizontal = 12.dp).fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHigh)) {
            AsyncImage(model = v.thumbnail, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            when {
                v.isLive -> Badge(tr("লাইভ", "LIVE"), Modifier.align(Alignment.BottomEnd).padding(8.dp), NexaRed)
                v.durationText != null -> Badge(num(v.durationText), Modifier.align(Alignment.BottomEnd).padding(8.dp))
            }
            if (progress != null && progress > 0.01f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.35f))) {
                Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(g.hGrad))
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 2.dp, top = 10.dp), verticalAlignment = Alignment.Top) {
            Avatar(v.channelAvatar, v.channel, 36.dp)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(v.title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.5.sp, lineHeight = 21.sp),
                    color = cs.onBackground, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(metaLine(v), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp))
            }
            IconButton(onClick = onMenu, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.MoreVert, tr("আরও", "More"), tint = cs.onBackground) }
        }
    }
}

/** "Continue watching" card for horizontal rows: rounded thumbnail with a gradient progress line. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoCardMiniEmber(v: VideoItem, progress: Float, width: Dp = 200.dp, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val g = LocalGlass.current
    Column(Modifier.width(width).clickable(onClick = onClick)) {
        Box(Modifier.clip(RoundedCornerShape(16.dp))) {
            AsyncImage(v.thumbnail, null, Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(cs.surfaceContainerHigh), contentScale = ContentScale.Crop)
            if (progress > 0.01f) Box(Modifier.align(Alignment.BottomStart).padding(horizontal = 10.dp, vertical = 8.dp).fillMaxWidth().height(3.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.35f))) {
                Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(g.hGrad))
            }
        }
        Text(v.title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium, lineHeight = 19.sp), color = cs.onBackground,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        if (v.channel.isNotBlank()) Text(v.channel, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1)
    }
}

/** Compact row: thumbnail on the left (related videos, lists). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoRow(
    v: VideoItem, onClick: () -> Unit, onMenu: (() -> Unit)?, modifier: Modifier = Modifier,
    square: Boolean = false, highlight: Boolean = false, trailing: (@Composable () -> Unit)? = null,
    progress: Float? = null,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth()
            .background(if (highlight) cs.surfaceContainerHigh else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onMenu)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = if (square) Alignment.CenterVertically else Alignment.Top,
    ) {
        Box {
            Thumb(v.thumbnail, if (square) Modifier.size(56.dp) else Modifier.width(160.dp).aspectRatio(16f / 9f), corner = if (square) 8.dp else 10.dp)
            if (!square && v.durationText != null) Badge(num(v.durationText), Modifier.align(Alignment.BottomEnd).padding(5.dp))
            if (progress != null && progress > 0.01f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.35f))) {
                Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(NexaRed))
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, top = if (square) 0.dp else 2.dp)) {
            Text(v.title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp),
                color = cs.onBackground, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            if (square) {
                Text(listOfNotNull(v.channel.takeIf { it.isNotBlank() }, v.durationText?.let { num(it) }).joinToString(" • "),
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                if (v.channel.isNotBlank()) Text(v.channel, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val m = listOfNotNull(v.viewsText?.let { num(it) }, v.publishedText?.let { num(it) }).joinToString(" • ")
                if (m.isNotEmpty()) Text(m, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing?.invoke()
        if (onMenu != null && trailing == null) IconButton(onClick = onMenu, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Rounded.MoreVert, tr("আরও", "More"), tint = cs.onBackground)
        }
    }
}

/** Liquid Glass chip: clear glass when idle; soft red → orange tinted glass with red text when selected. */
@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit, icon: ImageVector? = null) {
    val cs = MaterialTheme.colorScheme
    val g = LocalGlass.current
    val shape = RoundedCornerShape(50)
    val fg = if (selected) g.accent else cs.onSurface
    Row(
        Modifier.height(34.dp)
            .then(if (selected) Modifier.clip(shape).background(g.selGrad).border(1.dp, g.selLine, shape) else Modifier.liquidGlass(shape, tint = g.glass, blur = false))
            .clickable(onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(16.dp), tint = fg); Spacer(Modifier.width(6.dp)) }
        Text(text, fontSize = 14.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, color = fg, maxLines = 1)
    }
}

/** Round frosted action button with its label underneath (like / dislike / download / save / share). */
@Composable
fun ActionPill(icon: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val g = LocalGlass.current
    Column(Modifier.width(62.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(50.dp)
                .then(if (active) Modifier.clip(CircleShape).background(g.selGrad).border(1.dp, g.selLine, CircleShape) else Modifier.liquidGlass(CircleShape, tint = g.glass, blur = false)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, label, Modifier.size(22.dp), tint = if (active) g.accent else cs.onSurface) }
        Text(label, style = MaterialTheme.typography.labelSmall, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, subtitle: String? = null, action: (@Composable () -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(cs.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = cs.onSurface, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = cs.onBackground, textAlign = TextAlign.Center)
        if (subtitle != null) {
            Spacer(Modifier.height(6.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        if (action != null) { Spacer(Modifier.height(14.dp)); action() }
    }
}

@Composable
fun Loading(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(strokeWidth = 3.dp, color = MaterialTheme.colorScheme.primary) }
}

@Composable
fun ErrorBox(message: String, onRetry: () -> Unit) {
    // 1.0.4: retries by itself — once a few seconds after the error, and again the moment the network comes back.
    val online by com.nexa.tube.util.Net.online.collectAsState()
    val retry by rememberUpdatedState(onRetry)
    var autoTried by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (!autoTried) { kotlinx.coroutines.delay(3000); autoTried = true; if (com.nexa.tube.util.Net.check()) retry() } }
    var wasOffline by remember { mutableStateOf(!online) }
    LaunchedEffect(online) { if (!online) wasOffline = true else if (wasOffline) { wasOffline = false; retry() } }
    EmptyState(if (online) Icons.Rounded.CloudOff else Icons.Rounded.WifiOff, tr("লোড করা যায়নি", "Couldn't load"), message) {
        GradientButton(tr("আবার চেষ্টা করুন", "Try again"), onClick = onRetry)
    }
}

/** Library / settings row like Flow: round icon, title, grey subtitle, chevron when it opens something. */
/** Colour of a settings icon chip — picked from the icon's name so every row keeps the same colour. */
private val chipPalette = listOf(
    Color(0xFFFF3B30), Color(0xFFFF7A1A), Color(0xFF2F7CF6), Color(0xFF22A45D),
    Color(0xFF8E5CF7), Color(0xFFE5408A), Color(0xFF12A3B5), Color(0xFFE0A100),
)
fun chipColor(icon: ImageVector): Color = chipPalette[(icon.name.hashCode() and 0x7fffffff) % chipPalette.size]

/** One clean row of a grouped list (One UI / iOS style): round coloured icon chip, title, short subtitle, trailing. */
@Composable
fun SettingRow(icon: ImageVector, title: String, subtitle: String? = null, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = 14.dp, end = 12.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(chipColor(icon)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(19.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium, fontSize = 15.5.sp), color = cs.onSurface)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp), color = cs.onSurfaceVariant, maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        when {
            trailing != null -> trailing()
            onClick != null -> Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = cs.onSurfaceVariant.copy(alpha = 0.7f))
        }
    }
}

@Composable
fun SwitchRow(icon: ImageVector, title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    SettingRow(icon, title, subtitle, onClick = { onChange(!checked) }) {
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White, checkedTrackColor = cs.primary, checkedBorderColor = Color.Transparent,
                uncheckedThumbColor = cs.onSurfaceVariant, uncheckedTrackColor = cs.surfaceContainerHighest, uncheckedBorderColor = cs.outline,
            ),
        )
    }
}

/** A section: small muted title, then ONE rounded glass surface with all rows and thin inset dividers between them. */
@Composable
fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    val g = LocalGlass.current
    val cs = MaterialTheme.colorScheme
    Text(title.uppercase(), style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp),
        color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 28.dp, top = 22.dp, bottom = 8.dp))
    val shape = RoundedCornerShape(20.dp)
    val line = g.glassLine
    val inset = with(androidx.compose.ui.platform.LocalDensity.current) { 62.dp.toPx() }
    val stroke = with(androidx.compose.ui.platform.LocalDensity.current) { 0.8.dp.toPx() }
    val ys = remember { mutableListOf<Int>() }
    Column(Modifier.padding(horizontal = 14.dp).fillMaxWidth().liquidGlass(shape, tint = g.glass, blur = false)) {
        val scope = this
        androidx.compose.ui.layout.Layout(
            content = { scope.content() },
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).drawWithContent {
                drawContent()
                ys.forEach { y -> drawLine(line, androidx.compose.ui.geometry.Offset(inset, y.toFloat()), androidx.compose.ui.geometry.Offset(size.width, y.toFloat()), stroke) }
            },
        ) { ms, c ->
            val ps = ms.map { it.measure(c.copy(minHeight = 0)) }
            val h = ps.sumOf { it.height }
            ys.clear()
            layout(c.maxWidth, h) {
                var y = 0
                ps.forEachIndexed { i, p -> p.place(0, y); y += p.height; if (i < ps.size - 1 && p.height > 0) ys.add(y) }
            }
        }
    }
}
/** Filled pill button on the red → orange gradient (white text). */
@Composable
fun GradientButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, onClick: () -> Unit) {
    val g = LocalGlass.current
    Row(
        modifier.height(40.dp).clip(RoundedCornerShape(50)).background(g.grad).clickable(onClick = onClick).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(18.dp), tint = Color.White); Spacer(Modifier.width(8.dp)) }
        Text(text, color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}
