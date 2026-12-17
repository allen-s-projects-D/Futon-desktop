package io.github.landwarderer.futon.desktop.source

import io.github.landwarderer.futon.desktop.security.InMemoryDesktopSecretStore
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
    fun sourceCredentialsAreLimitedToTheSourceHostAndItsSubdomains() {
        assertTrue(isSourceHostOrSubdomain("example.org", "example.org"))
        assertTrue(isSourceHostOrSubdomain("example.org", "www.example.org"))
        assertTrue(isSourceHostOrSubdomain("example.org", "api.reader.example.org"))
        assertFalse(isSourceHostOrSubdomain("example.org", "attacker-example.org"))
        assertFalse(isSourceHostOrSubdomain("example.org", "example.org.attacker.net"))
        assertFalse(isSourceHostOrSubdomain("example.org", "attacker.net"))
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
}
