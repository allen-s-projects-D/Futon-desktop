package io.github.landwarderer.kon.desktop.reader

/**
 * Pure reading-layout rules shared by the native GTK reader and its tests.
 *
 * The Compose compatibility reader has its own richer presentation layer. This class keeps
 * the native GTK reader's batch, navigation, and progress decisions deterministic.
 */
object DesktopReaderLayout {
    const val SINGLE_PAGE = "PAGED"
    const val DOUBLE_PAGE = "DOUBLE_PAGE"
    const val WEBTOON = "WEBTOON"

    fun displayMode(settings: DesktopReaderSettings): String =
        when (settings.orientationMode) {
            "PORTRAIT_PAGE" -> SINGLE_PAGE
            "LANDSCAPE_SPREAD" -> DOUBLE_PAGE
            else -> when (settings.displayMode) {
                DOUBLE_PAGE -> DOUBLE_PAGE
                WEBTOON -> WEBTOON
                else -> SINGLE_PAGE
            }
        }

    fun batchSize(settings: DesktopReaderSettings): Int =
        when (displayMode(settings)) {
            DOUBLE_PAGE -> 2
            WEBTOON -> 5
            else -> 1
        }

    fun pageStep(settings: DesktopReaderSettings): Int = batchSize(settings)

    fun normalizePageIndex(pageIndex: Int, settings: DesktopReaderSettings): Int {
        require(pageIndex >= 0) { "Page index cannot be negative." }
        val step = pageStep(settings)
        return (pageIndex / step) * step
    }

    /**
     * Webtoon progress is advanced to the previously completed page batch. The current batch
     * remains pending until the reader moves on; the final batch requires explicit completion.
     */
    fun progressPageIndex(
        firstPageIndex: Int,
        lastPageIndex: Int,
        settings: DesktopReaderSettings,
    ): Int {
        require(firstPageIndex >= 0) { "First page index cannot be negative." }
        require(lastPageIndex >= firstPageIndex) { "Last page index must not precede the first page." }
        return if (displayMode(settings) == WEBTOON) {
            (firstPageIndex - 1).coerceAtLeast(0)
        } else {
            lastPageIndex
        }
    }

    fun shouldAutoCompleteChapter(settings: DesktopReaderSettings): Boolean =
        displayMode(settings) != WEBTOON
}
