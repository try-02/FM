package app.kestrel.browser.ui.theme

import android.graphics.Color
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode

enum class KestrelThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
    AMOLED,
    PRIVATE,
}

private val DefaultLightNavScrim = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
private val DefaultDarkNavScrim = Color.argb(0x80, 0x1B, 0x1B, 0x1B)

private val LocalKestrelSemanticColors = staticCompositionLocalOf { KestrelLightSemanticColors }

object KestrelThemeDefaults {
    val semanticColors: KestrelSemanticColors
        @Composable
        @ReadOnlyComposable
        get() = LocalKestrelSemanticColors.current
}

@Composable
fun KestrelTheme(
    themeMode: KestrelThemeMode = KestrelThemeMode.SYSTEM,
    dynamicColorEnabled: Boolean = false,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val effectiveMode = when (themeMode) {
        KestrelThemeMode.SYSTEM -> if (systemDark) KestrelThemeMode.DARK else KestrelThemeMode.LIGHT
        else -> themeMode
    }

    val isDarkAppearance = effectiveMode != KestrelThemeMode.LIGHT
    val canApplyDynamicColor =
        dynamicColorEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            effectiveMode != KestrelThemeMode.PRIVATE &&
            effectiveMode != KestrelThemeMode.AMOLED

    val context = LocalContext.current
    val colorScheme = when {
        canApplyDynamicColor -> {
            if (isDarkAppearance) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        effectiveMode == KestrelThemeMode.PRIVATE -> KestrelPrivateColorScheme
        effectiveMode == KestrelThemeMode.AMOLED -> KestrelAmoledColorScheme
        effectiveMode == KestrelThemeMode.DARK -> KestrelDarkColorScheme
        else -> KestrelLightColorScheme
    }

    val semanticColors = if (isDarkAppearance) {
        KestrelDarkSemanticColors
    } else {
        KestrelLightSemanticColors
    }

    if (!LocalInspectionMode.current) {
        val activity = LocalActivity.current as? ComponentActivity
        DisposableEffect(activity, isDarkAppearance) {
            activity?.enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.auto(
                    lightScrim = Color.TRANSPARENT,
                    darkScrim = Color.TRANSPARENT,
                ) { isDarkAppearance },
                navigationBarStyle = SystemBarStyle.auto(
                    lightScrim = DefaultLightNavScrim,
                    darkScrim = DefaultDarkNavScrim,
                ) { isDarkAppearance },
            )
            onDispose { }
        }
    }

    CompositionLocalProvider(LocalKestrelSemanticColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = KestrelTypography,
            content = content,
        )
    }
}