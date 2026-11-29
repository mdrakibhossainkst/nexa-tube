package com.nexa.tube.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nexa.tube.data.Palette
import com.nexa.tube.data.ThemeMode

/**
 * NexaTube "Liquid Glass" look (owner's FINAL pick for 1.0.1, 2026-11-28):
 *  - near-black dark (#07080D) / soft grey-white light (#F3F4F8)
 *  - real frosted glass (background blur on Android 12+, translucent fallback on older phones) for
 *    the top bar, the floating tab bar, the round search button and the floating mini player
 *  - glass rim: bright top highlight + hairline border + soft diagonal sheen
 *  - selected chip / tab = soft red → orange tinted glass with red text (not a solid block)
 * White text on the solid gradient (#D3123A → #C2410C, Subscribe button) is ≥ 4.6:1.
 */
data class Accent(val dark: Color, val light: Color, val g1: Color, val g2: Color)

fun accentOf(p: Palette): Accent = when (p) {
    Palette.CORAL -> Accent(Color(0xFFFF3D5A), Color(0xFFD3123A), Color(0xFFD3123A), Color(0xFFC2410C))   // Ember (default)
    Palette.OCEAN -> Accent(Color(0xFF6CA8FF), Color(0xFF1957C9), Color(0xFF1957C9), Color(0xFF0E6E8C))
    Palette.FOREST -> Accent(Color(0xFF4CD39A), Color(0xFF0E7A55), Color(0xFF0E7A55), Color(0xFF2F6B12))
    Palette.LAVENDER -> Accent(Color(0xFFB39DFF), Color(0xFF5B3FD0), Color(0xFF5B3FD0), Color(0xFF8E2FB0))
    Palette.SUNSET -> Accent(Color(0xFFFFA45C), Color(0xFFB0480C), Color(0xFFB0480C), Color(0xFFB4162E))
}

/** Brand red for marks that stay red in every theme (LIVE badge, logo). */
val NexaRed = Color(0xFFE5191F)

/**
 * Ember Glass tokens. [glass] = frosted card / chip / bar fill, [glassLine] = its 1 dp border,
 * [grad] = the red → orange accent gradient (white text on it), [glow] = soft accent glow.
 */
data class Glass(
    val bgTop: Color, val bgBottom: Color, val card: Color, val cardBorder: Color, val bar: Color, val isDark: Boolean,
    val glass: Color = card, val glassLine: Color = cardBorder, val glow: Color = Color.Transparent,
    val g1: Color = NexaRed, val g2: Color = NexaRed, val accent: Color = NexaRed,
    /** Liquid Glass: tint over the blur for the top bar / floating bars, rim highlight, sheen, shadow. */
    val topTint: Color = bar, val barTint: Color = bar, val rimHi: Color = cardBorder,
    val sheenTop: Color = Color.Transparent, val sheenBottom: Color = Color.Transparent, val shadow: Color = Color.Black.copy(alpha = 0.3f),
    val selTint1: Color = Color.Transparent, val selTint2: Color = Color.Transparent, val selLine: Color = accent,
    val ambient1: Color = Color.Transparent, val ambient2: Color = Color.Transparent, val ambient3: Color = Color.Transparent,
) {
    val grad: Brush get() = Brush.linearGradient(listOf(g1, g2), start = Offset(0f, 0f), end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY))
    val hGrad: Brush get() = Brush.horizontalGradient(listOf(g1, g2))
    /** Selected chip / tab: soft tinted glass. */
    val selGrad: Brush get() = Brush.linearGradient(listOf(selTint1, selTint2), start = Offset(0f, 0f), end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY))
    /** Diagonal glass sheen drawn over the blurred fill. */
    val sheen: Brush get() = Brush.linearGradient(
        0f to sheenTop, 0.45f to sheenTop.copy(alpha = sheenTop.alpha * 0.1f), 0.7f to Color.Transparent, 1f to sheenBottom,
        start = Offset(0f, 0f), end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY),
    )
    /** Glass rim: bright at the top, hairline below. */
    val rim: Brush get() = Brush.verticalGradient(listOf(rimHi, glassLine, glassLine))
}

