package io.github.landwarderer.futon.desktop.source

import okhttp3.Cookie
import okhttp3.HttpUrl
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

data class SafariCookieImportResult(
    val cookies: List<Cookie>,
    val sourceHost: String,
) {
    val count: Int get() = cookies.size
}

/** Read-only parser for Safari's native Cookies.binarycookies database. */
object SafariCookieImporter {
    const val MAX_DATABASE_BYTES = 32 * 1024 * 1024
    private const val FILE_MAGIC = 0x636f6f6b // "cook"
    private const val MAC_EPOCH_UNIX_SECONDS = 978_307_200.0
    private const val SESSION_EXPIRES_AT = Long.MAX_VALUE
    private const val MAX_PAGES = 4_096
    private const val MAX_COOKIES_PER_PAGE = 100_000

    fun discoverCookieFile(home: Path = Path.of(System.getProperty("user.home"))): Path? =
        listOf(
            home.resolve("Library/Cookies/Cookies.binarycookies"),
            home.resolve("Library/Containers/com.apple.Safari/Data/Library/Cookies/Cookies.binarycookies"),
        ).firstOrNull(Files::isRegularFile)

    fun readCookies(database: Path, sourceUrl: HttpUrl): SafariCookieImportResult {
        require(Files.isRegularFile(database)) { "Choose Safari's Cookies.binarycookies file." }
        val size = Files.size(database)
        require(size in 1..MAX_DATABASE_BYTES.toLong()) {
            "Safari cookie database is empty or exceeds the 32 MiB import limit."
        }
        val bytes = Files.readAllBytes(database)
        val input = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        require(input.remaining() >= 8 && input.int == FILE_MAGIC) {
            "The selected file is not a Safari binary cookies database."
        }
        val pageCount = input.int
        require(pageCount in 1..MAX_PAGES && input.remaining() >= pageCount * Int.SIZE_BYTES) {
            "Safari cookie database has an invalid page table."
        }
        val pageSizes = IntArray(pageCount) { input.int }
        require(pageSizes.all { it >= 8 && it <= bytes.size }) {
            "Safari cookie database contains an invalid page size."
        }

        var pageStart = input.position()
        val sourceHost = sourceUrl.host.lowercase(Locale.ROOT)
        val cookies = linkedMapOf<String, Cookie>()
        pageSizes.forEach { pageSize ->
            require(pageStart <= bytes.size - pageSize) {
                "Safari cookie page extends beyond the database."
            }
            parsePage(bytes, pageStart, pageSize, sourceUrl, cookies)
            pageStart += pageSize
        }
        require(cookies.isNotEmpty()) {
            "No unexpired Safari cookies matched $sourceHost. Complete the browser challenge in Safari and retry."
        }
        return SafariCookieImportResult(cookies.values.toList(), sourceHost)
    }

    private fun parsePage(
        bytes: ByteArray,
        pageStart: Int,
        pageSize: Int,
        sourceUrl: HttpUrl,
        output: MutableMap<String, Cookie>,
    ) {
        val pageEnd = pageStart + pageSize
        val page = ByteBuffer.wrap(bytes, pageStart, pageSize).slice().order(ByteOrder.BIG_ENDIAN)
        require(page.int == FILE_MAGIC) { "Safari cookie page has an invalid signature." }
        val count = page.int
        require(count in 0..MAX_COOKIES_PER_PAGE &&
            8L + count.toLong() * Int.SIZE_BYTES <= pageSize.toLong()
        ) { "Safari cookie page has an invalid cookie index." }
        val offsets = IntArray(count) { page.int }
        offsets.forEach { relativeOffset ->
            if (relativeOffset < 8 + count * Int.SIZE_BYTES || relativeOffset > pageSize - 48) return@forEach
            val absoluteOffset = pageStart + relativeOffset
            val record = ByteBuffer.wrap(bytes, absoluteOffset, pageEnd - absoluteOffset)
                .slice().order(ByteOrder.BIG_ENDIAN)
            val recordLength = record.int
            if (recordLength < 48 || recordLength > pageEnd - absoluteOffset) return@forEach
            val recordEnd = absoluteOffset + recordLength
            val flags = record.getInt(8)
            val domain = readString(bytes, absoluteOffset, recordEnd, record.getInt(16)) ?: return@forEach
            val name = readString(bytes, absoluteOffset, recordEnd, record.getInt(20)) ?: return@forEach
            val path = readString(bytes, absoluteOffset, recordEnd, record.getInt(24)) ?: "/"
            val value = readString(bytes, absoluteOffset, recordEnd, record.getInt(28)) ?: return@forEach
            if (domain.isBlank() || name.isBlank() || name.any { it.code == 10 || it.code == 13 } ||
                value.any { it.code == 10 || it.code == 13 }
            ) return@forEach

            val expirySeconds = record.getDouble(32)
            if (!expirySeconds.isFinite() || expirySeconds < 0.0) return@forEach
            val expiresAt = if (expirySeconds > 0.0) {
                ((expirySeconds + MAC_EPOCH_UNIX_SECONDS) * 1_000.0).toLong()
            } else {
                SESSION_EXPIRES_AT
            }
            if (expiresAt != SESSION_EXPIRES_AT && expiresAt <= System.currentTimeMillis()) return@forEach

            val normalizedDomain = domain.trim().lowercase(Locale.ROOT).removePrefix(".").trimEnd('.')
            if (normalizedDomain.isBlank()) return@forEach
            val domainCookie = domain.trim().startsWith(".")
            val hostMatches = if (domainCookie) {
                sourceUrl.host == normalizedDomain || sourceUrl.host.endsWith(".$normalizedDomain")
            } else {
                sourceUrl.host == normalizedDomain
            }
            if (!hostMatches) return@forEach

            val cookie = runCatching {
                Cookie.Builder().apply {
                    name(name)
                    value(value)
                    if (domainCookie) domain(normalizedDomain) else hostOnlyDomain(normalizedDomain)
                    path(path.ifBlank { "/" }.takeIf { it.startsWith("/") } ?: "/")
                    if (expiresAt != SESSION_EXPIRES_AT) expiresAt(expiresAt)
                    if ((flags and 0x01) != 0) secure()
                    if ((flags and 0x04) != 0) httpOnly()
                }.build()
            }.getOrNull() ?: return@forEach
            if (cookie.matches(sourceUrl)) {
                output[cookie.name + "\u0000" + cookie.domain + "\u0000" + cookie.path] = cookie
            }
        }
    }

    private fun readString(
        bytes: ByteArray,
        recordStart: Int,
        recordEnd: Int,
        relativeOffset: Int,
    ): String? {
        if (relativeOffset !in 48 until (recordEnd - recordStart)) return null
        val start = recordStart + relativeOffset
        var end = start
        while (end < recordEnd && bytes[end].toInt() != 0) end++
        if (end == recordEnd) return null
        return String(bytes, start, end - start, StandardCharsets.UTF_8)
    }
}
