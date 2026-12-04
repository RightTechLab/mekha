package com.mekha.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.mekha.ffi.MenuItem
import com.mekha.ffi.Role
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Against a real Lightning Address over the network, so it runs only with MEKHA_LIVE_LN set to the
 * address. With MEKHA_LIVE_PAY set too it waits up to five minutes for someone to pay the ฿1 invoice.
 */
@OptIn(ExperimentalTestApi::class)
class LightningLiveTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    @Test
    fun aRealInvoiceIsShownAndWatched() = runComposeUiTest {
        val address = testEnv("MEKHA_LIVE_LN") ?: return@runComposeUiTest
        val dir = "${platformDataDir()}/lnlive-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setPin(Role.OWNER, "123456")
        shop.saveSettings(shop.settings().copy(vatBp = 0u, lightningAddress = address))
        shop.saveMenu(MenuItem("water", "น้ำเปล่า", 100, null, null, true, 0), emptyList())

        setContent { App(secrets, FakeFiles()) }
        "123456".forEach { onNodeWithText(it.toString()).performClick() }
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithTag("menu-น้ำเปล่า").assertExists() }.isSuccess }
        val order = shop.cart(null).orderId
        onNodeWithTag("menu-น้ำเปล่า").performClick()
        onNodeWithTag("pay").performClick()
        onNodeWithTag("method-Lightning").performClick()
        // The screen runs a countdown and a payment watch forever, so the test clock steps by hand
        // while the network answers in real time.
        waitForIdle()
        mainClock.autoAdvance = false
        fun until(seconds: Int, condition: () -> Boolean) {
            repeat(seconds * 10) {
                mainClock.advanceTimeBy(100)
                if (condition()) return
                sleepMs(100)
            }
            saveScreenshot(onRoot().captureToImage(), "debug-lightning-timeout.png")
            error("not within $seconds s")
        }
        onNodeWithTag("open-lightning").performClick()
        until(30) { runCatching { onNodeWithTag("lightning-qr").assertExists() }.isSuccess }
        saveScreenshot(onRoot().captureToImage(), "p7-checkout-lightning.png")
        val p = shop.bill(order).payments.single()
        println("LIVE invoice ${p.lightningInvoice} for ${p.amountSat} sats")
        assertEquals(listOf("lightning", "pending"), listOf(p.method, p.status))
        if (testEnv("MEKHA_LIVE_PAY") != null) {
            until(300) { runCatching { onNodeWithTag("paid-total").assertExists() }.isSuccess }
            saveScreenshot(onRoot().captureToImage(), "p7-lightning-paid.png")
            assertEquals("paid", shop.bill(order).status)
        }
    }
}
