package com.mekha.app

object AppDirs {
    var data: String = platformDataDir()
}

internal expect fun platformDataDir(): String
