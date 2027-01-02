package app.kestrel.browser.engine.webview

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebViewDatabase
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
import app.kestrel.browser.core.dispatchers.AppDispatchers
import app.kestrel.browser.core.log.KestrelLog
import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.core.model.TabId
import app.kestrel.browser.core.model.UserPreferences
import app.kestrel.browser.core.model.WebCapabilitySnapshot
import app.kestrel.browser.core.url.UrlSanitizer
import app.kestrel.browser.engine.contract.BrowserEngine
import app.kestrel.browser.engine.contract.WebTabSession
import app.kestrel.browser.security.PolicyEngine
import app.kestrel.browser.security.shield.ShieldEngine
import kotlinx.coroutines.asExecutor
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Implementasi BrowserEngine berbasis Android System WebView + androidx.webkit:1.18.0
 * dengan isolasi ProfileStore, Kestrel ShieldEngine, serta sinkronisasi preferensi runtime.
 */
class AndroidWebViewEngine(
    applicationContext: Context,
    private val dispatchers: AppDispatchers,
    private val policyEngine: PolicyEngine,
    private val shieldEngine: ShieldEngine = ShieldEngine(),
    private val profileManager: ProfileManager = ProfileManager(),
    private val onPageVisitedForHistory: ((sessionType: SessionType, url: String, title: String) -> Unit)? = null,
    private val onNormalSiteShieldChanged: ((host: String, paused: Boolean) -> Unit)? = null,
) : BrowserEngine {

    private val appContext = applicationContext.applicationContext
    private val warmupStarted = AtomicBoolean(false)

    @Volatile
    private var currentPreferences: UserPreferences = UserPreferences()

    override val capabilities: WebCapabilitySnapshot by lazy {
        WebViewCapability.inspect(appContext)
    }

    override val isPrivateProfileIsolated: Boolean
        get() = profileManager.isMultiProfileSupported()

    override fun warmupAsync() {
        if (!warmupStarted.compareAndSet(false, true)) return

        val hasWebViewProvider = try {
            WebViewCompat.getCurrentWebViewPackage(appContext) != null
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Unable to check WebView package before startup" }
            false
        }
        if (!hasWebViewProvider) {
            KestrelLog.w(TAG) { "Skipping WebView warmup: no WebView provider package available" }
            return
        }

        val ioExecutor = dispatchers.io.asExecutor()
        val guardedExecutor = Executor { runnable ->
            ioExecutor.execute {
                try {
                    runnable.run()
                } catch (t: Throwable) {
                    KestrelLog.w(TAG, t) { "Background WebView startup task failed safely" }
                }
            }
        }

        val config = WebViewStartUpConfig.Builder(guardedExecutor).build()

        try {
            WebViewCompat.startUpWebView(
                appContext,
                config,
                object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
                    override fun onResult(result: WebViewStartUpResult) {
                        KestrelLog.d(TAG) {
                            "WebView startup completed (uiBlockingMs=${result.totalTimeInUiThreadMillis})"
                        }
                        profileManager.sweepStalePrivateProfileAtStartup()
                    }

                    override fun onError(error: WebViewStartupException) {
                        KestrelLog.w(TAG) { "WebView async startup reported error" }
                    }
                },
            )
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed to schedule WebViewCompat.startUpWebView" }
        }
    }

    override fun updatePreferences(prefs: UserPreferences) {
        currentPreferences = prefs
        policyEngine.updateSettings(
            httpsFirstEnabled = prefs.httpsFirstEnabled,
            strictLocalHttpConfirm = prefs.strictLocalHttpConfirm,
        )
        shieldEngine.setGlobalEnabled(prefs.shieldEnabledGlobally)
    }

    override fun createSession(
        tabId: TabId,
        sessionType: SessionType,
        onOpenNewTabRequested: ((url: String, sessionType: SessionType) -> Unit)?,
    ): WebTabSession {
        return WebViewTabSession(
            applicationContext = appContext,
            tabId = tabId,
            sessionType = sessionType,
            policyEngine = policyEngine,
            profileManager = profileManager,
            shieldEngine = shieldEngine,
            searchTemplateProvider = { currentPreferences.searchEngine.searchTemplate },
            preferencesProvider = { currentPreferences },
            onPageVisitedForHistory = onPageVisitedForHistory,
            onNormalSiteShieldChanged = onNormalSiteShieldChanged,
            onOpenNewTabRequested = onOpenNewTabRequested,
        )
    }

    override fun clearSessionData(sessionType: SessionType) {
        policyEngine.clearSession(sessionType)
        shieldEngine.clearSession(sessionType)
        if (sessionType == SessionType.PRIVATE) {
            try {
                if (WebViewCompat.getCurrentWebViewPackage(appContext) != null) {
                    @Suppress("DEPRECATION")
                    WebViewDatabase.getInstance(appContext).clearFormData()
                }
            } catch (t: Throwable) {
                KestrelLog.w(TAG, t) { "Failed to clear WebView form data" }
            }
            profileManager.wipeAndDeletePrivateProfile()
        }
    }

    /**
     * Menghapus cookie & penyimpanan situs untuk profil default (NORMAL) saja
     * tanpa menyentuh profil `kestrel_private` pada ProfileStore.
     */
    override fun clearNormalCookiesAndSiteData() {
        try {
            val cookieManager = CookieManager.getInstance()
            cookieManager.removeAllCookies(null)
            cookieManager.flush()
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed clearing normal CookieManager" }
        }
        try {
            WebStorage.getInstance().deleteAllData()
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed clearing normal WebStorage" }
        }
        try {
            if (WebViewCompat.getCurrentWebViewPackage(appContext) != null) {
                @Suppress("DEPRECATION")
                WebViewDatabase.getInstance(appContext).clearFormData()
            }
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed clearing normal WebViewDatabase form data" }
        }
    }

    override fun resolveCookieHeader(
        sessionType: SessionType,
        isProfileIsolated: Boolean,
        url: String,
    ): String? {
        val safeUrl = UrlSanitizer.sanitizeIncomingExternalUrl(url) ?: return null
        return try {
            profileManager
                .getCookieManagerForSession(sessionType, isProfileIsolated)
                ?.getCookie(safeUrl)
        } catch (t: Throwable) {
            KestrelLog.w(TAG, t) { "Failed reading session cookies for download" }
            null
        }
    }

    private companion object {
        const val TAG = "AndroidWebViewEngine"
    }
}