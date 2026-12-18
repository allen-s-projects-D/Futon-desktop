package io.github.landwarderer.futon.desktop.download

import io.github.landwarderer.futon.desktop.data.DesktopLibraryStore
import io.github.landwarderer.futon.desktop.novel.DesktopNovelService
import io.github.landwarderer.futon.desktop.novel.download.DesktopNovelDownloadManager
import io.github.landwarderer.futon.desktop.novel.download.DesktopNovelDownloadStatus
import io.github.landwarderer.futon.desktop.platform.DesktopMangaLoaderContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

object DesktopBackgroundDownloadWorker {
    fun run() = runBlocking {
        val parserContext = DesktopMangaLoaderContext()
        val library = DesktopLibraryStore()
        val dataDirectory = DesktopDownloadPolicyStore.defaultDataDirectory()
        val policyStore = DesktopDownloadPolicyStore(dataDirectory)
        val mangaManager = DesktopDownloadManager(parserContext, library, dataDirectory, policyStore)
        val novelService = DesktopNovelService(parserContext.httpClient, parserContext.sourceSessions)
        val novelManager = DesktopNovelDownloadManager(novelService, library, dataDirectory, policyStore)
        try {
            val deadline = System.currentTimeMillis() + MAX_RUNTIME_MILLIS
            while (System.currentTimeMillis() < deadline) {
                val mangaPending = mangaManager.state.value.any {
                    it.status == DesktopDownloadStatus.QUEUED || it.status == DesktopDownloadStatus.DOWNLOADING
                }
                val novelPending = novelManager.state.value.any {
                    it.status == DesktopNovelDownloadStatus.QUEUED ||
                        it.status == DesktopNovelDownloadStatus.DOWNLOADING
                }
                if (!mangaPending && !novelPending) break
                delay(1_000)
            }
        } finally {
            mangaManager.close()
            novelManager.close()
        }
    }

    private const val MAX_RUNTIME_MILLIS = 5L * 60L * 60L * 1_000L
}
