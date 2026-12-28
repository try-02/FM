package com.fmanager.org.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.util.Locale

/**
 * Antarmuka sumber byte agar fitur edit/patch (PatchedByteSource) bisa disambungkan di masa depan
 * tanpa membongkar lapisan UI atau mesin pencarian Hex Viewer.
 */
interface ByteSource : Closeable {
    val size: Long

    // Selalu kembalikan array baru, bukan array milik cache internal.
    suspend fun read(offset: Long, length: Int): ByteArray
}

/**
 * Sumber byte berbasis FileChannel.read(ByteBuffer, position) yang mendukung file > 4 GB.
 * Membaca berulang hingga buffer penuh atau mencapai EOF.
 */
class FileChannelByteSource private constructor(
    private val channel: FileChannel,
    @Volatile private var knownSize: Long,
) : ByteSource {

    override val size: Long
        get() = knownSize

    suspend fun refreshSize(): Long = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val actual = channel.size()
        knownSize = actual
        actual
    }

    override suspend fun read(offset: Long, length: Int): ByteArray {
        if (offset < 0L || length <= 0) return ByteArray(0)
        return withContext(Dispatchers.IO) {
            val ctx = currentCoroutineContext()
            ctx.ensureActive()
            val currentFileSize = channel.size()
            knownSize = currentFileSize
            if (offset >= currentFileSize) return@withContext ByteArray(0)

            val toRead = minOf(length.toLong(), currentFileSize - offset).toInt()
            if (toRead <= 0) return@withContext ByteArray(0)

            val buf = ByteBuffer.allocate(toRead)
            var pos = offset
            while (buf.hasRemaining()) {
                ctx.ensureActive()
                val n = channel.read(buf, pos)
                if (n <= 0) break
                pos += n
            }
            val actualRead = buf.position()
            if (actualRead == toRead) {
                buf.array()
            } else {
                buf.array().copyOf(actualRead)
            }
        }
    }

    override fun close() {
        channel.close()
    }

    companion object {
        suspend fun open(file: File): FileChannelByteSource = withContext(Dispatchers.IO) {
            val ctx = currentCoroutineContext()
            ctx.ensureActive()
            val path = file.toPath()
            if (!Files.isRegularFile(path)) {
                throw IOException("Not a regular file: ${file.path}")
            }
            val channel = FileChannel.open(path, StandardOpenOption.READ)
            try {
                ctx.ensureActive()
                FileChannelByteSource(channel, channel.size())
            } catch (t: Throwable) {
                try {
                    channel.close()
                } catch (cleanup: IOException) {
                    t.addSuppressed(cleanup)
                }
                throw t
            }
        }
    }
}

/**
 * Pembungkus ByteSource dengan cache LRU blok 64 KB kecil.
 * Menyediakan peekCached() murni di memori agar Compose/UI tidak pernah melakukan disk I/O sinkron.
 */
