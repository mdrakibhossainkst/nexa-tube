package com.nexa.tube.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nexa.tube.data.Palette
import com.nexa.tube.data.ThemeMode

/**
 * NexaTube look: a clean YouTube-style Material 3 theme (Flow-like). Neutral
 * near-black / white surfaces, grey secondary text and one accent colour per
 * palette. Every text/background pair here was checked for at least 4.5:1
 * contrast in both dark and light mode.
 */
data class Accent(val dark: Color, val light: Color)

fun accentOf(p: Palette): Accent = when (p) {
    Palette.CORAL -> Accent(Color(0xFFFF5C57), Color(0xFFC4141B))      // NexaTube red (default)
    Palette.OCEAN -> Accent(Color(0xFF6CA8FF), Color(0xFF1957C9))
    Palette.FOREST -> Accent(Color(0xFF4CD39A), Color(0xFF0E7A55))
    Palette.LAVENDER -> Accent(Color(0xFFB39DFF), Color(0xFF5B3FD0))
    Palette.SUNSET -> Accent(Color(0xFFFFA45C), Color(0xFFB0480C))
}

/** Brand red for marks that stay red in every theme (LIVE badge, logo). */
val NexaRed = Color(0xFFE5191F)

/** Solid theme-aware colours (the old translucent "glass" look is gone). */
data class Glass(val bgTop: Color, val bgBottom: Color, val card: Color, val cardBorder: Color, val bar: Color, val isDark: Boolean)

val LocalGlass = staticCompositionLocalOf { Glass(Color.White, Color.White, Color(0xFFF2F2F2), Color(0xFFE0E0E0), Color.White, false) }

/**
 * App font: Roboto is bundled inside the app (res/font, SIL OFL 1.1), so the English UI looks the same
 * on every phone — some phones (e.g. Samsung with a custom font style) would otherwise show their own
 * handwritten-style system font. Scripts Roboto does not cover (Bengali, Hindi, …) fall back to the
 * phone's own font for those letters automatically.
 */
val NexaFont: FontFamily = FontFamily(
    androidx.compose.ui.text.font.Font(com.nexa.tube.R.font.roboto_regular, FontWeight.Normal),
    androidx.compose.ui.text.font.Font(com.nexa.tube.R.font.roboto_medium, FontWeight.Medium),
    androidx.compose.ui.text.font.Font(com.nexa.tube.R.font.roboto_semibold, FontWeight.SemiBold),
    androidx.compose.ui.text.font.Font(com.nexa.tube.R.font.roboto_bold, FontWeight.Bold),
)

private fun nexaTypography(f: FontFamily): Typography {
    val m = Typography()
    return Typography(
        displayLarge = m.displayLarge.copy(fontFamily = f),
        displayMedium = m.displayMedium.copy(fontFamily = f),
        displaySmall = m.displaySmall.copy(fontFamily = f),
        headlineLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.SemiBold, fontSize = 30.sp, lineHeight = 36.sp),
        headlineMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, lineHeight = 32.sp),
        headlineSmall = TextStyle(fontFamily = f, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp),
        titleLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
        titleMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.Medium, fontSize = 17.sp, lineHeight = 23.sp),
        titleSmall = TextStyle(fontFamily = f, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 21.sp),
        bodyLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 22.sp),
        bodyMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = TextStyle(fontFamily = f, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp),
        labelLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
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
        primary = a.dark, onPrimary = Color(0xFF140404),
        primaryContainer = Color(0xFF303030), onPrimaryContainer = Color(0xFFF1F1F1),
        secondary = Color(0xFFDADADA), onSecondary = Color(0xFF0F0F0F),
        secondaryContainer = Color(0xFF303030), onSecondaryContainer = Color(0xFFF1F1F1),
        tertiary = a.dark, onTertiary = Color(0xFF140404),
        background = Color(0xFF0F0F0F), onBackground = Color(0xFFF1F1F1),
        surface = Color(0xFF0F0F0F), onSurface = Color(0xFFF1F1F1),
        surfaceVariant = Color(0xFF272727), onSurfaceVariant = Color(0xFFAAAAAA),
        surfaceTint = Color.Transparent,
        surfaceContainerLowest = Color(0xFF0A0A0A), surfaceContainerLow = Color(0xFF161616),
        surfaceContainer = Color(0xFF1C1C1C), surfaceContainerHigh = Color(0xFF272727), surfaceContainerHighest = Color(0xFF313131),
        surfaceBright = Color(0xFF313131), surfaceDim = Color(0xFF0F0F0F),
        inverseSurface = Color(0xFFF1F1F1), inverseOnSurface = Color(0xFF0F0F0F), inversePrimary = a.light,
        outline = Color(0xFF5A5A5A), outlineVariant = Color(0xFF303030),
        error = Color(0xFFFF6B6B), onError = Color(0xFF1A0000),
        scrim = Color.Black,
    ) else lightColorScheme(
        primary = a.light, onPrimary = Color.White,
        primaryContainer = Color(0xFFE5E5E5), onPrimaryContainer = Color(0xFF0F0F0F),
        secondary = Color(0xFF272727), onSecondary = Color.White,
        secondaryContainer = Color(0xFFE5E5E5), onSecondaryContainer = Color(0xFF0F0F0F),
        tertiary = a.light, onTertiary = Color.White,
        background = Color.White, onBackground = Color(0xFF0F0F0F),
        surface = Color.White, onSurface = Color(0xFF0F0F0F),
        surfaceVariant = Color(0xFFF2F2F2), onSurfaceVariant = Color(0xFF606060),
        surfaceTint = Color.Transparent,
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF8F8F8),
        surfaceContainer = Color(0xFFF2F2F2), surfaceContainerHigh = Color(0xFFEBEBEB), surfaceContainerHighest = Color(0xFFE5E5E5),
        surfaceBright = Color.White, surfaceDim = Color(0xFFE5E5E5),
        inverseSurface = Color(0xFF0F0F0F), inverseOnSurface = Color.White, inversePrimary = a.dark,
        outline = Color(0xFF9E9E9E), outlineVariant = Color(0xFFE0E0E0),
        error = Color(0xFFC62828), onError = Color.White,
        scrim = Color.Black,
    )
    val glass = Glass(
        bgTop = scheme.background, bgBottom = scheme.background,
        card = scheme.surfaceContainer, cardBorder = scheme.outlineVariant,
        bar = scheme.background, isDark = dark,
    )
    CompositionLocalProvider(LocalGlass provides glass) {
        MaterialTheme(
            colorScheme = scheme, typography = nexaTypography(NexaFont),
            shapes = Shapes(
                extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp),
                medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(20.dp), extraLarge = RoundedCornerShape(28.dp),
            ),
        ) {
            // Every screen inherits readable text colour from here (fixes black text on dark screens).
            Surface(color = scheme.background, contentColor = scheme.onBackground, content = content)
        }
    }
}
