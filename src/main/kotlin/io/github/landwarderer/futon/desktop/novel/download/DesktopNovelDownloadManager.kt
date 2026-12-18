package io.github.landwarderer.futon.desktop.novel.download

import io.github.landwarderer.futon.desktop.download.DesktopDownloadPolicyStore
import io.github.landwarderer.futon.desktop.download.MAX_DOWNLOAD_WORKER_SLOTS
import io.github.landwarderer.futon.desktop.download.isDownloadWorkerSlotEnabled
import io.github.landwarderer.futon.desktop.download.DesktopDownloadConstraints
import io.github.landwarderer.futon.desktop.download.DesktopDownloadNotifications
import io.github.landwarderer.futon.desktop.download.DesktopDownloadProcessLock
import io.github.landwarderer.futon.desktop.data.DesktopLibraryItem
import io.github.landwarderer.futon.desktop.data.DesktopLibraryStore
import io.github.landwarderer.futon.desktop.novel.DesktopNovel
import io.github.landwarderer.futon.desktop.novel.DesktopNovelChapter
import io.github.landwarderer.futon.desktop.novel.requireNovelChapterDownloadable
import io.github.landwarderer.futon.desktop.novel.DesktopNovelService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@Serializable
enum class DesktopNovelDownloadStatus(val label: String) {
    QUEUED("Queued"),
    DOWNLOADING("Downloading"),
    PAUSED("Paused"),
    COMPLETED("Downloaded"),
    FAILED("Failed"),
}

@Serializable
data class DesktopNovelDownloadItem(
    val id: String,
    val sourceId: String,
    val sourceName: String,
    val novelId: String,
    val novelTitle: String,
    val novelUrl: String,
    val coverUrl: String?,
    val chapterId: String,
    val chapterTitle: String,
    val chapterUrl: String,
    val chapterIndex: Int,
    val addedAt: Long = System.currentTimeMillis(),
    val status: DesktopNovelDownloadStatus = DesktopNovelDownloadStatus.QUEUED,
    val savedPath: String? = null,
    val error: String? = null,
    val priority: Int = 0,
    val attemptCount: Int = 0,
    val availableAtMillis: Long = 0L,
)

internal class DesktopNovelDownloadQueueStore(
    private val file: Path,
) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    @Synchronized
    fun load(): List<DesktopNovelDownloadItem> {
        if (!Files.isRegularFile(file)) return emptyList()
        val items = try {
            json.decodeFromString<List<DesktopNovelDownloadItem>>(Files.readString(file))
        } catch (error: Exception) {
            throw IOException("The Futon novel download queue is invalid. It was not overwritten.", error)
        }
        return items.map { item ->
            if (item.status == DesktopNovelDownloadStatus.DOWNLOADING) {
                item.copy(status = DesktopNovelDownloadStatus.QUEUED, error = null)
            } else item
        }
    }

    @Synchronized
    fun save(items: List<DesktopNovelDownloadItem>) {
        Files.createDirectories(file.parent)
        restrictPermissions(file.parent, DIRECTORY_PERMISSIONS)
        val temporary = Files.createTempFile(file.parent, ".novel-queue-", ".tmp")
        try {
            Files.writeString(
                temporary,
                json.encodeToString(items),
                Charsets.UTF_8,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING,
            )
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

    private fun restrictPermissions(path: Path, permissions: Set<PosixFilePermission>) {
        runCatching { Files.setPosixFilePermissions(path, permissions) }
    }

    private companion object {
        val DIRECTORY_PERMISSIONS = setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.OWNER_EXECUTE,
        )
        val FILE_PERMISSIONS = setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
        )
    }
}

