package io.github.landwarderer.futon.desktop.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.koitharu.kotatsu.parsers.model.Manga
import io.github.landwarderer.futon.desktop.novel.DesktopNovel
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import java.util.UUID

@Serializable
data class DesktopLibraryItem(
    val id: String,
    val title: String,
    val sourceName: String? = null,
    val url: String? = null,
    val publicUrl: String? = null,
    val coverUrl: String? = null,
    val filePath: String? = null,
    val format: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
    val isFavorite: Boolean = true,
    val lastReadAt: Long = 0L,
    val chapterTitle: String? = null,
    val chapterId: Long = 0L,
    val pageIndex: Int = 0,
    val pageCount: Int = 0,
    val categorySyncIds: List<String> = emptyList(),
    val isPinned: Boolean = false,
    val updatedAt: Long = addedAt,
)

@Serializable
data class DesktopLibraryCategory(
    val syncId: String,
    val title: String,
    val sortKey: Int,
    val order: String = "NEWEST",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val isTrackingEnabled: Boolean = true,
    val isVisibleInLibrary: Boolean = true,
)

@Serializable
private data class DesktopLibraryDocument(
    @SerialName("schema_version") val schemaVersion: Int = 3,
    val items: List<DesktopLibraryItem> = emptyList(),
    val categories: List<DesktopLibraryCategory> = emptyList(),
    val deletedCategorySyncIds: List<String> = emptyList(),
)

/**
 * Stores desktop-only file references and reading progress under the user's XDG data directory.
 * The library index is written atomically and restricted to the current user on POSIX filesystems.
 */
