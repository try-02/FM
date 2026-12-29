package com.fmanager.org.ui.settings

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fmanager.org.BuildConfig
import com.fmanager.org.R
import com.fmanager.org.data.Prefs
import com.fmanager.org.data.ThemeMode
import com.fmanager.org.diag.Diagnostics
import com.fmanager.org.ui.components.AppSectionLabel
import com.fmanager.org.ui.diag.LogViewerDialog
import kotlinx.coroutines.launch

private enum class DiagLogKind { CRASH, STRICT_MODE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(prefs: Prefs, onBack: () -> Unit) {
    val theme by prefs.theme.collectAsStateWithLifecycle()
    val dynamic by prefs.dynamicColor.collectAsStateWithLifecycle()
    val amoled by prefs.amoled.collectAsStateWithLifecycle()
    val hidden by prefs.showHidden.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeLog by remember { mutableStateOf<Pair<DiagLogKind, String>?>(null) }

    BackHandler(onBack = onBack)

    val bottomInsets = WindowInsets.navigationBars
        .union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(bottomInsets)
                .padding(bottom = 16.dp),
        ) {
            AppSectionLabel(stringResource(R.string.settings_theme))
            Column(modifier = Modifier.selectableGroup()) {
                ThemeMode.entries.forEach { mode ->
                    ListItem(
                        modifier = Modifier
                            .padding(horizontal = 8.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .selectable(
                                selected = theme == mode,
                                onClick = { prefs.setTheme(mode) },
                                role = Role.RadioButton,
                            ),
                        leadingContent = {
                            RadioButton(selected = theme == mode, onClick = null)
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    ) { Text(themeLabel(mode)) }
                }
            }

            AppSectionLabel(stringResource(R.string.settings_section_appearance))
            SwitchItem(
                title = stringResource(R.string.settings_dynamic),
                description = stringResource(R.string.settings_dynamic_desc),
                checked = dynamic,
                onChange = prefs::setDynamicColor,
            )
            SwitchItem(
                title = stringResource(R.string.settings_amoled),
                description = stringResource(R.string.settings_amoled_desc),
                checked = amoled,
                onChange = prefs::setAmoled,
            )

            AppSectionLabel(stringResource(R.string.settings_section_files))
            SwitchItem(
                title = stringResource(R.string.settings_hidden),
                description = stringResource(R.string.settings_hidden_desc),
                checked = hidden,
                onChange = prefs::setShowHidden,
            )

            AppSectionLabel(stringResource(R.string.settings_section_general))
            ListItem(
                modifier = Modifier.padding(horizontal = 8.dp),
                supportingContent = { Text(stringResource(R.string.settings_language_desc)) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            ) { Text(stringResource(R.string.settings_language)) }

            AppSectionLabel(stringResource(R.string.settings_section_diagnostics))
            ListItem(
                modifier = Modifier.padding(horizontal = 8.dp),
                supportingContent = { Text(BuildConfig.VERSION_NAME) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            ) { Text(stringResource(R.string.settings_build_version)) }
            ListItem(
                modifier = Modifier
                    .padding(horizontal = 8.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .clickable {
                        scope.launch {
                            val log = Diagnostics.readCrashLog(context)
                            if (log != null) {
                                activeLog = DiagLogKind.CRASH to log
                            } else {
                                Toast.makeText(context, R.string.diag_crash_empty, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                supportingContent = { Text(stringResource(R.string.diag_crash_desc)) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            ) { Text(stringResource(R.string.diag_crash_title)) }

            if (BuildConfig.DEBUG) {
                ListItem(
                    modifier = Modifier
                        .padding(horizontal = 8.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .clickable {
                            scope.launch {
                                val log = Diagnostics.readStrictModeLog(context)
                                if (log != null) {
                                    activeLog = DiagLogKind.STRICT_MODE to log
                                } else {
                                    Toast.makeText(context, R.string.diag_strict_empty, Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                    supportingContent = { Text(stringResource(R.string.diag_strict_desc)) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                ) { Text(stringResource(R.string.diag_strict_title)) }
            }
        }
    }

    activeLog?.let { (kind, content) ->
        LogViewerDialog(
            title = stringResource(
                if (kind == DiagLogKind.CRASH) R.string.diag_crash_title else R.string.diag_strict_title,
            ),
            content = content,
            onDismiss = { activeLog = null },
            onClear = {
                activeLog = null
                scope.launch {
                    if (kind == DiagLogKind.CRASH) {
                        Diagnostics.clearCrashLog(context)
                    } else {
                        Diagnostics.clearStrictModeLog(context)
                    }
                }
            },
        )
    }
}

@Composable
private fun SwitchItem(
    title: String,
    description: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    ListItem(
        modifier = Modifier
            .padding(horizontal = 8.dp)
            .clip(MaterialTheme.shapes.medium)
            .toggleable(
                value = checked,
                onValueChange = onChange,
                role = Role.Switch,
            ),
        supportingContent = { Text(description) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) { Text(title) }
}

@Composable
private fun themeLabel(mode: ThemeMode): String = stringResource(
    when (mode) {
        ThemeMode.SYSTEM -> R.string.theme_system
        ThemeMode.LIGHT -> R.string.theme_light
        ThemeMode.DARK -> R.string.theme_dark
    },
)