@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package dev.phoneagent.core.picture

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSData
import platform.Foundation.create
import platform.UIKit.UIGraphicsImageRenderer
import platform.UIKit.UIGraphicsImageRendererFormat
import platform.UIKit.UIImage
import platform.posix.memcpy

actual fun downscaleToJpeg(image: ByteArray, maxSide: Int, quality: Int): ByteArray = autoreleasepool {
    val source = requireNotNull(UIImage.imageWithData(image.toNSData())) { "Not a picture" }
    val (width, height) = source.size.useContents {
        fitWithin((this.width * source.scale).toInt(), (this.height * source.scale).toInt(), maxSide)
    }
    val format = UIGraphicsImageRendererFormat().apply {
        scale = 1.0
        opaque = true
    }
    val renderer = UIGraphicsImageRenderer(CGSizeMake(width.toDouble(), height.toDouble()), format)
    renderer.JPEGDataWithCompressionQuality(quality / 100.0) {
        source.drawInRect(CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble()))
    }.toByteArray()
}

private fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

internal fun NSData.toByteArray(): ByteArray {
    val out = ByteArray(length.toInt())
    if (out.isNotEmpty()) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}
