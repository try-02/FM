package com.fmanager.org.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.io.SyncFailedException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale

enum class LineEnding { LF, CRLF }

data class FileProbe(
    val sizeBytes: Long,
    val isBinary: Boolean,
    val preferredLineEnding: LineEnding,
)

data class FullTextResult(
    val text: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val lineEnding: LineEnding,
)

data class PagedTextResult(
    val pageText: String,
    val pageIndex: Int,
    val totalPages: Int,
    val totalBytes: Long,
)

data class SaveResult(
    val sizeBytes: Long,
    val lastModified: Long,
)

/**
 * Lapisan data untuk membaca dan menyimpan file teks/biner di Dispatchers.IO.
 * - Penulisan selalu atomik (file .tmp -> flush + fsync -> atomic move) agar file asli tidak rusak.
 * - File di atas batas memori editor dibuka bertahap per halaman (64 KB).
 */
object TextFileRepository {
    const val FULL_EDITOR_LIMIT_BYTES = 16L * 1024 * 1024
    const val HARD_FULL_EDITOR_LIMIT_BYTES = 32L * 1024 * 1024
    const val PAGE_SIZE_BYTES = 64 * 1024
    private const val PROBE_SAMPLE_BYTES = 8 * 1024
    private const val READ_CHAR_CHUNK = 16 * 1024
    private const val WRITE_BYTE_CHUNK = 64 * 1024

    private val TEXT_EXTENSIONS = setOf(
        "txt", "md", "markdown", "log", "csv", "tsv",
        "kt", "kts", "java", "xml", "json", "json5", "yaml", "yml",
        "toml", "ini", "cfg", "conf", "properties", "prop", "gradle",
        "sh", "bash", "zsh", "bat", "cmd", "ps1",
        "py", "js", "mjs", "cjs", "ts", "tsx", "jsx",
        "html", "htm", "css", "scss", "less", "sql",
        "c", "cc", "cpp", "cxx", "h", "hpp", "rs", "go", "rb", "php", "swift", "dart", "lua", "r", "pl",
        "smali", "pro", "gitignore", "gitattributes", "editorconfig", "env", "rc",
        "svg", "plist", "diff", "patch", "mk", "cmake", "nix", "lock", "mf", "sf", "pom", "aidl",
    )

    private val TEXT_FILENAMES = setOf(
        "makefile", "dockerfile", "cmakelists.txt", "gradlew",
        "license", "readme", "changelog", "procfile", "gemfile", "rakefile",
        ".gitignore", ".gitattributes", ".editorconfig", ".bashrc", ".zshrc", ".profile",
    )

    fun isKnownTextFile(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        if (lower in TEXT_FILENAMES) return true
        val dot = lower.lastIndexOf('.')
        if (dot <= 0 || dot == lower.lastIndex) return false
        return lower.substring(dot + 1) in TEXT_EXTENSIONS
    }

