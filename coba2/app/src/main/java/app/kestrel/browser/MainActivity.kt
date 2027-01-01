package app.kestrel.browser

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.kestrel.browser.security.IntentSanitizer
import app.kestrel.browser.ui.browser.BrowserScreen
import app.kestrel.browser.ui.browser.BrowserViewModel
import app.kestrel.browser.ui.theme.KestrelTheme
import app.kestrel.browser.ui.theme.KestrelThemeMode

class MainActivity : ComponentActivity() {

    private lateinit var browserViewModel: BrowserViewModel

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

            KestrelTheme(
                themeMode = if (isPrivateModeActive) {
                    KestrelThemeMode.PRIVATE
                } else {
                    KestrelThemeMode.SYSTEM
                },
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
                    onBackClick = { browserViewModel.handleBackPressed() },
                    onForwardClick = { browserViewModel.activeTabSession.goForward() },
                    onHomeClick = { browserViewModel.activeTabSession.goToStartPage() },
                    onCopyCleanUrl = { copyCleanCurrentUrl() },
                    onShareCleanUrl = { shareCleanCurrentUrl() },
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

    private fun copyCleanCurrentUrl() {
        val cleanUrl = browserViewModel.prepareCleanUrlForCopyOrShare() ?: return
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(getString(R.string.clipboard_url_label), cleanUrl)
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

    private fun shareCleanCurrentUrl() {
        val cleanUrl = browserViewModel.prepareCleanUrlForCopyOrShare() ?: return
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, cleanUrl)
        }
        val chooser = Intent.createChooser(sendIntent, getString(R.string.share_url_chooser_title))
        try {
            startActivity(chooser)
        } catch (_: ActivityNotFoundException) {
            browserViewModel.notifyExternalAppLaunchFailed()
        }
    }

    private fun launchExternalIntent(externalIntent: Intent) {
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
