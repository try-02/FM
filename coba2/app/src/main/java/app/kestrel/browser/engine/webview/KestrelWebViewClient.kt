package app.kestrel.browser.engine.webview

import android.graphics.Bitmap
import android.net.http.SslError
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.SafeBrowsingResponseCompat
import androidx.webkit.WebResourceErrorCompat
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewFeature
import app.kestrel.browser.core.log.KestrelLog
import app.kestrel.browser.core.model.BlockedSchemeReason
import app.kestrel.browser.core.model.ConnectionSecurityState
import app.kestrel.browser.core.model.EngineLoadError
import app.kestrel.browser.core.model.InsecureHttpReason
import app.kestrel.browser.core.model.MalformedUrlReason
import app.kestrel.browser.core.model.NavigationPolicyDecision
import app.kestrel.browser.core.model.ParsedUrlInfo
import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.core.model.SslErrorReason
import app.kestrel.browser.core.model.UrlWarnings
import app.kestrel.browser.core.url.UrlClassifier
import app.kestrel.browser.core.url.UrlSanitizer
import app.kestrel.browser.security.PolicyEngine
import java.io.ByteArrayInputStream

/**
 * WebViewClientCompat hardened:
 * - Memeriksa ulang seluruh navigasi main-frame & iframe terhadap PolicyEngine
 * - Melindungi HTTPS-First terhadap loop redirect downgrade http <-> https
 * - Default strict handler.cancel() pada onReceivedSslError; bypass hanya untuk main-frame target aktif
 *   yang disetujui secara eksplisit pada SslTrustPolicy
 * - Menangani onRenderProcessGone secara aman agar proses aplikasi tidak ikut mati
 */
