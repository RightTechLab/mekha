package com.mekha.app

/** Where the app keeps its database. Set by the platform before the first composition. */
object AppDirs {
    var data: String = platformDataDir()
}

internal expect fun platformDataDir(): String
