package io.github.landwarderer.futon.desktop.download

import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DesktopDownloadQueueStoreTest {
    @Test
    fun queueSurvivesRestartAndRecoversInterruptedDownloads() {
        val directory = Files.createTempDirectory("futon-download-queue")
        val store = DesktopDownloadQueueStore(directory)
        val queued = DesktopDownloadItem(
            id = "source:4:9",
            mangaId = 4L,
            mangaTitle = "Example",
            sourceName = "TestSource",
            mangaUrl = "/manga/4",
            publicUrl = "https://example.org/manga/4",
            coverUrl = null,
            chapterId = 9L,
            chapterTitle = "Chapter 9",
            status = DesktopDownloadStatus.DOWNLOADING,
            downloadedPages = 3,
            totalPages = 12,
        )
        store.save(listOf(queued))
        val restored = store.load()
        assertEquals(1, restored.size)
        assertEquals(DesktopDownloadStatus.QUEUED, restored.single().status)
        assertEquals(3, restored.single().downloadedPages)
        assertEquals(12, restored.single().totalPages)
    }

    @Test
    fun corruptQueueIsReportedWithoutBeingOverwritten() {
        val directory = Files.createTempDirectory("futon-download-corrupt")
        val queueDirectory = Files.createDirectories(directory.resolve("downloads"))
        val queueFile = queueDirectory.resolve("queue.json")
        Files.writeString(queueFile, "{not-json")
        assertFailsWith<IOException> { DesktopDownloadQueueStore(directory).load() }
        assertTrue(Files.readString(queueFile) == "{not-json")
    }
}
