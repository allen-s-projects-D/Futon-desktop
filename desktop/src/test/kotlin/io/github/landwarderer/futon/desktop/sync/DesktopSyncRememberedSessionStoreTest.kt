package io.github.landwarderer.futon.desktop.sync

import io.github.landwarderer.futon.desktop.security.DesktopSecretStore
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopSyncRememberedSessionStoreTest {
    @Test
    fun savesAndRestoresOnlyTheDeviceSessionMaterial() {
        val secrets = RecordingSecretStore()
        val store = DesktopSyncRememberedSessionStore(secrets)
        val key = ByteArray(32) { (it + 1).toByte() }

        assertTrue(
            store.save(
                serverUrl = "https://sync.example.org",
                email = "reader@example.org",
                userId = "account-123",
                accessToken = "test-access-token",
                vaultKey = key,
            ),
        )

        val saved = secrets.values.values.single()
        assertTrue(saved.contains("test-access-token"))
        assertFalse(saved.contains("masterPassword"))
        assertFalse(saved.contains("password"))
        assertFalse(saved.contains("readable history"))

        val restored = store.load()
        assertEquals("https://sync.example.org", restored?.serverUrl)
        assertEquals("reader@example.org", restored?.email)
        assertEquals("account-123", restored?.userId)
        assertEquals("test-access-token", restored?.accessToken)
        assertContentEquals(key, checkNotNull(restored).vaultKey)

        restored?.vaultKey?.fill(0)
        key.fill(0)
    }

    @Test
    fun clearRemovesTheRememberedSession() {
        val secrets = RecordingSecretStore()
        val store = DesktopSyncRememberedSessionStore(secrets)
        val key = ByteArray(32)
        store.save("https://sync.example.org", "reader@example.org", "account-123", "token", key)

        assertTrue(store.clear())
        assertNull(store.load())
        assertTrue(secrets.values.isEmpty())
        key.fill(0)
    }

    @Test
    fun unavailableKeyringDoesNotPersistSessionMaterial() {
        val secrets = RecordingSecretStore(available = false)
        val store = DesktopSyncRememberedSessionStore(secrets)
        assertFalse(
            store.save(
                "https://sync.example.org",
                "reader@example.org",
                "account-123",
                "token",
                ByteArray(32),
            ),
        )
        assertTrue(secrets.values.isEmpty())
    }

    private class RecordingSecretStore(
        private val available: Boolean = true,
    ) : DesktopSecretStore {
        val values = linkedMapOf<String, String>()

        override fun isAvailable(): Boolean = available
        override fun put(key: String, value: String): Boolean {
            if (!available) return false
            values[key] = value
            return true
        }
        override fun get(key: String): String? = if (available) values[key] else null
        override fun delete(key: String): Boolean = values.remove(key) != null
    }
}
