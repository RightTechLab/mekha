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

    /** Nodes past the screen edge, texts squeezed to nothing, and short labels that wrap. Scrolling rows may run past.
     *  (TextLayoutResult.hasVisualOverflow is true for most Thai lines, whose marks rise above the line box.) */
    private fun overflow(n: SemanticsNode, screen: Float, out: MutableList<String>) {
        val x = n.positionInWindow.x
        if (x < -1f || x + n.size.width > screen + 1f) out += "${label(n)} spans ${x.toInt()}..${(x + n.size.width).toInt()} of ${screen.toInt()}px"
        val layouts = mutableListOf<TextLayoutResult>()
        n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        layouts.firstOrNull()?.let { t ->
            if (n.size.width < 1) out += "${label(n)} is squeezed to nothing"
            else if (t.lineCount > 1 && t.layoutInput.text.length <= 20) out += "${label(n)} wraps to ${t.lineCount} lines"
        }
        if (n.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) == null) n.children.forEach { overflow(it, screen, out) }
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
