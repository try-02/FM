package app.kestrel.browser.ui.browser

import android.net.Uri
import android.os.Build
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.kestrel.browser.R
import app.kestrel.browser.core.di.AppContainer
import app.kestrel.browser.core.model.AppThemePreference
import app.kestrel.browser.core.model.SearchEnginePreset
import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.core.model.TabId
import app.kestrel.browser.core.model.ToolbarPosition
import app.kestrel.browser.core.model.UserPreferences
import app.kestrel.browser.core.url.UrlSanitizer
import app.kestrel.browser.data.db.BookmarkEntity
import app.kestrel.browser.data.db.HistoryEntity
import app.kestrel.browser.data.download.ActiveDownloadItem
import app.kestrel.browser.data.download.DownloadFailureReason
import app.kestrel.browser.data.download.DownloadStatus
import app.kestrel.browser.engine.contract.ClearBrowsingDataOptions
import app.kestrel.browser.engine.contract.DownloadNotice
import app.kestrel.browser.engine.contract.DownloadRequest
import app.kestrel.browser.engine.contract.ReaderModeError
import app.kestrel.browser.engine.contract.TabNavigationSnapshot
import app.kestrel.browser.engine.contract.WebTabSession
import app.kestrel.browser.engine.tab.TabManager
import app.kestrel.browser.engine.tab.TabManagerSnapshot
import app.kestrel.browser.ui.library.LibrarySegment
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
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
    val userPreferences: UserPreferences = UserPreferences(),
    val bookmarks: List<BookmarkEntity> = emptyList(),
    val historyEntries: List<HistoryEntity> = emptyList(),
    val isCurrentPageBookmarked: Boolean = false,
    val isOmniboxFocused: Boolean = false,
    val omniboxText: String = "",
    val isOverflowMenuOpen: Boolean = false,
    val isSiteInfoSheetOpen: Boolean = false,
    val isTabSwitcherOpen: Boolean = false,
    val tabSwitcherSegment: SessionType = SessionType.NORMAL,
    val isLibrarySheetOpen: Boolean = false,
    val librarySegment: LibrarySegment = LibrarySegment.BOOKMARKS,
    val isSettingsScreenOpen: Boolean = false,
    val isClearDataDialogOpen: Boolean = false,
    val downloads: List<ActiveDownloadItem> = emptyList(),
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
        get() = isClearDataDialogOpen ||
            tabSnapshot.pendingDownload != null ||
            isSettingsScreenOpen ||
            isLibrarySheetOpen ||
            isTabSwitcherOpen ||
            isOverflowMenuOpen ||
            isSiteInfoSheetOpen ||
            tabSnapshot.isFullscreen ||
            tabSnapshot.readerArticle != null ||
            tabSnapshot.findInPageState != null ||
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
            userPreferences = appContainer.currentPreferences.value,
            tabSwitcherSegment = tabManager.state.value.activeSessionType,
        ),
    )
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    // RAM-only: permintaan yang sedang menunggu hasil ACTION_CREATE_DOCUMENT (API 26–28).
    private var awaitingSafDownload: DownloadRequest? = null
    private val _safDocumentRequests = MutableSharedFlow<DownloadRequest>(extraBufferCapacity = 1)
    val safDocumentRequests: SharedFlow<DownloadRequest> = _safDocumentRequests.asSharedFlow()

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
            appContainer.currentPreferences.collect { prefs ->
                _uiState.update { it.copy(userPreferences = prefs) }
            }
        }

        viewModelScope.launch {
            appContainer.dataRepository.observeBookmarks().collect { bookmarks ->
                _uiState.update { current ->
                    current.copy(
                        bookmarks = bookmarks,
                        isCurrentPageBookmarked = computeIsBookmarked(current.tabSnapshot, bookmarks),
                    )
                }
            }
        }

        viewModelScope.launch {
            appContainer.dataRepository.observeRecentHistory().collect { history ->
                _uiState.update { it.copy(historyEntries = history) }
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
                            isCurrentPageBookmarked = computeIsBookmarked(tabSnap, current.bookmarks),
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
        viewModelScope.launch {
            appContainer.downloadManager.items.collect { downloads ->
                _uiState.update { it.copy(downloads = downloads) }
            }
        }
        viewModelScope.launch {
            appContainer.downloadManager.terminalEvents.collect { event ->
                val messageResId = when (event.status) {
                    DownloadStatus.SUCCESS -> R.string.snackbar_download_success
                    DownloadStatus.CANCELLED -> R.string.snackbar_download_cancelled
                    DownloadStatus.FAILED -> when (event.failureReason) {
                        DownloadFailureReason.UNSUPPORTED_LINK ->
                            R.string.snackbar_download_unsupported_link
                        DownloadFailureReason.INSECURE_HTTP ->
                            R.string.snackbar_download_failed_http
                        DownloadFailureReason.REDIRECT_BLOCKED ->
                            R.string.snackbar_download_failed_redirect
                        DownloadFailureReason.TOO_LARGE ->
                            R.string.snackbar_download_failed_too_large
                        DownloadFailureReason.STORAGE ->
                            R.string.snackbar_download_failed_storage
                        DownloadFailureReason.NETWORK, null ->
                            R.string.snackbar_download_failed_network
                    }
                    DownloadStatus.RUNNING -> R.string.snackbar_download_started
                }
                emitSnackbar(messageResId)
            }
        }
        viewModelScope.launch {
            tabManager.state
                .map { it.activeTabId }
                .distinctUntilChanged()
                .flatMapLatest { tabManager.activeSession.state }
                .map { it.downloadNotice }
                .distinctUntilChanged()
                .collect { notice ->
                    if (notice == null) return@collect
                    if (notice == DownloadNotice.UNSUPPORTED_LINK) {
                        emitSnackbar(R.string.snackbar_download_unsupported_link)
                    }
                    tabManager.activeSession.consumeDownloadNotice()
                }
        }
        viewModelScope.launch {
            tabManager.state
                .map { it.activeTabId }
                .distinctUntilChanged()
                .flatMapLatest { tabManager.activeSession.state }
                .map { it.readerModeError }
                .distinctUntilChanged()
                .collect { error ->
                    if (error == null) return@collect
                    val messageResId = when (error) {
                        ReaderModeError.JS_DISABLED -> R.string.snackbar_reader_requires_js
                        ReaderModeError.UNSUPPORTED_PAGE -> R.string.snackbar_reader_unavailable
                    }
                    emitSnackbar(messageResId)
                    tabManager.activeSession.consumeReaderModeError()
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
        if (focused) {
            // Hanya satu kolom teks aktif: tutup Find in Page saat Omnibox mengambil fokus.
            activeTabSession.closeFindInPage()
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

    fun handleIncomingIntentUrl(url: String) {
        _uiState.update {
            it.copy(
                isClearDataDialogOpen = false,
                isSettingsScreenOpen = false,
                isLibrarySheetOpen = false,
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

    fun toggleCurrentPageBookmark() {
        val current = _uiState.value
        val snapshot = current.tabSnapshot
        if (snapshot.isOnStartPage || snapshot.currentUrl.isBlank()) {
            emitSnackbar(R.string.snackbar_bookmark_invalid)
            return
        }
        val cleanUrl = UrlSanitizer.sanitizeIncomingExternalUrl(snapshot.currentUrl)
        if (cleanUrl == null) {
            emitSnackbar(R.string.snackbar_bookmark_invalid)
            return
        }

        if (current.isCurrentPageBookmarked) {
            viewModelScope.launch(appContainer.dispatchers.io) {
                appContainer.dataRepository.removeBookmarkByUrl(cleanUrl)
            }
            emitSnackbar(R.string.snackbar_bookmark_removed)
        } else {
            val title = snapshot.title.ifBlank { snapshot.displayHost }
            val nowMillis = System.currentTimeMillis()
            viewModelScope.launch(appContainer.dispatchers.io) {
                appContainer.dataRepository.addOrUpdateBookmark(
                    rawUrl = cleanUrl,
                    rawTitle = title,
                    nowMillis = nowMillis,
                )
            }
            emitSnackbar(R.string.snackbar_bookmark_saved)
        }
    }

    fun openLibrarySheet(segment: LibrarySegment = LibrarySegment.BOOKMARKS) {
        _uiState.update {
            it.copy(
                isLibrarySheetOpen = true,
                librarySegment = segment,
                isOverflowMenuOpen = false,
                isSiteInfoSheetOpen = false,
                isTabSwitcherOpen = false,
                isOmniboxFocused = false,
            )
        }
    }

    fun closeLibrarySheet() {
        _uiState.update { it.copy(isLibrarySheetOpen = false) }
    }

    fun selectLibrarySegment(segment: LibrarySegment) {
        _uiState.update { it.copy(librarySegment = segment) }
    }

    fun openUrlFromLibrary(url: String) {
        _uiState.update {
            it.copy(
                isLibrarySheetOpen = false,
                isOmniboxFocused = false,
                isOverflowMenuOpen = false,
            )
        }
        activeTabSession.loadUrlDirect(url)
    }

    fun deleteBookmark(id: Long) {
        viewModelScope.launch(appContainer.dispatchers.io) {
            appContainer.dataRepository.removeBookmarkById(id)
        }
    }

    fun deleteHistoryEntry(id: Long) {
        viewModelScope.launch(appContainer.dispatchers.io) {
            appContainer.dataRepository.removeHistoryEntry(id)
        }
    }

    fun openSettingsScreen() {
        _uiState.update {
            it.copy(
                isSettingsScreenOpen = true,
                isOverflowMenuOpen = false,
                isSiteInfoSheetOpen = false,
                isTabSwitcherOpen = false,
                isLibrarySheetOpen = false,
                isOmniboxFocused = false,
            )
        }
    }

    fun closeSettingsScreen() {
        _uiState.update { it.copy(isSettingsScreenOpen = false) }
    }

    fun openClearDataDialog() {
        _uiState.update {
            it.copy(
                isClearDataDialogOpen = true,
                isOverflowMenuOpen = false,
                isSiteInfoSheetOpen = false,
            )
        }
    }

    fun closeClearDataDialog() {
        _uiState.update { it.copy(isClearDataDialogOpen = false) }
    }

    fun confirmClearBrowsingData(options: ClearBrowsingDataOptions) {
        _uiState.update { current ->
            current.copy(
                isClearDataDialogOpen = false,
                isTabSwitcherOpen = if (options.clearPrivateTabs) false else current.isTabSwitcherOpen,
                tabSwitcherSegment = if (options.clearPrivateTabs) {
                    SessionType.NORMAL
                } else {
                    current.tabSwitcherSegment
                },
            )
        }
        viewModelScope.launch {
            appContainer.clearBrowsingData(options)
            emitSnackbar(R.string.snackbar_data_cleared)
        }
    }

    fun confirmPendingDownload() {
        val request = _uiState.value.tabSnapshot.pendingDownload ?: return
        activeTabSession.consumePendingDownload()
        _uiState.update { it.copy(isOverflowMenuOpen = false) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appContainer.startDownload(request)
            emitSnackbar(R.string.snackbar_download_started)
        } else {
            // API 26–28: wajib SAF ACTION_CREATE_DOCUMENT dari Activity (nol izin storage).
            awaitingSafDownload = request
            _safDocumentRequests.tryEmit(request)
        }
    }

    fun dismissPendingDownload() {
        activeTabSession.consumePendingDownload()
    }

    fun onSafDocumentCreated(uri: Uri?) {
        val request = awaitingSafDownload
        awaitingSafDownload = null
        if (request == null) return
        if (uri == null) {
            emitSnackbar(R.string.snackbar_download_picker_cancelled)
            return
        }
        appContainer.startDownload(request, uri)
        emitSnackbar(R.string.snackbar_download_started)
    }

    fun cancelActiveDownload(id: String) {
        appContainer.downloadManager.cancelDownload(id)
    }

    fun clearCompletedDownloads() {
        appContainer.downloadManager.clearCompleted()
    }

    fun setThemePreference(theme: AppThemePreference) {
        viewModelScope.launch(appContainer.dispatchers.io) {
            appContainer.preferencesRepository.setTheme(theme)
        }
    }

    fun setDynamicColorEnabled(enabled: Boolean) {
        viewModelScope.launch(appContainer.dispatchers.io) {
            appContainer.preferencesRepository.setDynamicColorEnabled(enabled)
        }
    }

    fun setToolbarPosition(position: ToolbarPosition) {
        viewModelScope.launch(appContainer.dispatchers.io) {
            appContainer.preferencesRepository.setToolbarPosition(position)
        }
    }

    fun setSearchEngine(preset: SearchEnginePreset) {
        viewModelScope.launch(appContainer.dispatchers.io) {
            appContainer.preferencesRepository.setSearchEngine(preset)
        }
    }

    fun setHttpsFirstEnabled(enabled: Boolean) {
        viewModelScope.launch(appContainer.dispatchers.io) {
            appContainer.preferencesRepository.setHttpsFirstEnabled(enabled)
        }
    }

    fun setStrictLocalHttpConfirm(enabled: Boolean) {
        viewModelScope.launch(appContainer.dispatchers.io) {
            appContainer.preferencesRepository.setStrictLocalHttpConfirm(enabled)
        }
    }

    fun setShieldEnabledGlobally(enabled: Boolean) {
        viewModelScope.launch(appContainer.dispatchers.io) {
            appContainer.preferencesRepository.setShieldEnabledGlobally(enabled)
        }
    }

    fun setThirdPartyCookiesBlocked(blocked: Boolean) {
        viewModelScope.launch(appContainer.dispatchers.io) {
            appContainer.preferencesRepository.setThirdPartyCookiesBlocked(blocked)
        }
    }

    fun setJavaScriptEnabled(enabled: Boolean) {
        viewModelScope.launch(appContainer.dispatchers.io) {
            appContainer.preferencesRepository.setJavaScriptEnabled(enabled)
        }
    }

    fun setSafeBrowsingEnabled(enabled: Boolean) {
        viewModelScope.launch(appContainer.dispatchers.io) {
            appContainer.preferencesRepository.setSafeBrowsingEnabled(enabled)
        }
    }

    fun setStripTrackingParamsOnShare(strip: Boolean) {
        viewModelScope.launch(appContainer.dispatchers.io) {
            appContainer.preferencesRepository.setStripTrackingParamsOnShare(strip)
        }
    }

    fun resetSettingsToDefaults() {
        viewModelScope.launch(appContainer.dispatchers.io) {
            appContainer.preferencesRepository.resetToDefaults()
            emitSnackbar(R.string.snackbar_settings_reset)
        }
    }

    fun prepareUrlForCopyOrShare(): String? {
        val current = _uiState.value
        val snapshot = current.tabSnapshot
        if (snapshot.isOnStartPage || snapshot.currentUrl.isBlank()) {
            emitSnackbar(R.string.snackbar_url_not_shareable)
            return null
        }
        val validated = UrlSanitizer.sanitizeIncomingExternalUrl(snapshot.currentUrl)
        if (validated == null) {
            emitSnackbar(R.string.snackbar_url_not_shareable)
            return null
        }
        return if (current.userPreferences.stripTrackingParamsOnShare) {
            UrlSanitizer.stripCommonTrackingParams(validated)
        } else {
            validated
        }
    }

    fun notifyUrlCopied() {
        val stripped = _uiState.value.userPreferences.stripTrackingParamsOnShare
        emitSnackbar(
            if (stripped) R.string.snackbar_url_copied else R.string.snackbar_url_copied_raw,
        )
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
     * Prioritas Back (Fase 5A-1):
     * 1 ClearDataDialog -> 2 DownloadConfirmDialog -> 3 Settings -> 4 Library ->
     * 5 TabSwitcher -> 6 OverflowMenu ->
     * 6 SiteInfoSheet -> 7 FullscreenVideo -> 8 ReaderMode -> 9 ExternalApp ->
     * 10 Permission -> 11 FindInPage -> 12 BlockedBanner -> 13 Omnibox ->
     * 14 WebView goBack -> 15 StartPage -> 16 false (Predictive Back exit).
     */
    fun handleBackPressed(): Boolean {
        val current = _uiState.value
        val snapshot = current.tabSnapshot
        val session = activeTabSession

        if (current.isClearDataDialogOpen) {
            closeClearDataDialog()
            return true
        }
        if (snapshot.pendingDownload != null) {
            session.consumePendingDownload()
            return true
        }
        if (current.isSettingsScreenOpen) {
            closeSettingsScreen()
            return true
        }
        if (current.isLibrarySheetOpen) {
            closeLibrarySheet()
            return true
        }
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
        if (snapshot.isFullscreen) {
            session.exitFullscreen()
            return true
        }
        if (snapshot.readerArticle != null) {
            session.closeReaderMode()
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
        if (snapshot.findInPageState != null) {
            session.closeFindInPage()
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

    private fun computeIsBookmarked(
        snapshot: TabNavigationSnapshot,
        bookmarks: List<BookmarkEntity>,
    ): Boolean {
        if (snapshot.isOnStartPage || snapshot.currentUrl.isBlank()) return false
        val cleanUrl = UrlSanitizer.sanitizeIncomingExternalUrl(snapshot.currentUrl) ?: return false
        return bookmarks.any { it.url == cleanUrl }
    }

    private fun emitSnackbar(@StringRes messageResId: Int) {
        // Dibuat di luar lambda update agar retry CAS tidak menghasilkan id berbeda.
        val event = BrowserSnackbarEvent(messageResId = messageResId)
        _uiState.update { it.copy(snackbarEvent = event) }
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