class KestrelWebViewClient(
    private val sessionType: SessionType,
    private val policyEngine: PolicyEngine,
    private val callbacks: Callbacks,
) : WebViewClientCompat() {

    interface Callbacks {
        fun onNavigationLoadingStarted(url: String, displayHost: String, securityState: ConnectionSecurityState, warnings: UrlWarnings)
        fun onNavigationCommitted(url: String, displayHost: String, securityState: ConnectionSecurityState, warnings: UrlWarnings, canGoBack: Boolean, canGoForward: Boolean)
        fun onHistoryStateUpdated(url: String?, displayHost: String?, canGoBack: Boolean, canGoForward: Boolean)
        fun onRequestLoadUpgradedHttps(upgradedHttpsUrl: String)
        fun onRequireInsecureHttpConfirmation(httpUrl: String, host: String, reason: InsecureHttpReason)
        fun onRequireSslConfirmation(hostPortKey: String, host: String, failingHttpsUrl: String, reason: SslErrorReason)
        fun onSslBypassConfirmedForActivePage(host: String)
        fun onRequireExternalAppConfirmation(rawUri: String, scheme: String, displayTarget: String)
        fun onSchemeBlocked(scheme: String, reason: BlockedSchemeReason)
        fun onMalformedRejected(reason: MalformedUrlReason)
        fun onMainFrameLoadError(error: EngineLoadError, failingUrl: String?, displayHost: String, canRetry: Boolean)
        fun onSafeBrowsingBlocked(failingUrl: String?, displayHost: String)
        fun onRendererProcessGone(didCrash: Boolean)
    }

    private data class PendingHttpsUpgrade(
        val originalHttpUrl: String,
        val upgradedHttpsUrl: String,
        val hostPortHttp: String,
    )

    @Volatile
    private var activeMainFrameTargetUrl: String? = null

    private var pendingHttpsUpgrade: PendingHttpsUpgrade? = null
    private val attemptedUpgradeHostPorts = mutableSetOf<String>()
    private var currentLoadHadBlockingEvent = false

    fun prepareUserNavigation(targetUrl: String, originalHttpUrl: String? = null) {
        activeMainFrameTargetUrl = targetUrl
        currentLoadHadBlockingEvent = false
        attemptedUpgradeHostPorts.clear()
        if (originalHttpUrl != null) {
            val hostPortHttp = UrlSanitizer.extractHostPortKey(originalHttpUrl)
            if (hostPortHttp != null) {
                attemptedUpgradeHostPorts.add(hostPortHttp)
                pendingHttpsUpgrade = PendingHttpsUpgrade(
                    originalHttpUrl = originalHttpUrl,
                    upgradedHttpsUrl = targetUrl,
                    hostPortHttp = hostPortHttp,
                )
            } else {
                pendingHttpsUpgrade = null
            }
        } else {
            pendingHttpsUpgrade = null
        }
    }

    fun clearPendingStateForStartPage() {
        activeMainFrameTargetUrl = null
        pendingHttpsUpgrade = null
        attemptedUpgradeHostPorts.clear()
        currentLoadHadBlockingEvent = false
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val rawUrl = request.url?.toString().orEmpty()

        // Subframe / iframe: hanya izinkan http/https valid; blokir external app launch & skema berbahaya.
        if (!request.isForMainFrame) {
            val scheme = request.url?.scheme?.lowercase().orEmpty()
            if (scheme != "http" && scheme != "https") {
                KestrelLog.d(TAG) { "Blocked non-HTTP(S) subframe navigation" }
                return true
            }
            return UrlSanitizer.parseHttpOrHttpsUrl(rawUrl) !is UrlSanitizer.ParseOutcome.Valid
        }

        // Penjaga Loop Downgrade HTTPS-First:
        // Jika server merespons upaya upgrade https:// dengan redirect kembali ke http:// pada hostPortKey
        // yang sudah dicoba upgrade pada rantai navigasi ini, hentikan loop & minta konfirmasi HTTP.
        val upgradeState = pendingHttpsUpgrade
        val parsedIncoming = (UrlSanitizer.parseHttpOrHttpsUrl(rawUrl) as? UrlSanitizer.ParseOutcome.Valid)?.info
        if (parsedIncoming != null && parsedIncoming.scheme == "http") {
            val incomingHostPort = UrlSanitizer.toHostPortKey(parsedIncoming)
            if (upgradeState != null && incomingHostPort in attemptedUpgradeHostPorts) {
                KestrelLog.d(TAG) { "HTTPS-First downgrade redirect loop intercepted" }
                pendingHttpsUpgrade = null
                currentLoadHadBlockingEvent = true
                view.stopLoading()
                val fallbackDecision = policyEngine.onHttpsUpgradeFailed(sessionType, parsedIncoming.normalizedUrl)
                dispatchPolicyDecision(fallbackDecision)
                return true
            }
        }

        return when (val decision = policyEngine.evaluateTopLevelNavigation(sessionType, rawUrl)) {
            is NavigationPolicyDecision.AllowWebNavigation -> {
                if (decision.upgradedFromHttp && decision.originalHttpUrl != null) {
                    val hostPortHttp = UrlSanitizer.extractHostPortKey(decision.originalHttpUrl)
                    if (hostPortHttp != null && hostPortHttp in attemptedUpgradeHostPorts) {
                        pendingHttpsUpgrade = null
                        currentLoadHadBlockingEvent = true
                        view.stopLoading()
                        dispatchPolicyDecision(
                            policyEngine.onHttpsUpgradeFailed(sessionType, decision.originalHttpUrl),
                        )
                        return true
                    }
                    if (hostPortHttp != null) {
                        attemptedUpgradeHostPorts.add(hostPortHttp)
                        pendingHttpsUpgrade = PendingHttpsUpgrade(
                            originalHttpUrl = decision.originalHttpUrl,
                            upgradedHttpsUrl = decision.url,
                            hostPortHttp = hostPortHttp,
                        )
                    }
                    activeMainFrameTargetUrl = decision.url
                    currentLoadHadBlockingEvent = false
                    callbacks.onRequestLoadUpgradedHttps(decision.url)
                    true
                } else {
                    activeMainFrameTargetUrl = decision.url
                    currentLoadHadBlockingEvent = false
                    false
                }
            }
            else -> {
                currentLoadHadBlockingEvent = true
                dispatchPolicyDecision(decision)
                true
            }
        }
    }

    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
        val req = request ?: return null
        val url = req.url?.toString() ?: return forbiddenResponse()

        if (req.isForMainFrame && url.equals("about:blank", ignoreCase = true)) {
            return null
        }

        if (!policyEngine.evaluateSubresourceScheme(url)) {
            KestrelLog.d(TAG) { "Blocked subresource with disallowed scheme" }
            return forbiddenResponse()
        }
        return null
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        if (url.isNullOrBlank() || url.equals("about:blank", ignoreCase = true)) {
            return
        }
        activeMainFrameTargetUrl = url
        currentLoadHadBlockingEvent = false

        val parsed = UrlClassifier.parseUrlInfo(url)
        val displayHost = parsed?.displayHost.orEmpty()
        val warnings = parsed?.warnings ?: UrlWarnings()
        val securityState = computeSecurityState(parsed)

        callbacks.onNavigationLoadingStarted(
            url = parsed?.normalizedUrl ?: url,
            displayHost = displayHost,
            securityState = securityState,
            warnings = warnings,
        )
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        super.onPageFinished(view, url)
        if (url.isNullOrBlank() || url.equals("about:blank", ignoreCase = true)) {
            return
        }

        val canGoBack = view?.canGoBack() ?: false
        val canGoForward = view?.canGoForward() ?: false

        if (currentLoadHadBlockingEvent) {
            callbacks.onHistoryStateUpdated(
                url = null,
                displayHost = null,
                canGoBack = canGoBack,
                canGoForward = canGoForward,
            )
            return
        }

        val parsed = UrlClassifier.parseUrlInfo(url)
        if (parsed?.scheme == "https") {
            pendingHttpsUpgrade = null
            attemptedUpgradeHostPorts.clear()
        }

        val displayHost = parsed?.displayHost.orEmpty()
        val warnings = parsed?.warnings ?: UrlWarnings()
        val securityState = computeSecurityState(parsed)

        callbacks.onNavigationCommitted(
            url = parsed?.normalizedUrl ?: url,
            displayHost = displayHost,
            securityState = securityState,
            warnings = warnings,
            canGoBack = canGoBack,
            canGoForward = canGoForward,
        )
    }

    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
        super.doUpdateVisitedHistory(view, url, isReload)
        val canGoBack = view?.canGoBack() ?: false
        val canGoForward = view?.canGoForward() ?: false

        if (url.isNullOrBlank() || url.equals("about:blank", ignoreCase = true) || currentLoadHadBlockingEvent) {
            callbacks.onHistoryStateUpdated(
                url = null,
                displayHost = null,
                canGoBack = canGoBack,
                canGoForward = canGoForward,
            )
            return
        }

        val parsed = UrlClassifier.parseUrlInfo(url)
        callbacks.onHistoryStateUpdated(
            url = parsed?.normalizedUrl ?: url,
            displayHost = parsed?.displayHost,
            canGoBack = canGoBack,
            canGoForward = canGoForward,
        )
    }

    override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
        if (handler == null) return
        if (error == null) {
            handler.cancel()
            return
        }

        val errorUrl = error.url
        val errorInfo = UrlClassifier.parseUrlInfo(errorUrl)
        val errorHostPortKey = errorInfo?.let { UrlSanitizer.toHostPortKey(it) }

        val targetUrl = activeMainFrameTargetUrl ?: view?.url
        val mainFrameHostPortKey = UrlSanitizer.extractHostPortKey(targetUrl)

        val matchesActiveMainFrame =
            errorHostPortKey != null &&
                mainFrameHostPortKey != null &&
                errorHostPortKey == mainFrameHostPortKey

        if (matchesActiveMainFrame &&
            policyEngine.sslTrustPolicy.shouldBypass(sessionType, errorHostPortKey)
        ) {
            handler.proceed()
            callbacks.onSslBypassConfirmedForActivePage(errorInfo.displayHost)
            return
        }

        // Default strict cancel. Subresource dari origin berbeda diblokir diam-diam tanpa bypass.
        handler.cancel()

        if (matchesActiveMainFrame) {
            pendingHttpsUpgrade = null
            currentLoadHadBlockingEvent = true
            callbacks.onRequireSslConfirmation(
                hostPortKey = errorHostPortKey,
                host = errorInfo.displayHost,
                failingHttpsUrl = errorInfo.normalizedUrl,
                reason = mapSslErrorReason(error.primaryError),
            )
        } else {
            KestrelLog.w(TAG) { "Cancelled non-main-frame or unmatched SSL error" }
        }
    }

    override fun onReceivedError(
        view: WebView,
        request: WebResourceRequest,
        error: WebResourceErrorCompat,
    ) {
        if (!request.isForMainFrame) return

        val errorCode = if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_RESOURCE_ERROR_GET_CODE)) {
            error.errorCode
        } else {
            WebViewClient.ERROR_UNKNOWN
        }

        // Abaikan pembatalan yang sengaja dipicu stopLoading()/navigation replacement
        if (errorCode == WebViewClient.ERROR_UNKNOWN && currentLoadHadBlockingEvent) {
            return
        }

        val requestUrl = request.url?.toString()
        val upgradeState = pendingHttpsUpgrade
        if (upgradeState != null && shouldOfferHttpFallbackForError(errorCode)) {
            pendingHttpsUpgrade = null
            currentLoadHadBlockingEvent = true
            val fallbackDecision = policyEngine.onHttpsUpgradeFailed(
                sessionType = sessionType,
                originalHttpUrl = upgradeState.originalHttpUrl,
            )
            dispatchPolicyDecision(fallbackDecision)
            return
        }

        pendingHttpsUpgrade = null
        currentLoadHadBlockingEvent = true
        val failingInfo = UrlClassifier.parseUrlInfo(requestUrl)
        callbacks.onMainFrameLoadError(
            error = mapEngineLoadError(errorCode),
            failingUrl = failingInfo?.normalizedUrl ?: UrlSanitizer.sanitizeIncomingExternalUrl(requestUrl),
            displayHost = failingInfo?.displayHost.orEmpty(),
            canRetry = true,
        )
    }

    override fun onSafeBrowsingHit(
        view: WebView,
        request: WebResourceRequest,
        threatType: Int,
        callback: SafeBrowsingResponseCompat,
    ) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_RESPONSE_BACK_TO_SAFETY)) {
            callback.backToSafety(true)
        }
        if (request.isForMainFrame) {
            pendingHttpsUpgrade = null
            currentLoadHadBlockingEvent = true
            val info = UrlClassifier.parseUrlInfo(request.url?.toString())
            callbacks.onSafeBrowsingBlocked(
                failingUrl = info?.normalizedUrl,
                displayHost = info?.displayHost.orEmpty(),
            )
        }
    }

    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
        val didCrash = detail?.didCrash() ?: true
        KestrelLog.e(TAG) { "WebView render process gone: didCrash=$didCrash" }
        pendingHttpsUpgrade = null
        currentLoadHadBlockingEvent = true
        callbacks.onRendererProcessGone(didCrash = didCrash)
        // Return true agar sistem tidak menghentikan proses aplikasi Kestrel Browser.
        return true
    }

    private fun dispatchPolicyDecision(decision: NavigationPolicyDecision) {
        when (decision) {
            is NavigationPolicyDecision.ConfirmInsecureHttp -> {
                callbacks.onRequireInsecureHttpConfirmation(
                    httpUrl = decision.httpUrl,
                    host = decision.host,
                    reason = decision.reason,
                )
            }
            is NavigationPolicyDecision.PromptExternalApp -> {
                callbacks.onRequireExternalAppConfirmation(
                    rawUri = decision.rawUri,
                    scheme = decision.scheme,
                    displayTarget = decision.displayTarget,
                )
            }
            is NavigationPolicyDecision.BlockDangerousScheme -> {
                callbacks.onSchemeBlocked(decision.scheme, decision.reason)
            }
            is NavigationPolicyDecision.RejectMalformed -> {
                callbacks.onMalformedRejected(decision.reason)
            }
            is NavigationPolicyDecision.AllowWebNavigation,
            NavigationPolicyDecision.OpenInternalStartPage,
            -> Unit
        }
    }

    private fun computeSecurityState(parsed: ParsedUrlInfo?): ConnectionSecurityState {
        if (parsed == null) return ConnectionSecurityState.NEUTRAL_START_PAGE
        return when (parsed.scheme) {
            "https" -> {
                val hostPort = UrlSanitizer.toHostPortKey(parsed)
                if (policyEngine.sslTrustPolicy.shouldBypass(sessionType, hostPort)) {
                    ConnectionSecurityState.SSL_BYPASS_ACTIVE
                } else {
                    ConnectionSecurityState.SECURE_HTTPS
                }
            }
            "http" -> ConnectionSecurityState.INSECURE_HTTP
            else -> ConnectionSecurityState.NEUTRAL_START_PAGE
        }
    }

    private fun shouldOfferHttpFallbackForError(errorCode: Int): Boolean {
        return errorCode != WebViewClient.ERROR_HOST_LOOKUP &&
            errorCode != WebViewClient.ERROR_IO &&
            errorCode != WebViewClient.ERROR_UNSUPPORTED_SCHEME
    }

    private fun mapSslErrorReason(primaryError: Int): SslErrorReason {
        return when (primaryError) {
            SslError.SSL_EXPIRED -> SslErrorReason.EXPIRED
            SslError.SSL_NOTYETVALID -> SslErrorReason.NOT_YET_VALID
            SslError.SSL_IDMISMATCH -> SslErrorReason.ID_MISMATCH
            SslError.SSL_UNTRUSTED -> SslErrorReason.UNTRUSTED_CA
            SslError.SSL_DATE_INVALID -> SslErrorReason.DATE_INVALID
            SslError.SSL_INVALID -> SslErrorReason.INVALID
            else -> SslErrorReason.UNKNOWN
        }
    }

    private fun mapEngineLoadError(errorCode: Int): EngineLoadError {
        return when (errorCode) {
            WebViewClient.ERROR_HOST_LOOKUP -> EngineLoadError.DNS_FAILED
            WebViewClient.ERROR_TIMEOUT -> EngineLoadError.TIMEOUT
            WebViewClient.ERROR_CONNECT -> EngineLoadError.CONNECTION_REFUSED
            WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> EngineLoadError.TLS_FAILED
            WebViewClient.ERROR_IO -> EngineLoadError.OFFLINE
            WebViewClient.ERROR_UNSAFE_RESOURCE -> EngineLoadError.BLOCKED_POLICY
            else -> EngineLoadError.UNKNOWN
        }
    }

    private fun forbiddenResponse(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            403,
            "Forbidden",
            emptyMap(),
            ByteArrayInputStream(ByteArray(0)),
        )
    }

    private companion object {
        const val TAG = "KestrelWebViewClient"
    }
}