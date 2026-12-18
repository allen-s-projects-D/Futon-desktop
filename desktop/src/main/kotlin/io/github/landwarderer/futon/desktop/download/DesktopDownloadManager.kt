package io.github.landwarderer.futon.desktop.download

import io.github.landwarderer.futon.desktop.data.DesktopLibraryItem
import io.github.landwarderer.futon.desktop.data.DesktopLibraryStore
import io.github.landwarderer.futon.desktop.platform.DesktopMangaLoaderContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Request
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.koitharu.kotatsu.parsers.model.MangaSource
import java.io.BufferedOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@Serializable
enum class DesktopDownloadStatus(val label: String) {
    QUEUED("Queued"),
    DOWNLOADING("Downloading"),
    PAUSED("Paused"),
    COMPLETED("Completed"),
    FAILED("Failed"),
}

@Serializable
data class DesktopDownloadItem(
    val id: String,
    val mangaId: Long,
    val mangaTitle: String,
    val sourceName: String,
    val mangaUrl: String,
    val publicUrl: String,
    val coverUrl: String?,
    val chapterId: Long,
    val chapterTitle: String,
    val addedAt: Long = System.currentTimeMillis(),
    val status: DesktopDownloadStatus = DesktopDownloadStatus.QUEUED,
    val downloadedPages: Int = 0,
    val totalPages: Int = 0,
    val outputPath: String? = null,
    val error: String? = null,
    val priority: Int = 0,
    val attemptCount: Int = 0,
    val availableAtMillis: Long = 0L,
)

internal class DesktopDownloadQueueStore(dataDirectory: Path) {
    private val directory = dataDirectory.resolve("downloads")
    private val file = directory.resolve("queue.json")
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    @Synchronized
    fun load(): List<DesktopDownloadItem> {
        if (!Files.isRegularFile(file)) return emptyList()
        val saved = try {
            json.decodeFromString<List<DesktopDownloadItem>>(Files.readString(file))
        } catch (error: Exception) {
            throw IOException("The Futon download queue is invalid. It was not overwritten.", error)
        }
        return saved.map { item ->
            if (item.status == DesktopDownloadStatus.DOWNLOADING) {
                item.copy(status = DesktopDownloadStatus.QUEUED, downloadedPages = 0, error = null)
            } else {
                item
            }
        }
    }

