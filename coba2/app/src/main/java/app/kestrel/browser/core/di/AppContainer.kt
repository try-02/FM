package app.kestrel.browser.core.di

import android.content.ComponentCallbacks2
import android.content.Context
import app.kestrel.browser.BuildConfig
import app.kestrel.browser.core.dispatchers.AppDispatchers
import app.kestrel.browser.core.dispatchers.DefaultAppDispatchers
import app.kestrel.browser.core.log.KestrelLog
import app.kestrel.browser.engine.contract.BrowserEngine
import app.kestrel.browser.engine.webview.AndroidWebViewEngine
import app.kestrel.browser.security.PolicyEngine

/**
 * Manual Dependency Injection graph tingkat aplikasi (ADR-003).
 */
class AppContainer(
    applicationContext: Context,
    val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    val isDebugBuild: Boolean = BuildConfig.DEBUG,
    val versionName: String = BuildConfig.VERSION_NAME,
) {
    private val appContext: Context = applicationContext.applicationContext

    val policyEngine: PolicyEngine = PolicyEngine()

    val browserEngine: BrowserEngine = AndroidWebViewEngine(
        applicationContext = appContext,
        dispatchers = dispatchers,
        policyEngine = policyEngine,
    )

    fun onTrimMemory(level: Int) {
        when (level) {
            ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                KestrelLog.d(TAG) { "onTrimMemory: UI_HIDDEN" }
            }
            ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> {
                KestrelLog.d(TAG) { "onTrimMemory: BACKGROUND" }
            }
            else -> {
                KestrelLog.d(TAG) { "onTrimMemory: level=$level" }
            }
        }
    }

    fun onLowMemory() {
        KestrelLog.w(TAG) { "onLowMemory signal received" }
    }

    private companion object {
        const val TAG = "AppContainer"
    }
}