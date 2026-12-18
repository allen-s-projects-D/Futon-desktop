package io.github.landwarderer.futon.desktop.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.withContext
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.nio.CharBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * JVM implementation of Futon's Android zero-knowledge protocol.
 *
 * Wire compatibility:
 * Argon2id -> HKDF-SHA256 ("auth" and "enc") -> AES-256-GCM.
 * Snapshot bytes are FSK1 + 12-byte IV + encrypted Zstandard payload.
 */
class DesktopSyncCrypto {
    @Serializable
    data class RecoveryKitDocument(
        @SerialName("version") val version: Int = 1,
        @SerialName("email") val email: String,
        @SerialName("user_id") val userId: String,
        @SerialName("sync_url") val syncUrl: String,
        @SerialName("encrypted_vault_key") val encryptedVaultKey: String,
        @SerialName("created_at") val createdAt: Long,
    )

    data class DerivedKeys(
        val clientAuthKeyBase64: String,
        val wrappingKey: ByteArray,
    ) {
        fun clear() {
            wrappingKey.fill(0)
        }
    }

    private val random = SecureRandom()
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    fun normalizeEmail(email: String): String = email.trim().lowercase(java.util.Locale.ROOT)

    fun generateKdfSaltBase64(): String = randomBytes(KDF_SALT_BYTES).toBase64()

    fun generateVaultKey(): ByteArray = randomBytes(KEY_BYTES)

    fun validateKdfParams(
        kdfSaltBase64: String,
        memoryKb: Int,
        iterations: Int,
        parallelism: Int,
    ): ByteArray {
        require(memoryKb in MIN_KDF_MEMORY_KB..MAX_KDF_MEMORY_KB) { "Unsupported Argon2 memory parameter." }
        require(iterations in MIN_KDF_ITERATIONS..MAX_KDF_ITERATIONS) { "Unsupported Argon2 iteration parameter." }
        require(parallelism in MIN_KDF_PARALLELISM..MAX_KDF_PARALLELISM) { "Unsupported Argon2 parallelism." }
        val salt = decodeBase64Strict(kdfSaltBase64)
        require(salt.size >= MIN_KDF_SALT_BYTES) { "The sync server supplied an invalid KDF salt." }
        return salt
    }

    suspend fun deriveKeys(
        password: CharArray,
        kdfSaltBase64: String,
        memoryKb: Int = DEFAULT_KDF_MEMORY_KB,
        iterations: Int = DEFAULT_KDF_ITERATIONS,
        parallelism: Int = DEFAULT_KDF_PARALLELISM,
    ): DerivedKeys = withContext(Dispatchers.Default) {
        val salt = validateKdfParams(kdfSaltBase64, memoryKb, iterations, parallelism)
        val encoded = Charsets.UTF_8.encode(CharBuffer.wrap(password))
        val passwordBytes = ByteArray(encoded.remaining()).also(encoded::get)
        val masterKey = ByteArray(KEY_BYTES)
        try {
            val parameters = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withSalt(salt)
                .withMemoryAsKB(memoryKb)
                .withIterations(iterations)
                .withParallelism(parallelism)
                .build()
            Argon2BytesGenerator().apply { init(parameters) }.generateBytes(passwordBytes, masterKey)

            val authKey = hkdfSha256(masterKey, ByteArray(0), INFO_AUTH, KEY_BYTES)
            val wrappingKey = hkdfSha256(masterKey, ByteArray(0), INFO_ENC, KEY_BYTES)
            try {
                DerivedKeys(authKey.toBase64(), wrappingKey)
            } finally {
                authKey.fill(0)
            }
        } finally {
            passwordBytes.fill(0)
            if (encoded.hasArray()) encoded.array().fill(0)
            masterKey.fill(0)
        }
    }

    fun wrapVaultKey(wrappingKey: ByteArray, vaultKey: ByteArray, aadSubject: String): String {
        require(vaultKey.size == KEY_BYTES) { "Vault key must be 32 bytes." }
        return encryptEnvelope(wrappingKey, vaultKey, aadForWrappedVaultKey(aadSubject))
    }

    fun unwrapVaultKey(
        wrappingKey: ByteArray,
        wrappedVaultKey: String,
        userId: String,
        email: String,
    ): ByteArray {
        return try {
            decryptEnvelope(wrappingKey, wrappedVaultKey, aadForWrappedVaultKey(userId))
        } catch (error: GeneralSecurityException) {
            val emailAad = aadForWrappedVaultKey(normalizeEmail(email))
            if (emailAad == aadForWrappedVaultKey(userId)) throw error
            decryptEnvelope(wrappingKey, wrappedVaultKey, emailAad)
        }
    }

