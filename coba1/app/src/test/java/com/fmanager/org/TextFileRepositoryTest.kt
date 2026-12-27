package com.fmanager.org

import com.fmanager.org.data.LineEnding
import com.fmanager.org.data.TextFileRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TextFileRepositoryTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun isKnownTextFile_detectsExtensionsAndSpecialNames() {
        assertTrue(TextFileRepository.isKnownTextFile("MainActivity.kt"))
        assertTrue(TextFileRepository.isKnownTextFile("build.gradle.kts"))
        assertTrue(TextFileRepository.isKnownTextFile("Makefile"))
        assertTrue(TextFileRepository.isKnownTextFile(".gitignore"))
        assertFalse(TextFileRepository.isKnownTextFile("photo.jpg"))
        assertFalse(TextFileRepository.isKnownTextFile("archive.zip"))
        assertFalse(TextFileRepository.isKnownTextFile("random_no_ext"))
    }

    @Test
    fun probe_distinguishesUtf8TextAndBinary() = runBlocking {
        val textFile = temp.newFile("catatan.txt").apply {
            writeText("Halo dunia! 😊\nBaris kedua\r\n", Charsets.UTF_8)
        }
        val probeText = TextFileRepository.probe(textFile)
        assertFalse(probeText.isBinary)
        assertEquals(LineEnding.CRLF, probeText.preferredLineEnding)

        val binFile = temp.newFile("data.bin").apply {
            writeBytes(byteArrayOf(0x7F, 0x45, 0x4C, 0x46, 0x00, 0x01, 0x02))
        }
        val probeBin = TextFileRepository.probe(binFile)
        assertTrue(probeBin.isBinary)
    }

    @Test
    fun loadAndSave_preservesCrlfAndLeavesNoTempFiles() = runBlocking {
        val dir = temp.newFolder("work")
        val target = File(dir, "config.ini").apply {
            writeBytes("a=1\r\nb=2\r\n".toByteArray(Charsets.UTF_8))
        }

        val loaded = TextFileRepository.loadFullText(target)
        assertEquals("a=1\nb=2\n", loaded.text)
        assertEquals(LineEnding.CRLF, loaded.lineEnding)

        TextFileRepository.saveText(target, "a=1\nb=99\n", loaded.lineEnding)
        assertEquals("a=1\r\nb=99\r\n", target.readText(Charsets.UTF_8))
        assertEquals(listOf("config.ini"), dir.listFiles()?.map { it.name }.orEmpty())
    }

    @Test
    fun loadPage_paginatesAndSanitizesBinaryControls() = runBlocking {
        val file = temp.newFile("paged.bin")
        val content = ByteArray(100) { i ->
            when {
                i == 5 -> 0x00
                i == 6 -> '\n'.code.toByte()
                else -> ('A'.code + (i % 26)).toByte()
            }
        }
        file.writeBytes(content)

        val page0 = TextFileRepository.loadPage(
            file = file,
            pageIndex = 0,
            sanitizeBinary = true,
            pageSizeBytes = 40,
        )
        assertEquals(3, page0.totalPages)
        assertEquals(0, page0.pageIndex)
        assertEquals(100L, page0.totalBytes)
        assertEquals('·', page0.pageText[5])
        assertEquals('\n', page0.pageText[6])

        val page2 = TextFileRepository.loadPage(
            file = file,
            pageIndex = 99,
            sanitizeBinary = true,
            pageSizeBytes = 40,
        )
        assertEquals(2, page2.pageIndex)
        assertEquals(20, page2.pageText.length)
    }

    @Test
    fun saveText_keepsOriginalIntactWhenCanceledBeforeWrite() = runBlocking {
        val dir = temp.newFolder("safe")
        val target = File(dir, "important.kt").apply { writeText("val aman = true") }

        var canceled = false
        val job = launch {
            cancel()
            try {
                TextFileRepository.saveText(target, "TERTIMPA", LineEnding.LF)
            } catch (e: CancellationException) {
                canceled = true
                throw e
            }
        }
        job.join()

        assertTrue(canceled)
        assertEquals("val aman = true", target.readText(Charsets.UTF_8))
        assertEquals(listOf("important.kt"), dir.listFiles()?.map { it.name }.orEmpty())
    }
}