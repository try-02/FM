package com.fmanager.org.data

import com.fmanager.org.util.formatDate
import com.fmanager.org.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.nio.charset.CodingErrorAction
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale
import kotlin.coroutines.CoroutineContext

enum class NameMatchMode { CONTAINS, GLOB, REGEX }

enum class SearchTypeFilter { ALL, FILES_ONLY, DIRS_ONLY }

data class SearchQuery(
    val rootDir: File,
    val nameQuery: String = "",
    val nameMode: NameMatchMode = NameMatchMode.CONTAINS,
    val caseSensitive: Boolean = false,
    val typeFilter: SearchTypeFilter = SearchTypeFilter.ALL,
    val includeHidden: Boolean = false,
    val minSizeBytes: Long? = null,
    val maxSizeBytes: Long? = null,
    val contentQuery: String = "",
    val maxResults: Int = FileSearchRepository.MAX_RESULTS,
    val maxContentFileBytes: Long = FileSearchRepository.MAX_CONTENT_FILE_BYTES,
    val contentChunkChars: Int = FileSearchRepository.CONTENT_CHUNK_CHARS,
)

data class SearchResultItem(
    val name: String,
    val path: String,
    val relativePath: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
    val sizeText: String,
    val dateText: String,
    val snippet: String? = null,
) {
    val file: File get() = File(path)
}

sealed interface SearchEvent {
    data class Batch(
        val items: List<SearchResultItem>,
        val scannedCount: Int,
        val currentDir: String,
    ) : SearchEvent

    data class Progress(
        val scannedCount: Int,
        val currentDir: String,
    ) : SearchEvent

    data class Completed(
        val totalMatched: Int,
        val scannedCount: Int,
        val capped: Boolean,
    ) : SearchEvent

    data object InvalidPattern : SearchEvent
}

/**
 * Pencarian file rekursif berbasis Flow di Dispatchers.IO.
 * - Memakai Files.walkFileTree tanpa FOLLOW_LINKS (bebas symlink loop).
 * - Hasil dikirim bertahap (batch 25 item atau tiap 100 ms) dengan format ukuran/tanggal di IO.
 * - Pencarian isi teks bersifat streaming 64 KB + overlap, melewati file biner & file > 16 MB.
 */
object FileSearchRepository {
    const val MAX_RESULTS = 2_000
    const val MAX_CONTENT_FILE_BYTES = 16L * 1024 * 1024
    const val CONTENT_CHUNK_CHARS = 32 * 1024 // ~64 KB UTF-16
    private const val BINARY_SAMPLE_BYTES = 8 * 1024
    private const val BATCH_SIZE = 25
    private const val EMIT_INTERVAL_NANOS = 100_000_000L

