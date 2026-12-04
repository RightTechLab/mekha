package com.mekha.app

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSProcessInfo
import platform.Foundation.create
import platform.Foundation.writeToFile

@OptIn(ExperimentalForeignApi::class)
actual fun makeDir(path: String) {
    NSFileManager.defaultManager.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
}

@OptIn(ExperimentalForeignApi::class)
actual fun saveScreenshot(image: ImageBitmap, name: String) {
    val dir = NSProcessInfo.processInfo.environment["SIMCTL_CHILD_MEKHA_SHOTS"] as String?
        ?: NSProcessInfo.processInfo.environment["MEKHA_SHOTS"] as String? ?: return
    val bytes = Image.makeFromBitmap(image.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)?.bytes ?: return
    makeDir(dir)
    bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()).writeToFile("$dir/$name", true) }
}

actual fun testEnv(name: String): String? =
    (NSProcessInfo.processInfo.environment["SIMCTL_CHILD_$name"] ?: NSProcessInfo.processInfo.environment[name]) as String?

@OptIn(ExperimentalForeignApi::class)
actual fun sleepMs(ms: Int) {
    platform.posix.usleep((ms * 1000).toUInt())
}

/** A phone-sized window (412 × 915 dp at 2×), the width the phone designs M01 to M03 are drawn at. */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
actual fun runPhoneUiTest(block: suspend androidx.compose.ui.test.ComposeUiTest.() -> Unit) =
    androidx.compose.ui.test.runSkikoComposeUiTest(size = androidx.compose.ui.geometry.Size(824f, 1830f), density = androidx.compose.ui.unit.Density(2f)) { block() }