    @Synchronized
    fun save(items: List<DesktopDownloadItem>) {
        Files.createDirectories(directory)
        restrictPermissions(directory, DIRECTORY_PERMISSIONS)
        val temporary = Files.createTempFile(directory, ".queue-", ".tmp")
        try {
            Files.writeString(temporary, json.encodeToString(items), Charsets.UTF_8, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)
            restrictPermissions(temporary, FILE_PERMISSIONS)
            try {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING)
            }
            restrictPermissions(file, FILE_PERMISSIONS)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun restrictPermissions(path: Path, permissions: Set<java.nio.file.attribute.PosixFilePermission>) {
        runCatching { Files.setPosixFilePermissions(path, permissions) }
    }

    private companion object {
        val DIRECTORY_PERMISSIONS = setOf(
            java.nio.file.attribute.PosixFilePermission.OWNER_READ,
            java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
            java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE,
        )
        val FILE_PERMISSIONS = setOf(
            java.nio.file.attribute.PosixFilePermission.OWNER_READ,
            java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
        )
    }
}

/** Persistent single-worker chapter downloader. Interrupted transfers restart at page one. */
class DesktopDownloadManager(
    private val parserContext: DesktopMangaLoaderContext,
    private val libraryStore: DesktopLibraryStore,
    private val dataDirectory: Path = defaultDataDirectory(),
    private val policyStore: DesktopDownloadPolicyStore = DesktopDownloadPolicyStore(dataDirectory),
) : AutoCloseable {
    private val store = DesktopDownloadQueueStore(dataDirectory)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val workerLockPath = dataDirectory.resolve("downloads").resolve(".manga-worker.lock")
    private val mutableState = MutableStateFlow(store.load())
    private var worker: Job? = null
    private var processLock: DesktopDownloadProcessLock? = null
    private var leaseRetry: Job? = null

    val state: StateFlow<List<DesktopDownloadItem>> = mutableState

    init {
        store.save(mutableState.value)
        startWorker()
    }

    fun enqueue(manga: Manga, chapter: MangaChapter) {
        val id = "${manga.source.name}:${manga.id}:${chapter.id}"
        synchronized(lock) {
            if (mutableState.value.any { it.id == id && it.status != DesktopDownloadStatus.FAILED }) return
            val item = DesktopDownloadItem(
                id = id,
                mangaId = manga.id,
                mangaTitle = manga.title,
                sourceName = manga.source.name,
                mangaUrl = manga.url,
                publicUrl = manga.publicUrl,
                coverUrl = manga.coverUrl,
                chapterId = chapter.id,
                chapterTitle = chapter.name,
            )
            updateLocked { items -> items.filterNot { it.id == id } + item }
        }
        startWorker()
    }

    fun updatePriority(id: String, priority: Int) {
        require(priority in -5..5) { "Download priority must be between -5 and 5." }
        update(id) { it.copy(priority = priority) }
        startWorker()
    }

    fun pause(id: String) {
        update(id) { item ->
            if (item.status == DesktopDownloadStatus.QUEUED || item.status == DesktopDownloadStatus.DOWNLOADING) {
                item.copy(status = DesktopDownloadStatus.PAUSED, error = null)
            } else item
        }
    }

    fun resume(id: String) {
        update(id) { item ->
            if (item.status == DesktopDownloadStatus.PAUSED) item.copy(status = DesktopDownloadStatus.QUEUED, downloadedPages = 0, error = null)
            else item
        }
        startWorker()
    }

    fun retry(id: String) {
        update(id) { item ->
            if (item.status == DesktopDownloadStatus.FAILED) item.copy(
                status = DesktopDownloadStatus.QUEUED,
                downloadedPages = 0,
                totalPages = 0,
                error = null,
                outputPath = null,
                attemptCount = 0,
                availableAtMillis = 0L,
            ) else item
        }
        startWorker()
    }

    fun remove(id: String) {
        synchronized(lock) { updateLocked { items -> items.filterNot { it.id == id } } }
    }

    fun clearCompleted() {
        synchronized(lock) { updateLocked { items -> items.filterNot { it.status == DesktopDownloadStatus.COMPLETED } } }
    }

    private fun startWorker() {
        synchronized(lock) {
            if (worker?.isActive == true) return
            if (processLock == null) {
                processLock = DesktopDownloadProcessLock.tryAcquire(workerLockPath)
                if (processLock == null) {
                    if (leaseRetry?.isActive != true) {
                        leaseRetry = scope.launch {
                            delay(15_000)
                            startWorker()
                        }
                    }
                    return
                }
            }
            worker = scope.launch {
                try {
                    runQueue()
                } finally {
                    synchronized(lock) {
                        worker = null
                        processLock?.close()
                        processLock = null
                    }
                    if (mutableState.value.any { it.status == DesktopDownloadStatus.QUEUED }) startWorker()
                }
            }
        }
    }

    private suspend fun runQueue() = coroutineScope {
        repeat(MAX_DOWNLOAD_WORKER_SLOTS) { workerIndex ->
            launch { runQueueWorker(workerIndex) }
        }
    }

    private suspend fun runQueueWorker(workerIndex: Int) {
        while (true) {
            currentCoroutineContext().ensureActive()
            val snapshot = mutableState.value
            val pending = snapshot.filter { it.status == DesktopDownloadStatus.QUEUED }
            val hasActiveDownload = snapshot.any { it.status == DesktopDownloadStatus.DOWNLOADING }
            if (pending.isEmpty() && !hasActiveDownload) return

            val policy = policyStore.load()
            if (!isDownloadWorkerSlotEnabled(workerIndex, policy.maxConcurrentPerQueue)) {
                delay(1_000)
                continue
            }

            val constraint = DesktopDownloadConstraints.evaluate(policy)
            if (!constraint.allowed) {
                delay(30_000)
                continue
            }

            if (pending.isEmpty()) {
                delay(500)
                continue
            }

            val now = System.currentTimeMillis()
            val next = synchronized(lock) {
                val eligible = mutableState.value
                    .filter { it.status == DesktopDownloadStatus.QUEUED && it.availableAtMillis <= now }
                    .sortedWith(compareByDescending<DesktopDownloadItem> { it.priority }.thenBy { it.addedAt })
                    .firstOrNull()
                eligible?.also { task ->
                    updateLocked { items ->
                        items.map { item ->
                            if (item.id == task.id) item.copy(status = DesktopDownloadStatus.DOWNLOADING, error = null)
                            else item
                        }
                    }
                }
            }
            if (next == null) {
                val nextWake = pending.map { it.availableAtMillis }.filter { it > now }.minOrNull()
                delay(if (nextWake == null) 5_000L else (nextWake - now).coerceIn(1_000L, 30_000L))
                continue
            }

            try {
                downloadChapter(next.id)
                val completed = mutableState.value.firstOrNull { it.id == next.id }
                if (completed?.status == DesktopDownloadStatus.COMPLETED) {
                    DesktopDownloadNotifications.completed(
                        "Download complete",
                        completed.mangaTitle + " — " + completed.chapterTitle,
                        policy.notificationsEnabled,
                    )
                }
            } catch (_: DownloadPausedException) {
                // Pause or removal is observed at the next page boundary.
            } catch (error: CancellationException) {
                update(next.id) { item ->
                    if (item.status == DesktopDownloadStatus.DOWNLOADING) {
                        item.copy(status = DesktopDownloadStatus.QUEUED, downloadedPages = 0)
                    } else item
                }
                throw error
            } catch (error: Throwable) {
                val attempts = mutableState.value.firstOrNull { it.id == next.id }?.attemptCount ?: next.attemptCount
                if (error is IOException && attempts < policy.maxRetries) {
                    val attempt = attempts + 1
                    val backoff = (policy.retryBackoffSeconds * (1L shl (attempt - 1).coerceAtMost(10)))
                        .coerceAtMost(1_800L)
                    update(next.id) {
                        it.copy(
                            status = DesktopDownloadStatus.QUEUED,
                            attemptCount = attempt,
                            availableAtMillis = System.currentTimeMillis() + backoff * 1_000L,
                            downloadedPages = 0,
                            error = (error.message ?: "Temporary download error.") +
                                " Retrying in " + backoff + " seconds.",
                        )
                    }
                } else {
                    update(next.id) {
                        it.copy(
                            status = DesktopDownloadStatus.FAILED,
                            attemptCount = attempts + 1,
                            error = error.message?.take(500) ?: "Download failed.",
                        )
                    }
                    DesktopDownloadNotifications.failed(
                        "Download failed",
                        next.mangaTitle + " — " + next.chapterTitle,
                        policy.notificationsEnabled,
                    )
                }
            }
        }
    }

    private suspend fun downloadChapter(taskId: String) {
        val item = mutableState.value.firstOrNull { it.id == taskId } ?: throw DownloadPausedException()
        val source = parserContext.parsers.findSource(item.sourceName) as? ParserMangaSource
            ?: throw IllegalStateException("Source '${item.sourceName}' is no longer available in this parser bundle.")
        val parser = parserContext.newDesktopParserInstance(source)
        val manga = Manga(
            id = item.mangaId,
            title = item.mangaTitle,
            altTitles = emptySet(),
            url = item.mangaUrl,
            publicUrl = item.publicUrl,
            rating = -1f,
            contentRating = null,
            coverUrl = item.coverUrl,
            tags = emptySet(),
            state = null,
            authors = emptySet(),
            source = source,
        )
        val details = parser.getDetails(manga)
        val chapter = details.chapters.orEmpty().firstOrNull { it.id == item.chapterId }
            ?: throw IllegalStateException("Chapter '${item.chapterTitle}' is no longer available from ${item.sourceName}.")
        val pages = parser.getPages(chapter)
        require(pages.isNotEmpty()) { "The chapter contains no readable pages." }
        require(pages.size <= MAX_PAGES_PER_CHAPTER) { "The chapter exceeds the desktop page limit." }
        update(taskId) { it.copy(totalPages = pages.size, downloadedPages = 0) }

        val downloadDirectory = dataDirectory.resolve("downloads").resolve("chapters")
        Files.createDirectories(downloadDirectory)
        val safeBase = "${item.mangaId}-${item.chapterId}-${safeFileName(item.mangaTitle)}"
        val destination = downloadDirectory.resolve("$safeBase.cbz")
        val temporary = Files.createTempFile(downloadDirectory, ".chapter-", ".part")
        var totalBytes = 0L
        try {
            ZipOutputStream(BufferedOutputStream(Files.newOutputStream(temporary, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING))).use { archive ->
                pages.forEachIndexed { index, page ->
                    currentCoroutineContext().ensureActive()
                    if (!isDownloading(taskId)) throw DownloadPausedException()
                    val pageUrl = parser.getPageUrl(page)
                    val request = Request.Builder().url(pageUrl).tag(MangaSource::class.java, source).get().apply {
                        parser.getRequestHeaders().forEach { (name, value) -> header(name, value) }
                    }.build()
                    val response = parserContext.httpClient.newCall(request).execute()
                    val (bytes, responseType) = response.use {
                        if (!it.isSuccessful) throw IOException("Page ${index + 1} returned HTTP ${it.code}.")
                        val contentType = it.header("Content-Type")
                        val body = it.body ?: throw IOException("Page ${index + 1} had an empty response.")
                        require(body.contentLength() <= MAX_PAGE_BYTES || body.contentLength() < 0L) {
                            "Page ${index + 1} exceeds the download size limit."
                        }
                        body.bytes() to contentType
                    }
                    require(bytes.isNotEmpty() && bytes.size <= MAX_PAGE_BYTES) {
                        "Page ${index + 1} is empty or exceeds the download size limit."
                    }
                    totalBytes += bytes.size
                    require(totalBytes <= MAX_CHAPTER_BYTES) { "The chapter exceeds the total download size limit." }
                    val extension = fileExtension(pageUrl, responseType)
                    archive.putNextEntry(ZipEntry("page_${(index + 1).toString().padStart(5, '0')}.$extension"))
                    archive.write(bytes)
                    archive.closeEntry()
                    update(taskId) { it.copy(downloadedPages = index + 1) }
                }
            }
            if (!isDownloading(taskId)) throw DownloadPausedException()
            try {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING)
            }
            val absolutePath = destination.toAbsolutePath().normalize().toString()
            val libraryItem = DesktopLibraryItem(
                id = "local:$absolutePath",
                title = "${item.mangaTitle} - ${item.chapterTitle}",
                sourceName = item.sourceName,
                url = item.mangaUrl,
                publicUrl = item.publicUrl,
                coverUrl = item.coverUrl,
                filePath = absolutePath,
                format = "cbz",
                isFavorite = false,
                pageCount = pages.size,
            )
            libraryStore.save(libraryStore.load().filterNot { it.id == libraryItem.id } + libraryItem)
            update(taskId) {
                it.copy(
                    status = DesktopDownloadStatus.COMPLETED,
                    downloadedPages = pages.size,
                    totalPages = pages.size,
                    outputPath = absolutePath,
                    error = null,
                )
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun isDownloading(taskId: String): Boolean =
        mutableState.value.any { it.id == taskId && it.status == DesktopDownloadStatus.DOWNLOADING }

    private fun update(id: String, transform: (DesktopDownloadItem) -> DesktopDownloadItem) {
        synchronized(lock) { updateLocked { items -> items.map { if (it.id == id) transform(it) else it } } }
    }

    private fun updateLocked(transform: (List<DesktopDownloadItem>) -> List<DesktopDownloadItem>) {
        val updated = transform(mutableState.value)
        mutableState.value = updated
        store.save(updated)
    }

    override fun close() {
        leaseRetry?.cancel()
        scope.cancel()
        worker?.invokeOnCompletion {
            synchronized(lock) {
                processLock?.close()
                processLock = null
            }
        }
    }

    private class DownloadPausedException : Exception()

    private companion object {
        const val MAX_PAGES_PER_CHAPTER = 2_000
        const val MAX_PAGE_BYTES = 64L * 1024L * 1024L
        const val MAX_CHAPTER_BYTES = 1_000L * 1024L * 1024L

        fun defaultDataDirectory(): Path {
            val xdg = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
            val base = xdg?.let { Path.of(it) } ?: Path.of(System.getProperty("user.home"), ".local", "share")
            return base.resolve("futon")
        }

        fun safeFileName(value: String): String = value
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('_', '.', '-')
            .take(80)
            .ifBlank { "chapter" }

        fun fileExtension(url: String, contentType: String?): String {
            val mimeExtension = contentType?.substringBefore(';')?.lowercase(Locale.ROOT)?.let {
                when (it) {
                    "image/jpeg", "image/jpg" -> "jpg"
                    "image/png" -> "png"
                    "image/gif" -> "gif"
                    "image/bmp" -> "bmp"
                    "image/webp" -> "webp"
                    else -> null
                }
            }
            val urlExtension = url.substringBefore('?').substringBefore('#').substringAfterLast('.')
                .lowercase(Locale.ROOT)
                .takeIf { it in setOf("jpg", "jpeg", "png", "gif", "bmp", "webp") }
            return mimeExtension ?: urlExtension ?: "jpg"
        }
    }
}
