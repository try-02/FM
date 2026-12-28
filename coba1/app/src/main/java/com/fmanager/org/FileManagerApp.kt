package com.fmanager.org

import android.app.Application
import android.os.StatFs
import com.fmanager.org.data.AppContainer
import com.fmanager.org.data.archive.ArchiveGuard
import com.fmanager.org.diag.Diagnostics

class FileManagerApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        Diagnostics.install(this)
        // Gunakan StatFs agar tidak memicu SecurityException dari Files.getFileStore() di Android 16.
        ArchiveGuard.freeSpaceProvider = { path ->
            try {
                StatFs(path.toString()).availableBytes.coerceAtLeast(0L)
            } catch (_: IllegalArgumentException) {
                -1L
            }
        }
    }
}