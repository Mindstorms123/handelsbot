package app.handelsbot

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Schlichte Broker-Optik: monochrom, viel Weißraum, Grün/Rot nur für Gewinn/Verlust.
 * Bewusst ohne fremde Logos oder Markennamen.
 */
@Immutable
data class Palette(
    val positive: Color,
    val negative: Color,
    val muted: Color,
    val line: Color,
    val card: Color,
    val simBadge: Color,
)

private val LightPalette = Palette(
    positive = Color(0xFF0A8F5B), negative = Color(0xFFD93025), muted = Color(0xFF6E6E73),
    line = Color(0xFFE6E6EA), card = Color(0xFFF4F4F6), simBadge = Color(0xFFFFF1C7),
)
private val DarkPalette = Palette(
    positive = Color(0xFF34C77B), negative = Color(0xFFFF5A4E), muted = Color(0xFF9A9AA0),
    line = Color(0xFF26262A), card = Color(0xFF161618), simBadge = Color(0xFF3A3218),
)

val LocalPalette = staticCompositionLocalOf { LightPalette }

private val LightScheme = lightColorScheme(
    primary = Color(0xFF0A0A0A), onPrimary = Color.White,
    background = Color.White, onBackground = Color(0xFF0A0A0A),
    surface = Color.White, onSurface = Color(0xFF0A0A0A),
    surfaceVariant = Color(0xFFF4F4F6), onSurfaceVariant = Color(0xFF6E6E73),
    secondaryContainer = Color(0xFFEDEDF0), onSecondaryContainer = Color(0xFF0A0A0A),
    outline = Color(0xFFD0D0D5),
)
private val DarkScheme = darkColorScheme(
    primary = Color(0xFFF5F5F5), onPrimary = Color(0xFF0A0A0A),
    background = Color(0xFF0B0B0C), onBackground = Color(0xFFF5F5F5),
    surface = Color(0xFF0B0B0C), onSurface = Color(0xFFF5F5F5),
    surfaceVariant = Color(0xFF161618), onSurfaceVariant = Color(0xFF9A9AA0),
    secondaryContainer = Color(0xFF232326), onSecondaryContainer = Color(0xFFF5F5F5),
    outline = Color(0xFF3A3A3F),
)

private val AppTypography = Typography(
    displaySmall = TextStyle(fontSize = 38.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
    titleLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    labelMedium = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp),
)

@Composable
fun HandelsbotTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    androidx.compose.runtime.CompositionLocalProvider(LocalPalette provides if (dark) DarkPalette else LightPalette) {
        MaterialTheme(colorScheme = if (dark) DarkScheme else LightScheme, typography = AppTypography, content = content)
    }
}
