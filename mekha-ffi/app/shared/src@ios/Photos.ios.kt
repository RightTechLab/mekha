package com.mekha.app

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSData
import platform.Foundation.create
import platform.UIKit.UIGraphicsImageRenderer
import platform.UIKit.UIGraphicsImageRendererFormat
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.posix.memcpy
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@OptIn(ExperimentalForeignApi::class)
internal fun ByteArray.toNSData(): NSData = usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

@OptIn(ExperimentalForeignApi::class)
internal fun NSData.toByteArray(): ByteArray = ByteArray(length.toInt()).also { out ->
    if (out.isNotEmpty()) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
}

/** Drawing through UIImage applies the photo's orientation, so a portrait shot stays upright. */
@OptIn(ExperimentalForeignApi::class)
actual fun shrinkPhoto(bytes: ByteArray, maxSide: Int): ByteArray? {
    if (bytes.isEmpty()) return null
    val image = UIImage.imageWithData(bytes.toNSData()) ?: return null
    val (w, h) = image.size.useContents { width to height }
    if (w <= 0 || h <= 0) return null
    val scale = min(1.0, maxSide / max(w, h))
    val (tw, th) = max(1, (w * scale).roundToInt()).toDouble() to max(1, (h * scale).roundToInt()).toDouble()
    val format = UIGraphicsImageRendererFormat.defaultFormat().apply { this.scale = 1.0; opaque = true }
    val out = UIGraphicsImageRenderer(size = CGSizeMake(tw, th), format = format).imageWithActions { image.drawInRect(CGRectMake(0.0, 0.0, tw, th)) }
    return UIImageJPEGRepresentation(out, 0.7)?.toByteArray()
}

actual fun decodePhoto(bytes: ByteArray): ImageBitmap? =
    runCatching { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
