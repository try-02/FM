package app.kestrel.browser

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.kestrel.browser.core.download.DownloadSanitizer
import app.kestrel.browser.core.model.AppThemePreference
import app.kestrel.browser.security.IntentSanitizer
import app.kestrel.browser.ui.browser.BrowserScreen
import app.kestrel.browser.ui.browser.BrowserViewModel
import app.kestrel.browser.ui.theme.KestrelTheme
import app.kestrel.browser.ui.theme.KestrelThemeMode

class MainActivity : ComponentActivity() {
    private lateinit var browserViewModel: BrowserViewModel

    // MIME spesifik per unduhan (wildcard "*/*" tidak direkomendasikan untuk CreateDocument).
    private var pendingSafMimeType: String = DownloadSanitizer.FALLBACK_MIME_TYPE
    private val createDocumentLauncher = registerForActivityResult(
        KestrelCreateDocumentContract { pendingSafMimeType },
    ) { uri ->
        if (::browserViewModel.isInitialized) {
            browserViewModel.onSafDocumentCreated(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val appContainer = (application as KestrelApplication).container
        browserViewModel = ViewModelProvider(
            this,
            BrowserViewModel.factory(appContainer),
        )[BrowserViewModel::class.java]

        if (savedInstanceState == null) {
            IntentSanitizer.extractIncomingUrl(intent)?.let { incomingUrl ->
                browserViewModel.handleIncomingIntentUrl(incomingUrl)
            }
        }

        setContent {
            val uiState by browserViewModel.uiState.collectAsStateWithLifecycle()
            val activeSession = remember(uiState.tabSnapshot.tabId) {
                browserViewModel.activeTabSession
            }
            val isPrivateModeActive = uiState.isPrivateModeActive
            LaunchedEffect(Unit) {
                browserViewModel.safDocumentRequests.collect { request ->
                    pendingSafMimeType = request.mimeType
                    createDocumentLauncher.launch(request.fileName)
                }
            }

            LaunchedEffect(isPrivateModeActive) {
                if (isPrivateModeActive) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            BackHandler(enabled = uiState.canHandleBackInternally) {
                browserViewModel.handleBackPressed()
            }

            val themeMode = if (isPrivateModeActive) {
                KestrelThemeMode.PRIVATE
            } else {
                when (uiState.userPreferences.theme) {
                    AppThemePreference.SYSTEM -> KestrelThemeMode.SYSTEM
                    AppThemePreference.LIGHT -> KestrelThemeMode.LIGHT
                    AppThemePreference.DARK -> KestrelThemeMode.DARK
                    AppThemePreference.AMOLED -> KestrelThemeMode.AMOLED
                }
            }

            KestrelTheme(
                themeMode = themeMode,
                dynamicColorEnabled = uiState.userPreferences.dynamicColorEnabled,
            ) {
                BrowserScreen(
                    uiState = uiState,
                    tabSession = activeSession,
                    onOmniboxFocusChanged = browserViewModel::onOmniboxFocusChanged,
                    onOmniboxTextChanged = browserViewModel::onOmniboxTextChanged,
                    onSubmitOmnibox = browserViewModel::submitOmnibox,
                    onOverflowMenuOpenChanged = browserViewModel::setOverflowMenuOpen,
                    onOpenSiteInfoSheet = browserViewModel::openSiteInfoSheet,
                    onCloseSiteInfoSheet = browserViewModel::closeSiteInfoSheet,
                    onToggleShieldForSite = browserViewModel::setShieldEnabledForCurrentSite,
                    onOpenTabSwitcher = browserViewModel::openTabSwitcher,
                    onCloseTabSwitcher = browserViewModel::closeTabSwitcher,
                    onSelectSwitcherSegment = browserViewModel::selectSwitcherSegment,
                    onCreateNewTab = browserViewModel::createNewTab,
                    onSelectTab = browserViewModel::selectTab,
                    onCloseTab = browserViewModel::closeTab,
                    onBurnPrivateTabs = browserViewModel::burnPrivateTabs,
                    onToggleBookmark = browserViewModel::toggleCurrentPageBookmark,
                    onOpenLibrarySheet = { browserViewModel.openLibrarySheet() },
                    onCloseLibrarySheet = browserViewModel::closeLibrarySheet,
                    onSelectLibrarySegment = browserViewModel::selectLibrarySegment,
                    onOpenUrlFromLibrary = browserViewModel::openUrlFromLibrary,
                    onDeleteBookmark = browserViewModel::deleteBookmark,
                    onDeleteHistoryEntry = browserViewModel::deleteHistoryEntry,
                    onOpenSettingsScreen = browserViewModel::openSettingsScreen,
                    onCloseSettingsScreen = browserViewModel::closeSettingsScreen,
                    onOpenClearDataDialog = browserViewModel::openClearDataDialog,
                    onCloseClearDataDialog = browserViewModel::closeClearDataDialog,
                    onConfirmClearBrowsingData = browserViewModel::confirmClearBrowsingData,
                    onConfirmDownload = browserViewModel::confirmPendingDownload,
                    onDismissDownload = browserViewModel::dismissPendingDownload,
                    onCancelDownload = browserViewModel::cancelActiveDownload,
                    onClearCompletedDownloads = browserViewModel::clearCompletedDownloads,
                    onSelectTheme = browserViewModel::setThemePreference,
                    onToggleDynamicColor = browserViewModel::setDynamicColorEnabled,
                    onSelectToolbarPosition = browserViewModel::setToolbarPosition,
                    onSelectSearchEngine = browserViewModel::setSearchEngine,
                    onToggleHttpsFirst = browserViewModel::setHttpsFirstEnabled,
                    onToggleStrictLocalHttpConfirm = browserViewModel::setStrictLocalHttpConfirm,
                    onToggleShieldGlobal = browserViewModel::setShieldEnabledGlobally,
                    onToggleBlockThirdPartyCookies = browserViewModel::setThirdPartyCookiesBlocked,
                    onToggleJavaScript = browserViewModel::setJavaScriptEnabled,
                    onToggleSafeBrowsing = browserViewModel::setSafeBrowsingEnabled,
                    onToggleStripTrackingOnShare = browserViewModel::setStripTrackingParamsOnShare,
                    onResetSettingsDefaults = browserViewModel::resetSettingsToDefaults,
                    onBackClick = { browserViewModel.handleBackPressed() },
                    onForwardClick = { browserViewModel.activeTabSession.goForward() },
                    onHomeClick = { browserViewModel.activeTabSession.goToStartPage() },
                    onCopyUrl = { copyCurrentUrl() },
                    onShareUrl = { shareCurrentUrl() },
                    onConfirmExternalLaunch = { externalIntent -> launchExternalIntent(externalIntent) },
                    onOpenFallbackUrl = browserViewModel::openFallbackWebUrlFromExternalPrompt,
                    onExternalLaunchFailedOrNoHandler = browserViewModel::notifyNoExternalAppHandler,
                    onSnackbarConsumed = browserViewModel::consumeSnackbar,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        IntentSanitizer.extractIncomingUrl(intent)?.let { incomingUrl ->
            browserViewModel.handleIncomingIntentUrl(incomingUrl)
        }
    }

    override fun onResume() {
        super.onResume()
        if (::browserViewModel.isInitialized) {
            browserViewModel.onResume()
        }
    }

    override fun onPause() {
        if (::browserViewModel.isInitialized) {
            browserViewModel.onPause()
        }
        super.onPause()
    }

    private fun copyCurrentUrl() {
        val targetUrl = browserViewModel.prepareUrlForCopyOrShare() ?: return
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(getString(R.string.clipboard_url_label), targetUrl)
        if (browserViewModel.uiState.value.isPrivateModeActive &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        clipboard.setPrimaryClip(clip)
        browserViewModel.notifyUrlCopied()
    }

    private fun shareCurrentUrl() {
        val targetUrl = browserViewModel.prepareUrlForCopyOrShare() ?: return
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, targetUrl)
        }
        val chooser = Intent.createChooser(sendIntent, getString(R.string.share_url_chooser_title))
        try {
            startActivity(chooser)
        } catch (_: ActivityNotFoundException) {
            browserViewModel.notifyExternalAppLaunchFailed()
        }
    }

    private fun launchExternalIntent(externalIntent: Intent) {
// (tidak ada perubahan isi method; patch ini hanya penanda posisi — lihat PATCH H)
        try {
            startActivity(externalIntent)
            browserViewModel.activeTabSession.dismissExternalAppPrompt()
        } catch (_: ActivityNotFoundException) {
            browserViewModel.notifyExternalAppLaunchFailed()
        } catch (_: SecurityException) {
            browserViewModel.notifyExternalAppLaunchFailed()
        }
    }
}

/**
 * CreateDocument dengan MIME spesifik per unduhan. Constructor tanpa argumen deprecated dan
 * wildcard "*/*" merusak penanganan ekstensi otomatis, sehingga MIME di-set lewat createIntent
 * (open + @CallSuper) dengan tetap memanggil super lebih dulu.
 */
private class KestrelCreateDocumentContract(
    private val mimeTypeProvider: () -> String,
) : ActivityResultContracts.CreateDocument(DownloadSanitizer.FALLBACK_MIME_TYPE) {
    override fun createIntent(context: Context, input: String): Intent {
        val intent = super.createIntent(context, input)
        intent.type = mimeTypeProvider()
        return intent
    }
}