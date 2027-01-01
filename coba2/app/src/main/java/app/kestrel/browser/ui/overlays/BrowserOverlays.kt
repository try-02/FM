package app.kestrel.browser.ui.overlays

import android.content.Intent
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.kestrel.browser.R
import app.kestrel.browser.core.model.ConnectionSecurityState
import app.kestrel.browser.core.model.EngineLoadError
import app.kestrel.browser.core.model.InsecureHttpReason
import app.kestrel.browser.core.model.SslErrorReason
import app.kestrel.browser.core.model.WebPermissionKind
import app.kestrel.browser.engine.contract.EngineErrorState
import app.kestrel.browser.engine.contract.ExternalAppPrompt
import app.kestrel.browser.engine.contract.HttpWarningChallenge
import app.kestrel.browser.engine.contract.PermissionPrompt
import app.kestrel.browser.engine.contract.SslErrorChallenge
import app.kestrel.browser.security.IntentSanitizer
import app.kestrel.browser.ui.theme.KestrelThemeDefaults

@Composable
fun SslErrorInterstitial(
    challenge: SslErrorChallenge,
    onBackToSafety: () -> Unit,
    onProceedUnsafe: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = KestrelThemeDefaults.semanticColors
    var showAdvanced by remember(challenge.hostPortKey) { mutableStateOf(false) }

    val reasonText = when (challenge.reason) {
        SslErrorReason.EXPIRED -> stringResource(R.string.ssl_reason_expired)
        SslErrorReason.NOT_YET_VALID -> stringResource(R.string.ssl_reason_not_yet_valid)
        SslErrorReason.ID_MISMATCH -> stringResource(R.string.ssl_reason_id_mismatch)
        SslErrorReason.UNTRUSTED_CA -> stringResource(R.string.ssl_reason_untrusted_ca)
        SslErrorReason.DATE_INVALID -> stringResource(R.string.ssl_reason_date_invalid)
        SslErrorReason.INVALID -> stringResource(R.string.ssl_reason_invalid)
        SslErrorReason.UNKNOWN -> stringResource(R.string.ssl_reason_unknown)
    }

    OpaqueInterstitialContainer(modifier = modifier) {
        Icon(
            painter = painterResource(R.drawable.ic_gpp_bad),
            contentDescription = null,
            tint = semantic.danger,
            modifier = Modifier.size(48.dp),
        )

        Text(
            text = stringResource(R.string.ssl_title),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.semantics { heading() },
        )

        Text(
            text = stringResource(R.string.ssl_subtitle, challenge.host),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Surface(
            color = semantic.dangerContainer,
            contentColor = semantic.onDangerContainer,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = reasonText,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(14.dp),
            )
        }

        Button(
            onClick = onBackToSafety,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp),
        ) {
            Text(text = stringResource(R.string.ssl_action_back_to_safety))
        }

        TextButton(
            onClick = { showAdvanced = !showAdvanced },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
        ) {
            Text(text = stringResource(R.string.ssl_action_toggle_details))
        }

        if (showAdvanced) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ssl_advanced_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = onProceedUnsafe,
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = semantic.danger,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(text = stringResource(R.string.ssl_action_proceed_unsafe))
                    }
                }
            }
        }
    }
}

@Composable
fun InsecureHttpInterstitial(
    challenge: HttpWarningChallenge,
    onCancel: () -> Unit,
    onProceedHttp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = KestrelThemeDefaults.semanticColors
    val description = when (challenge.reason) {
        InsecureHttpReason.LOCAL_NETWORK_HTTP -> {
            stringResource(R.string.http_desc_local_network, challenge.host)
        }
        InsecureHttpReason.HTTPS_UPGRADE_FAILED,
        InsecureHttpReason.EXPLICIT_HTTP_CONFIRMATION,
        -> stringResource(R.string.http_desc_upgrade_failed, challenge.host)
    }

    OpaqueInterstitialContainer(modifier = modifier) {
        Icon(
            painter = painterResource(R.drawable.ic_warning),
            contentDescription = null,
            tint = semantic.warning,
            modifier = Modifier.size(48.dp),
        )

        Text(
            text = stringResource(R.string.http_title),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.semantics { heading() },
        )

        Surface(
            color = semantic.warningContainer,
            contentColor = semantic.onWarningContainer,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(14.dp),
            )
        }

        Button(
            onClick = onCancel,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp),
        ) {
            Text(text = stringResource(R.string.http_action_cancel))
        }

        OutlinedButton(
            onClick = onProceedHttp,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp),
        ) {
            Text(text = stringResource(R.string.http_action_proceed))
        }
    }
}

