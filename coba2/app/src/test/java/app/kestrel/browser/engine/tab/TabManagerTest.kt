package app.kestrel.browser.engine.tab

import android.view.ViewGroup
import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.core.model.TabId
import app.kestrel.browser.engine.contract.TabLifecycleState
import app.kestrel.browser.engine.contract.TabNavigationSnapshot
import app.kestrel.browser.engine.contract.WebTabSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TabManagerTest {

    private class FakeWebTabSession(
        override val tabId: TabId,
        override val sessionType: SessionType,
        private val eventLog: MutableList<String>,
    ) : WebTabSession {

        private var _lifecycleState: TabLifecycleState = TabLifecycleState.ACTIVE
        override val lifecycleState: TabLifecycleState
            get() = _lifecycleState

        private val _state = MutableStateFlow(
            TabNavigationSnapshot(
                tabId = tabId,
                sessionType = sessionType,
                lifecycleState = TabLifecycleState.ACTIVE,
                isPrivateProfileIsolated = true,
            ),
        )
        override val state: StateFlow<TabNavigationSnapshot> = _state.asStateFlow()

        var suspendCount = 0
            private set
        var restoreCount = 0
            private set
        var destroyCount = 0
            private set

        override fun loadInput(rawInput: String) {
            loadUrlDirect(rawInput)
        }

        override fun loadUrlDirect(url: String) {
            _state.update {
                it.copy(
                    isOnStartPage = false,
                    currentUrl = url,
                    displayHost = url.removePrefix("https://").removePrefix("http://").substringBefore('/'),
                )
            }
        }

        override fun reload() = Unit
        override fun stopLoading() = Unit
        override fun goBack(): Boolean = false
        override fun goForward(): Boolean = false
        override fun goToStartPage() {
            _state.update { it.copy(isOnStartPage = true, currentUrl = "", displayHost = "") }
        }

        override fun setShieldEnabledForCurrentSite(enabled: Boolean) = Unit

        override fun applyPreferences(
            javaScriptEnabled: Boolean,
            thirdPartyCookiesBlocked: Boolean,
            safeBrowsingEnabled: Boolean,
        ) = Unit

        override fun clearInMemoryWebStateForNormal() = Unit

        override fun proceedPastSslError() = Unit
        override fun cancelSslError() = Unit
        override fun proceedInsecureHttp() = Unit
        override fun cancelInsecureHttp() = Unit
        override fun resolvePermission(promptId: String, granted: Boolean) = Unit
        override fun dismissExternalAppPrompt() = Unit
        override fun dismissBlockedNotice() = Unit
        override fun recoverFromRendererCrash() = Unit
        override fun attachToHost(container: ViewGroup) = Unit
        override fun detachFromHost() = Unit

        override fun onPause() {
            if (_lifecycleState != TabLifecycleState.DISCARDED) {
                _lifecycleState = TabLifecycleState.WARM
                _state.update { it.copy(lifecycleState = TabLifecycleState.WARM) }
            }
        }

        override fun onResume() {
            if (_lifecycleState != TabLifecycleState.DISCARDED) {
                _lifecycleState = TabLifecycleState.ACTIVE
                _state.update { it.copy(lifecycleState = TabLifecycleState.ACTIVE) }
            }
        }

        override fun suspendToDiscarded() {
            if (_lifecycleState == TabLifecycleState.DISCARDED) return
            suspendCount += 1
            _lifecycleState = TabLifecycleState.DISCARDED
            _state.update { it.copy(lifecycleState = TabLifecycleState.DISCARDED) }
            eventLog += "suspend:${sessionType.name}:${tabId.value}"
        }

        override fun restoreIfDiscarded() {
            if (_lifecycleState != TabLifecycleState.DISCARDED) return
            restoreCount += 1
            _lifecycleState = TabLifecycleState.WARM
            _state.update { it.copy(lifecycleState = TabLifecycleState.WARM) }
            eventLog += "restore:${sessionType.name}:${tabId.value}"
        }

        override fun destroy() {
            destroyCount += 1
            eventLog += "destroy:${sessionType.name}:${tabId.value}"
        }
    }

    @Test
    fun initialState_alwaysContainsOneActiveNormalTab() {
        val log = mutableListOf<String>()
        val manager = TabManager(
            maxWarmTabs = 2,
            isPrivateProfileIsolated = true,
            sessionFactory = { id, type -> FakeWebTabSession(id, type, log) },
            onPrivateSessionCleared = { log += "clear_private" },
        )

        val snap = manager.state.value
        assertEquals(1, snap.tabs.size)
        assertEquals(1, snap.normalTabCount)
        assertEquals(0, snap.privateTabCount)
        assertEquals(SessionType.NORMAL, snap.activeSessionType)
        assertEquals(TabLifecycleState.ACTIVE, manager.activeSession.lifecycleState)
        assertTrue(snap.isPrivateProfileIsolated)
    }

    @Test
    fun lruEviction_suspendsOldestWarmTabsAndRestoresWhenReselected() {
        val log = mutableListOf<String>()
        val sessions = linkedMapOf<TabId, FakeWebTabSession>()
        val manager = TabManager(
            maxWarmTabs = 2,
            isPrivateProfileIsolated = true,
            sessionFactory = { id, type ->
                FakeWebTabSession(id, type, log).also { sessions[id] = it }
            },
            onPrivateSessionCleared = { log += "clear_private" },
        )

        val tab1 = manager.activeSession.tabId
        val tab2 = manager.createTab(SessionType.NORMAL)
        val tab3 = manager.createTab(SessionType.NORMAL)
        val tab4 = manager.createTab(SessionType.NORMAL)

        assertEquals(tab4, manager.activeSession.tabId)
        assertEquals(TabLifecycleState.DISCARDED, sessions.getValue(tab1).lifecycleState)
        assertEquals(TabLifecycleState.WARM, sessions.getValue(tab2).lifecycleState)
        assertEquals(TabLifecycleState.WARM, sessions.getValue(tab3).lifecycleState)
        assertEquals(TabLifecycleState.ACTIVE, sessions.getValue(tab4).lifecycleState)
        assertEquals(1, sessions.getValue(tab1).suspendCount)

        // Pilih kembali tab1 yang DISCARDED -> harus restore tab1 dan evict tab2 (LRU tertua).
        assertTrue(manager.selectTab(tab1))
        assertEquals(tab1, manager.activeSession.tabId)
        assertEquals(TabLifecycleState.ACTIVE, sessions.getValue(tab1).lifecycleState)
        assertEquals(1, sessions.getValue(tab1).restoreCount)
        assertEquals(TabLifecycleState.DISCARDED, sessions.getValue(tab2).lifecycleState)
        assertEquals(TabLifecycleState.WARM, sessions.getValue(tab3).lifecycleState)
        assertEquals(TabLifecycleState.WARM, sessions.getValue(tab4).lifecycleState)
    }

    @Test
    fun onTrimMemory_handlesSevereAndUiHiddenWithoutSuspendingActiveTab() {
        val log = mutableListOf<String>()
        val sessions = linkedMapOf<TabId, FakeWebTabSession>()
        val manager = TabManager(
            maxWarmTabs = 3,
            isPrivateProfileIsolated = true,
            sessionFactory = { id, type ->
                FakeWebTabSession(id, type, log).also { sessions[id] = it }
            },
            onPrivateSessionCleared = { log += "clear_private" },
        )

        val tab1 = manager.activeSession.tabId
        val tab2 = manager.createTab(SessionType.NORMAL)
        val tab3 = manager.createTab(SessionType.NORMAL)
        val tab4 = manager.createTab(SessionType.NORMAL) // ACTIVE, warm = {tab1, tab2, tab3}

        // UI_HIDDEN dengan maxWarmTabs = 3 -> pangkas WARM menjadi maksimal 1 (tab3 tersisa WARM)
        manager.onTrimMemory(isBackgroundOrSevere = false, isUiHidden = true)
        assertEquals(TabLifecycleState.DISCARDED, sessions.getValue(tab1).lifecycleState)
        assertEquals(TabLifecycleState.DISCARDED, sessions.getValue(tab2).lifecycleState)
        assertEquals(TabLifecycleState.WARM, sessions.getValue(tab3).lifecycleState)
        assertEquals(TabLifecycleState.ACTIVE, sessions.getValue(tab4).lifecycleState)

        // BACKGROUND / Severe -> suspend seluruh WARM tersisa, pertahankan ACTIVE
        manager.onTrimMemory(isBackgroundOrSevere = true, isUiHidden = false)
        assertEquals(TabLifecycleState.DISCARDED, sessions.getValue(tab3).lifecycleState)
        assertEquals(TabLifecycleState.ACTIVE, sessions.getValue(tab4).lifecycleState)

        // Bila maxWarmTabs <= 1, UI_HIDDEN langsung memangkas WARM menjadi 0
        val lowRamManager = TabManager(
            maxWarmTabs = 1,
            isPrivateProfileIsolated = false,
            sessionFactory = { id, type ->
                FakeWebTabSession(id, type, log).also { sessions[id] = it }
            },
            onPrivateSessionCleared = { log += "clear_private" },
        )
        val lowTab1 = lowRamManager.activeSession.tabId
        val lowTab2 = lowRamManager.createTab(SessionType.NORMAL)
        lowRamManager.onTrimMemory(isBackgroundOrSevere = false, isUiHidden = true)
        assertEquals(TabLifecycleState.DISCARDED, sessions.getValue(lowTab1).lifecycleState)
        assertEquals(TabLifecycleState.ACTIVE, sessions.getValue(lowTab2).lifecycleState)
    }

    @Test
    fun closeTab_callsOnPrivateSessionClearedStrictlyAfterLastPrivateTabDestroyed() {
        val log = mutableListOf<String>()
        val sessions = linkedMapOf<TabId, FakeWebTabSession>()
        val manager = TabManager(
            maxWarmTabs = 3,
            isPrivateProfileIsolated = true,
            sessionFactory = { id, type ->
                FakeWebTabSession(id, type, log).also { sessions[id] = it }
            },
            onPrivateSessionCleared = { log += "clear_private" },
        )

        val normalTab = manager.activeSession.tabId
        val priv1 = manager.createTab(SessionType.PRIVATE)
        val priv2 = manager.createTab(SessionType.PRIVATE)

        // Tutup priv1: masih ada priv2 -> jangan bersihkan profil privat dulu
        manager.closeTab(priv1)
        assertEquals(1, sessions.getValue(priv1).destroyCount)
        assertFalse(log.contains("clear_private"))
        assertEquals(priv2, manager.activeSession.tabId)

        // Tutup priv2 (tab privat terakhir): clear_private wajib dipanggil SETELAH destroy priv2
        manager.closeTab(priv2)
        assertEquals(1, sessions.getValue(priv2).destroyCount)
        assertEquals(normalTab, manager.activeSession.tabId)

        val destroyPriv2Idx = log.indexOf("destroy:PRIVATE:${priv2.value}")
        val clearIdx = log.indexOf("clear_private")
        assertTrue(destroyPriv2Idx >= 0)
        assertTrue("clear_private must happen strictly after last private destroy", clearIdx > destroyPriv2Idx)
        assertEquals(1, log.count { it == "clear_private" })
        assertEquals(0, sessions.getValue(normalTab).destroyCount)
    }

    @Test
    fun burnPrivateTabs_destroysAllPrivateBeforeClearingAndPreservesNormalTabs() {
        val log = mutableListOf<String>()
        val sessions = linkedMapOf<TabId, FakeWebTabSession>()
        val testScope = TestScope(UnconfinedTestDispatcher())

        val manager = TabManager(
            maxWarmTabs = 3,
            isPrivateProfileIsolated = true,
            sessionFactory = { id, type ->
                FakeWebTabSession(id, type, log).also { sessions[id] = it }
            },
            onPrivateSessionCleared = { log += "clear_private" },
            scope = testScope,
        )

        val normalTab1 = manager.activeSession.tabId
        sessions.getValue(normalTab1).loadUrlDirect("https://example.com")
        val normalTab2 = manager.createTab(SessionType.NORMAL, "https://duckduckgo.com")
        val priv1 = manager.createTab(SessionType.PRIVATE, "https://private1.example")
        val priv2 = manager.createTab(SessionType.PRIVATE, "https://private2.example")

        manager.burnPrivateTabs()

        assertEquals(1, sessions.getValue(priv1).destroyCount)
        assertEquals(1, sessions.getValue(priv2).destroyCount)
        assertEquals(0, sessions.getValue(normalTab1).destroyCount)
        assertEquals(0, sessions.getValue(normalTab2).destroyCount)

        // Semua tab privat harus hancur sebelum clear_private dipanggil tepat satu kali
        val clearIndex = log.indexOf("clear_private")
        val destroyPriv1Index = log.indexOf("destroy:PRIVATE:${priv1.value}")
        val destroyPriv2Index = log.indexOf("destroy:PRIVATE:${priv2.value}")
        assertEquals(1, log.count { it == "clear_private" })
        assertTrue(clearIndex > destroyPriv1Index && clearIndex > destroyPriv2Index)

        val snap = manager.state.value
        assertEquals(2, snap.normalTabCount)
        assertEquals(0, snap.privateTabCount)
        assertEquals(SessionType.NORMAL, snap.activeSessionType)
        assertEquals(normalTab2, snap.activeTabId)

        // Kolektor untuk priv1/priv2 harus sudah dibatalkan (tidak mengganggu state setelah burn)
        assertEquals(2, snap.tabs.size)
        assertNotEquals(priv1, snap.activeTabId)

        manager.destroyAll()
    }

    @Test
    fun closeLastRemainingTab_createsFreshNormalStartPageTab() {
        val log = mutableListOf<String>()
        val manager = TabManager(
            maxWarmTabs = 2,
            isPrivateProfileIsolated = false,
            sessionFactory = { id, type -> FakeWebTabSession(id, type, log) },
            onPrivateSessionCleared = { log += "clear_private" },
        )

        val onlyTab = manager.activeSession.tabId
        manager.closeTab(onlyTab)

        val snap = manager.state.value
        assertEquals(1, snap.tabs.size)
        assertEquals(SessionType.NORMAL, snap.activeSessionType)
        assertNotEquals(onlyTab, snap.activeTabId)
        assertTrue(snap.tabs.single().isOnStartPage)
    }

    @Test
    fun recommendedWarmTabs_scalesAppropriatelyByMemoryBudget() {
        assertEquals(1, TabManager.recommendedWarmTabs(isLowRamDevice = true, memoryClassMb = 512))
        assertEquals(1, TabManager.recommendedWarmTabs(isLowRamDevice = false, memoryClassMb = 128))
        assertEquals(2, TabManager.recommendedWarmTabs(isLowRamDevice = false, memoryClassMb = 256))
        assertEquals(3, TabManager.recommendedWarmTabs(isLowRamDevice = false, memoryClassMb = 512))
    }
}