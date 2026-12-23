package com.muslimtj.app

import android.app.Application
import com.muslimtj.app.core.Store
import com.muslimtj.app.diagnostics.Diagnostics

class MuslimApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Diagnostics.install(this)
        Store.initialize(this)
        Diagnostics.configure()
        com.muslimtj.app.updates.UpdateManager.schedule(this)
    }
}
