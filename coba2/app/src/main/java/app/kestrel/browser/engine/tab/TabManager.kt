package app.kestrel.browser.engine.tab

import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.core.model.TabId
import app.kestrel.browser.core.model.UserPreferences
import app.kestrel.browser.engine.contract.TabLifecycleState
import app.kestrel.browser.engine.contract.WebTabSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class TabSummary(
    val tabId: TabId,
    val sessionType: SessionType,
    val lifecycleState: TabLifecycleState,
    val isOnStartPage: Boolean,
    val currentUrl: String,
    val displayHost: String,
    val title: String,
    val isActive: Boolean,
)

data class TabManagerSnapshot(
    val tabs: List<TabSummary>,
    val activeTabId: TabId,
    val activeSessionType: SessionType,
    val normalTabCount: Int,
    val privateTabCount: Int,
    val isPrivateProfileIsolated: Boolean,
)

/**
 * Pengelola siklus hidup multi-tab murni Kotlin (JVM-testable tanpa kelas Android SDK):
 * - Selalu mempertahankan minimal 1 tab NORMAL aktif (tidak pernah kosong).
 * - Menerapkan LRU eviction dari WARM -> DISCARDED saat jumlah tab WARM melampaui batas RAM (`maxWarmTabs`)
 *   maupun sinyal tekanan memori `onTrimMemory`.
 * - Menjamin seluruh tab PRIVATE di-`destroy()` terlebih dahulu SEBELUM memanggil `onPrivateSessionCleared()`.
 */
