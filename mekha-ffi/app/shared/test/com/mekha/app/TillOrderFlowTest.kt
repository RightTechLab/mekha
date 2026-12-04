package com.mekha.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.mekha.ffi.MenuItem
import com.mekha.ffi.Role
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TillOrderFlowTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    private fun SemanticsNodeInteraction.left() = getBoundsInRoot().left
    private fun SemanticsNodeInteraction.top() = getBoundsInRoot().top

    @Test
    fun theTillSearchesAndFollowsTheCategoryOrderTheOwnerDrags() = runComposeUiTest {
        val dir = "${platformDataDir()}/tillorder-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setPin(Role.OWNER, "123456")
        shop.saveMenu(MenuItem("latte", "ลาเต้เย็น", 8500, "กาแฟ", null, true, 0), emptyList())
        shop.saveMenu(MenuItem("americano", "อเมริกาโน่", 6500, "กาแฟ", null, true, 1), emptyList())
        shop.saveMenu(MenuItem("croissant", "ครัวซองต์เนยสด", 6000, "ขนม", null, true, 0), emptyList())

        setContent { App(secrets, FakeFiles()) }
        "123456".forEach { onNodeWithText(it.toString()).performClick() }
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithTag("search").assertExists() }.isSuccess }

        onNodeWithTag("search").performClick()
        onNodeWithTag("search-field").performTextInput("ครัว")
        onNodeWithTag("menu-ครัวซองต์เนยสด").assertExists()
        onNodeWithTag("menu-ลาเต้เย็น").assertDoesNotExist()
        onNodeWithTag("search-field").performTextClearance()
        onNodeWithTag("search-field").performTextInput("ชาเขียว")
        onNodeWithText("ไม่พบเมนูที่มีคำว่า \"ชาเขียว\"").assertExists()
        onNodeWithTag("search-close").performClick()
        onNodeWithTag("menu-ลาเต้เย็น").assertExists()
        assertTrue(onNodeWithText("กาแฟ").left() < onNodeWithText("ขนม").left(), "กาแฟ was made first")

        onAllNodesWithText("เมนู")[0].performClick()
        onNodeWithTag("grip-ขนม", useUnmergedTree = true).performTouchInput {
            down(center)
            repeat(12) { moveBy(Offset(0f, -10.dp.toPx())) }
            up()
        }
        assertEquals(listOf("ขนม", "กาแฟ"), shop.categories().map { it.name })
        saveScreenshot(onRoot().captureToImage(), "p7-menu-reordered.png")

        onAllNodesWithText("ขาย")[0].performClick()
        saveScreenshot(onRoot().captureToImage(), "p7-till-reordered.png")
        assertTrue(onNodeWithText("ขนม").left() < onNodeWithText("กาแฟ").left(), "the till's pills follow the new order: ขนม at ${onNodeWithText("ขนม").left()}, กาแฟ at ${onNodeWithText("กาแฟ").left()}")
        assertTrue(onNodeWithTag("menu-ครัวซองต์เนยสด").top() <= onNodeWithTag("menu-ลาเต้เย็น").top() &&
            onNodeWithTag("menu-ครัวซองต์เนยสด").left() < onNodeWithTag("menu-ลาเต้เย็น").left(), "and so do the cards")
    }
}
