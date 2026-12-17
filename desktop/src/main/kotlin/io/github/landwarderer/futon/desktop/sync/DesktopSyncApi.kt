package io.github.landwarderer.futon.desktop.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

@Serializable
data class DesktopHealthResponse(
    val status: String,
    val version: String,
    val timestamp: Long,
)

@Serializable
data class DesktopAuthParams(
    @SerialName("kdf_salt") val kdfSalt: String,
    @SerialName("kdf_memory_kb") val kdfMemoryKb: Int,
    @SerialName("kdf_iterations") val kdfIterations: Int,
    @SerialName("kdf_parallelism") val kdfParallelism: Int,
)

@Serializable
data class DesktopRegisterRequest(
    val email: String,
    @SerialName("client_auth_key") val clientAuthKey: String,
    @SerialName("kdf_salt") val kdfSalt: String,
    @SerialName("kdf_memory_kb") val kdfMemoryKb: Int,
    @SerialName("kdf_iterations") val kdfIterations: Int,
    @SerialName("kdf_parallelism") val kdfParallelism: Int,
    @SerialName("wrapped_vault_key") val wrappedVaultKey: String,
)

@Serializable
data class DesktopRegisterResponse(
    val token: String,
    @SerialName("user_id") val userId: String,
    val email: String,
)

@Serializable
data class DesktopLoginRequest(
    val email: String,
    @SerialName("client_auth_key") val clientAuthKey: String,
)

@Serializable
data class DesktopLoginResponse(
    val token: String,
    @SerialName("user_id") val userId: String,
    @SerialName("wrapped_vault_key") val wrappedVaultKey: String,
    @SerialName("kdf_salt") val kdfSalt: String,
    @SerialName("kdf_memory_kb") val kdfMemoryKb: Int,
    @SerialName("kdf_iterations") val kdfIterations: Int,
    @SerialName("kdf_parallelism") val kdfParallelism: Int,
)

@Serializable
data class DesktopVaultMeta(
    val exists: Boolean,
    val version: Long? = null,
    @SerialName("updated_at") val updatedAt: Long? = null,
    @SerialName("size_bytes") val sizeBytes: Long = 0L,
)

@Serializable
data class DesktopVaultUploadResponse(
    val version: Long,
    @SerialName("updated_at") val updatedAt: Long,
    @SerialName("size_bytes") val sizeBytes: Long,
)

@Serializable
private data class DesktopServerError(val error: String)

@Serializable
data class DesktopUserResponse(
    @SerialName("user_id") val userId: String,
    val email: String,
    @SerialName("wrapped_vault_key") val wrappedVaultKey: String,
    @SerialName("kdf_salt") val kdfSalt: String,
    @SerialName("kdf_memory_kb") val kdfMemoryKb: Int,
    @SerialName("kdf_iterations") val kdfIterations: Int,
    @SerialName("kdf_parallelism") val kdfParallelism: Int,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("updated_at") val updatedAt: Long,
)

@Serializable
data class DesktopRotatePasswordRequest(
    @SerialName("old_client_auth_key") val oldClientAuthKey: String,
    @SerialName("new_client_auth_key") val newClientAuthKey: String,
    @SerialName("new_kdf_salt") val newKdfSalt: String,
    @SerialName("new_kdf_memory_kb") val newKdfMemoryKb: Int,
    @SerialName("new_kdf_iterations") val newKdfIterations: Int,
    @SerialName("new_kdf_parallelism") val newKdfParallelism: Int,
    @SerialName("new_wrapped_vault_key") val newWrappedVaultKey: String,
)

@Serializable
data class DesktopRotatePasswordResponse(val status: String)

@Serializable
data class DesktopVaultItem(
    val id: String,
    @SerialName("user_id") val userId: String? = null,
    @SerialName("encrypted_payload") val encryptedPayload: String,
    val version: Long,
    @SerialName("deleted_at") val deletedAt: Long? = null,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("updated_at") val updatedAt: Long,
)

@Serializable
data class DesktopItemsPage(
    val items: List<DesktopVaultItem>,
    @SerialName("server_timestamp") val serverTimestamp: Long,
    @SerialName("next_cursor") val nextCursor: String? = null,
    @SerialName("has_more") val hasMore: Boolean = false,
)

@Serializable
data class DesktopVaultItemUpsert(
    val id: String,
    @SerialName("encrypted_payload") val encryptedPayload: String,
    @SerialName("deleted_at") val deletedAt: Long? = null,
)

@Serializable
data class DesktopPostItemsRequest(val items: List<DesktopVaultItemUpsert>)

