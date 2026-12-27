package com.fmanager.org

import android.app.Application
import com.fmanager.org.diag.Diagnostics

class FileManagerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Diagnostics.install(this)
    }
}