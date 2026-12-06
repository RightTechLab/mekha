package com.mekha.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.mekha.ffi.MenuItem
import com.mekha.ffi.Period
import com.mekha.ffi.Plan
import com.mekha.ffi.Role
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import com.mekha.ffi.Target
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/** Walks the split and void screens on phones narrower than the 412dp the phone designs are drawn at, and fails
 *  when anything runs past the screen edge or a text is cut. 7.7 found these screens overflow on an iPhone 13 Pro. */
@OptIn(ExperimentalTestApi::class)
class NarrowPhoneTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    private val failed = mutableListOf<String>()

    private fun label(n: SemanticsNode) =
        n.config.getOrNull(SemanticsProperties.TestTag) ?: n.config.getOrNull(SemanticsProperties.Text)?.joinToString() ?: "node ${n.id}"

    /** Nodes past the screen edge, texts squeezed to nothing, short labels that wrap, and buttons under 40dp high
     *  (the tests run at 2x). What a scrolling row or column holds may run past.
     *  (TextLayoutResult.hasVisualOverflow is true for most Thai lines, whose marks rise above the line box.) */
    private fun overflow(n: SemanticsNode, screen: Float, out: MutableList<String>, height: Float = Float.MAX_VALUE) {
        val x = n.positionInWindow.x
        val y = n.positionInWindow.y
        if (x < -1f || x + n.size.width > screen + 1f) out += "${label(n)} spans ${x.toInt()}..${(x + n.size.width).toInt()} of ${screen.toInt()}px"
        if (n.config.getOrNull(SemanticsActions.OnClick) != null && n.config.getOrNull(SemanticsProperties.EditableText) == null && n.size.height in 1..79) out += "${label(n)} is ${n.size.height / 2}dp high, too small to tap"
        if (y < -1f || y + n.size.height > height + 1f) out += "${label(n)} spans ${y.toInt()}..${(y + n.size.height).toInt()} of ${height.toInt()}px high"
        val layouts = mutableListOf<TextLayoutResult>()
        n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        layouts.firstOrNull()?.let { t ->
            if (n.size.width < 1 || n.size.height < 1) out += "${label(n)} is squeezed to nothing"
            else if (t.size.height > n.size.height + 1) out += "${label(n)} is cut to ${n.size.height} of ${t.size.height}px high"
            else if (t.lineCount > 1 && t.layoutInput.text.length <= 20) out += "${label(n)} wraps to ${t.lineCount} lines"
        }
        if (n.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) == null && n.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) == null) n.children.forEach { overflow(it, screen, out, height) }
    }

    private fun ComposeUiTest.step(prefix: String, screen: Float, name: String, action: ComposeUiTest.() -> Unit) {
        runCatching { action() }.onFailure { failed += "$name: ${it.message?.lineSequence()?.take(2)?.joinToString(" ")}" }
        waitForIdle()
        val roots = onAllNodes(isRoot(), useUnmergedTree = true)
        val found = mutableListOf<String>()
        roots.fetchSemanticsNodes().forEach { overflow(it, screen, found) }
        failed += found.distinct().map { "$name: $it" }
        saveScreenshot(roots[roots.fetchSemanticsNodes().size - 1].captureToImage(), "$prefix-$name.png")
    }

    /** The PIN screen inside the safe area: iPhone 13 Pro (844pt less 47 and 34) and iPhone SE (667pt less 20). */
    @Test
    fun pinScreenAt390x763pt() = pinScreen(390, 763)

    @Test
    fun pinScreenAt375x647pt() = pinScreen(375, 647)

    private fun pinScreen(widthPt: Int, heightPt: Int) = runSkikoComposeUiTest(size = Size(widthPt * 2f, heightPt * 2f), density = Density(2f)) {
        val dir = "${platformDataDir()}/narrow-pin-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setPin(Role.OWNER, "123456")
        shop.setPin(Role.CASHIER, "654321")
        setContent { App(secrets, FakeFiles()) }
        waitForIdle()
        val found = mutableListOf<String>()
        onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach { overflow(it, widthPt * 2f, found, heightPt * 2f) }
        saveScreenshot(onAllNodes(isRoot())[0].captureToImage(), "pin-${widthPt}x$heightPt.png")
        assertTrue(found.isEmpty(), "PIN screen at ${widthPt}x${heightPt}pt:\n" + found.distinct().joinToString("\n"))
    }

    /** The till's typed-amount tab inside the same safe areas. */
    @Test
    fun keypadAt390x763pt() = keypad(390, 763)

    @Test
    fun keypadAt375x647pt() = keypad(375, 647)

    private fun keypad(widthPt: Int, heightPt: Int) = runSkikoComposeUiTest(size = Size(widthPt * 2f, heightPt * 2f), density = Density(2f)) {
        val dir = "${platformDataDir()}/narrow-keypad-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setPin(Role.OWNER, "123456")
        shop.saveSettings(shop.settings().copy(tablesEnabled = true, tableCount = 4u))
        setContent { App(secrets, FakeFiles()) }
        "123456".forEach { onNodeWithText(it.toString()).performClick() }
        waitForIdle()
        onNodeWithText("กรอกยอด").performClick()
        "125".forEach { onNodeWithText(it.toString()).performClick() }
        onNodeWithText("เพิ่มลงตะกร้า").performClick()
        "45".forEach { onNodeWithText(it.toString()).performClick() }
        waitForIdle()
        val found = mutableListOf<String>()
        onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach { overflow(it, widthPt * 2f, found, heightPt * 2f) }
        saveScreenshot(onAllNodes(isRoot())[0].captureToImage(), "keypad-${widthPt}x$heightPt.png")
        assertTrue(found.isEmpty(), "keypad at ${widthPt}x${heightPt}pt:\n" + found.distinct().joinToString("\n"))
        kotlin.test.assertEquals(12500L, shop.cart(null).subtotalSatang, "the typed amount reached the cart")
    }

    @Test
    fun splitAndVoidAt390pt() = splitAndVoid(390)

    @Test
    fun splitAndVoidAt375pt() = splitAndVoid(375)

    private fun splitAndVoid(widthPt: Int) = runSkikoComposeUiTest(size = Size(widthPt * 2f, 1688f), density = Density(2f)) {
        val prefix = "w$widthPt"
        val screen = widthPt * 2f
        val dir = "${platformDataDir()}/narrow-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setPin(Role.OWNER, "123456")
        shop.saveSettings(shop.settings().copy(promptpayId = "0812345678", lightningAddress = "kritta@walletofsatoshi.com"))
        shop.saveMenu(MenuItem("matcha", "มัทฉะลาเต้เย็น", 50000, "drink", null, true, 0), emptyList())
        shop.saveMenu(MenuItem("cocoa", "โกโก้ปั่น", 100, "drink", null, true, 1), emptyList())
        val paid = shop.cart(null).orderId
        shop.addMenuToCart(paid, "matcha", emptyList(), 2u, null)
        shop.startCheckout(paid)
        shop.setSplit(paid, Plan.Equal(2u))
        shop.payCash(paid, Target.Person(0u), Role.OWNER)
        shop.payCash(paid, Target.Person(1u), Role.OWNER)

        setContent { App(secrets, FakeFiles()) }
        "123456".forEach { onNodeWithText(it.toString()).performClick() }
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithTag("menu-มัทฉะลาเต้เย็น").assertExists() }.isSuccess }
        onNodeWithTag("menu-มัทฉะลาเต้เย็น").performClick()
        onNodeWithTag("menu-โกโก้ปั่น").performClick()
        step(prefix, screen, "1-checkout") { onNodeWithTag("pay").performClick() }
        step(prefix, screen, "2-bill") { onNodeWithText("ดูรายการ").performClick() }
        step(prefix, screen, "3-split-equal") { onNodeWithTag("split").performClick() }
        step(prefix, screen, "4-three-people") { onNodeWithContentDescription("เพิ่มคน").performClick() }
        step(prefix, screen, "5-person-1") { onNodeWithTag("person-1").performClick() }
        step(prefix, screen, "6-person-1-paid") { onNodeWithText("พอดี").performClick(); onNodeWithTag("confirm-cash").performClick() }
        step(prefix, screen, "7-by-items") { onNodeWithText("ตามรายการ").performClick() }
        step(prefix, screen, "8-transactions") { onNodeWithTag("back").performClick(); onNodeWithText("ธุรกรรม").performClick() }
        step(prefix, screen, "9-detail") { onNodeWithTag("row-" + shop.history(Period.Today, emptyList(), false).rows.first { it.orderId == paid }.id).performClick() }
        step(prefix, screen, "10-void") { onNodeWithTag("void").performClick() }
        step(prefix, screen, "11-void-filled") { onNodeWithText("ลูกค้ายกเลิก").performClick() }
        assertTrue(failed.isEmpty(), "at ${widthPt}pt:\n" + failed.joinToString("\n"))
    }
}
