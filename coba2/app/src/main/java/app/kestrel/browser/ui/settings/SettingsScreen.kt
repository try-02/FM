package app.kestrel.browser.ui.settings

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.kestrel.browser.R
import app.kestrel.browser.core.model.AppThemePreference
import app.kestrel.browser.core.model.SearchEnginePreset
import app.kestrel.browser.core.model.ToolbarPosition
import app.kestrel.browser.core.model.UserPreferences

@Composable
fun SettingsScreen(
    preferences: UserPreferences,
    onSelectTheme: (AppThemePreference) -> Unit,
    onToggleDynamicColor: (Boolean) -> Unit,
    onSelectToolbarPosition: (ToolbarPosition) -> Unit,
    onSelectSearchEngine: (SearchEnginePreset) -> Unit,
    onToggleHttpsFirst: (Boolean) -> Unit,
    onToggleStrictLocalHttpConfirm: (Boolean) -> Unit,
    onToggleShieldGlobal: (Boolean) -> Unit,
    onToggleBlockThirdPartyCookies: (Boolean) -> Unit,
    onToggleJavaScript: (Boolean) -> Unit,
    onToggleSafeBrowsing: (Boolean) -> Unit,
    onToggleStripTrackingOnShare: (Boolean) -> Unit,
    onOpenClearDataDialog: () -> Unit,
    onConfirmResetDefaults: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val backdropInteraction = remember { MutableInteractionSource() }
    var showResetConfirmDialog by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = backdropInteraction,
                indication = null,
                onClick = {},
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_back),
                        contentDescription = stringResource(R.string.settings_cd_back),
                    )
                }

                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 680.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Bagian 1: Tampilan
                    SettingsSectionCard(title = stringResource(R.string.settings_section_appearance)) {
                        Text(
                            text = stringResource(R.string.settings_theme_label),
                            style = MaterialTheme.typography.titleSmall,
                        )

                        val themeOptions = listOf(
                            AppThemePreference.SYSTEM to stringResource(R.string.settings_theme_system),
                            AppThemePreference.LIGHT to stringResource(R.string.settings_theme_light),
                            AppThemePreference.DARK to stringResource(R.string.settings_theme_dark),
                            AppThemePreference.AMOLED to stringResource(R.string.settings_theme_amoled),
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            themeOptions.forEach { (option, label) ->
                                FilterChip(
                                    selected = preferences.theme == option,
                                    onClick = { onSelectTheme(option) },
                                    label = { Text(text = label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    ),
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                )
                            }
                        }

                        val canToggleDynamic =
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                                preferences.theme != AppThemePreference.AMOLED

                        SettingSwitchRow(
                            title = stringResource(R.string.settings_dynamic_color_title),
                            description = stringResource(
                                if (canToggleDynamic) {
                                    R.string.settings_dynamic_color_desc
                                } else {
                                    R.string.settings_dynamic_color_disabled_desc
                                },
                            ),
                            checked = preferences.dynamicColorEnabled && canToggleDynamic,
                            enabled = canToggleDynamic,
                            onCheckedChange = onToggleDynamicColor,
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Text(
                            text = stringResource(R.string.settings_toolbar_pos_label),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = stringResource(R.string.settings_toolbar_pos_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        val toolbarOptions = listOf(
                            ToolbarPosition.BOTTOM to stringResource(R.string.settings_toolbar_bottom),
                            ToolbarPosition.TOP to stringResource(R.string.settings_toolbar_top),
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            toolbarOptions.forEach { (position, label) ->
                                FilterChip(
                                    selected = preferences.toolbarPosition == position,
                                    onClick = { onSelectToolbarPosition(position) },
                                    label = { Text(text = label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    ),
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                )
                            }
                        }
                    }

                    // Bagian 2: Mesin Pencari
                    SettingsSectionCard(title = stringResource(R.string.settings_section_search)) {
                        SearchEnginePreset.entries.forEach { preset ->
                            val selected = preferences.searchEngine == preset
                            val domainLabel = preset.searchTemplate
                                .removePrefix("https://")
                                .substringBefore('/')

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .selectable(
                                        selected = selected,
                                        role = Role.RadioButton,
                                        onClick = { onSelectSearchEngine(preset) },
                                    )
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                RadioButton(
                                    selected = selected,
                                    onClick = null,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = preset.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Text(
                                        text = domainLabel,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    // Bagian 3: Privasi & Keamanan
                    SettingsSectionCard(title = stringResource(R.string.settings_section_privacy)) {
                        SettingSwitchRow(
                            title = stringResource(R.string.settings_https_first_title),
                            description = stringResource(R.string.settings_https_first_desc),
                            checked = preferences.httpsFirstEnabled,
                            onCheckedChange = onToggleHttpsFirst,
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        SettingSwitchRow(
                            title = stringResource(R.string.settings_local_http_title),
                            description = stringResource(R.string.settings_local_http_desc),
                            checked = preferences.strictLocalHttpConfirm,
                            onCheckedChange = onToggleStrictLocalHttpConfirm,
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        SettingSwitchRow(
                            title = stringResource(R.string.settings_shield_global_title),
                            description = stringResource(R.string.settings_shield_global_desc),
                            checked = preferences.shieldEnabledGlobally,
                            onCheckedChange = onToggleShieldGlobal,
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        SettingSwitchRow(
                            title = stringResource(R.string.settings_block_3p_cookies_title),
                            description = stringResource(R.string.settings_block_3p_cookies_desc),
                            checked = preferences.thirdPartyCookiesBlocked,
                            onCheckedChange = onToggleBlockThirdPartyCookies,
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        SettingSwitchRow(
                            title = stringResource(R.string.settings_javascript_title),
                            description = stringResource(R.string.settings_javascript_desc),
                            checked = preferences.javaScriptEnabled,
                            onCheckedChange = onToggleJavaScript,
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        SettingSwitchRow(
                            title = stringResource(R.string.settings_safe_browsing_title),
                            description = stringResource(R.string.settings_safe_browsing_desc),
                            checked = preferences.safeBrowsingEnabled,
                            onCheckedChange = onToggleSafeBrowsing,
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        SettingSwitchRow(
                            title = stringResource(R.string.settings_strip_tracking_title),
                            description = stringResource(R.string.settings_strip_tracking_desc),
                            checked = preferences.stripTrackingParamsOnShare,
                            onCheckedChange = onToggleStripTrackingOnShare,
                        )
                    }

                    // Bagian 4: Data & Penyimpanan
                    SettingsSectionCard(title = stringResource(R.string.settings_section_data)) {
                        OutlinedButton(
                            onClick = onOpenClearDataDialog,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(text = stringResource(R.string.settings_clear_data_action))
                        }

                        OutlinedButton(
                            onClick = { showResetConfirmDialog = true },
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.error.copy(alpha = 0.6f),
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(text = stringResource(R.string.settings_reset_defaults_action))
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }

    if (showResetConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showResetConfirmDialog = false },
            title = { Text(text = stringResource(R.string.settings_reset_confirm_title)) },
            text = { Text(text = stringResource(R.string.settings_reset_confirm_desc)) },
            confirmButton = {
                Button(
                    onClick = {
                        showResetConfirmDialog = false
                        onConfirmResetDefaults()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(text = stringResource(R.string.settings_reset_confirm_button))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showResetConfirmDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(text = stringResource(R.string.settings_action_cancel))
                }
            },
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { heading() },
            )
            content()
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
        )
    }
}