package app.kestrel.browser.ui.browser

import android.content.Intent
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.kestrel.browser.R
import app.kestrel.browser.core.model.AppThemePreference
import app.kestrel.browser.core.model.ConnectionSecurityState
import app.kestrel.browser.core.model.FindInPageState
import app.kestrel.browser.core.model.SearchEnginePreset
import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.core.model.TabId
import app.kestrel.browser.core.model.ToolbarPosition
import app.kestrel.browser.core.model.UrlWarnings
import app.kestrel.browser.data.download.ActiveDownloadItem
import app.kestrel.browser.data.download.DownloadStatus
import app.kestrel.browser.engine.contract.BlockedNotice
import app.kestrel.browser.engine.contract.ClearBrowsingDataOptions
import app.kestrel.browser.engine.contract.TabNavigationSnapshot
import app.kestrel.browser.engine.contract.WebTabSession
import app.kestrel.browser.ui.library.LibrarySegment
import app.kestrel.browser.ui.library.LibrarySheet
import app.kestrel.browser.ui.overlays.ClearBrowsingDataDialog
import app.kestrel.browser.ui.overlays.DownloadConfirmDialog
import app.kestrel.browser.ui.overlays.formatDownloadSize
import app.kestrel.browser.ui.overlays.EngineErrorInterstitial
import app.kestrel.browser.ui.overlays.ExternalAppConfirmDialog
import app.kestrel.browser.ui.overlays.InsecureHttpInterstitial
import app.kestrel.browser.ui.overlays.PermissionPromptDialog
import app.kestrel.browser.ui.overlays.SiteInfoSheet
import app.kestrel.browser.ui.overlays.SslErrorInterstitial
import app.kestrel.browser.ui.reader.ReaderModeLoadingIndicator
import app.kestrel.browser.ui.reader.ReaderModeOverlay
import app.kestrel.browser.ui.settings.SettingsScreen
import app.kestrel.browser.ui.tabs.TabSwitcherSheet
import app.kestrel.browser.ui.theme.KestrelThemeDefaults
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Pull-to-Refresh native Compose (tanpa dependency baru, tanpa @OptIn).
 *
 * Catatan platform: `WebView` TIDAK mengimplementasikan nested scrolling, sehingga
 * `PullToRefreshBox` Material 3 (meski sudah stabil di 1.5.0) tidak akan pernah menerima
 * onPreScroll dari AndroidView(WebView). Karena itu dipakai pengamat pointer non-consuming
 * pada PointerEventPass.Initial yang dipasang langsung pada modifier AndroidView:
 * sentuhan, scroll, dan pinch-zoom WebView tidak pernah diubah atau dikonsumsi.
 */
private const val PULL_REFRESH_TRIGGER_DISTANCE_DP = 72f
private const val PULL_REFRESH_START_TIMEOUT_MS = 3_000L
private const val PULL_REFRESH_MAX_DURATION_MS = 20_000L
private const val PULL_REFRESH_DOMINANCE_RATIO = 1.5f

