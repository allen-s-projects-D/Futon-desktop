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
                fitMode = "COVER",
                orientationMode = "LANDSCAPE_SPREAD",
                rotationDegrees = 90,
                einkMode = true,
                einkToneLevels = 16,
                einkFlashEnabled = true,
                einkFlashColor = "BLACK",
                einkHardwareRefresh = true,
                einkWaveform = "GC16",
                cropPercent = 12,
                tapLeftAction = "NEXT",
                tapCenterAction = "TOGGLE_CONTROLS",
                tapRightAction = "PREVIOUS",
                doubleTapZoom = 2.5f,
            ),
        )

        val restored = DesktopReaderSettingsStore(directory).load()
        assertEquals("DOUBLE_PAGE", restored.displayMode)
        assertTrue(restored.rightToLeft)
        assertEquals("SEPIA", restored.palette)
        assertEquals("COVER", restored.fitMode)
        assertEquals("LANDSCAPE_SPREAD", restored.orientationMode)
        assertEquals(90, restored.rotationDegrees)
        assertTrue(restored.einkMode)
        assertEquals(16, restored.einkToneLevels)
        assertTrue(restored.einkFlashEnabled)
        assertEquals("BLACK", restored.einkFlashColor)
        assertTrue(restored.einkHardwareRefresh)
        assertEquals("GC16", restored.einkWaveform)
        assertEquals(12, restored.cropPercent)
        assertEquals("NEXT", restored.tapLeftAction)
        assertEquals("TOGGLE_CONTROLS", restored.tapCenterAction)
        assertEquals("PREVIOUS", restored.tapRightAction)
        assertEquals(2.5f, restored.doubleTapZoom)
    }

    @Test
    fun unknownSettingsAreRejectedWithoutReplacingExistingValues() {
        val directory = Files.createTempDirectory("futon-reader-settings-invalid")
        val store = DesktopReaderSettingsStore(directory)
        store.save(DesktopReaderSettings())
        assertFailsWith<IllegalArgumentException> {
            store.save(DesktopReaderSettings(displayMode = "UNKNOWN"))
        }
        assertFailsWith<IllegalArgumentException> {
            store.save(DesktopReaderSettings(cropPercent = 90))
        }
        assertFailsWith<IllegalArgumentException> {
            store.save(DesktopReaderSettings(rotationDegrees = 45))
        }
        assertFailsWith<IllegalArgumentException> {
            store.save(DesktopReaderSettings(einkToneLevels = 8))
        }
        assertFailsWith<IllegalArgumentException> {
            store.save(DesktopReaderSettings(einkWaveform = "UNSUPPORTED"))
        }
        assertFailsWith<IllegalArgumentException> {
            store.save(DesktopReaderSettings(tapLeftAction = "EXECUTE_COMMAND"))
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
