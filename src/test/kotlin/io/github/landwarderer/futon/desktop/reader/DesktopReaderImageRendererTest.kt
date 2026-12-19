package io.github.landwarderer.futon.desktop.reader

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

class DesktopReaderImageRendererTest {
    @Test
    fun rotatesPagesWithoutChangingTheSourceImage() {
        val source = BufferedImage(8, 4, BufferedImage.TYPE_INT_ARGB)
        source.setRGB(0, 0, 0xff123456.toInt())
        val originalPixel = source.getRGB(0, 0)
        val bytes = encode(source)

        val rendered = decode(DesktopReaderImageRenderer.render(
            bytes,
            DesktopReaderSettings(rotationDegrees = 90),
        ))

        assertEquals(4, rendered.width)
        assertEquals(8, rendered.height)
        assertEquals(originalPixel, source.getRGB(0, 0))
    }

    @Test
    fun appliesDarkAndSepiaPalettes() {
        val source = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB)
        source.setRGB(0, 0, 0xff223344.toInt())
        val bytes = encode(source)

        val dark = decode(DesktopReaderImageRenderer.render(bytes, DesktopReaderSettings(palette = "DARK")))
        assertEquals(0xffddccbb.toInt(), dark.getRGB(0, 0))

        val sepia = decode(DesktopReaderImageRenderer.render(bytes, DesktopReaderSettings(palette = "SEPIA")))
        assertNotEquals(source.getRGB(0, 0), sepia.getRGB(0, 0))
        assertNotNull(sepia)
    }

    @Test
    fun cropsAndDoublesTheZoomWithoutMutatingTheInput() {
        val source = BufferedImage(20, 10, BufferedImage.TYPE_INT_ARGB)
        val bytes = encode(source)

        val cropped = decode(DesktopReaderImageRenderer.render(
            bytes,
            DesktopReaderSettings(cropPercent = 20),
        ))
        val zoomed = decode(DesktopReaderImageRenderer.render(
            bytes,
            DesktopReaderSettings(doubleTapZoom = 2f),
            zoomed = true,
        ))

        assertEquals(12, cropped.width)
        assertEquals(6, cropped.height)
        assertEquals(10, zoomed.width)
        assertEquals(5, zoomed.height)
        assertEquals(20, source.width)
        assertEquals(10, source.height)
    }

    @Test
    fun appliesSoftwareEinkToneLevelsAfterOtherTransforms() {
        val source = BufferedImage(8, 4, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until source.height) {
            for (x in 0 until source.width) {
                val gray = (x + y) * 255 / (source.width + source.height - 2)
                source.setRGB(x, y, (0xff shl 24) or (gray shl 16) or (gray shl 8) or gray)
            }
        }
        val rendered = decode(DesktopReaderImageRenderer.render(
            encode(source),
            DesktopReaderSettings(einkMode = true, einkToneLevels = 4, palette = "DARK"),
        ))
        assertEquals(BufferedImage.TYPE_BYTE_GRAY, rendered.type)
        val used = (0 until rendered.width).flatMap { x ->
            (0 until rendered.height).map { y -> rendered.raster.getSample(x, y, 0) }
        }.toSet()
        assertEquals(4, used.size)
    }

    private fun encode(image: BufferedImage): ByteArray =
        ByteArrayOutputStream().also { check(ImageIO.write(image, "png", it)) }.toByteArray()

    private fun decode(bytes: ByteArray?): BufferedImage {
        assertNotNull(bytes)
        return checkNotNull(ImageIO.read(bytes.inputStream()))
    }
}
