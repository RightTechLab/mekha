package com.mekha.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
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
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SplitFlowTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    private fun ComposeUiTest.open(tables: Boolean): Pair<Shop, MemorySecrets> {
        val dir = "${platformDataDir()}/splitflow-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setPin(Role.OWNER, "123456")
        shop.saveSettings(shop.settings().copy(promptpayId = "0812345678", tablesEnabled = tables, tableCount = if (tables) 2u else 0u))
        shop.saveMenu(MenuItem("latte", "ลาเต้", 8500, null, null, true, 0), emptyList())
        shop.saveMenu(MenuItem("croissant", "ครัวซองต์", 6000, null, null, true, 1), emptyList())
        setContent { App(secrets, FakeFiles()) }
        "123456".forEach { onNodeWithText(it.toString()).performClick() }
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithTag("menu-ลาเต้").assertExists() }.isSuccess }
        return shop to secrets
    }

    private fun ComposeUiTest.ringUp() {
        onNodeWithTag("menu-ลาเต้").performClick()
        onNodeWithTag("menu-ลาเต้").performClick()
        onNodeWithTag("menu-ครัวซองต์").performClick()
        onNodeWithTag("pay").performClick()
    }

    @Test
    fun threePeopleOneParkedMidwayThenFoundFromTheTable() = runComposeUiTest {
        val (shop, _) = open(tables = true)
        onNodeWithTag("table-chip").performClick()
        onNodeWithTag("table-โต๊ะ 1", useUnmergedTree = true).performClick()
        val order = shop.cart(shop.tables()[0].id).orderId
        ringUp()

        // ฿230.00 three ways: the odd satang goes to the first people.
        onNodeWithTag("split").performClick()
        onNodeWithContentDescription("เพิ่มคน").performClick()
        onNodeWithTag("people").assertTextEquals("3")
        assertEquals(listOf(7667L, 7667L, 7666L), shop.bill(order).personAmounts)

        onNodeWithTag("person-1").performClick()
        onNodeWithText("พอดี").performClick()
        onNodeWithTag("confirm-cash").performClick()
        onNodeWithTag("left-to-collect").assertTextEquals("฿153.33")
        onNode(hasTestTag("person-1") and hasText("จ่ายแล้ว", substring = true) and hasContentDescription("เงินสด")).assertExists()

        // Person 2 asks for PromptPay, changes their mind, then asks again: the first QR stays on record.
        onNodeWithTag("person-2").performClick()
        onNodeWithTag("method-พร้อมเพย์").performClick()
        onNodeWithTag("open-promptpay").performClick()
        onNodeWithTag("change-method").performClick()
        onNodeWithTag("open-promptpay").performClick()
        onNodeWithTag("promptpay-qr").assertExists()
        val person2 = shop.bill(order).payments.filter { it.person == 1u }
        assertEquals(listOf("cancelled", "pending"), person2.map { it.status })
        assertTrue(person2.all { it.promptpayPayload!!.contains("540576.67") }, "both QRs asked for person 2's share")

        // The split is locked once money is held.
        onNodeWithContentDescription("เพิ่มคน").performClick()
        onNodeWithTag("checkout-error").assertTextEquals("มีการจ่ายเงินในบิลนี้แล้ว เปลี่ยนไม่ได้")
        onNodeWithTag("people").assertTextEquals("3")
        saveScreenshot(onRoot().captureToImage(), "p7-split-equal.png")

        // Park the bill. The till offers it back, and the table leads to it instead of a second cart.
        onNodeWithTag("back").performClick()
        onNodeWithTag("open-bills").assertTextEquals("  ค้างจ่าย 1 บิล", "เก็บต่อ")
        onNodeWithTag("open-bills").performClick()
        onNodeWithTag("open-bill", useUnmergedTree = true).assertExists()
        saveScreenshot(onAllNodes(isRoot())[1].captureToImage(), "p7-open-bills.png")
        onNodeWithTag("open-bill", useUnmergedTree = true).performClick()
        onNodeWithTag("back").performClick()
        onNodeWithTag("table-chip").performClick()
        onNodeWithTag("table-โต๊ะ 1", useUnmergedTree = true).performClick()
        onNodeWithTag("left-to-collect").assertTextEquals("฿153.33")

        onNodeWithTag("person-2").performClick()
        onNodeWithTag("confirm-promptpay").performClick()
        onNodeWithTag("person-3").performClick()
        onNodeWithTag("method-เงินสด").performClick()
        onNodeWithText("พอดี").performClick()
        onNodeWithTag("confirm-cash").performClick()
        onNodeWithTag("paid-total").assertTextEquals("฿230.00")
        saveScreenshot(onRoot().captureToImage(), "p7-split-success.png")

        val bill = shop.bill(order)
        assertEquals(23_000L, bill.payments.filter { it.status == "completed" }.sumOf { it.amountSatang })
        assertEquals(null, shop.tables()[0].openOrderId)
        assertTrue(shop.openBills().isEmpty())
    }

    @Test
    fun eachCustomerPaysForTheirOwnItems() = runComposeUiTest {
        val (shop, _) = open(tables = false)
        val order = shop.cart(null).orderId
        ringUp()
        onNodeWithTag("split").performClick()
        onNodeWithText("ตามรายการ").performClick()

        // One latte and the croissant on one person's card; the other latte in cash.
        onNodeWithTag("unit-0").performClick()
        onNodeWithTag("unit-2").performClick()
        onNodeWithTag("method-พร้อมเพย์").performClick()
        onNodeWithTag("open-promptpay").assertTextEquals("สร้าง QR พร้อมเพย์ · ฿145.00")
        onNodeWithTag("open-promptpay").performClick()
        onNodeWithTag("unit-1").performClick()
        onNodeWithTag("method-เงินสด").performClick()
        onNodeWithText("พอดี").performClick()
        onNodeWithTag("confirm-cash").performClick()
        onNodeWithTag("left-to-collect").assertTextEquals("฿145.00")
        saveScreenshot(onRoot().captureToImage(), "p7-split-items.png")

        onNodeWithTag("unit-0").performClick()
        onNodeWithTag("confirm-promptpay").performClick()
        onNodeWithTag("paid-total").assertTextEquals("฿230.00")
        val units = shop.bill(order).payments.filter { it.status == "completed" }.map { it.units to it.amountSatang }
        assertEquals(listOf(listOf(0u, 2u) to 14_500L, listOf(1u) to 8_500L), units)
    }
}
