package com.mekha.app

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.mekha.ffi.MenuItem
import com.mekha.ffi.Role
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import kotlin.random.Random
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class PhoneTourTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    /** The topmost window: a dialog or sheet when one is open. */
    private fun ComposeUiTest.shot(name: String) {
        val roots = onAllNodes(isRoot())
        saveScreenshot(roots[roots.fetchSemanticsNodes().size - 1].captureToImage(), "phone-$name.png")
    }

    /** Does `action`, then saves what the screen shows. A step that cannot tap its target fails the test. */
    private fun ComposeUiTest.step(name: String, action: ComposeUiTest.() -> Unit) {
        action()
        shot(name)
    }

    @Test
    fun everyScreenAtPhoneWidth() = runPhoneUiTest {
        val dir = "${platformDataDir()}/phonetour-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setFirstOwnerPin("123456")
        shop.saveSettings(shop.settings().copy(promptpayId = "0812345678", tablesEnabled = true, tableCount = 4u))
        shop.saveMenu(MenuItem("latte", "ลาเต้เย็น", 8500, null, null, true, 0), emptyList())
        shop.saveMenu(MenuItem("croissant", "ครัวซองต์เนยสด", 6000, null, null, true, 1), emptyList())
        shop.saveMenu(MenuItem("kaprao", "ข้าวกะเพราไก่", 7000, null, null, true, 2), emptyList())

        setContent { App(secrets, FakeFiles()) }
        step("1-pin") {}
        "123456".forEach { onNodeWithText(it.toString()).performClick() }
        waitForIdle()
        step("2-pos") { onNodeWithTag("menu-ลาเต้เย็น").performClick(); onNodeWithTag("menu-ครัวซองต์เนยสด").performClick() }
        step("2b-cart") { onNodeWithTag("cart-bar").performClick() }
        step("3-checkout") { onNodeWithTag("close-sheet").performClick(); onNodeWithTag("pay").performClick() }
        step("3b-bill") { onNodeWithText("ดูรายการ").performClick() }
        step("4-split") { onNodeWithTag("split").performClick() }
        step("4b-share") { onNodeWithTag("person-1").performClick() }
        step("4c-promptpay") { onNodeWithTag("method-พร้อมเพย์").performClick(); onNodeWithTag("open-promptpay").performClick() }
        step("5-success") {
            onNodeWithTag("change-method").performClick()
            onNodeWithText("รายการแบ่งจ่าย").performClick()
            onNodeWithText("ไม่แบ่ง จ่ายทั้งบิล").performClick()
            onNodeWithTag("method-เงินสด").performClick()
            onNodeWithText("พอดี").performClick()
            onNodeWithTag("confirm-cash").performClick()
        }
        step("6-transactions") { onNodeWithTag("new-bill").performClick(); onNodeWithText("ธุรกรรม").performClick() }
        step("6b-detail") { onNodeWithTag("row-" + shop.history(com.mekha.ffi.Period.Today, emptyList(), null, false).rows.first().id).performClick() }
        step("7-menu") { onNodeWithTag("close-sheet").performClick(); onNodeWithText("เมนู").performClick() }
        step("7b-edit") { onNodeWithText("ลาเต้เย็น").performClick() }
        step("8-settings") { onNodeWithTag("close-sheet").performClick(); onNodeWithText("ตั้งค่า").performClick() }
        step("9-overview") { onNodeWithText("ภาพรวม").performClick() }
        onNodeWithText("ตั้งค่า").performClick()
        onNodeWithTag("lock-app").performScrollTo().performClick()
        onNodeWithText("ใส่ PIN เพื่อเริ่มขาย").assertExists()
    }
}
