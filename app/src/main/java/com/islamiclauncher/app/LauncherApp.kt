package com.islamiclauncher.app

import android.app.Application
import com.islamiclauncher.app.core.Store
import com.islamiclauncher.app.diagnostics.Diagnostics

class LauncherApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Diagnostics.install(this)
        Store.initialize(this)
        Diagnostics.configure()
    }
}
