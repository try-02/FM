package app.kestrel.browser.engine.webview

import android.content.Context
import android.content.MutableContextWrapper
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import app.kestrel.browser.core.log.KestrelLog
import app.kestrel.browser.core.model.BlockedSchemeReason
import app.kestrel.browser.core.model.ConnectionSecurityState
import app.kestrel.browser.core.model.EngineLoadError
import app.kestrel.browser.core.model.InsecureHttpReason
import app.kestrel.browser.core.model.MalformedUrlReason
import app.kestrel.browser.core.model.NavigationPolicyDecision
import app.kestrel.browser.core.model.OmniboxInputResult
import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.core.model.SslErrorReason
import app.kestrel.browser.core.model.TabId
import app.kestrel.browser.core.model.UrlWarnings
import app.kestrel.browser.core.model.UserPreferences
import app.kestrel.browser.core.url.UrlClassifier
import app.kestrel.browser.core.url.UrlSanitizer
import app.kestrel.browser.engine.contract.BlockedNotice
import app.kestrel.browser.engine.contract.EngineErrorState
import app.kestrel.browser.engine.contract.ExternalAppPrompt
import app.kestrel.browser.engine.contract.HttpWarningChallenge
import app.kestrel.browser.engine.contract.PermissionPrompt
import app.kestrel.browser.engine.contract.SslErrorChallenge
import app.kestrel.browser.engine.contract.TabLifecycleState
import app.kestrel.browser.engine.contract.TabNavigationSnapshot
import app.kestrel.browser.engine.contract.WebTabSession
import app.kestrel.browser.security.PolicyEngine
import app.kestrel.browser.security.shield.ShieldEngine
import app.kestrel.browser.security.shield.ShieldHostStats
import app.kestrel.browser.security.shield.ShieldRuleCategory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Implementasi WebTabSession berbasis Android System WebView + Kestrel Shield + Persistensi Fase 4:
 * - Memakai search engine & preferensi aktif secara live tanpa perlu restart.
 * - Mencatat riwayat kunjungan & pengecualian Shield persisten HANYA untuk SessionType.NORMAL
 *   (double-guard di atas guard BrowserDataRepository).
 * - clearInMemoryWebStateForNormal() bersifat NO-OP ketat untuk SessionType.PRIVATE.
 */
