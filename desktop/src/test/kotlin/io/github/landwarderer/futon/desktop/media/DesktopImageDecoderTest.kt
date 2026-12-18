package io.github.landwarderer.futon.desktop.media

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopImageDecoderTest {
    @Test
    fun registersTheBundledAvifImageReaderWithoutExternalFfmpeg() {
        ImageIO.scanForPlugins()
        assertTrue(
            ImageIO.getImageReadersBySuffix("avif").hasNext(),
            "The bundled pure-Java AVIF ImageIO reader must be registered.",
        )
    }

    @Test
    fun decodesStandardPngThroughImageIo() {
        val image = BufferedImage(12, 8, BufferedImage.TYPE_INT_RGB)
        val bytes = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
        val decoded = DesktopImageDecoder.decode(bytes)
        assertEquals(12, decoded?.width)
        assertEquals(8, decoded?.height)
    }
}
