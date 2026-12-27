package com.fmanager.org.data

import android.os.Environment
import com.fmanager.org.util.formatDate
import com.fmanager.org.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale

/**
 * Satu entri di daftar file. Hanya menyimpan tipe primitif/String agar stabil bagi Compose.
 * Ukuran dan tanggal diformat sekali di Dispatchers.IO agar UI tidak bekerja ulang saat scroll.
 */
data class FileItem(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
    val sizeText: String,
    val dateText: String,
) {
    val file: File get() = File(path)
}

private class SortEntry(val item: FileItem, val sortKey: String)

object FileRepository {
    /** Akar penyimpanan internal. Tidak menyimpan Context sehingga tidak ada risiko memory leak. */
    val storageRoot: File
        get() = Environment.getExternalStorageDirectory()

    /** Folder sampah tersembunyi di akar penyimpanan. */
    val trashDir: File
        get() = File(storageRoot, ".fmanager_trash")

    /**
     * Membaca isi folder di thread IO memakai NIO agar metadata tiap file diambil sekali jalan.
     * Mendukung pembatalan coroutine di dalam loop pembacaan.
     * Folder dulu, lalu urut nama tanpa membedakan huruf besar kecil (Locale.ROOT).
     */
    suspend fun list(
        dir: File,
        showHidden: Boolean,
        locale: Locale = Locale.getDefault(),
    ): List<FileItem> = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val dirPath = dir.toPath()
        val trashPath = trashDir.toPath().toAbsolutePath().normalize()
        // Folder sampah belum ada sebelum penghapusan pertama: tampilkan kosong, bukan error baca.
        if (dirPath.toAbsolutePath().normalize() == trashPath &&
            !Files.exists(dirPath, LinkOption.NOFOLLOW_LINKS)
        ) {
            return@withContext emptyList()
        }
        val entries = ArrayList<SortEntry>()
        try {
            Files.newDirectoryStream(dirPath).use { stream ->
                for (entry in stream) {
                    ctx.ensureActive()
                    val name = entry.fileName?.toString() ?: continue
                    if (!showHidden && name.startsWith(".")) continue
                    val rawAttrs = try {
                        Files.readAttributes(
                            entry,
                            BasicFileAttributes::class.java,
                            LinkOption.NOFOLLOW_LINKS,
                        )
                    } catch (_: IOException) {
                        continue
                    }
                    // Symlink jarang ditemui: ikuti target hanya untuk entri symlink agar folder tautan tetap terbaca.
                    val attrs = if (rawAttrs.isSymbolicLink) {
                        try {
                            Files.readAttributes(entry, BasicFileAttributes::class.java)
                        } catch (_: IOException) {
                            rawAttrs
                        }
                    } else {
                        rawAttrs
                    }
                    val isDir = attrs.isDirectory
                    val size = if (!isDir && attrs.isRegularFile) attrs.size() else 0L
                    val modified = attrs.lastModifiedTime().toMillis()
                    val item = FileItem(
                        name = name,
                        path = entry.toString(),
                        isDir = isDir,
                        size = size,
                        modified = modified,
                        sizeText = if (isDir) "" else formatSize(size, locale),
                        dateText = formatDate(modified, locale),
                    )
                    entries.add(SortEntry(item, name.lowercase(Locale.ROOT)))
                }
            }
        } catch (e: DirectoryIteratorException) {
            throw e.cause ?: IOException("Cannot read ${dir.path}", e)
        }
        ctx.ensureActive()
        entries.sortWith(compareBy<SortEntry>({ !it.item.isDir }, { it.sortKey }))
        entries.map { it.item }
    }
}