package com.mekha.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import com.mekha.ffi.ThemeMode
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SettingsFlowTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    @Test
    fun theOwnerConfiguresTheShop() = runComposeUiTest {
        val dir = "${platformDataDir()}/settingsflow-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        setContent { App(secrets, FakeFiles()) }
        fun type(pin: String) { pin.forEach { onNodeWithText(it.toString()).performClick() }; waitForIdle() }
        fun saved() = waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("บันทึกแล้ว").assertExists() }.isSuccess }
        type("123456"); type("123456")
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("ตะกร้า").assertExists() }.isSuccess }
        onAllNodesWithText("ตั้งค่า")[0].performClick()

        onNodeWithTag("shop-name").performTextClearance()
        onNodeWithTag("shop-name").performTextInput("บ้านเมฆ คาเฟ่")
        onNodeWithTag("tax-id").performTextInput("0105561234567")
        saved()
        onNodeWithTag("promptpay").performTextInput("12345")
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("PromptPay ID ต้องเป็นเบอร์มือถือ เลข 13 หลัก หรือ e-wallet 15 หลัก").assertExists() }.isSuccess }
        onNodeWithTag("promptpay").performTextClearance()
        onNodeWithTag("promptpay").performTextInput("081-234-5678")
        saved()
        onNodeWithText("แยก").performClick()
        onNodeWithTag("service-on").performClick()
        onNodeWithTag("tables-on").performClick()
        onNodeWithContentDescription("ลดโต๊ะ").performClick()
        saved()
        onNodeWithTag("manage-staff").performScrollTo().performClick()
        onNodeWithTag("staff-owner-pin").performTextInput("123456")
        onNodeWithTag("staff-owner-go").performClick()
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithTag("reset-pin-แคชเชียร์").assertExists() }.isSuccess }
        onNodeWithText("แคชเชียร์ · ยังไม่มี PIN").assertExists()
        onNodeWithTag("reset-pin-แคชเชียร์").performClick()
        onNodeWithTag("pin-first").performTextInput("222222")
        onNodeWithTag("pin-second").performTextInput("222222")
        onNodeWithText("บันทึก PIN").performClick()
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("แคชเชียร์ · ใช้งานอยู่").assertExists() }.isSuccess }
        onNodeWithTag("staff-close").performClick()
        saveScreenshot(onRoot().captureToImage(), "p7-settings.png")

        val shop = Shop.open("$dir/mekha.db", secrets)
        val s = shop.settings()
        assertEquals("บ้านเมฆ คาเฟ่", s.shopName)
        assertEquals("0105561234567", s.taxId)
        assertEquals("081-234-5678", s.promptpayId)
        assertEquals(listOf(700u, 1000u), listOf(s.vatBp, s.serviceChargeBp))
        assertEquals(false, s.vatIncluded)
        assertEquals(true, s.tablesEnabled)
        assertEquals(5u, s.tableCount)
        assertTrue(shop.unlock("cashier", "222222"))
    }

    @Test
    fun theOwnerSwitchesThemeBetweenDarkAndLight() = runComposeUiTest {
        val dir = "${platformDataDir()}/themeflow-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        setContent { App(secrets, FakeFiles()) }
        fun type(pin: String) { pin.forEach { onNodeWithText(it.toString()).performClick() }; waitForIdle() }
        type("123456"); type("123456")
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("ตะกร้า").assertExists() }.isSuccess }
        onAllNodesWithText("ตั้งค่า")[0].performClick()
        waitForIdle()

        assertEquals(ThemeMode.DARK, Shop.open("$dir/mekha.db", secrets).theme())

        onNodeWithText("สว่าง").performClick()
        waitForIdle()
        assertEquals(ThemeMode.LIGHT, Shop.open("$dir/mekha.db", secrets).theme())
        saveScreenshot(onRoot().captureToImage(), "p7-settings-light.png")

        onAllNodesWithText("ขาย")[0].performClick()
        waitForIdle()
        saveScreenshot(onRoot().captureToImage(), "p7-pos-light.png")

        onAllNodesWithText("ตั้งค่า")[0].performClick()
        waitForIdle()

        onNodeWithText("ตามเครื่อง").performClick()
        waitForIdle()
        assertEquals(ThemeMode.SYSTEM, Shop.open("$dir/mekha.db", secrets).theme())

        onNodeWithText("มืด").performClick()
        waitForIdle()
        assertEquals(ThemeMode.DARK, Shop.open("$dir/mekha.db", secrets).theme())
    }
}
