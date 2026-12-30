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
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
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
object FileSearchRepository {
    const val MAX_RESULTS = 2_000
    const val MAX_CONTENT_FILE_BYTES = 16L * 1024 * 1024
    const val CONTENT_CHUNK_CHARS = 32 * 1024
    private const val BINARY_SAMPLE_BYTES = 8 * 1024
    private const val BATCH_SIZE = 25
    private const val EMIT_INTERVAL_NANOS = 100_000_000L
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
            } catch (_: SecurityException) {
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
        val normalizedNeedle = normalizeLineEndings(needle)
        return try {
            BufferedInputStream(
                Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS),
                maxOf(BINARY_SAMPLE_BYTES * 2, 16 * 1024),
            ).use { bis ->
                bis.mark(BINARY_SAMPLE_BYTES + 1)
                val sample = ByteArray(BINARY_SAMPLE_BYTES)
                var sampleLen = 0
                while (sampleLen < sample.size) {
                    ctx.ensureActive()
                    val n = bis.read(sample, sampleLen, sample.size - sampleLen)
                    if (n <= 0) break
                    sampleLen += n
                }
                if (TextFileRepository.looksBinary(sample, sampleLen)) return null
                bis.reset()
                val ignoreCase = !caseSensitive
                val effectiveChunk = maxOf(chunkChars, normalizedNeedle.length + 64)
                val overlap = (normalizedNeedle.length - 1).coerceAtLeast(0)
                val buf = CharArray(effectiveChunk)
                val chunkSb = StringBuilder(effectiveChunk)
                var prevWasCr = false
                var carry = ""
                val decoder = Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE)
                InputStreamReader(bis, decoder).use { reader ->
                    while (true) {
                        ctx.ensureActive()
                        val n = reader.read(buf)
                        if (n < 0) break
                        if (n == 0) continue
                        chunkSb.setLength(0)
                        for (i in 0 until n) {
                            val ch = buf[i]
                            if (ch == '\n') {
                                if (prevWasCr) {
                                    prevWasCr = false
                                } else {
                                    chunkSb.append('\n')
                                }
                            } else if (ch == '\r') {
                                chunkSb.append('\n')
                                prevWasCr = true
                            } else {
                                prevWasCr = false
                                chunkSb.append(ch)
                            }
                        }
                        val chunk = chunkSb.toString()
                        val window = if (carry.isEmpty()) chunk else carry + chunk
                        val idx = window.indexOf(normalizedNeedle, startIndex = 0, ignoreCase = ignoreCase)
                        if (idx >= 0) {
                            return buildSnippet(window, idx, normalizedNeedle.length)
                        }
                        carry = if (overlap == 0) {
                            ""
                        } else if (window.length >= overlap) {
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

    private fun normalizeLineEndings(text: String): String {
        if (text.indexOf('\r') < 0) return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '\r') {
                sb.append('\n')
                if (i + 1 < text.length && text[i + 1] == '\n') {
                    i++
                }
            } else {
                sb.append(ch)
            }
            i++
        }
        return sb.toString()
    }

    private fun buildSnippet(window: String, matchStart: Int, matchLen: Int): String {
        val from = (matchStart - 28).coerceAtLeast(0)
        val to = (matchStart + matchLen + 44).coerceAtMost(window.length)
        val sb = StringBuilder(to - from)
        var lastWasSpace = true
        for (i in from until to) {
            val ch = window[i]
            if (ch == '\r' || ch == '\n' || ch == '\t' || ch == ' ') {
                if (!lastWasSpace) {
                    sb.append(' ')
                    lastWasSpace = true
                }
            } else {
                sb.append(ch)
                lastWasSpace = false
            }
        }
        val slice = sb.toString().trimEnd()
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