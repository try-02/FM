package app.kestrel.browser.ui.tabs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kestrel.browser.R
import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.core.model.TabId
import app.kestrel.browser.engine.contract.TabLifecycleState
import app.kestrel.browser.engine.tab.TabManagerSnapshot
import app.kestrel.browser.engine.tab.TabSummary
import app.kestrel.browser.ui.theme.KestrelThemeDefaults

/**
 * Overlay pengelola tab penuh yang adaptif (menggunakan Material 3 stabil tanpa ExperimentalMaterial3Api).
 */
@Composable
fun TabSwitcherSheet(
    tabManagerSnapshot: TabManagerSnapshot,
    selectedSegment: SessionType,
    onSelectSegment: (SessionType) -> Unit,
    onSelectTab: (TabId) -> Unit,
    onCloseTab: (TabId) -> Unit,
    onNewTab: (SessionType) -> Unit,
    onBurnPrivateTabs: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = KestrelThemeDefaults.semanticColors
    val backdropInteraction = remember { MutableInteractionSource() }
    val visibleTabs = remember(tabManagerSnapshot.tabs, selectedSegment) {
        tabManagerSnapshot.tabs.filter { it.sessionType == selectedSegment }
    }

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
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.tab_switcher_title),
                    style = MaterialTheme.typography.titleLarge,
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
                        contentDescription = stringResource(R.string.tab_switcher_cd_close_sheet),
                    )
                }
            }

            // Segmented Switcher: Normal | Privat
            val segments = listOf(
                SessionType.NORMAL to stringResource(
                    R.string.tab_switcher_segment_normal,
                    tabManagerSnapshot.normalTabCount,
                ),
                SessionType.PRIVATE to stringResource(
                    R.string.tab_switcher_segment_private,
                    tabManagerSnapshot.privateTabCount,
                ),
            )

            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                segments.forEachIndexed { index, (type, label) ->
                    SegmentedButton(
                        selected = selectedSegment == type,
                        onClick = { onSelectSegment(type) },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = segments.size,
                        ),
                        icon = {
                            if (type == SessionType.PRIVATE) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_incognito),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else {
                                Icon(
                                    painter = painterResource(R.drawable.ic_shield),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(
                            text = label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Peringatan jujur bila isolasi ProfileStore tidak tersedia di WebView perangkat
            if (selectedSegment == SessionType.PRIVATE && !tabManagerSnapshot.isPrivateProfileIsolated) {
                Surface(
                    color = semantic.warningContainer,
                    contentColor = semantic.onWarningContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_warning),
                            contentDescription = null,
                            tint = semantic.warning,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = stringResource(R.string.private_isolation_limited_warning),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            // Daftar Kartu Tab / Empty State Privat
            Box(modifier = Modifier.weight(1f)) {
                if (selectedSegment == SessionType.PRIVATE && visibleTabs.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 32.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_incognito),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(48.dp),
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = stringResource(R.string.tab_switcher_empty_private),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 160.dp),
                        contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(
                            items = visibleTabs,
                            key = { it.tabId.value },
                        ) { tab ->
                            TabGridCard(
                                tab = tab,
                                onSelect = { onSelectTab(tab.tabId) },
                                onClose = { onCloseTab(tab.tabId) },
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Bottom Action Bar: + Tab Baru (+ Burn khusus segmen Privat bila ada tab privat)
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(
                        onClick = { onNewTab(selectedSegment) },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_add),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(
                                if (selectedSegment == SessionType.PRIVATE) {
                                    R.string.tab_switcher_new_private
                                } else {
                                    R.string.tab_switcher_new_normal
                                },
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    if (selectedSegment == SessionType.PRIVATE && tabManagerSnapshot.privateTabCount > 0) {
                        OutlinedButton(
                            onClick = onBurnPrivateTabs,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = semantic.danger,
                            ),
                            border = BorderStroke(1.dp, semantic.danger.copy(alpha = 0.6f)),
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_burn),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.tab_switcher_burn_private),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabGridCard(
    tab: TabSummary,
    onSelect: () -> Unit,
    onClose: () -> Unit,
) {
    val untitledHome = stringResource(R.string.tab_switcher_untitled_home)
    val cardTitle = tab.title.ifBlank {
        if (tab.isOnStartPage) {
            untitledHome
        } else {
            tab.displayHost.ifBlank { tab.currentUrl }
        }
    }
    val cardDomain = if (tab.isOnStartPage) {
        ""
    } else {
        tab.displayHost.ifBlank { tab.currentUrl }
    }

    val statusText = when {
        tab.lifecycleState == TabLifecycleState.DISCARDED -> stringResource(R.string.tab_switcher_status_discarded)
        tab.isActive -> stringResource(R.string.tab_switcher_status_active)
        else -> stringResource(R.string.tab_switcher_status_warm)
    }

    val borderStroke = if (tab.isActive) {
        BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }

    Surface(
        color = if (tab.isActive) {
            MaterialTheme.colorScheme.surfaceContainerLow
        } else {
            MaterialTheme.colorScheme.surface
        },
        shape = RoundedCornerShape(16.dp),
        border = borderStroke,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 132.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onSelect),
    ) {
        Column(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(
                        when {
                            tab.sessionType == SessionType.PRIVATE -> R.drawable.ic_incognito
                            tab.isOnStartPage -> R.drawable.ic_home
                            else -> R.drawable.ic_shield
                        },
                    ),
                    contentDescription = null,
                    tint = if (tab.isActive) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(18.dp),
                )

                Spacer(modifier = Modifier.width(6.dp))

                Surface(
                    color = when {
                        tab.lifecycleState == TabLifecycleState.DISCARDED -> {
                            MaterialTheme.colorScheme.surfaceVariant
                        }
                        tab.isActive -> MaterialTheme.colorScheme.primaryContainer
                        else -> MaterialTheme.colorScheme.secondaryContainer
                    },
                    contentColor = when {
                        tab.lifecycleState == TabLifecycleState.DISCARDED -> {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        tab.isActive -> MaterialTheme.colorScheme.onPrimaryContainer
                        else -> MaterialTheme.colorScheme.onSecondaryContainer
                    },
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                IconButton(
                    onClick = onClose,
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.tab_switcher_cd_close_tab, cardTitle),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Column(
                modifier = Modifier.padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = cardTitle,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                if (cardDomain.isNotEmpty()) {
                    Text(
                        text = cardDomain,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}