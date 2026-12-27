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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fmanager.org.data.AppContainer
import com.fmanager.org.data.ThemeMode
import com.fmanager.org.diag.Diagnostics
import com.fmanager.org.ui.browser.BrowserScreen
import com.fmanager.org.ui.browser.BrowserViewModel
import com.fmanager.org.ui.diag.LogViewerDialog
import com.fmanager.org.ui.permission.PermissionGate
import com.fmanager.org.ui.settings.SettingsScreen
import com.fmanager.org.ui.theme.FileManagerTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val container by lazy { (application as FileManagerApp).container }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val prefs = container.prefs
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
                AppRoot(container)
            }
        }
    }
}

private enum class Screen { BROWSER, SETTINGS }

@Composable
private fun AppRoot(container: AppContainer) {
    val prefs = container.prefs
    var screen by rememberSaveable { mutableStateOf(Screen.BROWSER) }
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var crashDismissed by rememberSaveable { mutableStateOf(false) }
    var pendingCrash by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(crashDismissed) {
        if (!crashDismissed) {
            pendingCrash = Diagnostics.readCrashLog(appContext)
        }
    }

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

    pendingCrash?.let { trace ->
        LogViewerDialog(
            title = stringResource(R.string.diag_crash_title),
            content = trace,
            onDismiss = {
                crashDismissed = true
                pendingCrash = null
            },
            onClear = {
                crashDismissed = true
                pendingCrash = null
                scope.launch { Diagnostics.clearCrashLog(appContext) }
            },
        )
    }
}