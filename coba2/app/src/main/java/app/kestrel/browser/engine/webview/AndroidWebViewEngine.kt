package app.kestrel.browser.engine.webview

import android.content.Context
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
import app.kestrel.browser.core.model.WebCapabilitySnapshot
import app.kestrel.browser.engine.contract.BrowserEngine
import app.kestrel.browser.engine.contract.WebTabSession
import app.kestrel.browser.security.PolicyEngine
import kotlinx.coroutines.asExecutor
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Implementasi BrowserEngine berbasis Android System WebView + androidx.webkit:1.18.0.
 *
 * Catatan isolasi mode privat (Fase 1):
 * Integrasi ProfileStore multi-profile dijadwalkan pada Fase 2; hingga Fase 2 diaktifkan,
 * pembersihan data privat membersihkan policy in-memory dan form data tanpa menghapus cookie sesi NORMAL.
 */
class AndroidWebViewEngine(
    applicationContext: Context,
    private val dispatchers: AppDispatchers,
    private val policyEngine: PolicyEngine,
    private val safeBrowsingEnabledByDefault: Boolean = true,
) : BrowserEngine {

    private val appContext = applicationContext.applicationContext
    private val warmupStarted = AtomicBoolean(false)

    override val capabilities: WebCapabilitySnapshot by lazy {
        WebViewCapability.inspect(appContext)
    }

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

        // Guard executor terhadap MissingWebViewPackageException pada beberapa build Android/emulator.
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
                        WebViewCapability.startSafeBrowsingIfSupported(
                            context = appContext,
                            enabled = safeBrowsingEnabledByDefault,
                        )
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

    override fun createSession(tabId: TabId, sessionType: SessionType): WebTabSession {
        return WebViewTabSession(
            applicationContext = appContext,
            tabId = tabId,
            sessionType = sessionType,
            policyEngine = policyEngine,
            safeBrowsingEnabled = safeBrowsingEnabledByDefault,
        )
    }

    override fun clearSessionData(sessionType: SessionType) {
        policyEngine.clearSession(sessionType)
        if (sessionType == SessionType.PRIVATE) {
            try {
                if (WebViewCompat.getCurrentWebViewPackage(appContext) != null) {
                    @Suppress("DEPRECATION")
                    WebViewDatabase.getInstance(appContext).clearFormData()
                }
            } catch (t: Throwable) {
                KestrelLog.w(TAG, t) { "Failed to clear WebView form data" }
            }
        }
    }

    private companion object {
        const val TAG = "AndroidWebViewEngine"
    }
}