val LocalGlass = staticCompositionLocalOf { Glass(Color.White, Color.White, Color(0xFFF2F2F2), Color(0xFFE0E0E0), Color.White, false) }

/**
 * App font "NexaTube Sans": Outfit (OFL) for Latin + Noto Sans Bengali (OFL, the standard Bengali font) merged into one
 * font file per weight, bundled in res/font. Same look on every phone (Samsung font styles can't replace
 * it) and Bengali titles / the Bengali option render cleanly with matching weights.
 */
val NexaFont: FontFamily = FontFamily(
    androidx.compose.ui.text.font.Font(com.nexa.tube.R.font.nexa_regular, FontWeight.Normal),
    // 1.0.6: the separate Medium file is gone (lighter app); Medium text uses the SemiBold file, which looks almost the same.
    androidx.compose.ui.text.font.Font(com.nexa.tube.R.font.nexa_semibold, FontWeight.Medium),
    androidx.compose.ui.text.font.Font(com.nexa.tube.R.font.nexa_semibold, FontWeight.SemiBold),
    androidx.compose.ui.text.font.Font(com.nexa.tube.R.font.nexa_bold, FontWeight.Bold),
)

private fun nexaTypography(f: FontFamily): Typography {
    val m = Typography()
    return Typography(
        displayLarge = m.displayLarge.copy(fontFamily = f),
        displayMedium = m.displayMedium.copy(fontFamily = f),
        displaySmall = m.displaySmall.copy(fontFamily = f),
        headlineLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.3).sp),
        headlineMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.3).sp),
        headlineSmall = TextStyle(fontFamily = f, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp),
        titleLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 25.sp),
        titleMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 23.sp),
        titleSmall = TextStyle(fontFamily = f, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 21.sp),
        bodyLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 22.sp),
        bodyMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = TextStyle(fontFamily = f, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp),
        labelLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
        labelMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
        labelSmall = TextStyle(fontFamily = f, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp),
    )
}

@Composable
fun isAppDark(mode: ThemeMode): Boolean = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.DARK -> true; ThemeMode.LIGHT -> false }

