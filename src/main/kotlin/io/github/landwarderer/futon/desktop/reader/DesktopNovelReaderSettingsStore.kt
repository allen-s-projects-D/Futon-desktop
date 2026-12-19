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
data class DesktopNovelReaderSettings(
    val fontSizeSp: Float = 18f,
    val theme: String = "DARK",
    val customBackgroundColor: String = "#141414",
    val customTextColor: String = "#E0E0E0",
    val fontFamily: String = "serif",
    val lineSpacingMultiplier: Float = 1.6f,
    val paragraphMarginEm: Float = 1f,
    val pageMarginDp: Int = 18,
    val textAlignment: String = "LEFT",
    val readingMode: String = "CONTINUOUS_SCROLL",
    val speechRateWpm: Int = DesktopSpeechService.DEFAULT_SPEED,
) {
    fun validated(): DesktopNovelReaderSettings {
        require(fontSizeSp in 12f..36f && fontSizeSp.isFinite()) { "Novel font size must be between 12 and 36 sp." }
        require(theme in THEMES) { "Unknown novel reader theme." }
        require(COLOR_PATTERN.matches(customBackgroundColor) && COLOR_PATTERN.matches(customTextColor)) {
            "Custom reader colors must be six-digit hexadecimal colors."
        }
        require(fontFamily in FONT_FAMILIES) { "Unknown novel reader font family." }
        require(lineSpacingMultiplier in 1f..2.4f && lineSpacingMultiplier.isFinite()) {
            "Novel line spacing must be between 1.0 and 2.4."
        }
        require(paragraphMarginEm in 0f..3f && paragraphMarginEm.isFinite()) {
            "Novel paragraph spacing must be between 0 and 3 em."
        }
        require(pageMarginDp in 0..48) { "Novel page margins must be between 0 and 48 dp." }
        require(textAlignment in TEXT_ALIGNMENTS) { "Unknown novel text alignment." }
        require(readingMode in READING_MODES) { "Unknown novel reading mode." }
        require(speechRateWpm in DesktopSpeechService.MIN_SPEED..DesktopSpeechService.MAX_SPEED) {
            "Novel speech speed must be between ${DesktopSpeechService.MIN_SPEED} and ${DesktopSpeechService.MAX_SPEED} words per minute."
        }
        return this
    }

    companion object {
        val THEMES = setOf("DARK", "LIGHT", "OLED", "AMOLED", "SEPIA", "CUSTOM")
        val FONT_FAMILIES = setOf("serif", "sans-serif", "monospace")
        val TEXT_ALIGNMENTS = setOf("LEFT", "JUSTIFY")
        val READING_MODES = setOf("CONTINUOUS_SCROLL", "PAGED")
        private val COLOR_PATTERN = Regex("#[0-9a-fA-F]{6}")
    }
}

/** Persistent JVM equivalent of Futon's Android NovelReaderSettings. */
class DesktopNovelReaderSettingsStore(
    private val dataDirectory: Path = defaultDataDirectory(),
) {
    private val file = dataDirectory.resolve("novel-reader-settings.json")
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    @Synchronized
    fun load(): DesktopNovelReaderSettings {
        if (!Files.isRegularFile(file)) return DesktopNovelReaderSettings()
        return try {
            json.decodeFromString<DesktopNovelReaderSettings>(Files.readString(file)).validated()
        } catch (error: Exception) {
            throw IOException("The Futon light-novel reader preferences are invalid. They were not overwritten.", error)
        }
    }

    @Synchronized
    fun save(settings: DesktopNovelReaderSettings) {
        val validated = settings.validated()
        Files.createDirectories(dataDirectory)
        restrictPermissions(dataDirectory, DIRECTORY_PERMISSIONS)
        val temporary = Files.createTempFile(dataDirectory, ".novel-reader-settings-", ".tmp")
        try {
            Files.writeString(
                temporary,
                json.encodeToString(validated),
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

    companion object {
        private val DIRECTORY_PERMISSIONS = setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.OWNER_EXECUTE,
        )
        private val FILE_PERMISSIONS = setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
        )

        fun defaultDataDirectory(): Path {
            val xdg = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
            val base = xdg?.let(Path::of) ?: Path.of(System.getProperty("user.home"), ".local", "share")
            return base.resolve("futon")
        }
    }
}
