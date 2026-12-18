package io.github.landwarderer.futon.desktop.source

import io.github.landwarderer.futon.desktop.security.DesktopSecretStore
import io.github.landwarderer.futon.desktop.security.LinuxSecretService
import kotlinx.serialization.Serializable
import okhttp3.Cookie
import okhttp3.HttpUrl
import java.net.URI
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class DesktopSourceSession(
    val headers: Map<String, String> = emptyMap(),
    val cookieHeader: String = "",
    val browserCookies: List<DesktopStoredCookie> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class DesktopStoredCookie(
    val name: String,
    val value: String,
    val domain: String,
    val path: String,
    val expiresAt: Long,
    val secure: Boolean,
    val httpOnly: Boolean,
    val hostOnly: Boolean,
    val sessionOnly: Boolean = false,
) {
    fun toCookie(): Cookie = Cookie.Builder().apply {
        name(name)
        value(value)
        if (hostOnly) hostOnlyDomain(domain) else domain(domain)
        path(path)
        if (!sessionOnly) expiresAt(expiresAt)
        if (secure) secure()
        if (httpOnly) httpOnly()
    }.build()

    companion object {
        fun fromCookie(cookie: Cookie) = DesktopStoredCookie(
            name = cookie.name,
            value = cookie.value,
            domain = cookie.domain,
            path = cookie.path,
            expiresAt = cookie.expiresAt,
            secure = cookie.secure,
            httpOnly = cookie.httpOnly,
            hostOnly = cookie.hostOnly,
            sessionOnly = !cookie.persistent,
        )
    }
}

data class DesktopSourceSessionSaveResult(
    val savedForCurrentRun: Boolean,
    val persistedToKeyring: Boolean,
    val message: String,
)

internal fun isSourceHostOrSubdomain(sourceDomain: String, requestHost: String): Boolean {
    val expected = sourceDomain.trim().trim('.').lowercase()
    val actual = requestHost.trim().trim('.').lowercase()
    return expected.isNotEmpty() && (actual == expected || actual.endsWith("." + expected))
}


internal fun sourceBrowserActionUri(sourceDomain: String, rawUrl: String): URI {
    val uri = URI(rawUrl).normalize()
    val scheme = uri.scheme?.lowercase()
    require(scheme == "http" || scheme == "https") {
        "Source verification links must use HTTP or HTTPS."
    }
    val host = uri.host?.lowercase()
        ?: throw IllegalArgumentException("The source verification link has no valid host.")
    require(isSourceHostOrSubdomain(sourceDomain, host)) {
        "The source verification link points outside the configured source domain."
    }
    return uri
}

/** Stores per-source cookies and custom headers in Linux Secret Service, never in JSON files. */
class DesktopSourceSessionManager(
    private val secretStore: DesktopSecretStore = LinuxSecretService(),
) {
    private val sessions = ConcurrentHashMap<String, DesktopSourceSession>()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun current(sourceName: String): DesktopSourceSession =
        sessions[sourceName] ?: DesktopSourceSession()

    fun isPersisted(sourceName: String): Boolean =
        secretStore.get(secretKey(sourceName)) != null

    fun save(sourceName: String, headersText: String, cookieHeader: String): DesktopSourceSessionSaveResult {
        require(sourceName.isNotBlank()) { "Choose a source before saving authentication settings." }
        val headers = parseHeaders(headersText)
        val cookie = cookieHeader.trim()
        require(cookie.length <= MAX_COOKIE_LENGTH) { "Cookie header is too large." }
        require('\n' !in cookie && '\r' !in cookie) { "Cookie values must be entered on one line." }
        val session = load(sourceName).copy(
            headers = headers,
            cookieHeader = cookie,
            updatedAt = System.currentTimeMillis(),
        )
        sessions[sourceName] = session
        val persisted = persistSession(sourceName, session)
        val message = if (persisted) {
            "Source credentials saved to the Linux Secret Service."
        } else {
            "Applied for this run only. Install and unlock a Secret Service keyring to save credentials between launches."
        }
        return DesktopSourceSessionSaveResult(true, persisted, message)
    }

    fun load(sourceName: String): DesktopSourceSession {
        sessions[sourceName]?.let { return it }
        val stored = secretStore.get(secretKey(sourceName)) ?: return DesktopSourceSession()
        val decoded = runCatching { json.decodeFromString<DesktopSourceSession>(stored) }.getOrNull()
            ?: return DesktopSourceSession()
        sessions[sourceName] = decoded
        return decoded
    }

    fun importBrowserCookies(sourceName: String, cookies: List<Cookie>): DesktopSourceSessionSaveResult {
        require(sourceName.isNotBlank()) { "Choose a source before importing browser cookies." }
        require(cookies.size in 1..500) { "The browser returned no cookies or too many cookies for this source." }
        val previous = load(sourceName)
        val imported = cookies.map(DesktopStoredCookie::fromCookie)
        val merged = (previous.browserCookies.filterNot { old ->
            imported.any { next -> next.name == old.name && next.domain == old.domain && next.path == old.path }
        } + imported).distinctBy { it.name + ":" + it.domain + ":" + it.path }
        val session = previous.copy(browserCookies = merged, updatedAt = System.currentTimeMillis())
        sessions[sourceName] = session
        val persisted = persistSession(sourceName, session)
        val message = if (persisted) {
            "Imported " + cookies.size + " browser cookies and saved persistent cookies in Linux Secret Service."
        } else {
            "Imported " + cookies.size + " browser cookies for this run. Unlock Linux Secret Service to persist them."
        }
        return DesktopSourceSessionSaveResult(true, persisted, message)
    }

    fun browserCookiesFor(sourceName: String, url: HttpUrl): List<Cookie> =
        load(sourceName).browserCookies.mapNotNull { stored ->
            runCatching { stored.toCookie() }.getOrNull()
        }.filter { it.matches(url) }

    fun clear(sourceName: String): Boolean {
        sessions.remove(sourceName)
        return secretStore.delete(secretKey(sourceName))
    }

    private fun persistSession(sourceName: String, session: DesktopSourceSession): Boolean {
        val persistentSession = session.copy(
            browserCookies = session.browserCookies.filterNot { it.sessionOnly },
        )
        return secretStore.isAvailable() &&
            secretStore.put(secretKey(sourceName), json.encodeToString(persistentSession))
    }

    private fun parseHeaders(value: String): Map<String, String> {
        require('\r' !in value) { "HTTP headers must use LF line endings; CR characters are rejected." }
        val result = linkedMapOf<String, String>()
        value.lineSequence().map(String::trim).filter(String::isNotEmpty).forEach { line ->
            val separator = line.indexOf(':')
            require(separator > 0) { "Each custom header must use the format Name: Value." }
            val name = line.substring(0, separator).trim()
            val headerValue = line.substring(separator + 1).trim()
            require(HEADER_NAME.matches(name)) { "Invalid HTTP header name: $name" }
            require(headerValue.isNotEmpty()) { "Custom header '$name' has an empty value." }
            require('\n' !in headerValue && '\r' !in headerValue) {
                "HTTP header values cannot contain line breaks."
            }
            require(!name.equals("Cookie", ignoreCase = true) && !name.equals("Host", ignoreCase = true)) {
                "Enter cookies in the dedicated cookie field; the Host header is managed by Futon."
            }
            result[name] = headerValue
        }
        return result
    }

    private fun secretKey(sourceName: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(sourceName.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "source-session-$digest"
    }

    private companion object {
        const val MAX_COOKIE_LENGTH = 32_768
        val HEADER_NAME = Regex("[!#$%&'*+.^_|~0-9A-Za-z-]+")
    }
}
