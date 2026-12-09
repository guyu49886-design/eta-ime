package com.eta.ime

import android.app.Application
import com.eta.ime.crash.CrashLogger

class EtaImeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLogger.install(this)
    }
}
