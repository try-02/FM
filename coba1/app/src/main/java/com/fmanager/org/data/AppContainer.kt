package com.fmanager.org.data

import android.content.Context
import java.io.File

/**
 * Wadah dependensi manual tingkat aplikasi.
 * Hanya menyimpan ApplicationContext agar bebas dari kebocoran referensi Activity.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val prefs: Prefs by lazy { Prefs(appContext) }
    val sessionStore: SessionStore by lazy { SessionStore(File(appContext.filesDir, "session")) }
}