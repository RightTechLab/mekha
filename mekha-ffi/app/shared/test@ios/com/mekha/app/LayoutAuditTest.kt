package com.mekha.app

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import com.mekha.ffi.MenuItem
import com.mekha.ffi.Period
import com.mekha.ffi.Role
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import com.mekha.ffi.ThemeMode
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Automated layout audit across phone, zoomed/SE, older large-font iPhone, extreme accessibility
 * fontScale, and iPad viewports. Walks every rendered Text node on every major screen and fails
 * immediately if any text is vertically or horizontally clipped, silently truncated, or if bottom
 * navigation labels wrap or overlap.
 */
@OptIn(ExperimentalTestApi::class)
class LayoutAuditTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    private data class Profile(
        val name: String,
        val widthPt: Int,
        val heightPt: Int,
        val fontScale: Float,
        val saveShots: Boolean = false,
    )

    private fun setupPopulatedShop(tag: String): Triple<String, MemorySecrets, Shop> {
        val dir = "${platformDataDir()}/audit-$tag-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        makeDir(AppDirs.backups)
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setFirstOwnerPin("123456")
        shop.resetStaffPin(com.mekha.ffi.OwnerKey("owner", "123456"), "cashier", "654321")
        shop.setTheme(ThemeMode.LIGHT)
        shop.saveSettings(
            shop.settings().copy(
                shopName = "ร้านเมฆา คาเฟ่",
                promptpayId = "0812345678",
                tablesEnabled = true,
                tableCount = 4u,
            ),
        )
        shop.saveMenu(MenuItem("m1", "Coffee cookies", 4500, null, null, true, 0), emptyList())
        shop.saveMenu(MenuItem("m2", "Vanilla cookies", 4500, null, null, true, 1), emptyList())
        shop.saveMenu(MenuItem("m3", "ข้าวผัดมันเนื้อ", 24900, null, null, true, 2), emptyList())
        shop.saveMenu(MenuItem("m4", "โปร คุ้กกี้ 3 ถุง 120 บาท", 12000, null, null, true, 3), emptyList())
        return Triple(dir, secrets, shop)
    }

    private fun textLayoutOf(node: SemanticsNode): TextLayoutResult? {
        val out = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
        return out.firstOrNull()
    }

    private fun collectNodes(node: SemanticsNode, acc: MutableList<SemanticsNode>) {
        acc += node
        node.children.forEach { collectNodes(it, acc) }
    }

    private fun ComposeUiTest.auditScreen(profile: Profile, screen: String, checkNavBar: Boolean = false) {
        waitForIdle()
        val roots = onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()
        val topRoot = roots.last()
        val all = mutableListOf<SemanticsNode>()
        collectNodes(topRoot, all)

        val failures = mutableListOf<String>()
        for (node in all) {
            // Skip editable text fields (horizontal scrolling cursor content is normal).
            if (node.config.getOrNull(SemanticsProperties.EditableText) != null) continue
            val texts = node.config.getOrNull(SemanticsProperties.Text) ?: continue
            val raw = texts.joinToString("") { it.text }.trim()
            if (raw.isEmpty()) continue
            val layout = textLayoutOf(node) ?: continue

            val w = node.size.width
            val h = node.size.height
            if (w <= 0 || h <= 0) {
                failures += "'$raw' squeezed to ${w}x${h}px"
                continue
            }
            if (layout.size.height > h + 2) {
                failures += "'$raw' vertically clipped: text=${layout.size.height}px > box=${h}px"
            }
            if (layout.size.width > w + 2) {
                failures += "'$raw' horizontally clipped: text=${layout.size.width}px > box=${w}px"
            }
            val allowsEllipsis = layout.layoutInput.overflow == TextOverflow.Ellipsis
            if (!allowsEllipsis && layout.didOverflowHeight) {
                failures += "'$raw' vertical text overflow (didOverflowHeight=true, lines=${layout.lineCount})"
            }
            val lastLine = (layout.lineCount - 1).coerceAtLeast(0)
            val trimmedLen = layout.layoutInput.text.trimEnd().length
            val visibleEnd = layout.getLineEnd(lastLine, visibleEnd = true)
            if (!allowsEllipsis && visibleEnd < trimmedLen && !layout.isLineEllipsized(lastLine)) {
                failures += "'$raw' silently truncated ($visibleEnd of $trimmedLen chars visible, box=${w}x${h}px, text=${layout.size.width}x${layout.size.height}px)"
            }
        }

        if (checkNavBar && profile.widthPt < 840) {
            val navLabels = listOf("ขาย", "เมนู", "ธุรกรรม", "ภาพรวม", "ตั้งค่า")
            val navNodes = navLabels.mapNotNull { label ->
                all.lastOrNull { n ->
                    n.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text } == label
                }?.let { label to it }
            }
            if (navNodes.size == navLabels.size) {
                val sorted = navNodes.sortedBy { it.second.boundsInRoot.left }
                for ((label, node) in sorted) {
                    val layout = textLayoutOf(node)
                    if (layout != null && layout.lineCount > 1) {
                        failures += "Nav label '$label' wrapped to ${layout.lineCount} lines"
                    }
                    if (node.boundsInRoot.left < -1f || node.boundsInRoot.right > profile.widthPt * 2f + 1f) {
                        failures += "Nav label '$label' out of viewport bounds: ${node.boundsInRoot}"
                    }
                }
                for (i in 0 until sorted.lastIndex) {
                    val a = sorted[i]
                    val b = sorted[i + 1]
                    if (a.second.boundsInRoot.right > b.second.boundsInRoot.left + 1f) {
                        failures += "Nav labels '${a.first}' and '${b.first}' overlap (${a.second.boundsInRoot.right} > ${b.second.boundsInRoot.left})"
                    }
                }
            }
        }

        if (profile.saveShots) {
            val shotRoots = onAllNodes(isRoot())
            val count = shotRoots.fetchSemanticsNodes().size
            saveScreenshot(shotRoots[count - 1].captureToImage(), "audit-${profile.name}-$screen.png")
        }

        assertTrue(
            failures.isEmpty(),
            "[${profile.name} ${profile.widthPt}x${profile.heightPt}@${profile.fontScale}x :: $screen] Layout issues:\n" +
                failures.joinToString("\n") { "  - $it" },
        )
    }

    private fun runAuditFor(profile: Profile) = runSkikoComposeUiTest(
        size = Size(profile.widthPt * 2f, profile.heightPt * 2f),
        density = Density(density = 2f, fontScale = profile.fontScale),
    ) {
        val phone = profile.widthPt < 840
        val (_, secrets, shop) = setupPopulatedShop(profile.name)
        setContent { App(secrets, FakeFiles()) }

        // 1. PIN screen (with Cashier/Owner switch)
        auditScreen(profile, "1-pin")
        onNodeWithText("เจ้าของร้าน").performClick()
        waitForIdle()
        "123456".forEach { onNodeWithText(it.toString()).performClick() }
        waitForIdle()

        // 2. POS menu grid
        auditScreen(profile, "2-pos-menu", checkNavBar = true)
        onNodeWithTag("menu-Coffee cookies").performClick()
        onNodeWithTag("menu-Vanilla cookies").performClick()
        waitForIdle()
        auditScreen(profile, "2b-pos-cart-filled", checkNavBar = true)

        // 3. POS keypad
        onNodeWithText("กรอกยอด").performClick()
        waitForIdle()
        "98765".forEach { onAllNodesWithText(it.toString())[0].performClick() }
        waitForIdle()
        auditScreen(profile, "3-pos-keypad", checkNavBar = true)

        // 4. Checkout (cash + split + complete sale so Transactions & Dashboard have data)
        onNodeWithTag("pay").performClick()
        waitForIdle()
        auditScreen(profile, "4-checkout-cash")

        if (phone) {
            onNodeWithText("ดูรายการ").performClick()
            waitForIdle()
            auditScreen(profile, "4b-checkout-bill-sheet")
        }
        onNodeWithTag("split").performClick()
        waitForIdle()
        auditScreen(profile, "4c-checkout-split")

        onNodeWithText("ไม่แบ่ง จ่ายทั้งบิล").performClick()
        waitForIdle()
        onNodeWithText("พอดี").performClick()
        waitForIdle()
        onNodeWithTag("confirm-cash").performClick()
        waitForIdle()
        auditScreen(profile, "5-pay-success")

        onNodeWithTag("new-bill").performClick()
        waitForIdle()

        // 6. Transactions screen (including the summary tiles that clipped in screenshots)
        onNodeWithText("ธุรกรรม").performClick()
        waitForIdle()
        auditScreen(profile, "6-transactions", checkNavBar = true)
        val firstRow = shop.history(Period.Today, emptyList(), null, false).rows.first()
        onNodeWithTag("row-${firstRow.id}").performClick()
        waitForIdle()
        auditScreen(profile, "6b-transaction-detail")
        if (phone) {
            onNodeWithTag("close-sheet").performClick()
            waitForIdle()
        }

        // 7. Menu management screen
        onNodeWithText("เมนู").performClick()
        waitForIdle()
        auditScreen(profile, "7-menu", checkNavBar = true)
        onNodeWithText("Coffee cookies").performClick()
        waitForIdle()
        auditScreen(profile, "7b-menu-edit")
        if (phone) {
            onNodeWithTag("close-sheet").performClick()
            waitForIdle()
        }

        // 8. Overview / Dashboard screen
        onNodeWithText("ภาพรวม").performClick()
        waitForIdle()
        auditScreen(profile, "8-overview", checkNavBar = true)

        // 9. Settings screen
        onNodeWithText("ตั้งค่า").performClick()
        waitForIdle()
        auditScreen(profile, "9-settings", checkNavBar = true)
    }

    @Test
    fun auditZoomedSmallIphone320x568() = runAuditFor(
        Profile("iphone-se1-320", widthPt = 320, heightPt = 568, fontScale = 1.0f, saveShots = true),
    )

    @Test
    fun auditIphoneSe375x667LargeFont() = runAuditFor(
        Profile("iphone-se-375-150", widthPt = 375, heightPt = 667, fontScale = 1.5f),
    )

    @Test
    fun auditIphone17_402x874LargeFont() = runAuditFor(
        Profile("iphone-17-402-150", widthPt = 402, heightPt = 874, fontScale = 1.5f, saveShots = true),
    )

    @Test
    fun auditNarrowPhone360x760ExtremeFont() = runAuditFor(
        Profile("phone-360-200", widthPt = 360, heightPt = 760, fontScale = 2.0f),
    )

    @Test
    fun auditIpad1024x768LargeFont() = runAuditFor(
        Profile("ipad-1024-150", widthPt = 1024, heightPt = 768, fontScale = 1.5f),
    )
}