@Composable
fun BrowserScreen(
    uiState: BrowserUiState,
    tabSession: WebTabSession,
    onOmniboxFocusChanged: (Boolean) -> Unit,
    onOmniboxTextChanged: (String) -> Unit,
    onSubmitOmnibox: () -> Unit,
    onOverflowMenuOpenChanged: (Boolean) -> Unit,
    onOpenSiteInfoSheet: () -> Unit,
    onCloseSiteInfoSheet: () -> Unit,
    onToggleShieldForSite: (Boolean) -> Unit,
    onOpenTabSwitcher: () -> Unit,
    onCloseTabSwitcher: () -> Unit,
    onSelectSwitcherSegment: (SessionType) -> Unit,
    onCreateNewTab: (SessionType) -> Unit,
    onSelectTab: (TabId) -> Unit,
    onCloseTab: (TabId) -> Unit,
    onBurnPrivateTabs: () -> Unit,
    onToggleBookmark: () -> Unit,
    onOpenLibrarySheet: () -> Unit,
    onCloseLibrarySheet: () -> Unit,
    onSelectLibrarySegment: (LibrarySegment) -> Unit,
    onOpenUrlFromLibrary: (String) -> Unit,
    onDeleteBookmark: (Long) -> Unit,
    onDeleteHistoryEntry: (Long) -> Unit,
    onOpenSettingsScreen: () -> Unit,
    onCloseSettingsScreen: () -> Unit,
    onOpenClearDataDialog: () -> Unit,
    onCloseClearDataDialog: () -> Unit,
    onConfirmClearBrowsingData: (ClearBrowsingDataOptions) -> Unit,
    onConfirmDownload: () -> Unit,
    onDismissDownload: () -> Unit,
    onCancelDownload: (String) -> Unit,
    onClearCompletedDownloads: () -> Unit,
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
    onResetSettingsDefaults: () -> Unit,
    onBackClick: () -> Unit,
    onForwardClick: () -> Unit,
    onHomeClick: () -> Unit,
    onCopyUrl: () -> Unit,
    onShareUrl: () -> Unit,
    onConfirmExternalLaunch: (Intent) -> Unit,
    onOpenFallbackUrl: (String) -> Unit,
    onExternalLaunchFailedOrNoHandler: () -> Unit,
    onSnackbarConsumed: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val snapshot = uiState.tabSnapshot
    val prefs = uiState.userPreferences
    val activeSnackbar = uiState.snackbarEvent
    val snackbarMessage = activeSnackbar?.let { stringResource(it.messageResId) }
    LaunchedEffect(activeSnackbar?.id, snackbarMessage) {
        if (activeSnackbar != null && snackbarMessage != null) {
            snackbarHostState.showSnackbar(snackbarMessage)
            onSnackbarConsumed(activeSnackbar.id)
        }
    }

    val hasFullScreenOverlay =
        uiState.isSettingsScreenOpen ||
            uiState.isLibrarySheetOpen ||
            uiState.isTabSwitcherOpen ||
            uiState.isSiteInfoSheetOpen ||
            snapshot.readerArticle != null
    val toggleReaderMode: () -> Unit = {
        if (snapshot.readerArticle != null) {
            tabSession.closeReaderMode()
        } else {
            tabSession.openReaderMode()
        }
    }

    // Jangan biarkan customView fullscreen yatim di belakang overlay lain.
    LaunchedEffect(hasFullScreenOverlay, uiState.isClearDataDialogOpen, snapshot.isFullscreen) {
        if (snapshot.isFullscreen && (hasFullScreenOverlay || uiState.isClearDataDialogOpen)) {
            tabSession.exitFullscreen()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier.fillMaxSize(),
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val isWideLayout = maxWidth >= 600.dp
                val useTopToolbar = isWideLayout || prefs.toolbarPosition == ToolbarPosition.TOP
                Column(modifier = Modifier.fillMaxSize()) {
                    if (useTopToolbar) {
                        if (isWideLayout) {
                            WideTopBrowserToolbar(
                                uiState = uiState,
                                onToggleReaderMode = toggleReaderMode,
                                onOmniboxFocusChanged = onOmniboxFocusChanged,
                                onOmniboxTextChanged = onOmniboxTextChanged,
                                onSubmitOmnibox = onSubmitOmnibox,
                                onOpenSiteInfoSheet = onOpenSiteInfoSheet,
                                onReloadOrStop = {
                                    if (snapshot.isLoading) tabSession.stopLoading() else tabSession.reload()
                                },
                                onBackClick = onBackClick,
                                onForwardClick = onForwardClick,
                                onHomeClick = onHomeClick,
                                onOpenTabSwitcher = onOpenTabSwitcher,
                                onOverflowMenuOpenChanged = onOverflowMenuOpenChanged,
                                onCreateNewTab = onCreateNewTab,
                                onBurnPrivateTabs = onBurnPrivateTabs,
                                onToggleBookmark = onToggleBookmark,
                                onOpenLibrarySheet = onOpenLibrarySheet,
                                onOpenSettingsScreen = onOpenSettingsScreen,
                                onOpenClearDataDialog = onOpenClearDataDialog,
                                onCopyUrl = onCopyUrl,
                                onShareUrl = onShareUrl,
                                onToggleDesktopMode = {
                                    tabSession.setDesktopMode(!snapshot.isDesktopMode)
                                },
                                onStartFindInPage = { tabSession.startFindInPage() },
                            )
                        } else {
                            CompactBrowserToolbar(
                                uiState = uiState,
                                isTop = true,
                                onToggleReaderMode = toggleReaderMode,
                                onOmniboxFocusChanged = onOmniboxFocusChanged,
                                onOmniboxTextChanged = onOmniboxTextChanged,
                                onSubmitOmnibox = onSubmitOmnibox,
                                onOpenSiteInfoSheet = onOpenSiteInfoSheet,
                                onReloadOrStop = {
                                    if (snapshot.isLoading) tabSession.stopLoading() else tabSession.reload()
                                },
                                onBackClick = onBackClick,
                                onForwardClick = onForwardClick,
                                onHomeClick = onHomeClick,
                                onOpenTabSwitcher = onOpenTabSwitcher,
                                onOverflowMenuOpenChanged = onOverflowMenuOpenChanged,
                                onCreateNewTab = onCreateNewTab,
                                onBurnPrivateTabs = onBurnPrivateTabs,
                                onToggleBookmark = onToggleBookmark,
                                onOpenLibrarySheet = onOpenLibrarySheet,
                                onOpenSettingsScreen = onOpenSettingsScreen,
                                onOpenClearDataDialog = onOpenClearDataDialog,
                                onCopyUrl = onCopyUrl,
                                onShareUrl = onShareUrl,
                                onToggleDesktopMode = {
                                    tabSession.setDesktopMode(!snapshot.isDesktopMode)
                                },
                                onStartFindInPage = { tabSession.startFindInPage() },
                            )
                        }
                        BrowserProgressStrip(
                            isLoading = snapshot.isLoading,
                            progress = snapshot.progress,
                        )
                        FindInPageBarHost(tabSession = tabSession, snapshot = snapshot)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(
                                    if (useTopToolbar) {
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
                        if (uiState.downloads.isNotEmpty()) {
                            DownloadProgressPanel(
                                downloads = uiState.downloads,
                                onCancelDownload = onCancelDownload,
                                onClearCompleted = onClearCompletedDownloads,
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                        if (snapshot.isReaderModeLoading) {
                            ReaderModeLoadingIndicator(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 12.dp),
                            )
                        }
                        if (!hasFullScreenOverlay) {
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            )
                        }
                    }
                    if (!useTopToolbar) {
                        FindInPageBarHost(tabSession = tabSession, snapshot = snapshot)
                        BrowserProgressStrip(
                            isLoading = snapshot.isLoading,
                            progress = snapshot.progress,
                        )
                        CompactBrowserToolbar(
                            uiState = uiState,
                            isTop = false,
                            onToggleReaderMode = toggleReaderMode,
                            onOmniboxFocusChanged = onOmniboxFocusChanged,
                            onOmniboxTextChanged = onOmniboxTextChanged,
                            onSubmitOmnibox = onSubmitOmnibox,
                            onOpenSiteInfoSheet = onOpenSiteInfoSheet,
                            onReloadOrStop = {
                                if (snapshot.isLoading) tabSession.stopLoading() else tabSession.reload()
                            },
                            onBackClick = onBackClick,
                            onForwardClick = onForwardClick,
                            onHomeClick = onHomeClick,
                            onOpenTabSwitcher = onOpenTabSwitcher,
                            onOverflowMenuOpenChanged = onOverflowMenuOpenChanged,
                            onCreateNewTab = onCreateNewTab,
                            onBurnPrivateTabs = onBurnPrivateTabs,
                            onToggleBookmark = onToggleBookmark,
                            onOpenLibrarySheet = onOpenLibrarySheet,
                            onOpenSettingsScreen = onOpenSettingsScreen,
                            onOpenClearDataDialog = onOpenClearDataDialog,
                            onCopyUrl = onCopyUrl,
                            onShareUrl = onShareUrl,
                            onToggleDesktopMode = {
                                tabSession.setDesktopMode(!snapshot.isDesktopMode)
                            },
                            onStartFindInPage = { tabSession.startFindInPage() },
                        )
                    }
                }
            }
        }
        if (uiState.isSiteInfoSheetOpen && !snapshot.isOnStartPage) {
            SiteInfoSheet(
                snapshot = snapshot,
                isDocumentStartScriptSupported = uiState.isDocumentStartScriptSupported,
                thirdPartyCookiesBlocked = prefs.thirdPartyCookiesBlocked,
                javaScriptEnabled = prefs.javaScriptEnabled,
                stripTrackingParamsOnShare = prefs.stripTrackingParamsOnShare,
                onToggleShield = onToggleShieldForSite,
                onCopyUrl = {
                    onCopyUrl()
                    onCloseSiteInfoSheet()
                },
                onDismiss = onCloseSiteInfoSheet,
            )
        }
        if (uiState.isTabSwitcherOpen) {
            TabSwitcherSheet(
                tabManagerSnapshot = uiState.tabManagerSnapshot,
                selectedSegment = uiState.tabSwitcherSegment,
                onSelectSegment = onSelectSwitcherSegment,
                onSelectTab = onSelectTab,
                onCloseTab = onCloseTab,
                onNewTab = onCreateNewTab,
                onBurnPrivateTabs = onBurnPrivateTabs,
                onDismiss = onCloseTabSwitcher,
            )
        }
        if (uiState.isLibrarySheetOpen) {
            LibrarySheet(
                selectedSegment = uiState.librarySegment,
                bookmarks = uiState.bookmarks,
                historyEntries = uiState.historyEntries,
                isPrivateSession = uiState.isPrivateModeActive,
                onSelectSegment = onSelectLibrarySegment,
                onOpenUrl = onOpenUrlFromLibrary,
                onDeleteBookmark = onDeleteBookmark,
                onDeleteHistoryEntry = onDeleteHistoryEntry,
                onDismiss = onCloseLibrarySheet,
            )
        }
        if (uiState.isSettingsScreenOpen) {
            SettingsScreen(
                preferences = prefs,
                onSelectTheme = onSelectTheme,
                onToggleDynamicColor = onToggleDynamicColor,
                onSelectToolbarPosition = onSelectToolbarPosition,
                onSelectSearchEngine = onSelectSearchEngine,
                onToggleHttpsFirst = onToggleHttpsFirst,
                onToggleStrictLocalHttpConfirm = onToggleStrictLocalHttpConfirm,
                onToggleShieldGlobal = onToggleShieldGlobal,
                onToggleBlockThirdPartyCookies = onToggleBlockThirdPartyCookies,
                onToggleJavaScript = onToggleJavaScript,
                onToggleSafeBrowsing = onToggleSafeBrowsing,
                onToggleStripTrackingOnShare = onToggleStripTrackingOnShare,
                onOpenClearDataDialog = onOpenClearDataDialog,
                onConfirmResetDefaults = onResetSettingsDefaults,
                onClose = onCloseSettingsScreen,
            )
        }
        snapshot.readerArticle?.let { article ->
            key(tabSession.tabId) {
                ReaderModeOverlay(
                    article = article,
                    onClose = { tabSession.closeReaderMode() },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        if (snapshot.isFullscreen) {
            key(tabSession.tabId) {
                FullscreenVideoOverlay(
                    tabSession = tabSession,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        if (hasFullScreenOverlay) {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
    snapshot.pendingDownload?.let { request ->
        DownloadConfirmDialog(
            request = request,
            onConfirm = onConfirmDownload,
            onDismiss = onDismissDownload,
        )
    }
    if (uiState.isClearDataDialogOpen) {
        ClearBrowsingDataDialog(
            privateTabCount = uiState.tabManagerSnapshot.privateTabCount,
            onConfirmClear = onConfirmClearBrowsingData,
            onDismiss = onCloseClearDataDialog,
        )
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
    val latestSnapshot by rememberUpdatedState(snapshot)
    var pullRefreshActive by remember(tabSession.tabId) { mutableStateOf(false) }

    // Indikator terkait state navigasi nyata + timeout pengaman agar tidak pernah macet.
    LaunchedEffect(pullRefreshActive, tabSession.tabId) {
        if (!pullRefreshActive) return@LaunchedEffect
        val started = withTimeoutOrNull(PULL_REFRESH_START_TIMEOUT_MS) {
            snapshotFlow { latestSnapshot.isLoading }.first { it }
        }
        if (started == null) {
            pullRefreshActive = false
            return@LaunchedEffect
        }
        withTimeoutOrNull(PULL_REFRESH_MAX_DURATION_MS) {
            snapshotFlow { latestSnapshot.isLoading }.first { !it }
        }
        pullRefreshActive = false
    }

    val pullToRefreshEnabled = !snapshot.isOnStartPage &&
        !snapshot.isRendererDead &&
        !snapshot.isFullscreen &&
        !snapshot.isLoading &&
        !uiState.isOmniboxFocused &&
        snapshot.findInPageState == null &&
        snapshot.pendingSslError == null &&
        snapshot.pendingHttpWarning == null &&
        snapshot.loadError == null

    Box(modifier = Modifier.fillMaxSize()) {
        if (!snapshot.isOnStartPage && !snapshot.isRendererDead) {
            val gestureModifier = if (pullToRefreshEnabled) {
                rememberPullToRefreshModifier(tabSession = tabSession) {
                    pullRefreshActive = true
                    tabSession.reload()
                }
            } else {
                Modifier
            }
            key(tabSession.tabId) {
                AndroidWebViewContainer(
                    tabSession = tabSession,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(gestureModifier),
                )
            }
        } else if (snapshot.isOnStartPage) {
            StartPageContent(
                sessionType = snapshot.sessionType,
                isPrivateProfileIsolated = snapshot.isPrivateProfileIsolated,
                searchEngineName = uiState.userPreferences.searchEngine.displayName,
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
        if (pullRefreshActive) {
            PullRefreshIndicator(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp),
            )
        }
    }
}

/**
 * Pengamat gesture tarik-untuk-muat-ulang yang TIDAK PERNAH mengonsumsi event.
 * Dipasang pada modifier AndroidView(WebView) sehingga berada pada rantai node yang sama
 * (Initial pass: modifier ini lebih dulu daripada pointer handler internal AndroidViewHolder).
 */
@Composable
private fun rememberPullToRefreshModifier(
    tabSession: WebTabSession,
    onRefreshTriggered: () -> Unit,
): Modifier {
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val density = LocalDensity.current
    val triggerDistancePx = remember(density) {
        with(density) { PULL_REFRESH_TRIGGER_DISTANCE_DP.dp.toPx() }
    }
    val currentSession by rememberUpdatedState(tabSession)
    val currentOnRefresh by rememberUpdatedState(onRefreshTriggered)
    return remember(tabSession.tabId, touchSlop, triggerDistancePx) {
        Modifier.pointerInput(tabSession.tabId) {
            awaitEachGesture {
                val down = awaitFirstDown(
                    requireUnconsumed = false,
                    pass = PointerEventPass.Initial,
                )
                // Hanya arm bila WebView BENAR-BENAR di paling atas pada saat awal sentuhan.
                if (!currentSession.isContentAtTop()) return@awaitEachGesture
                val pointerId = down.id
                var totalX = 0f
                var totalY = 0f
                var directionDecided = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    // Multi-touch (pinch-zoom) => batalkan, jangan pernah refresh.
                    if (event.changes.size > 1) break
                    val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                    if (!change.pressed) break
                    val delta = change.position - change.previousPosition
                    totalX += delta.x
                    totalY += delta.y
                    if (!directionDecided) {
                        if (abs(totalX) < touchSlop && abs(totalY) < touchSlop) continue
                        directionDecided = true
                        if (totalY <= 0f || abs(totalY) <= abs(totalX) * PULL_REFRESH_DOMINANCE_RATIO) {
                            break
                        }
                    }
                    if (totalY <= 0f) break
                    if (totalY >= triggerDistancePx && currentSession.isContentAtTop()) {
                        currentOnRefresh()
                        break
                    }
                }
            }
        }
    }
}

@Composable
private fun PullRefreshIndicator(modifier: Modifier = Modifier) {
    val cd = stringResource(R.string.pull_refresh_cd_loading)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.primary,
        shape = RoundedCornerShape(24.dp),
        tonalElevation = 3.dp,
        modifier = modifier.semantics { contentDescription = cd },
    ) {
        Box(
            modifier = Modifier.padding(10.dp),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp))
        }
    }
}

@Composable
private fun AndroidWebViewContainer(
    tabSession: WebTabSession,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val hostContainer = remember(context, tabSession.tabId) {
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

/**
 * Host customView fullscreen. android.view.View & CustomViewCallback tetap tinggal di
 * engine/webview; di sini hanya ViewGroup wadah (ADR-001) dan kontrol system bars.
 * FLAG_SECURE dikelola MainActivity dan sengaja tidak disentuh. Orientasi TIDAK dikunci.
 */
@Composable
private fun FullscreenVideoOverlay(
    tabSession: WebTabSession,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val activity = LocalActivity.current as? ComponentActivity
    val composeView = LocalView.current
    val hostContainer = remember(context, tabSession.tabId) {
        FrameLayout(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(android.graphics.Color.BLACK)
        }
    }
    DisposableEffect(tabSession, hostContainer, activity, composeView) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, composeView) }
        controller?.setSystemBarsBehavior(
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE,
        )
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        tabSession.attachFullscreenHost(hostContainer)
        onDispose {
            tabSession.detachFullscreenHost()
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        AndroidView(
            factory = { hostContainer },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun FindInPageBarHost(
    tabSession: WebTabSession,
    snapshot: TabNavigationSnapshot,
) {
    val findState = snapshot.findInPageState ?: return
    key(tabSession.tabId) {
        FindInPageBar(
            findState = findState,
            isPrivateSession = snapshot.sessionType == SessionType.PRIVATE,
            onQueryChanged = { tabSession.updateFindQuery(it) },
            onFindNext = { tabSession.findNext(it) },
            onClose = { tabSession.closeFindInPage() },
        )
    }
}

@Composable
private fun FindInPageBar(
    findState: FindInPageState,
    isPrivateSession: Boolean,
    onQueryChanged: (String) -> Unit,
    onFindNext: (Boolean) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val textFieldState = rememberTextFieldState()
    val focusRequester = remember { FocusRequester() }
    val currentOnQueryChanged by rememberUpdatedState(onQueryChanged)
    val currentOnFindNext by rememberUpdatedState(onFindNext)
    val privateIme by rememberUpdatedState(isPrivateSession)

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }
            .collect { latest -> currentOnQueryChanged(latest) }
    }

    val hasMatches = findState.numberOfMatches > 0
    val countText = stringResource(
        R.string.find_in_page_count_format,
        findState.activeMatchNumber,
        findState.numberOfMatches,
    )

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 2.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_search),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (textFieldState.text.isEmpty()) {
                    Text(
                        text = stringResource(R.string.find_in_page_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                InterceptPlatformTextInput(
                    interceptor = { request, nextHandler ->
                        val wrapped = if (privateIme) {
                            PlatformTextInputMethodRequest { outAttributes ->
                                request.createInputConnection(outAttributes).also {
                                    outAttributes.imeOptions =
                                        outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                                }
                            }
                        } else {
                            request
                        }
                        nextHandler.startInputMethod(wrapped)
                    },
                ) {
                    BasicTextField(
                        state = textFieldState,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(
                            imeAction = ImeAction.Search,
                            autoCorrectEnabled = false,
                        ),
                        onKeyboardAction = KeyboardActionHandler {
                            currentOnFindNext(true)
                        },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester),
                    )
                }
            }
            if (textFieldState.text.isNotEmpty()) {
                IconButton(
                    onClick = { textFieldState.clearText() },
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.find_in_page_cd_clear_query),
                    )
                }
            }
            Text(
                text = countText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            IconButton(
                onClick = { currentOnFindNext(false) },
                enabled = hasMatches,
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_keyboard_arrow_up),
                    contentDescription = stringResource(R.string.find_in_page_cd_previous),
                )
            }
            IconButton(
                onClick = { currentOnFindNext(true) },
                enabled = hasMatches,
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_keyboard_arrow_down),
                    contentDescription = stringResource(R.string.find_in_page_cd_next),
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.find_in_page_cd_close),
                )
            }
        }
    }
}

