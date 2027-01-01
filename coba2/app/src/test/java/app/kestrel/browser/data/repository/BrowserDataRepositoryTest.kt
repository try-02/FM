package app.kestrel.browser.data.repository

import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.data.db.BookmarkDao
import app.kestrel.browser.data.db.BookmarkEntity
import app.kestrel.browser.data.db.HistoryDao
import app.kestrel.browser.data.db.HistoryEntity
import app.kestrel.browser.data.db.SiteSettingDao
import app.kestrel.browser.data.db.SiteSettingEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserDataRepositoryTest {

    private class FakeBookmarkDao : BookmarkDao {
        private var nextId = 1L
        private val items = mutableListOf<BookmarkEntity>()
        private val flow = MutableStateFlow<List<BookmarkEntity>>(emptyList())

        var totalCalls = 0
            private set

        private fun publish() {
            flow.value = items.sortedWith(
                compareByDescending<BookmarkEntity> { it.createdAtMillis }
                    .thenByDescending { it.id },
            )
        }

        override fun observeAll(): Flow<List<BookmarkEntity>> = flow

        override fun isBookmarkedFlow(url: String): Flow<Boolean> = flow.map { list ->
            list.any { it.url == url }
        }

        override suspend fun getByUrl(url: String): BookmarkEntity? {
            totalCalls += 1
            return items.firstOrNull { it.url == url }
        }

        override suspend fun upsert(entity: BookmarkEntity) {
            totalCalls += 1
            val idxById = if (entity.id != 0L) items.indexOfFirst { it.id == entity.id } else -1
            if (idxById >= 0) {
                items[idxById] = entity
            } else {
                check(items.none { it.url == entity.url }) {
                    "UNIQUE constraint failed: bookmarks.url"
                }
                items += entity.copy(id = nextId++)
            }
            publish()
        }

        override suspend fun deleteByUrl(url: String) {
            totalCalls += 1
            items.removeAll { it.url == url }
            publish()
        }

        override suspend fun deleteById(id: Long) {
            totalCalls += 1
            items.removeAll { it.id == id }
            publish()
        }

        override suspend fun deleteAll() {
            totalCalls += 1
            items.clear()
            publish()
        }
    }

    private class FakeHistoryDao : HistoryDao {
        private var nextId = 1L
        val items = mutableListOf<HistoryEntity>()
        private val flow = MutableStateFlow<List<HistoryEntity>>(emptyList())

        var totalCalls = 0
            private set
        var pruneCalls = 0
            private set

        private fun publish() {
            flow.value = items.sortedWith(
                compareByDescending<HistoryEntity> { it.lastVisitedAtMillis }
                    .thenByDescending { it.id },
            )
        }

        override fun observeRecent(limit: Int): Flow<List<HistoryEntity>> = flow.map { list ->
            list.take(limit)
        }

        override suspend fun getByUrl(url: String): HistoryEntity? {
            totalCalls += 1
            return items.firstOrNull { it.url == url }
        }

        override suspend fun insert(entity: HistoryEntity): Long {
            totalCalls += 1
            if (items.any { it.url == entity.url }) return -1L
            val newId = nextId++
            items += entity.copy(id = newId)
            publish()
            return newId
        }

        override suspend fun updateVisit(
            url: String,
            title: String,
            displayHost: String,
            lastVisitedAtMillis: Long,
        ): Int {
            totalCalls += 1
            val idx = items.indexOfFirst { it.url == url }
            if (idx < 0) return 0
            val existing = items[idx]
            items[idx] = existing.copy(
                title = title,
                displayHost = displayHost,
                visitCount = existing.visitCount + 1,
                lastVisitedAtMillis = lastVisitedAtMillis,
            )
            publish()
            return 1
        }

        override suspend fun deleteById(id: Long) {
            totalCalls += 1
            items.removeAll { it.id == id }
            publish()
        }

        override suspend fun deleteSince(sinceMillis: Long) {
            totalCalls += 1
            items.removeAll { it.lastVisitedAtMillis >= sinceMillis }
            publish()
        }

        override suspend fun deleteAll() {
            totalCalls += 1
            items.clear()
            publish()
        }

        override suspend fun pruneOverflow(keepLimit: Int) {
            totalCalls += 1
            pruneCalls += 1
            val sorted = items.sortedWith(
                compareByDescending<HistoryEntity> { it.lastVisitedAtMillis }
                    .thenByDescending { it.id },
            )
            items.clear()
            items.addAll(sorted.take(keepLimit))
            publish()
        }
    }

    private class FakeSiteSettingDao : SiteSettingDao {
        private val map = LinkedHashMap<String, SiteSettingEntity>()
        private val flow = MutableStateFlow<List<String>>(emptyList())

        var totalCalls = 0
            private set

        private fun publish() {
            flow.value = map.values
                .filter { it.shieldPaused }
                .map { it.host }
                .sorted()
        }

        override fun observeAllNormalShieldPausedHosts(): Flow<List<String>> = flow

        override suspend fun getByHost(host: String): SiteSettingEntity? {
            totalCalls += 1
            return map[host]
        }

        override suspend fun upsert(entity: SiteSettingEntity) {
            totalCalls += 1
            map[entity.host] = entity
            publish()
        }

        override suspend fun deleteByHost(host: String) {
            totalCalls += 1
            map.remove(host)
            publish()
        }

        override suspend fun deleteAll() {
            totalCalls += 1
            map.clear()
            publish()
        }
    }

    @Test
    fun recordHistoryVisit_privateMode_isStrictNoOpWithZeroDaoCalls() = runTest {
        val bookmarkDao = FakeBookmarkDao()
        val historyDao = FakeHistoryDao()
        val siteSettingDao = FakeSiteSettingDao()
        val repo = BrowserDataRepository(bookmarkDao, historyDao, siteSettingDao)

        val recorded = repo.recordHistoryVisit(
            sessionType = SessionType.PRIVATE,
            rawUrl = "https://secret.example.com/account?token=123",
            rawTitle = "Secret Page",
            nowMillis = 1000L,
        )

        assertFalse(recorded)
        assertEquals(0, historyDao.totalCalls)
        assertTrue(historyDao.items.isEmpty())
    }

    @Test
    fun recordHistoryVisit_normalMode_insertsAndIncrementsVisitCount() = runTest {
        val bookmarkDao = FakeBookmarkDao()
        val historyDao = FakeHistoryDao()
        val siteSettingDao = FakeSiteSettingDao()
        val repo = BrowserDataRepository(bookmarkDao, historyDao, siteSettingDao)

        assertTrue(
            repo.recordHistoryVisit(
                sessionType = SessionType.NORMAL,
                rawUrl = "HTTPS://Example.COM/article?id=1",
                rawTitle = "Article One",
                nowMillis = 1000L,
            ),
        )
        assertTrue(
            repo.recordHistoryVisit(
                sessionType = SessionType.NORMAL,
                rawUrl = "https://example.com/article?id=1",
                rawTitle = "Article One Updated",
                nowMillis = 2500L,
            ),
        )

        val entries = repo.observeRecentHistory().first()
        assertEquals(1, entries.size)
        val entry = entries.single()
        assertEquals("https://example.com/article?id=1", entry.url)
        assertEquals("Article One Updated", entry.title)
        assertEquals("example.com", entry.displayHost)
        assertEquals(2, entry.visitCount)
        assertEquals(2500L, entry.lastVisitedAtMillis)
        assertTrue(historyDao.pruneCalls >= 2)
    }

    @Test
    fun bookmarksAndHistory_rejectDangerousUrls_andStripUserInfoCredentials() = runTest {
        val bookmarkDao = FakeBookmarkDao()
        val historyDao = FakeHistoryDao()
        val siteSettingDao = FakeSiteSettingDao()
        val repo = BrowserDataRepository(bookmarkDao, historyDao, siteSettingDao)

        val dangerousUrls = listOf(
            null,
            "",
            "javascript:alert(1)",
            "file:///etc/passwd",
            "content://com.android.contacts/data/1",
            "data:text/html,<script>alert(1)</script>",
            "about:blank",
            "https://trusted.com\\@evil.com",
        )

        dangerousUrls.forEach { badUrl ->
            assertFalse(repo.addOrUpdateBookmark(badUrl, "Bad", 100L))
            assertFalse(repo.recordHistoryVisit(SessionType.NORMAL, badUrl, "Bad", 100L))
        }
        assertEquals(0, bookmarkDao.totalCalls)
        assertEquals(0, historyDao.totalCalls)

        // Kredensial userInfo pada URL harus dibuang sebelum disimpan
        val phishingUrl = "https://bank.com:pass@evil.com/login"
        assertTrue(repo.addOrUpdateBookmark(phishingUrl, "Login", 200L))
        assertTrue(repo.recordHistoryVisit(SessionType.NORMAL, phishingUrl, "Login", 200L))

        val savedBookmark = repo.observeBookmarks().first().single()
        assertEquals("https://evil.com/login", savedBookmark.url)
        assertFalse(savedBookmark.url.contains("bank.com"))
        assertFalse(savedBookmark.url.contains("pass"))

        val savedHistory = repo.observeRecentHistory().first().single()
        assertEquals("https://evil.com/login", savedHistory.url)
    }

    @Test
    fun titles_areSanitizedFromBiDiCrlfAndTruncatedSafely() = runTest {
        val bookmarkDao = FakeBookmarkDao()
        val historyDao = FakeHistoryDao()
        val siteSettingDao = FakeSiteSettingDao()
        val repo = BrowserDataRepository(bookmarkDao, historyDao, siteSettingDao)

        assertTrue(
            repo.addOrUpdateBookmark(
                rawUrl = "https://example.com/a",
                rawTitle = "Hello\u202EWorld\r\n   Next\tLine",
                nowMillis = 100L,
            ),
        )
        // Pembaruan bookmark di URL yang sama harus memperbarui judul tanpa melanggar UNIQUE(url)
        // dan mempertahankan createdAtMillis awal.
        val longTitle = "Kestrel ".repeat(50)
        assertTrue(
            repo.addOrUpdateBookmark(
                rawUrl = "https://example.com/a",
                rawTitle = "  \u202E$longTitle  ",
                nowMillis = 500L,
            ),
        )

        val bookmarks = repo.observeBookmarks().first()
        assertEquals(1, bookmarks.size)
        val bm = bookmarks.single()
        assertEquals(100L, bm.createdAtMillis)
        assertEquals(BrowserDataRepository.MAX_TITLE_LENGTH, bm.title.length)
        assertFalse(bm.title.contains('\u202E'))

        // Judul kosong / hanya karakter BiDi jatuh kembali aman ke displayHost
        assertTrue(
            repo.recordHistoryVisit(
                sessionType = SessionType.NORMAL,
                rawUrl = "https://example.org/test",
                rawTitle = "\u202E\u200B\r\n",
                nowMillis = 300L,
            ),
        )
        val hist = repo.observeRecentHistory().first().single()
        assertEquals("example.org", hist.title)
    }

    @Test
    fun setSiteShieldPaused_isolatesPrivateModeAndPersistsNormalOnly() = runTest {
        val bookmarkDao = FakeBookmarkDao()
        val historyDao = FakeHistoryDao()
        val siteSettingDao = FakeSiteSettingDao()
        val repo = BrowserDataRepository(bookmarkDao, historyDao, siteSettingDao)

        assertFalse(
            repo.setSiteShieldPaused(
                sessionType = SessionType.PRIVATE,
                rawHost = "tracker.example.com",
                paused = true,
                nowMillis = 1000L,
            ),
        )
        assertEquals(0, siteSettingDao.totalCalls)

        assertTrue(
            repo.setSiteShieldPaused(
                sessionType = SessionType.NORMAL,
                rawHost = "WWW.News.Example.COM.",
                paused = true,
                nowMillis = 1000L,
            ),
        )
        assertTrue(repo.isNormalSiteShieldPaused("www.news.example.com"))
        assertEquals(listOf("www.news.example.com"), repo.observeNormalShieldPausedHosts().first())

        assertTrue(
            repo.setSiteShieldPaused(
                sessionType = SessionType.NORMAL,
                rawHost = "www.news.example.com",
                paused = false,
                nowMillis = 2000L,
            ),
        )
        assertFalse(repo.isNormalSiteShieldPaused("www.news.example.com"))
        assertTrue(repo.observeNormalShieldPausedHosts().first().isEmpty())
    }

    @Test
    fun historyPruneAndClearOperations_enforceLimitsAndRanges() = runTest {
        val bookmarkDao = FakeBookmarkDao()
        val historyDao = FakeHistoryDao()
        val siteSettingDao = FakeSiteSettingDao()
        val repo = BrowserDataRepository(bookmarkDao, historyDao, siteSettingDao)

        for (i in 1..2005) {
            repo.recordHistoryVisit(
                sessionType = SessionType.NORMAL,
                rawUrl = "https://example.com/page/$i",
                rawTitle = "Page $i",
                nowMillis = i.toLong(),
            )
        }

        assertEquals(BrowserDataRepository.MAX_HISTORY_ENTRIES, historyDao.items.size)
        assertFalse(historyDao.items.any { it.url == "https://example.com/page/1" })
        assertTrue(historyDao.items.any { it.url == "https://example.com/page/2005" })

        repo.clearHistorySince(2001L)
        assertEquals(1995, historyDao.items.size)
        assertFalse(historyDao.items.any { it.lastVisitedAtMillis >= 2001L })

        repo.clearHistoryAll()
        assertTrue(historyDao.items.isEmpty())

        repo.addOrUpdateBookmark("https://example.com/b1", "B1", 10L)
        assertTrue(repo.observeIsBookmarked("https://example.com/b1").first())
        repo.clearAllBookmarks()
        assertFalse(repo.observeIsBookmarked("https://example.com/b1").first())

        repo.setSiteShieldPaused(SessionType.NORMAL, "a.example.com", paused = true, nowMillis = 10L)
        repo.clearAllSiteSettings()
        assertFalse(repo.isNormalSiteShieldPaused("a.example.com"))
    }
}