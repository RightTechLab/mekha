package com.mekha.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class MenuFlowTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    @Test
    fun theOwnerBuildsAMenuWithOptions() = runComposeUiTest {
        val dir = "${platformDataDir()}/menuflow-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        setContent { App(secrets, FakeFiles()) }
        fun type(pin: String) { pin.forEach { onNodeWithText(it.toString()).performClick() }; waitForIdle() }
        type("123456"); type("123456")
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("ตะกร้า").assertExists() }.isSuccess }

        onAllNodesWithText("เมนู")[0].performClick()
        onNodeWithText("ยังไม่มีเมนู กด เมนูใหม่ เพื่อเริ่มสร้าง").assertExists()
        onNodeWithText("เมนูใหม่").assertIsEnabled()
        onNodeWithText("เพิ่มหมวด").performClick()
        onNodeWithTag("dialog-name").performTextInput("กาแฟ")
        onNodeWithText("เพิ่ม").performClick()
        onNodeWithText("หมวดนี้ยังไม่มีเมนู").assertExists()

        onNodeWithText("เมนูใหม่").performClick()
        onNodeWithTag("menu-name").performTextInput("ลาเต้")
        onNodeWithTag("menu-price").performTextInput("70")
        onNodeWithText("เพิ่มกลุ่มตัวเลือก").performClick()
        onNodeWithTag("group-name").performTextInput("นม")
        onNodeWithText("บังคับเลือก").performClick()
        onNodeWithText("เพิ่มตัวเลือก").performClick()
        onNodeWithTag("choice-name-0").performTextInput("นมสด")
        onNodeWithText("เพิ่มตัวเลือก").performClick()
        onNodeWithTag("choice-name-1").performTextInput("นมโอ๊ต")
        onNodeWithTag("choice-price-1").performTextInput("15")
        saveScreenshot(onAllNodes(isRoot())[1].captureToImage(), "p7-menu-group-dialog.png")
        onNodeWithText("ตกลง").performClick()
        onNodeWithText("นมสด · นมโอ๊ต +฿15").assertExists()
        onNodeWithText("บันทึก").performClick()
        onNodeWithText("บันทึกแล้ว").assertExists()
        onNodeWithText("ON · ขายอยู่").assertExists()
        saveScreenshot(onRoot().captureToImage(), "p7-menu-saved.png")

        onNodeWithTag("available-ลาเต้").performClick()
        onNodeWithText("OFF · ซ่อนจากหน้าขาย").assertExists()

        val shop = Shop.open("$dir/mekha.db", secrets)
        val latte = shop.menus().single()
        assertEquals(listOf("ลาเต้", "7000", "false", "กาแฟ"), listOf(latte.name, latte.priceSatang.toString(), latte.available.toString(), latte.category))
        val milk = shop.menuOptions(latte.id).single()
        assertEquals(listOf("นม", "true"), listOf(milk.name, milk.required.toString()))
        assertEquals(listOf("นมสด" to 0L, "นมโอ๊ต" to 1500L), milk.items.map { it.name to it.priceDeltaSatang })

        onNodeWithContentDescription("ลบเมนู").performClick()
        onNodeWithText("ลบเมนู").performClick()
        onNodeWithText("หมวดนี้ยังไม่มีเมนู").assertExists()
        assertEquals(0, shop.menus().size)
    }
}
