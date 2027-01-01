package app.kestrel.browser.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// Light Mode — Slate Teal & permukaan bersih netral (UI_UX_DESIGN.md)
private val LightPrimary = Color(0xFF0F6B6E)
private val LightOnPrimary = Color(0xFFFFFFFF)
private val LightPrimaryContainer = Color(0xFFCBEFF0)
private val LightOnPrimaryContainer = Color(0xFF063537)
private val LightSecondary = Color(0xFF4A5861)
private val LightOnSecondary = Color(0xFFFFFFFF)
private val LightSecondaryContainer = Color(0xFFDDE6EC)
private val LightOnSecondaryContainer = Color(0xFF172229)
private val LightTertiary = Color(0xFF3F5E72)
private val LightOnTertiary = Color(0xFFFFFFFF)
private val LightTertiaryContainer = Color(0xFFD3E7F5)
private val LightOnTertiaryContainer = Color(0xFF122836)
private val LightBackground = Color(0xFFF7F8FA)
private val LightOnBackground = Color(0xFF14181F)
private val LightSurface = Color(0xFFFFFFFF)
private val LightOnSurface = Color(0xFF14181F)
private val LightSurfaceVariant = Color(0xFFEAEFF3)
private val LightOnSurfaceVariant = Color(0xFF444C56)
private val LightOutline = Color(0xFF6B7580)
private val LightOutlineVariant = Color(0xFFD2D9DF)
private val LightError = Color(0xFFB3261E)
private val LightOnError = Color(0xFFFFFFFF)
private val LightErrorContainer = Color(0xFFF9DEDC)
private val LightOnErrorContainer = Color(0xFF410E0B)

// Dark Mode — Permukaan netral rendah silau & aksen teal lembut
private val DarkPrimary = Color(0xFF5BC2C5)
private val DarkOnPrimary = Color(0xFF003537)
private val DarkPrimaryContainer = Color(0xFF0D5053)
private val DarkOnPrimaryContainer = Color(0xFFB7F0F2)
private val DarkSecondary = Color(0xFFB0BFC9)
private val DarkOnSecondary = Color(0xFF1E2A32)
private val DarkSecondaryContainer = Color(0xFF313E47)
private val DarkOnSecondaryContainer = Color(0xFFD7E3EB)
private val DarkTertiary = Color(0xFF9EC2DA)
private val DarkOnTertiary = Color(0xFF162D3C)
private val DarkTertiaryContainer = Color(0xFF284356)
private val DarkOnTertiaryContainer = Color(0xFFD1E7F6)
private val DarkBackground = Color(0xFF111418)
private val DarkOnBackground = Color(0xFFE8ECF0)
private val DarkSurface = Color(0xFF1A1F26)
private val DarkOnSurface = Color(0xFFE8ECF0)
private val DarkSurfaceVariant = Color(0xFF232A33)
private val DarkOnSurfaceVariant = Color(0xFFBAC4CE)
private val DarkOutline = Color(0xFF88939E)
private val DarkOutlineVariant = Color(0xFF343C47)
private val DarkError = Color(0xFFF2B8B5)
private val DarkOnError = Color(0xFF601410)
private val DarkErrorContainer = Color(0xFF8C1D18)
private val DarkOnErrorContainer = Color(0xFFF9DEDC)

// AMOLED Mode — True Black OLED
private val AmoledBackground = Color(0xFF000000)
private val AmoledSurface = Color(0xFF0E1115)
private val AmoledSurfaceVariant = Color(0xFF161B22)
private val AmoledOnSurface = Color(0xFFEDF1F5)
private val AmoledOutlineVariant = Color(0xFF242B34)

// Private / Incognito Mode — Deep Indigo-Charcoal & Muted Violet
private val PrivatePrimary = Color(0xFFB4A1FF)
private val PrivateOnPrimary = Color(0xFF231554)
private val PrivatePrimaryContainer = Color(0xFF3B2D78)
private val PrivateOnPrimaryContainer = Color(0xFFE6DEFF)
private val PrivateSecondary = Color(0xFFC2B7E8)
private val PrivateOnSecondary = Color(0xFF282047)
private val PrivateSecondaryContainer = Color(0xFF372E5B)
private val PrivateOnSecondaryContainer = Color(0xFFE5DDFB)
private val PrivateBackground = Color(0xFF141220)
private val PrivateSurface = Color(0xFF1F1B33)
private val PrivateSurfaceVariant = Color(0xFF2A2544)
private val PrivateOnSurface = Color(0xFFEAE6F7)
private val PrivateOnSurfaceVariant = Color(0xFFC4BDD9)
private val PrivateOutline = Color(0xFF8E86A8)
private val PrivateOutlineVariant = Color(0xFF3D365C)