    fun encryptEnvelope(key: ByteArray, plaintext: ByteArray, aad: String): String {
        require(key.size == KEY_BYTES) { "AES-256-GCM key must be 32 bytes." }
        val iv = randomBytes(GCM_IV_BYTES)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return "v1.${iv.toBase64()}.${cipher.doFinal(plaintext).toBase64()}"
    }

    fun decryptEnvelope(key: ByteArray, envelope: String, aad: String): ByteArray {
        require(key.size == KEY_BYTES) { "AES-256-GCM key must be 32 bytes." }
        val parts = envelope.split('.')
        require(parts.size == 3 && parts[0] == "v1") { "Unsupported or malformed encrypted envelope." }
        val iv = decodeBase64Strict(parts[1])
        require(iv.size == GCM_IV_BYTES) { "Invalid AES-GCM IV length." }
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(decodeBase64Strict(parts[2]))
    }

    fun encryptSnapshotBlob(vaultKey: ByteArray, snapshotJson: ByteArray, userId: String): ByteArray {
        require(vaultKey.size == KEY_BYTES) { "Vault key must be 32 bytes." }
        val compressed = ZstdCodec.compress(snapshotJson)
        val iv = randomBytes(GCM_IV_BYTES)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(vaultKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aadForSnapshot(userId).toByteArray(Charsets.UTF_8))
        val ciphertext = cipher.doFinal(compressed)
        return ByteArray(SNAPSHOT_MAGIC.size + iv.size + ciphertext.size).also { output ->
            System.arraycopy(SNAPSHOT_MAGIC, 0, output, 0, SNAPSHOT_MAGIC.size)
            System.arraycopy(iv, 0, output, SNAPSHOT_MAGIC.size, iv.size)
            System.arraycopy(ciphertext, 0, output, SNAPSHOT_MAGIC.size + iv.size, ciphertext.size)
            compressed.fill(0)
        }
    }

    fun decryptSnapshotBlob(vaultKey: ByteArray, blob: ByteArray, userId: String): ByteArray {
        require(vaultKey.size == KEY_BYTES) { "Vault key must be 32 bytes." }
        val minimumSize = SNAPSHOT_MAGIC.size + GCM_IV_BYTES + GCM_TAG_BYTES
        require(blob.size >= minimumSize) { "Encrypted vault snapshot is too short." }
        require(SNAPSHOT_MAGIC.indices.all { blob[it] == SNAPSHOT_MAGIC[it] }) {
            "The file is not a Futon phone-compatible vault snapshot."
        }
        val iv = blob.copyOfRange(SNAPSHOT_MAGIC.size, SNAPSHOT_MAGIC.size + GCM_IV_BYTES)
        val ciphertext = blob.copyOfRange(SNAPSHOT_MAGIC.size + GCM_IV_BYTES, blob.size)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(vaultKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aadForSnapshot(userId).toByteArray(Charsets.UTF_8))
        val compressed = cipher.doFinal(ciphertext)
        return try {
            ZstdCodec.decompress(compressed)
        } finally {
            compressed.fill(0)
        }
    }

    fun generateRecoveryCode(): Pair<String, ByteArray> {
        val key = generateVaultKey()
        val hex = key.joinToString(separator = "") { byte -> "%02X".format(Locale.ROOT, byte) }
        return hex.chunked(4).joinToString("-") to key
    }