class DesktopLibraryStore(
    private val dataDirectory: Path = defaultDataDirectory(),
) {
    private val file: Path = dataDirectory.resolve("library.json")
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    @Synchronized
    fun load(): List<DesktopLibraryItem> = loadDocument().items
        .distinctBy { it.id }
        .sortedByDescending { it.lastReadAt.takeIf { ts -> ts > 0L } ?: it.addedAt }

    @Synchronized
    fun categories(): List<DesktopLibraryCategory> = loadDocument().categories.sortedBy { it.sortKey }

    @Synchronized
    fun deletedCategorySyncIds(): List<String> = loadDocument().deletedCategorySyncIds

    @Synchronized
    fun clearDeletedCategorySyncIds(syncIds: Collection<String>) {
        if (syncIds.isEmpty()) return
        val document = loadDocument()
        val cleared = document.deletedCategorySyncIds.filterNot { it in syncIds }
        if (cleared.size != document.deletedCategorySyncIds.size) {
            saveDocument(document.copy(deletedCategorySyncIds = cleared))
        }
    }

    @Synchronized
    fun save(items: List<DesktopLibraryItem>) {
        val current = loadDocument()
        saveDocument(current.copy(items = items.distinctBy { it.id }))
    }

    @Synchronized
    fun createCategory(title: String): DesktopLibraryCategory {
        val normalized = title.trim()
        require(normalized.isNotEmpty() && normalized.length <= MAX_CATEGORY_TITLE_CHARS) {
            "Category names must contain 1–80 characters."
        }
        val document = loadDocument()
        require(document.categories.none { it.title.equals(normalized, ignoreCase = true) }) {
            "A category with this name already exists."
        }
        val now = System.currentTimeMillis()
        val category = DesktopLibraryCategory(
            syncId = UUID.randomUUID().toString(),
            title = normalized,
            sortKey = (document.categories.maxOfOrNull { it.sortKey } ?: -1) + 1,
            createdAt = now,
            updatedAt = now,
        )
        saveDocument(document.copy(categories = document.categories + category))
        return category
    }

    @Synchronized
    fun updateCategory(syncId: String, title: String): DesktopLibraryCategory {
        val normalized = title.trim()
        require(normalized.isNotEmpty() && normalized.length <= MAX_CATEGORY_TITLE_CHARS) {
            "Category names must contain 1–80 characters."
        }
        val document = loadDocument()
        require(document.categories.none { it.syncId != syncId && it.title.equals(normalized, ignoreCase = true) }) {
            "A category with this name already exists."
        }
        val previous = document.categories.firstOrNull { it.syncId == syncId }
            ?: throw IllegalArgumentException("The selected category no longer exists.")
        val updated = previous.copy(title = normalized, updatedAt = System.currentTimeMillis())
        saveDocument(document.copy(categories = document.categories.map { if (it.syncId == syncId) updated else it }))
        return updated
    }

    @Synchronized
    fun replaceCategories(categories: List<DesktopLibraryCategory>) {
        val document = loadDocument()
        val deletedIds = document.deletedCategorySyncIds.toSet()
        val activeCategories = categories.filterNot { it.syncId in deletedIds }
        val validIds = activeCategories.mapTo(HashSet()) { it.syncId }
        val updatedItems = document.items.map { item ->
            if (item.categorySyncIds.isEmpty()) item
            else {
                val retained = item.categorySyncIds.filter { it in validIds }
                if (retained.size == item.categorySyncIds.size) item
                else item.copy(
                    categorySyncIds = retained,
                    isFavorite = retained.isNotEmpty(),
                    isPinned = retained.isNotEmpty() && item.isPinned,
                    updatedAt = System.currentTimeMillis(),
                )
            }
        }
        saveDocument(
            document.copy(
                items = updatedItems,
                categories = activeCategories.distinctBy { it.syncId }.sortedBy { it.sortKey },
            ),
        )
    }

    @Synchronized
    fun deleteCategory(syncId: String): List<DesktopLibraryItem> {
        val document = loadDocument()
        val category = document.categories.firstOrNull { it.syncId == syncId } ?: return document.items
        val now = System.currentTimeMillis()
        val updatedItems = document.items.map { item ->
            if (syncId in item.categorySyncIds) {
                val remaining = item.categorySyncIds - syncId
                item.copy(
                    categorySyncIds = remaining,
                    isFavorite = remaining.isNotEmpty(),
                    isPinned = remaining.isNotEmpty() && item.isPinned,
                    updatedAt = now,
                )
            } else item
        }
        saveDocument(
            document.copy(
                items = updatedItems,
                categories = document.categories.filterNot { it.syncId == syncId },
                deletedCategorySyncIds = (document.deletedCategorySyncIds + category.syncId).distinct(),
            ),
        )
        return updatedItems
    }

    @Synchronized
    fun setCategoryAssignment(itemId: String, categorySyncId: String, assigned: Boolean): List<DesktopLibraryItem> {
        val document = loadDocument()
        require(document.categories.any { it.syncId == categorySyncId }) { "The selected category no longer exists." }
        val updated = document.items.map { item ->
            if (item.id != itemId) return@map item
            val ids = item.categorySyncIds.toMutableSet()
            if (assigned) ids += categorySyncId else ids -= categorySyncId
            if (ids == item.categorySyncIds.toSet()) item
            else item.copy(
                categorySyncIds = ids.toList().sorted(),
                isFavorite = when {
                    assigned && item.sourceName != null && item.url != null -> true
                    !assigned && ids.isEmpty() -> false
                    else -> item.isFavorite
                },
                isPinned = if (!assigned && ids.isEmpty()) false else item.isPinned,
                updatedAt = System.currentTimeMillis(),
            )
        }
        saveDocument(document.copy(items = updated))
        return updated
    }

    @Synchronized
    fun setPinned(itemId: String, pinned: Boolean): List<DesktopLibraryItem> {
        val document = loadDocument()
        val updated = document.items.map { item ->
            if (item.id == itemId && item.isPinned != pinned) {
                item.copy(isPinned = pinned, updatedAt = System.currentTimeMillis())
            } else item
        }
        saveDocument(document.copy(items = updated))
        return updated
    }

    @Synchronized
    fun removeFavorite(itemId: String): List<DesktopLibraryItem> {
        val document = loadDocument()
        val updated = document.items.map { item ->
            if (item.id == itemId && item.isFavorite) {
                item.copy(isFavorite = false, isPinned = false, categorySyncIds = emptyList(), updatedAt = System.currentTimeMillis())
            } else item
        }
        saveDocument(document.copy(items = updated))
        return updated
    }

    private fun loadDocument(): DesktopLibraryDocument {
        if (!Files.isRegularFile(file)) return DesktopLibraryDocument()
        return try {
            json.decodeFromString<DesktopLibraryDocument>(Files.readString(file))
        } catch (error: SerializationException) {
            throw IOException("The Futon desktop library file is invalid. It was not overwritten.", error)
        }
    }

    private fun saveDocument(document: DesktopLibraryDocument) {
        Files.createDirectories(dataDirectory)
        restrictPermissions(dataDirectory, DIRECTORY_PERMISSIONS)
        val normalized = document.copy(
            schemaVersion = 3,
            items = document.items.distinctBy { it.id },
            categories = document.categories.distinctBy { it.syncId }.sortedBy { it.sortKey },
            deletedCategorySyncIds = document.deletedCategorySyncIds.distinct(),
        )
        val bytes = json.encodeToString(DesktopLibraryDocument.serializer(), normalized).toByteArray(Charsets.UTF_8)
        val temporary = Files.createTempFile(dataDirectory, ".library-", ".tmp")
        try {
            Files.write(
                temporary,
                bytes,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING,
            )
            restrictPermissions(temporary, FILE_PERMISSIONS)
            try {
                Files.move(
                    temporary,
                    file,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING)
            }
            restrictPermissions(file, FILE_PERMISSIONS)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    @Synchronized
    fun addRemote(manga: Manga): List<DesktopLibraryItem> {
        val current = load().toMutableList()
        val id = remoteId(manga)
        val existing = current.indexOfFirst { it.id == id }
        val updated = DesktopLibraryItem(
            id = id,
            title = manga.title,
            sourceName = manga.source.name,
            url = manga.url,
            publicUrl = manga.publicUrl,
            coverUrl = manga.coverUrl,
            isFavorite = true,
            updatedAt = System.currentTimeMillis(),
        )
        if (existing >= 0) current[existing] = current[existing].copy(
            title = updated.title,
            sourceName = updated.sourceName,
            url = updated.url,
            publicUrl = updated.publicUrl,
            coverUrl = updated.coverUrl,
            isFavorite = true,
            updatedAt = System.currentTimeMillis(),
        ) else current.add(updated)
        save(current)
        return current
    }

    @Synchronized
    fun trackRemote(manga: Manga): List<DesktopLibraryItem> {
        val current = load().toMutableList()
        val id = remoteId(manga)
        val existing = current.indexOfFirst { it.id == id }
        val previous = current.getOrNull(existing)
        val updated = DesktopLibraryItem(
            id = id,
            title = manga.title,
            sourceName = manga.source.name,
            url = manga.url,
            publicUrl = manga.publicUrl,
            coverUrl = manga.coverUrl,
            isFavorite = previous?.isFavorite ?: false,
            addedAt = previous?.addedAt ?: System.currentTimeMillis(),
            lastReadAt = previous?.lastReadAt ?: 0L,
            chapterTitle = previous?.chapterTitle,
            chapterId = previous?.chapterId ?: 0L,
            pageIndex = previous?.pageIndex ?: 0,
            pageCount = previous?.pageCount ?: 0,
            categorySyncIds = previous?.categorySyncIds.orEmpty(),
            isPinned = previous?.isPinned ?: false,
            updatedAt = previous?.updatedAt ?: previous?.addedAt ?: System.currentTimeMillis(),
        )
        if (existing >= 0) current[existing] = updated else current.add(updated)
        save(current)
        return current
    }

    @Synchronized
    fun trackNovel(novel: DesktopNovel): List<DesktopLibraryItem> {
        val current = load().toMutableList()
        val id = "novel:${novel.sourceId}:${novel.id}"
        val existing = current.indexOfFirst { it.id == id }
        val previous = current.getOrNull(existing)
        val updated = DesktopLibraryItem(
            id = id,
            title = novel.title,
            sourceName = novel.sourceName,
            url = novel.url,
            publicUrl = novel.url,
            coverUrl = novel.coverUrl,
            format = "novel",
            isFavorite = previous?.isFavorite ?: false,
            addedAt = previous?.addedAt ?: System.currentTimeMillis(),
            lastReadAt = previous?.lastReadAt ?: 0L,
            chapterTitle = previous?.chapterTitle,
            chapterId = previous?.chapterId ?: 0L,
            pageIndex = previous?.pageIndex ?: 0,
            pageCount = previous?.pageCount ?: 0,
            categorySyncIds = previous?.categorySyncIds.orEmpty(),
            isPinned = previous?.isPinned ?: false,
            updatedAt = previous?.updatedAt ?: previous?.addedAt ?: System.currentTimeMillis(),
        )
        if (existing >= 0) current[existing] = updated else current.add(updated)
        save(current)
        return current
    }

    @Synchronized
    fun addLocal(path: Path): List<DesktopLibraryItem> {
        val absolute = path.toAbsolutePath().normalize()
        require(Files.isRegularFile(absolute)) { "Selected media file does not exist: $absolute" }
        val extension = absolute.fileName.toString().substringAfterLast('.', "").lowercase()
        require(extension in SUPPORTED_LOCAL_FORMATS) {
            "Unsupported file type .$extension. Supported formats: CBZ, PDF, and EPUB."
        }
        val id = "local:${absolute}"
        val current = load().toMutableList()
        if (current.none { it.id == id }) {
            current.add(
                DesktopLibraryItem(
                    id = id,
                    title = absolute.fileName.toString().substringBeforeLast('.'),
                    filePath = absolute.toString(),
                    format = extension,
                    isFavorite = false,
                ),
            )
            save(current)
        }
        return current
    }

    @Synchronized
    fun updateProgress(
        id: String,
        chapterTitle: String?,
        pageIndex: Int,
        pageCount: Int,
        chapterId: Long = 0L,
    ): List<DesktopLibraryItem> {
        val current = load().map {
            if (it.id == id) {
                it.copy(
                    lastReadAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis(),
                    chapterTitle = chapterTitle,
                    chapterId = chapterId,
                    pageIndex = pageIndex.coerceAtLeast(0),
                    pageCount = pageCount.coerceAtLeast(0),
                )
            } else it
        }
        save(current)
        return current
    }

    @Synchronized
    fun remove(id: String): List<DesktopLibraryItem> {
        val updated = load().filterNot { it.id == id }
        save(updated)
        return updated
    }

    companion object {
        const val MAX_CATEGORY_TITLE_CHARS = 80
        val SUPPORTED_LOCAL_FORMATS = setOf("cbz", "pdf", "epub")

        fun remoteId(manga: Manga): String = "remote:${manga.source.name}:${manga.id}"

        private val DIRECTORY_PERMISSIONS = setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.OWNER_EXECUTE,
        )
        private val FILE_PERMISSIONS = setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
        )

        private fun defaultDataDirectory(): Path {
            val xdg = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
            val base = xdg?.let { Path.of(it) } ?: Path.of(System.getProperty("user.home"), ".local", "share")
            return base.resolve("futon")
        }

        private fun restrictPermissions(path: Path, permissions: Set<PosixFilePermission>) {
            runCatching { Files.setPosixFilePermissions(path, permissions) }
        }
    }
}
