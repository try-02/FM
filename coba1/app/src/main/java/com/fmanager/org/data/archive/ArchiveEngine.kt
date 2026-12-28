package com.fmanager.org.data.archive

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Locale

enum class ArchiveFormat {
    ZIP,
    SEVEN_Z,
    TAR,
    TAR_GZ,
    TAR_BZ2,
    TAR_XZ,
    GZ,
    BZ2,
    XZ,
    RAR;

    val supportsWrite: Boolean
        get() = this != SEVEN_Z && this != RAR

    companion object {
        fun detect(fileName: String, allowApk: Boolean = false): ArchiveFormat? {
            val lower = fileName.lowercase(Locale.ROOT)
            return when {
                lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> TAR_GZ
                lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2") || lower.endsWith(".tbz") -> TAR_BZ2
                lower.endsWith(".tar.xz") || lower.endsWith(".txz") -> TAR_XZ
                lower.endsWith(".zip") || lower.endsWith(".cbz") -> ZIP
                allowApk && lower.endsWith(".apk") -> ZIP
                lower.endsWith(".7z") -> SEVEN_Z
                lower.endsWith(".tar") -> TAR
                lower.endsWith(".gz") -> GZ
                lower.endsWith(".bz2") -> BZ2
                lower.endsWith(".xz") -> XZ
                lower.endsWith(".rar") -> RAR
                else -> null
            }
        }
    }
}

/** Asal file pratinjau yang dibuka dari dalam arsip (tanpa menyimpan password di sini). */
data class ArchiveEditOrigin(
    val archiveFile: File,
    val format: ArchiveFormat,
    val normalizedEntryPath: String,
    val isApk: Boolean,
    val canWriteBack: Boolean,
)

data class ArchiveEntry(
    val rawPath: String,
    val normalizedPath: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val compressedSize: Long,
    val modifiedMillis: Long,
    val isEncrypted: Boolean,
    val isSymlink: Boolean,
)

data class ArchiveProgress(
    val entryName: String,
    val doneEntries: Int,
    val totalEntries: Int,
    val doneBytes: Long,
    val totalBytes: Long,
)

data class ArchiveConflict(
    val incomingPath: String,
    val existingName: String,
    val isDirectoryConflict: Boolean,
)

enum class ConflictAction { OVERWRITE, SKIP, RENAME }

data class ArchiveConflictResolution(
    val action: ConflictAction,
    val applyToAll: Boolean = false,
)

data class ArchiveExtractResult(
    val extractedFiles: Int,
    val skippedCount: Int,
    val destinationDir: File,
)

open class ArchiveException(message: String, cause: Throwable? = null) : IOException(message, cause)

class ArchivePasswordRequiredException(
    message: String = "Archive requires password",
    cause: Throwable? = null,
) : ArchiveException(message, cause)

class ArchiveWrongPasswordException(
    val mayBeCorrupt: Boolean = false,
    message: String = "Wrong archive password",
    cause: Throwable? = null,
) : ArchiveException(message, cause)

class ArchiveSecurityException(
    message: String,
    cause: Throwable? = null,
) : ArchiveException(message, cause)

class ArchiveLimitExceededException(
    message: String,
    cause: Throwable? = null,
) : ArchiveException(message, cause)

class ArchiveInsufficientSpaceException(
    val neededBytes: Long,
    val availableBytes: Long,
) : ArchiveException("Insufficient space: needed $neededBytes, available $availableBytes")

class ArchiveOutOfMemoryException(
    message: String = "Out of memory while processing archive",
    cause: Throwable? = null,
) : ArchiveException(message, cause)

class ArchiveCorruptException(
    message: String,
    cause: Throwable? = null,
) : ArchiveException(message, cause)

class ArchiveUnsupportedFormatException(
    val format: ArchiveFormat,
) : ArchiveException("Unsupported archive format: $format")

interface ArchiveEngine {
    val format: ArchiveFormat

    val supportsWrite: Boolean
        get() = false

    suspend fun list(
        archiveFile: File,
        password: CharArray? = null,
        onProgress: (doneEntries: Int) -> Unit = {},
    ): List<ArchiveEntry>

    suspend fun extract(
        archiveFile: File,
        destDir: File,
        selectedPaths: Set<String>?,
        password: CharArray? = null,
        onProgress: (ArchiveProgress) -> Unit = {},
        onConflict: suspend (ArchiveConflict) -> ArchiveConflictResolution = {
            ArchiveConflictResolution(ConflictAction.SKIP)
        },
    ): ArchiveExtractResult

