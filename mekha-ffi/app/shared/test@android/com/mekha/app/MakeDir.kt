package com.mekha.app

import androidx.compose.ui.graphics.ImageBitmap

actual fun makeDir(path: String) {
    java.io.File(path).mkdirs()
}

actual fun saveScreenshot(image: ImageBitmap, name: String) {}

actual fun testEnv(name: String): String? = System.getenv(name)

actual fun sleepMs(ms: Int) = Thread.sleep(ms.toLong())
