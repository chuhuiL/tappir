package dev.phoneagent.core.picture

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream

actual fun downscaleToJpeg(image: ByteArray, maxSide: Int, quality: Int): ByteArray {
    val source = requireNotNull(BitmapFactory.decodeByteArray(image, 0, image.size)) { "Not a picture" }
    val (width, height) = fitWithin(source.width, source.height, maxSide)
    val target = Bitmap.createScaledBitmap(source, width, height, true)
    val out = ByteArrayOutputStream()
    target.compress(Bitmap.CompressFormat.JPEG, quality, out)
    if (target !== source) target.recycle()
    source.recycle()
    return out.toByteArray()
}
