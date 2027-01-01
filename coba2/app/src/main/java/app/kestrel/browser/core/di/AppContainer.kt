package app.kestrel.browser.core.di

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import app.kestrel.browser.BuildConfig
import app.kestrel.browser.core.dispatchers.AppDispatchers
import app.kestrel.browser.core.dispatchers.DefaultAppDispatchers
import app.kestrel.browser.core.log.KestrelLog
import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.engine.contract.BrowserEngine
import app.kestrel.browser.engine.tab.TabManager
import app.kestrel.browser.engine.webview.AndroidWebViewEngine
import app.kestrel.browser.security.PolicyEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Manual Dependency Injection graph tingkat aplikasi (ADR-003).
 * Memegang TabManager tingkat aplikasi sehingga tab NORMAL tetap terjaga melintasi
 * recreate Activity sementara, dengan jaminan zero Activity leak lewat detachFromHost().
 */
class AppContainer(
    applicationContext: Context,
    val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    val isDebugBuild: Boolean = BuildConfig.DEBUG,
    val versionName: String = BuildConfig.VERSION_NAME,
) {
    private val appContext: Context = applicationContext.applicationContext
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatchers.mainImmediate)

    val policyEngine: PolicyEngine = PolicyEngine()

    val browserEngine: BrowserEngine = AndroidWebViewEngine(
        applicationContext = appContext,
        dispatchers = dispatchers,
        policyEngine = policyEngine,
    )

    private val _webNewTabEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val webNewTabEvents: SharedFlow<Unit> = _webNewTabEvents.asSharedFlow()

    lateinit var tabManager: TabManager
        private set

    init {
        tabManager = TabManager(
            maxWarmTabs = computeRecommendedWarmTabs(appContext),
            isPrivateProfileIsolated = browserEngine.isPrivateProfileIsolated,
            sessionFactory = { tabId, sessionType ->
                browserEngine.createSession(
                    tabId = tabId,
                    sessionType = sessionType,
                    onOpenNewTabRequested = ::handleOpenNewTab,
                )
            },
            onPrivateSessionCleared = {
                browserEngine.clearSessionData(SessionType.PRIVATE)
            },
            scope = appScope,
        )
    }

    private fun handleOpenNewTab(safeUrl: String, requestedType: SessionType) {
        if (!::tabManager.isInitialized) return
        tabManager.createTab(
            sessionType = requestedType,
            initialUrl = safeUrl,
            selectImmediately = true,
        )
        _webNewTabEvents.tryEmit(Unit)
    }

    fun onTrimMemory(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> {
                KestrelLog.d(TAG) { "onTrimMemory: background/severe level=$level" }
                tabManager.onTrimMemory(isBackgroundOrSevere = true, isUiHidden = false)
            }
            level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                KestrelLog.d(TAG) { "onTrimMemory: UI_HIDDEN" }
                tabManager.onTrimMemory(isBackgroundOrSevere = false, isUiHidden = true)
            }
            else -> {
                KestrelLog.d(TAG) { "onTrimMemory: level=$level" }
            }
        }
    }

    fun onLowMemory() {
        KestrelLog.w(TAG) { "onLowMemory signal received" }
        tabManager.onTrimMemory(isBackgroundOrSevere = true, isUiHidden = false)
    }

    private fun computeRecommendedWarmTabs(context: Context): Int {
        val activityManager = context.getSystemService(ActivityManager::class.java)
        return if (activityManager != null) {
            TabManager.recommendedWarmTabs(
                isLowRamDevice = activityManager.isLowRamDevice,
                memoryClassMb = activityManager.memoryClass,
            )
        } else {
            TabManager.DEFAULT_MAX_WARM_TABS
        }
    }

    private companion object {
        const val TAG = "AppContainer"
    }
}