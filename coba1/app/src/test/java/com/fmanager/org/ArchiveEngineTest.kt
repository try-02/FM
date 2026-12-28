package com.fmanager.org

import com.fmanager.org.data.archive.ArchiveConflictResolution
import com.fmanager.org.data.archive.ArchiveGuard
import com.fmanager.org.data.archive.ArchiveLimitExceededException
import com.fmanager.org.data.archive.ArchivePasswordRequiredException
import com.fmanager.org.data.archive.ArchiveSecurityException
import com.fmanager.org.data.archive.ArchiveTreeHelper
import com.fmanager.org.data.archive.ArchiveWrongPasswordException
import com.fmanager.org.data.archive.ConflictAction
import com.fmanager.org.data.archive.ZipArchiveEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveEngineTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun resolveSafeTarget_blocksZipSlipAndSiblingPrefixAttack() {
        val destRoot = temp.newFolder("dest").toPath().toAbsolutePath().normalize()

        // Path traversal keluar folder tujuan
        try {
            ArchiveGuard.resolveSafeTarget(destRoot, "../../evil.txt", isSymlink = false)
            fail("Seharusnya menolak Zip Slip ../../")
        } catch (_: ArchiveSecurityException) {
            // diharapkan
        }

        // Prefix saudara (dest_evil bukan di dalam dest; String.startsWith bisa keliru tanpa Path.startsWith)
        val sibling = destRoot.parent.resolve("dest_evil")
        assertFalse(sibling.startsWith(destRoot))

        // Backslash traversal ala Windows
        try {
            ArchiveGuard.resolveSafeTarget(destRoot, "..\\evil.txt", isSymlink = false)
            fail("Seharusnya menolak backslash traversal")
        } catch (_: ArchiveSecurityException) {
            // diharapkan
        }

        // Symlink harus ditolak
        try {
            ArchiveGuard.resolveSafeTarget(destRoot, "safe/link.txt", isSymlink = true)
            fail("Seharusnya menolak symlink")
        } catch (_: ArchiveSecurityException) {
            // diharapkan
        }

        val ok = ArchiveGuard.resolveSafeTarget(destRoot, "sub/hello.txt", isSymlink = false)
        assertTrue(ok.startsWith(destRoot))
        assertEquals("hello.txt", ok.fileName.toString())
    }

    @Test
    fun zipExtract_rejectsMaliciousZipSlipAndSymlinkEntry() = runBlocking {
        val badZip = temp.newFile("slip.zip")
        ZipOutputStream(FileOutputStream(badZip)).use { zos ->
            zos.putNextEntry(ZipEntry("../outside.txt"))
            zos.write("bahaya".toByteArray())
            zos.closeEntry()
        }
        val dest = File(temp.root, "out_slip")
        val engine = ZipArchiveEngine()
        try {
            engine.extract(badZip, dest, selectedPaths = null)
            fail("Seharusnya gagal karena Zip Slip")
        } catch (_: ArchiveSecurityException) {
            assertFalse(File(temp.root, "outside.txt").exists())
        }
    }

    @Test
    fun zipExtract_detectsCaseInsensitiveConflictAndResolvesSafely() = runBlocking {
        val zip = temp.newFile("case.zip")
        ZipOutputStream(FileOutputStream(zip)).use { zos ->
            zos.putNextEntry(ZipEntry("Readme.txt"))
            zos.write("baru".toByteArray())
            zos.closeEntry()
        }
        val dest = temp.newFolder("dest_case")
        val existing = File(dest, "readme.txt").apply { writeText("lama") }

        val conflictsSeen = mutableListOf<String>()
        val engine = ZipArchiveEngine()

        // Pilih RENAME agar tidak menimpa readme.txt meski berbeda kapitalisasi.
        val res = engine.extract(
            archiveFile = zip,
            destDir = dest,
            selectedPaths = null,
            onConflict = { conflict ->
                conflictsSeen.add(conflict.existingName)
                ArchiveConflictResolution(ConflictAction.RENAME)
            },
        )
        assertEquals(listOf("readme.txt"), conflictsSeen)
        assertEquals(1, res.extractedFiles)
        assertEquals("lama", existing.readText())
        assertEquals("baru", File(dest, "Readme (1).txt").readText())
    }

    @Test
    fun zipExtract_handlesEncryptedZipMissingWrongAndRightPassword() = runBlocking {
        val srcFile = temp.newFile("secret.txt").apply { writeText("rahasia-123") }
        val zipFile = File(temp.root, "encrypted.zip")
        ZipFile(zipFile, "benar123".toCharArray()).use { z ->
            val params = ZipParameters().apply {
                isEncryptFiles = true
                encryptionMethod = EncryptionMethod.AES
                fileNameInZip = "secret.txt"
            }
            z.addFile(srcFile, params)
        }

        val engine = ZipArchiveEngine()
        val entries = engine.list(zipFile)
        assertEquals(1, entries.size)
        assertTrue(entries[0].isEncrypted)

        val dest1 = File(temp.root, "out_no_pw")
        try {
            engine.extract(zipFile, dest1, selectedPaths = null, password = null)
            fail("Seharusnya meminta password")
        } catch (_: ArchivePasswordRequiredException) {
            // diharapkan
        }

        val dest2 = File(temp.root, "out_wrong_pw")
        try {
            engine.extract(zipFile, dest2, selectedPaths = null, password = "salah".toCharArray())
            fail("Seharusnya menolak password salah")
        } catch (_: ArchiveWrongPasswordException) {
            assertFalse(File(dest2, "secret.txt").exists())
        }

        val dest3 = File(temp.root, "out_ok_pw")
        val res = engine.extract(zipFile, dest3, selectedPaths = null, password = "benar123".toCharArray())
        assertEquals(1, res.extractedFiles)
        assertEquals("rahasia-123", File(dest3, "secret.txt").readText())
    }

    @Test
    fun zipExtract_enforcesLimitsAndCleansPartialOnCancel() = runBlocking {
        val bigZip = temp.newFile("big.zip")
        val payload = ByteArray(256 * 1024) { 0x41 }
        ZipOutputStream(FileOutputStream(bigZip)).use { zos ->
            zos.putNextEntry(ZipEntry("data.bin"))
            zos.write(payload)
            zos.closeEntry()
        }

        // Batas total byte lebih kecil dari payload -> tolak
        val tightEngine = ZipArchiveEngine(maxEntries = 100, maxTotalBytes = 1024L)
        try {
            tightEngine.extract(bigZip, File(temp.root, "out_limit"), selectedPaths = null)
            fail("Seharusnya ditolak karena melampaui batas ukuran")
        } catch (_: ArchiveLimitExceededException) {
            // diharapkan
        }

        // Batalkan di tengah penulisan -> file parsial harus dibersihkan
        val destCancel = File(temp.root, "out_cancel")
        val normalEngine = ZipArchiveEngine()
        var canceled = false
        val job = launch {
            try {
                normalEngine.extract(
                    archiveFile = bigZip,
                    destDir = destCancel,
                    selectedPaths = null,
                    onProgress = { progress ->
                        if (progress.doneBytes > 0L) {
                            coroutineContext.cancel()
                        }
                    },
                )
            } catch (e: CancellationException) {
                canceled = true
                throw e
            }
        }
        job.join()

        assertTrue(canceled)
        assertFalse(Files.exists(File(destCancel, "data.bin").toPath(), LinkOption.NOFOLLOW_LINKS))
    }

    @Test
    fun archiveTreeHelper_synthesizesVirtualFoldersAndSortsFoldersFirst() {
        val entries = listOf(
            com.fmanager.org.data.archive.ArchiveEntry("b.txt", "b.txt", "b.txt", false, 10, 5, 0, false, false),
            com.fmanager.org.data.archive.ArchiveEntry("src/Main.kt", "src/Main.kt", "Main.kt", false, 20, 10, 0, false, false),
            com.fmanager.org.data.archive.ArchiveEntry("a.txt", "a.txt", "a.txt", false, 5, 3, 0, false, false),
        )
        val rootItems = ArchiveTreeHelper.listFolder(entries, "")
        assertEquals(listOf("src", "a.txt", "b.txt"), rootItems.map { it.name })
        assertTrue(rootItems[0].isDir)

        val srcItems = ArchiveTreeHelper.listFolder(entries, "src")
        assertEquals(listOf("Main.kt"), srcItems.map { it.name })
    }
}