package fr.naibridge.app

import android.app.Application

/** Installs the crash journal as early as possible, before any activity starts. */
class NaiApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
    }
}
