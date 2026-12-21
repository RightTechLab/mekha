package com.mekha.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.runComposeUiTest
import com.mekha.ffi.MenuItem
import com.mekha.ffi.Period
import com.mekha.ffi.Plan
import com.mekha.ffi.Role
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import com.mekha.ffi.Target
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

private val isRow = SemanticsMatcher("a transaction row") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("row-") == true }

@OptIn(ExperimentalTestApi::class)
class TransactionsFlowTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    @Test
    fun aCashierVoidsASplitBillWithTheOwnersPin() = runComposeUiTest {
        val dir = "${platformDataDir()}/transactionsflow-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setFirstOwnerPin("123456")
        shop.resetStaffPin(com.mekha.ffi.OwnerKey("owner", "123456"), "cashier", "111111")
        shop.saveSettings(shop.settings().copy(promptpayId = "0812345678"))
        shop.saveMenu(MenuItem("latte", "ลาเต้", 8500, null, null, true, 0), emptyList())
        fun bill(quantity: UInt): String {
            val id = shop.cart(null).orderId
            shop.addMenuToCart(id, "latte", emptyList(), quantity, null)
            shop.startCheckout(id)
            return id
        }
        val two = bill(2u)
        shop.payCash(two, Target.Remaining, "cashier")
        val split = bill(1u)
        shop.setSplit(split, Plan.Equal(2u))
        shop.payCash(split, Target.Person(0u), "cashier")
        val qr = shop.openPromptpay(split, Target.Person(1u), "cashier").payments.last().id
        shop.confirmPayment(qr)
        val parked = bill(1u)
        shop.openPromptpay(parked, Target.Remaining, "cashier")

        setContent { App(secrets, FakeFiles()) }
        "111111".forEach { onNodeWithText(it.toString()).performClick() }
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("ธุรกรรม").assertExists() }.isSuccess }
        onNodeWithText("ธุรกรรม").performClick()

        onNodeWithTag("net").assertTextEquals("฿255.00")
        onNodeWithTag("bill-count").assertTextEquals("2")
        assertEquals(4, onAllNodes(isRow).fetchSemanticsNodes().size, "two bills, one split in two, and one waiting")
        onNodeWithTag("filter-promptpay").performClick()
        onNodeWithTag("net").assertTextEquals("฿42.50")
        onNodeWithText("ทุกวิธี").performClick()

        onNodeWithTag("row-$qr").performClick()
        onNodeWithTag("history-qr").assertExists()
        onNodeWithTag("void").performClick()
        onNodeWithTag("confirm-void").assertIsNotEnabled()
        onNodeWithText("ลูกค้ายกเลิก").performClick()
        onNodeWithTag("void-detail").performTextInput("คืนเงินสดครบ")
        onNodeWithTag("owner-pin").performTextInput("000000")
        onNodeWithTag("confirm-void").performClick()
        onNodeWithTag("void-error", useUnmergedTree = true).assertTextEquals("PIN เจ้าของร้านไม่ถูกต้อง")
        assertEquals("paid", shop.bill(split).status, "a wrong PIN changes nothing")
        onNodeWithTag("owner-pin").performTextClearance()
        onNodeWithTag("owner-pin").performTextInput("123456")
        saveScreenshot(onAllNodes(isRoot())[1].captureToImage(), "p7-void-dialog.png")
        onNodeWithTag("confirm-void").performClick()

        onNodeWithTag("net").assertTextEquals("฿170.00")
        onNodeWithTag("bill-count").assertTextEquals("1")
        onNodeWithTag("void-count").assertTextEquals("1")
        assertEquals(2, onAllNodes(isRow).fetchSemanticsNodes().size, "voided rows hide until asked for")
        onNodeWithTag("show-voided").performClick()
        onNodeWithTag("row-$qr").performClick()
        onNodeWithTag("voided-by").assertTextContains("แคชเชียร์ · ", substring = true)
        onNodeWithText("ลูกค้ายกเลิก · คืนเงินสดครบ").assertExists()
        saveScreenshot(onRoot().captureToImage(), "p7-transactions.png")
        val day = shop.history(Period.Today, emptyList(), null, true)
        assertEquals(listOf("voided", "voided"), day.rows.filter { it.orderId == split }.map { it.status })

        val waiting = shop.history(Period.Today, emptyList(), null, false).rows.single { it.status == "pending" }
        onNodeWithTag("row-${waiting.id}").performClick()
        onNodeWithTag("open-from-history").performClick()
        onNodeWithTag("promptpay-qr").assertExists()
    }
}
