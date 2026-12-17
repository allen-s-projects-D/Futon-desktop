package io.github.landwarderer.futon.desktop.reader

import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopReaderSettingsStoreTest {
    @Test
    fun readerPreferencesPersistBetweenStoreInstances() {
        val directory = Files.createTempDirectory("futon-reader-settings")
        DesktopReaderSettingsStore(directory).save(
            DesktopReaderSettings(
                displayMode = "DOUBLE_PAGE",
                rightToLeft = true,
                palette = "SEPIA",
            ),
        )

        val restored = DesktopReaderSettingsStore(directory).load()
        assertEquals("DOUBLE_PAGE", restored.displayMode)
        assertTrue(restored.rightToLeft)
        assertEquals("SEPIA", restored.palette)
    }

    @Test
    fun unknownSettingsAreRejectedWithoutReplacingExistingValues() {
        val directory = Files.createTempDirectory("futon-reader-settings-invalid")
        val store = DesktopReaderSettingsStore(directory)
        store.save(DesktopReaderSettings())
        assertFailsWith<IllegalArgumentException> {
            store.save(DesktopReaderSettings(displayMode = "UNKNOWN"))
        }
        assertEquals(DesktopReaderSettings(), store.load())
    }

    @Test
    fun invalidFileIsReportedWithoutBeingOverwritten() {
        val directory = Files.createTempDirectory("futon-reader-settings-corrupt")
        val file = directory.resolve("reader-settings.json")
        Files.writeString(file, "{broken")
        assertFailsWith<IOException> { DesktopReaderSettingsStore(directory).load() }
        assertEquals("{broken", Files.readString(file))
    }
}
