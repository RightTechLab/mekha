package com.mekha.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.mekha.ffi.MenuItem
import com.mekha.ffi.Role
import com.mekha.ffi.SecretStore
import com.mekha.ffi.Shop
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.UIKit.UIColor
import platform.UIKit.UIGraphicsImageRenderer
import platform.UIKit.UIGraphicsImageRendererFormat
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIRectFill
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalForeignApi::class)
class PhotoFlowTest {
    private class MemorySecrets : SecretStore {
        val map = mutableMapOf<String, String>()
        override fun put(key: String, value: String) { map[key] = value }
        override fun get(key: String): String? = map[key]
        override fun remove(key: String) { map.remove(key) }
    }

    /** A camera-sized photo: 3000 × 2000 of random tiles at full quality, several megabytes. */
    private fun cameraPhoto(): ByteArray {
        val rnd = Random(7)
        val format = UIGraphicsImageRendererFormat.defaultFormat().apply { scale = 1.0 }
        val image = UIGraphicsImageRenderer(size = CGSizeMake(3000.0, 2000.0), format = format).imageWithActions {
            for (x in 0 until 3000 step 20) for (y in 0 until 2000 step 20) {
                UIColor.colorWithRed(rnd.nextDouble(), rnd.nextDouble(), rnd.nextDouble(), 1.0).setFill()
                UIRectFill(CGRectMake(x.toDouble(), y.toDouble(), 20.0, 20.0))
            }
        }
        return UIImageJPEGRepresentation(image, 1.0)!!.toByteArray()
    }

    private fun sides(jpeg: ByteArray): Pair<Int, Int> = UIImage.imageWithData(jpeg.toNSData())!!.size.useContents { width.toInt() to height.toInt() }

    private fun storedSides(url: String) = sides(photoBytes(url)!!)

    @Test
    fun aPhotoIsShrunkPickedAndShownOnTheTill() = runComposeUiTest {
        val big = cameraPhoto()
        assertTrue(big.size > 1_000_000, "a camera-sized photo: ${big.size} bytes")
        assertEquals(800 to 533, sides(shrinkPhoto(big)!!))
        assertEquals(null, shrinkPhoto("not a photo".encodeToByteArray()))

        val dir = "${platformDataDir()}/photoflow-${Random.nextLong()}".also { makeDir(it) }
        AppDirs.data = dir
        val secrets = MemorySecrets()
        val shop = Shop.open("$dir/mekha.db", secrets)
        shop.setPin(Role.OWNER, "123456")
        shop.saveMenu(MenuItem("old", "ชาไทยของเดิม", 6000, "เครื่องดื่ม", photoUrl(big), true, 0), emptyList())
        shop.saveMenu(MenuItem("latte", "ลาเต้เย็น", 8500, "เครื่องดื่ม", null, true, 1), emptyList())
        shrinkOldPhotos(shop)
        val old = shop.menus().single { it.id == "old" }.imagePath!!
        assertTrue(old.length * 5 < photoUrl(big).length, "the old app's full-size photo is shrunk once: ${photoUrl(big).length} to ${old.length} chars")
        assertEquals(800 to 533, storedSides(old))

        val files = FakeFiles().apply { nextPhoto = big }
        setContent { App(secrets, files) }
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("1").assertExists() }.isSuccess }
        "123456".forEach { onNodeWithText(it.toString()).performClick() }
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithText("ตั้งค่า").assertExists() }.isSuccess }
        onAllNodesWithText("เมนู")[0].performClick()
        onNodeWithText("ลาเต้เย็น").performClick()
        onNodeWithTag("pick-photo").performClick()
        onNodeWithTag("form-photo").assertExists()
        onNodeWithText("บันทึก").performClick()
        val saved = shop.menus().single { it.id == "latte" }.imagePath!!
        assertTrue(saved.startsWith("data:image/jpeg;base64,"))
        assertEquals(800 to 533, storedSides(saved))

        onAllNodesWithText("ขาย")[0].performClick()
        onNodeWithTag("photo-ลาเต้เย็น", useUnmergedTree = true).assertExists()
        onNodeWithTag("photo-ชาไทยของเดิม", useUnmergedTree = true).assertExists()
        saveScreenshot(onRoot().captureToImage(), "p7-pos-photos.png")

        onAllNodesWithText("เมนู")[0].performClick()
        onNodeWithText("ลาเต้เย็น").performClick()
        onNodeWithTag("remove-photo").performClick()
        onNodeWithText("บันทึก").performClick()
        assertEquals(null, shop.menus().single { it.id == "latte" }.imagePath)
    }
}
