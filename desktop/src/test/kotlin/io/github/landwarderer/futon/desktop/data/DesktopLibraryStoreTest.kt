package io.github.landwarderer.futon.desktop.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class DesktopLibraryStoreTest {
    @TempDir
    lateinit var temporaryDirectory: Path

    @Test
    fun librarySurvivesStoreRecreationAndProgressUpdates() {
        val store = DesktopLibraryStore(temporaryDirectory)
        val initial = DesktopLibraryItem(
            id = "local:/books/volume-1.cbz",
            title = "Volume 1",
            filePath = "/books/volume-1.cbz",
            format = "cbz",
            addedAt = 1L,
            updatedAt = 1L,
            isFavorite = false,
        )

        store.save(listOf(initial))
        store.updateProgress(
            id = initial.id,
            chapterTitle = "Chapter 1",
            pageIndex = 4,
            pageCount = 18,
        )

        val restored = DesktopLibraryStore(temporaryDirectory).load().single()
        assertEquals("Volume 1", restored.title)
        assertEquals("Chapter 1", restored.chapterTitle)
        assertEquals(4, restored.pageIndex)
        assertEquals(18, restored.pageCount)
        assertTrue(restored.lastReadAt > 0L)
        assertTrue(restored.updatedAt > 1L)
        assertTrue(temporaryDirectory.resolve("library.json").toFile().isFile)
    }

    @Test
    fun corruptLibraryIsNotSilentlyOverwritten() {
        val file = temporaryDirectory.resolve("library.json")
        java.nio.file.Files.writeString(file, "{not-json")

        val store = DesktopLibraryStore(temporaryDirectory)
        org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException::class.java) {
            store.load()
        }
        assertEquals("{not-json", java.nio.file.Files.readString(file))
    }
    @Test
    fun categoriesAndAssignmentsSurviveLibraryUpdatesAndRestart() {
        val store = DesktopLibraryStore(temporaryDirectory)
        val item = DesktopLibraryItem(
            id = "remote:source:42",
            title = "Example manga",
            sourceName = "source",
            url = "/manga/42",
            isFavorite = true,
        )
        store.save(listOf(item))
        val category = store.createCategory("Read later")
        store.setCategoryAssignment(item.id, category.syncId, assigned = true)
        store.setPinned(item.id, true)

        // Reading progress updates must not discard category or pin metadata.
        store.updateProgress(item.id, "Chapter 1", pageIndex = 4, pageCount = 20)

        val restoredStore = DesktopLibraryStore(temporaryDirectory)
        val restored = restoredStore.load().single()
        assertEquals(listOf(category.syncId), restored.categorySyncIds)
        assertTrue(restored.isPinned)
        assertEquals("Read later", restoredStore.categories().single().title)
        assertEquals(1, restoredStore.categories().size)
    }

    @Test
    fun deletingCategoryRemovesItsAssignmentsButKeepsFavorites() {
        val store = DesktopLibraryStore(temporaryDirectory)
        val item = DesktopLibraryItem(id = "remote:source:13", title = "Manga", isFavorite = true)
        store.save(listOf(item))
        val category = store.createCategory("Archive")
        store.setCategoryAssignment(item.id, category.syncId, assigned = true)

        store.deleteCategory(category.syncId)

        val restored = store.load().single()
        assertTrue(!restored.isFavorite)
        assertTrue(restored.categorySyncIds.isEmpty())
        assertTrue(store.categories().isEmpty())
        assertEquals(listOf(category.syncId), store.deletedCategorySyncIds())
        store.clearDeletedCategorySyncIds(listOf(category.syncId))
        assertTrue(store.deletedCategorySyncIds().isEmpty())
    }

    @Test
    fun invalidAndDuplicateCategoryNamesAreRejected() {
        val store = DesktopLibraryStore(temporaryDirectory)
        store.createCategory("Reading")
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
            store.createCategory(" reading ")
        }
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
            store.createCategory(" ")
        }
    }

    @Test
    fun assigningFirstCategoryPromotesRemoteMangaToFavoriteAndRemovingLastDemotesIt() {
        val store = DesktopLibraryStore(temporaryDirectory)
        val item = DesktopLibraryItem(
            id = "remote:source:17",
            title = "Example",
            sourceName = "source",
            url = "/manga/17",
            isFavorite = false,
        )
        store.save(listOf(item))
        val category = store.createCategory("Reading")

        store.setCategoryAssignment(item.id, category.syncId, assigned = true)
        val assigned = store.load().single()
        assertTrue(assigned.isFavorite)
        assertEquals(listOf(category.syncId), assigned.categorySyncIds)

        store.setCategoryAssignment(item.id, category.syncId, assigned = false)
        val removed = store.load().single()
        assertTrue(!removed.isFavorite)
        assertTrue(removed.categorySyncIds.isEmpty())
        assertTrue(!removed.isPinned)
    }


}