    /** Memperbarui satu entri file di dalam arsip secara atomik (lewat file .tmp di folder sama). */
    suspend fun updateEntry(
        archiveFile: File,
        normalizedEntryPath: String,
        updatedFile: File,
        password: CharArray? = null,
        onProgress: (ArchiveProgress) -> Unit = {},
    ) {
        throw ArchiveUnsupportedFormatException(format)
    }
}

object ArchiveRegistry {
    private val engines = listOf(
        ZipArchiveEngine(),
        SevenZArchiveEngine(),
        TarArchiveEngine(ArchiveFormat.TAR),
        TarArchiveEngine(ArchiveFormat.TAR_GZ),
        TarArchiveEngine(ArchiveFormat.TAR_BZ2),
        TarArchiveEngine(ArchiveFormat.TAR_XZ),
        TarArchiveEngine(ArchiveFormat.GZ),
        TarArchiveEngine(ArchiveFormat.BZ2),
        TarArchiveEngine(ArchiveFormat.XZ),
        RarArchiveEngine(),
    )

    fun engineFor(format: ArchiveFormat): ArchiveEngine? =
        engines.firstOrNull { it.format == format }

    fun isSupportedOnTap(fileName: String): Boolean {
        val fmt = ArchiveFormat.detect(fileName, allowApk = false) ?: return false
        return engineFor(fmt) != null
    }
}

/**
 * Penjaga keamanan ekstraksi dan pembaruan arsip:
 * - Validasi jalur dengan Path.startsWith(Path), tolak symlink (Wajib #2).
 * - Batas jumlah entri, total ukuran dekompresi, & cek ruang kosong (Wajib #3).
 * - Deteksi bentrok nama hanya beda huruf besar/kecil (Wajib #4).
 */
object ArchiveGuard {
    const val DEFAULT_MAX_ENTRIES = 100_000
    const val DEFAULT_MAX_TOTAL_BYTES = 16L * 1024 * 1024 * 1024
    const val FREE_SPACE_RESERVE_BYTES = 16L * 1024 * 1024
    const val SPACE_CHECK_INTERVAL_BYTES = 16L * 1024 * 1024
    const val IO_BUFFER_SIZE = 64 * 1024

    /**
     * Penyedia ruang kosong yang dapat diganti pada runtime Android (StatFs) agar tidak gagal
     * akibat SecurityException dari Files.getFileStore() pada Android 16.
     */
    @Volatile
    var freeSpaceProvider: (Path) -> Long = { path ->
        try {
            Files.getFileStore(path).usableSpace
        } catch (_: IOException) {
            -1L
        } catch (_: SecurityException) {
            -1L
        } catch (_: UnsupportedOperationException) {
            -1L
        }
    }

    fun normalizeEntryPath(rawPath: String): String {
        val normalizedSlashes = rawPath.replace('\\', '/').trim('/')
        val segments = normalizedSlashes.split('/').filter { it.isNotEmpty() && it != "." }
        return segments.joinToString("/")
    }

    fun matchesSelection(normalizedPath: String, selectedPaths: Set<String>?): Boolean {
        if (selectedPaths == null) return true
        if (normalizedPath in selectedPaths) return true
        return selectedPaths.any { sel ->
            normalizedPath.startsWith("$sel/")
        }
    }

    fun resolveSafeTarget(
        destRoot: Path,
        rawPath: String,
        isSymlink: Boolean,
    ): Path {
        if (isSymlink) {
            throw ArchiveSecurityException("Symbolic link is not supported: $rawPath")
        }
        if (rawPath.isEmpty() || '\u0000' in rawPath) {
            throw ArchiveSecurityException("Invalid archive entry path: $rawPath")
        }
        val trimmedLeading = rawPath.trimStart()
        if (trimmedLeading.startsWith("/") || trimmedLeading.startsWith("\\")) {
            throw ArchiveSecurityException("Absolute archive path is not allowed: $rawPath")
        }
        val parts = rawPath.replace('\\', '/').split('/')
        val clean = ArrayList<String>(parts.size)
        for ((index, seg) in parts.withIndex()) {
            if (seg.isEmpty() || seg == ".") continue
            if (seg == "..") {
                throw ArchiveSecurityException("Path traversal (..) is not allowed: $rawPath")
            }
            if (index == 0 && seg.length >= 2 && seg[1] == ':') {
                throw ArchiveSecurityException("Drive prefix is not allowed: $rawPath")
            }
            clean.add(seg)
        }
        if (clean.isEmpty()) {
            throw ArchiveSecurityException("Empty normalized archive path: $rawPath")
        }

        var target = destRoot
        for (seg in clean) {
            target = target.resolve(seg)
        }
        val normalizedTarget = target.normalize()
        if (normalizedTarget == destRoot || !normalizedTarget.startsWith(destRoot)) {
            throw ArchiveSecurityException("Resolved path escapes destination: $rawPath")
        }
        return normalizedTarget
    }

