package io.github.landwarderer.futon.desktop.platform

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class DesktopDeepLinksTest {
    @Test
    fun parsesLocalReaderFileAndDecodesPercentEscapes() {
        val directory = Files.createTempDirectory("futon-deep-link")
        val file = Files.createFile(directory.resolve("chapter 01.cbz"))
        val link = "futon://open?path=" + java.net.URLEncoder.encode(file.toString(), Charsets.UTF_8).replace("+", "%20")

        assertEquals(DesktopLaunchTarget.OpenFile(file), DesktopDeepLinks.parse(link))
    }

    @Test
    fun parsesExistingLibraryItemIdentifier() {
        assertEquals(
            DesktopLaunchTarget.OpenLibraryItem("manga:12345"),
            DesktopDeepLinks.parse("futon://library?item=manga%3A12345"),
        )
    }

    @Test
    fun parsesLibraryItemIdsContainingAbsoluteLocalFilePaths() {
        val path = Files.createTempDirectory("futon-library-link").resolve("vol 1").resolve("chapter 01.cbz")
        val itemId = "local:" + path.toAbsolutePath().normalize()
        val encodedItemId = java.net.URLEncoder.encode(itemId, Charsets.UTF_8)

        assertEquals(
            DesktopLaunchTarget.OpenLibraryItem(itemId),
            DesktopDeepLinks.parse("futon://library?item=$encodedItemId"),
        )
    }

    @Test
    fun rejectsRemoteUrlsAndUnsupportedFileTypes() {
        assertNull(DesktopDeepLinks.parse("https://example.com/book.cbz"))
        assertFailsWith<IllegalArgumentException> {
            DesktopDeepLinks.parse("futon://open?path=%2Ftmp%2Fbook.jar")
        }
    }

    @Test
    fun rejectsMissingFilesDuplicateParametersAndInvalidIdentifiers() {
        assertFailsWith<IllegalArgumentException> {
            DesktopDeepLinks.parse("futon://open?path=%2Fdefinitely%2Fmissing.cbz")
        }
        assertFailsWith<IllegalArgumentException> {
            DesktopDeepLinks.parse("futon://open?path=%2Ftmp%2Fa.cbz&path=%2Ftmp%2Fb.cbz")
        }
        assertFailsWith<IllegalArgumentException> {
            DesktopDeepLinks.parse("futon://library?item=../../etc/passwd")
        }
    }

    @Test
    fun parsesFileUriArgumentsAndImportFlag() {
        val directory = Files.createTempDirectory("futon-argv")
        val file = Files.createFile(directory.resolve("book.epub"))
        val request = DesktopDeepLinks.fromArguments(arrayOf(file.toUri().toString(), "--import-file"))

        assertEquals(listOf(file.toAbsolutePath()), request.filesToOpen)
        assertEquals(true, request.openFileDialog)
    }

    @Test
    fun rejectsConflictingLaunchTargets() {
        val directory = Files.createTempDirectory("futon-conflicting-launch")
        val file = Files.createFile(directory.resolve("book.pdf"))
        assertFailsWith<IllegalArgumentException> {
            DesktopDeepLinks.fromArguments(
                arrayOf(file.toString(), "futon://library?item=abc123"),
            )
        }
    }
}
