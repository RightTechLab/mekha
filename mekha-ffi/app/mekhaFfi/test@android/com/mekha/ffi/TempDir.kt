package com.mekha.ffi

actual fun tempDir(): String = System.getProperty("java.io.tmpdir")
