package app.kestrel.browser.ui.browser

import android.content.Intent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.kestrel.browser.R
import app.kestrel.browser.core.model.ConnectionSecurityState
import app.kestrel.browser.core.model.UrlWarnings
import app.kestrel.browser.engine.contract.BlockedNotice
import app.kestrel.browser.engine.contract.TabNavigationSnapshot
import app.kestrel.browser.engine.contract.WebTabSession
import app.kestrel.browser.ui.overlays.EngineErrorInterstitial
import app.kestrel.browser.ui.overlays.ExternalAppConfirmDialog
import app.kestrel.browser.ui.overlays.InsecureHttpInterstitial
import app.kestrel.browser.ui.overlays.PermissionPromptDialog
import app.kestrel.browser.ui.overlays.SslErrorInterstitial
import app.kestrel.browser.ui.theme.KestrelThemeDefaults

@Composable
fun BrowserScreen(
    uiState: BrowserUiState,
    tabSession: WebTabSession,
    onOmniboxFocusChanged: (Boolean) -> Unit,
    onOmniboxTextChanged: (String) -> Unit,
    onSubmitOmnibox: () -> Unit,
    onOverflowMenuOpenChanged: (Boolean) -> Unit,
    onBackClick: () -> Unit,
    onForwardClick: () -> Unit,
    onHomeClick: () -> Unit,
    onCopyCleanUrl: () -> Unit,
    onShareCleanUrl: () -> Unit,
    onConfirmExternalLaunch: (Intent) -> Unit,
    onOpenFallbackUrl: (String) -> Unit,
    onExternalLaunchFailedOrNoHandler: () -> Unit,
    onSnackbarConsumed: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val snapshot = uiState.tabSnapshot

    val activeSnackbar = uiState.snackbarEvent
    val snackbarMessage = activeSnackbar?.let { stringResource(it.messageResId) }
    LaunchedEffect(activeSnackbar?.id, snackbarMessage) {
        if (activeSnackbar != null && snackbarMessage != null) {
            snackbarHostState.showSnackbar(snackbarMessage)
            onSnackbarConsumed(activeSnackbar.id)
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = modifier.fillMaxSize(),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isWideLayout = maxWidth >= 600.dp

            Column(modifier = Modifier.fillMaxSize()) {
                if (isWideLayout) {
                    TopBrowserToolbar(
                        uiState = uiState,
                        onOmniboxFocusChanged = onOmniboxFocusChanged,
                        onOmniboxTextChanged = onOmniboxTextChanged,
                        onSubmitOmnibox = onSubmitOmnibox,
                        onReloadOrStop = {
                            if (snapshot.isLoading) tabSession.stopLoading() else tabSession.reload()
                        },
                        onBackClick = onBackClick,
                        onForwardClick = onForwardClick,
                        onHomeClick = onHomeClick,
                        onOverflowMenuOpenChanged = onOverflowMenuOpenChanged,
                        onCopyCleanUrl = onCopyCleanUrl,
                        onShareCleanUrl = onShareCleanUrl,
                    )
                    BrowserProgressStrip(
                        isLoading = snapshot.isLoading,
                        progress = snapshot.progress,
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(
                                if (isWideLayout) {
                                    WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
                                } else {
                                    WindowInsetsSides.Horizontal + WindowInsetsSides.Top
                                },
                            ),
                        ),
                ) {
                    BrowserContentArea(
                        uiState = uiState,
                        tabSession = tabSession,
                        onFocusOmnibox = { onOmniboxFocusChanged(true) },
                        onDismissBlockedNotice = { tabSession.dismissBlockedNotice() },
                    )

                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }

                if (!isWideLayout) {
                    BrowserProgressStrip(
                        isLoading = snapshot.isLoading,
                        progress = snapshot.progress,
                    )
                    BottomBrowserToolbar(
                        uiState = uiState,
                        onOmniboxFocusChanged = onOmniboxFocusChanged,
                        onOmniboxTextChanged = onOmniboxTextChanged,
                        onSubmitOmnibox = onSubmitOmnibox,
                        onReloadOrStop = {
                            if (snapshot.isLoading) tabSession.stopLoading() else tabSession.reload()
                        },
                        onBackClick = onBackClick,
                        onForwardClick = onForwardClick,
                        onHomeClick = onHomeClick,
                        onOverflowMenuOpenChanged = onOverflowMenuOpenChanged,
                        onCopyCleanUrl = onCopyCleanUrl,
                        onShareCleanUrl = onShareCleanUrl,
                    )
                }
            }
        }
    }

    snapshot.pendingExternalApp?.let { externalPrompt ->
        ExternalAppConfirmDialog(
            prompt = externalPrompt,
            onConfirmLaunch = onConfirmExternalLaunch,
            onOpenFallbackUrl = onOpenFallbackUrl,
            onNoHandlerFound = onExternalLaunchFailedOrNoHandler,
            onDismiss = { tabSession.dismissExternalAppPrompt() },
        )
    }

    snapshot.pendingPermission?.let { permissionPrompt ->
        PermissionPromptDialog(
            prompt = permissionPrompt,
            onDeny = { promptId -> tabSession.resolvePermission(promptId, granted = false) },
        )
    }
}

