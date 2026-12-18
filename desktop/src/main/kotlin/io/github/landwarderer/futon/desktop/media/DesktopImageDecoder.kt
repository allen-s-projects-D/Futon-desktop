package io.github.landwarderer.futon.desktop.media

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import javax.imageio.stream.ImageInputStream

/**
 * Multi-codec decoder for remote pages and CBZ archives.
 *
 * ImageIO plugins (including TwelveMonkeys WebP/TIFF) are preferred. ffmpeg is used as a
 * best-effort desktop codec fallback for AVIF, HEIC, JPEG XL and other host-supported formats.
 * Image dimensions and encoded payload sizes are bounded before returning an image to Compose.
 */
object DesktopImageDecoder {
    const val MAX_ENCODED_BYTES = 64 * 1024 * 1024
    private const val MAX_DECODED_PIXELS = 100_000_000L
    private const val MAX_DECODED_PNG_BYTES = 128L * 1024L * 1024L
    private const val DECODE_TIMEOUT_SECONDS = 30L

    fun decode(bytes: ByteArray): BufferedImage? {
        require(bytes.isNotEmpty() && bytes.size <= MAX_ENCODED_BYTES) {
            "Image is empty or exceeds the desktop image limit."
        }
        ImageIO.scanForPlugins()
        val direct = try {
            decodeWithImageIo(bytes)
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (_: Exception) {
            null
        }
        if (direct != null) return direct
        return decodeWithFfmpeg(bytes)?.let(::validateDimensions)
    }

    private fun decodeWithImageIo(bytes: ByteArray): BufferedImage? =
        decodeWithImageInput { ImageIO.createImageInputStream(ByteArrayInputStream(bytes)) }

    private fun decodeWithImageIo(path: Path): BufferedImage? =
        decodeWithImageInput { ImageIO.createImageInputStream(path.toFile()) }

    private fun decodeWithImageInput(createInput: () -> ImageInputStream?): BufferedImage? {
        val stream = createInput() ?: return null
        stream.use { input ->
            val readers = ImageIO.getImageReaders(input)
            if (!readers.hasNext()) return null
            val reader = readers.next()
            try {
                reader.input = input
                validateDimensions(reader.getWidth(0), reader.getHeight(0))
                return reader.read(0)?.let(::validateDimensions)
            } finally {
                reader.dispose()
            }
        }
    }

    private fun validateDimensions(image: BufferedImage): BufferedImage {
        validateDimensions(image.width, image.height)
        return image
    }

    private fun validateDimensions(width: Int, height: Int) {
        val pixels = width.toLong() * height.toLong()
        require(width > 0 && height > 0 && pixels <= MAX_DECODED_PIXELS) {
            "Image dimensions exceed the desktop reader limit."
        }
    }

    private fun decodeWithFfmpeg(bytes: ByteArray): BufferedImage? {
        val input = Files.createTempFile("futon-image-", ".input")
        val output = Files.createTempFile("futon-image-", ".png")
        try {
            restrictPermissions(input)
            restrictPermissions(output)
            Files.write(input, bytes)
            val process = try {
                ProcessBuilder(
                    "ffmpeg",
                    "-nostdin",
                    "-hide_banner",
                    "-loglevel", "error",
                    "-y",
                    "-i", input.toString(),
                    "-frames:v", "1",
                    "-f", "image2",
                    "-c:v", "png",
                    output.toString(),
                ).redirectErrorStream(true).start()
            } catch (_: IOException) {
                return null
            }
            if (!process.waitFor(DECODE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                throw IOException("The image codec did not finish within the desktop decode limit.")
            }
            if (process.exitValue() != 0 || !Files.isRegularFile(output)) return null
            require(Files.size(output) <= MAX_DECODED_PNG_BYTES) {
                "Decoded image exceeds the desktop image limit."
            }
            return decodeWithImageIo(output)
        } finally {
            Files.deleteIfExists(input)
            Files.deleteIfExists(output)
        }
    }

    private fun restrictPermissions(path: Path) {
        runCatching {
            Files.setPosixFilePermissions(
                path,
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
            )
        }
    }
}
