package com.mekha.app

import androidx.compose.ui.graphics.ImageBitmap

actual fun makeDir(path: String) {
    java.io.File(path).mkdirs()
}

actual fun saveScreenshot(image: ImageBitmap, name: String) {}

actual fun testEnv(name: String): String? = System.getenv(name)

actual fun sleepMs(ms: Int) = Thread.sleep(ms.toLong())

/** The host JVM test window cannot be resized here; phone layouts are checked on the iOS simulator. */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
actual fun runPhoneUiTest(block: suspend androidx.compose.ui.test.ComposeUiTest.() -> Unit) = androidx.compose.ui.test.runComposeUiTest { block() }
