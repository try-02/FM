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
import app.kestrel.browser.engine.tab.TabManager
import app.kestrel.browser.engine.tab.TabManagerSnapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class BrowserSnackbarEvent(
    val id: String = UUID.randomUUID().toString(),
    @param:StringRes val messageResId: Int,
)

data class BrowserUiState(
    val tabSnapshot: TabNavigationSnapshot,
    val tabManagerSnapshot: TabManagerSnapshot,
    val isOmniboxFocused: Boolean = false,
    val omniboxText: String = "",
    val isOverflowMenuOpen: Boolean = false,
    val isSiteInfoSheetOpen: Boolean = false,
    val isTabSwitcherOpen: Boolean = false,
    val tabSwitcherSegment: SessionType = SessionType.NORMAL,
    val snackbarEvent: BrowserSnackbarEvent? = null,
    val webViewProviderPackage: String? = null,
    val webViewVersionName: String? = null,
    val isDocumentStartScriptSupported: Boolean = false,
) {
    val activeSessionType: SessionType
        get() = tabManagerSnapshot.activeSessionType

    val isPrivateModeActive: Boolean
        get() = activeSessionType == SessionType.PRIVATE

    val currentSegmentTabCount: Int
        get() = if (isPrivateModeActive) {
            tabManagerSnapshot.privateTabCount
        } else {
            tabManagerSnapshot.normalTabCount
        }

    val canHandleBackInternally: Boolean
        get() = isTabSwitcherOpen ||
            isOverflowMenuOpen ||
            isSiteInfoSheetOpen ||
            tabSnapshot.pendingExternalApp != null ||
            tabSnapshot.pendingPermission != null ||
            tabSnapshot.blockedNotice != null ||
            isOmniboxFocused ||
            tabSnapshot.pendingSslError != null ||
            tabSnapshot.pendingHttpWarning != null ||
            tabSnapshot.canGoBack ||
            !tabSnapshot.isOnStartPage
}

