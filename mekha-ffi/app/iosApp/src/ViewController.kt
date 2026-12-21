package com.mekha.ios

import androidx.compose.ui.window.ComposeUIViewController
import com.mekha.app.App
import com.mekha.app.CrashLog
import com.mekha.app.IosFiles
import com.mekha.app.KeychainSecrets
import com.mekha.ffi.panicForTest
import platform.Foundation.NSBundle
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSUserDefaults

fun ViewController(): platform.UIKit.UIViewController {
    val bundle = NSBundle.mainBundle
    val simulator = NSProcessInfo.processInfo.environment["SIMULATOR_DEVICE_NAME"] != null
    CrashLog.install(
        bundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String ?: "?",
        devBuild = simulator || bundle.bundleIdentifier.orEmpty().endsWith(".dev"),
    )
    // Dev builds only, so a simulator run can prove the crash path without tapping: `simctl launch … -mekhaCrashTest rust`.
    if (CrashLog.devBuild) when (NSUserDefaults.standardUserDefaults.stringForKey("mekhaCrashTest")) {
        "rust" -> panicForTest()
        "kotlin" -> error("crash test from launch argument")
    }
    val files = IosFiles()
    return ComposeUIViewController { App(KeychainSecrets(), files) }
}
