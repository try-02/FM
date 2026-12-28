package com.fmanager.org.data
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.SyncFailedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
@Serializable
data class EditorTabSnapshot(
    val path: String,
    val cursorLine: Int = 0,
    val cursorColumn: Int = 0,
    val scrollX: Int = 0,
    val scrollY: Int = 0,
    val wordWrap: Boolean = false,
    val readOnly: Boolean = false,
    val fontSizeSp: Float = 14f,
    val isPagedMode: Boolean = false,
    val pagedPageIndex: Int = 0,
    val isBinary: Boolean = false,
    val draftId: String? = null,
)
@Serializable
data class BookmarkEntry(
    val path: String,
    val label: String,
    val addedAt: Long = 0L,
)
@Serializable
data class AppSession(
    val schemaVersion: Int = 1,
    val tabs: List<EditorTabSnapshot> = emptyList(),
    val activeTabIndex: Int = 0,
    val bookmarks: List<BookmarkEntry> = emptyList(),
)
class SessionStore(private val dir: File) {
    private val mutex = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val sessionFile: File
        get() = File(dir, SESSION_FILE_NAME)
    suspend fun load(): AppSession = mutex.withLock {
        withContext(Dispatchers.IO) {
            readLocked()
        }
    }
    suspend fun save(session: AppSession) {
        val clean = sanitize(session)
        mutex.withLock {
            withContext(Dispatchers.IO) {
                writeLocked(clean)
            }
        }
    }
    suspend fun update(transform: (AppSession) -> AppSession): AppSession = mutex.withLock {
        withContext(Dispatchers.IO) {
            val current = readLocked()
            val next = sanitize(transform(current))
            writeLocked(next)
            next
        }
    }
    suspend fun saveTabs(tabs: List<EditorTabSnapshot>, activeTabIndex: Int): AppSession = mutex.withLock {
        withContext(Dispatchers.IO) {
            val current = readLocked()
            val next = sanitize(current.copy(tabs = tabs, activeTabIndex = activeTabIndex))
            writeLocked(next)
            pruneOrphanedDraftsLocked(next.tabs.mapNotNull { it.draftId }.toSet())
            next
        }
    }
    suspend fun clearTabs(): AppSession = mutex.withLock {
        withContext(Dispatchers.IO) {
            val current = readLocked()
            val next = sanitize(current.copy(tabs = emptyList(), activeTabIndex = 0))
            writeLocked(next)
            pruneOrphanedDraftsLocked(emptySet())
            next
        }
    }
    suspend fun saveDraft(draftId: String, text: String): Boolean {
        val cleanId = sanitizeDraftId(draftId) ?: return false
        return mutex.withLock {
            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                val bytes = text.toByteArray(Charsets.UTF_8)
                if (bytes.size.toLong() > MAX_DRAFT_BYTES) {
                    return@withContext false
                }
                val draftsPath = File(dir, DRAFTS_DIR_NAME).toPath()
                if (!Files.isDirectory(draftsPath)) {
                    Files.createDirectories(draftsPath)
                }
                writeAtomic(
                    parentDir = draftsPath,
                    target = draftsPath.resolve("$cleanId.txt"),
                    bytes = bytes,
                    tmpPrefix = "draft_",
                )
                true
            }
        }
    }
    suspend fun loadDraft(draftId: String): String? {
        val cleanId = sanitizeDraftId(draftId) ?: return null
        return mutex.withLock {
            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                val target = File(File(dir, DRAFTS_DIR_NAME), "$cleanId.txt").toPath()
                if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                    return@withContext null
                }
                try {
                    if (Files.size(target) > MAX_DRAFT_BYTES) return@withContext null
                    Files.newBufferedReader(target, Charsets.UTF_8).use { it.readText() }
                } catch (_: IOException) {
                    null
                }
            }
        }
    }
    suspend fun addBookmark(
        path: String,
        label: String,
        addedAt: Long = System.currentTimeMillis(),
    ): AppSession {
        val cleanPath = path.trim()
        if (cleanPath.isEmpty()) return load()
        return update { cur ->
            val withoutDuplicate = cur.bookmarks.filterNot { it.path == cleanPath }
            cur.copy(
                bookmarks = withoutDuplicate + BookmarkEntry(
                    path = cleanPath,
                    label = label,
                    addedAt = addedAt,
                ),
            )
        }
    }
    suspend fun removeBookmark(path: String): AppSession {
        val cleanPath = path.trim()
        if (cleanPath.isEmpty()) return load()
        return update { cur ->
            cur.copy(bookmarks = cur.bookmarks.filterNot { it.path == cleanPath })
        }
    }
    suspend fun clearAll() = mutex.withLock {
        withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            Files.deleteIfExists(sessionFile.toPath())
            pruneOrphanedDraftsLocked(emptySet())
        }
    }
    private suspend fun readLocked(): AppSession {
        currentCoroutineContext().ensureActive()
        val path = sessionFile.toPath()
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            return AppSession()
        }
        return try {
            if (Files.size(path) > MAX_SESSION_BYTES) {
                return AppSession()
            }
            val raw = Files.newBufferedReader(path, Charsets.UTF_8).use { it.readText() }
            if (raw.isBlank()) {
                AppSession()
            } else {
                val decoded = json.decodeFromString(AppSession.serializer(), raw)
                sanitize(decoded)
            }
        } catch (_: SerializationException) {
            AppSession()
        } catch (_: IllegalArgumentException) {
            AppSession()
        } catch (_: IOException) {
            AppSession()
        }
    }
    private suspend fun writeLocked(clean: AppSession) {
        currentCoroutineContext().ensureActive()
        val dirPath = dir.toPath()
        if (!Files.isDirectory(dirPath)) {
            Files.createDirectories(dirPath)
        }
        val bytes = json.encodeToString(AppSession.serializer(), clean).toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_SESSION_BYTES) {
            throw IOException("Session data exceeds maximum allowed size (${bytes.size} bytes)")
        }
        writeAtomic(
            parentDir = dirPath,
            target = sessionFile.toPath(),
            bytes = bytes,
            tmpPrefix = "session_",
        )
    }
    private suspend fun writeAtomic(
        parentDir: Path,
        target: Path,
        bytes: ByteArray,
        tmpPrefix: String,
    ) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val tmp = Files.createTempFile(parentDir, tmpPrefix, ".tmp")
        try {
            FileOutputStream(tmp.toFile()).use { out ->
                var written = 0
                while (written < bytes.size) {
                    ctx.ensureActive()
                    val len = minOf(WRITE_CHUNK_BYTES, bytes.size - written)
                    out.write(bytes, written, len)
                    written += len
                }
                out.flush()
                try {
                    out.fd.sync()
                } catch (_: SyncFailedException) {
                }
            }
            ctx.ensureActive()
            try {
                Files.move(
                    tmp,
                    target,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (t: Throwable) {
            try {
                Files.deleteIfExists(tmp)
            } catch (cleanup: IOException) {
                t.addSuppressed(cleanup)
            }
            throw t
        }
    }
    private fun pruneOrphanedDraftsLocked(activeDraftIds: Set<String>) {
        val draftsDir = File(dir, DRAFTS_DIR_NAME)
        val draftsPath = draftsDir.toPath()
        if (!Files.isDirectory(draftsPath, LinkOption.NOFOLLOW_LINKS)) return
        val children = draftsDir.listFiles() ?: return
        for (child in children) {
            val name = child.name
            val id = if (name.endsWith(".txt")) name.removeSuffix(".txt") else ""
            if (id.isEmpty() || id !in activeDraftIds) {
                try {
                    Files.deleteIfExists(child.toPath())
                } catch (_: IOException) {
                }
            }
        }
        val remaining = draftsDir.listFiles()
        if (remaining != null && remaining.isEmpty()) {
            try {
                Files.deleteIfExists(draftsPath)
            } catch (_: IOException) {
            }
        }
    }
    private fun sanitize(session: AppSession): AppSession {
        val seenTabs = HashSet<String>()
        val cleanTabs = ArrayList<EditorTabSnapshot>(session.tabs.size)
        for (tab in session.tabs) {
            val p = tab.path.trim()
            if (p.isEmpty() || !seenTabs.add(p)) continue
            cleanTabs.add(
                tab.copy(
                    path = p,
                    cursorLine = tab.cursorLine.coerceAtLeast(0),
                    cursorColumn = tab.cursorColumn.coerceAtLeast(0),
                    scrollX = tab.scrollX.coerceAtLeast(0),
                    scrollY = tab.scrollY.coerceAtLeast(0),
                    fontSizeSp = if (tab.fontSizeSp.isFinite()) {
                        tab.fontSizeSp.coerceIn(MIN_FONT_SP, MAX_FONT_SP)
                    } else {
                        DEFAULT_FONT_SP
                    },
                    pagedPageIndex = tab.pagedPageIndex.coerceAtLeast(0),
                    draftId = sanitizeDraftId(tab.draftId),
                ),
            )
        }
        val seenBookmarks = HashSet<String>()
        val cleanBookmarks = ArrayList<BookmarkEntry>(session.bookmarks.size)
        for (bm in session.bookmarks) {
            val p = bm.path.trim()
            if (p.isEmpty() || !seenBookmarks.add(p)) continue
            val lbl = bm.label.trim().ifEmpty { File(p).name.ifEmpty { p } }
            cleanBookmarks.add(
                bm.copy(
                    path = p,
                    label = lbl,
                    addedAt = bm.addedAt.coerceAtLeast(0L),
                ),
            )
        }
        val activeIdx = if (cleanTabs.isEmpty()) {
            0
        } else {
            session.activeTabIndex.coerceIn(0, cleanTabs.lastIndex)
        }
        return AppSession(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            tabs = cleanTabs,
            activeTabIndex = activeIdx,
            bookmarks = cleanBookmarks,
        )
    }
    private fun sanitizeDraftId(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.length > 64) return null
        for (ch in trimmed) {
            val ok = ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '-' || ch == '_'
            if (!ok) return null
        }
        return trimmed
    }
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val MIN_FONT_SP = 9f
        const val MAX_FONT_SP = 32f
        const val DEFAULT_FONT_SP = 14f
        private const val SESSION_FILE_NAME = "session.json"
        private const val DRAFTS_DIR_NAME = "drafts"
        private const val MAX_SESSION_BYTES = 2 * 1024 * 1024
        private const val MAX_DRAFT_BYTES = 34L * 1024 * 1024
        private const val WRITE_CHUNK_BYTES = 64 * 1024
    }
}