@Composable
private fun StartPageContent(
    sessionType: SessionType,
    isPrivateProfileIsolated: Boolean,
    searchEngineName: String,
    providerPackage: String?,
    versionName: String?,
    onSearchBoxClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = KestrelThemeDefaults.semanticColors
    val isPrivate = sessionType == SessionType.PRIVATE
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
                painter = painterResource(if (isPrivate) R.drawable.ic_incognito else R.drawable.ic_shield),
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
                text = stringResource(
                    if (isPrivate) R.string.private_mode_start_tagline else R.string.start_page_tagline,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (isPrivate) {
                if (isPrivateProfileIsolated) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_shield),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(R.string.private_isolation_full_badge),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                } else {
                    Surface(
                        color = semantic.warningContainer,
                        contentColor = semantic.onWarningContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_warning),
                                contentDescription = null,
                                tint = semantic.warning,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(R.string.private_isolation_limited_warning),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            } else {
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
                        text = stringResource(R.string.start_page_search_prompt, searchEngineName),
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
private fun CompactBrowserToolbar(
    uiState: BrowserUiState,
    isTop: Boolean,
    onToggleReaderMode: () -> Unit,
    onOmniboxFocusChanged: (Boolean) -> Unit,
    onOmniboxTextChanged: (String) -> Unit,
    onSubmitOmnibox: () -> Unit,
    onOpenSiteInfoSheet: () -> Unit,
    onReloadOrStop: () -> Unit,
    onBackClick: () -> Unit,
    onForwardClick: () -> Unit,
    onHomeClick: () -> Unit,
    onOpenTabSwitcher: () -> Unit,
    onOverflowMenuOpenChanged: (Boolean) -> Unit,
    onCreateNewTab: (SessionType) -> Unit,
    onBurnPrivateTabs: () -> Unit,
    onToggleBookmark: () -> Unit,
    onOpenLibrarySheet: () -> Unit,
    onOpenSettingsScreen: () -> Unit,
    onOpenClearDataDialog: () -> Unit,
    onCopyUrl: () -> Unit,
    onShareUrl: () -> Unit,
    onToggleDesktopMode: () -> Unit,
    onStartFindInPage: () -> Unit,
) {
    val snapshot = uiState.tabSnapshot
    val verticalInsetSide = if (isTop) WindowInsetsSides.Top else WindowInsetsSides.Bottom
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + verticalInsetSide),
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            OmniboxBar(
                uiState = uiState,
                onFocusChanged = onOmniboxFocusChanged,
                onTextChanged = onOmniboxTextChanged,
                onSubmit = onSubmitOmnibox,
                onOpenSiteInfoSheet = onOpenSiteInfoSheet,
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
                TabCountToolbarButton(
                    tabCount = uiState.currentSegmentTabCount,
                    isPrivate = uiState.isPrivateModeActive,
                    onClick = onOpenTabSwitcher,
                )
                OverflowMenuAnchor(
                    uiState = uiState,
                    expanded = uiState.isOverflowMenuOpen,
                    showNavigationItems = true,
                    onToggleReaderMode = onToggleReaderMode,
                    onExpandedChange = onOverflowMenuOpenChanged,
                    onBackClick = onBackClick,
                    onForwardClick = onForwardClick,
                    onHomeClick = onHomeClick,
                    onOpenSiteInfoSheet = onOpenSiteInfoSheet,
                    onCreateNewTab = onCreateNewTab,
                    onBurnPrivateTabs = onBurnPrivateTabs,
                    onToggleBookmark = onToggleBookmark,
                    onOpenLibrarySheet = onOpenLibrarySheet,
                    onOpenSettingsScreen = onOpenSettingsScreen,
                    onOpenClearDataDialog = onOpenClearDataDialog,
                    onCopyUrl = onCopyUrl,
                    onShareUrl = onShareUrl,
                    onToggleDesktopMode = onToggleDesktopMode,
                    onStartFindInPage = onStartFindInPage,
                )
            }
        }
    }
}

