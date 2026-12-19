package io.github.landwarderer.kon.desktop.reader

import java.awt.image.BufferedImage
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

/**
 * Optional bridge to a device-specific FBInk build.
 *
 * Generic Linux FBInk builds do not expose E-Ink waveform controls. Kon probes the
 * installed binary and only enables hardware refresh when image drawing and waveform
 * selection are both advertised by that device-specific build.
 */
object DesktopEInkHardwareController {
    val supportedWaveforms: Set<String> = setOf("AUTO", "GC16", "GL16", "DU", "A2")

    private const val PROBE_TIMEOUT_SECONDS = 3L
    private const val REFRESH_TIMEOUT_SECONDS = 45L
    private const val MAX_OUTPUT_CHARS = 4_000
    private val availabilityCache = ConcurrentHashMap<String, Boolean>()

    fun isAvailable(executable: String = configuredExecutable()): Boolean {
        if (executable.isBlank() || '\n' in executable || '\r' in executable) return false
        return availabilityCache.computeIfAbsent(executable) { candidate ->
            val output = runCatching {
                execute(listOf(candidate, "--help"), PROBE_TIMEOUT_SECONDS)
            }.getOrNull().orEmpty()
            val normalized = output.lowercase()
            normalized.contains("--image") && normalized.contains("-w, --waveform mode")
        }
    }

    /**
     * Sends a rendered page to the device framebuffer and requests a hardware refresh.
     * This is opt-in and must only be used with an FBInk binary built for the connected reader.
     */
    fun refresh(
        image: BufferedImage,
        waveform: String = "AUTO",
        flash: Boolean = false,
        executable: String = configuredExecutable(),
    ) {
        require(waveform in supportedWaveforms) { "Unsupported E-Ink waveform: $waveform" }
        require(image.width > 0 && image.height > 0) { "The E-Ink page image is empty." }
        check(isAvailable(executable)) {
            "The configured FBInk binary does not expose device waveform controls. " +
                "Install a device-specific FBInk build and set KON_FBINK to its executable path (legacy FUTON_FBINK is also accepted)."
        }

        val imageFile = Files.createTempFile("kon-eink-page-", ".png")
        try {
            restrictPermissions(imageFile)
            check(ImageIO.write(image, "png", imageFile.toFile())) {
                "Kon could not encode the page for the E-Ink framebuffer."
            }

            val command = buildList {
                add(executable)
                add("-g")
                add("file=$imageFile,w=-2,h=-2")
                add("-W")
                add(waveform)
                if (flash) add("-f")
                add("-w")
            }
            execute(command, REFRESH_TIMEOUT_SECONDS)
        } finally {
            Files.deleteIfExists(imageFile)
        }
    }

    private fun configuredExecutable(): String =
        System.getenv("KON_FBINK")?.takeIf { it.isNotBlank() }
            ?: System.getenv("FUTON_FBINK")?.takeIf { it.isNotBlank() }
            ?: "fbink"

    private fun execute(command: List<String>, timeoutSeconds: Long): String {
        val outputFile = Files.createTempFile("kon-fbink-", ".log")
        try {
            val process = try {
                ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(outputFile.toFile())
                    .start()
            } catch (error: IOException) {
                throw IOException("Unable to start FBInk '" + command.first() + "'.", error)
            }
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                throw IOException("FBInk did not finish within " + timeoutSeconds + " seconds.")
            }
            val output = Files.readString(outputFile).take(MAX_OUTPUT_CHARS)
            if (process.exitValue() != 0) {
                throw IOException(
                    "FBInk exited with status " + process.exitValue() + ": " +
                        output.ifBlank { "No diagnostic output was returned." },
                )
            }
            return output
        } finally {
            Files.deleteIfExists(outputFile)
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
