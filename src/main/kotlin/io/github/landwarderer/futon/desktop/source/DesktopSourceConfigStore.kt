package io.github.landwarderer.futon.desktop.source

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.koitharu.kotatsu.parsers.config.ConfigKey
import org.koitharu.kotatsu.parsers.config.MangaSourceConfig
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission

@Serializable
private data class StoredSourceConfigs(
    val sources: Map<String, Map<String, String>> = emptyMap(),
)

class DesktopSourceConfigStore(
    private val dataDirectory: Path = defaultDataDirectory(),
) {
    private val file = dataDirectory.resolve("source-config.json")
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    @Synchronized
    fun snapshot(sourceName: String): Map<String, String> =
        read().sources[sourceName].orEmpty()

    @Synchronized
    fun get(sourceName: String, key: String): String? =
        read().sources[sourceName]?.get(key)

    @Synchronized
    fun put(sourceName: String, key: String, value: String?) {
        require(sourceName.isNotBlank() && sourceName.length <= 200) { "Invalid source name." }
        require(key.isNotBlank() && key.length <= 120) { "Invalid source configuration key." }
        require(value == null || value.length <= MAX_VALUE_CHARS) { "Source configuration value is too long." }
        if (key == "domain" && value != null) {
            require(DOMAIN_PATTERN.matches(value)) { "Enter a valid source host name, optionally followed by a port." }
        }
        if (key == "user_agent" && value != null) {
            require('\r' !in value && '\n' !in value) { "User agents cannot contain line breaks." }
        }
        val current = read().sources.mapValues { it.value.toMutableMap() }.toMutableMap()
        val values = current[sourceName] ?: linkedMapOf<String, String>().also { current[sourceName] = it }
        if (value == null) values.remove(key) else values[key] = value
        if (values.isEmpty()) current.remove(sourceName)
        write(StoredSourceConfigs(current.mapValues { it.value.toMap() }))
    }

    fun createConfig(sourceName: String): MangaSourceConfig =
        PersistentMangaSourceConfig(sourceName, this)

    private fun read(): StoredSourceConfigs {
        if (!Files.isRegularFile(file)) return StoredSourceConfigs()
        return try {
            json.decodeFromString<StoredSourceConfigs>(Files.readString(file))
        } catch (error: Exception) {
            throw IOException("The Futon per-source configuration file is invalid. It was not overwritten.", error)
        }
    }

    private fun write(value: StoredSourceConfigs) {
        Files.createDirectories(dataDirectory)
        restrictPermissions(dataDirectory, DIRECTORY_PERMISSIONS)
        val temporary = Files.createTempFile(dataDirectory, ".source-config-", ".tmp")
        try {
            Files.writeString(
                temporary,
                json.encodeToString(value),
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
        private const val MAX_VALUE_CHARS = 8_192
        private val DOMAIN_PATTERN = Regex("[A-Za-z0-9.-]+(?::[0-9]{1,5})?")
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

private class PersistentMangaSourceConfig(
    private val sourceName: String,
    private val store: DesktopSourceConfigStore,
) : MangaSourceConfig {
    @Suppress("UNCHECKED_CAST")
    override fun <T> get(key: ConfigKey<T>): T {
        // This option is intentionally ignored: automatic Cloudflare/CAPTCHA bypass is unsupported.
        if (key is ConfigKey.InterceptCloudflare) return false as T
        val raw = store.get(sourceName, key.key) ?: return key.defaultValue
        val parsed: Any? = when (key.defaultValue) {
            is Boolean -> raw.toBooleanStrictOrNull() ?: key.defaultValue
            is String -> raw
            null -> raw.takeIf { it.isNotEmpty() }
            else -> key.defaultValue
        }
        return (parsed ?: key.defaultValue) as T
    }
}