class CachedByteSource(
    private val delegate: ByteSource,
    private val maxCachedBlocks: Int = DEFAULT_MAX_CACHED_BLOCKS,
    val blockSize: Int = DEFAULT_BLOCK_SIZE,
) : ByteSource {

    private val lock = Any()
    private val cache = object : LinkedHashMap<Long, ByteArray>(maxCachedBlocks + 2, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean =
            size > maxCachedBlocks
    }

    override val size: Long
        get() = delegate.size

    fun invalidate() {
        synchronized(lock) {
            cache.clear()
        }
    }

    fun hasBlocksFor(offset: Long, length: Int): Boolean {
        if (offset < 0L || length <= 0) return true
        val fileSize = delegate.size
        if (offset >= fileSize) return true
        val end = minOf(offset + length, fileSize)
        val firstBlock = offset / blockSize
        val lastBlock = (end - 1L) / blockSize
        synchronized(lock) {
            for (b in firstBlock..lastBlock) {
                if (!cache.containsKey(b)) return false
            }
            return true
        }
    }

    /** Membaca dari cache LRU di memori saja. Mengembalikan null jika ada blok yang belum dimuat. */
    fun peekCached(offset: Long, length: Int): ByteArray? {
        if (offset < 0L || length <= 0) return ByteArray(0)
        val fileSize = delegate.size
        if (offset >= fileSize) return ByteArray(0)
        val cappedLen = minOf(length.toLong(), fileSize - offset).toInt()
        if (cappedLen <= 0) return ByteArray(0)

        val out = ByteArray(cappedLen)
        var cursor = offset
        var outPos = 0
        synchronized(lock) {
            while (outPos < cappedLen) {
                val blockIdx = cursor / blockSize
                val blockData = cache[blockIdx] ?: return null
                val blockOffset = (cursor % blockSize).toInt()
                val availableInBlock = (blockData.size - blockOffset).coerceAtLeast(0)
                if (availableInBlock == 0) break
                val copyLen = minOf(cappedLen - outPos, availableInBlock)
                System.arraycopy(blockData, blockOffset, out, outPos, copyLen)
                outPos += copyLen
                cursor += copyLen
            }
        }
        return if (outPos == cappedLen) out else out.copyOf(outPos)
    }

    override suspend fun read(offset: Long, length: Int): ByteArray {
        if (offset < 0L || length <= 0) return ByteArray(0)
        val prevKnownSize = delegate.size
        val firstBlock = offset / blockSize
        val approxEnd = (offset + length - 1L).coerceAtLeast(offset)
        val lastBlock = approxEnd / blockSize

        // Pastikan blok-blok yang diminta sudah ada di cache (isi di Dispatchers.IO bila belum).
        var blockIdx = firstBlock
        while (blockIdx <= lastBlock) {
            val cached = synchronized(lock) { cache[blockIdx] }
            if (cached == null) {
                val blockStart = blockIdx * blockSize
                val loaded = delegate.read(blockStart, blockSize)
                if (delegate.size != prevKnownSize) {
                    invalidate()
                }
                synchronized(lock) {
                    if (loaded.isNotEmpty()) {
                        cache[blockIdx] = loaded
                    }
                }
                if (loaded.size < blockSize) break
            }
            blockIdx++
        }

        val currentSize = delegate.size
        if (offset >= currentSize) return ByteArray(0)
        val targetLen = minOf(length.toLong(), currentSize - offset).toInt()
        val out = ByteArray(targetLen)
        var cursor = offset
        var outPos = 0
        synchronized(lock) {
            while (outPos < targetLen) {
                val idx = cursor / blockSize
                val blockData = cache[idx] ?: break
                val blockOffset = (cursor % blockSize).toInt()
                val available = (blockData.size - blockOffset).coerceAtLeast(0)
                if (available == 0) break
                val copyLen = minOf(targetLen - outPos, available)
                System.arraycopy(blockData, blockOffset, out, outPos, copyLen)
                outPos += copyLen
                cursor += copyLen
            }
        }
        return if (outPos == targetLen) out else out.copyOf(outPos)
    }

    override fun close() {
        invalidate()
        delegate.close()
    }

    companion object {
        const val DEFAULT_BLOCK_SIZE = 64 * 1024
        const val DEFAULT_MAX_CACHED_BLOCKS = 16
    }
}

data class HexRow(
    val offset: Long,
    val offsetText: String,
    val byteHexes: List<String>,
    val asciiText: String,
)

object HexFormatter {
    private val HEX_BYTES: Array<String> = Array(256) { i ->
        i.toString(16).uppercase(Locale.ROOT).padStart(2, '0')
    }

    fun offsetHexDigits(fileSize: Long): Int =
        if (fileSize > 0xFFFF_FFFFL) 12 else 8

    fun formatOffset(offset: Long, digits: Int): String {
        val hex = java.lang.Long.toHexString(offset).uppercase(Locale.ROOT)
        return if (hex.length >= digits) hex else "0".repeat(digits - hex.length) + hex
    }

    fun byteHex(value: Byte): String = HEX_BYTES[value.toInt() and 0xFF]

    fun sampleLine(bytesPerRow: Int, offsetDigits: Int): String {
        val off = "0".repeat(offsetDigits)
        val sb = StringBuilder(offsetDigits + 2 + bytesPerRow * 3 + 2 + bytesPerRow)
        sb.append(off).append("  ")
        for (i in 0 until bytesPerRow) {
            if (i > 0) {
                sb.append(' ')
                if (bytesPerRow == 16 && i == 8) sb.append(' ')
            }
            sb.append("WW")
        }
        sb.append("  ")
        repeat(bytesPerRow) { sb.append('W') }
        return sb.toString()
    }

    fun formatRow(offset: Long, bytes: ByteArray, offsetDigits: Int): HexRow {
        val hexList = ArrayList<String>(bytes.size)
        val ascii = StringBuilder(bytes.size)
        for (b in bytes) {
            val u = b.toInt() and 0xFF
            hexList.add(HEX_BYTES[u])
            ascii.append(if (u in 0x20..0x7E) u.toChar() else '.')
        }
        return HexRow(
            offset = offset,
            offsetText = formatOffset(offset, offsetDigits),
            byteHexes = hexList,
            asciiText = ascii.toString(),
        )
    }
}

