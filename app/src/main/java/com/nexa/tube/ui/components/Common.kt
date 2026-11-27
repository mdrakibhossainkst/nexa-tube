package com.nexa.tube.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.nexa.tube.data.VideoItem
import com.nexa.tube.ui.theme.LocalGlass
import com.nexa.tube.util.num
import com.nexa.tube.util.tr

/** Light "glass" card: translucent surface, hairline border, soft corners. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    corner: Dp = 20.dp,
    padding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val g = LocalGlass.current
    val shape = RoundedCornerShape(corner)
    Column(
        modifier
            .clip(shape)
            .background(g.card)
            .border(BorderStroke(1.dp, g.cardBorder), shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(padding),
        content = content,
    )
}

@Composable
fun GlassBackground(content: @Composable BoxScope.() -> Unit) {
    val g = LocalGlass.current
    val accent = MaterialTheme.colorScheme.primary
    Box(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(g.bgTop, g.bgBottom)))
            .background(Brush.radialGradient(listOf(accent.copy(alpha = if (g.isDark) 0.10f else 0.07f), Color.Transparent), radius = 1100f)),
        content = content,
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
fun Thumb(url: String?, modifier: Modifier = Modifier, corner: Dp = 14.dp, contentScale: ContentScale = ContentScale.Crop) {
    AsyncImage(
        model = url, contentDescription = null, contentScale = contentScale,
        modifier = modifier.clip(RoundedCornerShape(corner)).background(MaterialTheme.colorScheme.surfaceVariant),
    )
}

@Composable
fun Badge(text: String, modifier: Modifier = Modifier, color: Color = Color.Black.copy(alpha = 0.72f)) {
    Text(
        text, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
        modifier = modifier.clip(RoundedCornerShape(6.dp)).background(color).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

fun metaLine(v: VideoItem): String = listOfNotNull(
    v.channel.takeIf { it.isNotBlank() }, v.viewsText?.let { num(it) }, v.publishedText?.let { num(it) },
).joinToString(" · ")

/** Large card: 16:9 thumbnail on top, text below. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoCard(v: VideoItem, onClick: () -> Unit, onMenu: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onMenu).padding(horizontal = 14.dp, vertical = 8.dp)) {
        Box {
            Thumb(v.thumbnail, Modifier.fillMaxWidth().aspectRatio(16f / 9f), corner = 18.dp)
            when {
                v.isLive -> Badge(tr("লাইভ", "LIVE"), Modifier.align(Alignment.BottomEnd).padding(8.dp), Color(0xFFE5303B))
                v.durationText != null -> Badge(num(v.durationText), Modifier.align(Alignment.BottomEnd).padding(8.dp))
            }
        }
        Row(Modifier.padding(top = 10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(v.title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(3.dp))
                Text(metaLine(v), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = onMenu, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.MoreVert, tr("আরও", "More"), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** Compact row: small thumbnail on the left. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoRow(
    v: VideoItem, onClick: () -> Unit, onMenu: (() -> Unit)?, modifier: Modifier = Modifier,
    square: Boolean = false, highlight: Boolean = false, trailing: (@Composable () -> Unit)? = null,
    progress: Float? = null,
) {
    Row(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (highlight) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onMenu)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Thumb(v.thumbnail, if (square) Modifier.size(56.dp) else Modifier.width(140.dp).aspectRatio(16f / 9f), corner = 12.dp)
            if (!square && v.durationText != null) Badge(num(v.durationText), Modifier.align(Alignment.BottomEnd).padding(4.dp))
            if (progress != null && progress > 0.01f) {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).padding(horizontal = 6.dp),
                )
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(v.title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(
                if (square) listOfNotNull(v.channel.takeIf { it.isNotBlank() }, v.durationText?.let { num(it) }).joinToString(" · ") else metaLine(v),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        trailing?.invoke()
        if (onMenu != null && trailing == null) IconButton(onClick = onMenu, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Rounded.MoreVert, tr("আরও", "More"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit, icon: ImageVector? = null) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.clip(CircleShape)
            .background(if (selected) cs.primary else cs.surfaceVariant.copy(alpha = 0.7f))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(16.dp), tint = if (selected) cs.onPrimary else cs.onSurfaceVariant); Spacer(Modifier.width(6.dp)) }
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (selected) cs.onPrimary else cs.onSurface)
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, subtitle: String? = null, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (subtitle != null) {
            Spacer(Modifier.height(6.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
        if (action != null) { Spacer(Modifier.height(14.dp)); action() }
    }
}

@Composable
fun Loading(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(strokeWidth = 3.dp) }
}

@Composable
fun ErrorBox(message: String, onRetry: () -> Unit) {
    EmptyState(Icons.Rounded.WifiOff, tr("লোড করা যায়নি", "Couldn't load"), message) {
        FilledTonalButton(onClick = onRetry) { Text(tr("আবার চেষ্টা করুন", "Try again")) }
    }
}

@Composable
fun SettingRow(icon: ImageVector, title: String, subtitle: String? = null, onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing?.invoke()
    }
}

@Composable
fun SwitchRow(icon: ImageVector, title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingRow(icon, title, subtitle, onClick = { onChange(!checked) }) { Switch(checked = checked, onCheckedChange = onChange) }
}

@Composable
fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 20.dp, top = 18.dp, bottom = 6.dp))
    GlassCard(Modifier.padding(horizontal = 14.dp).fillMaxWidth(), padding = PaddingValues(vertical = 4.dp), content = content)
}
