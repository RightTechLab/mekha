package com.mekha.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mekha.app.ui.Checkout
import com.mekha.app.ui.Detail
import com.mekha.app.ui.LightningPane
import com.mekha.app.ui.theme.MekhaTheme
import com.mekha.ffi.HistoryRow
import com.mekha.ffi.MenuItem
import com.mekha.ffi.PaymentView
import com.mekha.ffi.Role
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTestApi::class, ExperimentalTime::class)
class FeedbackRegressionTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    private fun setupShop(tag: String): Triple<String, MemorySecrets, Shop> {
        val dir = "${platformDataDir()}/fb-$tag-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        makeDir(AppDirs.backups)
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setFirstOwnerPin("123456")
        return Triple(dir, secrets, shop)
    }

    private fun ComposeUiTest.typePin(pin: String) {
        waitForIdle()
        pin.forEach { onNodeWithText(it.toString()).performClick() }
        waitForIdle()
    }

    private fun ComposeUiTest.shotTop(name: String) {
        waitForIdle()
        val roots = onAllNodes(isRoot())
        val count = roots.fetchSemanticsNodes().size
        saveScreenshot(roots[count - 1].captureToImage(), name)
    }

    private fun textLayoutOf(n: SemanticsNode): TextLayoutResult? {
        val list = mutableListOf<TextLayoutResult>()
        n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(list)
        return list.firstOrNull()
    }

    private fun assertNoClip(
        node: SemanticsNode,
        label: String,
        expectSingleLine: Boolean = true,
        expectAllCharsVisible: Boolean = true,
    ) {
        val layout = textLayoutOf(node) ?: error("Missing TextLayoutResult for $label")
        assertTrue(node.size.width > 0 && node.size.height > 0, "$label is squeezed to ${node.size}")
        assertTrue(
            layout.size.height <= node.size.height + 1,
            "$label vertically clipped: layout=${layout.size.height}px > node=${node.size.height}px",
        )
        assertTrue(
            layout.size.width <= node.size.width + 1,
            "$label horizontally clipped: layout=${layout.size.width}px > node=${node.size.width}px",
        )
        if (expectSingleLine) {
            assertEquals(1, layout.lineCount, "$label wrapped to ${layout.lineCount} lines")
        }
        if (expectAllCharsVisible) {
            val trimmed = layout.layoutInput.text.trimEnd().length
            val visibleEnd = layout.getLineEnd(layout.lineCount - 1, visibleEnd = true)
            assertEquals(
                trimmed,
                visibleEnd,
                "$label truncated: $visibleEnd of $trimmed chars visible ('${layout.layoutInput.text}')",
            )
        }
    }

    @Test
    fun categoryRenameDeleteAndUncategorizedMenuOnPhone() = runSkikoComposeUiTest(Size(720f, 1520f), Density(2f)) {
        val (_, secrets, shop) = setupShop("cat-menu")
        setContent { App(secrets, FakeFiles()) }
        typePin("123456")

        onAllNodesWithText("เมนู")[0].performClick()
        waitForIdle()
        onNodeWithText("ยังไม่มีเมนู กด เมนูใหม่ เพื่อเริ่มสร้าง").assertExists()
        onNodeWithText("เมนูใหม่").assertIsEnabled()

        onNodeWithText("เมนูใหม่").performClick()
        onNodeWithTag("menu-name").performTextInput("Hot Chocolate")
        onNodeWithTag("menu-price").performTextInput("70")
        onNodeWithText("บันทึก").performClick()
        waitForIdle()
        val savedUncat = shop.menus().single()
        assertEquals("Hot Chocolate", savedUncat.name)
        assertEquals(7000L, savedUncat.priceSatang)
        assertNull(savedUncat.category, "Menu created without category must save category = null")

        onNodeWithTag("close-sheet").performClick()
        waitForIdle()
        onNodeWithText("Hot Chocolate").assertExists()
        onNodeWithText("ไม่มีหมวด").performClick()
        waitForIdle()
        onNodeWithText("Hot Chocolate").assertExists()

        onNodeWithText("+ เพิ่มหมวด").performClick()
        onNodeWithTag("dialog-name").performTextInput("coffee")
        onNodeWithText("เพิ่ม").performClick()
        waitForIdle()

        onNodeWithText("ทั้งหมด").performClick()
        waitForIdle()
        onNodeWithText("Hot Chocolate").performClick()
        waitForIdle()
        val coffeePills = onAllNodesWithText("coffee")
        coffeePills[coffeePills.fetchSemanticsNodes().size - 1].performClick()
        onNodeWithText("บันทึก").performClick()
        waitForIdle()
        assertEquals("coffee", shop.menus().single().category)
        onNodeWithTag("close-sheet").performClick()
        waitForIdle()

        onNodeWithText("coffee").performClick()
        waitForIdle()
        onNodeWithTag("edit-category").performClick()
        waitForIdle()
        onNodeWithTag("dialog-name").performTextClearance()
        onNodeWithTag("dialog-name").performTextInput("Coffee")
        onNodeWithText("บันทึก").performClick()
        waitForIdle()
        assertEquals("Coffee", shop.categories().single().name)
        assertEquals("Coffee", shop.menus().single().category)

        onNodeWithTag("delete-category").performClick()
        waitForIdle()
        onNodeWithTag("menu-message").assertExists()
        assertEquals(listOf("Coffee"), shop.categories().map { it.name })
        shotTop("fb-menu-manage.png")

        onNodeWithText("Hot Chocolate").performClick()
        waitForIdle()
        val uncatPills = onAllNodesWithText("ไม่มีหมวด")
        uncatPills[uncatPills.fetchSemanticsNodes().size - 1].performClick()
        onNodeWithText("บันทึก").performClick()
        waitForIdle()
        assertNull(shop.menus().single().category)
        onNodeWithTag("close-sheet").performClick()
        waitForIdle()

        onNodeWithText("Coffee").performClick()
        waitForIdle()
        onNodeWithTag("delete-category").performClick()
        waitForIdle()
        onNodeWithText("ลบหมวด").performClick()
        waitForIdle()
        assertTrue(shop.categories().isEmpty(), "Category must be deleted once no menu uses it")
    }

    @Test
    fun narrowPhoneWithLargeFontHasNoOverflowOnNumpadsAndMenuNames() = runSkikoComposeUiTest(
        Size(720f, 1520f),
        Density(density = 2f, fontScale = 1.25f),
    ) {
        val (_, secrets, shop) = setupShop("narrow-125")
        shop.saveMenu(MenuItem("m1", "Hot Chocolate", 7000, "เครื่องดื่ม", null, true, 0), emptyList())
        shop.saveMenu(MenuItem("m2", "ชาไทยเย็นหวานน้อยพิเศษ", 6500, "เครื่องดื่ม", null, true, 1), emptyList())

        setContent { App(secrets, FakeFiles()) }
        typePin("123456")

        val hotChocNode = onNodeWithText("Hot Chocolate", useUnmergedTree = true).fetchSemanticsNode()
        assertNoClip(hotChocNode, "MenuGrid Hot Chocolate", expectSingleLine = false, expectAllCharsVisible = true)
        val thaiTeaNode = onNodeWithText("ชาไทยเย็นหวานน้อยพิเศษ", useUnmergedTree = true).fetchSemanticsNode()
        assertNoClip(thaiTeaNode, "MenuGrid ชาไทยเย็นหวานน้อยพิเศษ", expectSingleLine = false, expectAllCharsVisible = false)
        shotTop("fb-pos-menu-360-125.png")

        onNodeWithText("กรอกยอด").performClick()
        waitForIdle()
        "999999.99".forEach { onAllNodesWithText(it.toString())[0].performClick() }
        waitForIdle()
        assertNoClip(onNodeWithTag("keypad-amount", useUnmergedTree = true).fetchSemanticsNode(), "keypad-amount")
        assertNoClip(onNodeWithText("00", useUnmergedTree = true).fetchSemanticsNode(), "keypad-00")
        assertNoClip(onNodeWithText("ล้าง", useUnmergedTree = true).fetchSemanticsNode(), "keypad-clear")
        assertNoClip(
            onNodeWithText("เพิ่มลงตะกร้า", useUnmergedTree = true).fetchSemanticsNode(),
            "keypad-add-to-cart",
            expectSingleLine = false,
            expectAllCharsVisible = true,
        )
        shotTop("fb-keypad-360-125.png")

        onNodeWithText("ล้าง").performClick()
        "1250".forEach { onAllNodesWithText(it.toString())[0].performClick() }
        onNodeWithText("เพิ่มลงตะกร้า").performClick()
        waitForIdle()
        onNodeWithTag("pay").performClick()
        waitForIdle()

        "10000".forEach { onAllNodesWithText(it.toString())[0].performClick() }
        waitForIdle()
        assertNoClip(onNodeWithText("รับมา", useUnmergedTree = true).fetchSemanticsNode(), "cash-received-label")
        assertNoClip(onNodeWithText("฿10,000", useUnmergedTree = true).fetchSemanticsNode(), "cash-received-value")
        assertNoClip(onNodeWithText("เงินทอน", useUnmergedTree = true).fetchSemanticsNode(), "cash-change-label")
        assertNoClip(onNodeWithTag("change", useUnmergedTree = true).fetchSemanticsNode(), "cash-change-value")
        listOf("พอดี", "1,300", "1,500", "2,000").forEach { note ->
            assertNoClip(onNodeWithText(note, useUnmergedTree = true).fetchSemanticsNode(), "quick-note-$note")
        }
        listOf("7", "8", "9", "4", "5", "6", "1", "2", "3", "ล้าง", "0").forEach { key ->
            assertNoClip(onAllNodesWithText(key, useUnmergedTree = true)[0].fetchSemanticsNode(), "cash-key-$key")
        }
        assertNoClip(onNodeWithText("ยืนยันรับเงิน", useUnmergedTree = true).fetchSemanticsNode(), "confirm-cash-label")
        val confirmDueNodes = onAllNodesWithText("฿1,250.00", useUnmergedTree = true).fetchSemanticsNodes()
        assertNoClip(confirmDueNodes.last(), "confirm-cash-due")
        shotTop("fb-cash-360-125.png")
    }

    @Test
    fun bottomSheetDismissesOnSwipeDown() = runSkikoComposeUiTest(Size(720f, 1520f), Density(2f)) {
        val (_, secrets, shop) = setupShop("sheet-swipe")
        shop.saveMenu(MenuItem("m1", "Hot Chocolate", 7000, "เครื่องดื่ม", null, true, 0), emptyList())
        setContent { App(secrets, FakeFiles()) }
        typePin("123456")

        onNodeWithTag("cart-bar").performClick()
        waitForIdle()
        onNodeWithTag("sheet-handle").assertExists()
        onNodeWithTag("sheet-handle").performTouchInput {
            swipeDown(startY = centerY, endY = centerY + 600f, durationMillis = 150)
        }
        waitForIdle()
        onNodeWithTag("sheet-handle").assertDoesNotExist()

        onAllNodesWithText("เมนู")[0].performClick()
        waitForIdle()
        onNodeWithText("Hot Chocolate").performClick()
        waitForIdle()
        onNodeWithTag("sheet-handle").assertExists()
        onNodeWithText("ชื่อเมนู").performTouchInput {
            swipeDown(startY = centerY, endY = centerY + 600f, durationMillis = 150)
        }
        waitForIdle()
        onNodeWithTag("sheet-handle").assertDoesNotExist()
    }

    @Test
    fun phoneNavbarDeclutteredAndCashierHidesOwnerTabs() = runSkikoComposeUiTest(Size(720f, 1520f), Density(2f)) {
        val (_, secrets, shop) = setupShop("navbar-roles")
        shop.resetStaffPin(com.mekha.ffi.OwnerKey("owner", "123456"), "cashier", "654321")
        setContent { App(secrets, FakeFiles()) }

        onNodeWithTag("group-owner").performClick()
        typePin("123456")

        onNodeWithText("จ").assertDoesNotExist()
        listOf("ขาย", "เมนู", "ธุรกรรม", "ภาพรวม", "ตั้งค่า").forEach { tab ->
            assertTrue(onAllNodesWithText(tab).fetchSemanticsNodes().isNotEmpty(), "Owner must see tab '$tab'")
        }

        onAllNodesWithText("ตั้งค่า")[0].performClick()
        waitForIdle()
        onNodeWithTag("lock-app").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("ใส่ PIN เพื่อเริ่มขาย").assertExists()

        onNodeWithTag("group-staff").performClick()
        typePin("654321")

        assertTrue(onAllNodesWithText("ขาย").fetchSemanticsNodes().isNotEmpty(), "Cashier must see 'ขาย'")
        assertTrue(onAllNodesWithText("ธุรกรรม").fetchSemanticsNodes().isNotEmpty(), "Cashier must see 'ธุรกรรม'")
        onNodeWithText("เมนู").assertDoesNotExist()
        onNodeWithText("ภาพรวม").assertDoesNotExist()
        onNodeWithText("ตั้งค่า").assertDoesNotExist()
        onNodeWithTag("lock-app").assertExists()
        shotTop("fb-cashier-pos-360.png")

        onAllNodesWithText("ธุรกรรม")[0].performClick()
        waitForIdle()
        onNodeWithTag("lock-app").assertExists()
        onNodeWithTag("lock-app").performClick()
        waitForIdle()
        onNodeWithText("ใส่ PIN เพื่อเริ่มขาย").assertExists()
    }

    @Test
    fun tapLightningQrCopiesInvoiceToClipboard() = runSkikoComposeUiTest(Size(720f, 1520f), Density(2f)) {
        val (_, secrets, shop) = setupShop("ln-copy")
        shop.saveSettings(shop.settings().copy(lightningAddress = "shop@example.com"))
        shop.saveMenu(MenuItem("m1", "Hot Chocolate", 7000, null, null, true, 0), emptyList())
        val orderId = shop.cart(null).orderId
        shop.addMenuToCart(orderId, "m1", emptyList(), 1u, null)
        val checkout = Checkout(shop, orderId, "owner")
        val files = FakeFiles()
        val expectedInvoice = "lnbc2100n1p3mekhatestinvoice0123456789abcdef"
        val payment = PaymentView(
            id = "pay-ln-test",
            method = "lightning",
            status = "pending",
            amountSatang = 7000L,
            person = null,
            units = emptyList(),
            serial = null,
            promptpayPayload = null,
            lightningInvoice = expectedInvoice,
            amountSat = 210L,
            btcRateThb = 3_333_333.0,
            expiresAt = Clock.System.now().epochSeconds + 600L,
        )

        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalFiles provides files) {
                MekhaTheme(dark = true) {
                    Column(Modifier.fillMaxSize().padding(16.dp)) {
                        LightningPane(checkout, payment, compact = true, phone = true)
                    }
                }
            }
        }
        mainClock.advanceTimeBy(100)
        onNodeWithTag("lightning-qr").assertExists()
        onNodeWithTag("lightning-qr").performClick()
        mainClock.advanceTimeBy(100)
        assertEquals(expectedInvoice, files.copied.lastOrNull())
        onNodeWithText("คัดลอก invoice แล้ว", substring = true).assertExists()
        onNodeWithTag("lightning-copied", useUnmergedTree = true).assertExists()
        saveScreenshot(onAllNodes(isRoot())[0].captureToImage(), "fb-lightning-qr-copied.png")
    }

    @Test
    fun tapLightningHistoryQrCopiesInvoiceToClipboard() = runSkikoComposeUiTest(Size(720f, 1520f), Density(2f)) {
        val files = FakeFiles()
        val expectedInvoice = "lnbc2100n1p3mekhahistoryinvoice0123456789abcdef"
        val row = HistoryRow(
            id = "row-ln-test",
            orderId = "ord-ln-test",
            date = "2026-12-10",
            time = "10:30",
            serial = 1L,
            items = "Hot Chocolate",
            tableName = null,
            method = "lightning",
            status = "completed",
            amountSatang = 7000L,
            person = null,
            amountSat = 210L,
            cashier = "เจ้าของร้าน",
            voidReason = null,
            promptpayPayload = null,
            lightningInvoice = expectedInvoice,
            lightningPreimage = "0123456789abcdef",
        )

        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalFiles provides files) {
                MekhaTheme(dark = true) {
                    Detail(
                        r = row,
                        audit = emptyList(),
                        modifier = Modifier.fillMaxSize(),
                        onVoid = {},
                        onOpenBill = {},
                        onReceipt = {},
                    )
                }
            }
        }
        mainClock.advanceTimeBy(100)
        onNodeWithTag("history-qr").assertExists()
        onNodeWithTag("history-qr").performClick()
        mainClock.advanceTimeBy(100)
        assertEquals(expectedInvoice, files.copied.lastOrNull())
        onNodeWithText("คัดลอก invoice แล้ว").assertExists()
        onNodeWithTag("history-lightning-copied").assertExists()
    }
}
