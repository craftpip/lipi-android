package io.github.kabrapratik28.thumbfree.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The Palm leaf palette (light): a pale leaf ground, white surfaces, deep green accent with lime on it, leaf ink.
internal val Lime = Color(0xFFD3F36B)
internal val Leaf = Color(0xFF17573D)
internal val SunflowerLight = Lime // older names, kept for the art that uses them
internal val Sunflower = Lime
internal val Ink = Color(0xFF10291F)
private val Muted = Color(0xFF4B6458)
private val Ground = Color(0xFFEDF4EC)
val RecordingRed = Color(0xFFE4453A)
private val InkFace = Color(0xFF39335F) // the dark scheme's

// Light: leaf ground, white cards, the green accent for buttons and the chosen tab, lime text on green.
private val LightColors = lightColorScheme(
    primary = Leaf, onPrimary = Lime,
    primaryContainer = Leaf, onPrimaryContainer = Lime,
    inversePrimary = Lime,
    secondary = Color(0xFF17704A), onSecondary = Color.White,
    secondaryContainer = Color(0xFFA9CBB1), onSecondaryContainer = Ink,
    tertiary = Color(0xFF17704A), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFDDEBDD), onTertiaryContainer = Ink,
    background = Ground, onBackground = Ink,
    surface = Ground, onSurface = Ink,
    surfaceVariant = Color(0xFFDDEBDD), onSurfaceVariant = Muted,
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFF6FAF5), surfaceContainerHigh = Color(0xFFE6EFE5),
    surfaceContainerHighest = Color(0xFFD2E0D3),
    inverseSurface = Ink, inverseOnSurface = Ground,
    outline = Color(0xFF6E8579), outlineVariant = Color(0xFFD2E0D3),
    error = Color(0xFFB3261E), onError = Color.White,
    errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
)

private val DarkColors = darkColorScheme(
    primary = Sunflower, onPrimary = Ink,
    primaryContainer = InkFace, onPrimaryContainer = SunflowerLight,
    inversePrimary = Color(0xFF7A5A00),
    secondary = Color(0xFFF2CF72), onSecondary = Color(0xFF3A2C00),
    secondaryContainer = Color(0xFF4A4375), onSecondaryContainer = Color(0xFFFFE08A),
    tertiary = Color(0xFFF2CF72), onTertiary = Color(0xFF3A2C00),
    tertiaryContainer = Color(0xFF4A4375), onTertiaryContainer = Color(0xFFFFE08A),
    background = Color(0xFF15122B), onBackground = Color(0xFFEDE9F7),
    surface = Color(0xFF15122B), onSurface = Color(0xFFEDE9F7),
    surfaceVariant = Color(0xFF363156), onSurfaceVariant = Color(0xFFC9C3DC),
    surfaceTint = Sunflower,
    surfaceContainerLowest = Color(0xFF100E22), surfaceContainerLow = Color(0xFF1C1935),
    surfaceContainer = Color(0xFF211D3C), surfaceContainerHigh = Color(0xFF2A2647),
    surfaceContainerHighest = Color(0xFF353152),
    inverseSurface = Color(0xFFEDE9F7), inverseOnSurface = Color(0xFF2A2647),
    outline = Color(0xFF938DAA), outlineVariant = Color(0xFF443F60),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
)

// Gabarito for titles, Figtree for everything you read (both SIL OFL, res/font).
private fun variable(res: Int, weight: Int) = androidx.compose.ui.text.font.Font(
    res, FontWeight(weight), variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(
        androidx.compose.ui.text.font.FontVariation.weight(weight),
    ),
)
private val Gabarito = androidx.compose.ui.text.font.FontFamily(
    variable(io.github.kabrapratik28.thumbfree.R.font.gabarito, 500),
    variable(io.github.kabrapratik28.thumbfree.R.font.gabarito, 600),
    variable(io.github.kabrapratik28.thumbfree.R.font.gabarito, 700),
)
private val Figtree = androidx.compose.ui.text.font.FontFamily(
    variable(io.github.kabrapratik28.thumbfree.R.font.figtree, 400),
    variable(io.github.kabrapratik28.thumbfree.R.font.figtree, 500),
    variable(io.github.kabrapratik28.thumbfree.R.font.figtree, 600),
    variable(io.github.kabrapratik28.thumbfree.R.font.figtree, 700),
)

