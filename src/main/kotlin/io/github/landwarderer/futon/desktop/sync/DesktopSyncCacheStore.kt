package io.github.landwarderer.futon.desktop.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest

@Serializable
data class DesktopSyncTombstone(
    val id: String,
    @SerialName("deleted_at") val deletedAt: Long,
    val payload: JsonObject,
)

@Serializable
data class DesktopSyncCache(
    @SerialName("schema_version") val schemaVersion: Int = 1,
    @SerialName("user_id") val userId: String,
    @SerialName("server_url") val serverUrl: String,
    val email: String,
    val snapshot: JsonObject,
    @SerialName("snapshot_version") val snapshotVersion: Long = 0L,
    @SerialName("items_since_timestamp") val itemsSinceTimestamp: Long = 0L,
    @SerialName("last_local_push_timestamp") val lastLocalPushTimestamp: Long = 0L,
    @SerialName("last_snapshot_upload_timestamp") val lastSnapshotUploadTimestamp: Long = 0L,
    @SerialName("may_upload_initial_snapshot") val mayUploadInitialSnapshot: Boolean = false,
    @SerialName("last_sync_timestamp") val lastSyncTimestamp: Long = 0L,
    @SerialName("local_changes_pending") val localChangesPending: Boolean = false,
    @SerialName("auto_sync_enabled") val autoSyncEnabled: Boolean = false,
    @SerialName("known_bookmark_ids") val knownBookmarkIds: Set<String> = emptySet(),
    val tombstones: List<DesktopSyncTombstone> = emptyList(),
    @SerialName("decrypt_failures") val decryptFailures: Map<String, Int> = emptyMap(),
)

/**
 * Persists the local sync cursor and complete phone snapshot without writing readable history,
 * bookmarks, account identifiers, or source preferences to disk. The cache is encrypted with the
 * account's 256-bit vault key and authenticated to the account ID.
 *
 * The bearer token is deliberately not persisted. Users re-authenticate after restarting Futon;
 * the encrypted local cache is unlocked only after a successful server login.
 */
class DesktopSyncCacheStore(
    private val baseDirectory: Path = defaultDirectory(),
) {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun load(userId: String, vaultKey: ByteArray, crypto: DesktopSyncCrypto): DesktopSyncCache? {
        val file = fileFor(userId)
        if (!Files.isRegularFile(file)) return null
        val envelope = try {
            Files.readString(file, Charsets.UTF_8)
        } catch (error: IOException) {
            throw IOException("Unable to read the encrypted Futon sync cache.", error)
        }
        val plaintext = crypto.decryptEnvelope(
            key = vaultKey,
            envelope = envelope,
            aad = aad(userId),
        )
        return try {
            val cache = json.decodeFromString<DesktopSyncCache>(plaintext.toString(Charsets.UTF_8))
            require(cache.schemaVersion == SCHEMA_VERSION) {
                "Unsupported local Futon sync cache version: ${cache.schemaVersion}"
            }
            require(cache.userId == userId) { "The local sync cache belongs to another account." }
            cache
        } catch (error: SerializationException) {
            throw IOException("The encrypted Futon sync cache is invalid; it was not overwritten.", error)
        } finally {
            plaintext.fill(0)
        }
    }

    fun save(cache: DesktopSyncCache, vaultKey: ByteArray, crypto: DesktopSyncCrypto) {
        require(cache.schemaVersion == SCHEMA_VERSION) { "Unsupported local sync cache schema." }
        require(cache.userId.isNotBlank()) { "A sync cache must have an account ID." }
        require(vaultKey.size == KEY_BYTES) { "The sync cache requires a 256-bit vault key." }

        val directory = fileFor(cache.userId).parent
        Files.createDirectories(directory)
        restrictPermissions(directory, DIRECTORY_PERMISSIONS)

        val plaintext = json.encodeToString(cache).toByteArray(Charsets.UTF_8)
        val envelope = try {
            crypto.encryptEnvelope(vaultKey, plaintext, aad(cache.userId))
        } finally {
            plaintext.fill(0)
        }
        val temporary = Files.createTempFile(directory, ".sync-cache-", ".tmp")
        try {
            Files.writeString(
                temporary,
                envelope,
                Charsets.UTF_8,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING,
            )
            restrictPermissions(temporary, FILE_PERMISSIONS)
            try {
                Files.move(
                    temporary,
                    fileFor(cache.userId),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, fileFor(cache.userId), StandardCopyOption.REPLACE_EXISTING)
            }
            restrictPermissions(fileFor(cache.userId), FILE_PERMISSIONS)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    fun delete(userId: String) {
        Files.deleteIfExists(fileFor(userId))
    }

    private fun fileFor(userId: String): Path {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(userId.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
        return baseDirectory.resolve("sync").resolve("$digest.vault-cache")
    }

    private fun aad(userId: String) = "desktop-cache:v1:$userId"

    companion object {
        private const val SCHEMA_VERSION = 1
        private const val KEY_BYTES = 32

        private val DIRECTORY_PERMISSIONS = setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.OWNER_EXECUTE,
        )
        private val FILE_PERMISSIONS = setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
        )

        private fun defaultDirectory(): Path {
            val xdg = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
            return (xdg?.let { Path.of(it) }
                ?: Path.of(System.getProperty("user.home"), ".local", "share"))
                .resolve("futon")
        }

        private fun restrictPermissions(path: Path, permissions: Set<PosixFilePermission>) {
            runCatching { Files.setPosixFilePermissions(path, permissions) }
        }
    }
}
