package com.mekha.app

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import com.mekha.ffi.MenuItem
import com.mekha.ffi.Period
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Plan D.7: the owner adds a third person, who sells one bill, and the owner finds it by their name. */
@OptIn(ExperimentalTestApi::class)
class StaffFlowTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    private fun ComposeUiTest.waitFor(tag: String) =
        waitUntil(timeoutMillis = 5_000) { runCatching { onAllNodesWithTag(tag)[0].assertExists() }.isSuccess }

    private fun ComposeUiTest.waitForText(text: String) =
        waitUntil(timeoutMillis = 5_000) { runCatching { onAllNodesWithText(text)[0].assertExists() }.isSuccess }

    private fun ComposeUiTest.type(pin: String) {
        pin.forEach { onNodeWithText(it.toString()).performClick() }
        waitForIdle()
    }

    @Test
    fun aThirdCashierSellsAndTheOwnerFiltersTheirSale() = runComposeUiTest {
        val dir = "${platformDataDir()}/staffflow-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setFirstOwnerPin("123456")
        shop.saveMenu(MenuItem("latte", "ลาเต้", 8500, null, null, true, 0), emptyList())

        setContent { App(secrets, FakeFiles()) }
        type("123456")
        waitForText("ตั้งค่า")
        onAllNodesWithText("ตั้งค่า")[0].performClick()
        onNodeWithTag("manage-staff").performScrollTo().performClick()
        onNodeWithTag("staff-owner-pin").performTextInput("000000")
        onNodeWithTag("staff-owner-go").performClick()
        waitFor("staff-error")
        onNodeWithTag("staff-owner-pin").performTextClearance()
        onNodeWithTag("staff-owner-pin").performTextInput("123456")
        onNodeWithTag("staff-owner-go").performClick()
        waitFor("add-staff")
        onNodeWithTag("add-staff").performClick()
        onNodeWithTag("staff-name").performTextInput("แคชเชียร์")
        onNodeWithTag("staff-pin").performTextInput("333333")
        onNodeWithTag("staff-save").performClick()
        waitForText("มีพนักงานชื่อ แคชเชียร์ แล้ว")
        onNodeWithTag("staff-name").performTextClearance()
        onNodeWithTag("staff-name").performTextInput("น้องมด")
        onNodeWithTag("staff-save").performClick()
        waitFor("staff-น้องมด")
        saveScreenshot(onAllNodes(isRoot()).onLast().captureToImage(), "d-staff-sheet.png")
        assertTrue(shop.staff().any { it.name == "น้องมด" && it.hasPin }, "added with a PIN")

        val bill = shop.cart(null).orderId
        shop.resetStaffPin(com.mekha.ffi.OwnerKey("owner", "123456"), "cashier", "111111")
        onNodeWithTag("staff-close").performClick()
        onAllNodesWithTag("lock-app")[0].performClick()
        waitFor("chosen-name")
        onNodeWithTag("group-staff").performClick()
        waitFor("staff-card-น้องมด")
        saveScreenshot(onRoot().captureToImage(), "d-lock-grid.png")
        onNodeWithTag("staff-card-น้องมด").performClick()
        waitFor("change-person")
        saveScreenshot(onRoot().captureToImage(), "d-lock-chosen.png")
        type("333333")
        waitFor("menu-ลาเต้")
        onNodeWithTag("signed-in").assertExists()
        onNodeWithTag("menu-ลาเต้").performClick()
        onNodeWithTag("pay").performClick()
        onNodeWithText("พอดี").performClick()
        onNodeWithTag("confirm-cash").performClick()
        waitFor("new-bill")
        val mod = shop.staff().single { it.name == "น้องมด" }
        assertEquals(listOf("น้องมด"), shop.history(Period.Today, emptyList(), mod.id, false).rows.map { it.cashier }, "the sale is น้องมด's")
        assertEquals(bill, shop.history(Period.Today, emptyList(), mod.id, false).rows.single().orderId)

        onNodeWithTag("new-bill").performClick()
        onAllNodesWithTag("lock-app")[0].performClick()
        waitFor("change-person")
        onNodeWithTag("chosen-name").assertTextEquals("น้องมด")
        onNodeWithTag("group-owner").performClick()
        onNodeWithTag("chosen-name").assertTextEquals("เจ้าของร้าน")
        type("123456")
        waitForText("ธุรกรรม")
        onAllNodesWithText("ธุรกรรม")[0].performClick()
        waitFor("filter-staff-น้องมด")
        onNodeWithTag("filter-staff-เจ้าของร้าน").performScrollTo().performClick()
        waitForText("ไม่มีรายการ · วันนี้")
        onNodeWithTag("filter-staff-น้องมด").performScrollTo().performClick()
        val row = shop.history(Period.Today, emptyList(), null, false).rows.single()
        waitFor("row-${row.id}")
        onNodeWithTag("row-${row.id}").performClick()
        waitForText("น้องมด")
        onAllNodesWithText("รับโดย")[0].assertExists()
    }

    @Test
    fun anyoneChangesTheirOwnPinFromTheLockScreen() = runComposeUiTest {
        val dir = "${platformDataDir()}/ownpin-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setFirstOwnerPin("123456")
        shop.resetStaffPin(com.mekha.ffi.OwnerKey("owner", "123456"), "cashier", "111111")

        setContent { App(secrets, FakeFiles()) }
        waitFor("change-own-pin")
        onNodeWithTag("change-own-pin").performClick()
        onNodeWithTag("own-pin-current").performTextInput("999999")
        onNodeWithTag("own-pin-new").performTextInput("222222")
        onNodeWithTag("own-pin-again").performTextInput("222222")
        onNodeWithTag("own-pin-save").performClick()
        waitForText("PIN เดิมไม่ถูกต้อง")
        onNodeWithTag("own-pin-current").performTextClearance()
        onNodeWithTag("own-pin-current").performTextInput("111111")
        onNodeWithTag("own-pin-save").performClick()
        waitFor("own-pin-done")
        assertTrue(shop.unlock("cashier", "222222") && !shop.unlock("cashier", "111111"), "the lock screen opened on the cashier, whose PIN changed")
    }
}
