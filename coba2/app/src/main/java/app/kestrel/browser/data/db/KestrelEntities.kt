package app.kestrel.browser.data.db

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

@Entity(
    tableName = "bookmarks",
    indices = [Index(value = ["url"], unique = true)],
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val url: String,
    val title: String,
    @ColumnInfo(name = "created_at_millis")
    val createdAtMillis: Long,
)

@Entity(
    tableName = "history_entries",
    indices = [
        Index(value = ["url"], unique = true),
        Index(value = ["last_visited_at_millis"]),
    ],
)
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val url: String,
    val title: String,
    @ColumnInfo(name = "display_host")
    val displayHost: String,
    @ColumnInfo(name = "visit_count")
    val visitCount: Int,
    @ColumnInfo(name = "last_visited_at_millis")
    val lastVisitedAtMillis: Long,
)

@Entity(tableName = "site_settings")
data class SiteSettingEntity(
    @PrimaryKey
    val host: String,
    @ColumnInfo(name = "shield_paused")
    val shieldPaused: Boolean,
    @ColumnInfo(name = "updated_at_millis")
    val updatedAtMillis: Long,
)