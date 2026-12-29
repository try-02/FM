package com.fmanager.org.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// Palet Teal — tema gelap (mockup.html v7 & desain-ui-ux.md §5.1)
private val DarkBg = Color(0xFF0F1216)
private val DarkSurface1 = Color(0xFF151A21)
private val DarkSurface2 = Color(0xFF1B222B)
private val DarkSurface3 = Color(0xFF242D38)
private val DarkSurfaceLowest = Color(0xFF0A0D10)
private val DarkLine = Color(0xFF2A3340)
private val DarkTextPrimary = Color(0xFFE7EAF0)
private val DarkTextSecondary = Color(0xFF9AA4B4)
private val DarkTextMuted = Color(0xFF687384)
private val DarkAccent = Color(0xFF7ED0B9)
private val DarkAccentInk = Color(0xFF0D2B22)
private val DarkAccentSoft = Color(0xFF1D332C)
private val DarkAccentSoftInk = Color(0xFFA5E4CF)
private val DarkDanger = Color(0xFFF0A8A2)
private val DarkDangerSoft = Color(0xFF3B2527)
private val DarkAmber = Color(0xFFE5BE82)
private val DarkAmberSoft = Color(0xFF332B1C)
private val DarkSnack = Color(0xFF2C3542)

// Palet Teal — tema terang (mockup.html v7 & desain-ui-ux.md §5.1)
private val LightBg = Color(0xFFF4F6F8)
private val LightSurface1 = Color(0xFFFFFFFF)
private val LightSurface2 = Color(0xFFECEFF3)
private val LightSurface3 = Color(0xFFE1E6EC)
private val LightLine = Color(0xFFD9DFE6)
private val LightTextPrimary = Color(0xFF191D23)
private val LightTextSecondary = Color(0xFF5B6572)
private val LightTextMuted = Color(0xFF8D97A5)
private val LightAccent = Color(0xFF0C7A62)
private val LightAccentInk = Color(0xFFFFFFFF)
private val LightAccentSoft = Color(0xFFD6EEE5)
private val LightAccentSoftInk = Color(0xFF0A5A49)
private val LightDanger = Color(0xFFB3261E)
private val LightDangerSoft = Color(0xFFF9DEDC)
private val LightAmber = Color(0xFF9A6E1E)
private val LightAmberSoft = Color(0xFFF4E7C8)
private val LightSnack = Color(0xFF22272F)

private val AppScrim = Color(0xFF05080A)

val TealDarkColorScheme: ColorScheme = darkColorScheme(
    primary = DarkAccent,
    onPrimary = DarkAccentInk,
    primaryContainer = DarkAccentSoft,
    onPrimaryContainer = DarkAccentSoftInk,
    inversePrimary = LightAccent,
    secondary = Color(0xFF9EB8B0),
    onSecondary = Color(0xFF102620),
    secondaryContainer = DarkAccentSoft,
    onSecondaryContainer = DarkAccentSoftInk,
    tertiary = DarkAmber,
    onTertiary = Color(0xFF332308),
    tertiaryContainer = DarkAmberSoft,
    onTertiaryContainer = Color(0xFFF4E1BF),
    background = DarkBg,
    onBackground = DarkTextPrimary,
    surface = DarkBg,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkSurface3,
    onSurfaceVariant = DarkTextSecondary,
    surfaceTint = Color.Transparent,
    inverseSurface = DarkSnack,
    inverseOnSurface = DarkTextPrimary,
    error = DarkDanger,
    onError = Color(0xFF3A1212),
    errorContainer = DarkDangerSoft,
    onErrorContainer = Color(0xFFF9DEDC),
    outline = DarkTextMuted,
    outlineVariant = DarkLine,
    scrim = AppScrim,
    surfaceBright = DarkSurface3,
    surfaceContainerLowest = DarkSurfaceLowest,
    surfaceContainerLow = DarkSurface1,
    surfaceContainer = DarkSurface2,
    surfaceContainerHigh = DarkSurface3,
    surfaceContainerHighest = DarkLine,
)

val TealLightColorScheme: ColorScheme = lightColorScheme(
    primary = LightAccent,
    onPrimary = LightAccentInk,
    primaryContainer = LightAccentSoft,
    onPrimaryContainer = LightAccentSoftInk,
    inversePrimary = DarkAccent,
    secondary = Color(0xFF3E635A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = LightAccentSoft,
    onSecondaryContainer = LightAccentSoftInk,
    tertiary = LightAmber,
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = LightAmberSoft,
    onTertiaryContainer = Color(0xFF5A3E08),
    background = LightBg,
    onBackground = LightTextPrimary,
    surface = LightBg,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurface3,
    onSurfaceVariant = LightTextSecondary,
    surfaceTint = Color.Transparent,
    inverseSurface = LightSnack,
    inverseOnSurface = LightBg,
    error = LightDanger,
    onError = Color(0xFFFFFFFF),
    errorContainer = LightDangerSoft,
    onErrorContainer = Color(0xFF410E0B),
    outline = LightTextMuted,
    outlineVariant = LightLine,
    scrim = AppScrim,
    surfaceBright = LightSurface1,
    surfaceContainerLowest = LightSurface1,
    surfaceContainerLow = LightSurface1,
    surfaceContainer = LightSurface2,
    surfaceContainerHigh = LightSurface3,
    surfaceContainerHighest = LightLine,
)

fun ColorScheme.withAmoledSurface(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0A0C0F),
    surfaceContainer = Color(0xFF12161B),
    surfaceContainerHigh = Color(0xFF1A2028),
    surfaceContainerHighest = Color(0xFF232A33),
    surfaceVariant = Color(0xFF1A2028),
)