class WebViewTabSession(
    applicationContext: Context,
    override val tabId: TabId,
    override val sessionType: SessionType,
    private val policyEngine: PolicyEngine,
    private val profileManager: ProfileManager,
    private val shieldEngine: ShieldEngine,
    private val searchTemplateProvider: () -> String = { UrlClassifier.DEFAULT_SEARCH_TEMPLATE },
    private val preferencesProvider: () -> UserPreferences = { UserPreferences() },
    private val onPageVisitedForHistory: ((sessionType: SessionType, url: String, title: String) -> Unit)? = null,
    private val onNormalSiteShieldChanged: ((host: String, paused: Boolean) -> Unit)? = null,
    private val onOpenNewTabRequested: ((url: String, sessionType: SessionType) -> Unit)? = null,
) : WebTabSession {

    private val appContext = applicationContext.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val initialProfileIsolated: Boolean = when (sessionType) {
        SessionType.NORMAL -> true
        SessionType.PRIVATE -> profileManager.isMultiProfileSupported()
    }

    @Volatile
    private var _lifecycleState: TabLifecycleState = TabLifecycleState.ACTIVE
    override val lifecycleState: TabLifecycleState
        get() = _lifecycleState

    private val _state = MutableStateFlow(
        TabNavigationSnapshot(
            tabId = tabId,
            sessionType = sessionType,
            lifecycleState = TabLifecycleState.ACTIVE,
            isPrivateProfileIsolated = initialProfileIsolated,
            isOnStartPage = true,
            isShieldActiveForSite = shieldEngine.isEnabledGlobally,
        ),
    )
    override val state: StateFlow<TabNavigationSnapshot> = _state.asStateFlow()

    private val shieldStatsLock = Any()
    private var blockedTrackerCount = 0
    private val blockedHostsSet = LinkedHashSet<String>()

    private var webView: WebView? = null
    private var contextWrapper: MutableContextWrapper? = null
    private var hostContainer: ViewGroup? = null
    private var hasRegisteredPrivateWebView = false
    private var currentIsProfileIsolated = initialProfileIsolated

    @Volatile
    private var isDestroyed = false
    private var isAttached = false
    private var isResumed = true

    private var lastTargetUrl: String? = null
    private var pendingSslFailingUrl: String? = null
    private var savedNormalWebViewState: Bundle? = null

    private var isPageCommittedInCurrentLoad = false
    private var lastRecordedHistoryUrl: String? = null

    private val clientCallbacks = object : KestrelWebViewClient.Callbacks {
        override fun onNavigationLoadingStarted(
            url: String,
            displayHost: String,
            securityState: ConnectionSecurityState,
            warnings: UrlWarnings,
        ) {
            if (isDestroyed) return
            isPageCommittedInCurrentLoad = false
            lastRecordedHistoryUrl = null
            val shieldActive = computeShieldActiveForUrl(url)
            _state.update { current ->
                if (current.pendingSslError != null ||
                    current.pendingHttpWarning != null ||
                    current.loadError != null
                ) {
                    current
                } else {
                    current.copy(
                        isOnStartPage = false,
                        currentUrl = url,
                        displayHost = displayHost,
                        isLoading = true,
                        securityState = securityState,
                        urlWarnings = warnings,
                        isShieldActiveForSite = shieldActive,
                        isRendererDead = false,
                    )
                }
            }
        }

        override fun onNavigationCommitted(
            url: String,
            displayHost: String,
            securityState: ConnectionSecurityState,
            warnings: UrlWarnings,
            canGoBack: Boolean,
            canGoForward: Boolean,
        ) {
            if (isDestroyed) return
            val shieldActive = computeShieldActiveForUrl(url)
            val snapshotBeforeUpdate = _state.value
            val hasBlockingInterstitial = snapshotBeforeUpdate.pendingSslError != null ||
                snapshotBeforeUpdate.pendingHttpWarning != null ||
                snapshotBeforeUpdate.loadError != null

            var shouldRecordVisit = false
            val titleForHistory = snapshotBeforeUpdate.title
            if (!hasBlockingInterstitial) {
                isPageCommittedInCurrentLoad = true
                shouldRecordVisit = sessionType == SessionType.NORMAL &&
                    lastRecordedHistoryUrl != url &&
                    UrlSanitizer.sanitizeIncomingExternalUrl(url) != null
                if (shouldRecordVisit) {
                    lastRecordedHistoryUrl = url
                }
            }

            _state.update { current ->
                if (current.pendingSslError != null ||
                    current.pendingHttpWarning != null ||
                    current.loadError != null
                ) {
                    current.copy(
                        isLoading = false,
                        progress = 100,
                        canGoBack = canGoBack,
                        canGoForward = canGoForward,
                    )
                } else {
                    current.copy(
                        isOnStartPage = false,
                        currentUrl = url,
                        displayHost = displayHost,
                        isLoading = false,
                        progress = 100,
                        canGoBack = canGoBack,
                        canGoForward = canGoForward,
                        securityState = securityState,
                        urlWarnings = warnings,
                        isShieldActiveForSite = shieldActive,
                    )
                }
            }

            if (shouldRecordVisit) {
                onPageVisitedForHistory?.invoke(sessionType, url, titleForHistory)
            }
        }

        override fun onHistoryStateUpdated(
            url: String?,
            displayHost: String?,
            canGoBack: Boolean,
            canGoForward: Boolean,
        ) {
            if (isDestroyed) return
            _state.update { current ->
                if (current.isOnStartPage) {
                    current.copy(canGoBack = canGoBack, canGoForward = false)
                } else {
                    val effectiveUrl = url ?: current.currentUrl
                    current.copy(
                        currentUrl = effectiveUrl,
                        displayHost = displayHost ?: current.displayHost,
                        canGoBack = canGoBack,
                        canGoForward = canGoForward,
                        isShieldActiveForSite = computeShieldActiveForUrl(effectiveUrl),
                    )
                }
            }
        }

        override fun onRequestLoadUpgradedHttps(upgradedHttpsUrl: String) {
            if (isDestroyed) return
            lastTargetUrl = upgradedHttpsUrl
            isPageCommittedInCurrentLoad = false
            lastRecordedHistoryUrl = null
            val parsed = UrlClassifier.parseUrlInfo(upgradedHttpsUrl)
            val shieldActive = computeShieldActiveForUrl(upgradedHttpsUrl)
            _state.update { current ->
                current.copy(
                    isOnStartPage = false,
                    currentUrl = upgradedHttpsUrl,
                    displayHost = parsed?.displayHost ?: current.displayHost,
                    isLoading = true,
                    progress = 15,
                    securityState = ConnectionSecurityState.SECURE_HTTPS,
                    urlWarnings = parsed?.warnings ?: current.urlWarnings,
                    isShieldActiveForSite = shieldActive,
                )
            }
            loadUrlWithOptionalHeaders(webView, upgradedHttpsUrl)
        }

        override fun onRequireInsecureHttpConfirmation(
            httpUrl: String,
            host: String,
            reason: InsecureHttpReason,
        ) {
            if (isDestroyed) return
            chromeClient.denyAndClearAllPendingPermissions()
            isPageCommittedInCurrentLoad = false
            lastRecordedHistoryUrl = null
            lastTargetUrl = httpUrl
            _state.update { current ->
                current.copy(
                    isOnStartPage = false,
                    currentUrl = httpUrl,
                    displayHost = host,
                    isLoading = false,
                    progress = 0,
                    securityState = ConnectionSecurityState.INSECURE_HTTP,
                    isShieldActiveForSite = computeShieldActiveForUrl(httpUrl),
                    pendingHttpWarning = HttpWarningChallenge(
                        httpUrl = httpUrl,
                        host = host,
                        reason = reason,
                    ),
                    pendingSslError = null,
                    loadError = null,
                )
            }
        }

        override fun onRequireSslConfirmation(
            hostPortKey: String,
            host: String,
            failingHttpsUrl: String,
            reason: SslErrorReason,
        ) {
            if (isDestroyed) return
            chromeClient.denyAndClearAllPendingPermissions()
            isPageCommittedInCurrentLoad = false
            lastRecordedHistoryUrl = null
            pendingSslFailingUrl = failingHttpsUrl
            lastTargetUrl = failingHttpsUrl
            _state.update { current ->
                current.copy(
                    isOnStartPage = false,
                    currentUrl = failingHttpsUrl,
                    displayHost = host,
                    isLoading = false,
                    progress = 0,
                    securityState = ConnectionSecurityState.SSL_ERROR_BLOCKED,
                    isShieldActiveForSite = computeShieldActiveForUrl(failingHttpsUrl),
                    pendingSslError = SslErrorChallenge(
                        hostPortKey = hostPortKey,
                        host = host,
                        reason = reason,
                    ),
                    pendingHttpWarning = null,
                    loadError = null,
                )
            }
        }

        override fun onSslBypassConfirmedForActivePage(host: String) {
            if (isDestroyed) return
            _state.update { current ->
                current.copy(
                    displayHost = host,
                    securityState = ConnectionSecurityState.SSL_BYPASS_ACTIVE,
                )
            }
        }

        override fun onRequireExternalAppConfirmation(
            rawUri: String,
            scheme: String,
            displayTarget: String,
        ) {
            if (isDestroyed) return
            _state.update { current ->
                current.copy(
                    isLoading = false,
                    pendingExternalApp = ExternalAppPrompt(
                        rawUri = rawUri,
                        scheme = scheme,
                        displayTarget = displayTarget,
                    ),
                )
            }
        }

        override fun onSchemeBlocked(scheme: String, reason: BlockedSchemeReason) {
            if (isDestroyed) return
            _state.update { current ->
                current.copy(
                    isLoading = false,
                    blockedNotice = BlockedNotice.SchemeBlocked(scheme, reason),
                )
            }
        }

        override fun onMalformedRejected(reason: MalformedUrlReason) {
            if (isDestroyed) return
            _state.update { current ->
                current.copy(
                    isLoading = false,
                    blockedNotice = BlockedNotice.MalformedRejected(reason),
                )
            }
        }

        override fun onMainFrameLoadError(
            error: EngineLoadError,
            failingUrl: String?,
            displayHost: String,
            canRetry: Boolean,
        ) {
            if (isDestroyed) return
            chromeClient.denyAndClearAllPendingPermissions()
            isPageCommittedInCurrentLoad = false
            if (failingUrl != null) {
                lastTargetUrl = failingUrl
            }
            _state.update { current ->
                current.copy(
                    isOnStartPage = false,
                    currentUrl = failingUrl ?: current.currentUrl,
                    displayHost = displayHost.ifEmpty { current.displayHost },
                    isLoading = false,
                    progress = 0,
                    loadError = EngineErrorState(
                        error = error,
                        failingUrl = failingUrl,
                        displayHost = displayHost.ifEmpty { current.displayHost },
                        canRetry = canRetry,
                    ),
                    pendingSslError = null,
                    pendingHttpWarning = null,
                )
            }
        }

        override fun onSafeBrowsingBlocked(failingUrl: String?, displayHost: String) {
            if (isDestroyed) return
            chromeClient.denyAndClearAllPendingPermissions()
            isPageCommittedInCurrentLoad = false
            _state.update { current ->
                current.copy(
                    isOnStartPage = false,
                    currentUrl = failingUrl ?: current.currentUrl,
                    displayHost = displayHost.ifEmpty { current.displayHost },
                    isLoading = false,
                    progress = 0,
                    securityState = ConnectionSecurityState.SAFE_BROWSING_BLOCKED,
                    loadError = EngineErrorState(
                        error = EngineLoadError.BLOCKED_POLICY,
                        failingUrl = failingUrl,
                        displayHost = displayHost.ifEmpty { current.displayHost },
                        canRetry = false,
                    ),
                    pendingSslError = null,
                    pendingHttpWarning = null,
                )
            }
        }

        override fun onRendererProcessGone(didCrash: Boolean) {
            if (isDestroyed) return
            chromeClient.denyAndClearAllPendingPermissions()
            isPageCommittedInCurrentLoad = false
            lastRecordedHistoryUrl = null
            savedNormalWebViewState = null
            teardownWebViewInstance()
            val currentState = _state.value
            _state.update {
                it.copy(
                    isLoading = false,
                    progress = 0,
                    isRendererDead = true,
                    loadError = EngineErrorState(
                        error = EngineLoadError.RENDERER_CRASHED,
                        failingUrl = lastTargetUrl ?: currentState.currentUrl.takeIf { url -> url.isNotBlank() },
                        displayHost = currentState.displayHost,
                        canRetry = true,
                    ),
                )
            }
        }

        override fun onTrackerBlocked(matchedDomain: String, category: ShieldRuleCategory) {
            if (isDestroyed) return
            val updatedStats = synchronized(shieldStatsLock) {
                blockedTrackerCount += 1
                if (blockedHostsSet.size < ShieldHostStats.MAX_DISPLAY_HOSTS) {
                    blockedHostsSet.add(matchedDomain)
                }
                ShieldHostStats(
                    blockedCount = blockedTrackerCount,
                    blockedHosts = blockedHostsSet.toList(),
                )
            }
            _state.update { current ->
                if (current.isOnStartPage) current else current.copy(shieldStats = updatedStats)
            }
        }

        override fun onResetShieldStats() {
            resetShieldStatsInternal()
        }
    }

    private val chromeCallbacks = object : KestrelWebChromeClient.Callbacks {
        override fun onProgressChanged(progress: Int) {
            if (isDestroyed) return
            _state.update { current ->
                if (current.isOnStartPage) current else current.copy(progress = progress)
            }
        }

        override fun onTitleReceived(title: String) {
            if (isDestroyed) return
            val snapshotBeforeUpdate = _state.value
            if (snapshotBeforeUpdate.isOnStartPage) return

            val spaCommittedUrl: String? = if (isPageCommittedInCurrentLoad &&
                sessionType == SessionType.NORMAL &&
                snapshotBeforeUpdate.pendingSslError == null &&
                snapshotBeforeUpdate.pendingHttpWarning == null &&
                snapshotBeforeUpdate.loadError == null &&
                snapshotBeforeUpdate.currentUrl != lastRecordedHistoryUrl &&
                UrlSanitizer.sanitizeIncomingExternalUrl(snapshotBeforeUpdate.currentUrl) != null
            ) {
                // Tangkap navigasi SPA (doUpdateVisitedHistory -> onReceivedTitle) tanpa double-count.
                lastRecordedHistoryUrl = snapshotBeforeUpdate.currentUrl
                snapshotBeforeUpdate.currentUrl
            } else {
                null
            }

            _state.update { current ->
                if (current.isOnStartPage) current else current.copy(title = title)
            }

            spaCommittedUrl?.let { url ->
                onPageVisitedForHistory?.invoke(sessionType, url, title)
            }
        }

        override fun onPermissionPromptChanged(prompt: PermissionPrompt?) {
            if (isDestroyed) return
            _state.update { it.copy(pendingPermission = prompt) }
        }
    }

    private val webViewClient = KestrelWebViewClient(
        sessionType = sessionType,
        policyEngine = policyEngine,
        shieldEngine = shieldEngine,
        callbacks = clientCallbacks,
    )

    private val chromeClient = KestrelWebChromeClient(
        callbacks = chromeCallbacks,
        isSessionAttachedAndActive = {
            !isDestroyed &&
                isAttached &&
                isResumed &&
                _lifecycleState == TabLifecycleState.ACTIVE &&
                !_state.value.isOnStartPage &&
                !_state.value.isRendererDead
        },
        onOpenNewTabRequested = { safeUrl ->
            onOpenNewTabRequested?.invoke(safeUrl, sessionType)
        },
    )

    override fun loadInput(rawInput: String) {
        runOnMain {
            if (isDestroyed) return@runOnMain
            val searchTemplate = searchTemplateProvider()
            when (val result = UrlClassifier.classifyOmniboxInput(rawInput, searchTemplate)) {
                OmniboxInputResult.Empty -> Unit
                OmniboxInputResult.Blank -> loadUrlDirectInternal("about:blank")
                is OmniboxInputResult.Navigate -> loadUrlDirectInternal(result.url)
                is OmniboxInputResult.Search -> loadUrlDirectInternal(result.searchUrl)
                is OmniboxInputResult.BlockedScheme -> {
                    _state.update {
                        it.copy(
                            blockedNotice = BlockedNotice.SchemeBlocked(
                                scheme = result.scheme,
                                reason = BlockedSchemeReason.DANGEROUS_WEB_SCHEME,
                            ),
                        )
                    }
                }
                is OmniboxInputResult.ExternalAppUri -> loadUrlDirectInternal(result.rawUri)
                is OmniboxInputResult.Invalid -> {
                    _state.update {
                        it.copy(blockedNotice = BlockedNotice.MalformedRejected(result.reason))
                    }
                }
            }
        }
    }

    override fun loadUrlDirect(url: String) {
        runOnMain {
            loadUrlDirectInternal(url)
        }
    }

    override fun reload() {
        runOnMain {
            reloadInternal()
        }
    }

    override fun stopLoading() {
        runOnMain {
            if (isDestroyed) return@runOnMain
            webView?.stopLoading()
            _state.update { it.copy(isLoading = false) }
        }
    }

    override fun goBack(): Boolean {
        if (!isMainThread()) {
            KestrelLog.w(TAG) { "goBack() called off main thread; ignored" }
            return false
        }
        if (isDestroyed) return false

        val current = _state.value
        if (current.pendingSslError != null) {
            cancelSslErrorInternal()
            return true
        }
        if (current.pendingHttpWarning != null) {
            cancelInsecureHttpInternal()
            return true
        }

        val wv = webView
        if (!current.isOnStartPage && wv != null && wv.canGoBack()) {
            chromeClient.denyAndClearAllPendingPermissions()
            _state.update {
                it.copy(
                    loadError = null,
                    blockedNotice = null,
                    pendingExternalApp = null,
                )
            }
            wv.goBack()
            return true
        }
        return false
    }

    override fun goForward(): Boolean {
        if (!isMainThread()) {
            KestrelLog.w(TAG) { "goForward() called off main thread; ignored" }
            return false
        }
        if (isDestroyed) return false

        val wv = webView ?: return false
        if (!_state.value.isOnStartPage && wv.canGoForward()) {
            chromeClient.denyAndClearAllPendingPermissions()
            _state.update {
                it.copy(
                    loadError = null,
                    blockedNotice = null,
                    pendingExternalApp = null,
                )
            }
            wv.goForward()
            return true
        }
        return false
    }

    override fun goToStartPage() {
        runOnMain {
            goToStartPageInternal()
        }
    }

    override fun setShieldEnabledForCurrentSite(enabled: Boolean) {
        runOnMain {
            if (isDestroyed) return@runOnMain
            val current = _state.value
            if (current.isOnStartPage) return@runOnMain
            val url = current.currentUrl.takeIf { it.isNotBlank() } ?: lastTargetUrl ?: return@runOnMain
            val host = UrlClassifier.parseUrlInfo(url)?.host ?: return@runOnMain

            val paused = !enabled
            shieldEngine.setSiteAllowlisted(
                sessionType = sessionType,
                host = host,
                allowed = paused,
            )
            if (sessionType == SessionType.NORMAL) {
                onNormalSiteShieldChanged?.invoke(host, paused)
            }
            _state.update {
                it.copy(isShieldActiveForSite = computeShieldActiveForUrl(url))
            }
            reloadInternal()
        }
    }

    override fun applyPreferences(
        javaScriptEnabled: Boolean,
        thirdPartyCookiesBlocked: Boolean,
        safeBrowsingEnabled: Boolean,
    ) {
        runOnMain {
            if (isDestroyed) return@runOnMain
            webView?.let { wv ->
                WebViewFactory.applyDynamicPreferences(
                    webView = wv,
                    sessionType = sessionType,
                    isProfileIsolated = currentIsProfileIsolated,
                    profileManager = profileManager,
                    javaScriptEnabled = javaScriptEnabled,
                    thirdPartyCookiesBlocked = thirdPartyCookiesBlocked,
                    safeBrowsingEnabled = safeBrowsingEnabled,
                )
            }
            _state.update { current ->
                current.copy(
                    isShieldActiveForSite = if (current.isOnStartPage) {
                        shieldEngine.isEnabledGlobally
                    } else {
                        computeShieldActiveForUrl(current.currentUrl)
                    },
                )
            }
        }
    }

    override fun clearInMemoryWebStateForNormal() {
        runOnMain {
            if (isDestroyed || sessionType != SessionType.NORMAL) return@runOnMain
            savedNormalWebViewState = null
            webView?.let { wv ->
                try {
                    wv.clearCache(true)
                    wv.clearFormData()
                    wv.clearHistory()
                } catch (t: Throwable) {
                    KestrelLog.w(TAG, t) { "Failed clearing in-memory NORMAL WebView state" }
                }
            }
            _state.update { current ->
                current.copy(
                    canGoBack = webView?.canGoBack() ?: false,
                    canGoForward = webView?.canGoForward() ?: false,
                )
            }
        }
    }

    override fun proceedPastSslError() {
        runOnMain {
            if (isDestroyed) return@runOnMain
            val challenge = _state.value.pendingSslError ?: return@runOnMain
            val targetUrl = pendingSslFailingUrl ?: lastTargetUrl ?: return@runOnMain

            val granted = policyEngine.sslTrustPolicy.grantSessionBypass(sessionType, challenge.hostPortKey)
            if (!granted) return@runOnMain

            pendingSslFailingUrl = null
            _state.update {
                it.copy(
                    pendingSslError = null,
                    loadError = null,
                    securityState = ConnectionSecurityState.SSL_BYPASS_ACTIVE,
                )
            }
            loadUrlDirectInternal(targetUrl)
        }
    }

    override fun cancelSslError() {
        runOnMain {
            cancelSslErrorInternal()
        }
    }

    override fun proceedInsecureHttp() {
        runOnMain {
            if (isDestroyed) return@runOnMain
            val challenge = _state.value.pendingHttpWarning ?: return@runOnMain
            val hostPortKey = UrlSanitizer.extractHostPortKey(challenge.httpUrl) ?: return@runOnMain

            val allowed = policyEngine.allowHttpForSession(sessionType, hostPortKey)
            if (!allowed) return@runOnMain

            _state.update {
                it.copy(
                    pendingHttpWarning = null,
                    loadError = null,
                    securityState = ConnectionSecurityState.INSECURE_HTTP,
                )
            }
            loadUrlDirectInternal(challenge.httpUrl)
        }
    }

    override fun cancelInsecureHttp() {
        runOnMain {
            cancelInsecureHttpInternal()
        }
    }

    override fun resolvePermission(promptId: String, granted: Boolean) {
        runOnMain {
            if (isDestroyed) return@runOnMain
            chromeClient.resolvePermission(promptId, granted)
        }
    }

    override fun dismissExternalAppPrompt() {
        runOnMain {
            if (isDestroyed) return@runOnMain
            _state.update { it.copy(pendingExternalApp = null) }
        }
    }

    override fun dismissBlockedNotice() {
        runOnMain {
            if (isDestroyed) return@runOnMain
            _state.update { it.copy(blockedNotice = null) }
        }
    }

    override fun recoverFromRendererCrash() {
        runOnMain {
            recoverFromRendererCrashInternal()
        }
    }

    override fun attachToHost(container: ViewGroup) {
        runOnMain {
            if (isDestroyed) return@runOnMain
            hostContainer = container
            isAttached = true

            if (_lifecycleState == TabLifecycleState.DISCARDED) {
                restoreIfDiscardedInternal()
            }

            val current = _state.value
            if (webView == null && !current.isOnStartPage && !current.isRendererDead) {
                ensureWebView()
            }

            webView?.let { wv ->
                contextWrapper?.baseContext = container.context
                if (wv.parent !== container) {
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    container.addView(
                        wv,
                        ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                }
                if (isResumed && !current.isOnStartPage) {
                    wv.onResume()
                }
            }
        }
    }

    override fun detachFromHost() {
        runOnMain {
            if (isDestroyed) return@runOnMain
            isAttached = false
            chromeClient.denyAndClearAllPendingPermissions()
            webView?.let { wv ->
                wv.onPause()
                (wv.parent as? ViewGroup)?.removeView(wv)
            }
            contextWrapper?.baseContext = appContext
            hostContainer = null
        }
    }

    override fun onPause() {
        runOnMain {
            if (isDestroyed) return@runOnMain
            isResumed = false
            chromeClient.denyAndClearAllPendingPermissions()
            webView?.onPause()
            if (_lifecycleState != TabLifecycleState.DISCARDED) {
                _lifecycleState = TabLifecycleState.WARM
                _state.update { it.copy(lifecycleState = TabLifecycleState.WARM) }
            }
        }
    }

    override fun onResume() {
        runOnMain {
            if (isDestroyed) return@runOnMain
            isResumed = true
            if (_lifecycleState == TabLifecycleState.DISCARDED) {
                restoreIfDiscardedInternal()
            } else {
                _lifecycleState = TabLifecycleState.ACTIVE
                _state.update { it.copy(lifecycleState = TabLifecycleState.ACTIVE) }
            }
            if (isAttached && !_state.value.isOnStartPage && !_state.value.isRendererDead) {
                webView?.onResume()
            }
        }
    }

    override fun suspendToDiscarded() {
        runOnMain {
            if (isDestroyed || _lifecycleState == TabLifecycleState.DISCARDED) return@runOnMain
            chromeClient.denyAndClearAllPendingPermissions()
            webViewClient.clearPendingStateForStartPage()
            isPageCommittedInCurrentLoad = false

            val wv = webView
            val currentSnapshot = _state.value
            if (sessionType == SessionType.NORMAL &&
                wv != null &&
                !currentSnapshot.isOnStartPage &&
                !currentSnapshot.isRendererDead
            ) {
                val bundle = Bundle()
                val savedList = try {
                    wv.saveState(bundle)
                } catch (t: Throwable) {
                    KestrelLog.w(TAG, t) { "Failed saving NORMAL WebView state in memory" }
                    null
                }
                savedNormalWebViewState = if (savedList != null) bundle else null
            } else {
                savedNormalWebViewState = null
            }

            teardownWebViewInstance()
            _lifecycleState = TabLifecycleState.DISCARDED
            _state.update {
                it.copy(
                    lifecycleState = TabLifecycleState.DISCARDED,
                    isLoading = false,
                    progress = 0,
                )
            }
        }
    }

    override fun restoreIfDiscarded() {
        runOnMain {
            restoreIfDiscardedInternal()
        }
    }

    override fun destroy() {
        runOnMain {
            if (isDestroyed) return@runOnMain
            isDestroyed = true
            isAttached = false
            isResumed = false
            isPageCommittedInCurrentLoad = false
            lastRecordedHistoryUrl = null
            savedNormalWebViewState = null
            resetShieldStatsInternal()
            chromeClient.denyAndClearAllPendingPermissions()
            webViewClient.clearPendingStateForStartPage()
            teardownWebViewInstance()
            hostContainer = null
        }
    }

    private fun reloadInternal() {
        if (isDestroyed) return
        if (_lifecycleState == TabLifecycleState.DISCARDED) {
            restoreIfDiscardedInternal()
            return
        }

        val current = _state.value
        if (current.isOnStartPage) return
        if (current.isRendererDead) {
            recoverFromRendererCrashInternal()
            return
        }

        val target = lastTargetUrl ?: current.currentUrl.takeIf { it.isNotBlank() } ?: return

        if (current.pendingSslError != null || current.pendingHttpWarning != null || current.loadError != null) {
            loadUrlDirectInternal(target)
            return
        }

        isPageCommittedInCurrentLoad = false
        lastRecordedHistoryUrl = null
        chromeClient.denyAndClearAllPendingPermissions()
        webViewClient.prepareUserNavigation(targetUrl = target, originalHttpUrl = null)
        _state.update {
            it.copy(
                isLoading = true,
                progress = 10,
                loadError = null,
                blockedNotice = null,
                isShieldActiveForSite = computeShieldActiveForUrl(target),
            )
        }
        webView?.reload()
    }

    private fun restoreIfDiscardedInternal() {
        if (isDestroyed || _lifecycleState != TabLifecycleState.DISCARDED) return

        val nextState = if (isResumed) TabLifecycleState.ACTIVE else TabLifecycleState.WARM
        _lifecycleState = nextState
        _state.update { it.copy(lifecycleState = nextState) }

        val currentSnapshot = _state.value
        if (currentSnapshot.isOnStartPage) {
            savedNormalWebViewState = null
            return
        }

        val bundle = savedNormalWebViewState
        savedNormalWebViewState = null

        if (sessionType == SessionType.NORMAL &&
            bundle != null &&
            currentSnapshot.pendingSslError == null &&
            currentSnapshot.pendingHttpWarning == null &&
            currentSnapshot.loadError == null
        ) {
            val wv = ensureWebView()
            val restoredList = try {
                wv.restoreState(bundle)
            } catch (t: Throwable) {
                KestrelLog.w(TAG, t) { "Failed restoring NORMAL WebView state bundle" }
                null
            }
            if (restoredList != null) {
                val restoredUrl = currentSnapshot.currentUrl.takeIf { it.isNotBlank() }
                lastTargetUrl = restoredUrl
                isPageCommittedInCurrentLoad = false
                if (restoredUrl != null) {
                    webViewClient.prepareUserNavigation(targetUrl = restoredUrl, originalHttpUrl = null)
                }
                _state.update {
                    it.copy(
                        canGoBack = wv.canGoBack(),
                        canGoForward = wv.canGoForward(),
                        isLoading = true,
                        progress = 15,
                        isShieldActiveForSite = computeShieldActiveForUrl(restoredUrl),
                    )
                }
                return
            }
        }

        val fallbackUrl = lastTargetUrl ?: currentSnapshot.currentUrl.takeIf { it.isNotBlank() }
        if (fallbackUrl != null && UrlSanitizer.sanitizeIncomingExternalUrl(fallbackUrl) != null) {
            loadUrlDirectInternal(fallbackUrl)
        } else {
            goToStartPageInternal()
        }
    }

    private fun loadUrlDirectInternal(url: String) {
        if (isDestroyed) return
        chromeClient.denyAndClearAllPendingPermissions()
        pendingSslFailingUrl = null
        savedNormalWebViewState = null
        isPageCommittedInCurrentLoad = false
        lastRecordedHistoryUrl = null

        if (_lifecycleState == TabLifecycleState.DISCARDED) {
            _lifecycleState = if (isResumed) TabLifecycleState.ACTIVE else TabLifecycleState.WARM
        }

        when (val decision = policyEngine.evaluateTopLevelNavigation(sessionType, url)) {
            NavigationPolicyDecision.OpenInternalStartPage -> goToStartPageInternal()
            is NavigationPolicyDecision.AllowWebNavigation -> {
                if (_state.value.isRendererDead) {
                    teardownWebViewInstance()
                    _state.update { it.copy(isRendererDead = false) }
                }

                val wv = ensureWebView()
                val targetUrl = decision.url
                lastTargetUrl = targetUrl
                webViewClient.prepareUserNavigation(
                    targetUrl = targetUrl,
                    originalHttpUrl = decision.originalHttpUrl,
                )

                val parsed = UrlClassifier.parseUrlInfo(targetUrl)
                val previewSecurity = when {
                    parsed == null -> ConnectionSecurityState.NEUTRAL_START_PAGE
                    parsed.scheme == "https" -> {
                        val hostPort = UrlSanitizer.toHostPortKey(parsed)
                        if (policyEngine.sslTrustPolicy.shouldBypass(sessionType, hostPort)) {
                            ConnectionSecurityState.SSL_BYPASS_ACTIVE
                        } else {
                            ConnectionSecurityState.SECURE_HTTPS
                        }
                    }
                    else -> ConnectionSecurityState.INSECURE_HTTP
                }

                _state.update { current ->
                    current.copy(
                        lifecycleState = _lifecycleState,
                        isOnStartPage = false,
                        currentUrl = targetUrl,
                        displayHost = parsed?.displayHost.orEmpty(),
                        title = "",
                        progress = 10,
                        isLoading = true,
                        securityState = previewSecurity,
                        urlWarnings = parsed?.warnings ?: UrlWarnings(),
                        isShieldActiveForSite = computeShieldActiveForUrl(targetUrl),
                        pendingSslError = null,
                        pendingHttpWarning = null,
                        pendingExternalApp = null,
                        blockedNotice = null,
                        loadError = null,
                        isRendererDead = false,
                    )
                }

                if (isAttached && isResumed) {
                    wv.onResume()
                }
                loadUrlWithOptionalHeaders(wv, targetUrl)
            }
            is NavigationPolicyDecision.ConfirmInsecureHttp -> {
                lastTargetUrl = decision.httpUrl
                _state.update { current ->
                    current.copy(
                        lifecycleState = _lifecycleState,
                        isOnStartPage = false,
                        currentUrl = decision.httpUrl,
                        displayHost = decision.host,
                        isLoading = false,
                        progress = 0,
                        securityState = ConnectionSecurityState.INSECURE_HTTP,
                        isShieldActiveForSite = computeShieldActiveForUrl(decision.httpUrl),
                        pendingHttpWarning = HttpWarningChallenge(
                            httpUrl = decision.httpUrl,
                            host = decision.host,
                            reason = decision.reason,
                        ),
                        pendingSslError = null,
                        blockedNotice = null,
                        loadError = null,
                    )
                }
            }
            is NavigationPolicyDecision.BlockDangerousScheme -> {
                _state.update {
                    it.copy(
                        lifecycleState = _lifecycleState,
                        isLoading = false,
                        blockedNotice = BlockedNotice.SchemeBlocked(decision.scheme, decision.reason),
                    )
                }
            }
            is NavigationPolicyDecision.RejectMalformed -> {
                _state.update {
                    it.copy(
                        lifecycleState = _lifecycleState,
                        isLoading = false,
                        blockedNotice = BlockedNotice.MalformedRejected(decision.reason),
                    )
                }
            }
            is NavigationPolicyDecision.PromptExternalApp -> {
                _state.update {
                    it.copy(
                        lifecycleState = _lifecycleState,
                        isLoading = false,
                        pendingExternalApp = ExternalAppPrompt(
                            rawUri = decision.rawUri,
                            scheme = decision.scheme,
                            displayTarget = decision.displayTarget,
                        ),
                    )
                }
            }
        }
    }

    private fun goToStartPageInternal() {
        if (isDestroyed) return
        chromeClient.denyAndClearAllPendingPermissions()
        webViewClient.clearPendingStateForStartPage()
        resetShieldStatsInternal()
        isPageCommittedInCurrentLoad = false
        lastRecordedHistoryUrl = null
        pendingSslFailingUrl = null
        lastTargetUrl = null
        savedNormalWebViewState = null
        webView?.let { wv ->
            wv.stopLoading()
            wv.onPause()
        }
        _state.update { current ->
            TabNavigationSnapshot(
                tabId = tabId,
                sessionType = sessionType,
                lifecycleState = _lifecycleState,
                isPrivateProfileIsolated = current.isPrivateProfileIsolated,
                isOnStartPage = true,
                canGoBack = webView?.canGoBack() ?: false,
                canGoForward = false,
                securityState = ConnectionSecurityState.NEUTRAL_START_PAGE,
                isShieldActiveForSite = shieldEngine.isEnabledGlobally,
            )
        }
    }

    private fun cancelSslErrorInternal() {
        if (isDestroyed) return
        pendingSslFailingUrl = null
        _state.update { it.copy(pendingSslError = null) }
        val wv = webView
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            goToStartPageInternal()
        }
    }

    private fun cancelInsecureHttpInternal() {
        if (isDestroyed) return
        webViewClient.clearPendingStateForStartPage()
        _state.update { it.copy(pendingHttpWarning = null) }
        val wv = webView
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            goToStartPageInternal()
        }
    }

    private fun recoverFromRendererCrashInternal() {
        if (isDestroyed) return
        savedNormalWebViewState = null
        teardownWebViewInstance()
        _state.update { it.copy(isRendererDead = false, loadError = null) }

        val target = lastTargetUrl
        if (target != null && UrlSanitizer.sanitizeIncomingExternalUrl(target) != null) {
            loadUrlDirectInternal(target)
        } else {
            goToStartPageInternal()
        }
    }

    private fun ensureWebView(): WebView {
        webView?.let { return it }

        val prefs = preferencesProvider()
        val created = WebViewFactory.createHardenedWebView(
            applicationContext = appContext,
            sessionType = sessionType,
            profileManager = profileManager,
            javaScriptEnabled = prefs.javaScriptEnabled,
            thirdPartyCookiesBlocked = prefs.thirdPartyCookiesBlocked,
            safeBrowsingEnabled = prefs.safeBrowsingEnabled,
            injectGpcScript = true,
        )
        currentIsProfileIsolated = created.isProfileIsolated
        if (created.isProfileIsolated && sessionType == SessionType.PRIVATE) {
            hasRegisteredPrivateWebView = true
        }

        val wv = created.webView
        wv.webViewClient = webViewClient
        wv.webChromeClient = chromeClient

        val container = hostContainer
        if (isAttached && container != null) {
            created.contextWrapper.baseContext = container.context
            container.addView(
                wv,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }

        webView = wv
        contextWrapper = created.contextWrapper
        _state.update { it.copy(isPrivateProfileIsolated = created.isProfileIsolated) }
        return wv
    }

    private fun teardownWebViewInstance() {
        val wv = webView
        if (wv == null) {
            if (hasRegisteredPrivateWebView) {
                hasRegisteredPrivateWebView = false
                profileManager.onPrivateWebViewDestroyed()
            }
            return
        }
        webView = null
        try {
            wv.stopLoading()
            wv.onPause()
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.webChromeClient = null
            wv.webViewClient = WebViewClient()
            if (sessionType == SessionType.PRIVATE) {
                wv.clearFormData()
                wv.clearHistory()
            }
            wv.removeAllViews()
            wv.destroy()
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Exception while tearing down WebView" }
        } finally {
            contextWrapper?.baseContext = appContext
            contextWrapper = null
            if (hasRegisteredPrivateWebView) {
                hasRegisteredPrivateWebView = false
                profileManager.onPrivateWebViewDestroyed()
            }
        }
    }

    private fun loadUrlWithOptionalHeaders(wv: WebView?, targetUrl: String) {
        val target = wv ?: return
        val headers = webViewClient.buildHeadersForMainFrameLoad(targetUrl)
        if (headers.isNotEmpty()) {
            target.loadUrl(targetUrl, headers)
        } else {
            target.loadUrl(targetUrl)
        }
    }

    private fun computeShieldActiveForUrl(url: String?): Boolean {
        if (!shieldEngine.isEnabledGlobally) return false
        if (url.isNullOrBlank() || url.equals("about:blank", ignoreCase = true)) {
            return true
        }
        val host = UrlClassifier.parseUrlInfo(url)?.host ?: return true
        return !shieldEngine.isSiteAllowlisted(sessionType, host)
    }

    private fun resetShieldStatsInternal() {
        val emptyStats = synchronized(shieldStatsLock) {
            blockedTrackerCount = 0
            blockedHostsSet.clear()
            ShieldHostStats()
        }
        _state.update { it.copy(shieldStats = emptyStats) }
    }

    private fun isMainThread(): Boolean = Looper.myLooper() == Looper.getMainLooper()

    private fun runOnMain(action: () -> Unit) {
        if (isMainThread()) {
            action()
        } else {
            mainHandler.post(action)
        }
    }

    private companion object {
        const val TAG = "WebViewTabSession"
    }
}