data class ByteInspection(
    val offset: Long,
    val int8: String,
    val uint8: String,
    val int16: String,
    val uint16: String,
    val int32: String,
    val uint32: String,
    val int64: String,
    val uint64: String,
    val float32: String,
    val float64: String,
    val utf8: String,
)

object ByteInspector {
    private const val MISSING = "—"

    fun inspect(offset: Long, bytes: ByteArray, littleEndian: Boolean): ByteInspection {
        if (bytes.isEmpty()) {
            return ByteInspection(
                offset = offset,
                int8 = MISSING,
                uint8 = MISSING,
                int16 = MISSING,
                uint16 = MISSING,
                int32 = MISSING,
                uint32 = MISSING,
                int64 = MISSING,
                uint64 = MISSING,
                float32 = MISSING,
                float64 = MISSING,
                utf8 = MISSING,
            )
        }

        val buf = ByteBuffer.wrap(bytes).order(
            if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN,
        )

        val b0 = buf.get(0)
        val int8 = b0.toInt().toString()
        val uint8 = (b0.toInt() and 0xFF).toString()

        val int16: String
        val uint16: String
        if (bytes.size >= 2) {
            val s = buf.getShort(0)
            int16 = s.toString()
            uint16 = (s.toInt() and 0xFFFF).toString()
        } else {
            int16 = MISSING
            uint16 = MISSING
        }

        val int32: String
        val uint32: String
        val float32: String
        if (bytes.size >= 4) {
            val i = buf.getInt(0)
            int32 = i.toString()
            uint32 = (i.toLong() and 0xFFFF_FFFFL).toString()
            float32 = formatFloat(buf.getFloat(0).toDouble())
        } else {
            int32 = MISSING
            uint32 = MISSING
            float32 = MISSING
        }

        val int64: String
        val uint64: String
        val float64: String
        if (bytes.size >= 8) {
            val l = buf.getLong(0)
            int64 = l.toString()
            uint64 = l.toULong().toString()
            float64 = formatFloat(buf.getDouble(0))
        } else {
            int64 = MISSING
            uint64 = MISSING
            float64 = MISSING
        }

        return ByteInspection(
            offset = offset,
            int8 = int8,
            uint8 = uint8,
            int16 = int16,
            uint16 = uint16,
            int32 = int32,
            uint32 = uint32,
            int64 = int64,
            uint64 = uint64,
            float32 = float32,
            float64 = float64,
            utf8 = decodeFirstUtf8(bytes),
        )
    }

    internal fun decodeFirstUtf8(bytes: ByteArray): String {
        if (bytes.isEmpty()) return MISSING
        val lead = bytes[0].toInt() and 0xFF
        val expectedLen = when {
            lead <= 0x7F -> 1
            lead in 0xC2..0xDF -> 2
            lead in 0xE0..0xEF -> 3
            lead in 0xF0..0xF4 -> 4
            else -> return MISSING
        }
        if (bytes.size < expectedLen) return MISSING

        return try {
            val decoded = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, 0, expectedLen))
                .toString()
            if (decoded.isEmpty()) return MISSING
            val cp = decoded.codePointAt(0)
            val cpHex = cp.toString(16).uppercase(Locale.ROOT).padStart(4, '0')
            val label = when (cp) {
                0x0A -> "\\n"
                0x0D -> "\\r"
                0x09 -> "\\t"
                0x20 -> "' '"
                else -> if (Character.isISOControl(cp)) "<ctrl>" else "'$decoded'"
            }
            "$label (U+$cpHex)"
        } catch (_: CharacterCodingException) {
            MISSING
        }
    }

    private fun formatFloat(value: Double): String = when {
        value.isNaN() -> "NaN"
        value == Double.POSITIVE_INFINITY -> "+Infinity"
        value == Double.NEGATIVE_INFINITY -> "-Infinity"
        else -> String.format(Locale.US, "%.6g", value)
    }
}

sealed interface OffsetParseResult {
    data class Valid(val offset: Long) : OffsetParseResult
    data object Empty : OffsetParseResult
    data object InvalidFormat : OffsetParseResult
    data class OutOfRange(val maxOffset: Long) : OffsetParseResult
}

