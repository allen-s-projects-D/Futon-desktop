package io.github.landwarderer.futon.desktop.reader

import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DesktopNovelReaderSettingsStoreTest {
    @Test
    fun settingsPersistWithAndroidEquivalentTypographyOptions() {
        val directory = Files.createTempDirectory("futon-novel-reader")
        val expected = DesktopNovelReaderSettings(
            fontSizeSp = 24f,
            theme = "CUSTOM",
            customBackgroundColor = "#222222",
            customTextColor = "#F4F0E8",
            fontFamily = "monospace",
            lineSpacingMultiplier = 2.1f,
            paragraphMarginEm = 1.5f,
            pageMarginDp = 30,
            textAlignment = "JUSTIFY",
            readingMode = "PAGED",
            speechRateWpm = 250,
        )
        DesktopNovelReaderSettingsStore(directory).save(expected)
        assertEquals(expected, DesktopNovelReaderSettingsStore(directory).load())
    }

    @Test
    fun invalidSettingsAreRejected() {
        assertFailsWith<IllegalArgumentException> {
            DesktopNovelReaderSettings(fontSizeSp = 70f).validated()
        }
        assertFailsWith<IllegalArgumentException> {
            DesktopNovelReaderSettings(customBackgroundColor = "red").validated()
        }
        assertFailsWith<IllegalArgumentException> {
            DesktopNovelReaderSettings(speechRateWpm = 500).validated()
        }
    }

    @Test
    fun corruptSettingsAreNotOverwritten() {
        val directory = Files.createTempDirectory("futon-novel-reader-corrupt")
        val file = directory.resolve("novel-reader-settings.json")
        Files.writeString(file, "{broken")
        assertFailsWith<IOException> { DesktopNovelReaderSettingsStore(directory).load() }
        assertTrue(Files.readString(file) == "{broken")
    }
}
