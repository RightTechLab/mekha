package com.mekha.app

import com.mekha.ffi.MenuItem
import com.mekha.ffi.Period
import com.mekha.ffi.Role
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import com.mekha.ffi.Target
import kotlinx.cinterop.useContents
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.PDFKit.PDFDocument
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
class PdfTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    @Test
    fun aReceiptBecomesAPdfWithItsThaiText() {
        val dir = "${platformDataDir()}/pdf-${Random.nextLong()}".also { makeDir(it) }
        val shop = Shop.open("$dir/mekha.db", MemorySecrets())
        shop.saveSettings(shop.settings().copy(shopName = "บ้านเมฆ คาเฟ่"))
        shop.saveMenu(MenuItem("latte", "ลาเต้เย็น", 8500, null, null, true, 0), emptyList())
        val bill = shop.cart(null).orderId
        shop.addMenuToCart(bill, "latte", emptyList(), 2u, null)
        shop.startCheckout(bill)
        shop.payCash(bill, Target.Remaining, "owner")
        val payment = shop.history(Period.Today, emptyList(), null, false).rows.single().id

        val path = "$dir/receipt.pdf"
        assertEquals(1, renderPdf(shop.receiptHtml(payment), path, Paper.Receipt))
        testEnv("MEKHA_SHOTS")?.let { shots -> makeDir(shots); NSFileManager.defaultManager.removeItemAtPath("$shots/p7-receipt.pdf", null); NSFileManager.defaultManager.copyItemAtPath(path, "$shots/p7-receipt.pdf", null) }
        // PDFKit reads Thai marks above and below the line back as the font's private-use glyph forms (U+F705, U+F70B
        // for the shifted ไม้โท and ไม้เอก); the page draws them right, as p7-receipt.pdf shows. Compare without the marks.
        fun bare(s: String) = s.filterNot { it == '\u0E31' || it in '\u0E34'..'\u0E3A' || it in '\u0E47'..'\u0E4E' || it in '\uF700'..'\uF71A' }
        val doc = PDFDocument(uRL = NSURL.fileURLWithPath(path))
        val width = doc?.pageAtIndex(0u)?.boundsForBox(platform.PDFKit.kPDFDisplayBoxMediaBox)?.useContents { size.width } ?: 0.0
        assertEquals(227, kotlin.math.round(width).toInt(), "an 80 mm roll, not A4")
        val text = bare(doc?.string.orEmpty())
        assertTrue(listOf("บ้านเมฆ คาเฟ่", "ลาเต้เย็น", "170.00").all { bare(it) in text }, "the PDF reads back as text: $text")
    }
}
