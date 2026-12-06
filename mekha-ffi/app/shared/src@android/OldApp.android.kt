package com.mekha.app

import com.mekha.ffi.OldApp
import java.io.File

/** expo-sqlite keeps its file in `<filesDir>/SQLite`. Reading expo-secure-store on Android (values
 *  sealed with a Keystore key) is not done yet, so the PINs and payment settings are entered again. */
actual fun findOldApp(): OldApp {
    val db = File(AppDirs.data, "SQLite/mekha.db").takeIf { it.isFile }?.absolutePath
    return OldApp(db, null, null, null, null)
}
