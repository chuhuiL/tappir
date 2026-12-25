package dev.phoneagent.core.picture

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

class ImageScalerTest {
    @Test
    fun aPhoneScreenshotShrinksToTheLimit() {
        val png = ByteArrayOutputStream().also {
            ImageIO.write(BufferedImage(1179, 2556, BufferedImage.TYPE_INT_RGB), "png", it)
        }.toByteArray()
        val small = ImageIO.read(downscaleToJpeg(png, maxSide = 1024, quality = 70).inputStream())
        assertEquals(472 to 1024, small.width to small.height)
    }
}
