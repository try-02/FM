package app.kestrel.browser.engine.webview

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.view.View
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.kestrel.browser.BuildConfig
import app.kestrel.browser.core.log.KestrelLog
import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.security.shield.PrivacyScripts

/**
 * Snapshot identitas default WebView yang diambil SEBELUM Desktop Mode pernah mengubah apa pun.
 * Disimpan per-instance WebView di RAM saja (tidak pernah dipersistensi).
 */
class WebViewIdentity(
    val defaultUserAgentString: String,
    val defaultUserAgentMetadata: UserAgentMetadata?,
    val defaultUseWideViewPort: Boolean,
    val defaultLoadWithOverviewMode: Boolean,
)

/**
 * Factory terpusat pembuatan & hardening instance WebView sesuai SECURITY_PRIVACY.md §1.1:
 * - Mengaitkan ProfileStore sebelum menyentuh WebSettings/navigasi
 * - Zero @JavascriptInterface (hanya optional document-start Sec-GPC tanpa bridge)
 * - File & Content access dimatikan total
 * - Mixed content dilarang total (MIXED_CONTENT_NEVER_ALLOW)
 * - Mendukung penerapan ulang preferensi runtime (JS, 3P cookie block, Safe Browsing)
 * - WebContentsDebugging strictly BuildConfig.DEBUG only
 * - Desktop Mode per-tab: UA desktop tereduksi + UserAgentMetadata(isMobile = false) bila didukung
 */
object WebViewFactory {
    private const val TAG = "WebViewFactory"

    /**
     * Fallback aman bila UA default WebView tidak memuat pola "Chrome/<major>".
     * Dipilih konservatif agar situs tetap menyajikan layout desktop, bukan layout legacy.
     */
    private const val FALLBACK_CHROME_MAJOR_VERSION = "120"
    private const val CHROME_UA_MARKER = "Chrome/"
    private const val MAX_MAJOR_VERSION_DIGITS = 3

    @Volatile
    private var debuggingConfigured = false

    data class CreatedWebView(
        val webView: WebView,
        val contextWrapper: MutableContextWrapper,
        val isProfileIsolated: Boolean,
        val identity: WebViewIdentity,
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
        // Wajib sebelum menyentuh settings/CookieManager/navigasi ( invariant ProfileStore ).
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
        // Snapshot identitas default hanya setelah hardening & setProfile selesai.
        val identity = captureIdentity(webView)
        return CreatedWebView(
            webView = webView,
            contextWrapper = contextWrapper,
            isProfileIsolated = isProfileIsolated,
            identity = identity,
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

    /**
     * Desktop Mode per-tab (RAM only).
     * - Aktif: UA desktop tereduksi (tanpa model/versi Android perangkat), viewport lebar,
     *   dan UserAgentMetadata isMobile = false bila USER_AGENT_METADATA didukung.
     * - Nonaktif: userAgentString = null (kembali ke default sistem), metadata default hasil
     *   snapshot, dan nilai viewport default hasil snapshot.
     */
    fun applyDesktopMode(
        webView: WebView,
        identity: WebViewIdentity,
        enabled: Boolean,
    ) {
        val settings = webView.settings
        if (enabled) {
            settings.userAgentString = buildReducedDesktopUserAgent(identity.defaultUserAgentString)
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
        } else {
            settings.userAgentString = null
            settings.useWideViewPort = identity.defaultUseWideViewPort
            settings.loadWithOverviewMode = identity.defaultLoadWithOverviewMode
        }
        val baseMetadata = identity.defaultUserAgentMetadata ?: return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return
        val targetMetadata = if (enabled) {
            buildDesktopMetadata(baseMetadata) ?: return
        } else {
            baseMetadata
        }
        try {
            WebSettingsCompat.setUserAgentMetadata(settings, targetMetadata)
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed to apply desktop UserAgentMetadata" }
        }
    }

    /**
     * UA desktop tereduksi. Sengaja tidak memuat model perangkat, versi Android,
     * maupun build number WebView. Parsing major version tanpa regex.
     */
    internal fun buildReducedDesktopUserAgent(defaultUserAgent: String): String {
        val major = extractChromeMajorVersion(defaultUserAgent) ?: FALLBACK_CHROME_MAJOR_VERSION
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/$major.0.0.0 Safari/537.36"
    }

    internal fun extractChromeMajorVersion(userAgent: String): String? {
        val markerIndex = userAgent.indexOf(CHROME_UA_MARKER)
        if (markerIndex < 0) return null
        val start = markerIndex + CHROME_UA_MARKER.length
        var index = start
        while (index < userAgent.length && userAgent[index] in '0'..'9') {
            index++
        }
        val digitsLength = index - start
        if (digitsLength <= 0 || digitsLength > MAX_MAJOR_VERSION_DIGITS) return null
        val major = userAgent.substring(start, index).toIntOrNull() ?: return null
        if (major <= 0) return null
        return major.toString()
    }

    private fun buildDesktopMetadata(base: UserAgentMetadata): UserAgentMetadata? {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return null
        return UserAgentMetadata.Builder(base)
            .setMobile(false)
            .setPlatform("Linux")
            .setPlatformVersion("")
            .setArchitecture("")
            .setModel("")
            .setWow64(false)
            .build()
    }

    private fun captureIdentity(webView: WebView): WebViewIdentity {
        val settings = webView.settings
        val defaultUserAgent = settings.userAgentString.orEmpty()
        val defaultMetadata = if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            try {
                WebSettingsCompat.getUserAgentMetadata(settings)
            } catch (t: Throwable) {
                KestrelLog.w(TAG, t) { "Failed to snapshot default UserAgentMetadata" }
                null
            }
        } else {
            null
        }
        return WebViewIdentity(
            defaultUserAgentString = defaultUserAgent,
            defaultUserAgentMetadata = defaultMetadata,
            defaultUseWideViewPort = settings.useWideViewPort,
            defaultLoadWithOverviewMode = settings.loadWithOverviewMode,
        )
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