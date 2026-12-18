package io.github.landwarderer.futon.desktop.source

import okhttp3.HttpUrl.Companion.toHttpUrl
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.sql.DriverManager
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChromiumCookieImporterTest {
    @Test
    fun decryptsV10CookiesAndValidatesModernHostHash() {
        val host = ".example.org"
        val legacy = encrypt("legacy", "peanuts", host, 23)
        assertEquals("legacy", ChromiumCookieImporter.decryptValue(legacy, null, host, 23))
        val modern = encrypt("modern", "secret-key", host, 24)
        assertEquals("modern", ChromiumCookieImporter.decryptValue(modern, "secret-key", host, 24))
        assertEquals(null, ChromiumCookieImporter.decryptValue(modern, "secret-key", ".attacker.org", 24))
    }

    @Test
    fun importsOnlyCookiesForTheSelectedHost() {
        val db = Files.createTempFile("futon-chromium-cookies", ".sqlite")
        DriverManager.getConnection("jdbc:sqlite:" + db.toAbsolutePath().toUri() + "?mode=rw").use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("CREATE TABLE meta (key LONGVARCHAR NOT NULL UNIQUE PRIMARY KEY, value INTEGER)")
                statement.execute("INSERT INTO meta(key, value) VALUES('version', 24)")
                statement.execute("""CREATE TABLE cookies (
                    host_key TEXT, name TEXT, value TEXT, path TEXT, expires_utc INTEGER,
                    is_secure INTEGER, is_httponly INTEGER, encrypted_value BLOB
                )""")
            }
            connection.prepareStatement(
                "INSERT INTO cookies VALUES(?,?,?,?,?,?,?,?)",
            ).use { statement ->
                val expires = System.currentTimeMillis() * 1_000L + 11_644_473_600_000_000L + 3_600_000_000L
                fun add(host: String, name: String, value: String, encrypted: ByteArray?) {
                    statement.setString(1, host)
                    statement.setString(2, name)
                    statement.setString(3, value)
                    statement.setString(4, "/")
                    statement.setLong(5, expires)
                    statement.setInt(6, 1)
                    statement.setInt(7, 1)
                    if (encrypted == null) statement.setNull(8, java.sql.Types.BLOB) else statement.setBytes(8, encrypted)
                    statement.executeUpdate()
                }
                add(".example.org", "plain", "visible", null)
                add(".example.org", "secret", "", encrypt("hidden", "peanuts", ".example.org", 24))
                add(".attacker.org", "foreign", "no", null)
            }
        }
        val profile = ChromiumCookieProfile("Chromium", "Default", db.parent, db, "chromium")
        val result = ChromiumCookieImporter.readCookies(profile, "https://reader.example.org/chapter/1".toHttpUrl())
        assertEquals(setOf("plain", "secret"), result.cookies.map { it.name }.toSet())
        assertTrue(result.cookies.all { it.secure && it.httpOnly })
    }

    private fun encrypt(value: String, password: String, host: String, version: Int): ByteArray {
        var payload = value.toByteArray(StandardCharsets.UTF_8)
        if (version >= 24) {
            payload = java.security.MessageDigest.getInstance("SHA-256")
                .digest(host.toByteArray(StandardCharsets.UTF_8)) + payload
        }
        val spec = PBEKeySpec(password.toCharArray(), "saltysalt".toByteArray(), 1, 128)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
        spec.clearPassword()
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ByteArray(16) { 0x20 }))
        return "v10".toByteArray(StandardCharsets.US_ASCII) + cipher.doFinal(payload)
    }
}
