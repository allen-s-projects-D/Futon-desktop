package io.github.landwarderer.futon.desktop.source

import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DesktopSourceConfigStoreTest {
    @Test
    fun valuesAreScopedBySourceAndPersisted() {
        val directory = Files.createTempDirectory("futon-source-config")
        val store = DesktopSourceConfigStore(directory)
        store.put("Reader One", "domain", "mirror.example")
        store.put("Reader One", "show_suspicious", "true")
        store.put("Reader Two", "domain", "other.example")

        val restored = DesktopSourceConfigStore(directory)
        assertEquals("mirror.example", restored.get("Reader One", "domain"))
        assertEquals("true", restored.get("Reader One", "show_suspicious"))
        assertEquals("other.example", restored.get("Reader Two", "domain"))
        assertEquals(null, restored.get("Reader Two", "show_suspicious"))
    }

    @Test
    fun clearingOneKeyDoesNotRemoveOtherSettings() {
        val store = DesktopSourceConfigStore(Files.createTempDirectory("futon-source-config-clear"))
        store.put("Reader", "domain", "mirror.example")
        store.put("Reader", "user_agent", "Futon Desktop")
        store.put("Reader", "domain", null)
        assertEquals(null, store.get("Reader", "domain"))
        assertEquals("Futon Desktop", store.get("Reader", "user_agent"))
    }

    @Test
    fun previouslySavedCloudflareInterceptionIsNeverEnabled() {
        val store = DesktopSourceConfigStore(Files.createTempDirectory("futon-source-config-challenge"))
        store.put("Reader", "intercept_cloudflare", "true")

        val parserConfig = store.createConfig("Reader")
        assertEquals(false, parserConfig[org.koitharu.kotatsu.parsers.config.ConfigKey.InterceptCloudflare(true)])
        assertEquals("true", store.get("Reader", "intercept_cloudflare"))
    }

    @Test
    fun corruptConfigIsNotOverwritten() {
        val directory = Files.createTempDirectory("futon-source-config-corrupt")
        val file = directory.resolve("source-config.json")
        Files.writeString(file, "{broken")
        val store = DesktopSourceConfigStore(directory)
        assertFailsWith<IOException> { store.put("Reader", "domain", "mirror.example") }
        assertEquals("{broken", Files.readString(file))
    }
}
