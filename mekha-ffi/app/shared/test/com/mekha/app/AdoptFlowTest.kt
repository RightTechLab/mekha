package com.mekha.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.mekha.ffi.OldApp
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Plan 8.2 and 8.3: the first launch over the Expo app opens its shop with its PIN. */
@OptIn(ExperimentalTestApi::class)
class AdoptFlowTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    /** sha256("246810mekha_salt"), the owner PIN as the old app stored it. */
    private val oldOwnerPin = "246810" to "461736f0ab383f3e25c7f77421500a7c689ac9f4b8f9dc9829c887cd260ca336"

    @Test
    fun theOldShopOpensWithTheOldPin() = runComposeUiTest {
        val fixtures = testEnv("MEKHA_FIXTURES") ?: error("set MEKHA_FIXTURES; ui-test.sh does")
        val dir = "${platformDataDir()}/adopt-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        val old = OldApp("$fixtures/legacy-v6.db", oldOwnerPin.second, null, "0812345678", "kritta@walletofsatoshi.com")
        setContent { App(secrets, FakeFiles(), oldApp = { old }) }

        onNodeWithText("ใส่ PIN เพื่อเริ่มขาย").assertExists()
        onNodeWithText("ย้ายข้อมูลจากแอปเดิมแล้ว ใช้ PIN เดิมได้เลย").assertExists()
        oldOwnerPin.first.forEach { onNodeWithText(it.toString()).performClick() }
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("ตะกร้า").assertExists() }.isSuccess }

        val shop = Shop.open("$dir/mekha.db", secrets)
        assertTrue(shop.menus().isNotEmpty(), "the old menus came over")
        assertEquals("0812345678", shop.settings().promptpayId)
    }
}
