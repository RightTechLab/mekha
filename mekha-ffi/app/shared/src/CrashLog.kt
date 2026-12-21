package com.mekha.app

import com.mekha.ffi.CrashContext
import com.mekha.ffi.installPanicHook
import com.mekha.ffi.recordCrash

/** Writes a report when the app dies, so the next launch can offer to send it. Nothing is sent on its own. */
object CrashLog {
    /** Where the app was when it died. Names a screen only, never what is on it. */
    var screen = "start"

    /** Builds that never reach a shop: the iOS simulator, and the `.dev` app ids that device.sh and android-device.sh install. */
    var devBuild = false
        private set

    /** Call once, after [AppDirs.data] is set and before the first composition. */
    fun install(appVersion: String, devBuild: Boolean) {
        this.devBuild = devBuild
        installPanicHook()
        onUncaught { e ->
            val (device, os) = deviceAndOs()
            recordCrash(AppDirs.data, CrashContext(appVersion, device, os, screen), e.stackTraceToString())
        }
    }
}

/** Runs `record` on an exception nothing caught, then lets the platform's previous handler end the app. */
internal expect fun onUncaught(record: (Throwable) -> Unit)

internal expect fun deviceAndOs(): Pair<String, String>
