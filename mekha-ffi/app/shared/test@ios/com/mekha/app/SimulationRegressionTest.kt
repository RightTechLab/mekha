package com.mekha.app

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.mekha.app.ui.percentToBp
import com.mekha.ffi.MenuItem
import com.mekha.ffi.Period
import com.mekha.ffi.Role
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import com.mekha.ffi.Target
import com.mekha.ffi.ThemeMode
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSFileManager
import platform.UIKit.UIColor
import platform.UIKit.UIGraphicsImageRenderer
import platform.UIKit.UIGraphicsImageRendererFormat
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIRectFill
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Regression tests locking down every UI and iOS platform bug found in the simulation audit. */
@OptIn(ExperimentalTestApi::class, ExperimentalForeignApi::class)
class SimulationRegressionTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    private fun setupShop(tag: String): Triple<String, MemorySecrets, Shop> {
        val dir = "${platformDataDir()}/reg-$tag-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        makeDir(AppDirs.backups)
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setFirstOwnerPin("123456")
        return Triple(dir, secrets, shop)
    }

    private fun ComposeUiTest.unlock(pin: String = "123456") {
        waitForIdle()
        pin.forEach { onNodeWithText(it.toString()).performClick() }
        waitForIdle()
    }

    private fun ComposeUiTest.shotTop(name: String) {
        waitForIdle()
        val roots = onAllNodes(isRoot())
        val count = roots.fetchSemanticsNodes().size
        saveScreenshot(roots[count - 1].captureToImage(), "$name.png")
    }

    private fun collectAll(n: SemanticsNode, out: MutableList<SemanticsNode>) {
        out += n
        n.children.forEach { collectAll(it, out) }
    }

    private fun textLayoutOf(n: SemanticsNode): TextLayoutResult? {
        val list = mutableListOf<TextLayoutResult>()
        n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(list)
        return list.firstOrNull()
    }

    @Test
    fun s3_phone_split_by_items_selects_multiple_items_before_paying() = runSkikoComposeUiTest(Size(780f, 1526f), Density(2f)) {
        val (_, secrets, shop) = setupShop("s3")
        shop.saveMenu(MenuItem("m1", "ลาเต้เย็น", 7000, "กาแฟ", null, true, 0), emptyList())
        shop.saveMenu(MenuItem("m2", "ครัวซองต์", 6000, "ขนม", null, true, 1), emptyList())
        setContent { App(secrets, FakeFiles()) }
        unlock()
        onNodeWithTag("menu-ลาเต้เย็น").performClick()
        onNodeWithTag("menu-ครัวซองต์").performClick()
        onNodeWithTag("pay").performClick()
        onNodeWithText("ดูรายการ").performClick()
        onNodeWithTag("split").performClick()
        onNodeWithText("ตามรายการ").performClick()
        waitForIdle()

        onNodeWithTag("unit-0").performClick()
        onNodeWithTag("unit-1").performClick()
        waitForIdle()
        onNodeWithTag("pay-selected-units").assertIsEnabled().performClick()
        waitForIdle()
        shotTop("after-s3-phone-multi-units")
        onNodeWithTag("confirm-cash").assertExists()
        onNodeWithTag("due").fetchSemanticsNode().let {
            val txt = it.config.getOrNull(SemanticsProperties.Text)?.joinToString() ?: ""
            assertTrue(txt.contains("130.00"), "Expected combined due ฿130.00, got $txt")
        }
    }

    @Test
    fun s2_phone_discount_in_split_keeps_split_without_deadlock() = runSkikoComposeUiTest(Size(780f, 1526f), Density(2f)) {
        val (_, secrets, shop) = setupShop("s2")
        shop.saveMenu(MenuItem("m1", "ลาเต้เย็น", 10000, "กาแฟ", null, true, 0), emptyList())
        setContent { App(secrets, FakeFiles()) }
        unlock()
        onNodeWithTag("menu-ลาเต้เย็น").performClick()
        onNodeWithTag("pay").performClick()
        onNodeWithText("ดูรายการ").performClick()
        onNodeWithTag("split").performClick()
        onNodeWithText("ดูรายการ").performClick()
        onNodeWithText("ส่วนลด").performClick()
        onNodeWithTag("discount-value").performTextInput("10")
        onNodeWithText("ใช้ส่วนลด").performClick()
        onNodeWithTag("close-sheet").performClick()
        waitForIdle()
        shotTop("after-s2-phone-discount-split")
        onNodeWithTag("person-1").assertExists()
        assertTrue(runCatching { onNodeWithText("เลือกคนที่จะจ่ายทางซ้าย").assertExists() }.isFailure)
    }

    @Test
    fun s4_percent_to_bp_handles_long_overflow_thai_and_dot() {
        assertNull(percentToBp("9999999999"))
        assertNull(percentToBp("42949673"))
        assertNull(percentToBp("๗"))
        assertNull(percentToBp("."))
        assertEquals(700u, percentToBp("7"))
        assertEquals(750u, percentToBp("7.5"))
        assertEquals(10_000u, percentToBp("100"))
        assertNull(percentToBp("100.01"))
    }

    @Test
    fun s5_pin_dialog_masks_digits_and_rejects_thai_digits() = runSkikoComposeUiTest(Size(780f, 1526f), Density(2f)) {
        val (_, secrets, _) = setupShop("s5")
        setContent { App(secrets, FakeFiles()) }
        unlock()
        onAllNodesWithText("ตั้งค่า")[0].performClick()
        waitForIdle()
        onNodeWithTag("manage-staff").performScrollTo().performClick()
        onNodeWithTag("staff-owner-pin").performTextInput("123456")
        onNodeWithTag("staff-owner-go").performClick()
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithTag("reset-pin-แคชเชียร์").assertExists() }.isSuccess }
        onNodeWithTag("reset-pin-แคชเชียร์").performClick()
        waitForIdle()
        val firstField = onNodeWithTag("pin-first", useUnmergedTree = true).fetchSemanticsNode()
        val secondField = onNodeWithTag("pin-second", useUnmergedTree = true).fetchSemanticsNode()
        assertNotNull(firstField.config.getOrNull(SemanticsProperties.Password), "pin-first must be masked")
        assertNotNull(secondField.config.getOrNull(SemanticsProperties.Password), "pin-second must be masked")
        onNodeWithTag("pin-first").performTextInput("๑๒๓๔๕๖")
        waitForIdle()
        val text = onNodeWithTag("pin-first", useUnmergedTree = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text ?: ""
        assertEquals("", text, "Thai numerals must be filtered out of PIN fields")
    }

    @Test
    fun s14_iphone_se_cash_keypad_and_by_units_labels_stay_readable() = runSkikoComposeUiTest(Size(750f, 1294f), Density(2f)) {
        val (_, secrets, shop) = setupShop("s14-se")
        shop.saveMenu(MenuItem("m1", "ลาเต้เย็นสูตรพิเศษ", 12000, "กาแฟ", null, true, 0), emptyList())
        setContent { App(secrets, FakeFiles()) }
        unlock()
        onNodeWithTag("menu-ลาเต้เย็นสูตรพิเศษ").performClick()
        onNodeWithTag("pay").performClick()
        onNodeWithText("ดูรายการ").performClick()
        onNodeWithTag("split").performClick()
        onNodeWithText("ตามรายการ").performClick()
        waitForIdle()
        val itemLabel = onNodeWithText("ลาเต้เย็นสูตรพิเศษ", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(itemLabel.size.width / 2f >= 80f, "ByUnits menu name must be readable on iPhone SE, got ${itemLabel.size.width / 2f}dp")
        shotTop("after-s14-se-by-units")

        onNodeWithText("เท่ากัน").performClick()
        onNodeWithTag("person-1").performClick()
        waitForIdle()
        val key1Dp = onNodeWithText("1").fetchSemanticsNode().size.height / 2f
        assertTrue(key1Dp >= 44f, "Split cash key '1' must be >= 44dp on iPhone SE, got ${key1Dp}dp")
        shotTop("after-s14-se-cash-split")
    }

    @Test
    fun s14_s30_iphone_se_dialogs_scroll_with_pinned_actions() = runSkikoComposeUiTest(Size(750f, 1294f), Density(2f)) {
        val (_, secrets, shop) = setupShop("s14-dlg")
        shop.resetStaffPin(com.mekha.ffi.OwnerKey("owner", "123456"), "cashier", "654321")
        shop.saveMenu(MenuItem("m1", "ลาเต้เย็น", 8500, "กาแฟ", null, true, 0), emptyList())
        val ord = shop.cart(null).orderId
        shop.addMenuToCart(ord, "m1", emptyList(), 1u, null)
        shop.startCheckout(ord)
        shop.payCash(ord, Target.Remaining, "cashier")
        shop.backupNow(AppDirs.backups)
        val base = shop.backups(AppDirs.backups).first().path
        for (i in 1..6) {
            NSFileManager.defaultManager.copyItemAtPath(base, "${AppDirs.backups}/mekha-2026-12-0$i-100000.db", null)
        }

        setContent { App(secrets, FakeFiles()) }
        unlock("654321")
        onAllNodesWithText("ธุรกรรม")[0].performClick()
        val txnId = shop.history(Period.Today, emptyList(), null, false).rows.first().id
        onNodeWithTag("row-$txnId").performClick()
        onNodeWithTag("void").performClick()
        waitForIdle()
        val voidH = onNodeWithTag("confirm-void").fetchSemanticsNode().size.height / 2f
        shotTop("after-s30-se-void-cashier")
        assertTrue(voidH >= 48f, "VoidDialog confirm button must be >= 48dp, got ${voidH}dp")
    }

    @Test
    fun s14_restore_dialog_7_backups_pins_pick_button_on_iphone_se() = runSkikoComposeUiTest(Size(750f, 1294f), Density(2f)) {
        val (_, secrets, shop) = setupShop("s14-restore")
        shop.backupNow(AppDirs.backups)
        val base = shop.backups(AppDirs.backups).first().path
        for (i in 1..6) {
            NSFileManager.defaultManager.copyItemAtPath(base, "${AppDirs.backups}/mekha-2026-12-0$i-100000.db", null)
        }
        setContent { App(secrets, FakeFiles()) }
        unlock("123456")
        onAllNodesWithText("ตั้งค่า")[0].performClick()
        onNodeWithTag("restore").performScrollTo().performClick()
        waitForIdle()
        val pickH = onNodeWithTag("restore-pick").fetchSemanticsNode().size.height / 2f
        shotTop("after-s14-se-restore-7backups")
        assertTrue(pickH >= 48f, "RestoreDialog pick button must be >= 48dp, got ${pickH}dp")
    }

    @Test
    fun s14_ipad_menu_panels_scroll_to_item_10() = runSkikoComposeUiTest(Size(2048f, 1536f), Density(2f)) {
        val (_, secrets, shop) = setupShop("s14-ipad-menu")
        for (i in 1..10) {
            shop.saveMenu(MenuItem("m$i", "เมนูที่ $i", 5000, "กาแฟ", null, true, i.toLong()), emptyList())
        }
        setContent { App(secrets, FakeFiles()) }
        unlock()
        onAllNodesWithText("เมนู")[0].performClick()
        waitForIdle()
        onNodeWithText("เมนูที่ 10").performScrollTo().performClick()
        waitForIdle()
        shotTop("after-s14-ipad-menu-scrolled")
        onNodeWithText("บันทึก").assertExists()
    }

    @Test
    fun s27_s28_s29_cash_exact_stale_change_and_table_return() = runSkikoComposeUiTest(Size(780f, 1526f), Density(2f)) {
        val (_, secrets, shop) = setupShop("s27-29")
        shop.saveSettings(shop.settings().copy(promptpayId = "0812345678", tablesEnabled = true, tableCount = 4u))
        shop.saveMenu(MenuItem("m1", "น้ำดื่ม", 1025, "เครื่องดื่ม", null, true, 0), emptyList())
        shop.saveMenu(MenuItem("m2", "เซตใหญ่", 20000, "อาหาร", null, true, 1), emptyList())
        setContent { App(secrets, FakeFiles()) }
        unlock()

        // S29: back_to_cart returns to โต๊ะ 1 with its cart intact
        onNodeWithText("ไม่มีโต๊ะ").performClick()
        onNodeWithTag("table-โต๊ะ 1", useUnmergedTree = true).performClick()
        onNodeWithTag("menu-น้ำดื่ม").performClick()
        onNodeWithTag("pay").performClick()
        onNodeWithTag("back").performClick()
        waitForIdle()
        onNodeWithText("โต๊ะ 1").assertExists()

        // S27: tapping พอดี on ฿10.25 then tapping 5 replaces received with ฿5 instead of dropping to ฿0
        onNodeWithTag("pay").performClick()
        onNodeWithText("พอดี").performClick()
        onNodeWithText("5").performClick()
        waitForIdle()
        onNodeWithText("฿5").assertExists()

        // S28: split cash then promptpay must not show stale cash change on PaySuccess
        onNodeWithTag("back").performClick()
        onNodeWithTag("menu-เซตใหญ่").performClick()
        onNodeWithTag("pay").performClick()
        onNodeWithText("ดูรายการ").performClick()
        onNodeWithTag("split").performClick()
        onNodeWithTag("person-1").performClick()
        onNodeWithText("500").performClick()
        onNodeWithTag("confirm-cash").performClick()
        waitForIdle()
        onNodeWithTag("split-change-note").assertExists()
        onNodeWithTag("person-2").performClick()
        onNodeWithTag("method-พร้อมเพย์").performClick()
        onNodeWithTag("open-promptpay").performClick()
        onNodeWithTag("confirm-promptpay").performClick()
        waitForIdle()
        assertTrue(runCatching { onNodeWithTag("change-given").assertExists() }.isFailure, "PromptPay completion must not display stale cash change")
    }

    @Test
    fun s30_s31_settings_flush_on_tab_switch_and_duplicate_category_error() = runSkikoComposeUiTest(Size(780f, 1526f), Density(2f)) {
        val (_, secrets, shop) = setupShop("s30-31")
        shop.saveMenu(MenuItem("m1", "ลาเต้", 7000, "กาแฟ", null, true, 0), emptyList())
        setContent { App(secrets, FakeFiles()) }
        unlock()

        onAllNodesWithText("ตั้งค่า")[0].performClick()
        onNodeWithTag("tables-on").performScrollTo().performClick()
        onAllNodesWithText("ขาย")[0].performClick()
        waitForIdle()
        assertTrue(shop.settings().tablesEnabled, "Fast tab switch must flush pending settings")

        onAllNodesWithText("เมนู")[0].performClick()
        onNodeWithText("+ เพิ่มหมวด").performClick()
        onNodeWithTag("dialog-name").performTextInput("กาแฟ")
        onNodeWithText("เพิ่ม").performClick()
        waitForIdle()
        onNodeWithTag("dialog-error").assertExists()
    }

    @Test
    fun s35_dashboard_transactions_settings_and_bill_total_no_clipping() = runSkikoComposeUiTest(Size(750f, 1294f), Density(2f)) {
        val (_, secrets, shop) = setupShop("s35-se")
        shop.setTheme(ThemeMode.LIGHT)
        shop.saveSettings(shop.settings().copy(promptpayId = "0812345678"))
        shop.saveMenu(MenuItem("m1", "ลาเต้", 12000, "กาแฟ", null, true, 0), emptyList())
        val o1 = shop.cart(null).orderId
        shop.addMenuToCart(o1, "m1", emptyList(), 1u, null)
        shop.startCheckout(o1)
        shop.payCash(o1, Target.Remaining, "owner")
        val o2 = shop.cart(null).orderId
        shop.addMenuToCart(o2, "m1", emptyList(), 1u, null)
        shop.startCheckout(o2)
        val b2 = shop.openPromptpay(o2, Target.Remaining, "owner")
        shop.confirmPayment(b2.payments.last().id)

        setContent { App(secrets, FakeFiles()) }
        unlock()

        onAllNodesWithText("ธุรกรรม")[0].performClick()
        waitForIdle()
        val vcNode = onNodeWithTag("void-count", useUnmergedTree = true).fetchSemanticsNode()
        val vcLayout = textLayoutOf(vcNode)!!
        assertEquals(vcLayout.layoutInput.text.length, vcLayout.getLineEnd(0, visibleEnd = true))
        shotTop("after-s35-se-transactions")

        onAllNodesWithText("ภาพรวม")[0].performClick()
        onNodeWithText("7 วัน").performClick()
        waitForIdle()
        val salesNode = onNodeWithText("ยอดขาย", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(salesNode.size.width / 2f >= 30f, "ยอดขาย label must not be squeezed to 0dp")
        shotTop("after-s35-se-dashboard-7d")

        onAllNodesWithText("ขาย")[0].performClick()
        onNodeWithTag("menu-ลาเต้").performClick()
        onNodeWithTag("pay").performClick()
        waitForIdle()
        shotTop("after-s35-light-disabled-icons")
    }

    @Test
    fun s35_ipad_settings_and_bill_total_stay_single_line() = runSkikoComposeUiTest(Size(2048f, 1536f), Density(2f)) {
        val (_, secrets, shop) = setupShop("s35-ipad")
        shop.saveSettings(shop.settings().copy(tablesEnabled = true, tableCount = 6u))
        shop.saveMenu(MenuItem("m1", "เซตพรีเมียม", 150000, "อาหาร", null, true, 0), emptyList())
        setContent { App(secrets, FakeFiles()) }
        unlock()

        onAllNodesWithText("ตั้งค่า")[0].performClick()
        waitForIdle()
        val tlNode = onNodeWithText("จำนวนโต๊ะ", useUnmergedTree = true).fetchSemanticsNode()
        val tlLayout = textLayoutOf(tlNode)!!
        assertEquals(tlLayout.layoutInput.text.length, tlLayout.getLineEnd(0, visibleEnd = true))
        shotTop("after-s35-ipad-settings")

        onAllNodesWithText("ขาย")[0].performClick()
        onNodeWithTag("menu-เซตพรีเมียม").performClick()
        onNodeWithTag("pay").performClick()
        waitForIdle()
        val totalNode = onNodeWithTag("bill-total", useUnmergedTree = true).fetchSemanticsNode()
        val totLayout = textLayoutOf(totalNode)!!
        assertEquals(1, totLayout.lineCount, "฿1,500.00 must fit on 1 line in BillPanel")
        shotTop("after-s35-ipad-bill-total")
    }

    @Test
    fun s31_ios_shrink_photo_clamps_extreme_aspect_ratio() {
        val format = UIGraphicsImageRendererFormat.defaultFormat().apply { scale = 1.0 }
        val img = UIGraphicsImageRenderer(size = CGSizeMake(1.0, 2000.0), format = format).imageWithActions {
            UIColor.redColor.setFill()
            UIRectFill(CGRectMake(0.0, 0.0, 1.0, 2000.0))
        }
        val bytes = UIImageJPEGRepresentation(img, 1.0)!!.toByteArray()
        val shrunk = shrinkPhoto(bytes, maxSide = 800)
        assertNotNull(shrunk, "1x2000 photo must shrink to 1x800 instead of returning null")
        val size = UIImage.imageWithData(shrunk.toNSData())!!.size.useContents { width.toInt() to height.toInt() }
        assertEquals(1 to 800, size)
    }
}
