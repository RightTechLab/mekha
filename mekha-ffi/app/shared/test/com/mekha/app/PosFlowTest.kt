package com.mekha.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import com.mekha.ffi.Category
import com.mekha.ffi.MenuItem
import com.mekha.ffi.OptionChoice
import com.mekha.ffi.OptionGroup
import com.mekha.ffi.Role
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class PosFlowTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    @Test
    fun aCashierRingsUpMenusAndATypedAmount() = runComposeUiTest {
        val dir = "${platformDataDir()}/posflow-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setFirstOwnerPin("123456")
        shop.resetStaffPin(com.mekha.ffi.OwnerKey("owner", "123456"), "cashier", "222222")
        shop.saveCategory(Category("c1", "กาแฟ", null, 0))
        shop.saveMenu(MenuItem("americano", "อเมริกาโน่", 6000, "กาแฟ", null, true, 0), emptyList())
        val size = OptionGroup("size", "ขนาด", true, false, listOf(OptionChoice("s16", "16 ออนซ์", 0), OptionChoice("s22", "22 ออนซ์", 1500)))
        shop.saveMenu(MenuItem("latte", "ลาเต้", 7000, "กาแฟ", null, true, 1), listOf(size))
        shop.saveMenu(MenuItem("off", "มอคค่า", 8000, "กาแฟ", null, false, 2), emptyList())

        setContent { App(secrets, FakeFiles()) }
        "222222".forEach { onNodeWithText(it.toString()).performClick() }
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("อเมริกาโน่").assertExists() }.isSuccess }
        onNodeWithText("มอคค่า").assertDoesNotExist()

        onNodeWithText("อเมริกาโน่").performClick()
        onNodeWithText("ลาเต้").performClick()
        onNodeWithTag("add-to-cart").assertIsNotEnabled()
        onNodeWithText("22 ออนซ์").performClick()
        onNodeWithContentDescription("เพิ่มจำนวน").performClick()
        onNodeWithText("฿170").assertExists()
        saveScreenshot(onAllNodes(isRoot())[1].captureToImage(), "p7-pos-options.png")
        onNodeWithTag("add-to-cart").performClick()

        onNodeWithText("กรอกยอด").performClick()
        listOf("4", "0").forEach { onNodeWithText(it).performClick() }
        onNodeWithTag("keypad-note").performTextInput("ค่าส่ง Grab")
        onNodeWithText("เพิ่มลงตะกร้า").performClick()
        onNodeWithText("ยอดกรอกเอง").assertExists()
        onAllNodesWithText("฿270.00").assertCountEquals(2)
        saveScreenshot(onRoot().captureToImage(), "p7-pos-keypad.png")

        onNodeWithText("อเมริกาโน่").performClick()
        onNodeWithContentDescription("ลดจำนวน อเมริกาโน่").performClick()
        onAllNodesWithText("฿210.00").assertCountEquals(2)

        val cart = shop.cart(null)
        assertEquals(listOf("ลาเต้" to 17000L, "ยอดกรอกเอง" to 4000L), cart.lines.map { it.name to it.totalSatang })
        assertEquals("ค่าส่ง Grab", cart.lines[1].note)
        onNodeWithTag("pay").performClick()
        onNodeWithText("ยืนยันรับเงิน").assertExists()
    }
}