class TabManager(
    private val maxWarmTabs: Int = DEFAULT_MAX_WARM_TABS,
    private val isPrivateProfileIsolated: Boolean,
    private val sessionFactory: (TabId, SessionType) -> WebTabSession,
    private val onPrivateSessionCleared: () -> Unit,
    private val scope: CoroutineScope? = null,
) {

    private data class ManagedTab(
        val session: WebTabSession,
        var lastActiveOrder: Long,
        var observationJob: Job? = null,
    )

    private val lock = Any()
    private val orderedTabs = mutableListOf<ManagedTab>()
    private var activeId: TabId
    private var accessCounter = 0L
    private var everCreatedPrivateTab = false

    private val _state: MutableStateFlow<TabManagerSnapshot>
    val state: StateFlow<TabManagerSnapshot>
        get() = _state.asStateFlow()

    val activeSession: WebTabSession
        get() = synchronized(lock) {
            orderedTabs.first { it.session.tabId == activeId }.session
        }

    init {
        val normalizedCap = maxWarmTabs.coerceAtLeast(0)
        val initialTab = createManagedTabLocked(SessionType.NORMAL, nextOrderLocked())
        initialTab.session.onResume()
        orderedTabs.add(initialTab)
        activeId = initialTab.session.tabId
        _state = MutableStateFlow(buildSnapshotLocked())
        if (normalizedCap < 0) {
            // Unreachable due to coerceAtLeast(0); keeps structure explicit.
        }
    }

    fun createTab(
        sessionType: SessionType,
        initialUrl: String? = null,
        selectImmediately: Boolean = true,
    ): TabId {
        val newTabId: TabId
        synchronized(lock) {
            if (sessionType == SessionType.PRIVATE) {
                everCreatedPrivateTab = true
            }

            val created = createManagedTabLocked(sessionType, nextOrderLocked())
            newTabId = created.session.tabId
            orderedTabs.add(created)

            if (selectImmediately) {
                val previous = findManagedTabLocked(activeId)
                previous?.let {
                    it.lastActiveOrder = nextOrderLocked()
                    it.session.onPause()
                }
                activeId = newTabId
                created.lastActiveOrder = nextOrderLocked()
                created.session.onResume()
            } else {
                created.session.onPause()
            }

            trimWarmTabsToLimitLocked(maxWarmTabs.coerceAtLeast(0))

            if (!initialUrl.isNullOrBlank()) {
                created.session.loadUrlDirect(initialUrl)
            }

            publishSnapshotLocked()
        }
        return newTabId
    }

    fun selectTab(tabId: TabId): Boolean {
        synchronized(lock) {
            val target = findManagedTabLocked(tabId) ?: return false
            if (tabId == activeId) {
                target.lastActiveOrder = nextOrderLocked()
                target.session.restoreIfDiscarded()
                target.session.onResume()
                publishSnapshotLocked()
                return true
            }

            val previous = findManagedTabLocked(activeId)
            previous?.let {
                it.lastActiveOrder = nextOrderLocked()
                it.session.onPause()
            }

            activeId = tabId
            target.lastActiveOrder = nextOrderLocked()
            target.session.restoreIfDiscarded()
            target.session.onResume()

            trimWarmTabsToLimitLocked(maxWarmTabs.coerceAtLeast(0))
            publishSnapshotLocked()
            return true
        }
    }

    fun closeTab(tabId: TabId) {
        val closingTab: ManagedTab
        val shouldClearPrivateSession: Boolean

        synchronized(lock) {
            val index = orderedTabs.indexOfFirst { it.session.tabId == tabId }
            if (index < 0) return

            closingTab = orderedTabs.removeAt(index)
            closingTab.observationJob?.cancel()
            closingTab.observationJob = null

            val wasPrivate = closingTab.session.sessionType == SessionType.PRIVATE
            val remainingPrivate = orderedTabs.count { it.session.sessionType == SessionType.PRIVATE }
            shouldClearPrivateSession = wasPrivate && remainingPrivate == 0
            if (shouldClearPrivateSession) {
                everCreatedPrivateTab = false
            }

            if (orderedTabs.isEmpty()) {
                val replacement = createManagedTabLocked(SessionType.NORMAL, nextOrderLocked())
                orderedTabs.add(replacement)
                activeId = replacement.session.tabId
                replacement.session.onResume()
            } else if (tabId == activeId) {
                val sameTypeTab = orderedTabs
                    .filter { it.session.sessionType == closingTab.session.sessionType }
                    .maxByOrNull { it.lastActiveOrder }
                val fallbackIndex = index.coerceAtMost(orderedTabs.lastIndex)
                val nextActive = sameTypeTab ?: orderedTabs[fallbackIndex]

                activeId = nextActive.session.tabId
                nextActive.lastActiveOrder = nextOrderLocked()
                nextActive.session.restoreIfDiscarded()
                nextActive.session.onResume()
            }

            publishSnapshotLocked()
        }

        closingTab.session.destroy()
        if (shouldClearPrivateSession) {
            onPrivateSessionCleared()
        }
    }

    fun burnPrivateTabs() {
        val toDestroy: List<ManagedTab>
        val shouldClearPrivateSession: Boolean

        synchronized(lock) {
            toDestroy = orderedTabs.filter { it.session.sessionType == SessionType.PRIVATE }
            orderedTabs.removeAll { it.session.sessionType == SessionType.PRIVATE }

            toDestroy.forEach { tab ->
                tab.observationJob?.cancel()
                tab.observationJob = null
            }

            shouldClearPrivateSession = toDestroy.isNotEmpty() || everCreatedPrivateTab
            everCreatedPrivateTab = false

            if (orderedTabs.isEmpty()) {
                val freshNormal = createManagedTabLocked(SessionType.NORMAL, nextOrderLocked())
                orderedTabs.add(freshNormal)
                activeId = freshNormal.session.tabId
                freshNormal.session.onResume()
            } else if (orderedTabs.none { it.session.tabId == activeId }) {
                val nextNormal = orderedTabs.maxByOrNull { it.lastActiveOrder } ?: orderedTabs.first()
                activeId = nextNormal.session.tabId
                nextNormal.lastActiveOrder = nextOrderLocked()
                nextNormal.session.restoreIfDiscarded()
                nextNormal.session.onResume()
            }

            publishSnapshotLocked()
        }

        for (tab in toDestroy) {
            tab.session.destroy()
        }
        if (shouldClearPrivateSession) {
            onPrivateSessionCleared()
        }
    }

    fun applyPreferencesToAllSessions(prefs: UserPreferences) {
        val sessionsSnapshot = synchronized(lock) {
            orderedTabs.map { it.session }
        }
        for (session in sessionsSnapshot) {
            session.applyPreferences(
                javaScriptEnabled = prefs.javaScriptEnabled,
                thirdPartyCookiesBlocked = prefs.thirdPartyCookiesBlocked,
                safeBrowsingEnabled = prefs.safeBrowsingEnabled,
            )
        }
    }

    fun clearNormalWebStateAcrossTabs() {
        val normalSessions = synchronized(lock) {
            orderedTabs
                .filter { it.session.sessionType == SessionType.NORMAL }
                .map { it.session }
        }
        for (session in normalSessions) {
            session.clearInMemoryWebStateForNormal()
        }
    }

    fun onTrimMemory(
        isBackgroundOrSevere: Boolean,
        isUiHidden: Boolean,
    ) {
        synchronized(lock) {
            when {
                isBackgroundOrSevere -> {
                    trimWarmTabsToLimitLocked(0)
                    publishSnapshotLocked()
                }
                isUiHidden -> {
                    val uiHiddenLimit = if (maxWarmTabs <= 1) 0 else 1
                    trimWarmTabsToLimitLocked(uiHiddenLimit)
                    publishSnapshotLocked()
                }
            }
        }
    }

    fun destroyAll() {
        val allTabs: List<ManagedTab>
        val shouldClearPrivateSession: Boolean

        synchronized(lock) {
            allTabs = orderedTabs.toList()
            orderedTabs.clear()
            allTabs.forEach { tab ->
                tab.observationJob?.cancel()
                tab.observationJob = null
            }
            shouldClearPrivateSession =
                everCreatedPrivateTab || allTabs.any { it.session.sessionType == SessionType.PRIVATE }
            everCreatedPrivateTab = false
        }

        for (tab in allTabs) {
            tab.session.destroy()
        }
        if (shouldClearPrivateSession) {
            onPrivateSessionCleared()
        }
    }

    private fun createManagedTabLocked(
        sessionType: SessionType,
        order: Long,
    ): ManagedTab {
        val tabId = TabId.create()
        val session = sessionFactory(tabId, sessionType)
        val managed = ManagedTab(
            session = session,
            lastActiveOrder = order,
        )
        managed.observationJob = scope?.launch {
            session.state.collect {
                synchronized(lock) {
                    if (orderedTabs.any { it.session.tabId == tabId }) {
                        publishSnapshotLocked()
                    }
                }
            }
        }
        return managed
    }

    private fun trimWarmTabsToLimitLocked(limit: Int) {
        val safeLimit = limit.coerceAtLeast(0)
        val warmTabs = orderedTabs
            .filter {
                it.session.tabId != activeId &&
                    it.session.lifecycleState == TabLifecycleState.WARM
            }
            .sortedBy { it.lastActiveOrder }

        val excess = (warmTabs.size - safeLimit).coerceAtLeast(0)
        for (i in 0 until excess) {
            warmTabs[i].session.suspendToDiscarded()
        }
    }

    private fun findManagedTabLocked(tabId: TabId): ManagedTab? {
        return orderedTabs.firstOrNull { it.session.tabId == tabId }
    }

    private fun nextOrderLocked(): Long {
        accessCounter += 1L
        return accessCounter
    }

    private fun publishSnapshotLocked() {
        _state.value = buildSnapshotLocked()
    }

    private fun buildSnapshotLocked(): TabManagerSnapshot {
        val currentActive = orderedTabs.first { it.session.tabId == activeId }
        val summaries = orderedTabs.map { managed ->
            val snap = managed.session.state.value
            TabSummary(
                tabId = managed.session.tabId,
                sessionType = managed.session.sessionType,
                lifecycleState = managed.session.lifecycleState,
                isOnStartPage = snap.isOnStartPage,
                currentUrl = snap.currentUrl,
                displayHost = snap.displayHost,
                title = snap.title,
                isActive = managed.session.tabId == activeId,
            )
        }

        val normalCount = orderedTabs.count { it.session.sessionType == SessionType.NORMAL }
        val privateCount = orderedTabs.count { it.session.sessionType == SessionType.PRIVATE }

        return TabManagerSnapshot(
            tabs = summaries,
            activeTabId = activeId,
            activeSessionType = currentActive.session.sessionType,
            normalTabCount = normalCount,
            privateTabCount = privateCount,
            isPrivateProfileIsolated = isPrivateProfileIsolated,
        )
    }

    companion object {
        const val DEFAULT_MAX_WARM_TABS = 2

        fun recommendedWarmTabs(isLowRamDevice: Boolean, memoryClassMb: Int): Int {
            return when {
                isLowRamDevice || memoryClassMb <= 128 -> 1
                memoryClassMb <= 256 -> 2
                else -> 3
            }
        }
    }
}