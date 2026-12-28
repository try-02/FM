package com.fmanager.org
import com.fmanager.org.data.archive.ArchiveConflictResolution
import com.fmanager.org.data.archive.ArchiveEntry
import com.fmanager.org.data.archive.ArchiveFormat
import com.fmanager.org.data.archive.ArchiveGuard
import com.fmanager.org.data.archive.ArchiveLimitExceededException
import com.fmanager.org.data.archive.ArchiveOutOfMemoryException
import com.fmanager.org.data.archive.ArchivePasswordRequiredException
import com.fmanager.org.data.archive.ArchiveSecurityException
import com.fmanager.org.data.archive.ArchiveTreeHelper
import com.fmanager.org.data.archive.ArchiveWrongPasswordException
import com.fmanager.org.data.archive.ConflictAction
import com.fmanager.org.data.archive.RarArchiveEngine
import com.fmanager.org.data.archive.SevenZArchiveEngine
import com.fmanager.org.data.archive.TarArchiveEngine
import com.fmanager.org.data.archive.ZipArchiveEngine
import com.github.junrar.exception.CrcErrorException
import com.github.junrar.exception.RarException
import com.github.junrar.exception.UnsupportedRarEncryptedException
import com.github.junrar.exception.WrongPasswordException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.EmptyCoroutineContext
class ArchiveEngineTest {
    @get:Rule
    val temp = TemporaryFolder()
    @Test
    fun resolveSafeTarget_blocksZipSlipAndSiblingPrefixAttack() {
        val destRoot = temp.newFolder("dest").toPath().toAbsolutePath().normalize()
        try {
            ArchiveGuard.resolveSafeTarget(destRoot, "../../evil.txt", isSymlink = false)
            fail("Seharusnya menolak Zip Slip ../../")
        } catch (_: ArchiveSecurityException) {
        }
        val sibling = destRoot.parent.resolve("dest_evil")
        assertFalse(sibling.startsWith(destRoot))
        try {
            ArchiveGuard.resolveSafeTarget(destRoot, "..\\evil.txt", isSymlink = false)
            fail("Seharusnya menolak backslash traversal")
        } catch (_: ArchiveSecurityException) {
        }
        try {
            ArchiveGuard.resolveSafeTarget(destRoot, "safe/link.txt", isSymlink = true)
            fail("Seharusnya menolak symlink")
        } catch (_: ArchiveSecurityException) {
        }
        val ok = ArchiveGuard.resolveSafeTarget(destRoot, "sub/hello.txt", isSymlink = false)
        assertTrue(ok.startsWith(destRoot))
        assertEquals("hello.txt", ok.fileName.toString())
    }
    @Test
    fun zipExtract_rejectsMaliciousZipSlipEntry() = runBlocking {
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
        }
        val dest2 = File(temp.root, "out_wrong_pw")
        try {
            engine.extract(zipFile, dest2, selectedPaths = null, password = "salah".toCharArray())
            fail("Seharusnya menolak password salah")
        } catch (e: ArchiveWrongPasswordException) {
            assertFalse(e.mayBeCorrupt)
            assertFalse(File(dest2, "secret.txt").exists())
        }
        val dest3 = File(temp.root, "out_ok_pw")
        val res = engine.extract(zipFile, dest3, selectedPaths = null, password = "benar123".toCharArray())
        assertEquals(1, res.extractedFiles)
        assertEquals("rahasia-123", File(dest3, "secret.txt").readText())
    }
    @Test
    fun zipUpdateEntry_replacesContentAndLeavesNoTempFiles() = runBlocking {
        val dir = temp.newFolder("zip_upd")
        val zipFile = File(dir, "pack.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            zos.putNextEntry(ZipEntry("a/one.txt"))
            zos.write("lama".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("b.txt"))
            zos.write("tetap".toByteArray())
            zos.closeEntry()
        }
        val edited = temp.newFile("one.txt").apply { writeText("baru-edited") }
        val engine = ZipArchiveEngine()
        engine.updateEntry(zipFile, "a/one.txt", edited)
        assertEquals(listOf("pack.zip"), dir.listFiles()?.map { it.name }.orEmpty())
        val out = temp.newFolder("zip_upd_out")
        engine.extract(zipFile, out, selectedPaths = null)
        assertEquals("baru-edited", File(out, "a/one.txt").readText())
        assertEquals("tetap", File(out, "b.txt").readText())
    }
    @Test
    fun zipUpdateEntry_encryptedPreservesEncryptionAndPassword() = runBlocking {
        val src = temp.newFile("cfg.json").apply { writeText("{\"v\":1}") }
        val dir = temp.newFolder("zip_enc_upd")
        val zipFile = File(dir, "sec.zip")
        ZipFile(zipFile, "pw99".toCharArray()).use { z ->
            val params = ZipParameters().apply {
                isEncryptFiles = true
                encryptionMethod = EncryptionMethod.AES
                fileNameInZip = "sub/cfg.json"
            }
            z.addFile(src, params)
        }
        val edited = temp.newFile("cfg_new.json").apply { writeText("{\"v\":2}") }
        val engine = ZipArchiveEngine()
        engine.updateEntry(zipFile, "sub/cfg.json", edited, password = "pw99".toCharArray())
        val entries = engine.list(zipFile)
        assertEquals(1, entries.size)
        assertTrue(entries[0].isEncrypted)
        val out = temp.newFolder("zip_enc_upd_out")
        engine.extract(zipFile, out, selectedPaths = null, password = "pw99".toCharArray())
        assertEquals("{\"v\":2}", File(out, "sub/cfg.json").readText())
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
        val tightEngine = ZipArchiveEngine(maxEntries = 100, maxTotalBytes = 1024L)
        try {
            tightEngine.extract(bigZip, File(temp.root, "out_limit"), selectedPaths = null)
            fail("Seharusnya ditolak karena melampaui batas ukuran")
        } catch (_: ArchiveLimitExceededException) {
        }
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
            ArchiveEntry("b.txt", "b.txt", "b.txt", false, 10, 5, 0, false, false),
            ArchiveEntry("src/Main.kt", "src/Main.kt", "Main.kt", false, 20, 10, 0, false, false),
            ArchiveEntry("a.txt", "a.txt", "a.txt", false, 5, 3, 0, false, false),
        )
        val rootItems = ArchiveTreeHelper.listFolder(entries, "")
        assertEquals(listOf("src", "a.txt", "b.txt"), rootItems.map { it.name })
        assertTrue(rootItems[0].isDir)
        val srcItems = ArchiveTreeHelper.listFolder(entries, "src")
        assertEquals(listOf("Main.kt"), srcItems.map { it.name })
    }
    @Test
    fun sevenZ_extractsMultipleSelectedInSinglePassAndRejectsZipSlipAndSymlink() = runBlocking {
        val archive7z = File(temp.root, "bundle.7z")
        SevenZOutputFile(archive7z).use { out7z ->
            fun addText(name: String, text: String, windowsAttrs: Int? = null) {
                val e = SevenZArchiveEntry().apply {
                    this.name = name
                    if (windowsAttrs != null) {
                        hasWindowsAttributes = true
                        windowsAttributes = windowsAttrs
                    }
                }
                out7z.putArchiveEntry(e)
                out7z.write(text.toByteArray(Charsets.UTF_8))
                out7z.closeArchiveEntry()
            }
            addText("a/one.txt", "satu")
            addText("skip.txt", "lewati")
            addText("a/two.txt", "dua")
            addText("bad_link.txt", "target", windowsAttrs = 0xA000 shl 16)
        }
        val engine = SevenZArchiveEngine()
        val entries = engine.list(archive7z)
        assertEquals(4, entries.size)
        assertTrue(entries.first { it.name == "bad_link.txt" }.isSymlink)
        val dest = File(temp.root, "out_7z")
        val res = engine.extract(archive7z, dest, selectedPaths = setOf("a"))
        assertEquals(2, res.extractedFiles)
        assertEquals("satu", File(dest, "a/one.txt").readText())
        assertEquals("dua", File(dest, "a/two.txt").readText())
        assertFalse(File(dest, "skip.txt").exists())
        try {
            engine.extract(archive7z, File(temp.root, "out_7z_link"), selectedPaths = setOf("bad_link.txt"))
            fail("Seharusnya menolak symlink di dalam 7z")
        } catch (_: ArchiveSecurityException) {
        }
    }
    @Test
    fun sevenZ_encryptedHandlesMissingWrongWithDualMessageAndRightPassword() = runBlocking {
        val enc7z = File(temp.root, "secret.7z")
        SevenZOutputFile(enc7z, "kunci7z".toCharArray()).use { out7z ->
            val e = SevenZArchiveEntry().apply { name = "note.txt" }
            out7z.putArchiveEntry(e)
            out7z.write("rahasia-7z".toByteArray(Charsets.UTF_8))
            out7z.closeArchiveEntry()
        }
        val engine = SevenZArchiveEngine()
        val listed = engine.list(enc7z, password = null)
        assertEquals(1, listed.size)
        assertEquals("note.txt", listed[0].name)
        val destNoPw = File(temp.root, "out_no_pw_7z")
        try {
            engine.extract(enc7z, destNoPw, selectedPaths = null, password = null)
            fail("Seharusnya meminta password saat ekstrak 7z terenkripsi")
        } catch (_: ArchivePasswordRequiredException) {
        }
        val destWrongPw = File(temp.root, "out_wrong_pw_7z")
        try {
            engine.extract(enc7z, destWrongPw, selectedPaths = null, password = "salah".toCharArray())
            fail("Seharusnya melempar ArchiveWrongPasswordException")
        } catch (e: ArchiveWrongPasswordException) {
            assertTrue(e.mayBeCorrupt)
            assertFalse(File(destWrongPw, "note.txt").exists())
        }
        val destOk = File(temp.root, "out_enc_7z")
        val res = engine.extract(enc7z, destOk, selectedPaths = null, password = "kunci7z".toCharArray())
        assertEquals(1, res.extractedFiles)
        assertEquals("rahasia-7z", File(destOk, "note.txt").readText())
    }
    @Test
    fun sevenZ_respectsMemoryLimit() = runBlocking {
        val file7z = File(temp.root, "mem.7z")
        SevenZOutputFile(file7z).use { out7z ->
            val e = SevenZArchiveEntry().apply { name = "big.bin" }
            out7z.putArchiveEntry(e)
            out7z.write(ByteArray(32 * 1024) { 0x55 })
            out7z.closeArchiveEntry()
        }
        val tinyMemEngine = SevenZArchiveEngine(maxMemoryLimitKiBOverride = 1)
        try {
            tinyMemEngine.extract(file7z, File(temp.root, "out_mem"), selectedPaths = null)
            fail("Seharusnya melempar ArchiveOutOfMemoryException")
        } catch (_: ArchiveOutOfMemoryException) {
        }
    }
    @Test
    fun tarGz_and_tarXz_listExtractAndBlockSymlinkAndHardlink() = runBlocking {
        val tarGz = File(temp.root, "pkg.tar.gz")
        TarArchiveOutputStream(GzipCompressorOutputStream(FileOutputStream(tarGz))).use { tos ->
            tos.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            val data = "isi-tar".toByteArray(Charsets.UTF_8)
            val f1 = TarArchiveEntry("dir/file.txt").apply { size = data.size.toLong() }
            tos.putArchiveEntry(f1)
            tos.write(data)
            tos.closeArchiveEntry()
            val link = TarArchiveEntry("dir/sym", TarConstants.LF_SYMLINK).apply { linkName = "/etc/passwd" }
            tos.putArchiveEntry(link)
            tos.closeArchiveEntry()
        }
        val gzEngine = TarArchiveEngine(ArchiveFormat.TAR_GZ)
        val entries = gzEngine.list(tarGz)
        assertEquals(2, entries.size)
        assertTrue(entries.first { it.name == "sym" }.isSymlink)
        val outTarGz = File(temp.root, "out_targz")
        val extracted = gzEngine.extract(tarGz, outTarGz, selectedPaths = setOf("dir/file.txt"))
        assertEquals(1, extracted.extractedFiles)
        assertEquals("isi-tar", File(outTarGz, "dir/file.txt").readText())
        try {
            gzEngine.extract(tarGz, File(temp.root, "out_targz_bad"), selectedPaths = null)
            fail("Seharusnya menolak symlink TAR")
        } catch (_: ArchiveSecurityException) {
        }
        val tarXz = File(temp.root, "pkg.tar.xz")
        TarArchiveOutputStream(XZCompressorOutputStream(FileOutputStream(tarXz))).use { tos ->
            val hl = TarArchiveEntry("hard", TarConstants.LF_LINK).apply { linkName = "other" }
            tos.putArchiveEntry(hl)
            tos.closeArchiveEntry()
        }
        val xzEngine = TarArchiveEngine(ArchiveFormat.TAR_XZ)
        try {
            xzEngine.extract(tarXz, File(temp.root, "out_tarxz"), selectedPaths = null)
            fail("Seharusnya menolak hardlink TAR")
        } catch (_: ArchiveSecurityException) {
        }
    }
    @Test
    fun tarGz_updateEntry_replacesAtomicallyAndPreservesSiblings() = runBlocking {
        val dir = temp.newFolder("targz_upd")
        val tarGz = File(dir, "bundle.tar.gz")
        TarArchiveOutputStream(GzipCompressorOutputStream(FileOutputStream(tarGz))).use { tos ->
            tos.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            val a = "lama".toByteArray()
            tos.putArchiveEntry(TarArchiveEntry("dir/a.txt").apply { size = a.size.toLong() })
            tos.write(a)
            tos.closeArchiveEntry()
            val b = "utuh".toByteArray()
            tos.putArchiveEntry(TarArchiveEntry("dir/b.txt").apply { size = b.size.toLong() })
            tos.write(b)
            tos.closeArchiveEntry()
        }
        val edited = temp.newFile("a_new.txt").apply { writeText("sudah-diperbarui") }
        val engine = TarArchiveEngine(ArchiveFormat.TAR_GZ)
        engine.updateEntry(tarGz, "dir/a.txt", edited)
        assertEquals(listOf("bundle.tar.gz"), dir.listFiles()?.map { it.name }.orEmpty())
        val out = temp.newFolder("targz_upd_out")
        engine.extract(tarGz, out, selectedPaths = null)
        assertEquals("sudah-diperbarui", File(out, "dir/a.txt").readText())
        assertEquals("utuh", File(out, "dir/b.txt").readText())
    }
    @Test
    fun tarXz_updateEntry_replacesAtomicallyWithBoundedEncoderMemory() = runBlocking {
        val dir = temp.newFolder("tarxz_upd")
        val tarXz = File(dir, "bundle.tar.xz")
        TarArchiveOutputStream(XZCompressorOutputStream(FileOutputStream(tarXz))).use { tos ->
            tos.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            val a = "awal".toByteArray()
            tos.putArchiveEntry(TarArchiveEntry("dir/a.txt").apply { size = a.size.toLong() })
            tos.write(a)
            tos.closeArchiveEntry()
            val b = "tetap".toByteArray()
            tos.putArchiveEntry(TarArchiveEntry("dir/b.txt").apply { size = b.size.toLong() })
            tos.write(b)
            tos.closeArchiveEntry()
        }
        val edited = temp.newFile("axz_new.txt").apply { writeText("xz-diperbarui") }
        val engine = TarArchiveEngine(ArchiveFormat.TAR_XZ, maxMemoryLimitKiBOverride = 16 * 1024)
        engine.updateEntry(tarXz, "dir/a.txt", edited)
        assertEquals(listOf("bundle.tar.xz"), dir.listFiles()?.map { it.name }.orEmpty())
        val out = temp.newFolder("tarxz_upd_out")
        engine.extract(tarXz, out, selectedPaths = null)
        assertEquals("xz-diperbarui", File(out, "dir/a.txt").readText())
        assertEquals("tetap", File(out, "dir/b.txt").readText())
    }
    @Test
    fun tar_detectsCaseInsensitiveConflictAndResolvesSafely() = runBlocking {
        val tarFile = File(temp.root, "case.tar")
        TarArchiveOutputStream(FileOutputStream(tarFile)).use { tos ->
            val b1 = "satu".toByteArray()
            tos.putArchiveEntry(TarArchiveEntry("Notes.txt").apply { size = b1.size.toLong() })
            tos.write(b1)
            tos.closeArchiveEntry()
        }
        val dest = temp.newFolder("tar_case_dest")
        val existing = File(dest, "notes.txt").apply { writeText("lama") }
        val res = TarArchiveEngine(ArchiveFormat.TAR).extract(
            archiveFile = tarFile,
            destDir = dest,
            selectedPaths = null,
            onConflict = { ArchiveConflictResolution(ConflictAction.RENAME) },
        )
        assertEquals(1, res.extractedFiles)
        assertEquals("lama", existing.readText())
        assertEquals("satu", File(dest, "Notes (1).txt").readText())
    }
    @Test
    fun singleXz_extractsCleanlyRespectsMemoryLimitAndCleansPartialOnCancel() = runBlocking {
        val xzFile = File(temp.root, "log.txt.xz")
        val payload = ByteArray(200 * 1024) { ('A'.code + (it % 26)).toByte() }
        XZCompressorOutputStream(FileOutputStream(xzFile)).use { xos ->
            xos.write(payload)
        }
        val engine = TarArchiveEngine(ArchiveFormat.XZ)
        val list = engine.list(xzFile)
        assertEquals(1, list.size)
        assertEquals("log.txt", list[0].name)
        val outOk = File(temp.root, "out_xz")
        val res = engine.extract(xzFile, outOk, selectedPaths = null)
        assertEquals(1, res.extractedFiles)
        assertEquals(payload.size.toLong(), File(outOk, "log.txt").length())
        val tinyEngine = TarArchiveEngine(ArchiveFormat.XZ, maxMemoryLimitKiBOverride = 1)
        try {
            tinyEngine.extract(xzFile, File(temp.root, "out_xz_mem"), selectedPaths = null)
            fail("Seharusnya melempar ArchiveOutOfMemoryException pada XZ")
        } catch (_: ArchiveOutOfMemoryException) {
        }
        val outCancel = File(temp.root, "out_xz_cancel")
        var canceled = false
        val job = launch {
            try {
                engine.extract(
                    archiveFile = xzFile,
                    destDir = outCancel,
                    selectedPaths = null,
                    onProgress = { p ->
                        if (p.doneBytes > 0L) coroutineContext.cancel()
                    },
                )
            } catch (e: CancellationException) {
                canceled = true
                throw e
            }
        }
        job.join()
        assertTrue(canceled)
        assertFalse(Files.exists(File(outCancel, "log.txt").toPath(), LinkOption.NOFOLLOW_LINKS))
    }
    @Test
    fun rar_listExtractMultipleEntriesAndResolvesCaseConflict() = runBlocking {
        val rarFile = temp.newFile("sample.rar")
        rarFile.writeBytes(
            buildStoredRar3(
                listOf(
                    "dir/hello.txt" to "halo-rar".toByteArray(Charsets.UTF_8),
                    "Readme.txt" to "isi-rar".toByteArray(Charsets.UTF_8),
                ),
            ),
        )
        val engine = RarArchiveEngine()
        val entries = engine.list(rarFile)
        assertEquals(2, entries.size)
        assertEquals(listOf("dir/hello.txt", "Readme.txt"), entries.map { it.normalizedPath })
        val dest = temp.newFolder("rar_dest")
        val existing = File(dest, "readme.txt").apply { writeText("lama") }
        val res = engine.extract(
            archiveFile = rarFile,
            destDir = dest,
            selectedPaths = null,
            onConflict = { ArchiveConflictResolution(ConflictAction.RENAME) },
        )
        assertEquals(2, res.extractedFiles)
        assertEquals("halo-rar", File(dest, "dir/hello.txt").readText())
        assertEquals("lama", existing.readText())
        assertEquals("isi-rar", File(dest, "Readme (1).txt").readText())
    }
    @Test
    fun rar_blocksZipSlipAndBackslashTraversal() = runBlocking {
        val badRar = temp.newFile("slip.rar")
        badRar.writeBytes(
            buildStoredRar3(
                listOf("..\\outside.txt" to "bahaya".toByteArray(Charsets.UTF_8)),
            ),
        )
        val engine = RarArchiveEngine()
        val dest = File(temp.root, "out_rar_slip")
        try {
            engine.extract(badRar, dest, selectedPaths = null)
            fail("Seharusnya menolak traversal backslash di dalam RAR")
        } catch (_: ArchiveSecurityException) {
            assertFalse(File(temp.root, "outside.txt").exists())
        }
    }
    @Test
    fun rar_cleansPartialOnCancelAndEnforcesLimit() = runBlocking {
        val bigRar = temp.newFile("big.rar")
        val payload = ByteArray(128 * 1024) { 0x42 }
        bigRar.writeBytes(buildStoredRar3(listOf("large.bin" to payload)))
        val tightEngine = RarArchiveEngine(maxTotalBytes = 1024L)
        try {
            tightEngine.extract(bigRar, File(temp.root, "out_rar_limit"), selectedPaths = null)
            fail("Seharusnya menolak RAR yang melewati batas byte")
        } catch (_: ArchiveLimitExceededException) {
        }
        val cancelDest = File(temp.root, "out_rar_cancel")
        val engine = RarArchiveEngine()
        var canceled = false
        val job = launch {
            try {
                engine.extract(
                    archiveFile = bigRar,
                    destDir = cancelDest,
                    selectedPaths = null,
                    onProgress = { p ->
                        if (p.doneBytes > 0L) coroutineContext.cancel()
                    },
                )
            } catch (e: CancellationException) {
                canceled = true
                throw e
            }
        }
        job.join()
        assertTrue(canceled)
        assertFalse(Files.exists(File(cancelDest, "large.bin").toPath(), LinkOption.NOFOLLOW_LINKS))
    }
    @Test
    fun rar_mapsPasswordAndOutOfMemoryExceptionsCorrectly() {
        val engine = RarArchiveEngine()
        val ctx = EmptyCoroutineContext
        assertTrue(
            engine.mapRarThrowable(UnsupportedRarEncryptedException(), hadPassword = false, ctx = ctx)
                is ArchivePasswordRequiredException,
        )
        assertTrue(
            engine.mapRarThrowable(WrongPasswordException(), hadPassword = true, ctx = ctx)
                is ArchiveWrongPasswordException,
        )
        assertTrue(
            engine.mapRarThrowable(RarException(CrcErrorException()), hadPassword = true, ctx = ctx)
                is ArchiveWrongPasswordException,
        )
        assertTrue(
            engine.mapRarThrowable(RarException(OutOfMemoryError("heap")), hadPassword = false, ctx = ctx)
                is ArchiveOutOfMemoryException,
        )
    }
    private fun buildStoredRar3(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00))
        val main = ByteArray(13)
        main[2] = 0x73
        writeShortLE(main, 3, 0x0000)
        writeShortLE(main, 5, 13)
        val mainCrc = crc32(main, 2, main.size - 2) and 0xFFFF
        writeShortLE(main, 0, mainCrc)
        out.write(main)
        for ((name, data) in entries) {
            val nameBytes = name.toByteArray(Charsets.US_ASCII)
            val headSize = 32 + nameBytes.size
            val hdr = ByteArray(headSize)
            hdr[2] = 0x74
            writeShortLE(hdr, 3, 0x8000)
            writeShortLE(hdr, 5, headSize)
            writeIntLE(hdr, 7, data.size)
            writeIntLE(hdr, 11, data.size)
            hdr[15] = 0x02
            writeIntLE(hdr, 16, crc32(data, 0, data.size))
            writeIntLE(hdr, 20, 0)
            hdr[24] = 29
            hdr[25] = 0x30
            writeShortLE(hdr, 26, nameBytes.size)
            writeIntLE(hdr, 28, 0x20)
            System.arraycopy(nameBytes, 0, hdr, 32, nameBytes.size)
            val hdrCrc = crc32(hdr, 2, headSize - 2) and 0xFFFF
            writeShortLE(hdr, 0, hdrCrc)
            out.write(hdr)
            out.write(data)
        }
        val end = ByteArray(7)
        end[2] = 0x7B
        writeShortLE(end, 3, 0x4000)
        writeShortLE(end, 5, 7)
        val endCrc = crc32(end, 2, end.size - 2) and 0xFFFF
        writeShortLE(end, 0, endCrc)
        out.write(end)
        return out.toByteArray()
    }
    private fun crc32(bytes: ByteArray, offset: Int, length: Int): Int {
        val c = CRC32()
        c.update(bytes, offset, length)
        return c.value.toInt()
    }
    private fun writeShortLE(buf: ByteArray, pos: Int, value: Int) {
        buf[pos] = (value and 0xFF).toByte()
        buf[pos + 1] = ((value ushr 8) and 0xFF).toByte()
    }
    private fun writeIntLE(buf: ByteArray, pos: Int, value: Int) {
        buf[pos] = (value and 0xFF).toByte()
        buf[pos + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[pos + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[pos + 3] = ((value ushr 24) and 0xFF).toByte()
    }
}