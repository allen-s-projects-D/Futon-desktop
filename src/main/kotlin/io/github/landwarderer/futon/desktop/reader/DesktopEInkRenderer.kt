package io.github.landwarderer.futon.desktop.reader

import java.awt.image.BufferedImage
import kotlin.math.roundToInt

/**
 * Software E-Ink tone renderer. Applies grayscale Floyd-Steinberg error diffusion.
 * This changes page pixels only; it does not control hardware refresh, temperature, or ghosting.
 */
object DesktopEInkRenderer {
    val supportedToneLevels: Set<Int> = setOf(2, 4, 16)

    fun render(source: BufferedImage, levels: Int = 4): BufferedImage {
        require(levels in supportedToneLevels) { "E-Ink tone levels must be 2, 4, or 16." }
        val width = source.width
        val height = source.height
        require(width > 0 && height > 0)
        val output = BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY)
        val maxLevel = levels - 1
        val step = 255f / maxLevel
        var currentError = FloatArray(width + 2)
        var nextError = FloatArray(width + 2)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val argb = source.getRGB(x, y)
                val alpha = ((argb ushr 24) and 0xff) / 255f
                val red = ((argb ushr 16) and 0xff).toFloat()
                val green = ((argb ushr 8) and 0xff).toFloat()
                val blue = (argb and 0xff).toFloat()
                val gray = (0.2126f * red + 0.7152f * green + 0.0722f * blue) * alpha + 255f * (1f - alpha)
                val adjusted = (gray + currentError[x + 1]).coerceIn(0f, 255f)
                val level = (adjusted / step).roundToInt().coerceIn(0, maxLevel)
                val quantized = (level * step).roundToInt().coerceIn(0, 255)
                output.raster.setSample(x, y, 0, quantized)
                val error = adjusted - quantized
                if (x + 1 < width) currentError[x + 2] += error * (7f / 16f)
                if (y + 1 < height) {
                    if (x > 0) nextError[x] += error * (3f / 16f)
                    nextError[x + 1] += error * (5f / 16f)
                    if (x + 1 < width) nextError[x + 2] += error * (1f / 16f)
                }
            }
            currentError = nextError
            nextError = FloatArray(width + 2)
        }
        return output
    }
}