    fun parseRecoveryCode(code: String): ByteArray {
        val normalized = code.trim().replace("-", "").replace(" ", "").uppercase(Locale.ROOT)
        require(normalized.length == KEY_BYTES * 2 && normalized.all { it in '0'..'9' || it in 'A'..'F' }) {
            "Invalid recovery code. Enter the 64 hexadecimal characters from the Futon recovery kit."
        }
        return ByteArray(KEY_BYTES) { index ->
            normalized.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }

    fun exportRecoveryKit(
        email: String,
        userId: String,
        syncUrl: String,
        vaultKey: ByteArray,
        recoveryKey: ByteArray,
    ): String {
        require(vaultKey.size == KEY_BYTES && recoveryKey.size == KEY_BYTES) {
            "The Futon recovery kit requires 256-bit keys."
        }
        val document = RecoveryKitDocument(
            email = normalizeEmail(email),
            userId = userId,
            syncUrl = syncUrl,
            encryptedVaultKey = encryptEnvelope(
                recoveryKey,
                vaultKey,
                aadForRecoveryKit(userId),
            ),
            createdAt = System.currentTimeMillis(),
        )
        return json.encodeToString(document)
    }

    fun importRecoveryKit(
        recoveryKitJson: String,
        recoveryKey: ByteArray,
    ): Pair<RecoveryKitDocument, ByteArray> {
        require(recoveryKey.size == KEY_BYTES) { "Recovery code must decode to 32 bytes." }
        val document = json.decodeFromString<RecoveryKitDocument>(recoveryKitJson)
        require(document.version == 1) { "Unsupported Futon recovery kit version: ${document.version}" }
        require(document.userId.isNotBlank() && document.email.contains('@')) {
            "The recovery kit is missing its account identity."
        }
        val recoveredVaultKey = decryptEnvelope(
            recoveryKey,
            document.encryptedVaultKey,
            aadForRecoveryKit(document.userId),
        )
        require(recoveredVaultKey.size == KEY_BYTES) {
            recoveredVaultKey.fill(0)
            "The recovery kit contains an invalid vault key."
        }
        return document to recoveredVaultKey
    }

    fun aadForWrappedVaultKey(subject: String): String = "auth:vault_key:$subject"

    fun aadForSnapshot(userId: String): String = "snapshot:v1:$userId"

    fun aadForRecoveryKit(userId: String): String = "recovery:vault_key:$userId"

    private fun hkdfSha256(
        inputKeyMaterial: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        outputLength: Int,
    ): ByteArray {
        require(outputLength in 1..(255 * SHA256_LENGTH))
        val effectiveSalt = if (salt.isEmpty()) ByteArray(SHA256_LENGTH) else salt
        val extract = hmacSha256(effectiveSalt, inputKeyMaterial)
        val result = ByteArray(outputLength)
        val mac = Mac.getInstance(HMAC_SHA256)
        mac.init(SecretKeySpec(extract, HMAC_SHA256))
        var previous = ByteArray(0)
        var offset = 0
        var counter = 1
        try {
            while (offset < outputLength) {
                mac.reset()
                if (previous.isNotEmpty()) mac.update(previous)
                mac.update(info)
                mac.update(counter.toByte())
                val next = mac.doFinal()
                previous.fill(0)
                previous = next
                val length = minOf(next.size, outputLength - offset)
                System.arraycopy(next, 0, result, offset, length)
                offset += length
                counter++
            }
            return result
        } finally {
            extract.fill(0)
            previous.fill(0)
        }
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC_SHA256)
        mac.init(SecretKeySpec(key, HMAC_SHA256))
        return mac.doFinal(data)
    }

    private fun randomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

    private fun ByteArray.toBase64(): String = Base64.getEncoder().encodeToString(this)

    private fun decodeBase64Strict(value: String): ByteArray = try {
        Base64.getDecoder().decode(value)
    } catch (error: IllegalArgumentException) {
        throw IllegalArgumentException("Invalid base64 in sync payload.", error)
    }

    companion object {
        const val DEFAULT_KDF_MEMORY_KB = 65_536
        const val DEFAULT_KDF_ITERATIONS = 3
        const val DEFAULT_KDF_PARALLELISM = 1
        const val MIN_KDF_MEMORY_KB = 65_536
        const val MAX_KDF_MEMORY_KB = 524_288
        const val MIN_KDF_ITERATIONS = 3
        const val MAX_KDF_ITERATIONS = 32
        const val MIN_KDF_PARALLELISM = 1
        const val MAX_KDF_PARALLELISM = 8
        const val MIN_KDF_SALT_BYTES = 16

        private const val KEY_BYTES = 32
        private const val KDF_SALT_BYTES = 16
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val GCM_TAG_BYTES = 16
        private const val SHA256_LENGTH = 32
        private const val AES_GCM = "AES/GCM/NoPadding"
        private const val HMAC_SHA256 = "HmacSHA256"
        private val INFO_AUTH = "auth".toByteArray(Charsets.UTF_8)
        private val INFO_ENC = "enc".toByteArray(Charsets.UTF_8)
        private val SNAPSHOT_MAGIC = byteArrayOf(0x46, 0x53, 0x4b, 0x01)
    }
}

private object ZstdCodec {
    private const val COMPRESSION_LEVEL = 3
    private const val MAX_DECOMPRESSED_BYTES = 64L * 1024L * 1024L

    fun compress(plain: ByteArray): ByteArray = com.github.luben.zstd.Zstd.compress(plain, COMPRESSION_LEVEL)

    fun decompress(compressed: ByteArray): ByteArray {
        val expectedSize = com.github.luben.zstd.Zstd.getFrameContentSize(compressed)
        require(expectedSize >= 0L && expectedSize <= MAX_DECOMPRESSED_BYTES) {
            "Invalid or oversized Zstandard payload."
        }
        if (expectedSize == 0L) return ByteArray(0)
        val output = ByteArray(expectedSize.toInt())
        val actualSize = com.github.luben.zstd.Zstd.decompress(output, compressed)
        check(!com.github.luben.zstd.Zstd.isError(actualSize)) { "Unable to decompress the Futon vault snapshot." }
        require(actualSize == expectedSize) { "The decompressed vault size does not match its Zstandard header." }
        return output
    }
}
