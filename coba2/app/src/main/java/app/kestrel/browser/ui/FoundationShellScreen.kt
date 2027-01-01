package app.kestrel.browser.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.kestrel.browser.R
import app.kestrel.browser.ui.theme.KestrelTheme
import app.kestrel.browser.ui.theme.KestrelThemeDefaults
import app.kestrel.browser.ui.theme.KestrelThemeMode

private enum class FoundationWidthClass {
    COMPACT,
    MEDIUM,
    EXPANDED,
}

@Composable
fun FoundationShellScreen(
    themeMode: KestrelThemeMode,
    dynamicColorEnabled: Boolean,
    isDebugBuild: Boolean,
    onThemeModeChange: (KestrelThemeMode) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val systemDark = isSystemInDarkTheme()
    val effectiveMode = when (themeMode) {
        KestrelThemeMode.SYSTEM -> if (systemDark) KestrelThemeMode.DARK else KestrelThemeMode.LIGHT
        else -> themeMode
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            val widthClass = when {
                maxWidth < 600.dp -> FoundationWidthClass.COMPACT
                maxWidth < 840.dp -> FoundationWidthClass.MEDIUM
                else -> FoundationWidthClass.EXPANDED
            }

            val contentMaxWidth = when (widthClass) {
                FoundationWidthClass.COMPACT -> 600.dp
                FoundationWidthClass.MEDIUM -> 840.dp
                FoundationWidthClass.EXPANDED -> 1040.dp
            }

            Column(
                modifier = Modifier
                    .widthIn(max = contentMaxWidth)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                FoundationHeader(effectiveMode = effectiveMode)

                if (widthClass == FoundationWidthClass.COMPACT) {
                    ThemeControlCard(
                        effectiveMode = effectiveMode,
                        dynamicColorEnabled = dynamicColorEnabled,
                        onThemeModeChange = onThemeModeChange,
                        onDynamicColorChange = onDynamicColorChange,
                    )
                    FoundationStatusCard(
                        widthClass = widthClass,
                        isDebugBuild = isDebugBuild,
                    )
                    SecurityPaletteCard()
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            ThemeControlCard(
                                effectiveMode = effectiveMode,
                                dynamicColorEnabled = dynamicColorEnabled,
                                onThemeModeChange = onThemeModeChange,
                                onDynamicColorChange = onDynamicColorChange,
                            )
                            SecurityPaletteCard()
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            FoundationStatusCard(
                                widthClass = widthClass,
                                isDebugBuild = isDebugBuild,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FoundationHeader(effectiveMode: KestrelThemeMode) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shape = RoundedCornerShape(20.dp),
        ) {
            Text(
                text = stringResource(R.string.foundation_badge_phase0),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }

        Text(
            text = stringResource(R.string.foundation_title),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.semantics { heading() },
        )

        Text(
            text = stringResource(R.string.foundation_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (effectiveMode == KestrelThemeMode.PRIVATE) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.foundation_private_notice),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
    }
}

@Composable
private fun ThemeControlCard(
    effectiveMode: KestrelThemeMode,
    dynamicColorEnabled: Boolean,
    onThemeModeChange: (KestrelThemeMode) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
) {
    val isDynamicColorSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val canToggleDynamicColor =
        isDynamicColorSupported &&
            effectiveMode != KestrelThemeMode.PRIVATE &&
            effectiveMode != KestrelThemeMode.AMOLED

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(20.dp),
            ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.foundation_theme_section),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )

            val themeOptions = listOf(
                KestrelThemeMode.LIGHT to stringResource(R.string.foundation_theme_light),
                KestrelThemeMode.DARK to stringResource(R.string.foundation_theme_dark),
                KestrelThemeMode.AMOLED to stringResource(R.string.foundation_theme_amoled),
                KestrelThemeMode.PRIVATE to stringResource(R.string.foundation_theme_private),
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                themeOptions.forEach { (mode, label) ->
                    val selected = effectiveMode == mode
                    FilterChip(
                        selected = selected,
                        onClick = { onThemeModeChange(mode) },
                        label = { Text(text = label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .toggleable(
                        value = dynamicColorEnabled,
                        enabled = canToggleDynamicColor,
                        role = Role.Switch,
                        onValueChange = onDynamicColorChange,
                    )
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.foundation_dynamic_color_label),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (isDynamicColorSupported) {
                            stringResource(R.string.foundation_dynamic_color_desc)
                        } else {
                            stringResource(R.string.foundation_dynamic_color_unavailable)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Switch(
                    checked = dynamicColorEnabled && canToggleDynamicColor,
                    onCheckedChange = null,
                    enabled = canToggleDynamicColor,
                )
            }
        }
    }
}

@Composable
private fun FoundationStatusCard(
    widthClass: FoundationWidthClass,
    isDebugBuild: Boolean,
) {
    val layoutText = when (widthClass) {
        FoundationWidthClass.COMPACT -> stringResource(R.string.foundation_status_layout_compact)
        FoundationWidthClass.MEDIUM -> stringResource(R.string.foundation_status_layout_medium)
        FoundationWidthClass.EXPANDED -> stringResource(R.string.foundation_status_layout_expanded)
    }

    val buildText = if (isDebugBuild) {
        stringResource(R.string.foundation_status_build_debug)
    } else {
        stringResource(R.string.foundation_status_build_release)
    }

    val statusItems = listOf(
        layoutText,
        buildText,
        stringResource(R.string.foundation_status_backup),
        stringResource(R.string.foundation_status_permissions),
        stringResource(R.string.foundation_status_engine_pending),
    )

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(20.dp),
            ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.foundation_status_section),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )

            statusItems.forEach { item ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = item,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SecurityPaletteCard() {
    val semantic = KestrelThemeDefaults.semanticColors

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(20.dp),
            ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.foundation_security_palette_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )

            SecurityBadgeRow(
                dotColor = semantic.safe,
                containerColor = semantic.safeContainer,
                textColor = semantic.onSafeContainer,
                label = stringResource(R.string.foundation_security_safe),
            )
            SecurityBadgeRow(
                dotColor = semantic.warning,
                containerColor = semantic.warningContainer,
                textColor = semantic.onWarningContainer,
                label = stringResource(R.string.foundation_security_warning),
            )
            SecurityBadgeRow(
                dotColor = semantic.danger,
                containerColor = semantic.dangerContainer,
                textColor = semantic.onDangerContainer,
                label = stringResource(R.string.foundation_security_danger),
            )
        }
    }
}

@Composable
private fun SecurityBadgeRow(
    dotColor: Color,
    containerColor: Color,
    textColor: Color,
    label: String,
) {
    Surface(
        color = containerColor,
        contentColor = textColor,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun FoundationShellLightPreview() {
    KestrelTheme(themeMode = KestrelThemeMode.LIGHT) {
        FoundationShellScreen(
            themeMode = KestrelThemeMode.LIGHT,
            dynamicColorEnabled = false,
            isDebugBuild = true,
            onThemeModeChange = {},
            onDynamicColorChange = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun FoundationShellPrivatePreview() {
    KestrelTheme(themeMode = KestrelThemeMode.PRIVATE) {
        FoundationShellScreen(
            themeMode = KestrelThemeMode.PRIVATE,
            dynamicColorEnabled = false,
            isDebugBuild = false,
            onThemeModeChange = {},
            onDynamicColorChange = {},
        )
    }
}