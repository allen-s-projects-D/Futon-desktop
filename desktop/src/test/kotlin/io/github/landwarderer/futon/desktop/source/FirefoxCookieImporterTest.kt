package io.github.landwarderer.futon.desktop.source

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FirefoxCookieImporterTest {
    @Test
    fun importsOnlyUnexpiredCookiesMatchingTheRequestedSourceHost() {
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
        val database = Files.createTempFile("futon-firefox-cookies", ".sqlite")
        val connection = DriverManager.getConnection("jdbc:sqlite:" + database.toAbsolutePath())
        connection.use { db ->
            db.createStatement().use { statement ->
                statement.execute(
                    """CREATE TABLE moz_cookies (
                        host TEXT, name TEXT, value TEXT, path TEXT, expiry INTEGER,
                        isSecure INTEGER, isHttpOnly INTEGER
                    )""",
                )
            }
            db.prepareStatement(
                "INSERT INTO moz_cookies(host,name,value,path,expiry,isSecure,isHttpOnly) VALUES(?,?,?,?,?,?,?)",
            ).use { statement ->
                fun insert(host: String, name: String, value: String, expiry: Long) {
                    statement.setString(1, host)
                    statement.setString(2, name)
                    statement.setString(3, value)
                    statement.setString(4, "/")
                    statement.setLong(5, expiry)
                    statement.setInt(6, 1)
                    statement.setInt(7, 1)
                    statement.executeUpdate()
                }
                val future = System.currentTimeMillis() / 1_000 + 3_600
                insert(".example.org", "domain", "yes", future)
                insert("reader.example.org", "host", "yes", future)
                insert("other.org", "foreign", "no", future)
                insert(".example.org", "expired", "no", 1)
                insert(".example.org", "session", "temporary", 0)
            }
        }
        val imported = FirefoxCookieImporter.readCookies(
            database,
            "https://reader.example.org/chapter/1".toHttpUrl(),
        )
        assertEquals(setOf("domain", "host", "session"), imported.cookies.map { it.name }.toSet())
        assertTrue(imported.cookies.all { it.secure && it.httpOnly })
    }

    @Test
    fun discoversFirefoxProfilesFromProfilesIni() {
        val home = Files.createTempDirectory("futon-firefox-home")
        val firefox = Files.createDirectories(home.resolve(".mozilla/firefox"))
        val profile = Files.createDirectories(firefox.resolve("abcd.default-release"))
        Files.createFile(profile.resolve("cookies.sqlite"))
        Files.writeString(
            firefox.resolve("profiles.ini"),
            "[Profile0]\nName=Default\nIsRelative=1\nPath=abcd.default-release\n",
        )
        val profiles = FirefoxCookieImporter.discoverProfiles(home)
        assertEquals(1, profiles.size)
        assertEquals("Default", profiles.single().name)
    }
}
