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
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.michael.roam.R
import com.michael.roam.model.ThemeChoice

/**
 * The look: a quiet surface that lets the map lead. One accent (the blue of water on a paper map)
 * for things you can act on. Signal red means SOS and nothing else. Amber means "needs attention".
 */
private val Light = lightColorScheme(
    primary = Color(0xFF14566E), onPrimary = Color.White,
    primaryContainer = Color(0xFFD9E8EE), onPrimaryContainer = Color(0xFF0C3A4B),
    secondary = Color(0xFF4C5B61), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE6EBEC), onSecondaryContainer = Color(0xFF1B2529),
    background = Color(0xFFF7F9F9), onBackground = Color(0xFF151C1F),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF151C1F),
    surfaceVariant = Color(0xFFEDF1F1), onSurfaceVariant = Color(0xFF4A575C),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF7F9F9), surfaceContainer = Color(0xFFF1F4F4),
    surfaceContainerHigh = Color(0xFFEBEFEF), surfaceContainerHighest = Color(0xFFE4E9EA),
    outline = Color(0xFF8A979B), outlineVariant = Color(0xFFDCE2E3),
    error = Color(0xFFB3261E), onError = Color.White, errorContainer = Color(0xFFFBE4E1), onErrorContainer = Color(0xFF6B120C),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8CC7DC), onPrimary = Color(0xFF06303F),
    primaryContainer = Color(0xFF1C4353), onPrimaryContainer = Color(0xFFD2ECF6),
    secondary = Color(0xFFB4C2C7), onSecondary = Color(0xFF1F2A2E),
    secondaryContainer = Color(0xFF2A3539), onSecondaryContainer = Color(0xFFDCE5E8),
    background = Color(0xFF101618), onBackground = Color(0xFFE5EBEC),
    surface = Color(0xFF161D20), onSurface = Color(0xFFE5EBEC),
    surfaceVariant = Color(0xFF232C30), onSurfaceVariant = Color(0xFFA9B6BA),
    surfaceContainerLowest = Color(0xFF0C1113), surfaceContainerLow = Color(0xFF161D20), surfaceContainer = Color(0xFF1B2326),
    surfaceContainerHigh = Color(0xFF232C30), surfaceContainerHighest = Color(0xFF2C363A),
    outline = Color(0xFF718086), outlineVariant = Color(0xFF2E383C),
    error = Color(0xFFFF8A7D), onError = Color(0xFF4A0A05), errorContainer = Color(0xFF5A1711), onErrorContainer = Color(0xFFFFDAD5),
)

/** Colours Material has no slot for. */
data class RoamColors(
    val sos: Color, val onSos: Color,
    val caution: Color, val cautionContainer: Color, val onCautionContainer: Color,
    val dark: Boolean,
)

val LocalRoamColors = staticCompositionLocalOf { RoamColors(Color(0xFFC4291D), Color.White, Color(0xFF8A5A00), Color(0xFFFCEFD2), Color(0xFF4F3400), false) }

/** Member colours. Each pair is (fill, text on it) and keeps at least 4.5:1. Told apart by lightness as well as hue. */
val MemberPalette: List<Pair<Color, Color>> = listOf(
    Color(0xFF14566E) to Color.White,
    Color(0xFFE2A72E) to Color(0xFF1B1400),
    Color(0xFF7A3E8E) to Color.White,
    Color(0xFF7DB46C) to Color(0xFF0C1F06),
    Color(0xFFA8442A) to Color.White,
    Color(0xFF8FC7DB) to Color(0xFF05222D),
    Color(0xFF2F6B45) to Color.White,
    Color(0xFFE59AB0) to Color(0xFF34101C),
    Color(0xFF4A4E9C) to Color.White,
    Color(0xFFC9C2A5) to Color(0xFF211E10),
)

fun memberColor(index: Int): Pair<Color, Color> = MemberPalette[Math.floorMod(index, MemberPalette.size)]

private val PublicSans = FontFamily(
    Font(R.font.public_sans_regular, FontWeight.Normal),
    Font(R.font.public_sans_medium, FontWeight.Medium),
    Font(R.font.public_sans_semibold, FontWeight.SemiBold),
    Font(R.font.public_sans_bold, FontWeight.Bold),
)

private fun s(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, tracking: Double = 0.0) =
    TextStyle(fontFamily = PublicSans, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = tracking.sp)

/** Nothing on screen is smaller than 13sp: this gets read while walking. */
private val Type = Typography(
    displayLarge = s(56, 60, FontWeight.SemiBold, -1.0), displayMedium = s(44, 48, FontWeight.SemiBold, -0.8), displaySmall = s(34, 40, FontWeight.SemiBold, -0.5),
    headlineLarge = s(28, 34, FontWeight.SemiBold, -0.3), headlineMedium = s(24, 30, FontWeight.SemiBold, -0.2), headlineSmall = s(21, 27, FontWeight.SemiBold, -0.1),
    titleLarge = s(19, 25, FontWeight.SemiBold), titleMedium = s(17, 23, FontWeight.SemiBold), titleSmall = s(15, 20, FontWeight.SemiBold),
    bodyLarge = s(17, 24), bodyMedium = s(15, 21), bodySmall = s(13, 18),
    labelLarge = s(15, 20, FontWeight.SemiBold), labelMedium = s(13, 17, FontWeight.Medium), labelSmall = s(13, 16, FontWeight.Medium),
)

private val Corners = Shapes(
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp), extraLarge = RoundedCornerShape(26.dp),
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
    // The red filter turns signal red nearly black, so SOS is white there: the brightest thing on screen.
    val extra = if (choice == ThemeChoice.RED) RoamColors(Color.White, Color.Black, Color(0xFFF0BE5C), Color(0xFF3F300F), Color(0xFFFFE3A8), true)
    else if (dark) RoamColors(Color(0xFFE5483B), Color.White, Color(0xFFF0BE5C), Color(0xFF3F300F), Color(0xFFFFE3A8), true)
    else RoamColors(Color(0xFFC4291D), Color.White, Color(0xFF8A5A00), Color(0xFFFCEFD2), Color(0xFF4F3400), false)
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