@Composable
private fun BrowserContentArea(
    uiState: BrowserUiState,
    tabSession: WebTabSession,
    onFocusOmnibox: () -> Unit,
    onDismissBlockedNotice: () -> Unit,
) {
    val snapshot = uiState.tabSnapshot

    Box(modifier = Modifier.fillMaxSize()) {
        if (!snapshot.isOnStartPage && !snapshot.isRendererDead) {
            AndroidWebViewContainer(
                tabSession = tabSession,
                modifier = Modifier.fillMaxSize(),
            )
        } else if (snapshot.isOnStartPage) {
            StartPageContent(
                providerPackage = uiState.webViewProviderPackage,
                versionName = uiState.webViewVersionName,
                onSearchBoxClick = onFocusOmnibox,
                modifier = Modifier.fillMaxSize(),
            )
        }

        val sslError = snapshot.pendingSslError
        val httpWarning = snapshot.pendingHttpWarning
        val loadError = snapshot.loadError

        when {
            sslError != null -> {
                SslErrorInterstitial(
                    challenge = sslError,
                    onBackToSafety = { tabSession.cancelSslError() },
                    onProceedUnsafe = { tabSession.proceedPastSslError() },
                )
            }
            httpWarning != null -> {
                InsecureHttpInterstitial(
                    challenge = httpWarning,
                    onCancel = { tabSession.cancelInsecureHttp() },
                    onProceedHttp = { tabSession.proceedInsecureHttp() },
                )
            }
            loadError != null -> {
                EngineErrorInterstitial(
                    errorState = loadError,
                    securityState = snapshot.securityState,
                    onRetry = { tabSession.reload() },
                    onRecoverCrash = { tabSession.recoverFromRendererCrash() },
                    onGoHome = { tabSession.goToStartPage() },
                )
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val blockedNotice = snapshot.blockedNotice
            if (blockedNotice != null) {
                BlockedNoticeBanner(
                    notice = blockedNotice,
                    onDismiss = onDismissBlockedNotice,
                )
            }

            if (!snapshot.isOnStartPage &&
                !uiState.isOmniboxFocused &&
                sslError == null &&
                httpWarning == null &&
                loadError == null &&
                shouldShowUrlWarningBanner(snapshot.urlWarnings)
            ) {
                UrlWarningBanner(warnings = snapshot.urlWarnings)
            }
        }
    }
}

@Composable
private fun AndroidWebViewContainer(
    tabSession: WebTabSession,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val hostContainer = remember(context) {
        FrameLayout(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
    }

    DisposableEffect(tabSession, hostContainer) {
        tabSession.attachToHost(hostContainer)
        onDispose {
            tabSession.detachFromHost()
        }
    }

    AndroidView(
        factory = { hostContainer },
        modifier = modifier,
    )
}

@Composable
private fun StartPageContent(
    providerPackage: String?,
    versionName: String?,
    onSearchBoxClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = KestrelThemeDefaults.semanticColors
    val engineSummary = if (!providerPackage.isNullOrBlank() && !versionName.isNullOrBlank()) {
        stringResource(R.string.start_page_engine_info, providerPackage, versionName)
    } else {
        stringResource(R.string.start_page_engine_unavailable)
    }

    Box(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 520.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_shield),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(44.dp),
            )

            Text(
                text = stringResource(R.string.start_page_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.semantics { heading() },
            )

            Text(
                text = stringResource(R.string.start_page_tagline),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Surface(
                color = semantic.safeContainer,
                contentColor = semantic.onSafeContainer,
                shape = RoundedCornerShape(20.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_lock),
                        contentDescription = null,
                        tint = semantic.safe,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.start_page_privacy_pill),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Surface(
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                shape = RoundedCornerShape(28.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .clickable(role = Role.Button, onClick = onSearchBoxClick),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_search),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(R.string.start_page_search_prompt),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Text(
                text = engineSummary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BrowserProgressStrip(
    isLoading: Boolean,
    progress: Int,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(2.dp)
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
    ) {
        if (isLoading) {
            LinearProgressIndicator(
                progress = { (progress.coerceIn(5, 100)) / 100f },
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
        }
    }
}

@Composable
private fun BottomBrowserToolbar(
    uiState: BrowserUiState,
    onOmniboxFocusChanged: (Boolean) -> Unit,
    onOmniboxTextChanged: (String) -> Unit,
    onSubmitOmnibox: () -> Unit,
    onReloadOrStop: () -> Unit,
    onBackClick: () -> Unit,
    onForwardClick: () -> Unit,
    onHomeClick: () -> Unit,
    onOverflowMenuOpenChanged: (Boolean) -> Unit,
    onCopyCleanUrl: () -> Unit,
    onShareCleanUrl: () -> Unit,
) {
    val snapshot = uiState.tabSnapshot
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                    ),
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OmniboxBar(
                uiState = uiState,
                onFocusChanged = onOmniboxFocusChanged,
                onTextChanged = onOmniboxTextChanged,
                onSubmit = onSubmitOmnibox,
                modifier = Modifier.weight(1f),
            )

            if (!uiState.isOmniboxFocused) {
                if (!snapshot.isOnStartPage) {
                    IconButton(
                        onClick = onReloadOrStop,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            painter = painterResource(
                                if (snapshot.isLoading) R.drawable.ic_close else R.drawable.ic_refresh,
                            ),
                            contentDescription = stringResource(
                                if (snapshot.isLoading) R.string.toolbar_cd_stop else R.string.toolbar_cd_reload,
                            ),
                        )
                    }
                }

                OverflowMenuAnchor(
                    snapshot = snapshot,
                    expanded = uiState.isOverflowMenuOpen,
                    showNavigationItems = true,
                    onExpandedChange = onOverflowMenuOpenChanged,
                    onBackClick = onBackClick,
                    onForwardClick = onForwardClick,
                    onHomeClick = onHomeClick,
                    onCopyCleanUrl = onCopyCleanUrl,
                    onShareCleanUrl = onShareCleanUrl,
                )
            }
        }
    }
}

@Composable
private fun TopBrowserToolbar(
    uiState: BrowserUiState,
    onOmniboxFocusChanged: (Boolean) -> Unit,
    onOmniboxTextChanged: (String) -> Unit,
    onSubmitOmnibox: () -> Unit,
    onReloadOrStop: () -> Unit,
    onBackClick: () -> Unit,
    onForwardClick: () -> Unit,
    onHomeClick: () -> Unit,
    onOverflowMenuOpenChanged: (Boolean) -> Unit,
    onCopyCleanUrl: () -> Unit,
    onShareCleanUrl: () -> Unit,
) {
    val snapshot = uiState.tabSnapshot
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Top,
                    ),
                )
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(
                onClick = onBackClick,
                enabled = !snapshot.isOnStartPage,
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_back),
                    contentDescription = stringResource(R.string.toolbar_cd_back),
                )
            }

            IconButton(
                onClick = onForwardClick,
                enabled = !snapshot.isOnStartPage && snapshot.canGoForward,
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_forward),
                    contentDescription = stringResource(R.string.toolbar_cd_forward),
                )
            }

            IconButton(
                onClick = onReloadOrStop,
                enabled = !snapshot.isOnStartPage,
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    painter = painterResource(
                        if (snapshot.isLoading) R.drawable.ic_close else R.drawable.ic_refresh,
                    ),
                    contentDescription = stringResource(
                        if (snapshot.isLoading) R.string.toolbar_cd_stop else R.string.toolbar_cd_reload,
                    ),
                )
            }

            OmniboxBar(
                uiState = uiState,
                onFocusChanged = onOmniboxFocusChanged,
                onTextChanged = onOmniboxTextChanged,
                onSubmit = onSubmitOmnibox,
                modifier = Modifier.weight(1f),
            )

            IconButton(
                onClick = onHomeClick,
                enabled = !snapshot.isOnStartPage,
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_home),
                    contentDescription = stringResource(R.string.toolbar_cd_home),
                )
            }

            OverflowMenuAnchor(
                snapshot = snapshot,
                expanded = uiState.isOverflowMenuOpen,
                showNavigationItems = false,
                onExpandedChange = onOverflowMenuOpenChanged,
                onBackClick = onBackClick,
                onForwardClick = onForwardClick,
                onHomeClick = onHomeClick,
                onCopyCleanUrl = onCopyCleanUrl,
                onShareCleanUrl = onShareCleanUrl,
            )
        }
    }
}

