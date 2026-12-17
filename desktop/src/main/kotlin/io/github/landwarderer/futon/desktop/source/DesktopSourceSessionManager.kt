package io.github.landwarderer.futon.desktop.source

import io.github.landwarderer.futon.desktop.security.DesktopSecretStore
import io.github.landwarderer.futon.desktop.security.LinuxSecretService
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class DesktopSourceSession(
    val headers: Map<String, String> = emptyMap(),
    val cookieHeader: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
)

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
        val session = DesktopSourceSession(headers = headers, cookieHeader = cookie)
        sessions[sourceName] = session
        val persisted = secretStore.isAvailable() &&
            secretStore.put(secretKey(sourceName), json.encodeToString(session))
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

    fun clear(sourceName: String): Boolean {
        sessions.remove(sourceName)
        return secretStore.delete(secretKey(sourceName))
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
