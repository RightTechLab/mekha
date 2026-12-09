package com.mekha.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import com.mekha.app.ui.MekhaIcons
import com.mekha.ffi.Shop
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Longest side of a stored menu photo, in pixels (design T13). */
const val PHOTO_SIDE = 800

/** A JPEG no larger than `maxSide` on its longest side, or null if `bytes` is not an image. */
expect fun shrinkPhoto(bytes: ByteArray, maxSide: Int = PHOTO_SIDE): ByteArray?

expect fun decodePhoto(bytes: ByteArray): ImageBitmap?

/** A menu photo is a data URL kept in the menu's row, so backups and menu JSON carry it. */
@OptIn(ExperimentalEncodingApi::class)
fun photoUrl(jpeg: ByteArray): String = "data:image/jpeg;base64," + Base64.encode(jpeg)

@OptIn(ExperimentalEncodingApi::class)
fun photoBytes(url: String): ByteArray? =
    url.substringAfter("base64,", "").takeIf { it.isNotEmpty() }?.let { runCatching { Base64.decode(it) }.getOrNull() }

/** The old app kept photos at full camera size, megabytes each; anything this long gets shrunk once. */
private const val OLD_PHOTO_CHARS = 400_000

fun shrinkOldPhotos(shop: Shop) {
    shop.menus().filter { (it.imagePath?.length ?: 0) > OLD_PHOTO_CHARS }.forEach { m ->
        val original = m.imagePath ?: return@forEach
        photoBytes(original)?.let { shrinkPhoto(it) }?.let { shop.setMenuPhotoIf(m.id, original, photoUrl(it)) }
    }
}

/** The menu's photo filling `modifier`, or the cup glyph when there is none. */
@Composable
fun MenuPhoto(photo: String?, modifier: Modifier, iconSize: Dp, tag: String? = null) {
    val bitmap = remember(photo) { photo?.let(::photoBytes)?.let(::decodePhoto) }
    if (bitmap != null) Image(bitmap, null, if (tag == null) modifier else modifier.testTag(tag), contentScale = ContentScale.Crop)
    else Box(modifier, contentAlignment = Alignment.Center) { Icon(MekhaIcons.cup, null, Modifier.size(iconSize), tint = MaterialTheme.colorScheme.secondary) }
}
