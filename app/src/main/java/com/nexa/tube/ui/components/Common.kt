package com.nexa.tube.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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

/** Solid rounded card on the theme's container colour (Flow-style). */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    corner: Dp = 16.dp,
    padding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(corner)
    CompositionLocalProvider(LocalContentColor provides cs.onSurface) {
        Column(
            modifier
                .clip(shape)
                .background(cs.surfaceContainer)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(padding),
            content = content,
        )
    }
}

/** Plain theme background with readable content colour. */
@Composable
fun GlassBackground(content: @Composable BoxScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    CompositionLocalProvider(LocalContentColor provides cs.onBackground) {
        Box(Modifier.fillMaxSize().background(cs.background), content = content)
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
        modifier = modifier.clip(RoundedCornerShape(4.dp)).background(color).padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

fun metaLine(v: VideoItem): String = listOfNotNull(
    v.channel.takeIf { it.isNotBlank() }, v.viewsText?.let { num(it) }, v.publishedText?.let { num(it) },
).joinToString(" • ")

/** Feed card like Flow / YouTube: edge-to-edge 16:9 thumbnail, avatar, two-line title, meta, menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoCard(v: VideoItem, onClick: () -> Unit, onMenu: () -> Unit, modifier: Modifier = Modifier, progress: Float? = null) {
    val cs = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onMenu).padding(bottom = 18.dp)) {
        Box {
            AsyncImage(
                model = v.thumbnail, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(cs.surfaceContainerHigh),
            )
            when {
                v.isLive -> Badge(tr("লাইভ", "LIVE"), Modifier.align(Alignment.BottomEnd).padding(8.dp), NexaRed)
                v.durationText != null -> Badge(num(v.durationText), Modifier.align(Alignment.BottomEnd).padding(8.dp))
            }
            if (progress != null && progress > 0.01f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.35f))) {
                Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(NexaRed))
            }
        }
        Row(Modifier.padding(start = 12.dp, top = 12.dp)) {
            Avatar(v.channelAvatar, v.channel, 36.dp)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(v.title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 22.sp),
                    color = cs.onBackground, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(metaLine(v), style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = onMenu, modifier = Modifier.size(40.dp)) { Icon(Icons.Rounded.MoreVert, tr("আরও", "More"), tint = cs.onBackground) }
        }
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

/** Flow / YouTube style filter chip: selected = inverted (white on dark, black on light). */
@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit, icon: ImageVector? = null) {
    val cs = MaterialTheme.colorScheme
    val bg = if (selected) cs.inverseSurface else cs.surfaceContainerHigh
    val fg = if (selected) cs.inverseOnSurface else cs.onSurface
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(bg).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null || selected) { Icon(if (selected && icon == null) Icons.Rounded.Check else icon!!, null, Modifier.size(16.dp), tint = fg); Spacer(Modifier.width(6.dp)) }
        Text(text, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = fg, maxLines = 1)
    }
}

/** Rounded action button under the player (like / dislike / save / download). */
@Composable
fun ActionPill(icon: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.clip(CircleShape).background(cs.surfaceContainerHigh).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, label, Modifier.size(20.dp), tint = if (active) cs.primary else cs.onSurface)
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = cs.onSurface, maxLines = 1)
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
        FilledTonalButton(onClick = onRetry) { Text(tr("আবার চেষ্টা করুন", "Try again")) }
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
        Box(Modifier.size(44.dp).clip(CircleShape).background(cs.surfaceContainerHighest), contentAlignment = Alignment.Center) {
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
