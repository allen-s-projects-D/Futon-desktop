package io.github.landwarderer.futon.desktop.extensions

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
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

    private fun mockResponse(request: Request, status: Int, payload: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(status)
            .message(if (status in 200..299) "OK" else "Unauthorized")
            .body(payload.toResponseBody("application/json".toMediaType()))
            .build()

}
