package com.fmanager.org

import com.fmanager.org.data.ByteInspector
import com.fmanager.org.data.ByteSource
import com.fmanager.org.data.CachedByteSource
import com.fmanager.org.data.FileChannelByteSource
import com.fmanager.org.data.HexFormatter
import com.fmanager.org.data.HexSearch
import com.fmanager.org.data.OffsetParseResult
import com.fmanager.org.data.OffsetParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HexRepositoryTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun formatRow_formatsOffsetsBytesAndAsciiCorrectly() {
        val data = byteArrayOf(0x7F, 0x45, 0x4C, 0x46, 0x00, 0x0A, 0x41, 0x7E, 0x80.toByte())
        val row = HexFormatter.formatRow(
            offset = 0x10L,
            bytes = data,
            offsetDigits = HexFormatter.offsetHexDigits(1024L),
        )
        assertEquals("00000010", row.offsetText)
        assertEquals(listOf("7F", "45", "4C", "46", "00", "0A", "41", "7E", "80"), row.byteHexes)
        assertEquals(".ELF..A~.", row.asciiText)

        val largeDigits = HexFormatter.offsetHexDigits(5L * 1024 * 1024 * 1024)
        assertEquals(12, largeDigits)
        assertEquals("000140000000", HexFormatter.formatOffset(0x1_4000_0000L, largeDigits))
    }

    @Test
    fun parseOffset_handlesHexDecimalAndBounds() {
        val size = 0x1000L // max offset = 0x0FFF (4095)
        assertEquals(OffsetParseResult.Empty, OffsetParser.parse("  ", defaultHex = true, fileSize = size))
        assertEquals(OffsetParseResult.Valid(0x1A4L), OffsetParser.parse("1a4", defaultHex = true, fileSize = size))
        assertEquals(OffsetParseResult.Valid(0x1A4L), OffsetParser.parse("0x1A4", defaultHex = false, fileSize = size))
        assertEquals(OffsetParseResult.Valid(420L), OffsetParser.parse("420", defaultHex = false, fileSize = size))
        assertEquals(
            OffsetParseResult.OutOfRange(0xFFFL),
            OffsetParser.parse("0x1000", defaultHex = true, fileSize = size),
        )
        assertEquals(
            OffsetParseResult.OutOfRange(0xFFFL),
            OffsetParser.parse("-1", defaultHex = true, fileSize = size),
        )
        assertEquals(
            OffsetParseResult.InvalidFormat,
            OffsetParser.parse("xyz", defaultHex = true, fileSize = size),
        )
    }

    @Test
    fun inspect_decodesAllTypesUint64DoubleUtf8AndHandlesShortTail() {
        // 8 byte: 0xFF x 8 -> UInt64 = 18446744073709551615, Int64 = -1
        val maxU64 = ByteArray(8) { 0xFF.toByte() }
        val resMax = ByteInspector.inspect(0L, maxU64, littleEndian = true)
        assertEquals("-1", resMax.int8)
        assertEquals("255", resMax.uint8)
        assertEquals("-1", resMax.int64)
        assertEquals("18446744073709551615", resMax.uint64)
        assertEquals("—", resMax.utf8) // 0xFF tidak valid UTF-8

        // Tail pendek (3 byte): Int32/Int64/Float/Double harus "—"
        val shortTail = byteArrayOf(0x34, 0x12, 0x41)
        val resShort = ByteInspector.inspect(10L, shortTail, littleEndian = true)
        assertEquals("4660", resShort.int16) // 0x1234
        assertEquals("4660", resShort.uint16)
        assertEquals("—", resShort.int32)
        assertEquals("—", resShort.uint32)
        assertEquals("—", resShort.int64)
        assertEquals("—", resShort.uint64)
        assertEquals("—", resShort.float32)
        assertEquals("—", resShort.float64)

        // UTF-8 emoji 4-byte 🚀 (F0 9F 9A 80) tidak dipengaruhi LE/BE
        val rocket = "🚀".toByteArray(Charsets.UTF_8)
        val utf8Le = ByteInspector.inspect(0L, rocket, littleEndian = true).utf8
        val utf8Be = ByteInspector.inspect(0L, rocket, littleEndian = false).utf8
        assertEquals("'🚀' (U+1F680)", utf8Le)
        assertEquals(utf8Le, utf8Be)
    }

    @Test
    fun fileChannelAndCachedByteSource_returnsFreshArrayAndHandlesShortEof() = runBlocking {
        val file = temp.newFile("sample.bin")
        val content = ByteArray(100) { it.toByte() }
        file.writeBytes(content)

        FileChannelByteSource.open(file).use { raw ->
            CachedByteSource(raw, maxCachedBlocks = 2, blockSize = 32).use { cached ->
                val a = cached.read(10L, 16)
                val b = cached.read(10L, 16)
                assertArrayEquals(content.copyOfRange(10, 26), a)
                // Mutasi array hasil read() tidak boleh merusak cache internal.
                a[0] = 0x7F
                assertArrayEquals(content.copyOfRange(10, 26), b)

                val tail = cached.read(95L, 20)
                assertArrayEquals(content.copyOfRange(95, 100), tail)
                assertEquals(0, cached.read(100L, 10).size)
            }
        }
    }

    @Test
    fun hexSearch_findsPatternCrossingChunkBoundaryWithOverlapAndReportsProgress() = runBlocking {
        val data = ByteArray(200) { 0x00 }
        val pattern = byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte(), 0x42)
        // Taruh pola tepat melintasi batas chunk 32 byte (index 30..34).
        System.arraycopy(pattern, 0, data, 30, pattern.size)
        // Taruh kemunculan kedua di 150..154.
        System.arraycopy(pattern, 0, data, 150, pattern.size)

        val memSource = object : ByteSource {
            override val size: Long = data.size.toLong()
            override suspend fun read(offset: Long, length: Int): ByteArray {
                val start = offset.toInt().coerceIn(0, data.size)
                val end = (start + length).coerceIn(start, data.size)
                return data.copyOfRange(start, end)
            }
            override fun close() = Unit
        }

        val progresses = mutableListOf<Int>()
        val first = HexSearch.findNext(
            source = memSource,
            pattern = pattern,
            startOffset = 0L,
            chunkSize = 32,
            onProgress = { progresses.add(it) },
        )
        assertEquals(30L, first)
        assertTrue(progresses.isNotEmpty())

        val second = HexSearch.findNext(
            source = memSource,
            pattern = pattern,
            startOffset = 31L,
            chunkSize = 32,
        )
        assertEquals(150L, second)

        val none = HexSearch.findNext(
            source = memSource,
            pattern = pattern,
            startOffset = 151L,
            chunkSize = 32,
        )
        assertNull(none)
    }

    @Test
    fun hexSearch_parseHexPatternAndCancellation() = runBlocking {
        val parsed = HexSearch.parseHexPattern("7f 45:4c-46")
        assertNotNull(parsed)
        assertArrayEquals(byteArrayOf(0x7F, 0x45, 0x4C, 0x46), parsed)
        assertNull(HexSearch.parseHexPattern("7F 4"))
        assertNull(HexSearch.parseHexPattern("ZZ"))

        val bigDummy = object : ByteSource {
            override val size: Long = 10_000_000L
            override suspend fun read(offset: Long, length: Int): ByteArray =
                ByteArray(minOf(length.toLong(), size - offset).toInt())
            override fun close() = Unit
        }

        var canceled = false
        val job = launch {
            try {
                HexSearch.findNext(bigDummy, byteArrayOf(0x01, 0x02), 0L, chunkSize = 1024) {
                    coroutineContext.cancel()
                }
            } catch (e: CancellationException) {
                canceled = true
                throw e
            }
        }
        job.join()
        assertTrue(canceled)
    }
}