object OffsetParser {
    fun parse(input: String, defaultHex: Boolean, fileSize: Long): OffsetParseResult {
        val raw = input.trim()
        if (raw.isEmpty()) return OffsetParseResult.Empty
        if (fileSize <= 0L) return OffsetParseResult.OutOfRange(0L)
        if (raw.startsWith("-")) return OffsetParseResult.OutOfRange(fileSize - 1L)

        val (digits, radix) = when {
            raw.startsWith("0x", ignoreCase = true) -> raw.substring(2) to 16
            raw.endsWith("h", ignoreCase = true) -> raw.dropLast(1) to 16
            defaultHex -> raw to 16
            else -> raw to 10
        }
        if (digits.isEmpty()) return OffsetParseResult.InvalidFormat

        val parsed = digits.toLongOrNull(radix) ?: return OffsetParseResult.InvalidFormat
        val maxOffset = fileSize - 1L
        return if (parsed in 0L..maxOffset) {
            OffsetParseResult.Valid(parsed)
        } else {
            OffsetParseResult.OutOfRange(maxOffset)
        }
    }
}

object HexSearch {
    const val DEFAULT_SCAN_CHUNK_SIZE = 64 * 1024

    fun parseHexPattern(input: String): ByteArray? {
        val cleaned = buildString(input.length) {
            val tokens = input.trim().split(Regex("\\s+"))
            for (tok in tokens) {
                if (tok.isEmpty()) continue
                val t = if (tok.startsWith("0x", ignoreCase = true)) tok.substring(2) else tok
                for (ch in t) {
                    if (ch == ':' || ch == '-') continue
                    append(ch)
                }
            }
        }
        if (cleaned.isEmpty() || cleaned.length % 2 != 0) return null
        val out = ByteArray(cleaned.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(cleaned[i * 2], 16)
            val lo = Character.digit(cleaned[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    fun parseTextPattern(input: String): ByteArray? =
        if (input.isEmpty()) null else input.toByteArray(Charsets.UTF_8)

    /**
     * Memindai pola byte mulai dari [startOffset] memakai KMP serta overlap = pattern.size - 1.
     * Pembaruan progres dipanggil tiap kenaikan 1%. Dapat dibatalkan via coroutine cancellation.
     */
    suspend fun findNext(
        source: ByteSource,
        pattern: ByteArray,
        startOffset: Long,
        chunkSize: Int = DEFAULT_SCAN_CHUNK_SIZE,
        onProgress: (Int) -> Unit = {},
    ): Long? {
        if (pattern.isEmpty() || startOffset < 0L) return null
        val totalSize = source.size
        if (startOffset >= totalSize || pattern.size.toLong() > totalSize - startOffset) {
            return null
        }

        val ctx = currentCoroutineContext()
        val lps = buildLps(pattern)
        val overlap = pattern.size - 1
        val effectiveChunk = maxOf(chunkSize, overlap + 1)

        var pos = startOffset
        var lastReportedPct = -1
        val remainingTotal = (totalSize - startOffset).coerceAtLeast(1L)

        while (pos < totalSize) {
            ctx.ensureActive()
            val chunk = source.read(pos, effectiveChunk)
            if (chunk.isEmpty()) break

            val localIdx = kmpIndexOf(chunk, pattern, lps)
            if (localIdx >= 0) {
                onProgress(100)
                return pos + localIdx
            }

            val pct = (((pos + chunk.size - startOffset).toDouble() / remainingTotal.toDouble()) * 100.0)
                .toInt()
                .coerceIn(0, 100)
            if (pct > lastReportedPct) {
                lastReportedPct = pct
                onProgress(pct)
            }

            if (pos + chunk.size >= source.size || chunk.size <= overlap) {
                break
            }
            pos += (chunk.size - overlap)
        }
        return null
    }

    private fun buildLps(pattern: ByteArray): IntArray {
        val lps = IntArray(pattern.size)
        var len = 0
        var i = 1
        while (i < pattern.size) {
            if (pattern[i] == pattern[len]) {
                len++
                lps[i] = len
                i++
            } else if (len != 0) {
                len = lps[len - 1]
            } else {
                lps[i] = 0
                i++
            }
        }
        return lps
    }

    private fun kmpIndexOf(haystack: ByteArray, needle: ByteArray, lps: IntArray): Int {
        if (haystack.size < needle.size) return -1
        var i = 0
        var j = 0
        while (i < haystack.size) {
            if (haystack[i] == needle[j]) {
                i++
                j++
                if (j == needle.size) {
                    return i - j
                }
            } else if (j != 0) {
                j = lps[j - 1]
            } else {
                i++
            }
        }
        return -1
    }
}