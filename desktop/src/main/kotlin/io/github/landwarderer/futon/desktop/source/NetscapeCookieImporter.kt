package io.github.landwarderer.futon.desktop.source

import okhttp3.Cookie
import okhttp3.HttpUrl
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

data class NetscapeCookieImportResult(
    val cookies: List<Cookie>,
    val sourceHost: String,
)

object NetscapeCookieImporter {
    const val MAX_FILE_BYTES = 1_048_576
    const val MAX_COOKIE_COUNT = 500

    fun readCookies(file: Path, sourceUrl: HttpUrl): NetscapeCookieImportResult {
        require(Files.isRegularFile(file)) { "Choose an exported Netscape cookies.txt file." }
        require(Files.size(file) in 1..MAX_FILE_BYTES.toLong()) {
            "The exported cookie file is empty or exceeds the 1 MiB import limit."
        }
        val host = sourceUrl.host.lowercase(Locale.ROOT)
        val cookies = LinkedHashMap<String, Cookie>()
        Files.newBufferedReader(file).useLines { lines ->
            lines.forEach { line ->
                parseLine(line, sourceUrl)?.let { cookie ->
                    val key = cookie.name + "\u0000" + cookie.domain + "\u0000" + cookie.path
                    cookies.putIfAbsent(key, cookie)
                    require(cookies.size <= MAX_COOKIE_COUNT) {
                        "The export contains more than $MAX_COOKIE_COUNT matching cookies."
                    }
                }
            }
        }
        require(cookies.isNotEmpty()) {
            "No cookies in the export matched $host. Check the selected source and export again."
        }
        return NetscapeCookieImportResult(cookies.values.toList(), host)
    }

    internal fun parseLine(line: String, sourceUrl: HttpUrl): Cookie? {
        if (line.isBlank()) return null
        val httpOnly = line.startsWith("#HttpOnly_")
        if (line.startsWith("#") && !httpOnly) return null
        val content = if (httpOnly) line.removePrefix("#HttpOnly_") else line
        val fields = content.split('\t')
        if (fields.size != 7) return null

        val rawDomain = fields[0].trim().lowercase(Locale.ROOT)
        val includeSubdomains = fields[1].equals("TRUE", ignoreCase = true)
        val path = fields[2].takeIf { it.startsWith("/") } ?: return null
        val secure = fields[3].equals("TRUE", ignoreCase = true)
        val expiry = fields[4].toLongOrNull() ?: return null
        val nowSeconds = System.currentTimeMillis() / 1_000L
        if (expiry > 0L && expiry <= nowSeconds) return null
        val name = fields[5]
        val value = fields[6]
        if (rawDomain.isBlank() || name.isBlank() || '\r' in name || '\n' in name ||
            '\r' in value || '\n' in value
        ) return null

        val domain = rawDomain.removePrefix(".").trimEnd('.')
        if (domain.isBlank()) return null
        val hostMatches = if (includeSubdomains) {
            sourceUrl.host == domain || sourceUrl.host.endsWith(".$domain")
        } else {
            sourceUrl.host == domain
        }
        if (!hostMatches) return null

        return runCatching {
            Cookie.Builder().apply {
                name(name)
                value(value)
                if (includeSubdomains) domain(domain) else hostOnlyDomain(domain)
                path(path)
                if (expiry > 0L) expiresAt(expiry * 1_000L)
                if (secure) secure()
                if (httpOnly) httpOnly()
            }.build()
        }.getOrNull()?.takeIf { it.matches(sourceUrl) }
    }
}
