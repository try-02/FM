package app.kestrel.browser.engine.webview

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import app.kestrel.browser.BuildConfig
import app.kestrel.browser.core.log.KestrelLog
import app.kestrel.browser.core.model.SessionType

/**
 * Factory terpusat pembuatan & hardening instance WebView sesuai SECURITY_PRIVACY.md §2.1:
 * - Zero @JavascriptInterface
 * - File & Content access dimatikan total
 * - Mixed content dilarang total (MIXED_CONTENT_NEVER_ALLOW)
 * - Third-party cookies dimatikan secara default
 * - WebContentsDebugging strictly BuildConfig.DEBUG only
 */
object WebViewFactory {

    private const val TAG = "WebViewFactory"

    @Volatile
    private var debuggingConfigured = false

    fun createHardenedWebView(
        applicationContext: Context,
        sessionType: SessionType,
        safeBrowsingEnabled: Boolean = true,
    ): Pair<WebView, MutableContextWrapper> {
        ensureDebuggingFlag()

        val contextWrapper = MutableContextWrapper(applicationContext.applicationContext)
        val webView = WebView(contextWrapper)

        hardenSettings(
            webView = webView,
            sessionType = sessionType,
            safeBrowsingEnabled = safeBrowsingEnabled,
        )

        return webView to contextWrapper
    }

    private fun ensureDebuggingFlag() {
        if (debuggingConfigured) return
        try {
            // Wajib false di release build!
            WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
            debuggingConfigured = true
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed to configure WebView debugging flag" }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun hardenSettings(
        webView: WebView,
        sessionType: SessionType,
        safeBrowsingEnabled: Boolean,
    ) {
        val settings = webView.settings

        settings.javaScriptEnabled = true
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

        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
            WebSettingsCompat.setSafeBrowsingEnabled(settings, safeBrowsingEnabled)
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOWNLOAD_FAVICONS_ENABLED)) {
            // Matikan fetch favicon otomatis pada Fase 1 untuk hemat RAM/bandwidth dan cegah kebocoran jaringan.
            WebSettingsCompat.setDownloadFaviconsEnabled(settings, false)
        }

        try {
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, false)
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed to disable third-party cookies" }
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