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
)

@Serializable
private data class DesktopLibraryDocument(
    @SerialName("schema_version") val schemaVersion: Int = 1,
    val items: List<DesktopLibraryItem> = emptyList(),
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
    fun load(): List<DesktopLibraryItem> {
        if (!Files.isRegularFile(file)) return emptyList()
        return try {
            val document = json.decodeFromString<DesktopLibraryDocument>(Files.readString(file))
            document.items.distinctBy { it.id }.sortedByDescending { it.lastReadAt.takeIf { ts -> ts > 0L } ?: it.addedAt }
        } catch (error: SerializationException) {
            throw IOException("The Futon desktop library file is invalid. It was not overwritten.", error)
        }
    }

    @Synchronized
    fun save(items: List<DesktopLibraryItem>) {
        Files.createDirectories(dataDirectory)
        restrictPermissions(dataDirectory, DIRECTORY_PERMISSIONS)
        val document = DesktopLibraryDocument(items = items.distinctBy { it.id })
        val bytes = json.encodeToString(DesktopLibraryDocument.serializer(), document).toByteArray(Charsets.UTF_8)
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
        )
        if (existing >= 0) current[existing] = current[existing].copy(
            title = updated.title,
            sourceName = updated.sourceName,
            url = updated.url,
            publicUrl = updated.publicUrl,
            coverUrl = updated.coverUrl,
            isFavorite = true,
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
