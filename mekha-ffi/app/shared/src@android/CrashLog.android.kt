package com.mekha.app

import android.os.Build

internal actual fun onUncaught(record: (Throwable) -> Unit) {
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, e ->
        runCatching { record(e) }
        previous?.uncaughtException(thread, e)
    }
}

internal actual fun deviceAndOs() = "${Build.MANUFACTURER} ${Build.MODEL}" to "Android ${Build.VERSION.RELEASE}"
