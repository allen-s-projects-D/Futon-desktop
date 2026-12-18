package io.github.landwarderer.futon.desktop.sync

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import javax.crypto.AEADBadTagException

class DesktopSyncCryptoTest {
    private val crypto = DesktopSyncCrypto()

    @Test
    fun snapshotUsesPhoneCompatibleFormatAndRoundTrips() {
        val vaultKey = ByteArray(32) { index -> (index * 7).toByte() }
        val snapshot = """{"schema_version":1,"history":[],"favourites":[]}""".toByteArray()

        val encrypted = crypto.encryptSnapshotBlob(vaultKey, snapshot, "phone-user")
        val restored = crypto.decryptSnapshotBlob(vaultKey, encrypted, "phone-user")

        assertEquals('F'.code.toByte(), encrypted[0])
        assertEquals('S'.code.toByte(), encrypted[1])
        assertEquals('K'.code.toByte(), encrypted[2])
        assertEquals(1.toByte(), encrypted[3])
        assertArrayEquals(snapshot, restored)
        assertThrows(AEADBadTagException::class.java) {
            crypto.decryptSnapshotBlob(vaultKey, encrypted, "different-user")
        }
    }

    @Test
    fun snapshotEncryptionUsesFreshIvForEveryWrite() {
        val key = crypto.generateVaultKey()
        val json = """{"schema_version":1}""".toByteArray()

        val first = crypto.encryptSnapshotBlob(key, json, "user-id")
        val second = crypto.encryptSnapshotBlob(key, json, "user-id")

        assertNotEquals(first.toList(), second.toList())
        assertArrayEquals(json, crypto.decryptSnapshotBlob(key, first, "user-id"))
        assertArrayEquals(json, crypto.decryptSnapshotBlob(key, second, "user-id"))
    }

    @Test
    fun wrappedVaultKeySupportsSignupEmailAndLoginUserIdAad() {
        val wrappingKey = crypto.generateVaultKey()
        val vaultKey = crypto.generateVaultKey()

        val wrapped = crypto.wrapVaultKey(wrappingKey, vaultKey, "reader@example.com")
        val unwrapped = crypto.unwrapVaultKey(
            wrappingKey = wrappingKey,
            wrappedVaultKey = wrapped,
            userId = "user-123",
            email = "Reader@Example.com",
        )

        assertArrayEquals(vaultKey, unwrapped)
    }

    @Test
    fun recoveryKitMatchesPhoneFormatAndRejectsWrongCode() {
        val vaultKey = crypto.generateVaultKey()
        val (code, recoveryKey) = crypto.generateRecoveryCode()
        try {
            assertEquals(64, code.replace("-", "").length)
            assertEquals(code, code.uppercase())
            assertEquals(16, code.split("-").size)
            assertTrue(code.split("-").all { it.length == 4 })
            assertArrayEquals(recoveryKey, crypto.parseRecoveryCode(code.lowercase()))

            val kitJson = crypto.exportRecoveryKit(
                email = "Reader@Example.com",
                userId = "phone-user-42",
                syncUrl = "https://sync.example.test",
                vaultKey = vaultKey,
                recoveryKey = recoveryKey,
            )
            val (document, restoredKey) = crypto.importRecoveryKit(kitJson, crypto.parseRecoveryCode(code))
            try {
                assertEquals(1, document.version)
                assertEquals("reader@example.com", document.email)
                assertEquals("phone-user-42", document.userId)
                assertEquals("https://sync.example.test", document.syncUrl)
                assertArrayEquals(vaultKey, restoredKey)
            } finally {
                restoredKey.fill(0)
            }

            val wrongKey = crypto.generateVaultKey()
            try {
                assertThrows(AEADBadTagException::class.java) {
                    crypto.importRecoveryKit(kitJson, wrongKey)
                }
            } finally {
                wrongKey.fill(0)
            }
            assertThrows(IllegalArgumentException::class.java) {
                crypto.parseRecoveryCode("not-a-recovery-code")
            }
        } finally {
            vaultKey.fill(0)
            recoveryKey.fill(0)
        }
    }

    @Test
    fun kdfParametersRejectWeakOrOversizedSettings() {
        val salt = crypto.generateKdfSaltBase64()
        assertThrows(IllegalArgumentException::class.java) {
            crypto.validateKdfParams(salt, memoryKb = 1024, iterations = 3, parallelism = 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            crypto.validateKdfParams(salt, memoryKb = 65_536, iterations = 2, parallelism = 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            crypto.validateKdfParams(salt, memoryKb = 65_536, iterations = 3, parallelism = 9)
        }
    }
}
