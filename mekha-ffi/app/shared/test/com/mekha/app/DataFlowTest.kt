package com.mekha.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.runComposeUiTest
import com.mekha.ffi.MenuItem
import com.mekha.ffi.Period
import com.mekha.ffi.Role
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import com.mekha.ffi.Target
import com.mekha.ffi.readTextFile
import com.mekha.ffi.writeTextFile
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DataFlowTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    @Test
    fun theOwnerExportsBacksUpRestoresAndWipes() = runComposeUiTest {
        val dir = "${platformDataDir()}/dataflow-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setFirstOwnerPin("123456")
        shop.saveMenu(MenuItem("latte", "ลาเต้เย็น", 8500, null, null, true, 0), emptyList())
        val bill = shop.cart(null).orderId
        shop.addMenuToCart(bill, "latte", emptyList(), 2u, null)
        shop.startCheckout(bill)
        shop.payCash(bill, Target.Remaining, "owner")
        val files = FakeFiles()
        fun unlock() {
            waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("1").assertExists() }.isSuccess }
            "123456".forEach { onNodeWithText(it.toString()).performClick() }
            waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("ตั้งค่า").assertExists() }.isSuccess }
        }

        setContent { App(secrets, files) }
        unlock()
        assertEquals(1, shop.backups(AppDirs.backups).size, "opening the app backs up once a day")

        onNodeWithText("ธุรกรรม").performClick()
        onNodeWithTag("row-" + shop.history(Period.Today, emptyList(), null, false).rows.single().id).performClick()
        onNodeWithTag("receipt").performClick()
        assertTrue(files.pdfs.single().second.contains("ลาเต้เย็น"), "the receipt is the bill's")

        onNodeWithText("ภาพรวม").performClick()
        onNodeWithTag("export-csv").performClick()
        val csv = readTextFile(files.shared.last())
        assertEquals(2, csv.trim().lines().size, "header and the one payment")

        onNodeWithText("ตั้งค่า").performClick()
        onNodeWithTag("lightning-report").performClick()
        onNodeWithTag("ln-csv").performClick()
        assertTrue(readTextFile(files.shared.last()).contains("จำนวนรายการ,0"))

        onNodeWithTag("menu-export").performScrollTo().performClick()
        onNodeWithTag("export-menu-only").performClick()
        val json = readTextFile(files.shared.last())
        files.nextPick = "$dir/other-shop.json".also { writeTextFile(it, json.replace("\"latte\"", "\"hot-latte\"").replace("ลาเต้เย็น", "ลาเต้ร้อน")) }
        onNodeWithTag("menu-import").performClick()
        onNodeWithTag("settings-status").assertTextEquals("นำเข้า 1 เมนู")
        assertEquals(listOf("ลาเต้ร้อน", "ลาเต้เย็น"), shop.menus().map { it.name }.sorted())

        onNodeWithTag("backup-now").performScrollTo().performClick()
        assertTrue(files.shared.last().startsWith(AppDirs.backups))
        shop.saveMenu(MenuItem("tea", "ชาไทย", 6000, null, null, true, 2), emptyList())
        onNodeWithTag("restore").performScrollTo().performClick()
        onNodeWithTag("backup-0").performClick()
        onAllNodesWithText("กู้คืน").let { it[it.fetchSemanticsNodes().size - 1] }.performClick()
        unlock()
        assertEquals(listOf("ลาเต้ร้อน", "ลาเต้เย็น"), shop.menus().map { it.name }.sorted(), "the tea added after the backup is gone")

        onNodeWithText("ตั้งค่า").performClick()
        onNodeWithTag("wipe").performScrollTo().performClick()
        onNodeWithTag("wipe-pin").performTextInput("000000")
        onNodeWithTag("wipe-word").performTextInput("ล้างข้อมูล")
        onNodeWithTag("wipe-go").performClick()
        onNodeWithTag("wipe-error", useUnmergedTree = true).assertTextEquals("PIN เจ้าของร้านไม่ถูกต้อง")
        assertEquals(2, shop.menus().size, "a wrong PIN wipes nothing")
        onNodeWithTag("wipe-pin").performTextClearance()
        onNodeWithTag("wipe-pin").performTextInput("123456")
        saveScreenshot(onAllNodes(isRoot()).let { it[it.fetchSemanticsNodes().size - 1] }.captureToImage(), "p7-wipe-dialog.png")
        onNodeWithTag("wipe-go").performClick()
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("ตั้ง PIN เจ้าของร้าน").assertExists() }.isSuccess }
        assertTrue(shop.menus().isEmpty() && shop.history(Period.Today, emptyList(), null, true).rows.isEmpty())
        assertTrue(shop.backups(AppDirs.backups).size >= 3, "the wiped shop is still in a backup")
        saveScreenshot(onRoot().captureToImage(), "p7-after-wipe.png")
    }
}
