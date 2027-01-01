package app.kestrel.browser.data.db

import android.content.Context
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.AndroidSQLiteDriver
import kotlinx.coroutines.Dispatchers

/**
 * Room 3 Database lokal menggunakan AndroidSQLiteDriver (SQLite bawaan OS Android)
 * untuk menghindari penambahan native `.so` dari `sqlite-bundled`.
 *
 * Catatan: exportSchema = false digunakan selama pengembangan awal; wajib aktifkan
 * schema JSON export & migrasi eksplisit sebelum rilis produksi 1.0.
 */
@Database(
    entities = [
        BookmarkEntity::class,
        HistoryEntity::class,
        SiteSettingEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class KestrelDatabase : RoomDatabase() {

    abstract fun bookmarkDao(): BookmarkDao
    abstract fun historyDao(): HistoryDao
    abstract fun siteSettingDao(): SiteSettingDao

    companion object {
        const val DATABASE_NAME = "kestrel_browser.db"

        @Volatile
        private var instance: KestrelDatabase? = null

        fun getInstance(context: Context): KestrelDatabase {
            return instance ?: synchronized(this) {
                instance ?: buildDatabase(context.applicationContext).also { created ->
                    instance = created
                }
            }
        }

        private fun buildDatabase(appContext: Context): KestrelDatabase {
            return Room.databaseBuilder<KestrelDatabase>(
                context = appContext,
                name = DATABASE_NAME,
            )
                .setDriver(AndroidSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        }
    }
}