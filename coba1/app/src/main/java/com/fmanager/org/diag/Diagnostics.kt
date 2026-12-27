package com.fmanager.org.diag

import android.content.Context
import android.os.Build
import android.os.StrictMode
import android.os.strictmode.DiskReadViolation
import com.fmanager.org.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Alat diagnostik tanpa komputer:
 * - Penangkap crash aktif di debug & release (menyimpan crash.log terbatas 64 KB).
 * - StrictMode hanya aktif di build debug (menyimpan strictmode.log terbatas 128 KB di thread latar).
 */
object Diagnostics {
    private const val DIAG_DIR = "diag"
    private const val CRASH_FILE = "crash.log"
    private const val STRICT_FILE = "strictmode.log"
    private const val MAX_CRASH_BYTES = 64 * 1024
    private const val MAX_STRICT_BYTES = 128 * 1024

    // Noise DiskReadViolation bawaan ROM MIUI/HyperOS & MediaTek yang terbukti dari log perangkat.
    // Hanya disaring bila tidak ada frame com.fmanager.org. di stack trace.
    private val VENDOR_DISK_READ_PREFIXES = arrayOf(
        "com.mediatek.boostfwk.",
        "com.mediatek.scnmodule.",
        "miui.util.font.",
        "android.app.TaskSnapshotHelperImpl",
    )

    private val strictLock = Any()
    private val strictExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val appContext = context.applicationContext
        installCrashCatcher(appContext)
        if (BuildConfig.DEBUG) {
            installStrictMode(appContext)
        }
    }

    suspend fun readCrashLog(context: Context): String? = withContext(Dispatchers.IO) {
        readFileOrNull(diagFile(context.applicationContext, CRASH_FILE))
    }

    suspend fun clearCrashLog(context: Context) = withContext(Dispatchers.IO) {
        deleteFileQuietly(diagFile(context.applicationContext, CRASH_FILE))
    }

    suspend fun readStrictModeLog(context: Context): String? = withContext(Dispatchers.IO) {
        synchronized(strictLock) {
            readFileOrNull(diagFile(context.applicationContext, STRICT_FILE))
        }
    }

    suspend fun clearStrictModeLog(context: Context) = withContext(Dispatchers.IO) {
        synchronized(strictLock) {
            deleteFileQuietly(diagFile(context.applicationContext, STRICT_FILE))
        }
    }

    private fun installCrashCatcher(appContext: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                writeCrashLog(appContext, thread, throwable)
            } catch (_: Throwable) {
                // Jangan pernah memicu crash kedua di dalam handler crash.
            } finally {
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    private fun installStrictMode(appContext: Context) {
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectDiskReads()
                .detectDiskWrites()
                .detectNetwork()
                .detectCustomSlowCalls()
                .penaltyListener(strictExecutor) { violation ->
                    appendStrictViolation(appContext, "THREAD", violation)
                }
                .build(),
        )
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy.Builder()
                .detectLeakedClosableObjects()
                .detectLeakedSqlLiteObjects()
                .detectActivityLeaks()
                .detectFileUriExposure()
                .penaltyListener(strictExecutor) { violation ->
                    appendStrictViolation(appContext, "VM", violation)
                }
                .build(),
        )
    }

    private fun writeCrashLog(appContext: Context, thread: Thread, throwable: Throwable) {
        val file = diagFile(appContext, CRASH_FILE)
        ensureDir(file.parentFile)
        val header = buildString {
            appendLine("Time: ${formatNow()}")
            appendLine("App: ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})")
            appendLine("Build: ${if (BuildConfig.DEBUG) "debug" else "release"}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Thread: ${thread.name}")
            appendLine()
        }
        val body = header + throwable.stackTraceToString()
        file.writeText(truncateUtf8Bytes(body, MAX_CRASH_BYTES), Charsets.UTF_8)
    }

    private fun appendStrictViolation(appContext: Context, kind: String, violation: Throwable) {
        if (isVendorDiskReadNoise(kind, violation)) return
        synchronized(strictLock) {
            try {
                val file = diagFile(appContext, STRICT_FILE)
                ensureDir(file.parentFile)
                val entry = buildString {
                    appendLine("[${formatNow()}] $kind")
                    appendLine(truncateUtf8Bytes(violation.stackTraceToString(), 8 * 1024))
                    appendLine()
                }
                if (file.exists() && file.length() > MAX_STRICT_BYTES) {
                    file.writeText("[Log dipangkas karena melebihi 128 KB]\n\n$entry", Charsets.UTF_8)
                } else {
                    file.appendText(entry, Charsets.UTF_8)
                }
            } catch (_: IOException) {
                // Abaikan error penulisan log diagnostik agar app debug tetap berjalan.
            }
        }
    }

    private fun isVendorDiskReadNoise(kind: String, violation: Throwable): Boolean {
        if (kind != "THREAD" || violation !is DiskReadViolation) return false
        val frames = violation.stackTrace
        if (frames.any { it.className.startsWith("com.fmanager.org.") }) return false
        return frames.any { frame ->
            VENDOR_DISK_READ_PREFIXES.any { prefix -> frame.className.startsWith(prefix) }
        }
    }

    private fun diagFile(appContext: Context, name: String): File =
        File(File(appContext.filesDir, DIAG_DIR), name)

    private fun ensureDir(dir: File?) {
        if (dir != null && !dir.isDirectory) {
            dir.mkdirs()
        }
    }

    private fun readFileOrNull(file: File): String? =
        try {
            if (file.isFile) file.readText(Charsets.UTF_8).takeIf { it.isNotBlank() } else null
        } catch (_: IOException) {
            null
        }

    private fun deleteFileQuietly(file: File) {
        try {
            if (file.exists()) file.delete()
        } catch (_: SecurityException) {
            // Abaikan jika gagal hapus log.
        }
    }

    private fun formatNow(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())

    private fun truncateUtf8Bytes(text: String, maxBytes: Int): String {
        val raw = text.toByteArray(Charsets.UTF_8)
        if (raw.size <= maxBytes) return text
        val suffix = "\n...[truncated]"
        val budget = (maxBytes - suffix.toByteArray(Charsets.UTF_8).size).coerceAtLeast(0)
        val sb = StringBuilder()
        var used = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val count = Character.charCount(cp)
            val bytes = text.substring(i, i + count).toByteArray(Charsets.UTF_8).size
            if (used + bytes > budget) break
            sb.appendCodePoint(cp)
            used += bytes
            i += count
        }
        return sb.append(suffix).toString()
    }
}