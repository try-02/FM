package com.fmanager.org.data

import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import com.fmanager.org.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Locale

enum class StorageKind { INTERNAL, SD_CARD, USB }

/**
 * Deskripsi satu volume penyimpanan terpasang. Hanya berisi primitif/String agar stabil di Compose.
 */
data class StorageVolumeInfo(
    val id: String,
    val path: String,
    val label: String,
    val kind: StorageKind,
    val isPrimary: Boolean,
    val accessible: Boolean,
    val freeBytes: Long,
    val totalBytes: Long,
    val freeText: String,
    val totalText: String,
) {
    val dir: File get() = File(path)
}

/** Logika murni resolusi volume agar bisa diuji di JVM tanpa perangkat. */
object StorageVolumeLogic {

    fun classifyKind(isPrimary: Boolean, description: String, path: String): StorageKind {
        if (isPrimary) return StorageKind.INTERNAL
        val combined = "$description $path".lowercase(Locale.ROOT)
        return if ("usb" in combined || "otg" in combined || "flash" in combined) {
            StorageKind.USB
        } else {
            StorageKind.SD_CARD
        }
    }

    /** Menemukan volume yang menaungi [currentPath] memakai kecocokan Path terpanjang. */
    fun findActiveVolume(
        currentPath: String,
        volumes: List<StorageVolumeInfo>,
    ): StorageVolumeInfo? {
        val current = safeNormalize(currentPath) ?: return null
        return volumes
            .filter { it.path.isNotEmpty() }
            .mapNotNull { vol ->
                val root = safeNormalize(vol.path) ?: return@mapNotNull null
                if (current.startsWith(root)) vol to root.nameCount else null
            }
            .maxByOrNull { it.second }
            ?.first
    }

    /** Mengembalikan true hanya jika [currentPath] berada di dalam [volumeRootPath] dan belum di akar. */
    fun canGoUpWithinVolume(currentPath: String, volumeRootPath: String): Boolean {
        val current = safeNormalize(currentPath) ?: return false
        val root = safeNormalize(volumeRootPath) ?: return false
        return current != root && current.startsWith(root)
    }

    private fun safeNormalize(path: String): Path? =
        try {
            Paths.get(path).toAbsolutePath().normalize()
        } catch (_: Exception) {
            null
        }
}

/**
 * Membaca dan memantau volume penyimpanan (Internal, SD Card, USB OTG) melalui StorageManager.
 * Hanya menyimpan ApplicationContext agar bebas dari kebocoran Activity.
 */
class StorageVolumeRepository(context: Context) {
    private val appContext = context.applicationContext
    private val storageManager = appContext.getSystemService(StorageManager::class.java)

    fun observeVolumes(locale: Locale = Locale.getDefault()): Flow<List<StorageVolumeInfo>> =
        callbackFlow {
            trySend(readVolumes(locale))

            val callback = object : StorageManager.StorageVolumeCallback() {
                override fun onStateChanged(volume: StorageVolume) {
                    try {
                        trySend(readVolumesSync(locale))
                    } catch (_: SecurityException) {
                        // Abaikan jika status berubah saat izin dicabut.
                    }
                }
            }

            val executor = Dispatchers.IO.asExecutor()
            var registered = false
            try {
                storageManager?.registerStorageVolumeCallback(executor, callback)
                registered = storageManager != null
            } catch (_: SecurityException) {
                // Fallback ke pembacaan awal saja bila ROM menolak callback.
            }

            awaitClose {
                if (registered) {
                    try {
                        storageManager?.unregisterStorageVolumeCallback(callback)
                    } catch (_: IllegalArgumentException) {
                        // Abaikan jika callback sudah dilepas sistem.
                    }
                }
            }
        }.flowOn(Dispatchers.IO)

    suspend fun readVolumes(locale: Locale = Locale.getDefault()): List<StorageVolumeInfo> =
        withContext(Dispatchers.IO) {
            readVolumesSync(locale)
        }

    private fun readVolumesSync(locale: Locale): List<StorageVolumeInfo> {
        val rawVolumes = try {
            storageManager?.storageVolumes.orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        }

        val items = ArrayList<StorageVolumeInfo>(rawVolumes.size.coerceAtLeast(1))
        var hasPrimary = false

        for (vol in rawVolumes) {
            if (vol.state != Environment.MEDIA_MOUNTED) continue
            val isPrimary = vol.isPrimary
            val desc = try {
                vol.getDescription(appContext).orEmpty()
            } catch (_: Exception) {
                ""
            }
            val dir = vol.directory
            val path = dir?.absolutePath.orEmpty()
            val kind = StorageVolumeLogic.classifyKind(isPrimary, desc, path)
            val id = vol.uuid ?: path.ifEmpty { "${kind.name}_$desc" }

            val accessible = if (dir != null) {
                try {
                    dir.isDirectory && dir.canRead()
                } catch (_: SecurityException) {
                    false
                }
            } else {
                false
            }

            val (free, total) = if (dir != null && path.isNotEmpty()) {
                readSpace(path)
            } else {
                0L to 0L
            }

            if (isPrimary) hasPrimary = true
            items.add(
                StorageVolumeInfo(
                    id = id,
                    path = path,
                    label = desc,
                    kind = kind,
                    isPrimary = isPrimary,
                    accessible = accessible,
                    freeBytes = free,
                    totalBytes = total,
                    freeText = if (total > 0L) formatSize(free, locale) else "",
                    totalText = if (total > 0L) formatSize(total, locale) else "",
                ),
            )
        }

        if (!hasPrimary) {
            val primaryDir = Environment.getExternalStorageDirectory()
            val primaryPath = primaryDir.absolutePath
            val (free, total) = readSpace(primaryPath)
            items.add(
                StorageVolumeInfo(
                    id = "primary",
                    path = primaryPath,
                    label = "",
                    kind = StorageKind.INTERNAL,
                    isPrimary = true,
                    accessible = primaryDir.isDirectory && primaryDir.canRead(),
                    freeBytes = free,
                    totalBytes = total,
                    freeText = if (total > 0L) formatSize(free, locale) else "",
                    totalText = if (total > 0L) formatSize(total, locale) else "",
                ),
            )
        }

        return items.sortedWith(compareBy<StorageVolumeInfo>({ it.kind.ordinal }, { it.label.lowercase(Locale.ROOT) }))
    }

    private fun readSpace(path: String): Pair<Long, Long> =
        try {
            val stat = StatFs(path)
            stat.availableBytes.coerceAtLeast(0L) to stat.totalBytes.coerceAtLeast(0L)
        } catch (_: IllegalArgumentException) {
            0L to 0L
        }
}