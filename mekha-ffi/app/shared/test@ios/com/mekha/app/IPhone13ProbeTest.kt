package com.mekha.app

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import com.mekha.ffi.MenuItem
import com.mekha.ffi.Period
import com.mekha.ffi.Plan
import com.mekha.ffi.Role
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import com.mekha.ffi.Target
import kotlin.random.Random
import kotlin.test.Test

/** Walks the split and void screens at iPhone 13 Pro size (390 × 844 pt) and saves each one. Runs only with
 *  MEKHA_PROBE set: 7.7 found these screens overflow on that phone, and this shows where. */
@OptIn(ExperimentalTestApi::class)
class IPhone13ProbeTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    private val failed = mutableListOf<String>()

    private fun ComposeUiTest.step(name: String, action: ComposeUiTest.() -> Unit) {
        runCatching { action() }.onFailure { failed += "$name: ${it.message?.lineSequence()?.take(2)?.joinToString(" ")}" }
        waitForIdle()
        val roots = onAllNodes(isRoot())
        saveScreenshot(roots[roots.fetchSemanticsNodes().size - 1].captureToImage(), "i13-$name.png")
    }

    @Test
    fun splitAndVoidAtIPhone13ProSize() = runSkikoComposeUiTest(size = Size(780f, 1688f), density = Density(2f)) {
        testEnv("MEKHA_PROBE") ?: return@runSkikoComposeUiTest
        val dir = "${platformDataDir()}/i13-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setPin(Role.OWNER, "123456")
        shop.saveSettings(shop.settings().copy(promptpayId = "0812345678", lightningAddress = "kritta@walletofsatoshi.com"))
        shop.saveMenu(MenuItem("matcha", "มัทฉะลาเต้เย็น", 50000, "drink", null, true, 0), emptyList())
        shop.saveMenu(MenuItem("cocoa", "โกโก้ปั่น", 100, "drink", null, true, 1), emptyList())
        val paid = shop.cart(null).orderId
        shop.addMenuToCart(paid, "matcha", emptyList(), 2u, null)
        shop.startCheckout(paid)
        shop.setSplit(paid, Plan.Equal(2u))
        shop.payCash(paid, Target.Person(0u), Role.OWNER)
        shop.payCash(paid, Target.Person(1u), Role.OWNER)

        setContent { App(secrets, FakeFiles()) }
        "123456".forEach { onNodeWithText(it.toString()).performClick() }
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithTag("menu-มัทฉะลาเต้เย็น").assertExists() }.isSuccess }
        onNodeWithTag("menu-มัทฉะลาเต้เย็น").performClick()
        onNodeWithTag("menu-โกโก้ปั่น").performClick()
        step("1-checkout") { onNodeWithTag("pay").performClick() }
        step("2-bill") { onNodeWithText("ดูรายการ").performClick() }
        step("3-split-equal") { onNodeWithTag("split").performClick() }
        step("4-three-people") { onNodeWithContentDescription("เพิ่มคน").performClick() }
        step("5-person-1") { onNodeWithTag("person-1").performClick() }
        step("6-person-1-paid") { onNodeWithText("พอดี").performClick(); onNodeWithTag("confirm-cash").performClick() }
        step("7-by-items") { onNodeWithText("รายการแบ่งจ่าย").performClick(); onNodeWithText("ตามรายการ").performClick() }
        step("8-transactions") { onNodeWithTag("back").performClick(); onNodeWithText("ธุรกรรม").performClick() }
        step("9-detail") { onNodeWithTag("row-" + shop.history(Period.Today, emptyList(), false).rows.first { it.orderId == paid }.id).performClick() }
        step("10-void") { onNodeWithTag("void").performClick() }
        step("11-void-filled") { onNodeWithText("ลูกค้ายกเลิก").performClick() }
        println("IPhone13Probe steps that could not be done: ${if (failed.isEmpty()) "none" else failed.joinToString("\n")}")
    }
}
