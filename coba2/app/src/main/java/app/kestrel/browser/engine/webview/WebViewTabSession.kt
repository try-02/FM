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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Implementasi WebTabSession berbasis Android System WebView:
 * - Mengaitkan ProfileStore (melalui ProfileManager) untuk sesi PRIVATE bila didukung.
 * - Mendukung suspensi RAM (ACTIVE -> WARM -> DISCARDED) dengan Bundle in-memory hanya untuk NORMAL,
 *   sedangkan PRIVATE hanya menyimpan metadata URL/host/judul di RAM.
 * - Mendukung routing tautan `target="_blank"` ke tab baru dengan SessionType yang sama.
 */
class WebViewTabSession(
    applicationContext: Context,
    override val tabId: TabId,
    override val sessionType: SessionType,
    private val policyEngine: PolicyEngine,
    private val profileManager: ProfileManager,
    private val safeBrowsingEnabled: Boolean = true,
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
        ),
    )
    override val state: StateFlow<TabNavigationSnapshot> = _state.asStateFlow()

    private var webView: WebView? = null
    private var contextWrapper: MutableContextWrapper? = null
    private var hostContainer: ViewGroup? = null
    private var hasRegisteredPrivateWebView = false

    private var isDestroyed = false
    private var isAttached = false
    private var isResumed = true

    private var lastTargetUrl: String? = null
    private var pendingSslFailingUrl: String? = null
    private var savedNormalWebViewState: Bundle? = null

    private val clientCallbacks = object : KestrelWebViewClient.Callbacks {
        override fun onNavigationLoadingStarted(
            url: String,
            displayHost: String,
            securityState: ConnectionSecurityState,
            warnings: UrlWarnings,
        ) {
            if (isDestroyed) return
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
                    )
                }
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
                    current.copy(
                        currentUrl = url ?: current.currentUrl,
                        displayHost = displayHost ?: current.displayHost,
                        canGoBack = canGoBack,
                        canGoForward = canGoForward,
                    )
                }
            }
        }

        override fun onRequestLoadUpgradedHttps(upgradedHttpsUrl: String) {
            if (isDestroyed) return
            lastTargetUrl = upgradedHttpsUrl
            val parsed = UrlClassifier.parseUrlInfo(upgradedHttpsUrl)
            _state.update { current ->
                current.copy(
                    isOnStartPage = false,
                    currentUrl = upgradedHttpsUrl,
                    displayHost = parsed?.displayHost ?: current.displayHost,
                    isLoading = true,
                    progress = 15,
                    securityState = ConnectionSecurityState.SECURE_HTTPS,
                    urlWarnings = parsed?.warnings ?: current.urlWarnings,
                )
            }
            webView?.loadUrl(upgradedHttpsUrl)
        }

        override fun onRequireInsecureHttpConfirmation(
            httpUrl: String,
            host: String,
            reason: InsecureHttpReason,
        ) {
            if (isDestroyed) return
            chromeClient.denyAndClearAllPendingPermissions()
            lastTargetUrl = httpUrl
            _state.update { current ->
                current.copy(
                    isOnStartPage = false,
                    currentUrl = httpUrl,
                    displayHost = host,
                    isLoading = false,
                    progress = 0,
                    securityState = ConnectionSecurityState.INSECURE_HTTP,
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
            _state.update { current ->
                if (current.isOnStartPage) current else current.copy(title = title)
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
            when (val result = UrlClassifier.classifyOmniboxInput(rawInput)) {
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
            if (isDestroyed) return@runOnMain
            if (_lifecycleState == TabLifecycleState.DISCARDED) {
                restoreIfDiscardedInternal()
                return@runOnMain
            }

            val current = _state.value
            if (current.isOnStartPage) return@runOnMain
            if (current.isRendererDead) {
                recoverFromRendererCrashInternal()
                return@runOnMain
            }

            val target = lastTargetUrl ?: current.currentUrl.takeIf { it.isNotBlank() } ?: return@runOnMain

            if (current.pendingSslError != null || current.pendingHttpWarning != null || current.loadError != null) {
                loadUrlDirectInternal(target)
                return@runOnMain
            }

            chromeClient.denyAndClearAllPendingPermissions()
            webViewClient.prepareUserNavigation(targetUrl = target, originalHttpUrl = null)
            _state.update {
                it.copy(
                    isLoading = true,
                    progress = 10,
                    loadError = null,
                    blockedNotice = null,
                )
            }
            webView?.reload()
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
            savedNormalWebViewState = null
            chromeClient.denyAndClearAllPendingPermissions()
            webViewClient.clearPendingStateForStartPage()
            teardownWebViewInstance()
            hostContainer = null
        }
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
                if (restoredUrl != null) {
                    webViewClient.prepareUserNavigation(targetUrl = restoredUrl, originalHttpUrl = null)
                }
                _state.update {
                    it.copy(
                        canGoBack = wv.canGoBack(),
                        canGoForward = wv.canGoForward(),
                        isLoading = true,
                        progress = 15,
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
                wv.loadUrl(targetUrl)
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

        val created = WebViewFactory.createHardenedWebView(
            applicationContext = appContext,
            sessionType = sessionType,
            profileManager = profileManager,
            safeBrowsingEnabled = safeBrowsingEnabled,
        )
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