package com.fmanager.org

import com.fmanager.org.data.FileOps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException

class FileOpsTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun uniqueTarget_returnsOriginalWhenAbsent() {
        val dir = temp.newFolder("dir")
        assertEquals(File(dir, "foto.jpg"), FileOps.uniqueTarget(dir, "foto.jpg"))
    }

    @Test
    fun uniqueTarget_appendsCounterPreservingExtension() {
        val dir = temp.newFolder("dir")
        File(dir, "foto.jpg").createNewFile()
        File(dir, "foto (1).jpg").createNewFile()
        assertEquals(File(dir, "foto (2).jpg"), FileOps.uniqueTarget(dir, "foto.jpg"))
    }

    @Test
    fun uniqueTarget_detectsBrokenSymlink() {
        val dir = temp.newFolder("dir")
        val missingTarget = File(temp.root, "missing.txt").toPath()
        Files.createSymbolicLink(File(dir, "note.txt").toPath(), missingTarget)
        assertEquals(File(dir, "note (1).txt"), FileOps.uniqueTarget(dir, "note.txt"))
    }

    @Test
    fun sizeOf_sumsNestedFilesWithoutFollowingSymlinkLoop() = runBlocking {
        val dir = temp.newFolder("tree")
        File(dir, "a.bin").writeBytes(ByteArray(100))
        val sub = File(dir, "sub").apply { mkdir() }
        File(sub, "b.bin").writeBytes(ByteArray(50))
        // Symlink menunjuk kembali ke induk (loop).
        Files.createSymbolicLink(File(sub, "loop").toPath(), dir.toPath())

        assertEquals(150L, FileOps.sizeOf(dir))
    }

    @Test
    fun copyTree_copiesNestedTreeAndReportsBytes() = runBlocking {
        val src = temp.newFolder("src")
        val dataA = ByteArray(1024) { it.toByte() }
        val dataB = ByteArray(2048) { (it * 3).toByte() }
        File(src, "a.bin").writeBytes(dataA)
        File(src, "sub").apply { mkdir() }.let { File(it, "b.bin").writeBytes(dataB) }
        val dst = File(temp.root, "dst")

        var reported = 0L
        FileOps.copyTree(src, dst) { reported += it }

        assertEquals(3072L, reported)
        assertArrayEquals(dataA, File(dst, "a.bin").readBytes())
        assertArrayEquals(dataB, File(dst, "sub/b.bin").readBytes())
    }

    @Test
    fun copyTree_rejectsSelfCopy() = runBlocking {
        val src = temp.newFolder("src")
        File(src, "a.txt").writeText("hi")
        val insideDst = File(src, "nested")
        try {
            FileOps.copyTree(src, insideDst) {}
            fail("Seharusnya melempar IOException untuk self-copy")
        } catch (_: IOException) {
            assertFalse(insideDst.exists())
        }
    }

    @Test
    fun copyTree_rejectsSymlinkAndLeavesNoTarget() = runBlocking {
        val outside = temp.newFile("outside.txt").apply { writeText("secret") }
        val link = File(temp.root, "link.txt")
        Files.createSymbolicLink(link.toPath(), outside.toPath())
        val dst = File(temp.root, "copied.txt")

        try {
            FileOps.copyTree(link, dst) {}
            fail("Seharusnya melempar IOException untuk symlink")
        } catch (_: IOException) {
            assertFalse(Files.exists(dst.toPath(), LinkOption.NOFOLLOW_LINKS))
        }
    }

    @Test
    fun copyTree_cleansPartialDirectoryWhenCanceled() = runBlocking {
        val src = temp.newFolder("src")
        File(src, "a.bin").writeBytes(ByteArray(128 * 1024) { 1 })
        File(src, "b.bin").writeBytes(ByteArray(128 * 1024) { 2 })
        val dst = File(temp.root, "dst")

        var canceled = false
        val job = launch {
            try {
                FileOps.copyTree(src, dst) { _ ->
                    coroutineContext.cancel()
                }
            } catch (e: CancellationException) {
                canceled = true
                throw e
            }
        }
        job.join()

        assertTrue("Operasi seharusnya dibatalkan", canceled)
        assertFalse(Files.exists(dst.toPath(), LinkOption.NOFOLLOW_LINKS))
    }

    @Test
    fun deleteTree_removesFolderAndKeepsSymlinkTargetIntact() = runBlocking {
        val outsideDir = temp.newFolder("outside")
        val secret = File(outsideDir, "secret.txt").apply { writeText("aman") }
        val targetDir = temp.newFolder("target")
        File(targetDir, "temp.txt").writeText("hapus")
        Files.createSymbolicLink(File(targetDir, "link_out").toPath(), outsideDir.toPath())

        FileOps.deleteTree(targetDir)

        assertFalse(Files.exists(targetDir.toPath(), LinkOption.NOFOLLOW_LINKS))
        assertTrue(secret.exists())
        assertEquals("aman", secret.readText())
    }

    @Test
    fun deleteTree_throwsWhenTargetMissing() = runBlocking {
        val missing = File(temp.root, "does-not-exist")
        try {
            FileOps.deleteTree(missing)
            fail("Seharusnya melempar NoSuchFileException")
        } catch (_: NoSuchFileException) {
            // diharapkan
        }
    }

    @Test
    fun move_renamesAndRefusesOverwrite() = runBlocking {
        val src = temp.newFile("a.txt").apply { writeText("data") }
        val dst = File(temp.root, "b.txt")
        FileOps.move(src, dst) {}

        assertFalse(src.exists())
        assertEquals("data", dst.readText())

        val other = temp.newFile("c.txt").apply { writeText("baru") }
        try {
            FileOps.move(other, dst) {}
            fail("Seharusnya melempar FileAlreadyExistsException")
        } catch (_: FileAlreadyExistsException) {
            assertEquals("data", dst.readText())
            assertEquals("baru", other.readText())
        }
    }
}