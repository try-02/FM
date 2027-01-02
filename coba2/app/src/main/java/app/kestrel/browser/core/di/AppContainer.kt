package app.kestrel.browser.core.di

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.net.Uri
import app.kestrel.browser.BuildConfig
import app.kestrel.browser.core.dispatchers.AppDispatchers
import app.kestrel.browser.core.dispatchers.DefaultAppDispatchers
import app.kestrel.browser.core.log.KestrelLog
import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.core.model.UserPreferences
import app.kestrel.browser.core.url.UrlClassifier
import app.kestrel.browser.data.db.KestrelDatabase
import app.kestrel.browser.data.download.BrowserDownloadManager
import app.kestrel.browser.data.preferences.UserPreferencesRepository
import app.kestrel.browser.data.repository.BrowserDataRepository
import app.kestrel.browser.engine.contract.BrowserEngine
import app.kestrel.browser.engine.contract.ClearBrowsingDataOptions
import app.kestrel.browser.engine.contract.DownloadRequest
import app.kestrel.browser.engine.tab.TabManager
import app.kestrel.browser.engine.webview.AndroidWebViewEngine
import app.kestrel.browser.security.PolicyEngine
import app.kestrel.browser.security.shield.ShieldEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Manual Dependency Injection graph tingkat aplikasi (ADR-003).
 * Menyambungkan DataStore Preferences, Room 3 Database, ShieldEngine, PolicyEngine,
 * BrowserEngine, dan TabManager secara non-blocking (nol runBlocking di Main Thread).
 */
class AppContainer(
    applicationContext: Context,
    val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    val isDebugBuild: Boolean = BuildConfig.DEBUG,
    val versionName: String = BuildConfig.VERSION_NAME,
) {
    private val appContext: Context = applicationContext.applicationContext
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatchers.mainImmediate)

    val preferencesRepository: UserPreferencesRepository = UserPreferencesRepository(appContext)
    val database: KestrelDatabase = KestrelDatabase.getInstance(appContext)
    val dataRepository: BrowserDataRepository = BrowserDataRepository(
        bookmarkDao = database.bookmarkDao(),
        historyDao = database.historyDao(),
        siteSettingDao = database.siteSettingDao(),
    )

    val currentPreferences: StateFlow<UserPreferences> = preferencesRepository.preferences
        .stateIn(
            scope = appScope,
            started = SharingStarted.Eagerly,
            initialValue = UserPreferences(),
        )

    val policyEngine: PolicyEngine = PolicyEngine()
    val shieldEngine: ShieldEngine = ShieldEngine()

    val browserEngine: BrowserEngine = AndroidWebViewEngine(
        applicationContext = appContext,
        dispatchers = dispatchers,
        policyEngine = policyEngine,
        shieldEngine = shieldEngine,
        onPageVisitedForHistory = ::recordHistoryVisitAsync,
        onNormalSiteShieldChanged = ::persistNormalSiteShieldAsync,
    )

    private val _webNewTabEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val webNewTabEvents: SharedFlow<Unit> = _webNewTabEvents.asSharedFlow()

    val downloadManager: BrowserDownloadManager = BrowserDownloadManager(
        applicationContext = appContext,
        dispatchers = dispatchers,
        scope = appScope,
        policyEngine = policyEngine,
        cookieHeaderProvider = browserEngine::resolveCookieHeader,
        gpcHeaderProvider = ::shouldSendGpcForUrl,
    )

    val tabManager: TabManager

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

        appScope.launch {
            currentPreferences.collect { prefs ->
                browserEngine.updatePreferences(prefs)
                tabManager.applyPreferencesToAllSessions(prefs)
            }
        }

        appScope.launch {
            dataRepository.observeNormalShieldPausedHosts().collect { pausedHosts ->
                shieldEngine.replaceAllowlist(SessionType.NORMAL, pausedHosts)
            }
        }
    }

    suspend fun clearBrowsingData(options: ClearBrowsingDataOptions) {
        if (options.clearPrivateTabs) {
            withContext(dispatchers.mainImmediate) {
                tabManager.burnPrivateTabs()
            }
        }
        if (options.clearHistory) {
            withContext(dispatchers.io) {
                dataRepository.clearHistoryAll()
            }
        }
        if (options.clearBookmarks) {
            withContext(dispatchers.io) {
                dataRepository.clearAllBookmarks()
            }
        }
        if (options.clearNormalSiteSettings) {
            withContext(dispatchers.io) {
                dataRepository.clearAllSiteSettings()
            }
            shieldEngine.clearSession(SessionType.NORMAL)
            policyEngine.clearSession(SessionType.NORMAL)
            withContext(dispatchers.mainImmediate) {
                tabManager.applyPreferencesToAllSessions(currentPreferences.value)
            }
        }
        if (options.clearNormalCookiesAndSiteData) {
            withContext(dispatchers.mainImmediate) {
                browserEngine.clearNormalCookiesAndSiteData()
                tabManager.clearNormalWebStateAcrossTabs()
            }
        }
    }

    /**
     * Memulai unduhan yang sudah dikonfirmasi pengguna.
     * [targetSafUri] wajib diisi pada API 26–28 (hasil ACTION_CREATE_DOCUMENT); null pada API 29+.
     */
    fun startDownload(request: DownloadRequest, targetSafUri: Uri? = null) {
        downloadManager.startDownload(request, targetSafUri)
    }

    private fun shouldSendGpcForUrl(sessionType: SessionType, url: String): Boolean {
        if (!shieldEngine.isEnabledGlobally) return false
        val host = UrlClassifier.parseUrlInfo(url)?.host ?: return false
        return !shieldEngine.isSiteAllowlisted(sessionType, host)
    }

    private fun recordHistoryVisitAsync(
        sessionType: SessionType,
        url: String,
        title: String,
    ) {
        if (sessionType != SessionType.NORMAL) return
        val timestamp = System.currentTimeMillis()
        appScope.launch(dispatchers.io) {
            dataRepository.recordHistoryVisit(
                sessionType = SessionType.NORMAL,
                rawUrl = url,
                rawTitle = title,
                nowMillis = timestamp,
            )
        }
    }

    private fun persistNormalSiteShieldAsync(host: String, paused: Boolean) {
        val timestamp = System.currentTimeMillis()
        appScope.launch(dispatchers.io) {
            dataRepository.setSiteShieldPaused(
                sessionType = SessionType.NORMAL,
                rawHost = host,
                paused = paused,
                nowMillis = timestamp,
            )
        }
    }

    private fun handleOpenNewTab(safeUrl: String, requestedType: SessionType) {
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