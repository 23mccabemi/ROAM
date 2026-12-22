package com.michael.roam.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.michael.roam.model.ThemeChoice

/** The look is described in docs/DESIGN.md: calm, familiar, one accent, and people bring the colour. */
private val Light = lightColorScheme(
    primary = Color(0xFF6A4FD8), onPrimary = Color.White,
    primaryContainer = Color(0xFFE9E3FC), onPrimaryContainer = Color(0xFF35237F),
    secondary = Color(0xFF5F5F68), onSecondary = Color.White,
    secondaryContainer = Color(0xFFECECF0), onSecondaryContainer = Color(0xFF202024),
    background = Color(0xFFF4F4F6), onBackground = Color(0xFF1A1A1D),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF1A1A1D),
    surfaceVariant = Color(0xFFECECF0), onSurfaceVariant = Color(0xFF66666F),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF9F9FA), surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFF0F0F3), surfaceContainerHighest = Color(0xFFE7E7EB),
    outline = Color(0xFF9A9AA3), outlineVariant = Color(0xFFE6E6EA),
    error = Color(0xFFC93A3A), onError = Color.White, errorContainer = Color(0xFFFBE6E5), onErrorContainer = Color(0xFF7A1B1B),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFA994FA), onPrimary = Color(0xFF1F1446),
    primaryContainer = Color(0xFF38306A), onPrimaryContainer = Color(0xFFE6DFFF),
    secondary = Color(0xFFB9B9C2), onSecondary = Color(0xFF25252A),
    secondaryContainer = Color(0xFF313138), onSecondaryContainer = Color(0xFFEDEDF0),
    background = Color(0xFF131316), onBackground = Color(0xFFEDEDF0),
    surface = Color(0xFF1F1F23), onSurface = Color(0xFFEDEDF0),
    surfaceVariant = Color(0xFF2A2A2F), onSurfaceVariant = Color(0xFFA3A3AD),
    surfaceContainerLowest = Color(0xFF0F0F11), surfaceContainerLow = Color(0xFF18181B), surfaceContainer = Color(0xFF1F1F23),
    surfaceContainerHigh = Color(0xFF28282D), surfaceContainerHighest = Color(0xFF323238),
    outline = Color(0xFF74747E), outlineVariant = Color(0xFF2C2C32),
    error = Color(0xFFFF8078), onError = Color(0xFF4A0D0A), errorContainer = Color(0xFF4E2020), onErrorContainer = Color(0xFFFFDAD7),
)

/** Colours Material has no slot for. */
data class RoamColors(
    val sos: Color, val onSos: Color,
    /** Red for text and icons on ordinary surfaces. */
    val sosText: Color,
    val caution: Color, val cautionContainer: Color, val onCautionContainer: Color,
    /** Heard lately, connected. */
    val good: Color,
    /** Filled buttons and badges. Deeper than primary, which has to be light enough to read as text. */
    val action: Color, val onAction: Color,
    /** Controls that float over the map. */
    val floating: Color,
    val bubbleMine: Color, val onBubbleMine: Color, val bubbleTheirs: Color,
    val dark: Boolean,
)

private val LightExtra = RoamColors(
    sos = Color(0xFFD63B3B), onSos = Color.White, sosText = Color(0xFFC93A3A),
    caution = Color(0xFFA86400), cautionContainer = Color(0xFFFFF3DC), onCautionContainer = Color(0xFF5A3A00),
    good = Color(0xFF2E9E62), action = Color(0xFF6A4FD8), onAction = Color.White, floating = Color.White, bubbleMine = Color(0xFFE4DCFD), onBubbleMine = Color(0xFF1F1740), bubbleTheirs = Color.White, dark = false,
)
private val DarkExtra = RoamColors(
    sos = Color(0xFFD94848), onSos = Color.White, sosText = Color(0xFFFF8078),
    caution = Color(0xFFF0B95B), cautionContainer = Color(0xFF3A301C), onCautionContainer = Color(0xFFFFE6B8),
    good = Color(0xFF4CC38A), action = Color(0xFF6F55D6), onAction = Color.White, floating = Color(0xFF2A2A2F), bubbleMine = Color(0xFF453B80), onBubbleMine = Color(0xFFF3F0FF), bubbleTheirs = Color(0xFF26262B), dark = true,
)

