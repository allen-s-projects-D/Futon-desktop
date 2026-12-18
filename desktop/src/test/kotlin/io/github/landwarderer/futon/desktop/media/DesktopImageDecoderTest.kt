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
    fun decodesAvifWithoutAnExternalFfmpegBinary() {
        ImageIO.scanForPlugins()
        val writer = ImageIO.getImageWritersByFormatName("AVIF")
        assertTrue(writer.hasNext(), "The bundled AVIF ImageIO writer must be registered.")

        val source = BufferedImage(16, 10, BufferedImage.TYPE_INT_RGB).apply {
            setRGB(3, 4, 0xFF336699.toInt())
        }
        val encoded = ByteArrayOutputStream().use { output ->
            val imageWriter = writer.next()
            val imageOutput = ImageIO.createImageOutputStream(output)
            try {
                imageWriter.output = imageOutput
                imageWriter.write(null, IIOImage(source, null, null), null)
                imageOutput.flush()
            } finally {
                imageOutput.close()
                imageWriter.dispose()
            }
            output.toByteArray()
        }

        val decoded = DesktopImageDecoder.decode(encoded)
        assertEquals(16, decoded?.width)
        assertEquals(10, decoded?.height)
        assertEquals(source.getRGB(3, 4), decoded?.getRGB(3, 4))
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