val KestrelLightColorScheme: ColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightOnPrimary,
    primaryContainer = LightPrimaryContainer,
    onPrimaryContainer = LightOnPrimaryContainer,
    secondary = LightSecondary,
    onSecondary = LightOnSecondary,
    secondaryContainer = LightSecondaryContainer,
    onSecondaryContainer = LightOnSecondaryContainer,
    tertiary = LightTertiary,
    onTertiary = LightOnTertiary,
    tertiaryContainer = LightTertiaryContainer,
    onTertiaryContainer = LightOnTertiaryContainer,
    background = LightBackground,
    onBackground = LightOnBackground,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F4F7),
    surfaceContainer = Color(0xFFECEFF3),
    surfaceContainerHigh = Color(0xFFE4E8EE),
    surfaceContainerHighest = Color(0xFFDCE1E8),
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
    error = LightError,
    onError = LightOnError,
    errorContainer = LightErrorContainer,
    onErrorContainer = LightOnErrorContainer,
)

val KestrelDarkColorScheme: ColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = DarkOnPrimaryContainer,
    secondary = DarkSecondary,
    onSecondary = DarkOnSecondary,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = DarkOnSecondaryContainer,
    tertiary = DarkTertiary,
    onTertiary = DarkOnTertiary,
    tertiaryContainer = DarkTertiaryContainer,
    onTertiaryContainer = DarkOnTertiaryContainer,
    background = DarkBackground,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceContainerLowest = Color(0xFF0C0F13),
    surfaceContainerLow = Color(0xFF161B21),
    surfaceContainer = DarkSurface,
    surfaceContainerHigh = Color(0xFF222831),
    surfaceContainerHighest = Color(0xFF2B323D),
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
    error = DarkError,
    onError = DarkOnError,
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkOnErrorContainer,
)

val KestrelAmoledColorScheme: ColorScheme = KestrelDarkColorScheme.copy(
    background = AmoledBackground,
    onBackground = AmoledOnSurface,
    surface = AmoledSurface,
    onSurface = AmoledOnSurface,
    surfaceVariant = AmoledSurfaceVariant,
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF080A0D),
    surfaceContainer = AmoledSurface,
    surfaceContainerHigh = Color(0xFF151A20),
    surfaceContainerHighest = Color(0xFF1D232B),
    outlineVariant = AmoledOutlineVariant,
)

val KestrelPrivateColorScheme: ColorScheme = KestrelDarkColorScheme.copy(
    primary = PrivatePrimary,
    onPrimary = PrivateOnPrimary,
    primaryContainer = PrivatePrimaryContainer,
    onPrimaryContainer = PrivateOnPrimaryContainer,
    secondary = PrivateSecondary,
    onSecondary = PrivateOnSecondary,
    secondaryContainer = PrivateSecondaryContainer,
    onSecondaryContainer = PrivateOnSecondaryContainer,
    background = PrivateBackground,
    onBackground = PrivateOnSurface,
    surface = PrivateSurface,
    onSurface = PrivateOnSurface,
    surfaceVariant = PrivateSurfaceVariant,
    onSurfaceVariant = PrivateOnSurfaceVariant,
    surfaceContainerLowest = Color(0xFF0F0D19),
    surfaceContainerLow = Color(0xFF1A172B),
    surfaceContainer = PrivateSurface,
    surfaceContainerHigh = Color(0xFF282342),
    surfaceContainerHighest = Color(0xFF322C52),
    outline = PrivateOutline,
    outlineVariant = PrivateOutlineVariant,
)

@Immutable
data class KestrelSemanticColors(
    val safe: Color,
    val safeContainer: Color,
    val onSafeContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val danger: Color,
    val dangerContainer: Color,
    val onDangerContainer: Color,
)

val KestrelLightSemanticColors = KestrelSemanticColors(
    safe = Color(0xFF1D8A5E),
    safeContainer = Color(0xFFD7F5E7),
    onSafeContainer = Color(0xFF093823),
    warning = Color(0xFFB86B00),
    warningContainer = Color(0xFFFFECD1),
    onWarningContainer = Color(0xFF3F2100),
    danger = Color(0xFFB3261E),
    dangerContainer = Color(0xFFF9DEDC),
    onDangerContainer = Color(0xFF410E0B),
)

val KestrelDarkSemanticColors = KestrelSemanticColors(
    safe = Color(0xFF5FD1A0),
    safeContainer = Color(0xFF114A32),
    onSafeContainer = Color(0xFFC7F8DF),
    warning = Color(0xFFF5B942),
    warningContainer = Color(0xFF573A06),
    onWarningContainer = Color(0xFFFFE0A6),
    danger = Color(0xFFF2B8B5),
    dangerContainer = Color(0xFF7D1F1A),
    onDangerContainer = Color(0xFFF9DEDC),
)