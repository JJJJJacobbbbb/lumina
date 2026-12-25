package com.genui.learn.core.design

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Immutable
data class LuminaPalette(
    val isDark: Boolean,
    val canvas: Color,              // Ivory Paper #FAF8F3 / Night Paper #17161A
    val surface: Color,             // Flat paper surface
    val surfaceSubtle: Color,       // Subtle ivory tint for code/selection
    val floatingSurface: Color,     // Capsule button #FFFFFF / #2A2928
    val capsuleShell: Color,        // Translucent white @ 42% / white @ 8%
    val capsuleStroke: Color,       // 1pt white @ 70% / white @ 14%
    val userBubble: Color,          // Unused (transparent — weight separates speakers)
    val textPrimary: Color,         // Ink #1F1E1B / #F2EEE6
    val textReply: Color,           // Reply #6B675F / #B4AEA3 (assistant's voice)
    val textSecondary: Color,       // Secondary #8A867E / #8F8A81
    val textMuted: Color,           // Tertiary #B3AEA5 / #5F5B55
    val glyph: Color,               // Top-bar bare icons #76726A / #A29D94
    val accent: Color,              // Ink primary circle
    val accentSubtle: Color,
    val sectionAccent: Color,       // Tide azure accent for settings section labels
    val hairline: Color,            // Hairline #E9E5DC / #2C2A27
    val codeBackground: Color,
    val positive: Color,
    val warning: Color,
    val danger: Color,
    val tideListening: Color,       // #BFD3EA
    val tideListeningDeep: Color,   // #9DB9DC
    val tideSpeaking: Color,        // #E9A48E
    val tideSpeakingDeep: Color,    // #DE8C73
    val tideIdle: Color,            // #E6D7B8
    val tideIdleDeep: Color,        // #D9C59C
    val chartSeries: List<Color>,
)

// Ivory Tide Light: warm ivory paper (#FAF8F3), ink (#1F1E1B), reply (#6B675F), pastel state tides
val LightLuminaPalette = LuminaPalette(
    isDark = false,
    canvas = Color(0xFFFAF8F3),
    surface = Color(0xFFFAF8F3),
    surfaceSubtle = Color(0xFFF2EFE8),
    floatingSurface = Color(0xFFFFFFFF),
    capsuleShell = Color.White.copy(alpha = 0.42f),
    capsuleStroke = Color.White.copy(alpha = 0.70f),
    userBubble = Color(0xFFF1EDE4),
    textPrimary = Color(0xFF1F1E1B),
    textReply = Color(0xFF262522),
    textSecondary = Color(0xFF8A867E),
    textMuted = Color(0xFFB3AEA5),
    glyph = Color(0xFF76726A),
    accent = Color(0xFF1F1E1B),
    accentSubtle = Color(0xFFE9E5DC),
    sectionAccent = Color(0xFF3B6FA0),
    hairline = Color(0xFFE9E5DC),
    codeBackground = Color(0xFF1F1E1B).copy(alpha = 0.06f),
    positive = Color(0xFF1F1E1B),
    warning = Color(0xFF8A867E),
    danger = Color(0xFF1F1E1B),
    tideListening = Color(0xFFBFD3EA),
    tideListeningDeep = Color(0xFF9DB9DC),
    tideSpeaking = Color(0xFFE9A48E),
    tideSpeakingDeep = Color(0xFFDE8C73),
    tideIdle = Color(0xFFE6D7B8),
    tideIdleDeep = Color(0xFFD9C59C),
    chartSeries = listOf(
        Color(0xFF9DB9DC), // listening deep blue
        Color(0xFFDE8C73), // speaking deep blush
        Color(0xFFD9C59C), // idle deep sand
        Color(0xFF6B675F), // reply warm grey
        Color(0xFF1F1E1B), // ink
    ),
)

// Ivory Tide Dark: soft ink-black Night Paper (#17161A), inverted ivory ink (#F2EEE6), nocturnal deep-glow tides
val DarkLuminaPalette = LuminaPalette(
    isDark = true,
    canvas = Color(0xFF17161A),
    surface = Color(0xFF17161A),
    surfaceSubtle = Color(0xFF212025),
    floatingSurface = Color(0xFF28272C),
    capsuleShell = Color(0xFF1E1D22).copy(alpha = 0.76f),
    capsuleStroke = Color.White.copy(alpha = 0.16f),
    userBubble = Color(0xFF24232A),
    textPrimary = Color(0xFFF2EEE6),
    textReply = Color(0xFFEAE6DE),
    textSecondary = Color(0xFFA6A096),
    textMuted = Color(0xFF78736B),
    glyph = Color(0xFFB5B0A6),
    accent = Color(0xFFF2EEE6),
    accentSubtle = Color(0xFF2A292E),
    sectionAccent = Color(0xFF8CB6E8),
    hairline = Color(0xFF2E2D32),
    codeBackground = Color.White.copy(alpha = 0.09f),
    positive = Color(0xFFF2EEE6),
    warning = Color(0xFFC4BEB3),
    danger = Color(0xFFF2EEE6),
    tideListening = Color(0xFF2E4766),
    tideListeningDeep = Color(0xFF1F334D),
    tideSpeaking = Color(0xFF6B3A2E),
    tideSpeakingDeep = Color(0xFF4F281E),
    tideIdle = Color(0xFF5A4C36),
    tideIdleDeep = Color(0xFF423726),
    chartSeries = listOf(
        Color(0xFF8BB0D9),
        Color(0xFFE29982),
        Color(0xFFDFC99E),
        Color(0xFFC4BEB3),
        Color(0xFFF2EEE6),
    ),
)

