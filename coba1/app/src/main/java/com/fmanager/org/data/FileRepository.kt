package com.fmanager.org.data

import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Satu entri di daftar file. Ukuran dan tanggal diambil saat listing agar UI tidak membaca ulang disk. */
data class FileItem(
    val file: File,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
) {
    val name: String get() = file.name
    val path: String get() = file.absolutePath
}

object FileRepository {
    /** Akar penyimpanan internal. Tidak menyimpan Context sehingga tidak ada risiko memory leak. */
    val storageRoot: File
        get() = Environment.getExternalStorageDirectory()

    /** Folder sampah tersembunyi di akar penyimpanan. */
    val trashDir: File
        get() = File(storageRoot, ".fmanager_trash")

    /**
     * Membaca isi folder di thread IO.
     * Folder dulu, lalu urut nama tanpa membedakan huruf besar kecil.
     */
    suspend fun list(dir: File, showHidden: Boolean): List<FileItem> = withContext(Dispatchers.IO) {
        val children = dir.listFiles() ?: throw IOException("Cannot read ${dir.path}")
        children.asSequence()
            .filter { showHidden || !it.name.startsWith(".") }
            .map { f ->
                FileItem(
                    file = f,
                    isDir = f.isDirectory,
                    size = if (f.isFile) f.length() else 0L,
                    modified = f.lastModified(),
                )
            }
            .sortedWith(compareBy<FileItem>({ !it.isDir }, { it.name.lowercase() }))
            .toList()
    }
}
