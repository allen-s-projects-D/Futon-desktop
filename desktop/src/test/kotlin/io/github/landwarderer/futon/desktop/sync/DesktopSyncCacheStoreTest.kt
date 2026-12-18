package io.github.landwarderer.futon.desktop.sync

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import javax.crypto.AEADBadTagException

class DesktopSyncCacheStoreTest {
    @TempDir
    lateinit var temporaryDirectory: Path

    @Test
    fun cacheRoundTripsAndDoesNotPersistReadableVaultContent() {
        val store = DesktopSyncCacheStore(temporaryDirectory)
        val crypto = DesktopSyncCrypto()
        val key = ByteArray(32) { it.toByte() }
        val snapshot = buildJsonObject {
            put("schema_version", 1)
            put("history", JsonArray(emptyList()))
            put("settings", buildJsonObject { put("theme", "sepia") })
        }
        val cache = DesktopSyncCache(
            userId = "phone-user",
            serverUrl = "https://sync.example.test",
            email = "reader@example.test",
            snapshot = snapshot,
            snapshotVersion = 8,
            itemsSinceTimestamp = 1000,
            lastLocalPushTimestamp = 900,
            lastSnapshotUploadTimestamp = 800,
            mayUploadInitialSnapshot = true,
            lastSyncTimestamp = 1100,
            localChangesPending = true,
            autoSyncEnabled = true,
        )

        store.save(cache, key, crypto)
        val file = Files.walk(temporaryDirectory).use { paths -> paths.filter { Files.isRegularFile(it) }.findFirst().orElseThrow() }
        val storedBytes = Files.readString(file)

        assertFalse(storedBytes.contains("reader@example.test"))
        assertFalse(storedBytes.contains("sync.example.test"))
        assertFalse(storedBytes.contains("sepia"))
        assertEquals(cache, store.load("phone-user", key, crypto))
    }

    @Test
    fun cacheCannotBeOpenedWithAnotherAccountsVaultKey() {
        val store = DesktopSyncCacheStore(temporaryDirectory)
        val crypto = DesktopSyncCrypto()
        val key = ByteArray(32) { it.toByte() }
        val wrongKey = ByteArray(32) { (it + 1).toByte() }
        val cache = DesktopSyncCache(
            userId = "phone-user",
            serverUrl = "https://sync.example.test",
            email = "reader@example.test",
            snapshot = buildJsonObject { put("schema_version", 1) },
        )

        store.save(cache, key, crypto)

        assertThrows(AEADBadTagException::class.java) {
            store.load("phone-user", wrongKey, crypto)
        }
        assertNull(store.load("different-user", key, crypto))
    }
}
