package io.github.landwarderer.kon.desktop.reader

import io.github.landwarderer.kon.desktop.media.DesktopImageDecoder
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Native desktop page transforms shared by the GTK reader and unit tests.
 *
 * The source image is never mutated. Crop, zoom, rotation, palette conversion and software
 * E-Ink quantization happen before the transformed PNG is handed to GTK.
 */
object DesktopReaderImageRenderer {
    fun render(
        encodedImage: ByteArray?,
        settings: DesktopReaderSettings,
        zoomed: Boolean = false,
    ): ByteArray? {
        if (encodedImage == null) return null
        val decoded = DesktopImageDecoder.decode(encodedImage) ?: return encodedImage
        val zoomFactor = if (zoomed) settings.doubleTapZoom else 1f
        val remainingFraction = (1f - settings.cropPercent / 100f * 2f) / zoomFactor
        val cropWidth = (decoded.width * remainingFraction).roundToInt().coerceIn(1, decoded.width)
        val cropHeight = (decoded.height * remainingFraction).roundToInt().coerceIn(1, decoded.height)
        val cropped = decoded.getSubimage(
            ((decoded.width - cropWidth) / 2).coerceAtLeast(0),
            ((decoded.height - cropHeight) / 2).coerceAtLeast(0),
            cropWidth,
            cropHeight,
        )

        val radians = Math.toRadians(settings.rotationDegrees.toDouble())
        val cosine = abs(kotlin.math.cos(radians))
        val sine = abs(kotlin.math.sin(radians))
        val outputWidth = (cropWidth * cosine + cropHeight * sine).roundToInt().coerceAtLeast(1)
        val outputHeight = (cropHeight * cosine + cropWidth * sine).roundToInt().coerceAtLeast(1)
        val rotated = BufferedImage(outputWidth, outputHeight, BufferedImage.TYPE_INT_ARGB)
        val graphics = rotated.createGraphics()
        try {
            val transform = AffineTransform.getTranslateInstance(outputWidth / 2.0, outputHeight / 2.0)
            transform.rotate(radians)
            transform.translate(-cropWidth / 2.0, -cropHeight / 2.0)
            graphics.drawImage(cropped, transform, null)
        } finally {
            graphics.dispose()
        }

        val colorized = applyPalette(rotated, settings.palette)
        val rendered = if (settings.einkMode) {
            DesktopEInkRenderer.render(colorized, settings.einkToneLevels)
        } else {
            colorized
        }
        val output = ByteArrayOutputStream()
        check(ImageIO.write(rendered, "png", output)) {
            "Unable to encode the transformed reader page."
        }
        return output.toByteArray()
    }

    /**
     * Renders a two-page spread for the native GTK reader.
     *
     * Each page is transformed independently before composition so crop, rotation, palette,
     * zoom, and E-Ink conversion behave exactly like single-page reading. The caller supplies
     * pages in reading order; right-to-left books place the first page on the right.
     */
    fun renderSpread(
        firstEncoded: ByteArray?,
        secondEncoded: ByteArray?,
        settings: DesktopReaderSettings,
        rightToLeft: Boolean = settings.rightToLeft,
        zoomed: Boolean = false,
    ): ByteArray? {
        val firstBytes = render(firstEncoded, settings, zoomed) ?: return null
        val secondBytes = secondEncoded?.let { render(it, settings, zoomed) }
        val first = DesktopImageDecoder.decode(firstBytes) ?: return firstBytes
        val second = secondBytes?.let(DesktopImageDecoder::decode) ?: return firstBytes

        val width = first.width.toLong() + second.width.toLong()
        val height = maxOf(first.height, second.height)
        require(width <= Int.MAX_VALUE && width * height.toLong() <= 100_000_000L) {
            "The two-page spread exceeds the desktop reader image limit."
        }

        val spread = BufferedImage(width.toInt(), height, BufferedImage.TYPE_INT_ARGB)
        val graphics = spread.createGraphics()
        try {
            graphics.color = when (settings.palette) {
                "DARK" -> java.awt.Color(0x24, 0x23, 0x20)
                "AMOLED" -> java.awt.Color.BLACK
                "SEPIA" -> java.awt.Color(0xE8, 0xD8, 0xB5)
                else -> java.awt.Color(0xF5, 0xF0, 0xE6)
            }
            graphics.fillRect(0, 0, spread.width, spread.height)

            val leftPage = if (rightToLeft) second else first
            val rightPage = if (rightToLeft) first else second
            val leftY = (height - leftPage.height) / 2
            val rightY = (height - rightPage.height) / 2
            graphics.drawImage(leftPage, 0, leftY, null)
            graphics.drawImage(rightPage, leftPage.width, rightY, null)
        } finally {
            graphics.dispose()
        }

        val output = ByteArrayOutputStream()
        check(ImageIO.write(spread, "png", output)) {
            "Unable to encode the two-page reader spread."
        }
        return output.toByteArray()
    }

    private fun applyPalette(source: BufferedImage, palette: String): BufferedImage {
        if (palette == "LIGHT") return source
        val result = BufferedImage(source.width, source.height, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until source.height) {
            for (x in 0 until source.width) {
                val argb = source.getRGB(x, y)
                val alpha = (argb ushr 24) and 0xff
                val red = (argb ushr 16) and 0xff
                val green = (argb ushr 8) and 0xff
                val blue = argb and 0xff
                val (nextRed, nextGreen, nextBlue) = when (palette) {
                    "DARK", "AMOLED" -> Triple(255 - red, 255 - green, 255 - blue)
                    "SEPIA" -> Triple(
                        (0.393 * red + 0.769 * green + 0.189 * blue).roundToInt().coerceIn(0, 255),
                        (0.349 * red + 0.686 * green + 0.168 * blue).roundToInt().coerceIn(0, 255),
                        (0.272 * red + 0.534 * green + 0.131 * blue).roundToInt().coerceIn(0, 255),
                    )
                    else -> Triple(red, green, blue)
                }
                result.setRGB(
                    x,
                    y,
                    (alpha shl 24) or (nextRed shl 16) or (nextGreen shl 8) or nextBlue,
                )
            }
        }
        return result
    }
}