@Composable
private fun OmniboxBar(
    uiState: BrowserUiState,
    onFocusChanged: (Boolean) -> Unit,
    onTextChanged: (String) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snapshot = uiState.tabSnapshot
    val focusManager = LocalFocusManager.current

    LaunchedEffect(uiState.isOmniboxFocused) {
        if (!uiState.isOmniboxFocused) {
            focusManager.clearFocus(force = true)
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(28.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (uiState.isOmniboxFocused) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
        modifier = modifier.defaultMinSize(minHeight = 48.dp),
    ) {
        if (uiState.isOmniboxFocused) {
            val focusRequester = remember { FocusRequester() }
            val textFieldState = rememberTextFieldState(initialText = uiState.omniboxText)
            var hasAcquiredFocus by remember { mutableStateOf(false) }

            LaunchedEffect(Unit) {
                textFieldState.setTextAndPlaceCursorAtEnd(uiState.omniboxText)
                focusRequester.requestFocus()
            }

            LaunchedEffect(textFieldState) {
                snapshotFlow { textFieldState.text.toString() }
                    .collect { latestText ->
                        onTextChanged(latestText)
                    }
            }

            val submitCurrentInput = {
                onTextChanged(textFieldState.text.toString())
                onSubmit()
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (textFieldState.text.isEmpty()) {
                        Text(
                            text = stringResource(R.string.omnibox_hint),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        state = textFieldState,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Go,
                            autoCorrectEnabled = false,
                        ),
                        onKeyboardAction = KeyboardActionHandler {
                            submitCurrentInput()
                        },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .onFocusChanged { state ->
                                if (state.isFocused) {
                                    hasAcquiredFocus = true
                                } else if (hasAcquiredFocus) {
                                    onFocusChanged(false)
                                }
                            },
                    )
                }

                if (textFieldState.text.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            textFieldState.clearText()
                            onTextChanged("")
                        },
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.omnibox_cd_clear),
                        )
                    }
                }

                IconButton(
                    onClick = submitCurrentInput,
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_search),
                        contentDescription = stringResource(R.string.omnibox_cd_go),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        } else {
            val (iconRes, iconTint, securityCdRes) = securityVisualsFor(snapshot.securityState)
            val securityCd = stringResource(securityCdRes)
            val urlWarningCd = stringResource(R.string.omnibox_cd_url_warning)
            val hasExtraUrlWarning = !snapshot.isOnStartPage && shouldShowUrlWarningBanner(snapshot.urlWarnings)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .clickable(role = Role.Button) { onFocusChanged(true) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = securityCd,
                    tint = iconTint,
                    modifier = Modifier.size(18.dp),
                )

                val displayText = if (snapshot.isOnStartPage) {
                    stringResource(R.string.omnibox_hint)
                } else {
                    snapshot.displayHost.ifBlank { snapshot.currentUrl }
                }

                Text(
                    text = displayText,
                    style = if (snapshot.isOnStartPage) {
                        MaterialTheme.typography.bodyMedium
                    } else {
                        MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium)
                    },
                    color = if (snapshot.isOnStartPage) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                if (hasExtraUrlWarning) {
                    Icon(
                        painter = painterResource(R.drawable.ic_warning),
                        contentDescription = urlWarningCd,
                        tint = KestrelThemeDefaults.semanticColors.warning,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun OverflowMenuAnchor(
    snapshot: TabNavigationSnapshot,
    expanded: Boolean,
    showNavigationItems: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onBackClick: () -> Unit,
    onForwardClick: () -> Unit,
    onHomeClick: () -> Unit,
    onCopyCleanUrl: () -> Unit,
    onShareCleanUrl: () -> Unit,
) {
    val hasShareableUrl = !snapshot.isOnStartPage &&
        (snapshot.currentUrl.startsWith("https://") || snapshot.currentUrl.startsWith("http://"))

    Box {
        IconButton(
            onClick = { onExpandedChange(true) },
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_more_vert),
                contentDescription = stringResource(R.string.toolbar_cd_menu),
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
        ) {
            if (showNavigationItems) {
                DropdownMenuItem(
                    text = { Text(text = stringResource(R.string.menu_back)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = null,
                        )
                    },
                    enabled = !snapshot.isOnStartPage,
                    onClick = {
                        onExpandedChange(false)
                        onBackClick()
                    },
                )
                DropdownMenuItem(
                    text = { Text(text = stringResource(R.string.menu_forward)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_forward),
                            contentDescription = null,
                        )
                    },
                    enabled = !snapshot.isOnStartPage && snapshot.canGoForward,
                    onClick = {
                        onExpandedChange(false)
                        onForwardClick()
                    },
                )
                DropdownMenuItem(
                    text = { Text(text = stringResource(R.string.menu_home)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_home),
                            contentDescription = null,
                        )
                    },
                    enabled = !snapshot.isOnStartPage,
                    onClick = {
                        onExpandedChange(false)
                        onHomeClick()
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }

            DropdownMenuItem(
                text = { Text(text = stringResource(R.string.menu_copy_clean_url)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_content_copy),
                        contentDescription = null,
                    )
                },
                enabled = hasShareableUrl,
                onClick = {
                    onExpandedChange(false)
                    onCopyCleanUrl()
                },
            )
            DropdownMenuItem(
                text = { Text(text = stringResource(R.string.menu_share_clean_url)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_share),
                        contentDescription = null,
                    )
                },
                enabled = hasShareableUrl,
                onClick = {
                    onExpandedChange(false)
                    onShareCleanUrl()
                },
            )
        }
    }
}

