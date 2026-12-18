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
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ChromiumCookieImporterTest {
    @Test
    fun decryptsLinuxV10AndKeyringBackedV11Cookies() {
        val legacy = encrypt("legacy", "peanuts", "v10")
        assertEquals("legacy", ChromiumCookieImporter.decryptValue(legacy, null))
        val protected = encrypt("protected", "secret-key", "v11")
        assertEquals("protected", ChromiumCookieImporter.decryptValue(protected, "secret-key"))
        assertEquals(null, ChromiumCookieImporter.decryptValue(protected, null))
    }

    @Test
    fun reportsTheSelectedSourceHostWhenNoCookiesMatch() {
        val db = Files.createTempFile("futon-chromium-empty-cookies", ".sqlite")
        try {
            DriverManager.getConnection("jdbc:sqlite:" + db.toAbsolutePath()).use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute(
                        """CREATE TABLE cookies (
                            host_key TEXT, name TEXT, value TEXT, path TEXT, expires_utc INTEGER,
                            is_secure INTEGER, is_httponly INTEGER, encrypted_value BLOB
                        )""",
                    )
                }
            }
            val profile = ChromiumCookieProfile("Chromium", "Default", db.parent, db, "chromium")
            val error = assertFailsWith<IllegalArgumentException> {
                ChromiumCookieImporter.readCookies(
                    profile,
                    "https://reader.example.org/chapter/1".toHttpUrl(),
                )
            }
            assertTrue(error.message.orEmpty().contains("reader.example.org"))
        } finally {
            Files.deleteIfExists(db)
        }
    }

    @Test
    fun importsOnlyCookiesForTheSelectedHost() {
        try {
            Class.forName("org.sqlite.JDBC")
        } catch (error: ClassNotFoundException) {
            val resources = java.lang.ClassLoader.getSystemResources("org/sqlite/JDBC.class").toList()
            throw AssertionError(
                "SQLite JDBC driver missing from test runtime. Resources: $resources; " +
                    "classpath: " + System.getProperty("java.class.path"),
                error,
            )
        }
        val db = Files.createTempFile("futon-chromium-cookies", ".sqlite")
        val expires = System.currentTimeMillis() * 1_000L + 11_644_473_600_000_000L + 3_600_000_000L
        DriverManager.getConnection("jdbc:sqlite:" + db.toAbsolutePath()).use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("""CREATE TABLE cookies (
                    host_key TEXT, name TEXT, value TEXT, path TEXT, expires_utc INTEGER,
                    is_secure INTEGER, is_httponly INTEGER, encrypted_value BLOB
                )""")
            }
            connection.prepareStatement(
                "INSERT INTO cookies VALUES(?,?,?,?,?,?,?,?)",
            ).use { statement ->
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
                add(".example.org", "secret", "", encrypt("hidden", "peanuts", "v10"))
                add(".attacker.org", "foreign", "no", null)
            }
        }
        val profile = ChromiumCookieProfile("Chromium", "Default", db.parent, db, "chromium")
        val result = ChromiumCookieImporter.readCookies(profile, "https://reader.example.org/chapter/1".toHttpUrl())
        assertEquals(setOf("plain", "secret"), result.cookies.map { it.name }.toSet())
        assertTrue(result.cookies.all { it.secure && it.httpOnly })
        val expectedExpiry = expires / 1_000L - 11_644_473_600_000L
        val actualExpiry = result.cookies.first { it.name == "plain" }.expiresAt
        assertTrue(kotlin.math.abs(actualExpiry - expectedExpiry) < 1_000L, "Chromium expiry must be converted to Unix milliseconds.")
    }

    private fun encrypt(value: String, password: String, prefix: String): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), "saltysalt".toByteArray(), 1, 128)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
        spec.clearPassword()
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ByteArray(16) { 0x20 }))
        return prefix.toByteArray(StandardCharsets.US_ASCII) + cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
    }
}
