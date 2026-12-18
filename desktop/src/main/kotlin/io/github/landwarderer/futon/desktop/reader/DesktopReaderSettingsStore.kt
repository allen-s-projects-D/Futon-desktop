package io.github.landwarderer.futon.desktop.reader

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission

@Serializable
data class DesktopReaderSettings(
    val displayMode: String = "PAGED",
    val rightToLeft: Boolean = false,
    val palette: String = "DARK",
    val fitMode: String = "CONTAIN",
    val orientationMode: String = "AUTO",
    val rotationDegrees: Int = 0,
    val einkMode: Boolean = false,
    val einkToneLevels: Int = 4,
    val einkFlashEnabled: Boolean = false,
    val einkFlashColor: String = "WHITE",
    val einkHardwareRefresh: Boolean = false,
    val einkWaveform: String = "AUTO",
    val cropPercent: Int = 0,
    val tapLeftAction: String = "PREVIOUS",
    val tapCenterAction: String = "TOGGLE_CONTROLS",
    val tapRightAction: String = "NEXT",
    val doubleTapZoom: Float = 2f,
)

class DesktopReaderSettingsStore(
    private val dataDirectory: Path = defaultDataDirectory(),
) {
    private val file = dataDirectory.resolve("reader-settings.json")
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    @Synchronized
    fun load(): DesktopReaderSettings {
        if (!Files.isRegularFile(file)) return DesktopReaderSettings()
        return try {
            json.decodeFromString<DesktopReaderSettings>(Files.readString(file))
        } catch (error: Exception) {
            throw IOException("The Futon reader preferences are invalid. They were not overwritten.", error)
        }
    }

    @Synchronized
    fun save(settings: DesktopReaderSettings) {
        require(settings.displayMode in DISPLAY_MODES) { "Unknown reader display mode." }
        require(settings.palette in PALETTES) { "Unknown reader palette." }
        require(settings.fitMode in FIT_MODES) { "Unknown reader image fit mode." }
        require(settings.orientationMode in ORIENTATION_MODES) { "Unknown reader orientation mode." }
        require(settings.rotationDegrees in ROTATION_DEGREES) { "Reader rotation must be 0, 90, 180, or 270 degrees." }
        require(settings.einkToneLevels in EINK_TONE_LEVELS) { "E-Ink tone levels must be 2, 4, or 16." }
        require(settings.einkFlashColor in EINK_FLASH_COLORS) { "Unknown E-Ink flash color." }
        require(settings.einkWaveform in EINK_WAVEFORMS) { "Unknown E-Ink hardware waveform." }
        require(settings.cropPercent in 0..40) { "Reader crop must be between 0 and 40 percent." }
        require(settings.tapLeftAction in TAP_ACTIONS) { "Unknown left tap action." }
        require(settings.tapCenterAction in TAP_ACTIONS) { "Unknown center tap action." }
        require(settings.tapRightAction in TAP_ACTIONS) { "Unknown right tap action." }
        require(settings.doubleTapZoom in 1.5f..4f) { "Double-tap zoom must be between 1.5x and 4x." }
        Files.createDirectories(dataDirectory)
        restrictPermissions(dataDirectory, DIRECTORY_PERMISSIONS)
        val temporary = Files.createTempFile(dataDirectory, ".reader-settings-", ".tmp")
        try {
            Files.writeString(
                temporary,
                json.encodeToString(settings),
                Charsets.UTF_8,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING,
            )
            restrictPermissions(temporary, FILE_PERMISSIONS)
            try {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING)
            }
            restrictPermissions(file, FILE_PERMISSIONS)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun restrictPermissions(path: Path, permissions: Set<PosixFilePermission>) {
        runCatching { Files.setPosixFilePermissions(path, permissions) }
    }

    private companion object {
        fun defaultDataDirectory(): Path {
            val xdg = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
            val base = xdg?.let { Path.of(it) } ?: Path.of(System.getProperty("user.home"), ".local", "share")
            return base.resolve("futon")
        }

        val DISPLAY_MODES = setOf("PAGED", "DOUBLE_PAGE", "WEBTOON")
        val PALETTES = setOf("LIGHT", "SEPIA", "DARK", "AMOLED")
        val FIT_MODES = setOf("CONTAIN", "COVER", "FILL_WIDTH", "FILL_HEIGHT")
        val ORIENTATION_MODES = setOf("AUTO", "PORTRAIT_PAGE", "LANDSCAPE_SPREAD")
        val ROTATION_DEGREES = setOf(0, 90, 180, 270)
        val EINK_TONE_LEVELS = setOf(2, 4, 16)
        val EINK_FLASH_COLORS = setOf("WHITE", "BLACK")
        val EINK_WAVEFORMS = DesktopEInkHardwareController.supportedWaveforms
        val TAP_ACTIONS = setOf("PREVIOUS", "NEXT", "TOGGLE_CONTROLS", "NONE")
        val DIRECTORY_PERMISSIONS = setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.OWNER_EXECUTE,
        )
        val FILE_PERMISSIONS = setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
        )
    }
}
