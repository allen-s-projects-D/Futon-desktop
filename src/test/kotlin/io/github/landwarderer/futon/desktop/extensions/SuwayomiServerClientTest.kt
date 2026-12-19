package io.github.landwarderer.futon.desktop.extensions

import io.github.landwarderer.kon.desktop.extensions.SuwayomiServerClient
import io.github.landwarderer.kon.desktop.extensions.parseSuwayomiServerUrl
import io.github.landwarderer.kon.desktop.extensions.resolveSuwayomiMediaUrl

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SuwayomiServerClientTest {
    @Test
    fun acceptsLocalHttpAndRemoteHttpsServerAddresses() {
        assertEquals("http://127.0.0.1:4567/", parseSuwayomiServerUrl("http://127.0.0.1:4567").toString())
        assertEquals("http://localhost:4567/", parseSuwayomiServerUrl("http://localhost:4567/").toString())
        assertEquals("https://reader.example/", parseSuwayomiServerUrl("https://reader.example").toString())
    }

    @Test
    fun rejectsRemoteCleartextAndEmbeddedCredentials() {
        assertFailsWith<IllegalArgumentException> {
            parseSuwayomiServerUrl("http://reader.example:4567")
        }
        assertFailsWith<IllegalArgumentException> {
            parseSuwayomiServerUrl("https://user:password@reader.example")
        }
        assertFailsWith<IllegalArgumentException> {
            parseSuwayomiServerUrl("file:///tmp/suwayomi")
        }
    }

    @Test
    fun refusesMediaUrlsOutsideConfiguredServerOrigin() {
        val server = parseSuwayomiServerUrl("https://reader.example")
        assertEquals(
            "https://reader.example/api/v1/manga/12/chapter/3/page/0",
            resolveSuwayomiMediaUrl(server, "/api/v1/manga/12/chapter/3/page/0"),
        )
        assertFailsWith<IllegalArgumentException> {
            resolveSuwayomiMediaUrl(server, "https://attacker.example/image.png")
        }
    }

    @Test
    fun uiLoginUsesBearerTokenForGraphQlAndImages() = runBlocking {
        val requests = mutableListOf<Pair<Request, String>>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = Buffer().also { request.body?.writeTo(it) }.readUtf8()
            requests += request to body
            val payload = if (body.contains("FutonSuwayomiLogin")) {
                """{"data":{"login":{"accessToken":"access-1","refreshToken":"refresh-1"}}}"""
            } else {
                """{"data":{"sources":{"nodes":[]}}}"""
            }
            mockResponse(request, 200, payload)
        }.build()
        val client = SuwayomiServerClient(
            baseUrl = "http://localhost:4567",
            username = "reader",
            password = "secret",
            httpClient = http,
        )

        assertTrue(client.discoverSources().isEmpty())
        assertEquals(2, requests.size)
        assertNull(requests[0].first.header("Authorization"))
        assertEquals("Bearer access-1", requests[1].first.header("Authorization"))
        assertEquals("Bearer access-1", client.imageRequestHeaders["Authorization"])
    }

    @Test
    fun basicAuthModeFallsBackWhenJwtLoginEndpointIsBlocked() = runBlocking {
        val requests = mutableListOf<Request>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val authorization = request.header("Authorization")
            if (authorization == null) {
                mockResponse(request, 401, """{"error":"Basic authentication required"}""")
            } else {
                mockResponse(request, 200, """{"data":{"sources":{"nodes":[]}}}""")
            }
        }.build()
        val client = SuwayomiServerClient(
            baseUrl = "http://localhost:4567",
            username = "reader",
            password = "secret",
            httpClient = http,
        )

        assertTrue(client.discoverSources().isEmpty())
        assertTrue(requests.size >= 3)
        assertNull(requests.first().header("Authorization"))
        assertTrue(requests.drop(1).all { it.header("Authorization")?.startsWith("Basic ") == true })
        assertTrue(client.imageRequestHeaders["Authorization"]?.startsWith("Basic ") == true)
    }

    @Test
    fun refreshesExpiredJwtBeforeRetryingGraphQlRequest() = runBlocking {
        val requests = mutableListOf<Pair<Request, String>>()
        var sourceAttempts = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = Buffer().also { request.body?.writeTo(it) }.readUtf8()
            requests += request to body
            when {
                body.contains("FutonSuwayomiLogin") ->
                    mockResponse(request, 200, """{"data":{"login":{"accessToken":"old-access","refreshToken":"refresh-1"}}}""")
                body.contains("FutonSuwayomiRefresh") ->
                    mockResponse(request, 200, """{"data":{"refreshToken":{"accessToken":"new-access"}}}""")
                else -> {
                    sourceAttempts++
                    if (request.header("Authorization") == "Bearer old-access") {
                        mockResponse(request, 401, """{"error":"expired"}""")
                    } else {
                        mockResponse(request, 200, """{"data":{"sources":{"nodes":[]}}}""")
                    }
                }
            }
        }.build()
        val client = SuwayomiServerClient(
            baseUrl = "http://localhost:4567",
            username = "reader",
            password = "secret",
            httpClient = http,
        )

        assertTrue(client.discoverSources().isEmpty())
        assertEquals(2, sourceAttempts)
        assertEquals("Bearer new-access", requests.last().first.header("Authorization"))
        assertEquals("Bearer new-access", client.imageRequestHeaders["Authorization"])
    }

    @Test
    fun refreshesExpiredJwtWhenGraphQlReturnsUnauthorizedErrorWithHttp200() = runBlocking {
        val requests = mutableListOf<Pair<Request, String>>()
        var sourceAttempts = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = Buffer().also { request.body?.writeTo(it) }.readUtf8()
            requests += request to body
            when {
                body.contains("FutonSuwayomiLogin") ->
                    mockResponse(request, 200, """{"data":{"login":{"accessToken":"old-access","refreshToken":"refresh-1"}}}""")
                body.contains("FutonSuwayomiRefresh") ->
                    mockResponse(request, 200, """{"data":{"refreshToken":{"accessToken":"new-access"}}}""")
                else -> {
                    sourceAttempts++
                    if (request.header("Authorization") == "Bearer old-access") {
                        mockResponse(request, 200, """{"errors":[{"message":"Unauthorized"}]}""")
                    } else {
                        mockResponse(request, 200, """{"data":{"sources":{"nodes":[]}}}""")
                    }
                }
            }
        }.build()
        val client = SuwayomiServerClient(
            baseUrl = "http://localhost:4567",
            username = "reader",
            password = "secret",
            httpClient = http,
        )

        assertTrue(client.discoverSources().isEmpty())
        assertEquals(2, sourceAttempts)
        assertEquals("Bearer new-access", requests.last().first.header("Authorization"))
        assertEquals("Bearer new-access", client.imageRequestHeaders["Authorization"])
    }

    @Test
    fun refreshesJwtBeforeRequestingAnotherChapterImage() = runBlocking {
        val expiresSoon = System.currentTimeMillis() / 1_000L + 30L
        val payload = Base64.getUrlEncoder().withoutPadding().encodeToString(
            """{"exp":$expiresSoon}""".toByteArray(Charsets.UTF_8),
        )
        val nearExpiryToken = "header.$payload.signature"
        var refreshCount = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = Buffer().also { request.body?.writeTo(it) }.readUtf8()
            when {
                body.contains("FutonSuwayomiLogin") -> mockResponse(
                    request,
                    200,
                    """{"data":{"login":{"accessToken":"$nearExpiryToken","refreshToken":"refresh-token"}}}""",
                )
                body.contains("FutonSuwayomiRefresh") -> {
                    refreshCount += 1
                    mockResponse(
                        request,
                        200,
                        """{"data":{"refreshToken":{"accessToken":"fresh-access-token"}}}""",
                    )
                }
                body.contains("FutonSuwayomiSources") -> mockResponse(
                    request,
                    200,
                    """{"data":{"sources":{"nodes":[]}}}""",
                )
                else -> error("Unexpected Suwayomi request: " + body.take(200))
            }
        }.build()
        val client = SuwayomiServerClient(
            baseUrl = "http://localhost:4567",
            username = "reader",
            password = "secret",
            httpClient = http,
        )

        assertTrue(client.discoverSources().isEmpty())
        assertEquals("Bearer fresh-access-token", client.imageRequestHeadersForPage()["Authorization"])
        assertEquals("Bearer fresh-access-token", client.imageRequestHeadersForPage()["Authorization"])
        assertEquals(1, refreshCount)
    }

    @Test
    fun reauthenticatesWhenNearExpiryJwtHasNoRefreshToken() = runBlocking {
        fun tokenExpiringSoon(): String {
            val payload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                """{"exp":${System.currentTimeMillis() / 1_000L + 30L}}""".toByteArray(Charsets.UTF_8),
            )
            return "header." + payload + ".signature"
        }

        var loginCount = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = Buffer().also { request.body?.writeTo(it) }.readUtf8()
            when {
                body.contains("FutonSuwayomiLogin") -> {
                    loginCount += 1
                    val token = if (loginCount == 1) tokenExpiringSoon() else "fresh-access-token"
                    mockResponse(
                        request,
                        200,
                        """{"data":{"login":{"accessToken":"$token"}}}""",
                    )
                }
                body.contains("FutonSuwayomiSources") -> mockResponse(
                    request,
                    200,
                    """{"data":{"sources":{"nodes":[]}}}""",
                )
                else -> error("Unexpected Suwayomi request: " + body.take(200))
            }
        }.build()
        val client = SuwayomiServerClient(
            baseUrl = "http://localhost:4567",
            username = "reader",
            password = "secret",
            httpClient = http,
        )

        assertTrue(client.discoverSources().isEmpty())
        assertEquals("Bearer fresh-access-token", client.imageRequestHeadersForPage()["Authorization"])
        assertEquals(2, loginCount)
    }

    @Test
    fun simpleLoginCookieIsUsedForGraphQlAndImageRequests() = runBlocking {
        var request: Request? = null
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            request = chain.request()
            mockResponse(
                chain.request(),
                200,
                """{"data":{"sources":{"nodes":[]}}}""",
            )
        }.build()
        val client = SuwayomiServerClient(
            baseUrl = "http://localhost:4567",
            cookieHeader = "session=verified; suwayomi-server-token=browser-session",
            httpClient = http,
        )

        assertTrue(client.discoverSources().isEmpty())
        assertNull(request?.header("Authorization"))
        assertEquals(
            "session=verified; suwayomi-server-token=browser-session",
            request?.header("Cookie"),
        )
        assertEquals(request?.header("Cookie"), client.imageRequestHeaders["Cookie"])
    }

    @Test
    fun discoversSourcesAndReadsCatalogueChaptersAndPageUrls() = runBlocking {
        val requests = mutableListOf<Pair<Request, String>>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = Buffer().also { request.body?.writeTo(it) }.readUtf8()
            requests += request to body
            val payload = when {
                body.contains("FutonSuwayomiSources") -> """
                    {
                      "data": {
                        "sources": {
                          "nodes": [{
                            "id": 12,
                            "name": "Example Manga",
                            "lang": "en",
                            "supportsLatest": true,
                            "homeUrl": "https://manga.example/",
                            "baseUrl": "https://manga.example"
                          }]
                        }
                      }
                    }
                """.trimIndent()
                body.contains("FutonFetchSourceManga") -> """
                    {
                      "data": {
                        "fetchSourceManga": {
                          "mangas": [{
                            "id": 101,
                            "sourceId": 12,
                            "url": "/manga/example",
                            "title": "Example",
                            "thumbnailUrl": "/api/v1/manga/101/thumbnail",
                            "description": "Test description",
                            "artist": "Artist",
                            "author": "Author",
                            "genre": ["Adventure", "Fantasy"],
                            "status": "ONGOING"
                          }],
                          "hasNextPage": false
                        }
                      }
                    }
                """.trimIndent()
                body.contains("FutonFetchChapters") -> """
                    {
                      "data": {
                        "fetchMangaAndChapters": {
                          "chapters": [{
                            "id": 201,
                            "url": "/read/example/1",
                            "name": "Chapter 1",
                            "uploadDate": 1700000000000,
                            "chapterNumber": 1.0,
                            "scanlator": "Test scanlator",
                            "pageCount": 1
                          }]
                        }
                      }
                    }
                """.trimIndent()
                body.contains("FutonFetchChapterPages") -> """
                    {
                      "data": {
                        "fetchChapterPages": {
                          "pages": ["/api/v1/manga/101/chapter/201/page/0"],
                          "chapter": { "pageCount": 1 }
                        }
                      }
                    }
                """.trimIndent()
                else -> error("Unexpected Suwayomi GraphQL operation: " + body.take(200))
            }
            mockResponse(request, 200, payload)
        }.build()
        val client = SuwayomiServerClient(
            baseUrl = "http://localhost:4567",
            httpClient = http,
        )

        val source = client.discoverSources().single()
        assertEquals("Example Manga", source.name)
        assertEquals("en", source.language)
        assertTrue(source.supportsLatestUpdates)

        val manga = source.popular(1).single()
        assertEquals("101", manga.id)
        assertEquals("Example", manga.title)
        assertEquals("https://manga.example/manga/example", manga.url)
        assertEquals("http://localhost:4567/api/v1/manga/101/thumbnail", manga.coverUrl)
        assertEquals(listOf("Adventure", "Fantasy"), manga.genres)

        val chapter = source.chapters(manga).single()
        assertEquals("201", chapter.id)
        assertEquals("Chapter 1", chapter.title)
        assertEquals(1.0f, chapter.number)
        assertEquals("Test scanlator", chapter.scanlator)
        assertEquals(1700000000000L, chapter.uploadDateMillis)

        val page = source.pages(chapter).single()
        assertEquals(0, page.index)
        assertEquals("http://localhost:4567/api/v1/manga/101/chapter/201/page/0", page.imageUrl)
        assertEquals("http://localhost:4567/", page.referer)
        assertEquals(4, requests.size)
        assertTrue(requests[1].second.contains("fetchSourceManga"))
        assertTrue(requests[2].second.contains("fetchMangaAndChapters"))
        assertTrue(requests[3].second.contains("fetchChapterPages"))
    }

    private fun mockResponse(request: Request, status: Int, payload: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(status)
            .message(if (status in 200..299) "OK" else "Unauthorized")
            .body(payload.toResponseBody("application/json".toMediaType()))
            .build()

}