    suspend fun probe(file: File): FileProbe = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val path = file.toPath()
        val attrs = Files.readAttributes(path, BasicFileAttributes::class.java)
        if (!attrs.isRegularFile) {
            throw IOException("Not a regular file: ${file.path}")
        }
        val sample = ByteArray(PROBE_SAMPLE_BYTES)
        val count = Files.newInputStream(path).use { input ->
            var offset = 0
            while (offset < sample.size) {
                ctx.ensureActive()
                val n = input.read(sample, offset, sample.size - offset)
                if (n <= 0) break
                offset += n
            }
            offset
        }
        FileProbe(
            sizeBytes = attrs.size(),
            isBinary = looksBinary(sample, count),
            preferredLineEnding = detectSampleLineEnding(sample, count),
        )
    }

    suspend fun loadFullText(file: File): FullTextResult = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val path = file.toPath()
        val attrs = Files.readAttributes(path, BasicFileAttributes::class.java)
        if (!attrs.isRegularFile) {
            throw IOException("Not a regular file: ${file.path}")
        }
        val size = attrs.size()
        if (size > HARD_FULL_EDITOR_LIMIT_BYTES) {
            throw IOException("File exceeds full editor limit: $size bytes")
        }

        val sb = StringBuilder(size.coerceAtMost(Int.MAX_VALUE.toLong()).toInt().coerceAtLeast(64))
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        val buf = CharArray(READ_CHAR_CHUNK)
        BufferedInputStream(Files.newInputStream(path)).use { bis ->
            InputStreamReader(bis, decoder).use { reader ->
                while (true) {
                    ctx.ensureActive()
                    val n = reader.read(buf)
                    if (n < 0) break
                    sb.append(buf, 0, n)
                }
            }
        }
        ctx.ensureActive()
        val raw = sb.toString()
        val hasCrLf = raw.indexOf("\r\n") >= 0
        val normalized = if (hasCrLf) raw.replace("\r\n", "\n") else raw
        FullTextResult(
            text = normalized,
            sizeBytes = size,
            lastModified = attrs.lastModifiedTime().toMillis(),
            lineEnding = if (hasCrLf) LineEnding.CRLF else LineEnding.LF,
        )
    }

    suspend fun loadPage(
        file: File,
        pageIndex: Int,
        sanitizeBinary: Boolean,
        pageSizeBytes: Int = PAGE_SIZE_BYTES,
    ): PagedTextResult = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        require(pageSizeBytes > 0) { "pageSizeBytes must be positive" }
        val resolved = resolveTargetPath(file.toPath()).toFile()
        RandomAccessFile(resolved, "r").use { raf ->
            val totalBytes = raf.length()
            val totalPages = if (totalBytes == 0L) {
                1
            } else {
                ((totalBytes + pageSizeBytes - 1L) / pageSizeBytes).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            }
            val safePage = pageIndex.coerceIn(0, totalPages - 1)
            val offset = safePage.toLong() * pageSizeBytes
            val toRead = minOf(pageSizeBytes.toLong(), (totalBytes - offset).coerceAtLeast(0L)).toInt()
            val bytes = ByteArray(toRead)
            if (toRead > 0) {
                ctx.ensureActive()
                raf.seek(offset)
                raf.readFully(bytes)
            }
            ctx.ensureActive()
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
            var text = decoder.decode(ByteBuffer.wrap(bytes)).toString().replace("\r\n", "\n")
            if (sanitizeBinary) {
                text = sanitizeControlChars(text)
            }
            PagedTextResult(
                pageText = text,
                pageIndex = safePage,
                totalPages = totalPages,
                totalBytes = totalBytes,
            )
        }
    }

    suspend fun saveText(
        file: File,
        text: String,
        lineEnding: LineEnding,
    ): SaveResult = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val targetPath = resolveTargetPath(file.toPath())
        val parent = targetPath.parent ?: throw IOException("No parent directory for ${file.path}")
        if (!Files.isDirectory(parent)) {
            throw IOException("Parent directory does not exist: $parent")
        }

        val payload = when (lineEnding) {
            LineEnding.CRLF -> text.replace("\r\n", "\n").replace("\n", "\r\n")
            LineEnding.LF -> text
        }
        val bytes = payload.toByteArray(Charsets.UTF_8)
        val tmp = Files.createTempFile(parent, ".fmanager_save_", ".tmp")
        try {
            FileOutputStream(tmp.toFile()).use { out ->
                var written = 0
                while (written < bytes.size) {
                    ctx.ensureActive()
                    val len = minOf(WRITE_BYTE_CHUNK, bytes.size - written)
                    out.write(bytes, written, len)
                    written += len
                }
                out.flush()
                try {
                    out.fd.sync()
                } catch (_: SyncFailedException) {
                    // Abaikan jika filesystem tidak mendukung fsync eksplisit.
                }
            }
            ctx.ensureActive()
            try {
                Files.move(
                    tmp,
                    targetPath,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, targetPath, StandardCopyOption.REPLACE_EXISTING)
            }
            val attrs = Files.readAttributes(targetPath, BasicFileAttributes::class.java)
            SaveResult(
                sizeBytes = attrs.size(),
                lastModified = attrs.lastModifiedTime().toMillis(),
            )
        } catch (t: Throwable) {
            try {
                Files.deleteIfExists(tmp)
            } catch (cleanup: IOException) {
                t.addSuppressed(cleanup)
            }
            throw t
        }
    }

    private fun resolveTargetPath(rawPath: java.nio.file.Path): java.nio.file.Path =
        if (Files.isSymbolicLink(rawPath)) rawPath.toRealPath() else rawPath

    internal fun looksBinary(sample: ByteArray, length: Int): Boolean {
        if (length <= 0) return false
        var suspicious = 0
        for (i in 0 until length) {
            val b = sample[i].toInt() and 0xFF
            if (b == 0) return true
            val isControl = (b in 1..8) || b == 11 || b == 12 || (b in 14..26) || (b in 28..31)
            if (isControl) suspicious++
        }
        return suspicious * 10 > length
    }

    private fun detectSampleLineEnding(sample: ByteArray, length: Int): LineEnding {
        for (i in 0 until length - 1) {
            if (sample[i] == '\r'.code.toByte() && sample[i + 1] == '\n'.code.toByte()) {
                return LineEnding.CRLF
            }
        }
        return LineEnding.LF
    }

    private fun sanitizeControlChars(text: String): String {
        var needsClean = false
        for (ch in text) {
            if (ch < ' ' && ch != '\n' && ch != '\t') {
                needsClean = true
                break
            }
        }
        if (!needsClean) return text
        val sb = StringBuilder(text.length)
        for (ch in text) {
            if (ch < ' ' && ch != '\n' && ch != '\t') {
                sb.append('·')
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }
}