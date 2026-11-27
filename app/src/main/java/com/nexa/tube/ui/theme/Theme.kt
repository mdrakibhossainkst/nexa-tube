package com.nexa.tube.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import com.nexa.tube.data.Palette
import com.nexa.tube.data.ThemeMode

/** NexaTube's own palettes: one accent each, soft neutral surfaces, glass tints. */
data class Accent(val primary: Color, val primaryDark: Color, val secondary: Color)

fun accentOf(p: Palette): Accent = when (p) {
    Palette.CORAL -> Accent(Color(0xFFE5303B), Color(0xFFFF6B6F), Color(0xFFFF9F7A))
    Palette.OCEAN -> Accent(Color(0xFF2563EB), Color(0xFF6E9BFF), Color(0xFF22B8CF))
    Palette.FOREST -> Accent(Color(0xFF15936A), Color(0xFF4FD3A0), Color(0xFF8BC34A))
    Palette.LAVENDER -> Accent(Color(0xFF7056E8), Color(0xFFA996FF), Color(0xFFE879F9))
    Palette.SUNSET -> Accent(Color(0xFFEA6A1F), Color(0xFFFFA05C), Color(0xFFF5B83D))
}

data class Glass(val bgTop: Color, val bgBottom: Color, val card: Color, val cardBorder: Color, val bar: Color, val isDark: Boolean)

val LocalGlass = staticCompositionLocalOf { Glass(Color.White, Color.White, Color.White, Color.LightGray, Color.White, false) }

@Composable
fun NexaTheme(mode: ThemeMode, palette: Palette, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.DARK -> true; ThemeMode.LIGHT -> false }
    val a = accentOf(palette)
    val scheme = if (dark) darkColorScheme(
        primary = a.primaryDark, onPrimary = Color(0xFF14080A),
        primaryContainer = a.primaryDark.copy(alpha = 0.22f), onPrimaryContainer = Color(0xFFF2F2F5),
        secondary = a.secondary, onSecondary = Color(0xFF101014),
        background = Color(0xFF0E1014), onBackground = Color(0xFFEDEEF2),
        surface = Color(0xFF15181E), onSurface = Color(0xFFEDEEF2),
        surfaceVariant = Color(0xFF20242C), onSurfaceVariant = Color(0xFFA9AEBA),
        surfaceContainer = Color(0xFF1A1D24), surfaceContainerHigh = Color(0xFF222630), surfaceContainerHighest = Color(0xFF2A2F3A),
        surfaceContainerLow = Color(0xFF15181E), surfaceContainerLowest = Color(0xFF0E1014),
        outline = Color(0xFF3A3F4B), outlineVariant = Color(0xFF2A2E37),
        error = Color(0xFFFF6B6B),
    ) else lightColorScheme(
        primary = a.primary, onPrimary = Color.White,
        primaryContainer = a.primary.copy(alpha = 0.12f), onPrimaryContainer = Color(0xFF1A1C22),
        secondary = a.secondary, onSecondary = Color.White,
        background = Color(0xFFF5F6F8), onBackground = Color(0xFF15171C),
        surface = Color(0xFFFFFFFF), onSurface = Color(0xFF15171C),
        surfaceVariant = Color(0xFFEDEFF3), onSurfaceVariant = Color(0xFF5B6170),
        surfaceContainer = Color(0xFFF0F2F5), surfaceContainerHigh = Color(0xFFE9ECF0), surfaceContainerHighest = Color(0xFFE2E5EA),
        surfaceContainerLow = Color(0xFFF7F8FA), surfaceContainerLowest = Color.White,
        outline = Color(0xFFCBD0D8), outlineVariant = Color(0xFFE1E4EA),
        error = Color(0xFFD32F2F),
    )
    val glass = if (dark) Glass(
        bgTop = Color(0xFF12151B), bgBottom = Color(0xFF0B0D11),
        card = Color(0xFFFFFFFF).copy(alpha = 0.06f), cardBorder = Color.White.copy(alpha = 0.08f),
        bar = Color(0xFF12151B).copy(alpha = 0.86f), isDark = true,
    ) else Glass(
        bgTop = Color(0xFFFAFBFC), bgBottom = Color(0xFFF1F3F6),
        card = Color.White.copy(alpha = 0.78f), cardBorder = Color(0xFF15171C).copy(alpha = 0.06f),
        bar = Color.White.copy(alpha = 0.88f), isDark = false,
    )
    val base = Typography()
    val type = base.copy(
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
        bodyMedium = base.bodyMedium.copy(lineHeight = 20.sp),
        labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium),
    )
    CompositionLocalProvider(LocalGlass provides glass) {
        MaterialTheme(colorScheme = scheme, typography = type, shapes = Shapes(
            extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
            small = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
            medium = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
            large = androidx.compose.foundation.shape.RoundedCornerShape(22.dp),
            extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
        ), content = content)
    }
}
