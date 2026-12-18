package io.github.landwarderer.futon.desktop.extensions

import io.github.landwarderer.futon.desktop.extensions.FutonDesktopChapter
import io.github.landwarderer.futon.desktop.extensions.FutonDesktopFilter
import io.github.landwarderer.futon.desktop.extensions.FutonDesktopManga
import io.github.landwarderer.futon.desktop.extensions.FutonDesktopPage
import io.github.landwarderer.futon.desktop.extensions.FutonDesktopSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.IOException

/**
 * Client for a separately installed Suwayomi-Server instance. Suwayomi hosts the
 * Android compatibility runtime that executes Mihon/Tachiyomi APK extensions and
 * exposes their sources through GraphQL; Futon consumes those sources over HTTP.
 */
class SuwayomiServerClient(
    baseUrl: String,
    username: String = "",
    password: String = "",
    private val httpClient: OkHttpClient = OkHttpClient(),
) {
    val serverUrl: HttpUrl = parseSuwayomiServerUrl(baseUrl)
    val imageRequestHeaders: Map<String, String> = if (username.isNotBlank() || password.isNotEmpty()) {
        mapOf("Authorization" to Credentials.basic(username, password))
    } else {
        emptyMap()
    }

    private val graphQlUrl = serverUrl.newBuilder()
        .addPathSegment("api")
        .addPathSegment("graphql")
        .build()
    private val json = Json { ignoreUnknownKeys = true }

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
            val id = value.requiredString("id")
            val numericId = id.toLongOrNull()
                ?: throw IOException("Suwayomi returned an invalid source ID.")
            SuwayomiDesktopSource(
                client = this,
                sourceId = numericId,
                name = value.requiredString("name"),
                language = value["lang"]?.jsonPrimitive?.contentOrNull ?: "und",
                supportsLatestUpdates = value["supportsLatest"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
                    ?: false,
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
        val data = graphQl(
            """
            mutation FutonFetchSourceManga(${': FetchSourceMangaInput!) {
              fetchSourceManga(input: $input) {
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
            """.trimIndent(),
            variables,
        )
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
        val data = graphQl(
            """
            mutation FutonFetchChapters($input: FetchMangaAndChaptersInput!) {
              fetchMangaAndChapters(input: $input) {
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
            """.trimIndent(),
            variables,
        )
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
        val data = graphQl(
            """
            mutation FutonFetchChapterPages($input: FetchChapterPagesInput!) {
              fetchChapterPages(input: $input) {
                pages
                chapter { pageCount }
              }
            }
            """.trimIndent(),
            variables,
        )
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
        imageRequestHeaders.forEach { (name, value) -> requestBuilder.header(name, value) }
        httpClient.newCall(requestBuilder.build()).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("Suwayomi returned HTTP " + response.code + ": " + responseBody.take(350))
            }
            require(responseBody.length <= MAX_GRAPHQL_RESPONSE_CHARS) {
                "Suwayomi returned a response larger than the desktop limit."
            }
            val root = json.parseToJsonElement(responseBody).jsonObject
            val errors = root["errors"]?.jsonArray.orEmpty()
            if (errors.isNotEmpty()) {
                val message = errors.joinToString("; ") { error ->
                    error.jsonObject["message"]?.jsonPrimitive?.contentOrNull ?: "GraphQL request failed"
                }
                throw IOException("Suwayomi GraphQL error: " + message.take(600))
            }
            root["data"]?.jsonObject
                ?: throw IOException("Suwayomi returned no GraphQL data.")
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
            ?: throw IOException("Suwayomi returned an incomplete response (missing $name).")

    private companion object {
        const val MAX_GRAPHQL_RESPONSE_CHARS = 16 * 1024 * 1024
    }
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
}input: FetchSourceMangaInput!) {
              fetchSourceManga(input: ${') {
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
            """.trimIndent(),
            variables,
        )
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
        val data = graphQl(
            """
            mutation FutonFetchChapters($input: FetchMangaAndChaptersInput!) {
              fetchMangaAndChapters(input: $input) {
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
            """.trimIndent(),
            variables,
        )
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
        val data = graphQl(
            """
            mutation FutonFetchChapterPages($input: FetchChapterPagesInput!) {
              fetchChapterPages(input: $input) {
                pages
                chapter { pageCount }
              }
            }
            """.trimIndent(),
            variables,
        )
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
        imageRequestHeaders.forEach { (name, value) -> requestBuilder.header(name, value) }
        httpClient.newCall(requestBuilder.build()).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("Suwayomi returned HTTP " + response.code + ": " + responseBody.take(350))
            }
            require(responseBody.length <= MAX_GRAPHQL_RESPONSE_CHARS) {
                "Suwayomi returned a response larger than the desktop limit."
            }
            val root = json.parseToJsonElement(responseBody).jsonObject
            val errors = root["errors"]?.jsonArray.orEmpty()
            if (errors.isNotEmpty()) {
                val message = errors.joinToString("; ") { error ->
                    error.jsonObject["message"]?.jsonPrimitive?.contentOrNull ?: "GraphQL request failed"
                }
                throw IOException("Suwayomi GraphQL error: " + message.take(600))
            }
            root["data"]?.jsonObject
                ?: throw IOException("Suwayomi returned no GraphQL data.")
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
            ?: throw IOException("Suwayomi returned an incomplete response (missing $name).")

    private companion object {
        const val MAX_GRAPHQL_RESPONSE_CHARS = 16 * 1024 * 1024
    }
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
}input) {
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
            """.trimIndent(),
            variables,
        )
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
        val data = graphQl(
            """
            mutation FutonFetchChapters(${': FetchMangaAndChaptersInput!) {
              fetchMangaAndChapters(input: $input) {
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
            """.trimIndent(),
            variables,
        )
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
        val data = graphQl(
            """
            mutation FutonFetchChapterPages($input: FetchChapterPagesInput!) {
              fetchChapterPages(input: $input) {
                pages
                chapter { pageCount }
              }
            }
            """.trimIndent(),
            variables,
        )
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
        imageRequestHeaders.forEach { (name, value) -> requestBuilder.header(name, value) }
        httpClient.newCall(requestBuilder.build()).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("Suwayomi returned HTTP " + response.code + ": " + responseBody.take(350))
            }
            require(responseBody.length <= MAX_GRAPHQL_RESPONSE_CHARS) {
                "Suwayomi returned a response larger than the desktop limit."
            }
            val root = json.parseToJsonElement(responseBody).jsonObject
            val errors = root["errors"]?.jsonArray.orEmpty()
            if (errors.isNotEmpty()) {
                val message = errors.joinToString("; ") { error ->
                    error.jsonObject["message"]?.jsonPrimitive?.contentOrNull ?: "GraphQL request failed"
                }
                throw IOException("Suwayomi GraphQL error: " + message.take(600))
            }
            root["data"]?.jsonObject
                ?: throw IOException("Suwayomi returned no GraphQL data.")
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
            ?: throw IOException("Suwayomi returned an incomplete response (missing $name).")

    private companion object {
        const val MAX_GRAPHQL_RESPONSE_CHARS = 16 * 1024 * 1024
    }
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
}input: FetchMangaAndChaptersInput!) {
              fetchMangaAndChapters(input: ${') {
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
            """.trimIndent(),
            variables,
        )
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
        val data = graphQl(
            """
            mutation FutonFetchChapterPages($input: FetchChapterPagesInput!) {
              fetchChapterPages(input: $input) {
                pages
                chapter { pageCount }
              }
            }
            """.trimIndent(),
            variables,
        )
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
        imageRequestHeaders.forEach { (name, value) -> requestBuilder.header(name, value) }
        httpClient.newCall(requestBuilder.build()).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("Suwayomi returned HTTP " + response.code + ": " + responseBody.take(350))
            }
            require(responseBody.length <= MAX_GRAPHQL_RESPONSE_CHARS) {
                "Suwayomi returned a response larger than the desktop limit."
            }
            val root = json.parseToJsonElement(responseBody).jsonObject
            val errors = root["errors"]?.jsonArray.orEmpty()
            if (errors.isNotEmpty()) {
                val message = errors.joinToString("; ") { error ->
                    error.jsonObject["message"]?.jsonPrimitive?.contentOrNull ?: "GraphQL request failed"
                }
                throw IOException("Suwayomi GraphQL error: " + message.take(600))
            }
            root["data"]?.jsonObject
                ?: throw IOException("Suwayomi returned no GraphQL data.")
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
            ?: throw IOException("Suwayomi returned an incomplete response (missing $name).")

    private companion object {
        const val MAX_GRAPHQL_RESPONSE_CHARS = 16 * 1024 * 1024
    }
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
}input) {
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
            """.trimIndent(),
            variables,
        )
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
        val data = graphQl(
            """
            mutation FutonFetchChapterPages(${': FetchChapterPagesInput!) {
              fetchChapterPages(input: $input) {
                pages
                chapter { pageCount }
              }
            }
            """.trimIndent(),
            variables,
        )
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
        imageRequestHeaders.forEach { (name, value) -> requestBuilder.header(name, value) }
        httpClient.newCall(requestBuilder.build()).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("Suwayomi returned HTTP " + response.code + ": " + responseBody.take(350))
            }
            require(responseBody.length <= MAX_GRAPHQL_RESPONSE_CHARS) {
                "Suwayomi returned a response larger than the desktop limit."
            }
            val root = json.parseToJsonElement(responseBody).jsonObject
            val errors = root["errors"]?.jsonArray.orEmpty()
            if (errors.isNotEmpty()) {
                val message = errors.joinToString("; ") { error ->
                    error.jsonObject["message"]?.jsonPrimitive?.contentOrNull ?: "GraphQL request failed"
                }
                throw IOException("Suwayomi GraphQL error: " + message.take(600))
            }
            root["data"]?.jsonObject
                ?: throw IOException("Suwayomi returned no GraphQL data.")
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
            ?: throw IOException("Suwayomi returned an incomplete response (missing $name).")

    private companion object {
        const val MAX_GRAPHQL_RESPONSE_CHARS = 16 * 1024 * 1024
    }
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
}input: FetchChapterPagesInput!) {
              fetchChapterPages(input: ${') {
                pages
                chapter { pageCount }
              }
            }
            """.trimIndent(),
            variables,
        )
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
        imageRequestHeaders.forEach { (name, value) -> requestBuilder.header(name, value) }
        httpClient.newCall(requestBuilder.build()).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("Suwayomi returned HTTP " + response.code + ": " + responseBody.take(350))
            }
            require(responseBody.length <= MAX_GRAPHQL_RESPONSE_CHARS) {
                "Suwayomi returned a response larger than the desktop limit."
            }
            val root = json.parseToJsonElement(responseBody).jsonObject
            val errors = root["errors"]?.jsonArray.orEmpty()
            if (errors.isNotEmpty()) {
                val message = errors.joinToString("; ") { error ->
                    error.jsonObject["message"]?.jsonPrimitive?.contentOrNull ?: "GraphQL request failed"
                }
                throw IOException("Suwayomi GraphQL error: " + message.take(600))
            }
            root["data"]?.jsonObject
                ?: throw IOException("Suwayomi returned no GraphQL data.")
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
            ?: throw IOException("Suwayomi returned an incomplete response (missing $name).")

    private companion object {
        const val MAX_GRAPHQL_RESPONSE_CHARS = 16 * 1024 * 1024
    }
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
}input) {
                pages
                chapter { pageCount }
              }
            }
            """.trimIndent(),
            variables,
        )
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
        imageRequestHeaders.forEach { (name, value) -> requestBuilder.header(name, value) }
        httpClient.newCall(requestBuilder.build()).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("Suwayomi returned HTTP " + response.code + ": " + responseBody.take(350))
            }
            require(responseBody.length <= MAX_GRAPHQL_RESPONSE_CHARS) {
                "Suwayomi returned a response larger than the desktop limit."
            }
            val root = json.parseToJsonElement(responseBody).jsonObject
            val errors = root["errors"]?.jsonArray.orEmpty()
            if (errors.isNotEmpty()) {
                val message = errors.joinToString("; ") { error ->
                    error.jsonObject["message"]?.jsonPrimitive?.contentOrNull ?: "GraphQL request failed"
                }
                throw IOException("Suwayomi GraphQL error: " + message.take(600))
            }
            root["data"]?.jsonObject
                ?: throw IOException("Suwayomi returned no GraphQL data.")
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
            ?: throw IOException("Suwayomi returned an incomplete response (missing $name).")

    private companion object {
        const val MAX_GRAPHQL_RESPONSE_CHARS = 16 * 1024 * 1024
    }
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