@Composable
private fun WideTopBrowserToolbar(
    uiState: BrowserUiState,
    onToggleReaderMode: () -> Unit,
    onOmniboxFocusChanged: (Boolean) -> Unit,
    onOmniboxTextChanged: (String) -> Unit,
    onSubmitOmnibox: () -> Unit,
    onOpenSiteInfoSheet: () -> Unit,
    onReloadOrStop: () -> Unit,
    onBackClick: () -> Unit,
    onForwardClick: () -> Unit,
    onHomeClick: () -> Unit,
    onOpenTabSwitcher: () -> Unit,
    onOverflowMenuOpenChanged: (Boolean) -> Unit,
    onCreateNewTab: (SessionType) -> Unit,
    onBurnPrivateTabs: () -> Unit,
    onToggleBookmark: () -> Unit,
    onOpenLibrarySheet: () -> Unit,
    onOpenSettingsScreen: () -> Unit,
    onOpenClearDataDialog: () -> Unit,
    onCopyUrl: () -> Unit,
    onShareUrl: () -> Unit,
    onToggleDesktopMode: () -> Unit,
    onStartFindInPage: () -> Unit,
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
                onOpenSiteInfoSheet = onOpenSiteInfoSheet,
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
            TabCountToolbarButton(
                tabCount = uiState.currentSegmentTabCount,
                isPrivate = uiState.isPrivateModeActive,
                onClick = onOpenTabSwitcher,
            )
            OverflowMenuAnchor(
                uiState = uiState,
                expanded = uiState.isOverflowMenuOpen,
                showNavigationItems = false,
                onToggleReaderMode = onToggleReaderMode,
                onExpandedChange = onOverflowMenuOpenChanged,
                onBackClick = onBackClick,
                onForwardClick = onForwardClick,
                onHomeClick = onHomeClick,
                onOpenSiteInfoSheet = onOpenSiteInfoSheet,
                onCreateNewTab = onCreateNewTab,
                onBurnPrivateTabs = onBurnPrivateTabs,
                onToggleBookmark = onToggleBookmark,
                onOpenLibrarySheet = onOpenLibrarySheet,
                onOpenSettingsScreen = onOpenSettingsScreen,
                onOpenClearDataDialog = onOpenClearDataDialog,
                onCopyUrl = onCopyUrl,
                onShareUrl = onShareUrl,
                onToggleDesktopMode = onToggleDesktopMode,
                onStartFindInPage = onStartFindInPage,
            )
        }
    }
}

