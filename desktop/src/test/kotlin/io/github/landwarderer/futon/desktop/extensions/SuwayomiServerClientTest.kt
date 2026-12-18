package io.github.landwarderer.futon.desktop.extensions

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SuwayomiServerClientTest {
    @Test
    fun acceptsLocalHttpAndRemoteHttpsServerAddresses() {
        assertEquals("http://127.0.0.1:4567/", parseSuwayomiServerUrl("http://127.0.0.1:4567").toString())
        assertEquals("http://localhost:4567/", parseSuwayomiServerUrl("http://localhost:4567/").toString())
        assertEquals("https://reader.example:443/", parseSuwayomiServerUrl("https://reader.example").toString())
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
}