@Serializable
data class DesktopPostItemsResponse(
    val synced: List<DesktopVaultItemSyncResult>,
    @SerialName("server_timestamp") val serverTimestamp: Long,
)

@Serializable
data class DesktopVaultItemSyncResult(
    val id: String,
    val version: Long,
    @SerialName("updated_at") val updatedAt: Long,
)

sealed interface DesktopVaultDownload {
    data object NotModified : DesktopVaultDownload
    data object NotFound : DesktopVaultDownload
    data class Snapshot(val version: Long, val encryptedBlob: ByteArray) : DesktopVaultDownload
}

class DesktopSyncApi {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build()

    suspend fun health(baseUrl: String): DesktopHealthResponse = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url(baseUrl, "api/health")).get().build()
        executeJson(request, MAX_JSON_RESPONSE_BYTES)
    }

    suspend fun getAuthParams(baseUrl: String, email: String): DesktopAuthParams = withContext(Dispatchers.IO) {
        val endpoint = url(baseUrl, "api/auth/params").newBuilder()
            .addQueryParameter("email", email)
            .build()
        executeJson(Request.Builder().url(endpoint).get().build(), MAX_JSON_RESPONSE_BYTES)
    }

    suspend fun register(baseUrl: String, payload: DesktopRegisterRequest): DesktopRegisterResponse =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(url(baseUrl, "api/auth/register"))
                .post(jsonBody(payload))
                .build()
            executeJson(request, MAX_JSON_RESPONSE_BYTES)
        }

    suspend fun login(baseUrl: String, payload: DesktopLoginRequest): DesktopLoginResponse =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(url(baseUrl, "api/auth/login"))
                .post(jsonBody(payload))
                .build()
            executeJson(request, MAX_JSON_RESPONSE_BYTES)
        }

    suspend fun me(baseUrl: String, token: String): DesktopUserResponse = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url(baseUrl, "api/auth/me"))
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        executeJson(request, MAX_JSON_RESPONSE_BYTES)
    }

    suspend fun rotatePassword(
        baseUrl: String,
        token: String,
        payload: DesktopRotatePasswordRequest,
    ): DesktopRotatePasswordResponse = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url(baseUrl, "api/auth/rotate-password"))
            .header("Authorization", "Bearer $token")
            .post(jsonBody(payload))
            .build()
        executeJson(request, MAX_JSON_RESPONSE_BYTES)
    }

    suspend fun getItems(
        baseUrl: String,
        token: String,
        sinceTimestampMs: Long? = null,
        limit: Int? = null,
        cursor: String? = null,
    ): DesktopItemsPage = withContext(Dispatchers.IO) {
        val endpoint = url(baseUrl, "api/items").newBuilder()
        if (sinceTimestampMs != null && sinceTimestampMs > 0L) {
            endpoint.addQueryParameter("since", sinceTimestampMs.toString())
        }
        if (limit != null && limit > 0) endpoint.addQueryParameter("limit", limit.toString())
        if (!cursor.isNullOrBlank()) endpoint.addQueryParameter("cursor", cursor)
        val request = Request.Builder()
            .url(endpoint.build())
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        executeJson(request, MAX_JSON_RESPONSE_BYTES)
    }

    suspend fun postItems(
        baseUrl: String,
        token: String,
        payload: DesktopPostItemsRequest,
    ): DesktopPostItemsResponse = withContext(Dispatchers.IO) {
        val body = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        require(body.size <= MAX_ITEMS_REQUEST_BYTES) {
            "Granular sync payload exceeds the phone sync server's 2 MiB limit."
        }
        val request = Request.Builder()
            .url(url(baseUrl, "api/items"))
            .header("Authorization", "Bearer $token")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        executeJson(request, MAX_JSON_RESPONSE_BYTES)
    }

    suspend fun vaultMeta(baseUrl: String, token: String): DesktopVaultMeta = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url(baseUrl, "api/vault/sync/meta"))
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        executeJson(request, MAX_JSON_RESPONSE_BYTES)
    }

    suspend fun downloadVault(
        baseUrl: String,
        token: String,
        knownVersion: Long? = null,
    ): DesktopVaultDownload = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(url(baseUrl, "api/vault/sync"))
            .header("Authorization", "Bearer $token")
            .get()
        if (knownVersion != null && knownVersion > 0L) {
            builder.header("If-None-Match", "\"$knownVersion\"")
        }
        client.newCall(builder.build()).execute().use { response ->
            when (response.code) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> DesktopVaultDownload.NotModified
                HttpURLConnection.HTTP_NOT_FOUND -> DesktopVaultDownload.NotFound
                in 200..299 -> {
                    val version = parseEtagVersion(response.header("ETag"))
                        ?: throw DesktopSyncException(response.code, "Sync server did not return a valid vault version.")
                    DesktopVaultDownload.Snapshot(
                        version = version,
                        encryptedBlob = boundedBody(response, MAX_VAULT_BYTES),
                    )
                }
                else -> throw parseError(response)
            }
        }
    }

    suspend fun uploadVault(
        baseUrl: String,
        token: String,
        encryptedBlob: ByteArray,
        expectedVersion: Long? = null,
    ): DesktopVaultUploadResponse = withContext(Dispatchers.IO) {
        require(encryptedBlob.size <= MAX_VAULT_BYTES) { "The encrypted vault exceeds the server's 25 MiB limit." }
        val builder = Request.Builder()
            .url(url(baseUrl, "api/vault/sync"))
            .header("Authorization", "Bearer $token")
            .post(encryptedBlob.toRequestBody(OCTET_STREAM))
        if (expectedVersion != null && expectedVersion > 0L) {
            builder.header("If-Match", "\"$expectedVersion\"")
        }
        executeJson(builder.build(), MAX_JSON_RESPONSE_BYTES)
    }

    private inline fun <reified T> executeJson(request: Request, maxBytes: Int): T {
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw parseError(response)
            val body = boundedBody(response, maxBytes).toString(Charsets.UTF_8)
            return json.decodeFromString<T>(body)
        }
    }

    private inline fun <reified T> jsonBody(value: T) =
        json.encodeToString(value).toRequestBody(JSON_MEDIA_TYPE)

    private fun boundedBody(response: okhttp3.Response, maxBytes: Int): ByteArray {
        val body = response.body ?: throw DesktopSyncException(response.code, "Sync server returned an empty response.")
        if (body.contentLength() > maxBytes) {
            throw DesktopSyncException(response.code, "Sync response exceeds the permitted size.")
        }
        val buffer = Buffer()
        val source = body.source()
        var total = 0L
        while (true) {
            val count = source.read(buffer, 8_192L)
            if (count == -1L) break
            total += count
            if (total > maxBytes) {
                throw DesktopSyncException(response.code, "Sync response exceeds the permitted size.")
            }
        }
        return buffer.readByteArray()
    }

    private fun parseError(response: okhttp3.Response): DesktopSyncException {
        val body = runCatching { boundedBody(response, MAX_ERROR_BYTES).toString(Charsets.UTF_8) }
            .getOrNull()
            .orEmpty()
        val message = runCatching { json.decodeFromString<DesktopServerError>(body).error }
            .getOrNull()
            ?.takeIf(String::isNotBlank)
            ?: body.trim('"').ifBlank { response.message.ifBlank { "HTTP ${response.code}" } }
        return DesktopSyncException(response.code, message)
    }

    private fun parseEtagVersion(etag: String?): Long? {
        if (etag.isNullOrBlank()) return null
        return etag.trim().removePrefix("W/").trim().trim('"').toLongOrNull()
    }

    private fun url(baseUrl: String, endpoint: String): HttpUrl {
        val normalized = normalizeHttpsUrl(baseUrl)
        return normalized.toHttpUrl().newBuilder().addPathSegments(endpoint).build()
    }

    fun normalizeBaseUrl(raw: String): String = normalizeHttpsUrl(raw)

    private fun normalizeHttpsUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        require(trimmed.isNotBlank()) { "Enter a sync server address." }
        val candidate = when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.contains("://") -> throw IllegalArgumentException("The sync server must use HTTPS.")
            else -> "https://$trimmed"
        }
        val parsed = candidate.toHttpUrl()
        require(parsed.isHttps) { "The sync server must use HTTPS." }
        require(parsed.username.isEmpty() && parsed.password.isEmpty()) {
            "Do not place account credentials in the sync server URL."
        }
        return parsed.newBuilder().query(null).fragment(null).build().toString().trimEnd('/')
    }

    companion object {
        const val MAX_VAULT_BYTES = 25 * 1024 * 1024
        const val MAX_ITEMS_REQUEST_BYTES = 2 * 1024 * 1024
        private const val MAX_JSON_RESPONSE_BYTES = 16 * 1024 * 1024
        private const val MAX_ERROR_BYTES = 64 * 1024
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val OCTET_STREAM = "application/octet-stream".toMediaType()
    }
}

class DesktopSyncException(
    val statusCode: Int,
    message: String,
) : IllegalStateException(message)
