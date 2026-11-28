package com.nexa.tube.ui.components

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

/** Ember Glass card: frosted fill + hairline border (theme-aware). */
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
                .clip(shape)
                .background(g.glass)
                .border(1.dp, g.glassLine, shape)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(padding),
            content = content,
        )
    }
}

/** Theme background with the soft ember glow in the top-left corner. */
@Composable
fun GlassBackground(content: @Composable BoxScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    val g = LocalGlass.current
    CompositionLocalProvider(LocalContentColor provides cs.onBackground) {
        Box(Modifier.fillMaxSize().background(cs.background).drawBehind {
            drawRect(Brush.radialGradient(listOf(g.glow, Color.Transparent), center = Offset(0f, 0f), radius = size.width * 1.1f))
        }, content = content)
    }
}

/** Round frosted icon button (top bars). */
@Composable
fun GlassIconButton(icon: ImageVector, label: String, size: Dp = 38.dp, tint: Color? = null, onClick: () -> Unit) {
    val g = LocalGlass.current
    Box(
        Modifier.size(size).clip(CircleShape).background(g.glass).border(1.dp, g.glassLine, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, Modifier.size(size * 0.52f), tint = tint ?: MaterialTheme.colorScheme.onSurface) }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
fun Thumb(url: String?, modifier: Modifier = Modifier, corner: Dp = 12.dp, contentScale: ContentScale = ContentScale.Crop) {
    AsyncImage(
        model = url, contentDescription = null, contentScale = contentScale,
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
    val cs = MaterialTheme.colorScheme
    val g = LocalGlass.current
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
            .shadow(14.dp, shape, ambientColor = g.glow, spotColor = g.glow)
            .clip(shape).background(cs.surfaceContainerHigh)
            .combinedClickable(onClick = onClick, onLongClick = onMenu),
    ) {
        AsyncImage(
            model = v.thumbnail, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 10f),
        )
        when {
            v.isLive -> Badge(tr("লাইভ", "LIVE"), Modifier.align(Alignment.TopEnd).padding(12.dp), NexaRed)
            v.durationText != null -> Badge(num(v.durationText), Modifier.align(Alignment.TopEnd).padding(12.dp))
        }
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.84f))))
                .padding(start = 14.dp, end = 2.dp, top = 40.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(Modifier.border(2.dp, Color.White.copy(alpha = 0.85f), CircleShape)) { Avatar(v.channelAvatar, v.channel, 34.dp) }
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(v.title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 21.sp),
                    color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(metaLine(v), style = MaterialTheme.typography.bodySmall, color = Color(0xFFE2E4EC), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp))
            }
            IconButton(onClick = onMenu, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.MoreVert, tr("আরও", "More"), tint = Color.White) }
        }
        if (progress != null && progress > 0.01f) Box(Modifier.align(Alignment.BottomStart).padding(horizontal = 14.dp, vertical = 4.dp).fillMaxWidth().height(3.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.35f))) {
            Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(g.hGrad))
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

/** Ember capsule chip: frosted when idle, red → orange gradient with white text when selected. */
@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit, icon: ImageVector? = null) {
    val cs = MaterialTheme.colorScheme
    val g = LocalGlass.current
    val shape = RoundedCornerShape(50)
    val fg = if (selected) Color.White else cs.onSurface
    Row(
        Modifier.height(34.dp).clip(shape)
            .then(if (selected) Modifier.background(g.grad) else Modifier.background(g.glass).border(1.dp, g.glassLine, shape))
            .clickable(onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(16.dp), tint = fg); Spacer(Modifier.width(6.dp)) }
        Text(text, fontSize = 14.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, color = fg, maxLines = 1)
    }
}

/** Round frosted action button with its label underneath (like / dislike / download / save / share). */
@Composable
fun ActionPill(icon: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val g = LocalGlass.current
    Column(Modifier.width(62.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .then(if (active) Modifier.background(g.grad) else Modifier.background(g.glass).border(1.dp, g.glassLine, CircleShape)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, label, Modifier.size(22.dp), tint = if (active) Color.White else cs.onSurface) }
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
    EmptyState(Icons.Rounded.WifiOff, tr("লোড করা যায়নি", "Couldn't load"), message) {
        GradientButton(tr("আবার চেষ্টা করুন", "Try again"), onClick = onRetry)
    }
}

/** Library / settings row like Flow: round icon, title, grey subtitle, chevron when it opens something. */
@Composable
fun SettingRow(icon: ImageVector, title: String, subtitle: String? = null, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = cs.onSurface, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), color = cs.onSurface)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = cs.onSurfaceVariant)
        }
        when {
            trailing != null -> trailing()
            onClick != null -> Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = cs.onSurfaceVariant)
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
                checkedThumbColor = cs.onPrimary, checkedTrackColor = cs.primary,
                uncheckedThumbColor = cs.onSurfaceVariant, uncheckedTrackColor = cs.surfaceContainerHighest, uncheckedBorderColor = cs.outline,
            ),
        )
    }
}

@Composable
fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 8.dp))
    GlassCard(Modifier.padding(horizontal = 12.dp).fillMaxWidth(), corner = 22.dp, padding = PaddingValues(vertical = 6.dp), content = content)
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