@Composable
private fun BlockedNoticeBanner(
    notice: BlockedNotice,
    onDismiss: () -> Unit,
) {
    val semantic = KestrelThemeDefaults.semanticColors
    val message = when (notice) {
        is BlockedNotice.SchemeBlocked -> stringResource(R.string.blocked_scheme_desc, notice.scheme)
        is BlockedNotice.MalformedRejected -> stringResource(R.string.blocked_malformed_desc)
    }

    Surface(
        color = semantic.dangerContainer,
        contentColor = semantic.onDangerContainer,
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_gpp_bad),
                contentDescription = null,
                tint = semantic.danger,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.blocked_scheme_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(
                    text = stringResource(R.string.action_dismiss),
                    color = semantic.onDangerContainer,
                )
            }
        }
    }
}

@Composable
private fun UrlWarningBanner(warnings: UrlWarnings) {
    val semantic = KestrelThemeDefaults.semanticColors
    val warningText = if (warnings.hasUserInfo) {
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
                text = warningText,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private fun shouldShowUrlWarningBanner(warnings: UrlWarnings): Boolean {
    return warnings.hasUserInfo ||
        warnings.hasMixedOrSuspiciousChars ||
        warnings.isPunycodeOrNonAsciiHost ||
        warnings.isIpLiteral
}

private data class SecurityVisuals(
    @param:DrawableRes val iconRes: Int,
    val tint: Color,
    val contentDescriptionRes: Int,
)

@Composable
private fun securityVisualsFor(state: ConnectionSecurityState): SecurityVisuals {
    val semantic = KestrelThemeDefaults.semanticColors
    return when (state) {
        ConnectionSecurityState.SECURE_HTTPS -> SecurityVisuals(
            iconRes = R.drawable.ic_lock,
            tint = semantic.safe,
            contentDescriptionRes = R.string.omnibox_cd_security_safe,
        )
        ConnectionSecurityState.INSECURE_HTTP,
        ConnectionSecurityState.SSL_BYPASS_ACTIVE,
        -> SecurityVisuals(
            iconRes = R.drawable.ic_warning,
            tint = semantic.warning,
            contentDescriptionRes = R.string.omnibox_cd_security_warning,
        )
        ConnectionSecurityState.SSL_ERROR_BLOCKED,
        ConnectionSecurityState.SAFE_BROWSING_BLOCKED,
        -> SecurityVisuals(
            iconRes = R.drawable.ic_gpp_bad,
            tint = semantic.danger,
            contentDescriptionRes = R.string.omnibox_cd_security_danger,
        )
        ConnectionSecurityState.NEUTRAL_START_PAGE -> SecurityVisuals(
            iconRes = R.drawable.ic_shield,
            tint = MaterialTheme.colorScheme.primary,
            contentDescriptionRes = R.string.omnibox_cd_security_neutral,
        )
    }
}