@Composable
fun NexaTheme(mode: ThemeMode, palette: Palette, content: @Composable () -> Unit) {
    val dark = isAppDark(mode)
    val a = accentOf(palette)
    val scheme = if (dark) darkColorScheme(
        primary = a.dark, onPrimary = Color(0xFF140406),
        primaryContainer = Color(0xFF2A1C26), onPrimaryContainer = Color(0xFFF4F5FA),
        secondary = Color(0xFFD9DCE8), onSecondary = Color(0xFF0B0D14),
        secondaryContainer = Color(0xFF232736), onSecondaryContainer = Color(0xFFF4F5FA),
        tertiary = Color(0xFFFF8A3D), onTertiary = Color(0xFF140406),
        background = Color(0xFF07080D), onBackground = Color(0xFFF5F6FB),
        surface = Color(0xFF07080D), onSurface = Color(0xFFF5F6FB),
        surfaceVariant = Color(0xFF1A1C28), onSurfaceVariant = Color(0xFFAEB3C4),
        surfaceTint = Color.Transparent,
        surfaceContainerLowest = Color(0xFF07080D), surfaceContainerLow = Color(0xFF12141D),
        surfaceContainer = Color(0xFF171A24), surfaceContainerHigh = Color(0xFF1F2330), surfaceContainerHighest = Color(0xFF282C3B),
        surfaceBright = Color(0xFF282C3B), surfaceDim = Color(0xFF07080D),
        inverseSurface = Color(0xFFF4F5FA), inverseOnSurface = Color(0xFF0B0D14), inversePrimary = a.light,
        outline = Color(0xFF5A6075), outlineVariant = Color(0xFF262A38),
        error = Color(0xFFFF6B6B), onError = Color(0xFF1A0000),
        scrim = Color.Black,
    ) else lightColorScheme(
        primary = a.light, onPrimary = Color.White,
        primaryContainer = Color(0xFFFBE3E7), onPrimaryContainer = Color(0xFF10121A),
        secondary = Color(0xFF2A2E3B), onSecondary = Color.White,
        secondaryContainer = Color(0xFFE6E8F0), onSecondaryContainer = Color(0xFF10121A),
        tertiary = Color(0xFFD9420F), onTertiary = Color.White,
        background = Color(0xFFF3F4F8), onBackground = Color(0xFF0E1018),
        surface = Color(0xFFF3F4F8), onSurface = Color(0xFF0E1018),
        surfaceVariant = Color(0xFFE8EAF1), onSurfaceVariant = Color(0xFF4F5568),
        surfaceTint = Color.Transparent,
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFAFAFD),
        surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFEDEEF4), surfaceContainerHighest = Color(0xFFE4E6EE),
        surfaceBright = Color.White, surfaceDim = Color(0xFFE4E6EE),
        inverseSurface = Color(0xFF10121A), inverseOnSurface = Color.White, inversePrimary = a.dark,
        outline = Color(0xFF9096A8), outlineVariant = Color(0xFFDDE0E9),
        error = Color(0xFFC62828), onError = Color.White,
        scrim = Color.Black,
    )
    val glass = if (dark) Glass(
        bgTop = Color(0xFF07080D), bgBottom = Color(0xFF07080D), card = Color(0xFF161823), cardBorder = Color(0x38FFFFFF),
        bar = Color(0xF0161822), isDark = true,
        // in-content glass (cards, chips, round buttons): translucent fill over the dark page
        glass = Color(0x991A1C28), glassLine = Color(0x2EFFFFFF), glow = a.dark.copy(alpha = 0.16f),
        g1 = a.g1, g2 = a.g2, accent = a.dark,
        topTint = Color(0xBD090A10), barTint = Color(0x99161822), rimHi = Color(0x61FFFFFF),
        sheenTop = Color(0x38FFFFFF), sheenBottom = Color(0x14FFFFFF), shadow = Color(0x73000000),
        selTint1 = Color(0x57FF2D55), selTint2 = Color(0x42FF8A3D), selLine = Color(0x8CFF786E),
        ambient1 = Color(0x731F9AA6), ambient2 = Color(0x61FF5A3C), ambient3 = Color(0x667A5BD6),
    ) else Glass(
        bgTop = Color(0xFFF3F4F8), bgBottom = Color(0xFFF3F4F8), card = Color.White, cardBorder = Color(0xD9FFFFFF),
        bar = Color(0xF5FAFAFD), isDark = false,
        glass = Color(0xB3FFFFFF), glassLine = Color(0x1A0E1018), glow = a.light.copy(alpha = 0.10f),
        g1 = a.g1, g2 = a.g2, accent = a.light,
        topTint = Color(0xCCF6F7FB), barTint = Color(0x9EFAFAFD), rimHi = Color(0xF2FFFFFF),
        sheenTop = Color(0xBFFFFFFF), sheenBottom = Color(0x59FFFFFF), shadow = Color(0x2E141828),
        selTint1 = Color(0x29D3123A), selTint2 = Color(0x1FD9420F), selLine = Color(0x59D3123A),
        ambient1 = Color(0x4D1F9AA6), ambient2 = Color(0x3DFF6E50), ambient3 = Color(0x3D7A5BD6),
    )
    CompositionLocalProvider(LocalGlass provides glass) {
        MaterialTheme(
            colorScheme = scheme, typography = nexaTypography(NexaFont),
            shapes = Shapes(
                extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp),
                medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(28.dp),
            ),
        ) {
            // Every screen inherits readable text colour from here.
            Surface(color = scheme.background, contentColor = scheme.onBackground, content = content)
        }
    }
}