/** Persistent single-worker novel chapter downloader using the same source service as the reader. */
class DesktopNovelDownloadManager(
    private val service: DesktopNovelService,
    private val libraryStore: DesktopLibraryStore,
    private val dataDirectory: Path = defaultDataDirectory(),
    private val policyStore: DesktopDownloadPolicyStore = DesktopDownloadPolicyStore(dataDirectory),
) : AutoCloseable {
    private val directory = dataDirectory.resolve("downloads").resolve("novels")
    private val store = DesktopNovelDownloadQueueStore(directory.resolve("queue.json"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val workerLockPath = dataDirectory.resolve("downloads").resolve(".novel-worker.lock")
    private val mutableState = MutableStateFlow(store.load())
    private var worker: Job? = null
    private var processLock: DesktopDownloadProcessLock? = null
    private var leaseRetry: Job? = null

    val state: StateFlow<List<DesktopNovelDownloadItem>> = mutableState

    init {
        store.save(mutableState.value)
        startWorker()
    }

    fun enqueue(novel: DesktopNovel, chapter: DesktopNovelChapter) {
        requireNovelChapterDownloadable(chapter)
        val id = novel.sourceId + ":" + digest(novel.id + ":" + chapter.id)
        synchronized(lock) {
            if (mutableState.value.any { it.id == id && it.status != DesktopNovelDownloadStatus.FAILED }) return
            val item = DesktopNovelDownloadItem(
                id = id,
                sourceId = novel.sourceId,
                sourceName = novel.sourceName,
                novelId = novel.id,
                novelTitle = novel.title,
                novelUrl = novel.url,
                coverUrl = novel.coverUrl,
                chapterId = chapter.id,
                chapterTitle = chapter.title,
                chapterUrl = chapter.url,
                chapterIndex = chapter.index,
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
            if (item.status == DesktopNovelDownloadStatus.QUEUED ||
                item.status == DesktopNovelDownloadStatus.DOWNLOADING
            ) item.copy(status = DesktopNovelDownloadStatus.PAUSED, error = null) else item
        }
    }

    fun resume(id: String) {
        update(id) { item ->
            if (item.status == DesktopNovelDownloadStatus.PAUSED) {
                item.copy(status = DesktopNovelDownloadStatus.QUEUED, error = null)
            } else item
        }
        startWorker()
    }

    fun retry(id: String) {
        update(id) { item ->
            if (item.status == DesktopNovelDownloadStatus.FAILED) {
                item.copy(
                    status = DesktopNovelDownloadStatus.QUEUED,
                    savedPath = null,
                    error = null,
                    attemptCount = 0,
                    availableAtMillis = 0L,
                )
            } else item
        }
        startWorker()
    }

    fun remove(id: String) {
        synchronized(lock) { updateLocked { items -> items.filterNot { it.id == id } } }
    }

    fun clearCompleted() {
        synchronized(lock) {
            updateLocked { items -> items.filterNot { it.status == DesktopNovelDownloadStatus.COMPLETED } }
        }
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
            worker = scope.launchWorker().also { job ->
                job.invokeOnCompletion {
                    synchronized(lock) {
                        worker = null
                        processLock?.close()
                        processLock = null
                    }
                    if (mutableState.value.any { it.status == DesktopNovelDownloadStatus.QUEUED }) startWorker()
                }
            }
        }
    }

    private fun CoroutineScope.launchWorker(): Job = launch {
        coroutineScope {
            repeat(MAX_DOWNLOAD_WORKER_SLOTS) { workerIndex ->
                launch { runQueueWorker(workerIndex) }
            }
        }
    }

    private suspend fun runQueueWorker(workerIndex: Int) {
        while (true) {
            currentCoroutineContext().ensureActive()
            val snapshot = mutableState.value
            val pending = snapshot.filter { it.status == DesktopNovelDownloadStatus.QUEUED }
            val hasActiveDownload = snapshot.any { it.status == DesktopNovelDownloadStatus.DOWNLOADING }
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
                    .filter { it.status == DesktopNovelDownloadStatus.QUEUED && it.availableAtMillis <= now }
                    .sortedWith(compareByDescending<DesktopNovelDownloadItem> { it.priority }.thenBy { it.addedAt })
                    .firstOrNull()
                eligible?.also { task ->
                    updateLocked { items ->
                        items.map { item ->
                            if (item.id == task.id) item.copy(status = DesktopNovelDownloadStatus.DOWNLOADING, error = null)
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
                download(next.id)
                val completed = mutableState.value.firstOrNull { it.id == next.id }
                if (completed?.status == DesktopNovelDownloadStatus.COMPLETED) {
                    DesktopDownloadNotifications.completed(
                        "Novel download complete",
                        completed.novelTitle + " — " + completed.chapterTitle,
                        policy.notificationsEnabled,
                    )
                }
            } catch (_: PausedException) {
                // Pause or removal is observed before the EPUB is published.
            } catch (error: CancellationException) {
                update(next.id) { item ->
                    if (item.status == DesktopNovelDownloadStatus.DOWNLOADING) item.copy(status = DesktopNovelDownloadStatus.QUEUED)
                    else item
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
                            status = DesktopNovelDownloadStatus.QUEUED,
                            attemptCount = attempt,
                            availableAtMillis = System.currentTimeMillis() + backoff * 1_000L,
                            error = (error.message ?: "Temporary download error.") +
                                " Retrying in " + backoff + " seconds.",
                        )
                    }
                } else {
                    update(next.id) {
                        it.copy(
                            status = DesktopNovelDownloadStatus.FAILED,
                            attemptCount = attempts + 1,
                            error = error.message?.take(500) ?: "Novel download failed.",
                        )
                    }
                    DesktopDownloadNotifications.failed(
                        "Novel download failed",
                        next.novelTitle + " — " + next.chapterTitle,
                        policy.notificationsEnabled,
                    )
                }
            }
        }
    }

    private suspend fun download(id: String) {
        val task = mutableState.value.firstOrNull { it.id == id } ?: throw PausedException()
        val novel = DesktopNovel(
            id = task.novelId,
            sourceId = task.sourceId,
            sourceName = task.sourceName,
            title = task.novelTitle,
            url = task.novelUrl,
            coverUrl = task.coverUrl,
        )
        val chapter = DesktopNovelChapter(
            id = task.chapterId,
            title = task.chapterTitle,
            url = task.chapterUrl,
            index = task.chapterIndex,
        )
        val content = service.read(chapter, task.sourceId)
        currentCoroutineContext().ensureActive()
        if (!isDownloading(id)) throw PausedException()
        require(content.text.length <= MAX_CHAPTER_TEXT_CHARS) { "Novel chapter exceeds the offline storage limit." }
        Files.createDirectories(directory)
        val output = directory.resolve(digest(task.id) + ".epub")
        val temporary = Files.createTempFile(directory, ".novel-chapter-", ".part")
        try {
            createEpub(
                destination = temporary,
                title = task.novelTitle + " — " + task.chapterTitle,
                text = content.text,
            )
            restrictPermissions(temporary)
            if (!isDownloading(id)) throw PausedException()
            try {
                Files.move(temporary, output, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, output, StandardCopyOption.REPLACE_EXISTING)
            }
            restrictPermissions(output)
            val savedPath = output.toAbsolutePath().normalize().toString()
            val localItem = DesktopLibraryItem(
                id = "novel-offline:" + task.id,
                title = task.novelTitle,
                sourceName = task.sourceName,
                url = task.novelUrl,
                publicUrl = task.novelUrl,
                coverUrl = task.coverUrl,
                filePath = savedPath,
                format = "epub",
                isFavorite = false,
                chapterTitle = task.chapterTitle,
                chapterId = task.chapterIndex.toLong(),
                pageCount = 1,
            )
            libraryStore.save(libraryStore.load().filterNot { it.id == localItem.id } + localItem)
            update(id) {
                it.copy(status = DesktopNovelDownloadStatus.COMPLETED, savedPath = savedPath, error = null)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }


    private fun isDownloading(id: String): Boolean =
        mutableState.value.any { it.id == id && it.status == DesktopNovelDownloadStatus.DOWNLOADING }

    private fun update(id: String, transform: (DesktopNovelDownloadItem) -> DesktopNovelDownloadItem) {
        synchronized(lock) { updateLocked { items -> items.map { if (it.id == id) transform(it) else it } } }
    }

    private fun updateLocked(transform: (List<DesktopNovelDownloadItem>) -> List<DesktopNovelDownloadItem>) {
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

    private class PausedException : Exception()

    private fun restrictPermissions(path: Path) {
        runCatching {
            Files.setPosixFilePermissions(
                path,
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
            )
        }
    }

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    companion object {
    internal fun createEpub(destination: Path, title: String, text: String) {
        require(text.isNotBlank() && text.length <= MAX_CHAPTER_TEXT_CHARS) {
            "Novel chapter is empty or exceeds the offline storage limit."
        }
        val safeTitle = escapeXml(title.take(300))
        val safeText = escapeXml(text)
        val identifier = "urn:uuid:" + UUID.nameUUIDFromBytes((title + text.take(2048)).toByteArray(Charsets.UTF_8))
        ZipOutputStream(Files.newOutputStream(destination, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)).use { archive ->
            val mimeBytes = "application/epub+zip".toByteArray(Charsets.US_ASCII)
            val crc = CRC32().apply { update(mimeBytes) }
            archive.putNextEntry(ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mimeBytes.size.toLong()
                compressedSize = mimeBytes.size.toLong()
                this.crc = crc.value
            })
            archive.write(mimeBytes)
            archive.closeEntry()

            archive.putNextEntry(ZipEntry("META-INF/container.xml"))
            archive.write(
                """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>""".toByteArray(Charsets.UTF_8),
            )
            archive.closeEntry()

            archive.putNextEntry(ZipEntry("OEBPS/content.opf"))
            archive.write(
                """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="pub-id">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:identifier id="pub-id">$identifier</dc:identifier>
    <dc:title>$safeTitle</dc:title>
    <dc:language>en</dc:language>
  </metadata>
  <manifest><item id="chapter" href="chapter.xhtml" media-type="application/xhtml+xml"/></manifest>
  <spine><itemref idref="chapter"/></spine>
</package>""".toByteArray(Charsets.UTF_8),
            )
            archive.closeEntry()

            archive.putNextEntry(ZipEntry("OEBPS/chapter.xhtml"))
            archive.write(
                """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xml:lang="en" lang="en">
<head><title>$safeTitle</title><meta charset="utf-8"/><style>body{margin:5%;line-height:1.65}pre{white-space:pre-wrap;font:inherit}</style></head>
<body><h1>$safeTitle</h1><pre>$safeText</pre></body>
</html>""".toByteArray(Charsets.UTF_8),
            )
            archive.closeEntry()
        }
    }

    private fun escapeXml(value: String): String = buildString(value.length) {
        value.forEach { character ->
            when (character) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(character)
            }
        }
    }

        const val MAX_CHAPTER_TEXT_CHARS = 4_000_000

        private fun defaultDataDirectory(): Path {
            val xdg = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
            val base = if (xdg != null) Path.of(xdg) else Path.of(System.getProperty("user.home"), ".local", "share")
            return base.resolve("futon")
        }
    }
}
