package app.kestrel.browser.ui.overlays

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.kestrel.browser.R
import app.kestrel.browser.engine.contract.ClearBrowsingDataOptions

@Composable
fun ClearBrowsingDataDialog(
    privateTabCount: Int,
    onConfirmClear: (ClearBrowsingDataOptions) -> Unit,
    onDismiss: () -> Unit,
) {
    var clearHistory by remember { mutableStateOf(true) }
    var clearCookiesAndSiteData by remember { mutableStateOf(false) }
    var clearSiteSettings by remember { mutableStateOf(false) }
    var clearPrivateTabs by remember(privateTabCount) { mutableStateOf(privateTabCount > 0) }
    // Bookmark sengaja default OFF agar tidak terhapus tidak sengaja.
    var clearBookmarks by remember { mutableStateOf(false) }

    val effectiveClearPrivate = clearPrivateTabs && privateTabCount > 0
    val hasAnySelection = clearHistory ||
        clearCookiesAndSiteData ||
        clearSiteSettings ||
        effectiveClearPrivate ||
        clearBookmarks

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(text = stringResource(R.string.clear_data_title))
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.clear_data_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp),
                )

                ClearOptionRow(
                    title = stringResource(R.string.clear_data_history),
                    description = stringResource(R.string.clear_data_history_desc),
                    checked = clearHistory,
                    enabled = true,
                    onCheckedChange = { clearHistory = it },
                )

                ClearOptionRow(
                    title = stringResource(R.string.clear_data_cookies_cache),
                    description = stringResource(R.string.clear_data_cookies_cache_desc),
                    checked = clearCookiesAndSiteData,
                    enabled = true,
                    onCheckedChange = { clearCookiesAndSiteData = it },
                )

                ClearOptionRow(
                    title = stringResource(R.string.clear_data_site_settings),
                    description = stringResource(R.string.clear_data_site_settings_desc),
                    checked = clearSiteSettings,
                    enabled = true,
                    onCheckedChange = { clearSiteSettings = it },
                )

                ClearOptionRow(
                    title = stringResource(R.string.clear_data_private_tabs, privateTabCount),
                    description = stringResource(R.string.clear_data_private_tabs_desc),
                    checked = effectiveClearPrivate,
                    enabled = privateTabCount > 0,
                    onCheckedChange = { clearPrivateTabs = it },
                )

                ClearOptionRow(
                    title = stringResource(R.string.clear_data_bookmarks),
                    description = stringResource(R.string.clear_data_bookmarks_desc),
                    checked = clearBookmarks,
                    enabled = true,
                    onCheckedChange = { clearBookmarks = it },
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirmClear(
                        ClearBrowsingDataOptions(
                            clearHistory = clearHistory,
                            clearNormalCookiesAndSiteData = clearCookiesAndSiteData,
                            clearBookmarks = clearBookmarks,
                            clearNormalSiteSettings = clearSiteSettings,
                            clearPrivateTabs = effectiveClearPrivate,
                        ),
                    )
                },
                enabled = hasAnySelection,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(text = stringResource(R.string.clear_data_confirm))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(text = stringResource(R.string.clear_data_cancel))
            }
        },
    )
}

@Composable
private fun ClearOptionRow(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
        )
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
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}