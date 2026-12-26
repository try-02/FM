package com.fmanager.org.data

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Operasi file tingkat rendah. Fungsi suspend mengikuti pembatalan coroutine
 * (dicek di setiap blok 64 KB), dan berkas parsial dihapus jika operasi dibatalkan.
 * Pemanggil wajib menjalankannya di Dispatchers.IO.
 */
object FileOps {
    private const val BUFFER_SIZE = 64 * 1024

    /** Nama unik di folder tujuan: "foto.jpg" menjadi "foto (1).jpg", dan seterusnya. */
    fun uniqueTarget(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val base = name.substring(0, dot)
        val ext = name.substring(dot)
        var i = 1
        while (true) {
            candidate = File(dir, "$base ($i)$ext")
            if (!candidate.exists()) return candidate
            i++
        }
    }

    /** Total byte yang akan diproses (untuk progres). */
    fun sizeOf(file: File): Long =
        if (file.isDirectory) file.listFiles()?.sumOf { sizeOf(it) } ?: 0L else file.length()

    /** Salin file atau folder (rekursif). [onBytes] dipanggil setiap blok selesai ditulis. */
    suspend fun copyTree(src: File, dst: File, onBytes: (Long) -> Unit) {
        currentCoroutineContext().ensureActive()
        if (src.isDirectory) {
            dst.mkdirs()
            src.listFiles()?.forEach { copyTree(it, File(dst, it.name), onBytes) }
        } else {
            copyFile(src, dst, onBytes)
        }
        dst.setLastModified(src.lastModified())
    }

    private suspend fun copyFile(src: File, dst: File, onBytes: (Long) -> Unit) {
        dst.parentFile?.mkdirs()
        val buf = ByteArray(BUFFER_SIZE)
        try {
            FileInputStream(src).use { input ->
                FileOutputStream(dst).use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        onBytes(n.toLong())
                    }
                }
            }
        } catch (t: Throwable) {
            dst.delete() // jangan tinggalkan berkas setengah jadi
            throw t
        }
    }

    /** Pindah: rename jika satu volume, jika tidak salin lalu hapus sumber. */
    suspend fun move(src: File, dst: File, onBytes: (Long) -> Unit) {
        if (src.renameTo(dst)) {
            onBytes(sizeOf(dst))
            return
        }
        copyTree(src, dst, onBytes)
        src.deleteRecursively()
    }
}
