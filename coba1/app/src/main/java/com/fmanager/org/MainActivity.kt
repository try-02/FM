package com.fmanager.org

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fmanager.org.data.Prefs
import com.fmanager.org.data.ThemeMode
import com.fmanager.org.ui.browser.BrowserScreen
import com.fmanager.org.ui.browser.BrowserViewModel
import com.fmanager.org.ui.permission.PermissionGate
import com.fmanager.org.ui.settings.SettingsScreen
import com.fmanager.org.ui.theme.FileManagerTheme

class MainActivity : ComponentActivity() {

    private val prefs by lazy { Prefs(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val theme by prefs.theme.collectAsStateWithLifecycle()
            val dynamic by prefs.dynamicColor.collectAsStateWithLifecycle()
            val amoled by prefs.amoled.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val dark = when (theme) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            // Sinkronkan warna ikon status bar dan navigation bar dengan tema pilihan di dalam app.
            DisposableEffect(dark) {
                val style = if (dark) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }

            FileManagerTheme(themeMode = theme, dynamicColor = dynamic, amoled = amoled) {
                AppRoot(prefs)
            }
        }
    }
}

private enum class Screen { BROWSER, SETTINGS }

@Composable
private fun AppRoot(prefs: Prefs) {
    var screen by rememberSaveable { mutableStateOf(Screen.BROWSER) }

    // ViewModel dibuat setelah izin tersedia, agar pemuatan folder tidak gagal lebih dulu.
    PermissionGate {
        when (screen) {
            Screen.BROWSER -> {
                val vm: BrowserViewModel = viewModel(
                    factory = viewModelFactory {
                        initializer { BrowserViewModel(prefs, createSavedStateHandle()) }
                    },
                )
                BrowserScreen(vm = vm, onOpenSettings = { screen = Screen.SETTINGS })
            }
            Screen.SETTINGS -> SettingsScreen(prefs = prefs, onBack = { screen = Screen.BROWSER })
        }
    }
}