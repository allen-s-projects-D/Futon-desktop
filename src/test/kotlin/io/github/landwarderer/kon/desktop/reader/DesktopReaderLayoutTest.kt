package io.github.landwarderer.kon.desktop.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DesktopReaderLayoutTest {
    @Test
    fun automaticOrientationUsesTheSelectedLayout() {
        assertEquals(
            DesktopReaderLayout.SINGLE_PAGE,
            DesktopReaderLayout.displayMode(DesktopReaderSettings(displayMode = DesktopReaderLayout.SINGLE_PAGE)),
        )
        assertEquals(
            DesktopReaderLayout.DOUBLE_PAGE,
            DesktopReaderLayout.displayMode(DesktopReaderSettings(displayMode = DesktopReaderLayout.DOUBLE_PAGE)),
        )
        assertEquals(
            DesktopReaderLayout.WEBTOON,
            DesktopReaderLayout.displayMode(DesktopReaderSettings(displayMode = DesktopReaderLayout.WEBTOON)),
        )
    }

    @Test
    fun explicitOrientationOverridesTheSavedLayout() {
        assertEquals(
            DesktopReaderLayout.SINGLE_PAGE,
            DesktopReaderLayout.displayMode(
                DesktopReaderSettings(displayMode = DesktopReaderLayout.WEBTOON, orientationMode = "PORTRAIT_PAGE"),
            ),
        )
        assertEquals(
            DesktopReaderLayout.DOUBLE_PAGE,
            DesktopReaderLayout.displayMode(
                DesktopReaderSettings(displayMode = DesktopReaderLayout.WEBTOON, orientationMode = "LANDSCAPE_SPREAD"),
            ),
        )
    }

    @Test
    fun layoutControlsBatchSizeAndNavigationStep() {
        assertEquals(1, DesktopReaderLayout.batchSize(DesktopReaderSettings()))
        assertEquals(2, DesktopReaderLayout.batchSize(DesktopReaderSettings(displayMode = DesktopReaderLayout.DOUBLE_PAGE)))
        assertEquals(5, DesktopReaderLayout.batchSize(DesktopReaderSettings(displayMode = DesktopReaderLayout.WEBTOON)))
        assertEquals(5, DesktopReaderLayout.pageStep(DesktopReaderSettings(displayMode = DesktopReaderLayout.WEBTOON)))
    }

    @Test
    fun navigationNormalizesToTheBeginningOfEachBatch() {
        val spreads = DesktopReaderSettings(displayMode = DesktopReaderLayout.DOUBLE_PAGE)
        val webtoon = DesktopReaderSettings(displayMode = DesktopReaderLayout.WEBTOON)

        assertEquals(4, DesktopReaderLayout.normalizePageIndex(5, spreads))
        assertEquals(5, DesktopReaderLayout.normalizePageIndex(9, webtoon))
        assertEquals(10, DesktopReaderLayout.normalizePageIndex(14, webtoon))
        assertFailsWith<IllegalArgumentException> {
            DesktopReaderLayout.normalizePageIndex(-1, webtoon)
        }
    }

    @Test
    fun webtoonProgressDoesNotMarkTheLoadedBatchAsRead() {
        val webtoon = DesktopReaderSettings(displayMode = DesktopReaderLayout.WEBTOON)
        val spread = DesktopReaderSettings(displayMode = DesktopReaderLayout.DOUBLE_PAGE)

        assertEquals(0, DesktopReaderLayout.progressPageIndex(0, 4, webtoon))
        assertEquals(4, DesktopReaderLayout.progressPageIndex(5, 9, webtoon))
        assertEquals(9, DesktopReaderLayout.progressPageIndex(10, 11, webtoon))
        assertEquals(11, DesktopReaderLayout.progressPageIndex(10, 11, spread))
        assertFalse(DesktopReaderLayout.shouldAutoCompleteChapter(webtoon))
        assertTrue(DesktopReaderLayout.shouldAutoCompleteChapter(spread))
        assertTrue(DesktopReaderLayout.shouldAutoCompleteChapter(DesktopReaderSettings()))
    }
}
