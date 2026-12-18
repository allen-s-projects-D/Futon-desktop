package io.github.landwarderer.futon.desktop.source

import okhttp3.Cookie
import okhttp3.HttpUrl
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.util.Locale

data class FirefoxCookieProfile(
    val name: String,
    val directory: Path,
    val cookiesDatabase: Path = directory.resolve("cookies.sqlite"),
)

data class FirefoxCookieImportResult(
    val cookies: List<Cookie>,
    val sourceHost: String,
) {
    val count: Int get() = cookies.size
}

/** Read-only Firefox profile discovery and cookie import. Cookie matching remains host/path/secure aware. */
object FirefoxCookieImporter {
    fun discoverProfiles(homeDirectory: Path = Path.of(System.getProperty("user.home"))): List<FirefoxCookieProfile> {
        val roots = listOf(
            homeDirectory.resolve(".mozilla/firefox"),
            homeDirectory.resolve("snap/firefox/common/.mozilla/firefox"),
            homeDirectory.resolve(".var/app/org.mozilla.firefox/.mozilla/firefox"),
        ).distinct()
        val profiles = linkedMapOf<Path, FirefoxCookieProfile>()
        roots.forEach { root ->
            val ini = root.resolve("profiles.ini")
            if (!Files.isRegularFile(ini)) return@forEach
            parseProfiles(ini).forEach { profile ->
                val db = profile.cookiesDatabase
                if (Files.isRegularFile(db)) profiles.putIfAbsent(db.toAbsolutePath().normalize(), profile)
            }
        }
        return profiles.values.toList()
    }

    fun readCookies(database: Path, sourceUrl: HttpUrl): FirefoxCookieImportResult {
        require(Files.isRegularFile(database)) { "Choose a Firefox profile cookies.sqlite database." }
        val host = sourceUrl.host.lowercase(Locale.ROOT)
        val cookies = mutableListOf<Cookie>()
        val databaseUri = database.toAbsolutePath().normalize().toUri()
        val jdbcUrl = "jdbc:sqlite:" + databaseUri + "?mode=ro"
        DriverManager.getConnection(jdbcUrl).use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("PRAGMA busy_timeout = 5000")
                statement.execute("PRAGMA query_only = ON")
            }
            readRows(connection, host, sourceUrl, cookies)
        }
        require(cookies.isNotEmpty()) {
            "No unexpired Firefox cookies matched " + host + ". Complete the browser challenge and try importing again."
        }
        return FirefoxCookieImportResult(
            cookies.distinctBy { it.name + "\u0000" + it.domain + "\u0000" + it.path },
            host,
        )
    }

    private fun readRows(connection: Connection, sourceHost: String, sourceUrl: HttpUrl, output: MutableList<Cookie>) {
        val query = """
            SELECT host, name, value, path, expiry, isSecure, isHttpOnly
            FROM moz_cookies
            WHERE expiry = 0 OR expiry > ?
        """.trimIndent()
        connection.prepareStatement(query).use { statement ->
            statement.setLong(1, System.currentTimeMillis() / 1_000L)
            statement.executeQuery().use { rows ->
                while (rows.next()) {
                    val rawHost = rows.getString("host")?.trim()?.lowercase(Locale.ROOT).orEmpty()
                    val name = rows.getString("name").orEmpty()
                    val value = rows.getString("value").orEmpty()
                    val path = rows.getString("path")?.takeIf { it.startsWith("/") } ?: "/"
                    val expirySeconds = rows.getLong("expiry")
                    if (rawHost.isBlank() || name.isBlank() || '\r' in name || '\n' in name ||
                        '\r' in value || '\n' in value
                    ) continue

                    val domainCookie = rawHost.startsWith(".")
                    val cookieHost = rawHost.removePrefix(".").trimEnd('.')
                    val appliesToSource = if (domainCookie) {
                        sourceHost == cookieHost || sourceHost.endsWith("." + cookieHost)
                    } else {
                        sourceHost == cookieHost
                    }
                    if (!appliesToSource) continue

                    val cookie = runCatching {
                        Cookie.Builder().apply {
                            name(name)
                            value(value)
                            if (domainCookie) domain(cookieHost) else hostOnlyDomain(cookieHost)
                            path(path)
                            if (expirySeconds > 0L) expiresAt(expirySeconds * 1_000L)
                            if (rows.getInt("isSecure") != 0) secure()
                            if (rows.getInt("isHttpOnly") != 0) httpOnly()
                        }.build()
                    }.getOrNull() ?: continue
                    if (cookie.matches(sourceUrl)) output += cookie
                }
            }
        }
    }

    private fun parseProfiles(ini: Path): List<FirefoxCookieProfile> {
        val root = ini.parent
        var section = ""
        val values = linkedMapOf<String, MutableMap<String, String>>()
        Files.readAllLines(ini).forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith(";") || line.startsWith("#")) return@forEach
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length - 1)
                if (section.startsWith("Profile")) values.putIfAbsent(section, linkedMapOf())
            } else if (section.startsWith("Profile")) {
                val separator = line.indexOf('=')
                if (separator > 0) {
                    values.getValue(section)[line.substring(0, separator).trim()] =
                        line.substring(separator + 1).trim()
                }
            }
        }
        return values.mapNotNull { (_, entry) ->
            val relativePath = entry["Path"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val configuredPath = Path.of(relativePath)
            val path = if (entry["IsRelative"] != "0" && !configuredPath.isAbsolute) {
                root.resolve(configuredPath).normalize()
            } else {
                configuredPath.toAbsolutePath().normalize()
            }
            val database = path.resolve("cookies.sqlite")
            if (!Files.isRegularFile(database)) return@mapNotNull null
            FirefoxCookieProfile(entry["Name"]?.ifBlank { null } ?: path.fileName.toString(), path, database)
        }
    }
}
