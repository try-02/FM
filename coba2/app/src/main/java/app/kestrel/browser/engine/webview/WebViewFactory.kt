package app.kestrel.browser.engine.webview

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.view.View
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.kestrel.browser.BuildConfig
import app.kestrel.browser.core.log.KestrelLog
import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.security.shield.PrivacyScripts

/**
 * Factory terpusat pembuatan & hardening instance WebView sesuai SECURITY_PRIVACY.md §2.1:
 * - Mengaitkan ProfileStore sebelum menyentuh WebSettings/navigasi
 * - Zero @JavascriptInterface (hanya optional document-start Sec-GPC tanpa bridge)
 * - File & Content access dimatikan total
 * - Mixed content dilarang total (MIXED_CONTENT_NEVER_ALLOW)
 * - Mendukung penerapan ulang preferensi runtime (JS, 3P cookie block, Safe Browsing)
 * - WebContentsDebugging strictly BuildConfig.DEBUG only
 */
object WebViewFactory {

    private const val TAG = "WebViewFactory"

    @Volatile
    private var debuggingConfigured = false

    data class CreatedWebView(
        val webView: WebView,
        val contextWrapper: MutableContextWrapper,
        val isProfileIsolated: Boolean,
    )

    fun createHardenedWebView(
        applicationContext: Context,
        sessionType: SessionType,
        profileManager: ProfileManager,
        javaScriptEnabled: Boolean = true,
        thirdPartyCookiesBlocked: Boolean = true,
        safeBrowsingEnabled: Boolean = true,
        injectGpcScript: Boolean = true,
    ): CreatedWebView {
        ensureDebuggingFlag()

        val contextWrapper = MutableContextWrapper(applicationContext.applicationContext)
        val webView = WebView(contextWrapper)

        val isProfileIsolated = profileManager.assignProfileIfSupported(webView, sessionType)

        hardenSettings(
            webView = webView,
            sessionType = sessionType,
            isProfileIsolated = isProfileIsolated,
            profileManager = profileManager,
            javaScriptEnabled = javaScriptEnabled,
            thirdPartyCookiesBlocked = thirdPartyCookiesBlocked,
            safeBrowsingEnabled = safeBrowsingEnabled,
            injectGpcScript = injectGpcScript,
        )

        return CreatedWebView(
            webView = webView,
            contextWrapper = contextWrapper,
            isProfileIsolated = isProfileIsolated,
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun applyDynamicPreferences(
        webView: WebView,
        sessionType: SessionType,
        isProfileIsolated: Boolean,
        profileManager: ProfileManager,
        javaScriptEnabled: Boolean,
        thirdPartyCookiesBlocked: Boolean,
        safeBrowsingEnabled: Boolean,
    ) {
        val settings = webView.settings
        settings.javaScriptEnabled = javaScriptEnabled

        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
            WebSettingsCompat.setSafeBrowsingEnabled(settings, safeBrowsingEnabled)
        }

        try {
            profileManager
                .getCookieManagerForSession(sessionType, isProfileIsolated)
                ?.setAcceptThirdPartyCookies(webView, !thirdPartyCookiesBlocked)
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed to update third-party cookies setting" }
        }
    }

    private fun ensureDebuggingFlag() {
        if (debuggingConfigured) return
        try {
            WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
            debuggingConfigured = true
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed to configure WebView debugging flag" }
        }
    }

    private fun hardenSettings(
        webView: WebView,
        sessionType: SessionType,
        isProfileIsolated: Boolean,
        profileManager: ProfileManager,
        javaScriptEnabled: Boolean,
        thirdPartyCookiesBlocked: Boolean,
        safeBrowsingEnabled: Boolean,
        injectGpcScript: Boolean,
    ) {
        val settings = webView.settings

        settings.allowFileAccess = false
        settings.allowContentAccess = false
        applyLegacySecurityHardening(settings)

        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setGeolocationEnabled(false)
        settings.mediaPlaybackRequiresUserGesture = true
        settings.domStorageEnabled = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT

        settings.setSupportZoom(true)
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOWNLOAD_FAVICONS_ENABLED)) {
            WebSettingsCompat.setDownloadFaviconsEnabled(settings, false)
        }

        applyDynamicPreferences(
            webView = webView,
            sessionType = sessionType,
            isProfileIsolated = isProfileIsolated,
            profileManager = profileManager,
            javaScriptEnabled = javaScriptEnabled,
            thirdPartyCookiesBlocked = thirdPartyCookiesBlocked,
            safeBrowsingEnabled = safeBrowsingEnabled,
        )

        if (injectGpcScript && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try {
                WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    PrivacyScripts.GPC_DOCUMENT_START_SCRIPT,
                    PrivacyScripts.ALLOWED_ORIGIN_RULES_ALL,
                )
            } catch (t: Throwable) {
                KestrelLog.w(TAG, t) { "Failed to register GPC document-start script" }
            }
        }

        if (sessionType == SessionType.PRIVATE) {
            webView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            webView.isSaveEnabled = false
        } else {
            webView.isSaveEnabled = true
        }
    }

    @Suppress("DEPRECATION")
    private fun applyLegacySecurityHardening(settings: WebSettings) {
        settings.allowFileAccessFromFileURLs = false
        settings.allowUniversalAccessFromFileURLs = false
        settings.saveFormData = false
        settings.databaseEnabled = false
    }
}