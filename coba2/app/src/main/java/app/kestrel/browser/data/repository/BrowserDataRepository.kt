package app.kestrel.browser.data.repository

import app.kestrel.browser.core.model.SessionType
import app.kestrel.browser.core.url.UrlClassifier
import app.kestrel.browser.core.url.UrlSanitizer
import app.kestrel.browser.data.db.BookmarkDao
import app.kestrel.browser.data.db.BookmarkEntity
import app.kestrel.browser.data.db.HistoryDao
import app.kestrel.browser.data.db.HistoryEntity
import app.kestrel.browser.data.db.SiteSettingDao
import app.kestrel.browser.data.db.SiteSettingEntity
import app.kestrel.browser.security.shield.DomainMatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Gerbang persistensi lokal (murni Kotlin JVM, bebas import android.*):
 * - Seluruh URL disanitasi ketat via `UrlSanitizer.sanitizeIncomingExternalUrl` (tolak skema
 *   berbahaya, backslash authority, dan membuang userInfo kredensial).
 * - Seluruh judul dibersihkan dari BiDi/control chars, CRLF, dan dibatasi MAX_TITLE_LENGTH.
 * - Mode PRIVATE bersifat NO-OP mutlak pada riwayat dan pengaturan per-situs persisten.
 */
class BrowserDataRepository(
    private val bookmarkDao: BookmarkDao,
    private val historyDao: HistoryDao,
    private val siteSettingDao: SiteSettingDao,
) {

    fun observeBookmarks(): Flow<List<BookmarkEntity>> = bookmarkDao.observeAll()

    fun observeIsBookmarked(rawUrl: String?): Flow<Boolean> {
        val cleanUrl = sanitizeUrlForStorage(rawUrl) ?: return flowOf(false)
        return bookmarkDao.isBookmarkedFlow(cleanUrl)
    }

    suspend fun addOrUpdateBookmark(
        rawUrl: String?,
        rawTitle: String?,
        nowMillis: Long,
    ): Boolean {
        val cleanUrl = sanitizeUrlForStorage(rawUrl) ?: return false
        val displayHost = UrlClassifier.parseUrlInfo(cleanUrl)?.displayHost ?: cleanUrl
        val cleanTitle = sanitizeTitleForStorage(rawTitle, displayHost)

        val existing = bookmarkDao.getByUrl(cleanUrl)
        if (existing != null) {
            bookmarkDao.upsert(existing.copy(title = cleanTitle))
        } else {
            bookmarkDao.upsert(
                BookmarkEntity(
                    url = cleanUrl,
                    title = cleanTitle,
                    createdAtMillis = nowMillis,
                ),
            )
        }
        return true
    }

    suspend fun removeBookmarkByUrl(rawUrl: String?): Boolean {
        val cleanUrl = sanitizeUrlForStorage(rawUrl) ?: return false
        bookmarkDao.deleteByUrl(cleanUrl)
        return true
    }

    suspend fun removeBookmarkById(id: Long) {
        bookmarkDao.deleteById(id)
    }

    suspend fun clearAllBookmarks() {
        bookmarkDao.deleteAll()
    }

    fun observeRecentHistory(limit: Int = DEFAULT_RECENT_HISTORY_LIMIT): Flow<List<HistoryEntity>> {
        return historyDao.observeRecent(limit.coerceIn(1, MAX_HISTORY_ENTRIES))
    }

    /**
     * Mencatat kunjungan riwayat hanya untuk SessionType.NORMAL.
     * Untuk SessionType.PRIVATE: NO-OP mutlak (nol akses ke HistoryDao).
     */
    suspend fun recordHistoryVisit(
        sessionType: SessionType,
        rawUrl: String?,
        rawTitle: String?,
        nowMillis: Long,
    ): Boolean {
        if (sessionType != SessionType.NORMAL) {
            return false
        }

        val cleanUrl = sanitizeUrlForStorage(rawUrl) ?: return false
        val displayHost = UrlClassifier.parseUrlInfo(cleanUrl)?.displayHost ?: cleanUrl
        val cleanTitle = sanitizeTitleForStorage(rawTitle, displayHost)

        val updatedRows = historyDao.updateVisit(
            url = cleanUrl,
            title = cleanTitle,
            displayHost = displayHost,
            lastVisitedAtMillis = nowMillis,
        )
        if (updatedRows == 0) {
            val insertedId = historyDao.insert(
                HistoryEntity(
                    url = cleanUrl,
                    title = cleanTitle,
                    displayHost = displayHost,
                    visitCount = 1,
                    lastVisitedAtMillis = nowMillis,
                ),
            )
            if (insertedId == -1L) {
                historyDao.updateVisit(
                    url = cleanUrl,
                    title = cleanTitle,
                    displayHost = displayHost,
                    lastVisitedAtMillis = nowMillis,
                )
            }
        }

        historyDao.pruneOverflow(MAX_HISTORY_ENTRIES)
        return true
    }

    suspend fun removeHistoryEntry(id: Long) {
        historyDao.deleteById(id)
    }

    suspend fun clearHistorySince(sinceMillis: Long) {
        historyDao.deleteSince(sinceMillis)
    }

    suspend fun clearHistoryAll() {
        historyDao.deleteAll()
    }

    fun observeNormalShieldPausedHosts(): Flow<List<String>> {
        return siteSettingDao.observeAllNormalShieldPausedHosts()
    }

    /**
     * Menyimpan pengecualian Shield per-situs hanya untuk SessionType.NORMAL.
     * Untuk SessionType.PRIVATE: NO-OP mutlak (pengecualian privat tetap RAM-only).
     */
    suspend fun setSiteShieldPaused(
        sessionType: SessionType,
        rawHost: String,
        paused: Boolean,
        nowMillis: Long,
    ): Boolean {
        if (sessionType != SessionType.NORMAL) {
            return false
        }
        val normalizedHost = DomainMatcher.normalizeHost(rawHost) ?: return false
        if (paused) {
            siteSettingDao.upsert(
                SiteSettingEntity(
                    host = normalizedHost,
                    shieldPaused = true,
                    updatedAtMillis = nowMillis,
                ),
            )
        } else {
            siteSettingDao.deleteByHost(normalizedHost)
        }
        return true
    }

    suspend fun isNormalSiteShieldPaused(rawHost: String): Boolean {
        val normalizedHost = DomainMatcher.normalizeHost(rawHost) ?: return false
        return siteSettingDao.getByHost(normalizedHost)?.shieldPaused == true
    }

    suspend fun clearAllSiteSettings() {
        siteSettingDao.deleteAll()
    }

    fun sanitizeUrlForStorage(rawUrl: String?): String? {
        return UrlSanitizer.sanitizeIncomingExternalUrl(rawUrl)
    }

    fun sanitizeTitleForStorage(rawTitle: String?, fallbackHost: String): String {
        val safeFallback = cleanSingleLineText(fallbackHost).take(MAX_TITLE_LENGTH)
        if (rawTitle.isNullOrBlank()) return safeFallback
        val cleaned = cleanSingleLineText(rawTitle).take(MAX_TITLE_LENGTH)
        return cleaned.ifEmpty { safeFallback }
    }

    private fun cleanSingleLineText(raw: String): String {
        val sb = StringBuilder(raw.length.coerceAtMost(MAX_TITLE_LENGTH * 2))
        var pendingSpace = false
        for (ch in raw) {
            if (ch == '\r' || ch == '\n' || ch == '\t' || ch == ' ') {
                if (sb.isNotEmpty()) {
                    pendingSpace = true
                }
                continue
            }
            if (UrlSanitizer.isControlOrBiDiSpoofingChar(ch)) {
                continue
            }
            if (pendingSpace) {
                sb.append(' ')
                pendingSpace = false
            }
            sb.append(ch)
        }
        return sb.toString().trim()
    }

    companion object {
        const val MAX_HISTORY_ENTRIES = 2000
        const val DEFAULT_RECENT_HISTORY_LIMIT = 200
        const val MAX_TITLE_LENGTH = 200
    }
}