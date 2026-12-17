package io.github.landwarderer.futon.desktop.novel.download

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DesktopNovelDownloadQueueStoreTest {
    @Test
    fun interruptedQueueItemsAreResetForRestart() {
        val directory = Files.createTempDirectory("futon-novel-downloads")
        val store = DesktopNovelDownloadQueueStore(directory.resolve("queue.json"))
        val item = DesktopNovelDownloadItem(
            id = "source:chapter",
            sourceId = "royalroad",
            sourceName = "Royal Road",
            novelId = "novel-1",
            novelTitle = "Novel",
            novelUrl = "https://example.org/fiction/1",
            coverUrl = null,
            chapterId = "chapter-1",
            chapterTitle = "Chapter 1",
            chapterUrl = "https://example.org/fiction/1/chapter/1",
            chapterIndex = 0,
            status = DesktopNovelDownloadStatus.DOWNLOADING,
        )

        store.save(listOf(item))

        val restored = store.load()
        assertEquals(DesktopNovelDownloadStatus.QUEUED, restored.single().status)
        assertEquals(item.chapterTitle, restored.single().chapterTitle)
    }

    @Test
    fun corruptQueueIsNeverSilentlyReplaced() {
        val directory = Files.createTempDirectory("futon-novel-corrupt")
        Files.createDirectories(directory)
        val path = directory.resolve("queue.json")
        Files.writeString(path, "{broken")

        assertFailsWith<java.io.IOException> { DesktopNovelDownloadQueueStore(path).load() }
        assertTrue(Files.readString(path) == "{broken")
    }
}
