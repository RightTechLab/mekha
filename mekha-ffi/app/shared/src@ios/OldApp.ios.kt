package com.mekha.app

import com.mekha.ffi.OldApp
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Security.SecItemCopyMatching
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData

/** expo-sqlite keeps its file in `<Documents>/SQLite`. */
actual fun findOldApp(): OldApp {
    val docs = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).first() as String
    val db = "$docs/SQLite/mekha.db".takeIf { NSFileManager.defaultManager.fileExistsAtPath(it) }
    return OldApp(db, ExpoSecureStore.get(OldKeys.OWNER_PIN), ExpoSecureStore.get(OldKeys.CASHIER_PIN), ExpoSecureStore.get(OldKeys.PROMPTPAY), ExpoSecureStore.get(OldKeys.LIGHTNING))
}

/** Reads what expo-secure-store 15 wrote: a generic password whose account is the key's UTF-8 bytes, under
 *  service "app:no-auth", or plain "app" from older versions. The app shares the old app's Keychain only when
 *  it has the old bundle ID (plan 8.1). Items behind Face ID ("app:auth") were never used by the old app. */
@OptIn(ExperimentalForeignApi::class)
internal object ExpoSecureStore {
    val services = listOf("app:no-auth", "app")

    fun get(key: String): String? = services.firstNotNullOfOrNull { read(it, key) }

    private fun read(service: String, key: String): String? = memScoped {
        val account = (key as NSString).dataUsingEncoding(NSUTF8StringEncoding)!!
        val retained = listOf(CFBridgingRetain(service), CFBridgingRetain(account))
        val q = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        CFDictionaryAddValue(q, kSecClass, kSecClassGenericPassword)
        CFDictionaryAddValue(q, kSecAttrService, retained[0])
        CFDictionaryAddValue(q, kSecAttrAccount, retained[1])
        CFDictionaryAddValue(q, kSecReturnData, kCFBooleanTrue)
        CFDictionaryAddValue(q, kSecMatchLimit, kSecMatchLimitOne)
        val out = alloc<CFTypeRefVar>()
        val status = SecItemCopyMatching(q, out.ptr)
        CFRelease(q)
        retained.forEach { CFRelease(it) }
        if (status != errSecSuccess) return@memScoped null
        NSString.create(data = CFBridgingRelease(out.value) as NSData, encoding = NSUTF8StringEncoding) as String?
    }
}
