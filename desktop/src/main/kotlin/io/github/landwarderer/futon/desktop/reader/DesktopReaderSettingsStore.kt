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