    fun search(
        query: SearchQuery,
        locale: Locale = Locale.getDefault(),
    ): Flow<SearchEvent> = flow {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()

        val nameMatcher = compileNameMatcher(query.nameQuery, query.nameMode, query.caseSensitive)
        if (nameMatcher == null) {
            emit(SearchEvent.InvalidPattern)
            return@flow
        }

        val rootPath = query.rootDir.toPath().toAbsolutePath().normalize()
        if (!Files.isDirectory(rootPath, LinkOption.NOFOLLOW_LINKS)) {
            emit(SearchEvent.Completed(totalMatched = 0, scannedCount = 0, capped = false))
            return@flow
        }

        val wantContent = query.contentQuery.isNotEmpty()
        val hasSizeFilter = query.minSizeBytes != null || query.maxSizeBytes != null
        if (wantContent && query.typeFilter == SearchTypeFilter.DIRS_ONLY) {
            emit(SearchEvent.Completed(totalMatched = 0, scannedCount = 0, capped = false))
            return@flow
        }

        val pendingBatch = ArrayList<SearchResultItem>(BATCH_SIZE)
        var scannedCount = 0
        var matchedCount = 0
        var capped = false
        var currentDirLabel = ""
        var lastEmitNs = System.nanoTime()

        suspend fun flushIfDue(force: Boolean) {
            val now = System.nanoTime()
            if (force || pendingBatch.size >= BATCH_SIZE || (now - lastEmitNs) >= EMIT_INTERVAL_NANOS) {
                if (pendingBatch.isNotEmpty()) {
                    emit(
                        SearchEvent.Batch(
                            items = pendingBatch.toList(),
                            scannedCount = scannedCount,
                            currentDir = currentDirLabel,
                        ),
                    )
                    pendingBatch.clear()
                    lastEmitNs = now
                } else if (force || (now - lastEmitNs) >= EMIT_INTERVAL_NANOS) {
                    emit(SearchEvent.Progress(scannedCount = scannedCount, currentDir = currentDirLabel))
                    lastEmitNs = now
                }
            }
        }

        Files.walkFileTree(
            rootPath,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    ctx.ensureActive()
                    if (dir != rootPath) {
                        if (attrs.isSymbolicLink) return FileVisitResult.SKIP_SUBTREE
                        val name = dir.fileName?.toString() ?: return FileVisitResult.SKIP_SUBTREE
                        if (!query.includeHidden && name.startsWith(".")) {
                            return FileVisitResult.SKIP_SUBTREE
                        }
                        scannedCount++
                        currentDirLabel = safeRelative(rootPath, dir)

                        val canMatchDir = query.typeFilter != SearchTypeFilter.FILES_ONLY &&
                            !wantContent &&
                            !hasSizeFilter
                        if (canMatchDir && nameMatcher(name)) {
                            val modified = attrs.lastModifiedTime().toMillis()
                            pendingBatch.add(
                                SearchResultItem(
                                    name = name,
                                    path = dir.toString(),
                                    relativePath = currentDirLabel,
                                    isDir = true,
                                    size = 0L,
                                    modified = modified,
                                    sizeText = "",
                                    dateText = formatDate(modified, locale),
                                ),
                            )
                            matchedCount++
                            if (matchedCount >= query.maxResults) {
                                capped = true
                                return FileVisitResult.TERMINATE
                            }
                        }
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(entry: Path, attrs: BasicFileAttributes): FileVisitResult {
                    ctx.ensureActive()
                    if (attrs.isSymbolicLink || !attrs.isRegularFile) return FileVisitResult.CONTINUE
                    val name = entry.fileName?.toString() ?: return FileVisitResult.CONTINUE
                    if (!query.includeHidden && name.startsWith(".")) return FileVisitResult.CONTINUE

                    scannedCount++
                    if (query.typeFilter == SearchTypeFilter.DIRS_ONLY) return FileVisitResult.CONTINUE

                    val size = attrs.size()
                    if (query.minSizeBytes != null && size < query.minSizeBytes) return FileVisitResult.CONTINUE
                    if (query.maxSizeBytes != null && size > query.maxSizeBytes) return FileVisitResult.CONTINUE
                    if (!nameMatcher(name)) return FileVisitResult.CONTINUE

                    val snippet = if (wantContent) {
                        if (size > query.maxContentFileBytes || size == 0L) {
                            return FileVisitResult.CONTINUE
                        }
                        val found = searchTextFileStreaming(
                            path = entry,
                            needle = query.contentQuery,
                            caseSensitive = query.caseSensitive,
                            chunkChars = query.contentChunkChars,
                            ctx = ctx,
                        ) ?: return FileVisitResult.CONTINUE
                        found
                    } else {
                        null
                    }

                    val modified = attrs.lastModifiedTime().toMillis()
                    pendingBatch.add(
                        SearchResultItem(
                            name = name,
                            path = entry.toString(),
                            relativePath = safeRelative(rootPath, entry),
                            isDir = false,
                            size = size,
                            modified = modified,
                            sizeText = formatSize(size, locale),
                            dateText = formatDate(modified, locale),
                            snippet = snippet,
                        ),
                    )
                    matchedCount++
                    if (matchedCount >= query.maxResults) {
                        capped = true
                        return FileVisitResult.TERMINATE
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(entry: Path, exc: IOException): FileVisitResult =
                    FileVisitResult.CONTINUE
            },
        )

        // Karena SimpleFileVisitor tidak suspend, flush batch sisa di akhir.
        // Untuk pembaruan progres real-time pada folder besar, gunakan searchStreaming() di bawah.
        flushIfDue(force = true)
        emit(
            SearchEvent.Completed(
                totalMatched = matchedCount,
                scannedCount = scannedCount,
                capped = capped,
            ),
        )
    }.flowOn(Dispatchers.IO)

    /**
     * Versi iteratif berbasis stack agar emit(Batch/Progress) dapat dipanggil secara bertahap
     * selama pemindaian berlangsung (hasil langsung muncul sebelum seluruh penyimpanan selesai).
     */
    fun searchStreaming(
        query: SearchQuery,
        locale: Locale = Locale.getDefault(),
    ): Flow<SearchEvent> = flow {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()

        val nameMatcher = compileNameMatcher(query.nameQuery, query.nameMode, query.caseSensitive)
        if (nameMatcher == null) {
            emit(SearchEvent.InvalidPattern)
            return@flow
        }

        val rootPath = query.rootDir.toPath().toAbsolutePath().normalize()
        if (!Files.isDirectory(rootPath, LinkOption.NOFOLLOW_LINKS)) {
            emit(SearchEvent.Completed(totalMatched = 0, scannedCount = 0, capped = false))
            return@flow
        }

        val wantContent = query.contentQuery.isNotEmpty()
        val hasSizeFilter = query.minSizeBytes != null || query.maxSizeBytes != null
        if (wantContent && query.typeFilter == SearchTypeFilter.DIRS_ONLY) {
            emit(SearchEvent.Completed(totalMatched = 0, scannedCount = 0, capped = false))
            return@flow
        }

        val stack = ArrayDeque<Path>()
        stack.addLast(rootPath)
        val pendingBatch = ArrayList<SearchResultItem>(BATCH_SIZE)
        var scannedCount = 0
        var matchedCount = 0
        var capped = false
        var currentDirLabel = ""
        var lastEmitNs = System.nanoTime()

        suspend fun flushIfDue(force: Boolean) {
            val now = System.nanoTime()
            if (force || pendingBatch.size >= BATCH_SIZE || (now - lastEmitNs) >= EMIT_INTERVAL_NANOS) {
                if (pendingBatch.isNotEmpty()) {
                    emit(
                        SearchEvent.Batch(
                            items = pendingBatch.toList(),
                            scannedCount = scannedCount,
                            currentDir = currentDirLabel,
                        ),
                    )
                    pendingBatch.clear()
                    lastEmitNs = now
                } else if (force || (now - lastEmitNs) >= EMIT_INTERVAL_NANOS) {
                    emit(SearchEvent.Progress(scannedCount = scannedCount, currentDir = currentDirLabel))
                    lastEmitNs = now
                }
            }
        }

        while (stack.isNotEmpty() && !capped) {
            ctx.ensureActive()
            val dir = stack.removeLast()
            currentDirLabel = safeRelative(rootPath, dir)

            val subDirs = ArrayList<Path>()
            try {
                Files.newDirectoryStream(dir).use { stream ->
                    for (entry in stream) {
                        ctx.ensureActive()
                        val name = entry.fileName?.toString() ?: continue
                        if (!query.includeHidden && name.startsWith(".")) continue

                        val attrs = try {
                            Files.readAttributes(
                                entry,
                                BasicFileAttributes::class.java,
                                LinkOption.NOFOLLOW_LINKS,
                            )
                        } catch (_: IOException) {
                            continue
                        }
                        if (attrs.isSymbolicLink) continue

                        scannedCount++
                        if (attrs.isDirectory) {
                            subDirs.add(entry)
                            val canMatchDir = query.typeFilter != SearchTypeFilter.FILES_ONLY &&
                                !wantContent &&
                                !hasSizeFilter
                            if (canMatchDir && nameMatcher(name)) {
                                val modified = attrs.lastModifiedTime().toMillis()
                                pendingBatch.add(
                                    SearchResultItem(
                                        name = name,
                                        path = entry.toString(),
                                        relativePath = safeRelative(rootPath, entry),
                                        isDir = true,
                                        size = 0L,
                                        modified = modified,
                                        sizeText = "",
                                        dateText = formatDate(modified, locale),
                                    ),
                                )
                                matchedCount++
                                if (matchedCount >= query.maxResults) {
                                    capped = true
                                    break
                                }
                            }
                        } else if (attrs.isRegularFile && query.typeFilter != SearchTypeFilter.DIRS_ONLY) {
                            val size = attrs.size()
                            val sizeOk = (query.minSizeBytes == null || size >= query.minSizeBytes) &&
                                (query.maxSizeBytes == null || size <= query.maxSizeBytes)
                            if (sizeOk && nameMatcher(name)) {
                                val snippet = if (wantContent) {
                                    if (size == 0L || size > query.maxContentFileBytes) {
                                        flushIfDue(force = false)
                                        continue
                                    }
                                    searchTextFileStreaming(
                                        path = entry,
                                        needle = query.contentQuery,
                                        caseSensitive = query.caseSensitive,
                                        chunkChars = query.contentChunkChars,
                                        ctx = ctx,
                                    )
                                } else {
                                    null
                                }
                                if (!wantContent || snippet != null) {
                                    val modified = attrs.lastModifiedTime().toMillis()
                                    pendingBatch.add(
                                        SearchResultItem(
                                            name = name,
                                            path = entry.toString(),
                                            relativePath = safeRelative(rootPath, entry),
                                            isDir = false,
                                            size = size,
                                            modified = modified,
                                            sizeText = formatSize(size, locale),
                                            dateText = formatDate(modified, locale),
                                            snippet = snippet,
                                        ),
                                    )
                                    matchedCount++
                                    if (matchedCount >= query.maxResults) {
                                        capped = true
                                        break
                                    }
                                }
                            }
                        }
                        flushIfDue(force = false)
                    }
                }
            } catch (_: IOException) {
                // Lewati folder terproteksi (mis. Android/data, Android/obb).
            } catch (_: SecurityException) {
                // Lewati folder tanpa izin.
            }

            if (!capped) {
                for (i in subDirs.lastIndex downTo 0) {
                    stack.addLast(subDirs[i])
                }
            }
            flushIfDue(force = false)
        }

        flushIfDue(force = true)
        emit(
            SearchEvent.Completed(
                totalMatched = matchedCount,
                scannedCount = scannedCount,
                capped = capped,
            ),
        )
    }.flowOn(Dispatchers.IO)

    internal fun compileNameMatcher(
        query: String,
        mode: NameMatchMode,
        caseSensitive: Boolean,
    ): ((String) -> Boolean)? {
        if (query.isEmpty()) return { true }
        return when (mode) {
            NameMatchMode.CONTAINS -> {
                val ignoreCase = !caseSensitive
                { name -> name.contains(query, ignoreCase = ignoreCase) }
            }
            NameMatchMode.GLOB -> {
                val regexStr = globToRegex(query)
                val opts = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                val regex = try {
                    Regex(regexStr, opts)
                } catch (_: IllegalArgumentException) {
                    return null
                }
                { name -> regex.matches(name) }
            }
            NameMatchMode.REGEX -> {
                val opts = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                val regex = try {
                    Regex(query, opts)
                } catch (_: IllegalArgumentException) {
                    return null
                }
                { name -> regex.containsMatchIn(name) }
            }
        }
    }

    internal fun globToRegex(glob: String): String {
        val sb = StringBuilder(glob.length + 8)
        sb.append('^')
        for (ch in glob) {
            when (ch) {
                '*' -> sb.append(".*")
                '?' -> sb.append('.')
                '.', '+', '^', '$', '{', '}', '(', ')', '|', '[', ']', '\\' -> {
                    sb.append('\\').append(ch)
                }
                else -> sb.append(ch)
            }
        }
        sb.append('$')
        return sb.toString()
    }

    internal fun searchTextFileStreaming(
        path: Path,
        needle: String,
        caseSensitive: Boolean,
        chunkChars: Int,
        ctx: CoroutineContext,
    ): String? {
        if (needle.isEmpty()) return ""
        return try {
            // Deteksi biner cepat pada 8 KB awal (pakai ulang TextFileRepository.looksBinary).
            val sample = ByteArray(BINARY_SAMPLE_BYTES)
            val sampleLen = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
                var off = 0
                while (off < sample.size) {
                    ctx.ensureActive()
                    val n = input.read(sample, off, sample.size - off)
                    if (n <= 0) break
                    off += n
                }
                off
            }
            if (TextFileRepository.looksBinary(sample, sampleLen)) return null

            val ignoreCase = !caseSensitive
            val effectiveChunk = maxOf(chunkChars, needle.length + 64)
            val overlap = (needle.length - 1).coerceAtLeast(0)
            val buf = CharArray(effectiveChunk)
            var carry = ""

            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)

            BufferedInputStream(Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)).use { bis ->
                InputStreamReader(bis, decoder).use { reader ->
                    while (true) {
                        ctx.ensureActive()
                        val n = reader.read(buf)
                        if (n < 0) break
                        if (n == 0) continue

                        val window = if (carry.isEmpty()) String(buf, 0, n) else carry + String(buf, 0, n)
                        val idx = window.indexOf(needle, startIndex = 0, ignoreCase = ignoreCase)
                        if (idx >= 0) {
                            return buildSnippet(window, idx, needle.length)
                        }
                        carry = if (overlap > 0 && window.length >= overlap) {
                            window.substring(window.length - overlap)
                        } else {
                            window
                        }
                    }
                }
            }
            null
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    private fun buildSnippet(window: String, matchStart: Int, matchLen: Int): String {
        val from = (matchStart - 28).coerceAtLeast(0)
        val to = (matchStart + matchLen + 44).coerceAtMost(window.length)
        val slice = window.substring(from, to)
            .replace('\r', ' ')
            .replace('\n', ' ')
            .replace('\t', ' ')
            .trim()
        val prefix = if (from > 0) "…" else ""
        val suffix = if (to < window.length) "…" else ""
        return "$prefix$slice$suffix"
    }

    private fun safeRelative(root: Path, entry: Path): String =
        try {
            root.relativize(entry).toString()
        } catch (_: IllegalArgumentException) {
            entry.toString()
        }
}