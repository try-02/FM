package app.kestrel.browser.core.di

import android.content.ComponentCallbacks2
import app.kestrel.browser.BuildConfig
import app.kestrel.browser.core.dispatchers.AppDispatchers
import app.kestrel.browser.core.dispatchers.DefaultAppDispatchers
import app.kestrel.browser.core.log.KestrelLog

/**
 * Manual Dependency Injection graph tingkat aplikasi (ADR-003).
 * Pada Fase 1–2 akan menjadi penyedia BrowserEngine, PolicyEngine, dan TabManager.
 */
class AppContainer(
    val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    val isDebugBuild: Boolean = BuildConfig.DEBUG,
    val versionName: String = BuildConfig.VERSION_NAME,
) {
    /**
     * Hook sinyal tekanan memori OS (Android 14–17 hanya mengirim UI_HIDDEN & BACKGROUND,
     * dengan konstanta running/moderate lama sudah deprecated di API 35).
     */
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