package dev.phoneagent.core.picture

import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

actual fun downscaleToJpeg(image: ByteArray, maxSide: Int, quality: Int): ByteArray {
    val source = requireNotNull(ImageIO.read(image.inputStream())) { "Not a picture" }
    val (width, height) = fitWithin(source.width, source.height, maxSide)
    val target = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
    target.createGraphics().apply {
        setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        drawImage(source, 0, 0, width, height, null)
        dispose()
    }
    val out = ByteArrayOutputStream()
    val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
    ImageIO.createImageOutputStream(out).use { stream ->
        writer.output = stream
        val options = writer.defaultWriteParam.apply {
            compressionMode = ImageWriteParam.MODE_EXPLICIT
            compressionQuality = quality / 100f
        }
        writer.write(null, IIOImage(target, null, null), options)
        writer.dispose()
    }
    return out.toByteArray()
}
