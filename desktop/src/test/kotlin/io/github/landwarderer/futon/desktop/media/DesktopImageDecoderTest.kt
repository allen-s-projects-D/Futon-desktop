package io.github.landwarderer.futon.desktop.media

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DesktopImageDecoderTest {
    @Test
    fun registersTheBundledAvifImageReaderWithoutExternalFfmpeg() {
        ImageIO.scanForPlugins()
        val providers = ImageIO.getImageReadersBySuffix("avif")
        val serviceFiles = Thread.currentThread().contextClassLoader
            .getResources("META-INF/services/javax.imageio.spi.ImageReaderSpi")
            .toList()
        assertTrue(
            providers.hasNext(),
            "The bundled pure-Java AVIF ImageIO reader must be registered. " +
                "Reader SPI service descriptors: " + serviceFiles.joinToString() +
                    "; ImageIO classes: " + ImageIO::class.java.protectionDomain.codeSource?.location +
                    "; AVIF reader classes: " + java.lang.ClassLoader.getSystemResources("META-INF/services/javax.imageio.spi.ImageReaderSpi").toList() +
                    "; classpath: " + System.getProperty("java.class.path"),
        )
    }

    @Test
    fun registersBundledTwelveMonkeysReaders() {
        ImageIO.scanForPlugins()
        val expectedSuffixes = setOf("pcx", "psd", "pbm", "pgm", "ppm", "pfm", "tga", "icns", "iff", "hdr", "sgi", "xwd")
        val availableSuffixes = ImageIO.getReaderFileSuffixes().map(String::lowercase).toSet()
        val missing = expectedSuffixes - availableSuffixes
        assertTrue(
            missing.isEmpty(),
            "Bundled ImageIO readers are missing suffixes: " + missing.joinToString(),
        )
    }

    @Test
    fun rejectsOversizedImageDimensionsBeforeDecodingBitmap() {
        val source = BufferedImage(12, 8, BufferedImage.TYPE_INT_RGB)
        val bytes = ByteArrayOutputStream().also { ImageIO.write(source, "png", it) }.toByteArray()
        ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN).putInt(16, 20_000)
        ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN).putInt(20, 6_000)
        val crc = CRC32().apply { update(bytes, 12, 17) }.value.toInt()
        ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN).putInt(29, crc)

        assertFailsWith<IllegalArgumentException> {
            DesktopImageDecoder.decode(bytes)
        }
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
