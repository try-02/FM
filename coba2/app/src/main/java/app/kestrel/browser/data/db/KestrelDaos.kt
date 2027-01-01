package app.kestrel.browser.data.db

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface BookmarkDao {

    @Query("SELECT * FROM bookmarks ORDER BY created_at_millis DESC, id DESC")
    fun observeAll(): Flow<List<BookmarkEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM bookmarks WHERE url = :url)")
    fun isBookmarkedFlow(url: String): Flow<Boolean>

    @Query("SELECT * FROM bookmarks WHERE url = :url LIMIT 1")
    suspend fun getByUrl(url: String): BookmarkEntity?

    @Upsert
    suspend fun upsert(entity: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE url = :url")
    suspend fun deleteByUrl(url: String)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM bookmarks")
    suspend fun deleteAll()
}

@Dao
interface HistoryDao {

    @Query("SELECT * FROM history_entries ORDER BY last_visited_at_millis DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM history_entries WHERE url = :url LIMIT 1")
    suspend fun getByUrl(url: String): HistoryEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: HistoryEntity): Long

    @Query(
        """
        UPDATE history_entries
        SET title = :title,
            display_host = :displayHost,
            visit_count = visit_count + 1,
            last_visited_at_millis = :lastVisitedAtMillis
        WHERE url = :url
        """,
    )
    suspend fun updateVisit(
        url: String,
        title: String,
        displayHost: String,
        lastVisitedAtMillis: Long,
    ): Int

    @Query("DELETE FROM history_entries WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM history_entries WHERE last_visited_at_millis >= :sinceMillis")
    suspend fun deleteSince(sinceMillis: Long)

    @Query("DELETE FROM history_entries")
    suspend fun deleteAll()

    @Query(
        """
        DELETE FROM history_entries
        WHERE id NOT IN (
            SELECT id FROM history_entries
            ORDER BY last_visited_at_millis DESC, id DESC
            LIMIT :keepLimit
        )
        """,
    )
    suspend fun pruneOverflow(keepLimit: Int)
}

@Dao
interface SiteSettingDao {

    @Query("SELECT host FROM site_settings WHERE shield_paused = 1 ORDER BY host ASC")
    fun observeAllNormalShieldPausedHosts(): Flow<List<String>>

    @Query("SELECT * FROM site_settings WHERE host = :host LIMIT 1")
    suspend fun getByHost(host: String): SiteSettingEntity?

    @Upsert
    suspend fun upsert(entity: SiteSettingEntity)

    @Query("DELETE FROM site_settings WHERE host = :host")
    suspend fun deleteByHost(host: String)

    @Query("DELETE FROM site_settings")
    suspend fun deleteAll()
}