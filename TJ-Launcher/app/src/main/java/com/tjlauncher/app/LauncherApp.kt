package com.tjlauncher.app

import android.app.Application
import com.tjlauncher.app.core.Store
import com.tjlauncher.app.diagnostics.Diagnostics

class LauncherApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Diagnostics.install(this)
        Store.initialize(this)
        Diagnostics.configure()
        registerActivityLifecycleCallbacks(com.tjlauncher.app.updates.UpdatePrompts)
        com.tjlauncher.app.updates.UpdateManager.schedule(this)
    }
}
