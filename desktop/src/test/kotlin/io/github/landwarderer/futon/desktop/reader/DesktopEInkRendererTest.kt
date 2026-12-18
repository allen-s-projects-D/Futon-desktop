package io.github.landwarderer.futon.desktop.reader

import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertTrue
import kotlin.math.roundToInt

class DesktopEInkRendererTest {
    @Test
    fun rendersToTheRequestedGrayTonePaletteWithoutMutatingSource() {
        val source = BufferedImage(32, 16, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until source.height) for (x in 0 until source.width) {
            val value = (x + y) * 255 / (source.width + source.height - 2)
            source.setRGB(x, y, (0xff shl 24) or (value shl 16) or (value shl 8) or value)
        }
        val original = source.getRGB(12, 8)
        val result = DesktopEInkRenderer.render(source, 4)
        assertNotSame(source, result)
        assertEquals(original, source.getRGB(12, 8))
        assertEquals(BufferedImage.TYPE_BYTE_GRAY, result.type)
        val levels = (0 until result.width).flatMap { x ->
            (0 until result.height).map { y -> result.raster.getSample(x, y, 0) }
        }.toSet()
        assertTrue(levels.all { value ->
            (0..3).any { level -> value == (level * 255f / 3).roundToInt() }
        })
    }

    @Test
    fun rejectsUnsupportedToneLevels() {
        assertFailsWith<IllegalArgumentException> {
            DesktopEInkRenderer.render(BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), 8)
        }
    }
}
