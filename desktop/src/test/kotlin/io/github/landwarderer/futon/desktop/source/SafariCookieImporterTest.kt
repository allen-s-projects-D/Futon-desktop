package io.github.landwarderer.futon.desktop.source

import okhttp3.HttpUrl.Companion.toHttpUrl
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SafariCookieImporterTest {
    @Test
    fun readsMatchingSafariCookieAndPreservesFlags() {
        val file = Files.createTempFile("safari-cookies", ".binarycookies")
        Files.write(file, binaryCookieFile("login.example.org", "session", "abc123", secure = true, httpOnly = true))
        try {
            val result = SafariCookieImporter.readCookies(file, "https://login.example.org/library".toHttpUrl())
            assertEquals("login.example.org", result.sourceHost)
            assertEquals(1, result.count)
            val cookie = result.cookies.single()
            assertEquals("session", cookie.name)
            assertEquals("abc123", cookie.value)
            assertTrue(cookie.secure)
            assertTrue(cookie.httpOnly)
            assertTrue(cookie.hostOnly)
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun rejectsForeignHostAndMalformedFiles() {
        val file = Files.createTempFile("safari-cookies", ".binarycookies")
        Files.write(file, binaryCookieFile("other.example.org", "session", "abc123", secure = false, httpOnly = false))
        try {
            assertFailsWith<IllegalArgumentException> {
                SafariCookieImporter.readCookies(file, "https://login.example.org/".toHttpUrl())
            }
            Files.write(file, byteArrayOf(1, 2, 3, 4))
            assertFailsWith<IllegalArgumentException> {
                SafariCookieImporter.readCookies(file, "https://login.example.org/".toHttpUrl())
            }
        } finally {
            Files.deleteIfExists(file)
        }
    }

    private fun binaryCookieFile(
        domain: String,
        name: String,
        value: String,
        secure: Boolean,
        httpOnly: Boolean,
    ): ByteArray {
        val strings = listOf(domain, name, "/", value).map {
            it.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        }
        val offsets = IntArray(4)
        var cursor = 48
        strings.forEachIndexed { index, bytes ->
            offsets[index] = cursor
            cursor += bytes.size
        }
        val recordLength = cursor
        val pageSize = 12 + recordLength
        val output = ByteBuffer.allocate(12 + pageSize).order(ByteOrder.BIG_ENDIAN)
        output.putInt(0x636f6f6b)
        output.putInt(1)
        output.putInt(pageSize)
        output.putInt(0x636f6f6b)
        output.putInt(1)
        output.putInt(12)
        output.putInt(recordLength)
        output.putInt(0)
        output.putInt((if (secure) 0x01 else 0) or (if (httpOnly) 0x04 else 0))
        output.putInt(0)
        offsets.forEach(output::putInt)
        output.putDouble(0.0)
        output.putDouble(0.0)
        strings.forEach(output::put)
        return output.array()
    }
}
