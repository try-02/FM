package app.kestrel.browser

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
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

            BackHandler(enabled = uiState.canHandleBackInternally) {
                browserViewModel.handleBackPressed()
            }

            KestrelTheme(themeMode = KestrelThemeMode.SYSTEM) {
                BrowserScreen(
                    uiState = uiState,
                    tabSession = browserViewModel.tabSession,
                    onOmniboxFocusChanged = browserViewModel::onOmniboxFocusChanged,
                    onOmniboxTextChanged = browserViewModel::onOmniboxTextChanged,
                    onSubmitOmnibox = browserViewModel::submitOmnibox,
                    onOverflowMenuOpenChanged = browserViewModel::setOverflowMenuOpen,
                    onBackClick = { browserViewModel.handleBackPressed() },
                    onForwardClick = { browserViewModel.tabSession.goForward() },
                    onHomeClick = { browserViewModel.tabSession.goToStartPage() },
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
        val clipboard = getSystemService(ClipboardManager::class.java)
        if (clipboard != null) {
            val clip = ClipData.newPlainText(getString(R.string.clipboard_url_label), cleanUrl)
            clipboard.setPrimaryClip(clip)
            browserViewModel.notifyUrlCopied()
        }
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
            browserViewModel.tabSession.dismissExternalAppPrompt()
        } catch (_: ActivityNotFoundException) {
            browserViewModel.notifyExternalAppLaunchFailed()
        } catch (_: SecurityException) {
            browserViewModel.notifyExternalAppLaunchFailed()
        }
    }
}