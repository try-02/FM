package com.fmanager.org.data

import android.os.Environment
import com.fmanager.org.util.formatDate
import com.fmanager.org.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

data class FileItem(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
    val sizeText: String,
    val dateText: String,
) {
    val file: File get() = File(path)
}

enum class BrowserSort { NAME, DATE, SIZE, TYPE }

enum class BrowserViewMode { LIST, GRID }

enum class BrowserTypeFilter { ALL, DIRS_ONLY, FILES_ONLY }

enum class BrowserCategory { DOC, DATA, CODE, MEDIA, ARCHIVE, APP }

enum class BrowserSizePreset { ALL, SMALL, MEDIUM, LARGE, XLARGE }

enum class BrowserDatePreset { ALL, TODAY, LAST_7_DAYS, LAST_30_DAYS }

data class BrowserFilterState(
    val typeFilter: BrowserTypeFilter = BrowserTypeFilter.ALL,
    val categories: Set<BrowserCategory> = emptySet(),
    val sizePreset: BrowserSizePreset = BrowserSizePreset.ALL,
    val minSizeBytes: Long? = null,
    val maxSizeBytes: Long? = null,
    val datePreset: BrowserDatePreset = BrowserDatePreset.ALL,
    val fromEpochDay: Long? = null,
    val toEpochDay: Long? = null,
) {
    val hasSizeFilter: Boolean
        get() = sizePreset != BrowserSizePreset.ALL || minSizeBytes != null || maxSizeBytes != null

    val hasDateFilter: Boolean
        get() = datePreset != BrowserDatePreset.ALL || fromEpochDay != null || toEpochDay != null

    val activeFilterCount: Int
        get() {
            var count = 0
            if (typeFilter != BrowserTypeFilter.ALL) count++
            count += categories.size
            if (hasSizeFilter) count++
            if (hasDateFilter) count++
            return count
        }

    val isDefault: Boolean
        get() = activeFilterCount == 0
}

data class GroupedBrowserItems(
    val folders: List<FileItem>,
    val files: List<FileItem>,
) {
    val combined: List<FileItem> = if (folders.isEmpty()) {
        files
    } else if (files.isEmpty()) {
        folders
    } else {
        ArrayList<FileItem>(folders.size + files.size).apply {
            addAll(folders)
            addAll(files)
        }
    }
}

private class SortEntry(val item: FileItem, val lowerName: String, val ext: String)

object FileRepository {
    const val FOLDER_COUNT_CAP = 1_000

    private const val KB = 1024L
    private const val MB = 1024L * 1024L

    private val CATEGORY_EXTENSIONS: Map<BrowserCategory, Set<String>> = mapOf(
        BrowserCategory.DOC to setOf(
            "txt", "md", "markdown", "pdf", "doc", "docx", "odt", "rtf", "srt", "ass", "vtt", "epub", "log",
        ),
        BrowserCategory.DATA to setOf(
            "csv", "tsv", "json", "json5", "xml", "yaml", "yml", "toml", "ini", "cfg", "conf",
            "properties", "prop", "sql", "db", "sqlite",
        ),
        BrowserCategory.CODE to setOf(
            "kt", "kts", "java", "py", "js", "mjs", "cjs", "jsx", "ts", "tsx",
            "html", "htm", "css", "scss", "less", "c", "cc", "cpp", "cxx", "h", "hpp",
            "rs", "go", "rb", "php", "swift", "dart", "lua", "r", "pl",
            "sh", "bash", "zsh", "bat", "cmd", "ps1", "gradle", "smali", "aidl", "diff", "patch", "pro",
        ),
        BrowserCategory.MEDIA to setOf(
            "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "svg",
            "mp3", "m4a", "flac", "wav", "ogg", "aac", "opus",
            "mp4", "mkv", "webm", "avi", "mov",
        ),
        BrowserCategory.ARCHIVE to setOf(
            "zip", "7z", "rar", "tar", "gz", "bz2", "xz", "tgz", "tbz2", "tbz", "txz", "cbz",
        ),
        BrowserCategory.APP to setOf("apk", "apks", "xapk", "aab"),
    )

    val storageRoot: File
        get() = Environment.getExternalStorageDirectory()

