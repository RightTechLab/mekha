package com.mekha.app

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import platform.UIKit.UIDevice
import platform.posix.uname
import platform.posix.utsname
import kotlin.experimental.ExperimentalNativeApi

@OptIn(ExperimentalNativeApi::class)
private var previous: ReportUnhandledExceptionHook? = null

@OptIn(ExperimentalNativeApi::class)
internal actual fun onUncaught(record: (Throwable) -> Unit) {
    previous = setUnhandledExceptionHook { e ->
        runCatching { record(e) }
        previous?.invoke(e)
    }
}

/** The model identifier, such as `iPhone15,2`, which `UIDevice.model` does not give. */
@OptIn(ExperimentalForeignApi::class)
internal actual fun deviceAndOs(): Pair<String, String> {
    val machine = memScoped { alloc<utsname>().also { uname(it.ptr) }.machine.toKString() }
    val ui = UIDevice.currentDevice
    return machine to "${ui.systemName} ${ui.systemVersion}"
}
