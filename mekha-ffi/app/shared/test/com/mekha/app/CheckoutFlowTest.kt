package com.mekha.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import com.mekha.ffi.MenuItem
import com.mekha.ffi.Role
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class CheckoutFlowTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    @Test
    fun aCashBillWithChangeThenAPromptPayBill() = runComposeUiTest {
        val dir = "${platformDataDir()}/checkoutflow-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setPin(Role.OWNER, "123456")
        shop.saveSettings(shop.settings().copy(serviceChargeBp = 500u, promptpayId = "0812345678"))
        shop.saveMenu(MenuItem("latte", "ลาเต้", 8500, null, null, true, 0), emptyList())

        setContent { App(secrets, FakeFiles()) }
        "123456".forEach { onNodeWithText(it.toString()).performClick() }
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("ลาเต้").assertExists() }.isSuccess }

        // Bill 1: 2 × ฿85 = ฿170, minus ฿10, plus 5% service on ฿160 = ฿168.00. Paid with ฿500 cash.
        val first = shop.cart(null).orderId
        onNodeWithTag("menu-ลาเต้").performClick()
        onNodeWithTag("menu-ลาเต้").performClick()
        onNodeWithTag("pay").performClick()
        onNodeWithTag("bill-total").assertTextEquals("฿178.50")
        onNodeWithTag("discount-row").performClick()
        onNodeWithText("฿").performClick()
        onNodeWithTag("discount-value").performTextInput("10")
        onNodeWithText("ใช้ส่วนลด").performClick()
        onNodeWithTag("bill-total").assertTextEquals("฿168.00")
        onNodeWithTag("confirm-cash").assertIsNotEnabled()
        onNodeWithText("500").performClick()
        onNodeWithTag("change").assertTextEquals("฿332.00")
        saveScreenshot(onRoot().captureToImage(), "p7-checkout-cash.png")
        onNodeWithTag("confirm-cash").performClick()
        onNodeWithTag("paid-total").assertTextEquals("฿168.00")
        onNodeWithTag("change-given").assertTextEquals("฿332.00")
        saveScreenshot(onRoot().captureToImage(), "p7-pay-success.png")
        val paid = shop.bill(first)
        assertEquals(listOf("paid", "cash", "completed"), listOf(paid.status, paid.payments.single().method, paid.payments.single().status))
        onNodeWithTag("new-bill").performClick()
        onNodeWithText("ยังไม่มีรายการ แตะเมนูหรือกรอกยอดเพื่อเริ่มบิล").assertExists()

        // Bill 2: PromptPay, confirmed after the slip.
        val second = shop.cart(null).orderId
        onNodeWithTag("menu-ลาเต้").performClick()
        onNodeWithTag("pay").performClick()
        onNodeWithTag("method-พร้อมเพย์").performClick()
        onNodeWithTag("open-promptpay").performClick()
        onNodeWithTag("promptpay-qr").assertExists()
        onNodeWithText("รอยืนยันจากแคชเชียร์").assertExists()
        saveScreenshot(onRoot().captureToImage(), "p7-checkout-promptpay.png")
        val pending = shop.bill(second).payments.single()
        assertEquals(listOf("promptpay", "pending", "8925"), listOf(pending.method, pending.status, pending.amountSatang.toString()))
        onNodeWithTag("confirm-promptpay").performClick()
        onNodeWithTag("paid-total").assertTextEquals("฿89.25")
        assertEquals("paid", shop.bill(second).status)
    }
}
