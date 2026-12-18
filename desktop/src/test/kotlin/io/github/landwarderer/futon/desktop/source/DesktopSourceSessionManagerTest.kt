package io.github.landwarderer.futon.desktop.source

import io.github.landwarderer.futon.desktop.security.InMemoryDesktopSecretStore
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class DesktopSourceSessionManagerTest {
    @Test
    fun sourceHeadersAndCookiesArePersistedThroughTheSecretStore() {
        val secretStore = InMemoryDesktopSecretStore()
        val manager = DesktopSourceSessionManager(secretStore)
        val result = manager.save(
            sourceName = "Example Source",
            headersText = "Authorization: Bearer test-token\nX-Language: en",
            cookieHeader = "session=example; preference=dark",
        )
        assertTrue(result.persistedToKeyring)
        val restored = DesktopSourceSessionManager(secretStore).load("Example Source")
        assertEquals("Bearer test-token", restored.headers["Authorization"])
        assertEquals("en", restored.headers["X-Language"])
        assertEquals("session=example; preference=dark", restored.cookieHeader)
    }

    @Test
    fun rejectsHeaderInjectionAndHostOverrides() {
        val manager = DesktopSourceSessionManager(InMemoryDesktopSecretStore())
        assertFailsWith<IllegalArgumentException> {
            manager.save("Example", "Authorization: good\r\nInjected: bad", "")
        }
        assertFailsWith<IllegalArgumentException> {
            manager.save("Example", "Host: attacker.example", "")
        }
    }

    @Test
    fun browserHandoffAllowsOnlyTheConfiguredSourceAndSubdomainsOverHttp() {
        assertEquals(
            "https://verify.example.org/login?challenge=1",
            sourceBrowserActionUri("example.org", "https://verify.example.org/login?challenge=1").toString(),
        )
        assertEquals(
            "http://example.org/verify",
            sourceBrowserActionUri("example.org", "http://example.org/verify").toString(),
        )
    }

    @Test
    fun browserHandoffRejectsOtherHostsAndNonWebSchemes() {
        assertFailsWith<IllegalArgumentException> {
            sourceBrowserActionUri("example.org", "https://example.org.attacker.net/")
        }
        assertFailsWith<IllegalArgumentException> {
            sourceBrowserActionUri("example.org", "https://attacker.net/")
        }
        assertFailsWith<IllegalArgumentException> {
            sourceBrowserActionUri("example.org", "file:///etc/passwd")
        }
        assertFailsWith<IllegalArgumentException> {
            sourceBrowserActionUri("example.org", "javascript:alert(1)")
        }
    }

    @Test
    fun sourceCredentialsAreLimitedToTheSourceHostAndItsSubdomains() {
        assertTrue(isSourceHostOrSubdomain("example.org", "example.org"))
        assertTrue(isSourceHostOrSubdomain("example.org", "www.example.org"))
        assertTrue(isSourceHostOrSubdomain("example.org", "api.reader.example.org"))
        assertFalse(isSourceHostOrSubdomain("example.org", "attacker-example.org"))
        assertFalse(isSourceHostOrSubdomain("example.org", "example.org.attacker.net"))
        assertFalse(isSourceHostOrSubdomain("example.org", "attacker.net"))
    }

    @Test
    fun browserSessionCookiesRemainInMemoryAndAreNotPersistedAsLongLivedCredentials() {
        val secrets = InMemoryDesktopSecretStore()
        val manager = DesktopSourceSessionManager(secrets)
        val cookie = okhttp3.Cookie.Builder()
            .name("session").value("temporary").hostOnlyDomain("example.org").path("/")
            .secure().build()

        val imported = manager.importBrowserCookies("Reader", listOf(cookie))
        assertTrue(imported.persistedToKeyring)
        assertEquals(
            setOf("session"),
            manager.browserCookiesFor("Reader", "https://example.org/".toHttpUrl()).map { it.name }.toSet(),
        )
        assertTrue(DesktopSourceSessionManager(secrets).load("Reader").browserCookies.isEmpty())
    }

    @Test
    fun clearingAHostRemovesInMemoryAndKeyringSession() {
        val secrets = InMemoryDesktopSecretStore()
        val manager = DesktopSourceSessionManager(secrets)
        manager.save("Example", "Authorization: Bearer token", "session=abc")
        assertTrue(manager.clear("Example"))
        assertFalse(manager.current("Example").headers.containsKey("Authorization"))
        assertFalse(manager.isPersisted("Example"))
    }

    @Test
    fun browserCookiesAreStoredAndOnlySentToMatchingHostPaths() {
        val secrets = InMemoryDesktopSecretStore()
        val manager = DesktopSourceSessionManager(secrets)
        val domainCookie = okhttp3.Cookie.Builder()
            .name("session").value("secret").domain("example.org").path("/")
            .expiresAt(System.currentTimeMillis() + 60_000).secure().httpOnly().build()
        val hostCookie = okhttp3.Cookie.Builder()
            .name("host-only").value("only").hostOnlyDomain("reader.example.org").path("/chapter")
            .expiresAt(System.currentTimeMillis() + 60_000).build()
        manager.importBrowserCookies("Reader", listOf(domainCookie, hostCookie))
        val restored = DesktopSourceSessionManager(secrets)
        val page = "https://reader.example.org/chapter/1".toHttpUrl()
        assertEquals(setOf("session", "host-only"), restored.browserCookiesFor("Reader", page).map { it.name }.toSet())
        val otherSubdomain = "https://cdn.example.org/chapter/1".toHttpUrl()
        assertEquals(setOf("session"), restored.browserCookiesFor("Reader", otherSubdomain).map { it.name }.toSet())
        val otherPath = "https://reader.example.org/".toHttpUrl()
        assertEquals(setOf("session"), restored.browserCookiesFor("Reader", otherPath).map { it.name }.toSet())
    }

}