@OptIn(ExperimentalCoroutinesApi::class)
class BrowserViewModel(
    private val appContainer: AppContainer,
) : ViewModel() {

    private val tabManager: TabManager = appContainer.tabManager

    val activeTabSession: WebTabSession
        get() = tabManager.activeSession

    private val _uiState = MutableStateFlow(
        BrowserUiState(
            tabSnapshot = tabManager.activeSession.state.value,
            tabManagerSnapshot = tabManager.state.value,
            tabSwitcherSegment = tabManager.state.value.activeSessionType,
        ),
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
                    isDocumentStartScriptSupported = capabilities.documentStartScript,
                )
            }
        }

        viewModelScope.launch {
            tabManager.state
                .map { it.activeTabId }
                .distinctUntilChanged()
                .flatMapLatest { activeTabId ->
                    combine(
                        tabManager.activeSession.state,
                        tabManager.state,
                    ) { tabSnap, mgrSnap ->
                        Triple(activeTabId, tabSnap, mgrSnap)
                    }
                }
                .collect { (activeTabId, tabSnap, mgrSnap) ->
                    _uiState.update { current ->
                        val tabChanged = current.tabSnapshot.tabId != activeTabId
                        val stillFocused = if (tabChanged) false else current.isOmniboxFocused
                        val nextOmniboxText = when {
                            stillFocused -> current.omniboxText
                            tabSnap.isOnStartPage -> ""
                            else -> tabSnap.currentUrl
                        }
                        val keepSiteInfoOpen =
                            !tabChanged && !tabSnap.isOnStartPage && current.isSiteInfoSheetOpen
                        current.copy(
                            tabSnapshot = tabSnap,
                            tabManagerSnapshot = mgrSnap,
                            isOmniboxFocused = stillFocused,
                            omniboxText = nextOmniboxText,
                            isOverflowMenuOpen = if (tabChanged) false else current.isOverflowMenuOpen,
                            isSiteInfoSheetOpen = keepSiteInfoOpen,
                        )
                    }
                }
        }

        viewModelScope.launch {
            appContainer.webNewTabEvents.collect {
                emitSnackbar(R.string.snackbar_new_tab_opened)
            }
        }
    }

    fun onOmniboxFocusChanged(focused: Boolean) {
        _uiState.update { current ->
            if (current.isOmniboxFocused == focused) return@update current
            val updatedText = if (current.tabSnapshot.isOnStartPage) {
                ""
            } else {
                current.tabSnapshot.currentUrl
            }
            current.copy(
                isOmniboxFocused = focused,
                omniboxText = updatedText,
                isOverflowMenuOpen = false,
                isSiteInfoSheetOpen = if (focused) false else current.isSiteInfoSheetOpen,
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
        _uiState.update {
            it.copy(
                isOmniboxFocused = false,
                isOverflowMenuOpen = false,
                isSiteInfoSheetOpen = false,
            )
        }
        activeTabSession.loadInput(raw)
    }

    /**
     * Deep link eksternal masuk (ACTION_VIEW) selalu dibuka di tab NORMAL baru
     * agar tidak pernah membajak sesi PRIVATE yang sedang aktif.
     */
    fun handleIncomingIntentUrl(url: String) {
        _uiState.update {
            it.copy(
                isTabSwitcherOpen = false,
                isSiteInfoSheetOpen = false,
                isOmniboxFocused = false,
                isOverflowMenuOpen = false,
                tabSwitcherSegment = SessionType.NORMAL,
            )
        }
        tabManager.createTab(
            sessionType = SessionType.NORMAL,
            initialUrl = url,
            selectImmediately = true,
        )
    }

    fun setOverflowMenuOpen(open: Boolean) {
        _uiState.update { it.copy(isOverflowMenuOpen = open) }
    }

    fun openSiteInfoSheet() {
        _uiState.update { current ->
            if (current.tabSnapshot.isOnStartPage) return@update current
            current.copy(
                isSiteInfoSheetOpen = true,
                isOverflowMenuOpen = false,
                isOmniboxFocused = false,
            )
        }
    }

    fun closeSiteInfoSheet() {
        _uiState.update { it.copy(isSiteInfoSheetOpen = false) }
    }

    fun setShieldEnabledForCurrentSite(enabled: Boolean) {
        activeTabSession.setShieldEnabledForCurrentSite(enabled)
    }

    fun openTabSwitcher() {
        _uiState.update { current ->
            current.copy(
                isTabSwitcherOpen = true,
                isSiteInfoSheetOpen = false,
                isOverflowMenuOpen = false,
                isOmniboxFocused = false,
                tabSwitcherSegment = current.activeSessionType,
            )
        }
    }

    fun closeTabSwitcher() {
        _uiState.update { it.copy(isTabSwitcherOpen = false) }
    }

    fun selectSwitcherSegment(sessionType: SessionType) {
        _uiState.update { it.copy(tabSwitcherSegment = sessionType) }
    }

    fun createNewTab(sessionType: SessionType) {
        _uiState.update {
            it.copy(
                isTabSwitcherOpen = false,
                isSiteInfoSheetOpen = false,
                isOverflowMenuOpen = false,
                isOmniboxFocused = false,
                tabSwitcherSegment = sessionType,
            )
        }
        tabManager.createTab(
            sessionType = sessionType,
            initialUrl = null,
            selectImmediately = true,
        )
    }

    fun selectTab(tabId: TabId) {
        _uiState.update {
            it.copy(
                isTabSwitcherOpen = false,
                isSiteInfoSheetOpen = false,
                isOverflowMenuOpen = false,
                isOmniboxFocused = false,
            )
        }
        tabManager.selectTab(tabId)
    }

    fun closeTab(tabId: TabId) {
        tabManager.closeTab(tabId)
    }

    fun burnPrivateTabs() {
        _uiState.update {
            it.copy(
                isTabSwitcherOpen = false,
                isSiteInfoSheetOpen = false,
                isOverflowMenuOpen = false,
                isOmniboxFocused = false,
                tabSwitcherSegment = SessionType.NORMAL,
            )
        }
        tabManager.burnPrivateTabs()
        emitSnackbar(R.string.snackbar_private_burned)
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
        activeTabSession.dismissExternalAppPrompt()
        emitSnackbar(R.string.snackbar_external_app_failed)
    }

    fun notifyNoExternalAppHandler() {
        activeTabSession.dismissExternalAppPrompt()
        emitSnackbar(R.string.snackbar_no_external_app_handler)
    }

    fun openFallbackWebUrlFromExternalPrompt(url: String) {
        activeTabSession.dismissExternalAppPrompt()
        activeTabSession.loadUrlDirect(url)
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
     * 1. Tutup Tab Switcher / Overflow Menu / SiteInfoSheet / External App / Permission / Blocked Banner
     * 2. Lepas fokus Omnibox
     * 3. Batalkan SSL/HTTP interstitial atau mundur riwayat WebView
     * 4. Kembali ke Start Page tab aktif
     * 5. Return false agar Predictive Back sistem keluar dari Start Page
     */
    fun handleBackPressed(): Boolean {
        val current = _uiState.value
        val snapshot = current.tabSnapshot
        val session = activeTabSession

        if (current.isTabSwitcherOpen) {
            closeTabSwitcher()
            return true
        }
        if (current.isOverflowMenuOpen) {
            _uiState.update { it.copy(isOverflowMenuOpen = false) }
            return true
        }
        if (current.isSiteInfoSheetOpen) {
            closeSiteInfoSheet()
            return true
        }
        if (snapshot.pendingExternalApp != null) {
            session.dismissExternalAppPrompt()
            return true
        }
        if (snapshot.pendingPermission != null) {
            session.resolvePermission(snapshot.pendingPermission.id, granted = false)
            return true
        }
        if (snapshot.blockedNotice != null) {
            session.dismissBlockedNotice()
            return true
        }
        if (current.isOmniboxFocused) {
            onOmniboxFocusChanged(false)
            return true
        }
        if (session.goBack()) {
            return true
        }
        if (!snapshot.isOnStartPage) {
            session.goToStartPage()
            return true
        }
        return false
    }

    fun onPause() {
        activeTabSession.onPause()
    }

    fun onResume() {
        activeTabSession.onResume()
    }

    override fun onCleared() {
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