val LocalRoamColors = staticCompositionLocalOf { LightExtra }

/** One per person, always with white letters. The index is what travels over the air, so the order must not change. */
val MemberPalette: List<Color> = listOf(
    Color(0xFF8B5CF6), Color(0xFF3B82F6), Color(0xFF0D9488), Color(0xFFD97706),
    Color(0xFFE5484D), Color(0xFFD6458B), Color(0xFF0891B2), Color(0xFF3F9142),
    Color(0xFFE0631B), Color(0xFF5B5BD6), Color(0xFFA0694A), Color(0xFF64748B),
)

/** For telling someone what to look for. Same order as the palette. */
private val ColorWords = listOf("purple", "blue", "teal", "orange", "red", "pink", "light blue", "green", "orange", "indigo", "brown", "gray")

fun colorWord(index: Int): String = ColorWords[Math.floorMod(index, ColorWords.size)]

fun memberColor(index: Int): Color = MemberPalette[Math.floorMod(index, MemberPalette.size)]

/** The phone's own font, so ROAM looks at home next to everything else on it. */
private fun s(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, tracking: Double = 0.0) =
    TextStyle(fontFamily = FontFamily.Default, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = tracking.sp)

private val Type = Typography(
    displayLarge = s(48, 54, FontWeight.SemiBold, -0.8), displayMedium = s(38, 44, FontWeight.SemiBold, -0.6), displaySmall = s(30, 36, FontWeight.SemiBold, -0.3),
    headlineLarge = s(28, 34, FontWeight.Bold, -0.3), headlineMedium = s(24, 30, FontWeight.SemiBold, -0.2), headlineSmall = s(20, 26, FontWeight.SemiBold),
    titleLarge = s(20, 26, FontWeight.SemiBold), titleMedium = s(16, 22, FontWeight.SemiBold), titleSmall = s(14, 20, FontWeight.SemiBold),
    bodyLarge = s(16, 22), bodyMedium = s(14, 20), bodySmall = s(12, 16),
    labelLarge = s(15, 20, FontWeight.SemiBold), labelMedium = s(13, 17, FontWeight.Medium), labelSmall = s(12, 16, FontWeight.Medium),
)

private val Corners = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp), extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun isDark(choice: ThemeChoice) = when (choice) {
    ThemeChoice.AUTO -> isSystemInDarkTheme()
    ThemeChoice.LIGHT -> false
    ThemeChoice.DARK, ThemeChoice.RED -> true
}

@Composable
fun RoamTheme(choice: ThemeChoice = ThemeChoice.AUTO, content: @Composable () -> Unit) {
    val dark = isDark(choice)
    val extra = when {
        // The red filter turns signal red nearly black, so SOS is white there: the brightest thing on screen.
        choice == ThemeChoice.RED -> DarkExtra.copy(sos = Color.White, onSos = Color.Black, sosText = Color.White)
        dark -> DarkExtra
        else -> LightExtra
    }
    CompositionLocalProvider(LocalRoamColors provides extra) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type, shapes = Corners, content = content)
    }
}

/** Red night mode: keeps only the red in everything drawn inside, map included, to protect night vision. */
fun Modifier.redNight(on: Boolean): Modifier = if (!on) this else this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        // Grey first, so blues and greens stay visible as red instead of going black.
        drawRect(Color.Gray, blendMode = BlendMode.Saturation)
        drawRect(Color(0xFFFF2A1A), blendMode = BlendMode.Multiply)
    }