private val TypeScale = Typography().run {
    copy(
        displayLarge = displayLarge.copy(fontFamily = Gabarito, fontWeight = FontWeight.SemiBold),
        displayMedium = displayMedium.copy(fontFamily = Gabarito, fontWeight = FontWeight.SemiBold),
        displaySmall = displaySmall.copy(fontFamily = Gabarito, fontWeight = FontWeight.SemiBold),
        headlineLarge = headlineLarge.copy(fontFamily = Gabarito, fontWeight = FontWeight.SemiBold),
        headlineMedium = headlineMedium.copy(fontFamily = Gabarito, fontWeight = FontWeight.SemiBold, lineHeight = 34.sp), // 28/34: titles and headings
        headlineSmall = headlineSmall.copy(fontFamily = Gabarito, fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontFamily = Gabarito, fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontFamily = Gabarito, fontWeight = FontWeight.SemiBold),
        titleSmall = titleSmall.copy(fontFamily = Figtree, fontWeight = FontWeight.SemiBold),
        bodyLarge = bodyLarge.copy(fontFamily = Figtree),
        bodyMedium = bodyMedium.copy(fontFamily = Figtree),
        bodySmall = bodySmall.copy(fontFamily = Figtree),
        labelLarge = labelLarge.copy(fontFamily = Figtree, fontWeight = FontWeight.SemiBold),
        labelMedium = labelMedium.copy(fontFamily = Figtree, fontWeight = FontWeight.SemiBold),
        labelSmall = labelSmall.copy(fontFamily = Figtree, fontWeight = FontWeight.SemiBold),
    )
}

// Rounded like the key in the icon: cards 20 dp, small parts 12 dp.
private val ShapeScale = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** The light Palm leaf theme (the dark scheme stays for later), and the system's animator scale for every animation below (LocalMotionPolicy). */
@Composable
fun AppTheme(dark: Boolean = false, content: @Composable () -> Unit) =
    MaterialTheme(if (dark) DarkColors else LightColors, ShapeScale, TypeScale) { ProvideMotion(content) }

private val ColorScheme.dark get() = background.luminance() < 0.5f

/** Whether this is the dark scheme, for the illustrations' lines and surfaces. */
internal val ColorScheme.isDark: Boolean get() = dark

/** An illustration's 2 dp line: ink at 20% on light, the full outline variant on dark, never a bright rectangle. */
internal val ColorScheme.artLine: Color get() = if (dark) outlineVariant else Ink.copy(alpha = 0.2f)

/** The 3 dp line of an illustration's one target: ink on light, sunflower on dark. */
internal val ColorScheme.artTarget: Color get() = if (dark) primary else Ink

/** An illustration card's surface. */
internal val ColorScheme.artSurface: Color get() = if (dark) surfaceContainerLow else surfaceContainerLowest

/** Done, ready: Material 3 has no success role, so a green that reads on both schemes. */
val ColorScheme.success: Color get() = if (dark) Color(0xFF7DDBA3) else Color(0xFF1B7A4A)

/** Needs a look (the text may already be in the field): amber, not the error red. */
val ColorScheme.caution: Color get() = if (dark) Color(0xFFFFC83D) else Color(0xFF8A5A00)

/** The circle behind a row's icon: near white on light surfaces, a raised ink on dark ones. */
val ColorScheme.badge: Color get() = if (dark) surfaceContainerHighest else surfaceContainerLowest

/** A button that deletes: the error colour, so it never reads as the safe choice. */
@Composable
fun destructive(): ButtonColors =
    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)

/** A chosen option's fill and text: sunflower on light, the brighter sunflower on dark, where the tonal container is muted. */
val ColorScheme.chosen: Color get() = if (dark) primary else secondaryContainer
val ColorScheme.onChosen: Color get() = if (dark) onPrimary else onSecondaryContainer
