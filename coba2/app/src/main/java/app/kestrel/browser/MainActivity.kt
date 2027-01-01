package app.kestrel.browser

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.kestrel.browser.ui.FoundationShellScreen
import app.kestrel.browser.ui.theme.KestrelTheme
import app.kestrel.browser.ui.theme.KestrelThemeMode

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val appContainer = (application as KestrelApplication).container

        setContent {
            var themeMode by rememberSaveable { mutableStateOf(KestrelThemeMode.SYSTEM) }
            var dynamicColorEnabled by rememberSaveable { mutableStateOf(false) }

            KestrelTheme(
                themeMode = themeMode,
                dynamicColorEnabled = dynamicColorEnabled,
            ) {
                FoundationShellScreen(
                    themeMode = themeMode,
                    dynamicColorEnabled = dynamicColorEnabled,
                    isDebugBuild = appContainer.isDebugBuild,
                    onThemeModeChange = { selectedMode -> themeMode = selectedMode },
                    onDynamicColorChange = { enabled -> dynamicColorEnabled = enabled },
                )
            }
        }
    }
}