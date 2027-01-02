package app.kestrel.browser.engine.webview

import android.content.Context
import android.content.pm.PackageInfo
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.kestrel.browser.core.log.KestrelLog
import app.kestrel.browser.core.model.WebCapabilitySnapshot

/**
 * Runtime detection untuk fitur androidx.webkit:1.18.0.
 * Seluruh pemanggilan API modern WebView wajib dilindungi snapshot kemampuan ini.
 *
 * Catatan Safe Browsing: `WebViewCompat.startSafeBrowsing` sudah deprecated di AndroidX WebKit
 * modern karena inisialisasi Safe Browsing berlangsung otomatis ketika
 * `WebSettingsCompat.setSafeBrowsingEnabled(settings, true)` aktif pada WebView.
 */
object WebViewCapability {

    private const val TAG = "WebViewCapability"

    fun inspect(context: Context): WebCapabilitySnapshot {
        val appContext = context.applicationContext
        val webViewPackage: PackageInfo? = try {
            WebViewCompat.getCurrentWebViewPackage(appContext)
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed to query current WebView package" }
            null
        }

        val multiProfileSupported = isFeatureSupportedSafe(WebViewFeature.MULTI_PROFILE)

        return WebCapabilitySnapshot(
            providerPackage = webViewPackage?.packageName,
            versionName = webViewPackage?.versionName,
            multiProfile = multiProfileSupported,
            safeBrowsingEnable = isFeatureSupportedSafe(WebViewFeature.SAFE_BROWSING_ENABLE),
            startSafeBrowsing = isFeatureSupportedSafe(WebViewFeature.START_SAFE_BROWSING),
            webViewNavigate = false,
            documentStartScript = isFeatureSupportedSafe(WebViewFeature.DOCUMENT_START_SCRIPT),
            httpCacheQuota = multiProfileSupported && isFeatureSupportedSafe(WebViewFeature.HTTP_CACHE_MANAGER),
            userAgentMetadata = isFeatureSupportedSafe(WebViewFeature.USER_AGENT_METADATA),
            downloadFaviconsToggle = isFeatureSupportedSafe(WebViewFeature.DOWNLOAD_FAVICONS_ENABLED),
            startupWebView = webViewPackage != null,
        )
    }

    private fun isFeatureSupportedSafe(feature: String): Boolean {
        return try {
            WebViewFeature.isFeatureSupported(feature)
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Feature check failed for $feature" }
            false
        }
    }
}