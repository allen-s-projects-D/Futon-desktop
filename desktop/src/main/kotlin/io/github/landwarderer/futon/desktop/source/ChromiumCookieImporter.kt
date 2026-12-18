package io.github.landwarderer.futon.desktop.source

import okhttp3.Cookie
import okhttp3.HttpUrl
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class ChromiumCookieProfile(
    val browser: String,
    val name: String,
    val directory: Path,
    val cookiesDatabase: Path,
    val keyringApplication: String,
)

data class ChromiumCookieImportResult(val cookies: List<Cookie>, val sourceHost: String)

object ChromiumCookieImporter {
    private const val MAX_KEYRING_SECRET_CHARS = 4_096

    private data class Root(val label: String, val path: Path, val application: String)

    fun discoverProfiles(home: Path = Path.of(System.getProperty("user.home"))): List<ChromiumCookieProfile> {
        val roots = listOf(
            Root("Google Chrome", home.resolve(".config/google-chrome"), "chrome"),
            Root("Google Chrome Beta", home.resolve(".config/google-chrome-beta"), "chrome"),
            Root("Google Chrome Unstable", home.resolve(".config/google-chrome-unstable"), "chrome"),
            Root("Chromium", home.resolve(".config/chromium"), "chromium"),
            Root("Chromium (Snap)", home.resolve("snap/chromium/common/chromium"), "chromium"),
            Root("Chromium (Flatpak)", home.resolve(".var/app/org.chromium.Chromium/config/chromium"), "chromium"),
            Root("Brave", home.resolve(".config/BraveSoftware/Brave-Browser"), "chrome"),
            Root("Brave (Beta)", home.resolve(".config/BraveSoftware/Brave-Browser-Beta"), "chrome"),
            Root("Microsoft Edge", home.resolve(".config/microsoft-edge"), "chrome"),
            Root("Microsoft Edge (Beta)", home.resolve(".config/microsoft-edge-beta"), "chrome"),
            Root("Vivaldi", home.resolve(".config/vivaldi"), "chrome"),
            Root("Opera", home.resolve(".config/opera"), "chrome"),
        )
        return roots.flatMap { root ->
            if (!Files.isDirectory(root.path)) return@flatMap emptyList()
            runCatching {
                Files.list(root.path).use { dirs ->
                    dirs.filter { Files.isDirectory(it) }.map { dir ->
                        val db = sequenceOf(dir.resolve("Network/Cookies"), dir.resolve("Cookies"))
                            .firstOrNull { Files.isRegularFile(it) }
                        db?.let { ChromiumCookieProfile(root.label, dir.fileName.toString(), dir, it, root.application) }
                    }.filter { it != null }.map { it!! }.toList()
                }
            }.getOrDefault(emptyList())
        }.distinctBy { it.cookiesDatabase.toAbsolutePath().normalize() }
    }

    fun readCookies(profile: ChromiumCookieProfile, sourceUrl: HttpUrl): ChromiumCookieImportResult {
        require(Files.isRegularFile(profile.cookiesDatabase)) { "The selected Chromium Cookies database no longer exists." }
        val secret = readKeyringSecret(profile.keyringApplication)
        val cookies = mutableListOf<Cookie>()
        openSqliteReadOnly(profile.cookiesDatabase).use { db ->
            readRows(db, sourceUrl, secret, cookies)
        }
        require(cookies.isNotEmpty()) {
            "No decryptable, unexpired Chromium cookies matched \${sourceUrl.host}. " +
                "Close the browser, unlock its Linux keyring, and retry."
        }
        return ChromiumCookieImportResult(
            cookies.distinctBy { it.name + "\u0000" + it.domain + "\u0000" + it.path },
            sourceUrl.host,
        )
    }

    private fun readRows(
        db: Connection,
        url: HttpUrl,
        secret: String?,
        output: MutableList<Cookie>,
    ) {
        val now = System.currentTimeMillis() * 1_000L + 11_644_473_600_000_000L
        val query = """
            SELECT host_key, name, value, path, expires_utc, is_secure, is_httponly, encrypted_value
            FROM cookies WHERE expires_utc = 0 OR expires_utc > ?
        """.trimIndent()
        db.prepareStatement(query).use { statement ->
            statement.setLong(1, now)
            statement.executeQuery().use { rows ->
                while (rows.next()) {
                    val host = rows.getString("host_key")?.trim()?.lowercase().orEmpty()
                    val name = rows.getString("name").orEmpty()
                    val path = rows.getString("path")?.takeIf { it.startsWith("/") } ?: "/"
                    if (host.isBlank() || name.isBlank() || '\r' in name || '\n' in name) continue
                    val domain = host.removePrefix(".").trimEnd('.')
                    val domainCookie = host.startsWith(".")
                    val hostMatch = if (domainCookie) url.host == domain || url.host.endsWith(".$domain") else url.host == domain
                    if (!hostMatch) continue
                    val encrypted = rows.getBytes("encrypted_value")
                    val value = if (encrypted != null && encrypted.isNotEmpty()) {
                        decryptValue(encrypted, secret)
                    } else {
                        rows.getString("value")
                    } ?: continue
                    if ('\r' in value || '\n' in value) continue
                    val expiry = rows.getLong("expires_utc")
                    val cookie = runCatching {
                        Cookie.Builder().apply {
                            name(name)
                            value(value)
                            if (domainCookie) domain(domain) else hostOnlyDomain(domain)
                            path(path)
                            if (expiry > 0L) expiresAt(expiry / 1_000L - 11_644_473_600_000L)
                            if (rows.getInt("is_secure") != 0) secure()
                            if (rows.getInt("is_httponly") != 0) httpOnly()
                        }.build()
                    }.getOrNull() ?: continue
                    if (cookie.matches(url)) output += cookie
                }
            }
        }
    }

    internal fun decryptValue(encrypted: ByteArray, keyringSecret: String?): String? {
        if (encrypted.size < 3) return null
        val prefix = String(encrypted, 0, 3, StandardCharsets.US_ASCII)
        val password = when (prefix) {
            "v10" -> "peanuts"
            "v11" -> keyringSecret?.takeIf(String::isNotBlank) ?: return null
            else -> return String(encrypted, StandardCharsets.UTF_8)
        }
        val plain = runCatching {
            val spec = PBEKeySpec(password.toCharArray(), "saltysalt".toByteArray(), 1, 128)
            val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
            spec.clearPassword()
            Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ByteArray(16) { 0x20 }))
            }.doFinal(encrypted.copyOfRange(3, encrypted.size))
        }.getOrNull() ?: return null
        return String(plain, StandardCharsets.UTF_8)
    }

    private fun readKeyringSecret(application: String): String? {
        val lookups = listOf(
            listOf("xdg:schema", "chrome_libsecret_os_crypt_password_v2", "application", application),
            listOf("application", application),
        )
        for (attributes in lookups) {
            val process = try {
                ProcessBuilder(listOf("secret-tool", "lookup") + attributes)
                    .redirectErrorStream(true)
                    .start()
            } catch (_: IOException) {
                return null
            }
            if (!process.waitFor(3, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                continue
            }
            if (process.exitValue() != 0) continue
            val secret = process.inputStream.bufferedReader().use { it.readText() }
                .trimEnd('\r', '\n')
            if (secret.isNotBlank() && secret.length <= MAX_KEYRING_SECRET_CHARS) return secret
        }
        return null
    }
}
