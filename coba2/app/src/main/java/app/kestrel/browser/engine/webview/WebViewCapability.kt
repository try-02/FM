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
            // WebViewCompat.navigate (WEBVIEW_NAVIGATE_EXPERIMENTAL_V1) masih @RequiresOptIn di 1.18.0;
            // Kestrel menggunakan WebView.loadUrl yang stabil hingga API navigate menjadi stabil.
            webViewNavigate = false,
            documentStartScript = isFeatureSupportedSafe(WebViewFeature.DOCUMENT_START_SCRIPT),
            httpCacheQuota = multiProfileSupported && isFeatureSupportedSafe(WebViewFeature.HTTP_CACHE_MANAGER),
            downloadFaviconsToggle = isFeatureSupportedSafe(WebViewFeature.DOWNLOAD_FAVICONS_ENABLED),
            startupWebView = webViewPackage != null,
        )
    }

    fun startSafeBrowsingIfSupported(
        context: Context,
        enabled: Boolean,
        onComplete: ((Boolean) -> Unit)? = null,
    ) {
        if (!enabled) {
            onComplete?.invoke(false)
            return
        }
        if (!isFeatureSupportedSafe(WebViewFeature.START_SAFE_BROWSING)) {
            KestrelLog.d(TAG) { "START_SAFE_BROWSING is not supported by current WebView" }
            onComplete?.invoke(false)
            return
        }
        try {
            WebViewCompat.startSafeBrowsing(context.applicationContext) { success ->
                KestrelLog.d(TAG) { "Safe Browsing initialization completed: success=$success" }
                onComplete?.invoke(success)
            }
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Safe Browsing initialization threw exception" }
            onComplete?.invoke(false)
        }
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