class DrawerGestureLock {
    private val _count = mutableIntStateOf(0)
    val isLocked: Boolean get() = _count.intValue > 0

    fun acquire() {
        _count.intValue = _count.intValue + 1
    }

    fun release() {
        _count.intValue = (_count.intValue - 1).coerceAtLeast(0)
    }
}

val LocalLuminaPalette = staticCompositionLocalOf { LightLuminaPalette }
val LocalCompactMode = staticCompositionLocalOf { false }
val LocalFontScale = staticCompositionLocalOf { 1.0f }
val LocalDrawerGestureLock = staticCompositionLocalOf<DrawerGestureLock?> { null }

// Ivory Tide v2 Typography:
// Clean modern Sans-Serif for crisp mobile reading (ChatGPT-grade legibility and hierarchy).
private val LuminaTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.4).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.5.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.1).sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.5.sp,
        lineHeight = 22.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.5.sp,
        lineHeight = 25.5.sp,
        letterSpacing = 0.1.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.5.sp,
        letterSpacing = 0.05.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.5.sp,
        lineHeight = 19.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
    ),
)

// Compact Typography for Floating Window: high legibility in smaller overlay viewport
private val CompactLuminaTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.2).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 16.5.sp,
        lineHeight = 22.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 21.sp,
        letterSpacing = 0.05.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.5.sp,
        lineHeight = 18.5.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.5.sp,
        lineHeight = 16.5.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 11.5.sp,
        lineHeight = 15.5.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 11.5.sp,
        lineHeight = 16.5.sp,
    ),
)

private val LuminaShapes = Shapes(
    extraSmall = RoundedCornerShape(0.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(9999.dp),
)

@Composable
fun LuminaTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    compact: Boolean = false,
    fontScale: Float = 1.0f,
    content: @Composable () -> Unit,
) {
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val palette = if (isDark) DarkLuminaPalette else LightLuminaPalette
    val colorScheme = if (isDark) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = Color(0xFF1F1E1B),
            background = palette.canvas,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceSubtle,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.hairline,
            error = palette.danger,
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = Color(0xFFFAF8F3),
            background = palette.canvas,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceSubtle,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.hairline,
            error = palette.danger,
        )
    }

    val clampedFontScale = fontScale.coerceIn(0.80f, 1.30f)
    val baseDensity = LocalDensity.current
    val scaledDensity = Density(
        density = baseDensity.density,
        fontScale = baseDensity.fontScale * clampedFontScale,
    )

    CompositionLocalProvider(
        LocalLuminaPalette provides palette,
        LocalCompactMode provides compact,
        LocalFontScale provides clampedFontScale,
        LocalDensity provides scaledDensity,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = if (compact) CompactLuminaTypography else LuminaTypography,
            shapes = LuminaShapes,
            content = content,
        )
    }
}

object GenUiThemeCss {
    fun Color.toCssHex(): String = String.format("#%06X", 0xFFFFFF and toArgb())

    fun toCssVariables(palette: LuminaPalette): String {
        val blue = if (palette.isDark) "#7AB0EB" else "#2F68A2"
        val amber = if (palette.isDark) "#E5A95E" else "#C27524"
        val green = if (palette.isDark) "#5EC296" else "#2B7A58"
        val red = if (palette.isDark) "#EA7D72" else "#C54F44"
        val violet = if (palette.isDark) "#B39DDB" else "#6C56A8"
        val blueSoft = if (palette.isDark) "rgba(122,176,235,0.16)" else "rgba(47,104,162,0.10)"
        val amberSoft = if (palette.isDark) "rgba(229,169,94,0.16)" else "rgba(194,117,36,0.10)"
        val greenSoft = if (palette.isDark) "rgba(94,194,150,0.16)" else "rgba(43,122,88,0.10)"
        val redSoft = if (palette.isDark) "rgba(234,125,114,0.16)" else "rgba(197,79,68,0.10)"
        return """
        :root {
            --ui-dark: ${if (palette.isDark) 1 else 0};
            --ui-bg: ${palette.canvas.toCssHex()};
            --ui-surface: ${palette.surface.toCssHex()};
            --ui-surface-subtle: ${palette.surfaceSubtle.toCssHex()};
            --ui-card-bg: ${palette.userBubble.toCssHex()};
            --ui-fg: ${palette.textPrimary.toCssHex()};
            --ui-fg-secondary: ${palette.textReply.toCssHex()};
            --ui-fg-muted: ${palette.textSecondary.toCssHex()};
            --ui-accent: $blue;
            --ui-accent-soft: $blueSoft;
            --ui-accent-subtle: ${palette.accentSubtle.toCssHex()};
            --ui-border: ${palette.hairline.toCssHex()};
            --ui-positive: $green;
            --ui-warning: $amber;
            --ui-danger: $red;
            --ui-blue: $blue;
            --ui-amber: $amber;
            --ui-green: $green;
            --ui-violet: $violet;
            --ui-red: $red;
            --ui-gray: ${palette.textSecondary.toCssHex()};
            --ui-blue-soft: $blueSoft;
            --ui-amber-soft: $amberSoft;
            --ui-green-soft: $greenSoft;
            --ui-red-soft: $redSoft;
            --ui-c0: $blue;
            --ui-c1: $red;
            --ui-c2: $amber;
            --ui-c3: $green;
            --ui-c4: $violet;
            --ui-radius: 12px;
            --ui-font-sans: -apple-system, BlinkMacSystemFont, "Noto Sans SC", "Roboto", sans-serif;
            --ui-font-serif: Georgia, "Noto Serif SC", "Songti SC", serif;
            --ui-font-mono: "JetBrains Mono", "Roboto Mono", monospace;
        }
        """.trimIndent()
    }
}
