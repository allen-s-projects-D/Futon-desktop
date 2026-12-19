package io.github.landwarderer.kon.desktop.reader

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

    @Test
    fun composesTwoPageSpreadsInReadingOrder() {
        val first = BufferedImage(2, 4, BufferedImage.TYPE_INT_ARGB).apply {
            for (y in 0 until height) for (x in 0 until width) setRGB(x, y, 0xffff0000.toInt())
        }
        val second = BufferedImage(3, 4, BufferedImage.TYPE_INT_ARGB).apply {
            for (y in 0 until height) for (x in 0 until width) setRGB(x, y, 0xff0000ff.toInt())
        }
        val settings = DesktopReaderSettings(palette = "LIGHT")

        val leftToRight = decode(
            DesktopReaderImageRenderer.renderSpread(encode(first), encode(second), settings, rightToLeft = false),
        )
        assertEquals(5, leftToRight.width)
        assertEquals(4, leftToRight.height)
        assertEquals(0xffff0000.toInt(), leftToRight.getRGB(0, 1))
        assertEquals(0xff0000ff.toInt(), leftToRight.getRGB(4, 1))

        val rightToLeft = decode(
            DesktopReaderImageRenderer.renderSpread(encode(first), encode(second), settings, rightToLeft = true),
        )
        assertEquals(0xff0000ff.toInt(), rightToLeft.getRGB(0, 1))
        assertEquals(0xffff0000.toInt(), rightToLeft.getRGB(4, 1))
    }

    @Test
    fun spreadWithoutASecondPageFallsBackToSinglePage() {
        val source = BufferedImage(3, 5, BufferedImage.TYPE_INT_ARGB)
        val bytes = encode(source)
        val rendered = decode(
            DesktopReaderImageRenderer.renderSpread(bytes, null, DesktopReaderSettings(palette = "LIGHT")),
        )
        assertEquals(3, rendered.width)
        assertEquals(5, rendered.height)
    }

    private fun encode(image: BufferedImage): ByteArray =
        ByteArrayOutputStream().also { check(ImageIO.write(image, "png", it)) }.toByteArray()

    private fun decode(bytes: ByteArray?): BufferedImage {
        assertNotNull(bytes)
        return checkNotNull(ImageIO.read(bytes.inputStream()))
    }
}
