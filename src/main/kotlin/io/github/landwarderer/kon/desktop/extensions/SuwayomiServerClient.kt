package io.github.landwarderer.kon.desktop.extensions
import io.github.landwarderer.futon.desktop.extensions.*

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Base64

/**
 * Client for a separately installed Suwayomi-Server instance.
 *
 * Suwayomi hosts the Android compatibility runtime that executes Mihon/Tachiyomi
 * APK extensions. Futon consumes installed sources through the server's GraphQL API.
 */
class SuwayomiServerClient(
    baseUrl: String,
    username: String = "",
    password: String = "",
    cookieHeader: String = "",
    private val httpClient: OkHttpClient = OkHttpClient(),
) {
    val serverUrl: HttpUrl = parseSuwayomiServerUrl(baseUrl)
    val imageRequestHeaders: Map<String, String>
        get() = buildMap {
            val token = accessToken?.takeIf { it.isNotBlank() }
            if (token != null) {
                put("Authorization", "Bearer " + token)
            } else if (useBasicAuthentication) {
                put("Authorization", Credentials.basic(authUsername, authPassword))
            }
            if (authCookieHeader.isNotBlank()) put("Cookie", authCookieHeader)
        }

    private val authUsername = username.trim()
    private val authPassword = password
    private val authCookieHeader = cookieHeader.trim()
    private val authMutex = Mutex()
    @Volatile private var authenticationInitialized = false
    @Volatile private var useBasicAuthentication = false
    @Volatile private var accessToken: String? = null
    @Volatile private var refreshToken: String? = null

    private val graphQlUrl = serverUrl.newBuilder()
        .addPathSegment("api")
        .addPathSegment("graphql")
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    init {
        require(authUsername.isBlank() == authPassword.isBlank()) {
            "Enter both the Suwayomi username and password, or leave both empty."
        }
        require(authCookieHeader.length <= MAX_COOKIE_HEADER_CHARS) {
            "The Suwayomi cookie header is too large."
        }
        require('\r' !in authCookieHeader && '\n' !in authCookieHeader) {
            "The Suwayomi cookie header must be a single line."
        }
        if (authUsername.isBlank() || authCookieHeader.isNotBlank()) authenticationInitialized = true
    }

    /**
     * Returns current request headers for a chapter image. Refreshes JWTs only when their
     * embedded expiry is within the safety window, so long chapters don't keep using
     * the token captured when the chapter was opened.
     */
    suspend fun imageRequestHeadersForPage(): Map<String, String> {
        ensureAuthenticated()
        var reauthenticate = false
        authMutex.withLock {
            val token = accessToken
            if (token != null && tokenExpiresSoon(token)) {
                try {
                    if (refreshToken.isNullOrBlank()) {
                        throw IOException("Suwayomi did not issue a refresh token.")
                    }
                    refreshAccessToken()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    if (authUsername.isBlank()) {
                        throw IOException(
                            "The Suwayomi session expired. Reconnect or update the browser cookie.",
                            failure,
                        )
                    }
                    accessToken = null
                    refreshToken = null
                    authenticationInitialized = false
                    useBasicAuthentication = false
                    reauthenticate = true
                }
            }
        }
        if (reauthenticate) ensureAuthenticated()
        return imageRequestHeaders
    }

    private fun tokenExpiresSoon(token: String): Boolean {
        val payload = token.split('.').getOrNull(1) ?: return false
        val expiresAt = runCatching {
            val decoded = Base64.getUrlDecoder().decode(payload)
            val jsonObject = json.parseToJsonElement(decoded.toString(Charsets.UTF_8)).jsonObject
            jsonObject["exp"]?.jsonPrimitive?.longOrNull
        }.getOrNull() ?: return false
        return expiresAt <= System.currentTimeMillis() / 1_000L + JWT_REFRESH_SKEW_SECONDS
    }

    suspend fun discoverSources(): List<SuwayomiDesktopSource> {
        val data = graphQl(
            """
            query FutonSuwayomiSources {
              sources(first: 200) {
                nodes {
                  id
                  name
                  lang
                  supportsLatest
                  homeUrl
                  baseUrl
                }
              }
            }
            """.trimIndent(),
        )
        val sources = data["sources"]?.jsonObject?.get("nodes")?.jsonArray
            ?: throw IOException("Suwayomi did not return its source catalogue.")

        return sources.map { source ->
            val value = source.jsonObject
            val id = value.requiredString("id").toLongOrNull()
                ?: throw IOException("Suwayomi returned an invalid source ID.")
            SuwayomiDesktopSource(
                client = this,
                sourceId = id,
                name = value.requiredString("name"),
                language = value["lang"]?.jsonPrimitive?.contentOrNull ?: "und",
                supportsLatestUpdates = value["supportsLatest"]?.jsonPrimitive?.contentOrNull
                    ?.toBooleanStrictOrNull() ?: false,
                homeUrl = value["homeUrl"]?.jsonPrimitive?.contentOrNull,
                sourceBaseUrl = value["baseUrl"]?.jsonPrimitive?.contentOrNull,
            )
        }.sortedBy { it.name.lowercase() }
    }

    internal suspend fun fetchCatalog(
        sourceId: Long,
        type: String,
        page: Int,
        query: String = "",
        sourceBaseUrl: String? = null,
    ): List<FutonDesktopManga> {
        require(type in setOf("SEARCH", "POPULAR", "LATEST")) { "Unknown Suwayomi catalogue mode." }
        require(page > 0) { "Catalogue page must be positive." }

        val variables = buildJsonObject {
            put(
                "input",
                buildJsonObject {
                    put("source", sourceId)
                    put("type", type)
                    put("page", page)
                    if (type == "SEARCH") put("query", query)
                },
            )
        }
        val inputVariable = 36.toChar().toString() + "input"
        val queryText = """
            mutation FutonFetchSourceManga(INPUT_VARIABLE: FetchSourceMangaInput!) {
              fetchSourceManga(input: INPUT_VARIABLE) {
                mangas {
                  id
                  sourceId
                  url
                  title
                  thumbnailUrl
                  description
                  artist
                  author
                  genre
                  status
                }
                hasNextPage
              }
            }
        """.trimIndent().replace("INPUT_VARIABLE", inputVariable)

        val data = graphQl(queryText, variables)
        val mangas = data["fetchSourceManga"]?.jsonObject?.get("mangas")?.jsonArray
            ?: throw IOException("Suwayomi did not return a manga catalogue.")
        val mangaUrlBase = sourceBaseUrl?.toHttpUrlOrNull() ?: serverUrl
        return mangas.map { it.jsonObject.toDesktopManga(mangaUrlBase) }
    }

    internal suspend fun fetchChapters(mangaId: Int, sourceBaseUrl: HttpUrl): List<FutonDesktopChapter> {
        val variables = buildJsonObject {
            put(
                "input",
                buildJsonObject {
                    put("id", mangaId)
                    put("fetchManga", false)
                    put("fetchChapters", true)
                },
            )
        }
        val inputVariable = 36.toChar().toString() + "input"
        val queryText = """
            mutation FutonFetchChapters(INPUT_VARIABLE: FetchMangaAndChaptersInput!) {
              fetchMangaAndChapters(input: INPUT_VARIABLE) {
                chapters {
                  id
                  url
                  name
                  uploadDate
                  chapterNumber
                  scanlator
                  pageCount
                }
              }
            }
        """.trimIndent().replace("INPUT_VARIABLE", inputVariable)

        val data = graphQl(queryText, variables)
        val chapters = data["fetchMangaAndChapters"]?.jsonObject?.get("chapters")?.jsonArray
            ?: throw IOException("Suwayomi did not return chapter data.")
        return chapters.map { chapter ->
            val value = chapter.jsonObject
            FutonDesktopChapter(
                id = value.requiredString("id"),
                title = value.requiredString("name"),
                url = resolveSuwayomiMediaUrl(sourceBaseUrl, value.requiredString("url")),
                number = value["chapterNumber"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull(),
                scanlator = value["scanlator"]?.jsonPrimitive?.contentOrNull,
                uploadDateMillis = value["uploadDate"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()?.let { timestamp ->
                    if (timestamp in 1L..9_999_999_999L) timestamp * 1_000L else timestamp
                },
            )
        }
    }

    internal suspend fun fetchPages(chapterId: Int): List<FutonDesktopPage> {
        val variables = buildJsonObject {
            put("input", buildJsonObject { put("chapterId", chapterId) })
        }
        val inputVariable = 36.toChar().toString() + "input"
        val queryText = """
            mutation FutonFetchChapterPages(INPUT_VARIABLE: FetchChapterPagesInput!) {
              fetchChapterPages(input: INPUT_VARIABLE) {
                pages
                chapter { pageCount }
              }
            }
        """.trimIndent().replace("INPUT_VARIABLE", inputVariable)

        val data = graphQl(queryText, variables)
        val pages = data["fetchChapterPages"]?.jsonObject?.get("pages")?.jsonArray
            ?: throw IOException("Suwayomi did not return the chapter page list.")
        return pages.mapIndexed { index, page ->
            FutonDesktopPage(
                index = index,
                imageUrl = resolveSuwayomiMediaUrl(serverUrl, page.jsonPrimitive.content),
                referer = serverUrl.toString(),
            )
        }
    }

    private suspend fun graphQl(
        query: String,
        variables: JsonObject = JsonObject(emptyMap()),
    ): JsonObject {
        ensureAuthenticated()
        return try {
            rawGraphQl(query, variables, authorizationHeader())
        } catch (failure: IOException) {
            val unauthorized = failure is SuwayomiUnauthorizedException ||
                (failure as? SuwayomiHttpException)?.statusCode == 401
            if (!unauthorized) throw failure
            if (refreshToken.isNullOrBlank() && authUsername.isBlank()) throw failure
            try {
                if (refreshToken.isNullOrBlank()) {
                    throw IOException("Suwayomi did not issue a refresh token.")
                }
                refreshAccessToken()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (authUsername.isBlank()) throw failure
                accessToken = null
                refreshToken = null
                authenticationInitialized = false
                useBasicAuthentication = false
                ensureAuthenticated()
            }
            rawGraphQl(query, variables, authorizationHeader())
        }
    }

    private suspend fun ensureAuthenticated() {
        if (authenticationInitialized) return
        authMutex.withLock {
            if (authenticationInitialized) return@withLock
            val inputVariable = 36.toChar().toString() + "input"
            val query = """
                mutation FutonSuwayomiLogin(INPUT_VARIABLE: LoginInput!) {
                  login(input: INPUT_VARIABLE) {
                    accessToken
                    refreshToken
                  }
                }
            """.trimIndent().replace("INPUT_VARIABLE", inputVariable)
            val variables = buildJsonObject {
                put(
                    "input",
                    buildJsonObject {
                        put("username", authUsername)
                        put("password", authPassword)
                    },
                )
            }
            try {
                val data = rawGraphQl(query, variables, null)
                val payload = data["login"]?.jsonObject
                accessToken = payload?.get("accessToken")?.jsonPrimitive?.contentOrNull
                refreshToken = payload?.get("refreshToken")?.jsonPrimitive?.contentOrNull
                if (accessToken.isNullOrBlank()) {
                    throw IOException("Suwayomi login did not return an access token.")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // Older single-user servers use HTTP Basic Auth. The modern ui_login
                // mode exposes the GraphQL login mutation and returns JWT tokens.
                useBasicAuthentication = true
                val basicData = try {
                    rawGraphQl(
                        "query FutonSuwayomiAuthenticationProbe { sources(first: 1) { nodes { id } } }",
                        JsonObject(emptyMap()),
                        Credentials.basic(authUsername, authPassword),
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                if (basicData == null) {
                    throw IOException(
                        "Suwayomi authentication failed. Check the credentials, auth mode, or import the browser cookie from a simple_login session.",
                        failure,
                    )
                }
            }
            authenticationInitialized = true
        }
    }

    private suspend fun refreshAccessToken() {
        val token = refreshToken ?: throw IOException("Suwayomi session expired; sign in again.")
        val inputVariable = 36.toChar().toString() + "input"
        val query = """
            mutation FutonSuwayomiRefresh(INPUT_VARIABLE: RefreshTokenInput!) {
              refreshToken(input: INPUT_VARIABLE) {
                accessToken
              }
            }
        """.trimIndent().replace("INPUT_VARIABLE", inputVariable)
        val variables = buildJsonObject {
            put("input", buildJsonObject { put("refreshToken", token) })
        }
        val data = rawGraphQl(query, variables, null)
        accessToken = data["refreshToken"]?.jsonObject?.get("accessToken")?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: throw IOException("Suwayomi did not return a refreshed access token.")
    }

    private fun authorizationHeader(): String? =
        accessToken?.takeIf { it.isNotBlank() }?.let { "Bearer " + it }
            ?: if (useBasicAuthentication) Credentials.basic(authUsername, authPassword) else null

    private suspend fun rawGraphQl(
        query: String,
        variables: JsonObject = JsonObject(emptyMap()),
        authorization: String?,
    ): JsonObject = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("query", query)
            put("variables", variables)
        }
        val body = json.encodeToString(JsonObject.serializer(), payload)
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val requestBuilder = Request.Builder()
            .url(graphQlUrl)
            .header("Accept", "application/json")
            .header("User-Agent", "Futon Desktop")
            .post(body)
        authorization?.let { requestBuilder.header("Authorization", it) }
        if (authCookieHeader.isNotBlank()) requestBuilder.header("Cookie", authCookieHeader)

        httpClient.newCall(requestBuilder.build()).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw SuwayomiHttpException(
                    response.code,
                    "Suwayomi returned HTTP " + response.code + ": " + responseBody.take(350),
                )
            }
            require(responseBody.length <= MAX_GRAPHQL_RESPONSE_CHARS) {
                "Suwayomi returned a response larger than the desktop limit."
            }
            val root = json.parseToJsonElement(responseBody).jsonObject
            val errors = root["errors"]?.jsonArray.orEmpty()
            if (errors.isNotEmpty()) {
                val messages = errors.map { error ->
                    error.jsonObject["message"]?.jsonPrimitive?.contentOrNull ?: "GraphQL request failed"
                }
                val message = messages.joinToString("; ")
                if (messages.any { it.contains("Unauthorized", ignoreCase = true) }) {
                    throw SuwayomiUnauthorizedException(
                        "Suwayomi rejected the current session: " + message.take(600),
                    )
                }
                throw IOException("Suwayomi GraphQL error: " + message.take(600))
            }
            root["data"]?.jsonObject ?: throw IOException("Suwayomi returned no GraphQL data.")
        }
    }

    private fun JsonObject.toDesktopManga(sourceUrlBase: HttpUrl): FutonDesktopManga {
        val rawUrl = requiredString("url")
        return FutonDesktopManga(
            id = requiredString("id"),
            title = requiredString("title"),
            url = resolveSuwayomiMediaUrl(sourceUrlBase, rawUrl),
            coverUrl = this["thumbnailUrl"]?.jsonPrimitive?.contentOrNull
                ?.let { resolveSuwayomiMediaUrl(serverUrl, it) },
            description = this["description"]?.jsonPrimitive?.contentOrNull,
            artist = this["artist"]?.jsonPrimitive?.contentOrNull,
            author = this["author"]?.jsonPrimitive?.contentOrNull,
            status = this["status"]?.jsonPrimitive?.contentOrNull,
            genres = this["genre"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
        )
    }

    private fun JsonObject.requiredString(name: String): String =
        this[name]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw IOException("Suwayomi returned an incomplete response (missing " + name + ").")

    private companion object {
        const val MAX_GRAPHQL_RESPONSE_CHARS = 16 * 1024 * 1024
        const val MAX_COOKIE_HEADER_CHARS = 32_768
        const val JWT_REFRESH_SKEW_SECONDS = 60L
    }

    private class SuwayomiUnauthorizedException(message: String) : IOException(message)

    private class SuwayomiHttpException(
        val statusCode: Int,
        message: String,
    ) : IOException(message)
}

class SuwayomiDesktopSource internal constructor(
    private val client: SuwayomiServerClient,
    private val sourceId: Long,
    override val name: String,
    override val language: String,
    override val supportsLatestUpdates: Boolean,
    private val homeUrl: String?,
    private val sourceBaseUrl: String?,
) : FutonDesktopSource {
    override val id: String = "suwayomi:" + client.serverUrl.host + ":" + sourceId
    override val baseUrl: String = sourceBaseUrl ?: homeUrl ?: client.serverUrl.toString()
    private val sourceUrlBase: HttpUrl = baseUrl.toHttpUrlOrNull() ?: client.serverUrl

    val requestHeaders: Map<String, String> get() = client.imageRequestHeaders

    suspend fun imageRequestHeadersForPage(): Map<String, String> =
        client.imageRequestHeadersForPage()

    override suspend fun search(query: String): List<FutonDesktopManga> =
        search(query, 1, emptyList())

    override suspend fun search(
        query: String,
        page: Int,
        filters: List<FutonDesktopFilter>,
    ): List<FutonDesktopManga> =
        client.fetchCatalog(sourceId, "SEARCH", page, query, baseUrl)

    override suspend fun popular(page: Int): List<FutonDesktopManga> =
        client.fetchCatalog(sourceId, "POPULAR", page, sourceBaseUrl = baseUrl)

    override suspend fun latestUpdates(page: Int): List<FutonDesktopManga> =
        if (supportsLatestUpdates) client.fetchCatalog(sourceId, "LATEST", page, sourceBaseUrl = baseUrl) else emptyList()

    override suspend fun chapters(manga: FutonDesktopManga): List<FutonDesktopChapter> =
        client.fetchChapters(
            manga.id.toIntOrNull() ?: throw IOException("Invalid Suwayomi manga ID."),
            sourceUrlBase,
        )

    override suspend fun pages(chapter: FutonDesktopChapter): List<FutonDesktopPage> =
        client.fetchPages(chapter.id.toIntOrNull() ?: throw IOException("Invalid Suwayomi chapter ID."))

    override suspend fun read(chapter: FutonDesktopChapter): String =
        pages(chapter).mapNotNull { it.imageUrl }.joinToString("\n")
}

/** Allows plain HTTP only for a loopback Suwayomi instance; remote credentials require HTTPS. */
internal fun parseSuwayomiServerUrl(raw: String): HttpUrl {
    val candidate = raw.trim().trimEnd('/')
    require(candidate.isNotBlank()) { "Enter the Suwayomi server address." }
    val url = candidate.toHttpUrlOrNull()
        ?: throw IllegalArgumentException("Enter a valid HTTP or HTTPS Suwayomi URL.")
    require(url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null) {
        "Do not put credentials, a query, or a fragment in the Suwayomi server URL."
    }
    val loopback = url.host.equals("localhost", ignoreCase = true) ||
        url.host == "127.0.0.1" || url.host == "::1"
    require(url.isHttps || loopback) {
        "Remote Suwayomi servers must use HTTPS so credentials and chapter images are protected."
    }
    return url
}

internal fun resolveSuwayomiMediaUrl(baseUrl: HttpUrl, rawUrl: String): String {
    val absolute = baseUrl.resolve(rawUrl)
        ?: throw IllegalArgumentException("Suwayomi returned an invalid page or manga URL.")
    require(absolute.scheme == baseUrl.scheme && absolute.host == baseUrl.host && absolute.port == baseUrl.port) {
        "Suwayomi returned a media URL outside its configured server origin."
    }
    return absolute.toString()
}