    val trashDir: File
        get() = File(storageRoot, ".fmanager_trash")

    fun extensionLower(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot <= 0 || dot == name.lastIndex) "" else name.substring(dot + 1).lowercase(Locale.ROOT)
    }

    suspend fun list(
        dir: File,
        showHidden: Boolean,
        locale: Locale = Locale.getDefault(),
    ): List<FileItem> = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val dirPath = dir.toPath()
        val trashPath = trashDir.toPath().toAbsolutePath().normalize()
        if (dirPath.toAbsolutePath().normalize() == trashPath &&
            !Files.exists(dirPath, LinkOption.NOFOLLOW_LINKS)
        ) {
            return@withContext emptyList()
        }
        val entries = ArrayList<SortEntry>()
        try {
            Files.newDirectoryStream(dirPath).use { stream ->
                for (entry in stream) {
                    ctx.ensureActive()
                    val name = entry.fileName?.toString() ?: continue
                    if (!showHidden && name.startsWith(".")) continue
                    val rawAttrs = try {
                        Files.readAttributes(
                            entry,
                            BasicFileAttributes::class.java,
                            LinkOption.NOFOLLOW_LINKS,
                        )
                    } catch (_: IOException) {
                        continue
                    }
                    val attrs = if (rawAttrs.isSymbolicLink) {
                        try {
                            Files.readAttributes(entry, BasicFileAttributes::class.java)
                        } catch (_: IOException) {
                            rawAttrs
                        }
                    } else {
                        rawAttrs
                    }
                    val isDir = attrs.isDirectory
                    val size = if (!isDir && attrs.isRegularFile) attrs.size() else 0L
                    val modified = attrs.lastModifiedTime().toMillis()
                    val item = FileItem(
                        name = name,
                        path = entry.toString(),
                        isDir = isDir,
                        size = size,
                        modified = modified,
                        sizeText = if (isDir) "" else formatSize(size, locale),
                        dateText = formatDate(modified, locale),
                    )
                    entries.add(SortEntry(item, name.lowercase(Locale.ROOT), ""))
                }
            }
        } catch (e: DirectoryIteratorException) {
            throw e.cause ?: IOException("Cannot read ${dir.path}", e)
        }
        ctx.ensureActive()
        entries.sortWith(compareBy<SortEntry>({ !it.item.isDir }, { it.lowerName }))
        entries.map { it.item }
    }

    /**
     * Menghitung jumlah anak langsung pada folder tanpa rekursi dan tanpa mengikuti symlink.
     * Mengembalikan [cap] + 1 bila jumlah entri melebihi [cap], atau -1 bila folder tidak terbaca.
     */
    suspend fun countChildren(
        dir: File,
        showHidden: Boolean,
        cap: Int = FOLDER_COUNT_CAP,
    ): Int = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val dirPath = dir.toPath()
        if (!Files.isDirectory(dirPath)) {
            return@withContext -1
        }
        var count = 0
        try {
            Files.newDirectoryStream(dirPath).use { stream ->
                for (entry in stream) {
                    ctx.ensureActive()
                    val name = entry.fileName?.toString() ?: continue
                    if (!showHidden && name.startsWith(".")) continue
                    count++
                    if (count > cap) break
                }
            }
        } catch (_: IOException) {
            return@withContext -1
        } catch (_: SecurityException) {
            return@withContext -1
        }
        count
    }

    fun filterAndSort(
        items: List<FileItem>,
        filter: BrowserFilterState,
        sort: BrowserSort,
        zoneId: ZoneId = ZoneId.systemDefault(),
        nowEpochDay: Long = LocalDate.now(zoneId).toEpochDay(),
    ): GroupedBrowserItems {
        if (items.isEmpty()) return GroupedBrowserItems(emptyList(), emptyList())

        val allowedExts: Set<String>? = if (filter.categories.isEmpty()) {
            null
        } else {
            HashSet<String>().apply {
                for (cat in filter.categories) {
                    CATEGORY_EXTENSIONS[cat]?.let { addAll(it) }
                }
            }
        }

        val (minBytes, maxBytes) = resolveSizeBounds(filter)
        val hasSize = minBytes > 0L || maxBytes < Long.MAX_VALUE
        val hasDate = filter.hasDateFilter

        val folders = ArrayList<SortEntry>()
        val files = ArrayList<SortEntry>()

        for (item in items) {
            when (filter.typeFilter) {
                BrowserTypeFilter.DIRS_ONLY -> if (!item.isDir) continue
                BrowserTypeFilter.FILES_ONLY -> if (item.isDir) continue
                BrowserTypeFilter.ALL -> Unit
            }

            if (allowedExts != null) {
                if (item.isDir) continue
                val ext = extensionLower(item.name)
                if (ext !in allowedExts) continue
            }

            if (hasSize) {
                if (item.isDir) continue
                if (minBytes > maxBytes || item.size < minBytes || item.size > maxBytes) continue
            }

            if (hasDate) {
                val itemDay = Instant.ofEpochMilli(item.modified).atZone(zoneId).toLocalDate().toEpochDay()
                if (!matchesDate(itemDay, filter, nowEpochDay)) continue
            }

            val lowerName = item.name.lowercase(Locale.ROOT)
            val ext = if (item.isDir) "" else extensionLower(item.name)
            val entry = SortEntry(item, lowerName, ext)
            if (item.isDir) folders.add(entry) else files.add(entry)
        }

        val folderComparator: Comparator<SortEntry> = when (sort) {
            BrowserSort.DATE -> compareByDescending<SortEntry> { it.item.modified }.thenBy { it.lowerName }
            BrowserSort.NAME, BrowserSort.SIZE, BrowserSort.TYPE -> compareBy { it.lowerName }
        }
        val fileComparator: Comparator<SortEntry> = when (sort) {
            BrowserSort.NAME -> compareBy { it.lowerName }
            BrowserSort.DATE -> compareByDescending<SortEntry> { it.item.modified }.thenBy { it.lowerName }
            BrowserSort.SIZE -> compareByDescending<SortEntry> { it.item.size }.thenBy { it.lowerName }
            BrowserSort.TYPE -> compareBy<SortEntry> { it.ext }.thenBy { it.lowerName }
        }

        folders.sortWith(folderComparator)
        files.sortWith(fileComparator)

        return GroupedBrowserItems(
            folders = folders.map { it.item },
            files = files.map { it.item },
        )
    }

    private fun resolveSizeBounds(filter: BrowserFilterState): Pair<Long, Long> {
        var minBytes = 0L
        var maxBytes = Long.MAX_VALUE
        when (filter.sizePreset) {
            BrowserSizePreset.ALL -> Unit
            BrowserSizePreset.SMALL -> {
                minBytes = 0L
                maxBytes = 100L * KB - 1L
            }
            BrowserSizePreset.MEDIUM -> {
                minBytes = 100L * KB
                maxBytes = MB
            }
            BrowserSizePreset.LARGE -> {
                minBytes = MB
                maxBytes = 10L * MB
            }
            BrowserSizePreset.XLARGE -> {
                minBytes = 10L * MB + 1L
                maxBytes = Long.MAX_VALUE
            }
        }
        filter.minSizeBytes?.let { minBytes = it.coerceAtLeast(0L) }
        filter.maxSizeBytes?.let { maxBytes = it.coerceAtLeast(0L) }
        return minBytes to maxBytes
    }

    private fun matchesDate(itemDay: Long, filter: BrowserFilterState, nowEpochDay: Long): Boolean {
        val hasCustom = filter.fromEpochDay != null || filter.toEpochDay != null
        if (hasCustom) {
            val from = filter.fromEpochDay
            val to = filter.toEpochDay
            if (from != null && to != null && from > to) return false
            if (from != null && itemDay < from) return false
            if (to != null && itemDay > to) return false
            return true
        }
        val daysAgo = nowEpochDay - itemDay
        return when (filter.datePreset) {
            BrowserDatePreset.ALL -> true
            BrowserDatePreset.TODAY -> daysAgo <= 0L
            BrowserDatePreset.LAST_7_DAYS -> daysAgo <= 7L
            BrowserDatePreset.LAST_30_DAYS -> daysAgo <= 30L
        }
    }
}