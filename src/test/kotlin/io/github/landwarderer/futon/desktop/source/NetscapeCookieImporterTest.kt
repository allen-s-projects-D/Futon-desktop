package io.github.landwarderer.futon.desktop.source

import okhttp3.HttpUrl.Companion.toHttpUrl
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NetscapeCookieImporterTest {
    @Test
    fun importsOnlyCookiesMatchingHostPathAndSecureRules() {
        val file = Files.createTempFile("futon-cookies", ".txt")
        val future = System.currentTimeMillis() / 1_000L + 3_600L
        Files.writeString(
            file,
            listOf(
                "# Netscape HTTP Cookie File",
                ".example.org\tTRUE\t/chapter\tTRUE\t$future\tdomain\tone",
                "reader.example.org\tFALSE\t/chapter\tFALSE\t$future\thost\ttwo",
                ".example.org\tTRUE\t/private\tFALSE\t$future\twrong-path\tthree",
                ".attacker.org\tTRUE\t/\tFALSE\t$future\tforeign\tfour",
                ".example.org\tTRUE\t/\tFALSE\t1\texpired\tfive",
                "#HttpOnly_.example.org\tTRUE\t/\tTRUE\t$future\tsecret\tsix",
            ).joinToString("\n"),
        )

        val result = NetscapeCookieImporter.readCookies(
            file,
            "https://reader.example.org/chapter/1".toHttpUrl(),
        )

        assertEquals(setOf("domain", "host", "secret"), result.cookies.map { it.name }.toSet(), "Imported cookies: " + result.cookies.joinToString { it.name + "@" + it.domain + it.path + (if (it.secure) " secure" else "") })
        assertTrue(result.cookies.single { it.name == "secret" }.httpOnly)
        assertFalse(result.cookies.single { it.name == "host" }.secure)
    }

    @Test
    fun rejectsEmptyOrUnmatchedExports() {
        val file = Files.createTempFile("futon-empty-cookies", ".txt")
        Files.writeString(file, "# Netscape HTTP Cookie File\n")
        val failure = runCatching {
            NetscapeCookieImporter.readCookies(file, "https://example.org/".toHttpUrl())
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }

    @Test
    fun sessionCookiesRemainNonPersistent() {
        val cookie = NetscapeCookieImporter.parseLine(
            ".example.org\tTRUE\t/\tFALSE\t0\tsession\tvalue",
            "https://reader.example.org/".toHttpUrl(),
        )
        assertTrue(cookie != null)
        assertFalse(cookie!!.persistent)
    }
}
