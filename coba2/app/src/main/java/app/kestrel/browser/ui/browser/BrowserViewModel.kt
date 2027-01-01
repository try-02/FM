package app.kestrel.browser.ui.browser

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.kestrel.browser.R
import app.kestrel.browser.core.di.AppContainer
import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.core.model.TabId
import app.kestrel.browser.core.url.UrlSanitizer
import app.kestrel.browser.engine.contract.TabNavigationSnapshot
import app.kestrel.browser.engine.contract.WebTabSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class BrowserSnackbarEvent(
    val id: String = UUID.randomUUID().toString(),
    @param:StringRes val messageResId: Int,
)

data class BrowserUiState(
    val tabSnapshot: TabNavigationSnapshot,
    val isOmniboxFocused: Boolean = false,
    val omniboxText: String = "",
    val isOverflowMenuOpen: Boolean = false,
    val snackbarEvent: BrowserSnackbarEvent? = null,
    val webViewProviderPackage: String? = null,
    val webViewVersionName: String? = null,
) {
    val canHandleBackInternally: Boolean
        get() = isOverflowMenuOpen ||
            tabSnapshot.pendingExternalApp != null ||
            tabSnapshot.pendingPermission != null ||
            tabSnapshot.blockedNotice != null ||
            isOmniboxFocused ||
            tabSnapshot.pendingSslError != null ||
            tabSnapshot.pendingHttpWarning != null ||
            tabSnapshot.canGoBack ||
            !tabSnapshot.isOnStartPage
}

class BrowserViewModel(
    private val appContainer: AppContainer,
) : ViewModel() {

    val tabSession: WebTabSession = appContainer.browserEngine.createSession(
        tabId = TabId.create(),
        sessionType = SessionType.NORMAL,
    )

    private val _uiState = MutableStateFlow(
        BrowserUiState(tabSnapshot = tabSession.state.value),
    )
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    init {
        appContainer.browserEngine.warmupAsync()

        viewModelScope.launch(appContainer.dispatchers.io) {
            val capabilities = appContainer.browserEngine.capabilities
            _uiState.update { current ->
                current.copy(
                    webViewProviderPackage = capabilities.providerPackage,
                    webViewVersionName = capabilities.versionName,
                )
            }
        }

        viewModelScope.launch {
            tabSession.state.collect { snapshot ->
                _uiState.update { current ->
                    val nextOmniboxText = if (current.isOmniboxFocused) {
                        current.omniboxText
                    } else if (snapshot.isOnStartPage) {
                        ""
                    } else {
                        snapshot.currentUrl
                    }
                    current.copy(
                        tabSnapshot = snapshot,
                        omniboxText = nextOmniboxText,
                    )
                }
            }
        }
    }

    fun onOmniboxFocusChanged(focused: Boolean) {
        _uiState.update { current ->
            if (current.isOmniboxFocused == focused) return@update current
            val updatedText = if (focused) {
                if (current.tabSnapshot.isOnStartPage) "" else current.tabSnapshot.currentUrl
            } else {
                if (current.tabSnapshot.isOnStartPage) "" else current.tabSnapshot.currentUrl
            }
            current.copy(
                isOmniboxFocused = focused,
                omniboxText = updatedText,
                isOverflowMenuOpen = false,
            )
        }
    }

    fun onOmniboxTextChanged(newText: String) {
        _uiState.update { current ->
            current.copy(omniboxText = newText)
        }
    }

    fun submitOmnibox() {
        val raw = _uiState.value.omniboxText
        _uiState.update { it.copy(isOmniboxFocused = false, isOverflowMenuOpen = false) }
        tabSession.loadInput(raw)
    }

    fun handleIncomingIntentUrl(url: String) {
        _uiState.update { it.copy(isOmniboxFocused = false, isOverflowMenuOpen = false) }
        tabSession.loadUrlDirect(url)
    }

    fun setOverflowMenuOpen(open: Boolean) {
        _uiState.update { it.copy(isOverflowMenuOpen = open) }
    }

    fun prepareCleanUrlForCopyOrShare(): String? {
        val snapshot = _uiState.value.tabSnapshot
        if (snapshot.isOnStartPage || snapshot.currentUrl.isBlank()) {
            emitSnackbar(R.string.snackbar_url_not_shareable)
            return null
        }
        val validated = UrlSanitizer.sanitizeIncomingExternalUrl(snapshot.currentUrl)
        if (validated == null) {
            emitSnackbar(R.string.snackbar_url_not_shareable)
            return null
        }
        return UrlSanitizer.stripCommonTrackingParams(validated)
    }

    fun notifyUrlCopied() {
        emitSnackbar(R.string.snackbar_url_copied)
    }

    fun notifyExternalAppLaunchFailed() {
        tabSession.dismissExternalAppPrompt()
        emitSnackbar(R.string.snackbar_external_app_failed)
    }

    fun notifyNoExternalAppHandler() {
        tabSession.dismissExternalAppPrompt()
        emitSnackbar(R.string.snackbar_no_external_app_handler)
    }

    fun openFallbackWebUrlFromExternalPrompt(url: String) {
        tabSession.dismissExternalAppPrompt()
        tabSession.loadUrlDirect(url)
    }

    fun consumeSnackbar(eventId: String) {
        _uiState.update { current ->
            if (current.snackbarEvent?.id == eventId) {
                current.copy(snackbarEvent = null)
            } else {
                current
            }
        }
    }

    /**
     * Prioritas Back sesuai UI_UX_DESIGN.md §6:
     * 1. Tutup menu / external app sheet / permission dialog / banner blokir
     * 2. Lepas fokus Omnibox
     * 3. Batalkan SSL/HTTP interstitial atau mundur di riwayat WebView
     * 4. Kembali ke Start Page jika sedang di halaman web tanpa riwayat mundur
     * 5. Return false agar Predictive Back sistem keluar dari Start Page
     */
    fun handleBackPressed(): Boolean {
        val current = _uiState.value
        val snapshot = current.tabSnapshot

        if (current.isOverflowMenuOpen) {
            _uiState.update { it.copy(isOverflowMenuOpen = false) }
            return true
        }
        if (snapshot.pendingExternalApp != null) {
            tabSession.dismissExternalAppPrompt()
            return true
        }
        if (snapshot.pendingPermission != null) {
            tabSession.resolvePermission(snapshot.pendingPermission.id, granted = false)
            return true
        }
        if (snapshot.blockedNotice != null) {
            tabSession.dismissBlockedNotice()
            return true
        }
        if (current.isOmniboxFocused) {
            onOmniboxFocusChanged(false)
            return true
        }
        if (tabSession.goBack()) {
            return true
        }
        if (!snapshot.isOnStartPage) {
            tabSession.goToStartPage()
            return true
        }
        return false
    }

    fun onPause() {
        tabSession.onPause()
    }

    fun onResume() {
        tabSession.onResume()
    }

    override fun onCleared() {
        tabSession.destroy()
        super.onCleared()
    }

    private fun emitSnackbar(@StringRes messageResId: Int) {
        _uiState.update {
            it.copy(snackbarEvent = BrowserSnackbarEvent(messageResId = messageResId))
        }
    }

    companion object {
        fun factory(appContainer: AppContainer): ViewModelProvider.Factory {
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(BrowserViewModel::class.java)) {
                        return BrowserViewModel(appContainer) as T
                    }
                    throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
                }
            }
        }
    }
}