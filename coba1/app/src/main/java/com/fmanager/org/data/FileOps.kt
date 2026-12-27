package com.fmanager.org.data

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime

/**
 * Operasi file tingkat rendah berbasis java.nio.file agar tidak mengikuti symlink.
 * Fungsi suspend mengikuti pembatalan coroutine, membersihkan berkas/folder parsial
 * jika gagal atau dibatalkan, dan melaporkan kegagalan hapus secara eksplisit.
 * Pemanggil wajib menjalankannya di Dispatchers.IO.
 */
object FileOps {
    private const val BUFFER_SIZE = 64 * 1024

    /** Nama unik di folder tujuan: "foto.jpg" menjadi "foto (1).jpg", dan seterusnya. */
    fun uniqueTarget(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!Files.exists(candidate.toPath(), LinkOption.NOFOLLOW_LINKS)) return candidate
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val base = name.substring(0, dot)
        val ext = name.substring(dot)
        var i = 1
        while (true) {
            candidate = File(dir, "$base ($i)$ext")
            if (!Files.exists(candidate.toPath(), LinkOption.NOFOLLOW_LINKS)) return candidate
            i++
        }
    }

    /**
     * Total byte untuk estimasi progres tanpa mengikuti symlink.
     * Entri yang gagal dibaca dilewati agar estimasi tetap berjalan.
     */
    suspend fun sizeOf(file: File): Long {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val root = file.toPath()
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return 0L
        var total = 0L
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                ctx.ensureActive()
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(entry: Path, attrs: BasicFileAttributes): FileVisitResult {
                ctx.ensureActive()
                if (!attrs.isSymbolicLink && attrs.isRegularFile) {
                    total += attrs.size()
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(entry: Path, exc: IOException): FileVisitResult {
                return FileVisitResult.CONTINUE
            }
        })
        return total
    }

    /**
     * Salin file atau folder tanpa mengikuti symlink.
     * [onBytes] dipanggil setiap blok selesai ditulis.
     * Jika gagal atau dibatalkan, seluruh berkas/folder baru yang dibuat akan dibersihkan.
     */
    suspend fun copyTree(src: File, dst: File, onBytes: (Long) -> Unit) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val srcPath = src.toPath()
        val dstPath = dst.toPath()
        val srcNorm = srcPath.toAbsolutePath().normalize()
        val dstNorm = dstPath.toAbsolutePath().normalize()
        if (dstNorm == srcNorm || dstNorm.startsWith(srcNorm)) {
            throw IOException("Cannot copy a file or folder into itself: $src")
        }
        if (Files.exists(dstPath, LinkOption.NOFOLLOW_LINKS)) {
            throw FileAlreadyExistsException(dstPath.toString())
        }

        val attrs = Files.readAttributes(srcPath, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        if (attrs.isSymbolicLink) {
            throw IOException("Symbolic link is not supported: $src")
        }

        dstPath.parent?.let { parent ->
            if (!Files.isDirectory(parent)) {
                Files.createDirectories(parent)
            }
        }

        val buf = ByteArray(BUFFER_SIZE)
        if (attrs.isRegularFile) {
            copyFile(srcPath, dstPath, buf, ctx, onBytes)
            setLastModifiedBestEffort(dstPath, attrs.lastModifiedTime())
            return
        }
        if (!attrs.isDirectory) {
            throw IOException("Unsupported file type: $src")
        }

        var rootCreated = false
        try {
            Files.walkFileTree(srcPath, object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, dirAttrs: BasicFileAttributes): FileVisitResult {
                    ctx.ensureActive()
                    val target = if (dir == srcPath) dstPath else dstPath.resolve(srcPath.relativize(dir))
                    Files.createDirectory(target)
                    if (dir == srcPath) rootCreated = true
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(entry: Path, fileAttrs: BasicFileAttributes): FileVisitResult {
                    ctx.ensureActive()
                    if (fileAttrs.isSymbolicLink) {
                        throw IOException("Symbolic link is not supported: $entry")
                    }
                    if (!fileAttrs.isRegularFile) {
                        throw IOException("Unsupported file type: $entry")
                    }
                    val target = dstPath.resolve(srcPath.relativize(entry))
                    copyFile(entry, target, buf, ctx, onBytes)
                    setLastModifiedBestEffort(target, fileAttrs.lastModifiedTime())
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(entry: Path, exc: IOException): FileVisitResult {
                    throw exc
                }

                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    if (exc != null) throw exc
                    val target = if (dir == srcPath) dstPath else dstPath.resolve(srcPath.relativize(dir))
                    try {
                        setLastModifiedBestEffort(target, Files.getLastModifiedTime(dir, LinkOption.NOFOLLOW_LINKS))
                    } catch (_: IOException) {
                        // Abaikan jika gagal membaca timestamp folder sumber.
                    }
                    return FileVisitResult.CONTINUE
                }
            })
        } catch (t: Throwable) {
            if (rootCreated) {
                deleteQuietlySuppressing(dstPath, t)
            }
            throw t
        }
    }

    private fun copyFile(
        src: Path,
        dst: Path,
        buf: ByteArray,
        ctx: CoroutineContext,
        onBytes: (Long) -> Unit,
    ) {
        var created = false
        try {
            Files.newInputStream(src, LinkOption.NOFOLLOW_LINKS).use { input ->
                Files.newOutputStream(dst, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { out ->
                    created = true
                    while (true) {
                        ctx.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        onBytes(n.toLong())
                    }
                }
            }
        } catch (t: Throwable) {
            if (created) {
                try {
                    Files.deleteIfExists(dst)
                } catch (cleanup: IOException) {
                    t.addSuppressed(cleanup)
                }
            }
            throw t
        }
    }

    /**
     * Menghapus file, symlink, atau folder beserta isinya tanpa mengikuti symlink.
     * Jika target adalah symlink, hanya tautannya yang dihapus (target asli tetap aman).
     * Melempar [IOException] jika ada entri yang gagal dihapus.
     */
    suspend fun deleteTree(file: File, onBytes: (Long) -> Unit = {}) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val root = file.toPath()
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            throw NoSuchFileException(root.toString())
        }
        Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                ctx.ensureActive()
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(entry: Path, attrs: BasicFileAttributes): FileVisitResult {
                ctx.ensureActive()
                Files.delete(entry)
                if (!attrs.isSymbolicLink && attrs.isRegularFile) {
                    onBytes(attrs.size())
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(entry: Path, exc: IOException): FileVisitResult {
                throw exc
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (exc != null) throw exc
                ctx.ensureActive()
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    /** Pindah: rename jika satu volume, jika tidak salin lalu hapus sumber. */
    suspend fun move(src: File, dst: File, onBytes: (Long) -> Unit) {
        currentCoroutineContext().ensureActive()
        val dstPath = dst.toPath()
        if (Files.exists(dstPath, LinkOption.NOFOLLOW_LINKS)) {
            throw FileAlreadyExistsException(dstPath.toString())
        }
        if (src.renameTo(dst)) {
            onBytes(sizeOf(dst))
            return
        }
        copyTree(src, dst, onBytes)
        // Salinan tujuan sudah utuh. Jika hapus sumber gagal, lempar error tanpa menghapus tujuan.
        deleteTree(src)
    }

    private fun setLastModifiedBestEffort(dst: Path, time: FileTime) {
        try {
            Files.setLastModifiedTime(dst, time)
        } catch (_: IOException) {
            // Beberapa filesystem Android (FUSE/FAT32) menolak perubahan timestamp.
        } catch (_: UnsupportedOperationException) {
            // Abaikan jika atribut waktu tidak didukung.
        }
    }

    /** Rollback non-suspend agar pembersihan tetap jalan walau coroutine sudah dibatalkan. */
    private fun deleteQuietlySuppressing(root: Path, primary: Throwable) {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return
        try {
            Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
                override fun visitFile(entry: Path, attrs: BasicFileAttributes): FileVisitResult {
                    try {
                        Files.deleteIfExists(entry)
                    } catch (e: IOException) {
                        primary.addSuppressed(e)
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(entry: Path, exc: IOException): FileVisitResult {
                    primary.addSuppressed(exc)
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    if (exc != null) primary.addSuppressed(exc)
                    try {
                        Files.deleteIfExists(dir)
                    } catch (e: IOException) {
                        primary.addSuppressed(e)
                    }
                    return FileVisitResult.CONTINUE
                }
            })
        } catch (e: IOException) {
            primary.addSuppressed(e)
        }
    }
}