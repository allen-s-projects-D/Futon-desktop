package io.github.landwarderer.futon.desktop.novel.download

import java.nio.file.Files
import io.github.landwarderer.futon.desktop.data.DesktopLibraryItem
import io.github.landwarderer.futon.desktop.media.DesktopMediaService
import io.github.landwarderer.futon.desktop.novel.DesktopNovelChapter
import io.github.landwarderer.futon.desktop.novel.requireNovelChapterDownloadable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DesktopNovelDownloadQueueStoreTest {
    @Test
    fun downloadGuardRejectsLockedChaptersAndAllowsUnlockedChapters() {
        val unlocked = DesktopNovelChapter("free", "Free chapter", "https://example.org/free", 0)
        val locked = DesktopNovelChapter("paid", "Paid chapter", "https://example.org/paid", 1, isLocked = true)

        requireNovelChapterDownloadable(unlocked)
        val error = assertFailsWith<IllegalArgumentException> {
            requireNovelChapterDownloadable(locked)
        }
        assertTrue(error.message.orEmpty().contains("marked as locked"))
    }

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
    @Test
    fun downloadedNovelEpubOpensThroughTheSharedDesktopReader() {
        val directory = Files.createTempDirectory("futon-novel-epub")
        val epub = directory.resolve("chapter.epub")
        DesktopNovelDownloadManager.createEpub(epub, "A Novel & Chapter 1", "First paragraph.\n\nSecond paragraph with <literal> text.")

        val item = DesktopLibraryItem(
            id = "novel-offline:test",
            title = "A Novel",
            filePath = epub.toAbsolutePath().toString(),
            format = "epub",
            chapterTitle = "Chapter 1",
            pageCount = 1,
        )
        assertEquals(1, DesktopMediaService.pageCount(item))
        val page = DesktopMediaService.loadPage(item, 0)
        assertTrue(page.text.orEmpty().contains("First paragraph."))
        assertTrue(page.text.orEmpty().contains("Second paragraph with <literal> text."))
    }

}