@Composable
private fun TabCountToolbarButton(
    tabCount: Int,
    isPrivate: Boolean,
    onClick: () -> Unit,
) {
    val safeCount = tabCount.coerceAtLeast(1)
    val badgeLabel = if (safeCount > 99) "99+" else safeCount.toString()
    val tintColor = if (isPrivate) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val tabCd = stringResource(R.string.toolbar_cd_tabs, safeCount)
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { contentDescription = tabCd },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(24.dp)
                .border(
                    width = 1.75.dp,
                    color = tintColor,
                    shape = RoundedCornerShape(6.dp),
                ),
        ) {
            Text(
                text = badgeLabel,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = tintColor,
                maxLines = 1,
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
    onOpenSiteInfoSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snapshot = uiState.tabSnapshot
    val focusManager = LocalFocusManager.current
    val isPrivateSession by rememberUpdatedState(snapshot.sessionType == SessionType.PRIVATE)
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
            color = if (uiState.isOmniboxFocused || isPrivateSession) {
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
                    InterceptPlatformTextInput(
                        interceptor = { request, nextHandler ->
                            val wrappedRequest = if (isPrivateSession) {
                                PlatformTextInputMethodRequest { outAttributes ->
                                    request.createInputConnection(outAttributes).also {
                                        outAttributes.imeOptions =
                                            outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                                    }
                                }
                            } else {
                                request
                            }
                            nextHandler.startInputMethod(wrappedRequest)
                        },
                    ) {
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
            val (iconRes, iconTint, securityCdRes) = securityVisualsFor(
                state = snapshot.securityState,
                isPrivate = isPrivateSession,
            )
            val securityCd = stringResource(securityCdRes)
            val urlWarningCd = stringResource(R.string.omnibox_cd_url_warning)
            val hasExtraUrlWarning = !snapshot.isOnStartPage && shouldShowUrlWarningBanner(snapshot.urlWarnings)
            val blockedCount = snapshot.shieldStats.blockedCount
            val showShieldCounter = !snapshot.isOnStartPage && snapshot.isShieldActiveForSite && blockedCount > 0
            val siteInfoButtonCd = if (showShieldCounter) {
                "$securityCd — ${stringResource(R.string.omnibox_shield_counter_cd, blockedCount)}"
            } else {
                "$securityCd — ${stringResource(R.string.omnibox_cd_site_info)}"
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!snapshot.isOnStartPage) {
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp))
                            .clickable(role = Role.Button, onClick = onOpenSiteInfoSheet)
                            .semantics { contentDescription = siteInfoButtonCd }
                            .padding(start = 12.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            painter = painterResource(iconRes),
                            contentDescription = null,
                            tint = if (snapshot.isShieldActiveForSite) {
                                iconTint
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(18.dp),
                        )
                        if (showShieldCounter) {
                            val counterText = if (blockedCount > 99) "99+" else blockedCount.toString()
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text(
                                    text = counterText,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(20.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                    )
                } else {
                    Box(
                        modifier = Modifier.padding(start = 14.dp, end = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(iconRes),
                            contentDescription = securityCd,
                            tint = iconTint,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                val displayText = if (snapshot.isOnStartPage) {
                    stringResource(R.string.omnibox_hint)
                } else {
                    snapshot.displayHost.ifBlank { snapshot.currentUrl }
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(
                            if (snapshot.isOnStartPage) {
                                RoundedCornerShape(28.dp)
                            } else {
                                RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp)
                            },
                        )
                        .clickable(role = Role.Button) { onFocusChanged(true) }
                        .padding(start = 10.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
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
                    if (isPrivateSession && !snapshot.isOnStartPage) {
                        Icon(
                            painter = painterResource(R.drawable.ic_incognito),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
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
}

@Composable
private fun OverflowMenuAnchor(
    uiState: BrowserUiState,
    onToggleReaderMode: () -> Unit,
    expanded: Boolean,
    showNavigationItems: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onBackClick: () -> Unit,
    onForwardClick: () -> Unit,
    onHomeClick: () -> Unit,
    onOpenSiteInfoSheet: () -> Unit,
    onCreateNewTab: (SessionType) -> Unit,
    onBurnPrivateTabs: () -> Unit,
    onToggleBookmark: () -> Unit,
    onOpenLibrarySheet: () -> Unit,
    onOpenSettingsScreen: () -> Unit,
    onOpenClearDataDialog: () -> Unit,
    onCopyUrl: () -> Unit,
    onShareUrl: () -> Unit,
    onToggleDesktopMode: () -> Unit,
    onStartFindInPage: () -> Unit,
) {
    val snapshot = uiState.tabSnapshot
    val privateTabCount = uiState.tabManagerSnapshot.privateTabCount
    val stripTracking = uiState.userPreferences.stripTrackingParamsOnShare
    val hasValidWebUrl = !snapshot.isOnStartPage &&
        (snapshot.currentUrl.startsWith("https://") || snapshot.currentUrl.startsWith("http://"))
    val canUseFindInPage = !snapshot.isOnStartPage &&
        !snapshot.isFullscreen &&
        !snapshot.isRendererDead &&
        snapshot.pendingSslError == null &&
        snapshot.pendingHttpWarning == null &&
        snapshot.loadError == null
    // Tetap dapat diklik saat JavaScript mati agar pengguna menerima pesan jujur,
    // bukan tombol mati tanpa penjelasan.
    val canUseReaderMode = canUseFindInPage
    val canToggleDesktopMode = !snapshot.isOnStartPage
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
            DropdownMenuItem(
                text = { Text(text = stringResource(R.string.menu_new_tab)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_add),
                        contentDescription = null,
                    )
                },
                onClick = {
                    onExpandedChange(false)
                    onCreateNewTab(SessionType.NORMAL)
                },
            )
            DropdownMenuItem(
                text = { Text(text = stringResource(R.string.menu_new_private_tab)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_incognito),
                        contentDescription = null,
                    )
                },
                onClick = {
                    onExpandedChange(false)
                    onCreateNewTab(SessionType.PRIVATE)
                },
            )
            if (privateTabCount > 0) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.menu_burn_private_tabs),
                            color = KestrelThemeDefaults.semanticColors.danger,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_burn),
                            contentDescription = null,
                            tint = KestrelThemeDefaults.semanticColors.danger,
                        )
                    },
                    onClick = {
                        onExpandedChange(false)
                        onBurnPrivateTabs()
                    },
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
                text = {
                    Text(
                        text = stringResource(
                            if (snapshot.isDesktopMode) {
                                R.string.menu_desktop_mode_on
                            } else {
                                R.string.menu_desktop_mode_off
                            },
                        ),
                        color = if (canToggleDesktopMode && snapshot.isDesktopMode) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            // Unspecified -> ikut LocalContentColor DropdownMenuItem (abu-abu saat disabled).
                            Color.Unspecified
                        },
                    )
                },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_desktop),
                        contentDescription = null,
                        tint = if (canToggleDesktopMode && snapshot.isDesktopMode) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            LocalContentColor.current
                        },
                    )
                },
                enabled = !snapshot.isOnStartPage,
                onClick = {
                    onExpandedChange(false)
                    onToggleDesktopMode()
                },
            )
            DropdownMenuItem(
                text = { Text(text = stringResource(R.string.menu_find_in_page)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_search),
                        contentDescription = null,
                    )
                },
                enabled = canUseFindInPage,
                onClick = {
                    onExpandedChange(false)
                    onStartFindInPage()
                },
            )
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(
                            if (snapshot.readerArticle != null) {
                                R.string.menu_reader_mode_close
                            } else {
                                R.string.menu_reader_mode
                            },
                        ),
                        color = if (canUseReaderMode && snapshot.readerArticle != null) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            Color.Unspecified
                        },
                    )
                },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_article),
                        contentDescription = null,
                        tint = if (canUseReaderMode && snapshot.readerArticle != null) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            LocalContentColor.current
                        },
                    )
                },
                enabled = canUseReaderMode,
                onClick = {
                    onExpandedChange(false)
                    onToggleReaderMode()
                },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(
                            if (uiState.isCurrentPageBookmarked) {
                                R.string.menu_bookmark_remove
                            } else {
                                R.string.menu_bookmark_add
                            },
                        ),
                    )
                },
                leadingIcon = {
                    Icon(
                        painter = painterResource(
                            if (uiState.isCurrentPageBookmarked) {
                                R.drawable.ic_bookmark
                            } else {
                                R.drawable.ic_bookmark_border
                            },
                        ),
                        contentDescription = null,
                    )
                },
                enabled = hasValidWebUrl,
                onClick = {
                    onExpandedChange(false)
                    onToggleBookmark()
                },
            )
            DropdownMenuItem(
                text = { Text(text = stringResource(R.string.menu_library)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_history),
                        contentDescription = null,
                    )
                },
                onClick = {
                    onExpandedChange(false)
                    onOpenLibrarySheet()
                },
            )
            DropdownMenuItem(
                text = { Text(text = stringResource(R.string.menu_site_info)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_shield),
                        contentDescription = null,
                    )
                },
                enabled = !snapshot.isOnStartPage,
                onClick = {
                    onExpandedChange(false)
                    onOpenSiteInfoSheet()
                },
            )
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(
                            if (stripTracking) R.string.menu_copy_clean_url else R.string.menu_copy_url,
                        ),
                    )
                },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_content_copy),
                        contentDescription = null,
                    )
                },
                enabled = hasValidWebUrl,
                onClick = {
                    onExpandedChange(false)
                    onCopyUrl()
                },
            )
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(
                            if (stripTracking) R.string.menu_share_clean_url else R.string.menu_share_url,
                        ),
                    )
                },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_share),
                        contentDescription = null,
                    )
                },
                enabled = hasValidWebUrl,
                onClick = {
                    onExpandedChange(false)
                    onShareUrl()
                },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            DropdownMenuItem(
                text = { Text(text = stringResource(R.string.menu_clear_data)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_delete),
                        contentDescription = null,
                    )
                },
                onClick = {
                    onExpandedChange(false)
                    onOpenClearDataDialog()
                },
            )
            DropdownMenuItem(
                text = { Text(text = stringResource(R.string.menu_settings)) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_settings),
                        contentDescription = null,
                    )
                },
                onClick = {
                    onExpandedChange(false)
                    onOpenSettingsScreen()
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
    val titleRes = when (notice) {
        is BlockedNotice.SchemeBlocked -> R.string.blocked_scheme_title
        is BlockedNotice.MalformedRejected -> R.string.blocked_malformed_title
    }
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
                    text = stringResource(titleRes),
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

@Composable
private fun DownloadProgressPanel(
    downloads: List<ActiveDownloadItem>,
    onCancelDownload: (String) -> Unit,
    onClearCompleted: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val visible = downloads.takeLast(3).asReversed()
    val hasCompleted = downloads.any { it.status != DownloadStatus.RUNNING }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 3.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.ic_download),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.download_panel_title),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                if (hasCompleted) {
                    TextButton(
                        onClick = onClearCompleted,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(text = stringResource(R.string.download_clear_completed))
                    }
                }
            }
            visible.forEach { item ->
                DownloadProgressRow(item = item, onCancelDownload = onCancelDownload)
            }
        }
    }
}

