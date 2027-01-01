package app.kestrel.browser.ui.overlays

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kestrel.browser.R
import app.kestrel.browser.core.model.ConnectionSecurityState
import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.engine.contract.TabNavigationSnapshot
import app.kestrel.browser.ui.theme.KestrelThemeDefaults

/**
 * Sheet bawah native Compose untuk Info Situs, status TLS, toggle Kestrel Shield per-situs,
 * daftar tracker terblokir di RAM, dan ringkasan perlindungan jujur sesuai pengaturan aktif.
 */
@Composable
fun SiteInfoSheet(
    snapshot: TabNavigationSnapshot,
    isDocumentStartScriptSupported: Boolean,
    thirdPartyCookiesBlocked: Boolean,
    javaScriptEnabled: Boolean,
    stripTrackingParamsOnShare: Boolean,
    onToggleShield: (Boolean) -> Unit,
    onCopyUrl: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = KestrelThemeDefaults.semanticColors
    val scrimInteraction = remember { MutableInteractionSource() }
    val sheetInteraction = remember { MutableInteractionSource() }

    val hostLabel = snapshot.displayHost.ifBlank { snapshot.currentUrl }
    val isPrivate = snapshot.sessionType == SessionType.PRIVATE

    val (statusIcon, statusTint, statusContainer, statusOnContainer, statusLabel) = when (snapshot.securityState) {
        ConnectionSecurityState.SECURE_HTTPS -> ConnectionBadgeStyle(
            iconRes = R.drawable.ic_lock,
            tint = semantic.safe,
            container = semantic.safeContainer,
            onContainer = semantic.onSafeContainer,
            label = stringResource(R.string.site_info_connection_secure),
        )
        ConnectionSecurityState.INSECURE_HTTP -> ConnectionBadgeStyle(
            iconRes = R.drawable.ic_warning,
            tint = semantic.warning,
            container = semantic.warningContainer,
            onContainer = semantic.onWarningContainer,
            label = stringResource(R.string.site_info_connection_http),
        )
        ConnectionSecurityState.SSL_BYPASS_ACTIVE -> ConnectionBadgeStyle(
            iconRes = R.drawable.ic_warning,
            tint = semantic.warning,
            container = semantic.warningContainer,
            onContainer = semantic.onWarningContainer,
            label = stringResource(R.string.site_info_connection_ssl_bypass),
        )
        ConnectionSecurityState.SSL_ERROR_BLOCKED,
        ConnectionSecurityState.SAFE_BROWSING_BLOCKED,
        -> ConnectionBadgeStyle(
            iconRes = R.drawable.ic_gpp_bad,
            tint = semantic.danger,
            container = semantic.dangerContainer,
            onContainer = semantic.onDangerContainer,
            label = stringResource(R.string.site_info_connection_danger),
        )
        ConnectionSecurityState.NEUTRAL_START_PAGE -> ConnectionBadgeStyle(
            iconRes = R.drawable.ic_shield,
            tint = MaterialTheme.colorScheme.primary,
            container = MaterialTheme.colorScheme.primaryContainer,
            onContainer = MaterialTheme.colorScheme.onPrimaryContainer,
            label = stringResource(R.string.site_info_connection_neutral),
        )
    }

    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(
                    interactionSource = scrimInteraction,
                    indication = null,
                    onClick = onDismiss,
                ),
        )

        Surface(
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            tonalElevation = 4.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .clickable(
                    interactionSource = sheetInteraction,
                    indication = null,
                    onClick = {},
                ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                        ),
                    )
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.outlineVariant),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_shield),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = stringResource(R.string.site_info_title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { heading() },
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.site_info_action_close),
                        )
                    }
                }

                // Bagian 1: Host & Status Koneksi
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = hostLabel,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Surface(
                        color = statusContainer,
                        contentColor = statusOnContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                painter = painterResource(statusIcon),
                                contentDescription = null,
                                tint = statusTint,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = statusLabel,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }

                    if (snapshot.urlWarnings.hasAnyWarning) {
                        val warningMessage = if (snapshot.urlWarnings.hasUserInfo) {
                            stringResource(R.string.omnibox_url_warning_userinfo)
                        } else {
                            stringResource(R.string.omnibox_url_warning_suspicious)
                        }
                        Surface(
                            color = semantic.warningContainer,
                            contentColor = semantic.onWarningContainer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_warning),
                                    contentDescription = null,
                                    tint = semantic.warning,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = warningMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Bagian 2: Toggle Shield per-situs
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .toggleable(
                            value = snapshot.isShieldActiveForSite,
                            role = Role.Switch,
                            onValueChange = onToggleShield,
                        )
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.site_info_shield_toggle_title),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(
                                if (isPrivate) {
                                    R.string.site_info_shield_toggle_desc_private
                                } else {
                                    R.string.site_info_shield_toggle_desc_normal
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Switch(
                        checked = snapshot.isShieldActiveForSite,
                        onCheckedChange = null,
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Bagian 3: Daftar pelacak diblokir di RAM
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(
                            R.string.site_info_blocked_header,
                            snapshot.shieldStats.blockedCount,
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.semantics { heading() },
                    )

                    if (snapshot.shieldStats.blockedHosts.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            snapshot.shieldStats.blockedHosts.forEach { domain ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    shape = RoundedCornerShape(10.dp),
                                    border = androidx.compose.foundation.BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant,
                                    ),
                                ) {
                                    Text(
                                        text = domain,
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    } else {
                        Text(
                            text = stringResource(
                                if (snapshot.isShieldActiveForSite) {
                                    R.string.site_info_blocked_empty_active
                                } else {
                                    R.string.site_info_blocked_empty_paused
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Text(
                        text = stringResource(R.string.site_info_blocked_ram_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Bagian 4: Ringkasan Perlindungan Aktif (jujur sesuai pengaturan pengguna)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.site_info_protections_header),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.semantics { heading() },
                    )

                    val protectionLines = listOf(
                        stringResource(
                            if (thirdPartyCookiesBlocked) {
                                R.string.site_info_protection_cookies_blocked
                            } else {
                                R.string.site_info_protection_cookies_allowed
                            },
                        ),
                        stringResource(
                            if (snapshot.isShieldActiveForSite) {
                                R.string.site_info_protection_gpc_header_active
                            } else {
                                R.string.site_info_protection_gpc_header_paused
                            },
                        ),
                        stringResource(
                            if (isDocumentStartScriptSupported) {
                                R.string.site_info_protection_gpc_js_enabled
                            } else {
                                R.string.site_info_protection_gpc_js_unsupported
                            },
                        ),
                        stringResource(
                            if (javaScriptEnabled) {
                                R.string.site_info_protection_js_enabled
                            } else {
                                R.string.site_info_protection_js_disabled
                            },
                        ),
                    )

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            protectionLines.forEach { line ->
                                Text(
                                    text = "• $line",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                // Bagian 5: Aksi
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val canCopy = snapshot.currentUrl.startsWith("https://") ||
                        snapshot.currentUrl.startsWith("http://")
                    OutlinedButton(
                        onClick = onCopyUrl,
                        enabled = canCopy,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_content_copy),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(
                                if (stripTrackingParamsOnShare) {
                                    R.string.site_info_action_copy_clean
                                } else {
                                    R.string.site_info_action_copy_raw
                                },
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(text = stringResource(R.string.site_info_action_close))
                    }
                }
            }
        }
    }
}

private data class ConnectionBadgeStyle(
    val iconRes: Int,
    val tint: Color,
    val container: Color,
    val onContainer: Color,
    val label: String,
)