    fun ensureSafeParentDirs(
        destRoot: Path,
        target: Path,
        isDirectoryTarget: Boolean,
        diskIndex: CaseInsensitiveDiskIndex,
    ) {
        if (Files.isSymbolicLink(destRoot)) {
            throw ArchiveSecurityException("Destination root is a symbolic link: $destRoot")
        }
        if (!Files.isDirectory(destRoot, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(destRoot)
        }
        val rel = destRoot.relativize(target)
        val dirCount = if (isDirectoryTarget) rel.nameCount else (rel.nameCount - 1).coerceAtLeast(0)
        var cur = destRoot
        for (i in 0 until dirCount) {
            val segName = rel.getName(i).toString()
            val existing = diskIndex.findIgnoreCase(cur, segName)
            if (existing != null) {
                if (Files.isSymbolicLink(existing)) {
                    throw ArchiveSecurityException("Parent directory is a symbolic link: $existing")
                }
                if (!Files.isDirectory(existing, LinkOption.NOFOLLOW_LINKS)) {
                    throw ArchiveSecurityException("Parent path exists as regular file: $existing")
                }
                cur = existing
            } else {
                cur = cur.resolve(segName)
                if (Files.isSymbolicLink(cur)) {
                    throw ArchiveSecurityException("Parent directory is a symbolic link: $cur")
                }
                Files.createDirectory(cur)
                diskIndex.recordCreated(cur)
            }
        }
    }

    fun checkInitialLimitsAndSpace(
        destDir: File,
        entryCount: Int,
        declaredTotalBytes: Long,
        maxEntries: Int = DEFAULT_MAX_ENTRIES,
        maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    ) {
        if (entryCount > maxEntries) {
            throw ArchiveLimitExceededException("Entry count $entryCount exceeds limit $maxEntries")
        }
        if (declaredTotalBytes > maxTotalBytes) {
            throw ArchiveLimitExceededException("Declared size $declaredTotalBytes exceeds limit $maxTotalBytes")
        }
        if (declaredTotalBytes > 0L) {
            val free = availableBytesFor(destDir.toPath())
            if (free > 0L && declaredTotalBytes + FREE_SPACE_RESERVE_BYTES > free) {
                throw ArchiveInsufficientSpaceException(declaredTotalBytes, free)
            }
        }
    }

    fun checkRemainingSpace(destDir: File) {
        val free = availableBytesFor(destDir.toPath())
        if (free in 1L until FREE_SPACE_RESERVE_BYTES) {
            throw ArchiveInsufficientSpaceException(FREE_SPACE_RESERVE_BYTES, free)
        }
    }

    fun availableBytesFor(targetPath: Path): Long {
        var cur: Path? = targetPath.toAbsolutePath().normalize()
        while (cur != null && !Files.exists(cur, LinkOption.NOFOLLOW_LINKS)) {
            cur = cur.parent
        }
        val existing = cur ?: return -1L
        return try {
            freeSpaceProvider(existing)
        } catch (_: Exception) {
            -1L
        }
    }

    fun replaceFileAtomically(tempFile: Path, targetFile: Path) {
        try {
            Files.move(
                tempFile,
                targetFile,
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    fun recommendedMemoryLimitKiB(): Int {
        val rt = Runtime.getRuntime()
        val used = rt.totalMemory() - rt.freeMemory()
        val availableBytes = (rt.maxMemory() - used).coerceAtLeast(16L * 1024L * 1024L)
        val budgetBytes = (availableBytes / 3L).coerceIn(16L * 1024L * 1024L, 96L * 1024L * 1024L)
        return (budgetBytes / 1024L).toInt()
    }
}

class CaseInsensitiveDiskIndex {
    private val cache = HashMap<Path, MutableMap<String, Path>>()

    fun findIgnoreCase(parent: Path, name: String): Path? {
        val map = loadDir(parent)
        return map[name.lowercase(Locale.ROOT)]
    }

    fun recordCreated(path: Path) {
        val parent = path.parent ?: return
        val name = path.fileName?.toString() ?: return
        loadDir(parent)[name.lowercase(Locale.ROOT)] = path
    }

    fun remove(path: Path) {
        val parent = path.parent ?: return
        val name = path.fileName?.toString() ?: return
        cache[parent]?.remove(name.lowercase(Locale.ROOT))
    }

    fun uniqueTargetIgnoreCase(parent: Path, name: String): Path {
        val map = loadDir(parent)
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val base = name.substring(0, dot)
        val ext = name.substring(dot)
        var i = 1
        while (true) {
            val candidateName = "$base ($i)$ext"
            val candidatePath = parent.resolve(candidateName)
            if (!map.containsKey(candidateName.lowercase(Locale.ROOT)) &&
                !Files.exists(candidatePath, LinkOption.NOFOLLOW_LINKS)
            ) {
                return candidatePath
            }
            i++
        }
    }

    private fun loadDir(parent: Path): MutableMap<String, Path> {
        cache[parent]?.let { return it }
        val map = HashMap<String, Path>()
        if (Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)) {
            try {
                Files.newDirectoryStream(parent).use { stream ->
                    for (entry in stream) {
                        val name = entry.fileName?.toString() ?: continue
                        map[name.lowercase(Locale.ROOT)] = entry
                    }
                }
            } catch (_: IOException) {
                // Jika belum bisa dibaca, biarkan kosong dan verifikasi ulang saat createFile/move.
            }
        }
        cache[parent] = map
        return map
    }
}

data class ArchiveDisplayItem(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val compressedSize: Long,
    val modifiedMillis: Long,
    val isEncrypted: Boolean,
    val isSymlink: Boolean,
    val entry: ArchiveEntry?,
)

object ArchiveTreeHelper {
    fun listFolder(entries: List<ArchiveEntry>, currentFolder: String): List<ArchiveDisplayItem> {
        val prefix = if (currentFolder.isEmpty()) "" else "$currentFolder/"
        val folders = LinkedHashMap<String, ArchiveDisplayItem>()
        val files = ArrayList<ArchiveDisplayItem>()

        for (entry in entries) {
            val norm = entry.normalizedPath
            if (norm.isEmpty()) continue
            if (prefix.isNotEmpty() && !norm.startsWith(prefix)) continue

            val rel = if (prefix.isEmpty()) norm else norm.substring(prefix.length)
            if (rel.isEmpty()) continue

            val slashIdx = rel.indexOf('/')
            if (slashIdx >= 0) {
                val folderName = rel.substring(0, slashIdx)
                val folderPath = if (prefix.isEmpty()) folderName else "$prefix$folderName"
                folders.putIfAbsent(
                    folderPath,
                    ArchiveDisplayItem(
                        name = folderName,
                        path = folderPath,
                        isDir = true,
                        size = 0L,
                        compressedSize = 0L,
                        modifiedMillis = entry.modifiedMillis,
                        isEncrypted = false,
                        isSymlink = false,
                        entry = null,
                    ),
                )
            } else if (entry.isDir) {
                val folderPath = norm
                folders[folderPath] = ArchiveDisplayItem(
                    name = entry.name,
                    path = folderPath,
                    isDir = true,
                    size = 0L,
                    compressedSize = 0L,
                    modifiedMillis = entry.modifiedMillis,
                    isEncrypted = entry.isEncrypted,
                    isSymlink = entry.isSymlink,
                    entry = entry,
                )
            } else {
                files.add(
                    ArchiveDisplayItem(
                        name = entry.name,
                        path = norm,
                        isDir = false,
                        size = entry.size,
                        compressedSize = entry.compressedSize,
                        modifiedMillis = entry.modifiedMillis,
                        isEncrypted = entry.isEncrypted,
                        isSymlink = entry.isSymlink,
                        entry = entry,
                    ),
                )
            }
        }

        val result = ArrayList<ArchiveDisplayItem>(folders.size + files.size)
        result.addAll(folders.values.sortedBy { it.name.lowercase(Locale.ROOT) })
        result.addAll(files.sortedBy { it.name.lowercase(Locale.ROOT) })
        return result
    }
}