@Composable
private fun DownloadProgressRow(
    item: ActiveDownloadItem,
    onCancelDownload: (String) -> Unit,
) {
    val statusText = stringResource(
        when (item.status) {
            DownloadStatus.RUNNING -> R.string.download_status_running
            DownloadStatus.SUCCESS -> R.string.download_status_success
            DownloadStatus.FAILED -> R.string.download_status_failed
            DownloadStatus.CANCELLED -> R.string.download_status_cancelled
        },
    )
    val unknownSize = stringResource(R.string.download_size_unknown)
    val totalLabel = formatDownloadSize(item.totalBytes).ifEmpty { unknownSize }
    val receivedLabel = formatDownloadSize(item.receivedBytes).ifEmpty { "0 B" }
    val isRunning = item.status == DownloadStatus.RUNNING
    val hasTotal = item.totalBytes > 0L
    val detail = when {
        isRunning && hasTotal -> {
            val percent = ((item.receivedBytes * 100L) / item.totalBytes).toInt().coerceIn(0, 100)
            stringResource(R.string.download_progress_percent_format, percent, receivedLabel, totalLabel)
        }
        isRunning -> stringResource(R.string.download_progress_unknown_format, receivedLabel)
        else -> statusText
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.fileName,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (isRunning && hasTotal) {
                Spacer(modifier = Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = {
                        (item.receivedBytes.toFloat() / item.totalBytes.toFloat()).coerceIn(0f, 1f)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
            }
        }
        if (isRunning) {
            IconButton(
                onClick = { onCancelDownload(item.id) },
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.download_cd_cancel, item.fileName),
                )
            }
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
private fun securityVisualsFor(
    state: ConnectionSecurityState,
    isPrivate: Boolean,
): SecurityVisuals {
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
            iconRes = if (isPrivate) R.drawable.ic_incognito else R.drawable.ic_shield,
            tint = MaterialTheme.colorScheme.primary,
            contentDescriptionRes = R.string.omnibox_cd_security_neutral,
        )
    }
}