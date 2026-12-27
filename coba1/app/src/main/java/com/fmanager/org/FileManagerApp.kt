package com.fmanager.org

import android.app.Application
import com.fmanager.org.data.AppContainer
import com.fmanager.org.diag.Diagnostics

class FileManagerApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        Diagnostics.install(this)
    }
}