@Composable
fun EngineErrorInterstitial(
    errorState: EngineErrorState,
    securityState: ConnectionSecurityState,
    onRetry: () -> Unit,
    onRecoverCrash: () -> Unit,
    onGoHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = KestrelThemeDefaults.semanticColors
    val isSafeBrowsing = securityState == ConnectionSecurityState.SAFE_BROWSING_BLOCKED ||
        errorState.error == EngineLoadError.BLOCKED_POLICY
    val isCrash = errorState.error == EngineLoadError.RENDERER_CRASHED

    val titleText = when {
        isSafeBrowsing -> stringResource(R.string.error_title_safe_browsing)
        errorState.error == EngineLoadError.OFFLINE -> stringResource(R.string.error_title_offline)
        errorState.error == EngineLoadError.DNS_FAILED -> stringResource(R.string.error_title_dns)
        errorState.error == EngineLoadError.TIMEOUT -> stringResource(R.string.error_title_timeout)
        errorState.error == EngineLoadError.CONNECTION_REFUSED -> stringResource(R.string.error_title_refused)
        errorState.error == EngineLoadError.TLS_FAILED -> stringResource(R.string.error_title_tls)
        errorState.error == EngineLoadError.RENDERER_CRASHED -> stringResource(R.string.error_title_renderer_crashed)
        else -> stringResource(R.string.error_title_generic)
    }

    val hostLabel = errorState.displayHost.ifBlank { errorState.failingUrl.orEmpty() }
    val descriptionText = when {
        isSafeBrowsing -> stringResource(R.string.error_desc_safe_browsing, hostLabel)
        isCrash -> stringResource(R.string.error_desc_renderer_crashed)
        else -> stringResource(R.string.error_desc_host, hostLabel)
    }

    OpaqueInterstitialContainer(modifier = modifier) {
        Icon(
            painter = painterResource(
                if (isSafeBrowsing) R.drawable.ic_gpp_bad else R.drawable.ic_warning,
            ),
            contentDescription = null,
            tint = if (isSafeBrowsing) semantic.danger else semantic.warning,
            modifier = Modifier.size(48.dp),
        )

        Text(
            text = titleText,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.semantics { heading() },
        )

        Text(
            text = descriptionText,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (isCrash) {
            Button(
                onClick = onRecoverCrash,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text(text = stringResource(R.string.error_action_recover))
            }
        } else if (!isSafeBrowsing && errorState.canRetry) {
            Button(
                onClick = onRetry,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text(text = stringResource(R.string.error_action_retry))
            }
        }

        OutlinedButton(
            onClick = onGoHome,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp),
        ) {
            Text(text = stringResource(R.string.error_action_home))
        }
    }
}

@Composable
fun ExternalAppConfirmDialog(
    prompt: ExternalAppPrompt,
    onConfirmLaunch: (Intent) -> Unit,
    onOpenFallbackUrl: (String) -> Unit,
    onNoHandlerFound: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var resolvedResult by remember(prompt.rawUri, prompt.scheme) {
        mutableStateOf<IntentSanitizer.SafeExternalIntentResult?>(null)
    }

    LaunchedEffect(prompt.rawUri, prompt.scheme) {
        resolvedResult = IntentSanitizer.buildSafeExternalIntent(
            context = context,
            rawUri = prompt.rawUri,
            allowedScheme = prompt.scheme,
        )
    }

    when (val result = resolvedResult) {
        null -> Unit
        is IntentSanitizer.SafeExternalIntentResult.Rejected -> {
            LaunchedEffect(result) {
                onNoHandlerFound()
            }
        }
        is IntentSanitizer.SafeExternalIntentResult.FallbackWebUrl -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                icon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_shield),
                        contentDescription = null,
                    )
                },
                title = {
                    Text(text = stringResource(R.string.external_app_title))
                },
                text = {
                    Text(text = stringResource(R.string.external_app_fallback_desc, result.url))
                },
                confirmButton = {
                    Button(
                        onClick = { onOpenFallbackUrl(result.url) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(text = stringResource(R.string.external_app_action_open_fallback))
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(text = stringResource(R.string.external_app_action_cancel))
                    }
                },
            )
        }
        is IntentSanitizer.SafeExternalIntentResult.Launchable -> {
            val message = if (!result.targetAppLabel.isNullOrBlank()) {
                stringResource(
                    R.string.external_app_desc_with_label,
                    prompt.displayTarget,
                    result.targetAppLabel,
                )
            } else {
                stringResource(
                    R.string.external_app_desc_generic,
                    prompt.displayTarget,
                    prompt.scheme,
                )
            }

            AlertDialog(
                onDismissRequest = onDismiss,
                icon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_shield),
                        contentDescription = null,
                    )
                },
                title = {
                    Text(text = stringResource(R.string.external_app_title))
                },
                text = {
                    Text(text = message)
                },
                confirmButton = {
                    Button(
                        onClick = { onConfirmLaunch(result.intent) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(text = stringResource(R.string.external_app_action_open))
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(text = stringResource(R.string.external_app_action_cancel))
                    }
                },
            )
        }
    }
}

@Composable
fun PermissionPromptDialog(
    prompt: PermissionPrompt,
    onDeny: (String) -> Unit,
) {
    val localizedKinds = prompt.kinds.map { kind ->
        when (kind) {
            WebPermissionKind.CAMERA -> stringResource(R.string.permission_kind_camera)
            WebPermissionKind.MICROPHONE -> stringResource(R.string.permission_kind_microphone)
            WebPermissionKind.GEOLOCATION -> stringResource(R.string.permission_kind_geolocation)
            WebPermissionKind.PROTECTED_MEDIA -> stringResource(R.string.permission_kind_protected_media)
            WebPermissionKind.MIDI -> stringResource(R.string.permission_kind_midi)
            WebPermissionKind.LOCAL_NETWORK -> stringResource(R.string.permission_kind_local_network)
        }
    }.joinToString(", ")

    AlertDialog(
        onDismissRequest = { onDeny(prompt.id) },
        icon = {
            Icon(
                painter = painterResource(R.drawable.ic_shield),
                contentDescription = null,
            )
        },
        title = {
            Text(text = stringResource(R.string.permission_title))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.permission_desc, prompt.originKey, localizedKinds),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = stringResource(R.string.permission_phase1_honest_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onDeny(prompt.id) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(text = stringResource(R.string.permission_action_deny))
            }
        },
    )
}

@Composable
private fun OpaqueInterstitialContainer(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {},
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 28.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 520.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.Start,
            ) {
                content()
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}