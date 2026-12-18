package io.github.landwarderer.futon.desktop.sync

import io.github.landwarderer.futon.desktop.security.DesktopSecretStore
import io.github.landwarderer.futon.desktop.security.LinuxSecretService
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.util.Base64

data class DesktopRememberedSyncSession(
    val serverUrl: String,
    val email: String,
    val userId: String,
    val accessToken: String,
    val vaultKey: ByteArray,
)

/**
 * Stores the minimum information required to resume an enabled phone-sync session in Linux Secret
 * Service. The master password and the readable sync cache are never stored by this class.
 */
class DesktopSyncRememberedSessionStore(
    private val secretStore: DesktopSecretStore = LinuxSecretService(),
) {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun isAvailable(): Boolean = secretStore.isAvailable()

    fun save(
        serverUrl: String,
        email: String,
        userId: String,
        accessToken: String,
        vaultKey: ByteArray,
    ): Boolean {
        require(serverUrl.startsWith("https://", ignoreCase = true)) { "Remembered sync sessions require HTTPS." }
        require(email.isNotBlank() && email.length <= MAX_EMAIL_CHARS) { "Invalid sync account email." }
        require(userId.isNotBlank() && userId.length <= MAX_USER_ID_CHARS) { "Invalid sync account ID." }
        require(accessToken.isNotBlank() && accessToken.length <= MAX_TOKEN_CHARS) { "Invalid sync access token." }
        require(vaultKey.size == VAULT_KEY_BYTES) { "The sync session requires a 256-bit vault key." }
        if (!secretStore.isAvailable()) return false

        val record = RememberedSessionRecord(
            serverUrl = serverUrl,
            email = email,
            userId = userId,
            accessToken = accessToken,
            vaultKeyBase64 = Base64.getEncoder().encodeToString(vaultKey),
        )
        return secretStore.put(SECRET_KEY, json.encodeToString(record))
    }

    fun load(): DesktopRememberedSyncSession? {
        if (!secretStore.isAvailable()) return null
        val raw = secretStore.get(SECRET_KEY) ?: return null
        val record = try {
            json.decodeFromString<RememberedSessionRecord>(raw)
        } catch (error: Exception) {
            throw IOException("The saved Futon phone-sync session is invalid.", error)
        }
        require(record.schemaVersion == SCHEMA_VERSION) { "Unsupported saved phone-sync session version." }
        require(record.serverUrl.startsWith("https://", ignoreCase = true)) {
            "The saved phone-sync session does not use HTTPS."
        }
        require(record.email.isNotBlank() && record.email.length <= MAX_EMAIL_CHARS) {
            "The saved phone-sync session has an invalid email."
        }
        require(record.userId.isNotBlank() && record.userId.length <= MAX_USER_ID_CHARS) {
            "The saved phone-sync session has an invalid account ID."
        }
        require(record.accessToken.isNotBlank() && record.accessToken.length <= MAX_TOKEN_CHARS) {
            "The saved phone-sync session has an invalid access token."
        }
        val key = try {
            Base64.getDecoder().decode(record.vaultKeyBase64)
        } catch (error: IllegalArgumentException) {
            throw IOException("The saved phone-sync session contains an invalid vault key.", error)
        }
        if (key.size != VAULT_KEY_BYTES) {
            key.fill(0)
            throw IOException("The saved phone-sync session contains an invalid vault key.")
        }
        return DesktopRememberedSyncSession(
            serverUrl = record.serverUrl,
            email = record.email,
            userId = record.userId,
            accessToken = record.accessToken,
            vaultKey = key,
        )
    }

    fun clear(): Boolean {
        if (!secretStore.isAvailable()) return false
        return secretStore.delete(SECRET_KEY)
    }

    @Serializable
    private data class RememberedSessionRecord(
        val schemaVersion: Int = SCHEMA_VERSION,
        val serverUrl: String,
        val email: String,
        val userId: String,
        val accessToken: String,
        val vaultKeyBase64: String,
    )

    private companion object {
        const val SECRET_KEY = "phone-sync-session-v1"
        const val SCHEMA_VERSION = 1
        const val VAULT_KEY_BYTES = 32
        const val MAX_EMAIL_CHARS = 320
        const val MAX_USER_ID_CHARS = 256
        const val MAX_TOKEN_CHARS = 16_384
    }
}
