package com.mekha.app

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.mekha.app.ui.change
import com.mekha.app.ui.shortDate
import com.mekha.ffi.MenuItem
import com.mekha.ffi.Plan
import com.mekha.ffi.Role
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import com.mekha.ffi.Target
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class DashboardFlowTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    private fun ComposeUiTest.best(name: String, units: String, money: String) =
        onNode(hasText(name) and hasText(units) and hasText(" · $money")).assertExists()

    @Test
    fun theOverviewFollowsTheMethodFilterAndCountsASplitBillOnce() = runComposeUiTest {
        val dir = "${platformDataDir()}/dashboardflow-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setPin(Role.OWNER, "123456")
        shop.saveSettings(shop.settings().copy(promptpayId = "0812345678"))
        shop.saveMenu(MenuItem("latte", "ลาเต้เย็น", 8500, null, null, true, 0), emptyList())
        shop.saveMenu(MenuItem("croissant", "ครัวซองต์เนยสด", 6000, null, null, true, 1), emptyList())
        fun bill(menu: String, quantity: UInt): String {
            val id = shop.cart(null).orderId
            shop.addMenuToCart(id, menu, emptyList(), quantity, null)
            shop.startCheckout(id)
            return id
        }
        val split = bill("latte", 2u)
        shop.setSplit(split, Plan.Equal(2u))
        shop.payCash(split, Target.Person(0u), Role.OWNER)
        shop.confirmPayment(shop.openPromptpay(split, Target.Person(1u), Role.OWNER).payments.last().id)
        shop.payCash(bill("latte", 1u), Target.Remaining, Role.OWNER)
        val qr = bill("croissant", 1u)
        shop.confirmPayment(shop.openPromptpay(qr, Target.Remaining, Role.OWNER).payments.last().id)

        setContent { App(secrets, FakeFiles()) }
        "123456".forEach { onNodeWithText(it.toString()).performClick() }
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("ภาพรวม").assertExists() }.isSuccess }
        onNodeWithText("ภาพรวม").performClick()

        onNodeWithTag("sales-net").assertTextEquals("฿315")
        onNodeWithTag("sales-average").assertTextEquals("฿105")
        onNodeWithText("3 บิล").assertExists()
        onNodeWithText("ชั่วโมงนี้ ฿315", substring = true).assertExists()

        onNodeWithTag("filter-promptpay").performClick()
        onNodeWithTag("sales-net").assertTextEquals("฿145")
        onNodeWithTag("sales-average").assertTextEquals("฿72.50")
        onNodeWithTag("share-cash").assertDoesNotExist()
        best("ลาเต้เย็น", "1", "฿85")
        best("ครัวซองต์เนยสด", "1", "฿60")

        onNodeWithText("ทุกวิธี").performClick()
        onNodeWithText("30 วัน").performClick()
        onNodeWithTag("sales-net").assertTextEquals("฿315")
        onNodeWithText("วันนี้ ฿315").assertExists()
        onNodeWithTag("sales-delta").assertDoesNotExist()
        onNodeWithTag("top-0").assertTextContains("ลาเต้เย็น").assertTextContains("3").assertTextContains(" · ฿255")
        saveScreenshot(onRoot().captureToImage(), "p7-dashboard.png")

        assertEquals("▲ 12.4% จาก 30 วันก่อน" to true, change(11_240, 10_000, 30))
        assertEquals("▼ 2.1% จาก 7 วันก่อน" to false, change(9_790, 10_000, 7))
        assertEquals(null, change(100, 0, 7))
        assertEquals("3 ธ.ค.", shortDate("2026-12-03"))
    }
}
