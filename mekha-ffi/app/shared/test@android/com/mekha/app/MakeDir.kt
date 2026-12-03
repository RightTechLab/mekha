package com.mekha.app

import androidx.compose.ui.graphics.ImageBitmap

actual fun makeDir(path: String) {
    java.io.File(path).mkdirs()
}

actual fun saveScreenshot(image: ImageBitmap, name: String) {}
