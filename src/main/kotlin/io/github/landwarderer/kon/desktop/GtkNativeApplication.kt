package io.github.landwarderer.kon.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.gardencompose.adw.adwApplication
import io.github.gardencompose.adw.components.ApplicationWindow
import io.github.gardencompose.adw.components.HeaderBar
import io.github.gardencompose.adw.components.NavigationPage
import io.github.gardencompose.adw.components.NavigationSplitView
import io.github.gardencompose.adw.components.rememberNavigationSplitViewState
import io.github.gardencompose.gtk.components.Button
import io.github.gardencompose.gtk.components.Entry
import io.github.gardencompose.gtk.components.HorizontalBox
import io.github.gardencompose.gtk.components.Label
import io.github.gardencompose.gtk.components.Picture
import io.github.gardencompose.gtk.components.ScrolledWindow
import io.github.gardencompose.gtk.components.Switch
import io.github.gardencompose.gtk.components.VerticalBox
import io.github.gardencompose.modifier.Modifier
import io.github.gardencompose.modifier.expand
import io.github.gardencompose.modifier.margin
import io.github.gardencompose.modifier.eventControllers
import io.github.gardencompose.modifier.sensitive
import io.github.gardencompose.gtk.ImageSource
import io.github.landwarderer.kon.desktop.data.DesktopLibraryCategory
import io.github.landwarderer.kon.desktop.data.DesktopLibraryItem
import io.github.landwarderer.kon.desktop.data.DesktopLibraryStore
import io.github.landwarderer.kon.desktop.download.DesktopDownloadManager
import io.github.landwarderer.kon.desktop.download.DesktopDownloadPolicy
import io.github.landwarderer.kon.desktop.download.DesktopDownloadPolicyStore
import io.github.landwarderer.kon.desktop.download.DesktopDownloadStatus
import io.github.landwarderer.kon.desktop.extensions.DesktopExtensionCandidate
import io.github.landwarderer.kon.desktop.extensions.DesktopExtensionManager
import io.github.landwarderer.kon.desktop.extensions.DesktopExtensionRepositoryEntry
import io.github.landwarderer.kon.desktop.extensions.DesktopExtensionRepositoryManager
import io.github.landwarderer.kon.desktop.media.DesktopImageDecoder
import io.github.landwarderer.kon.desktop.media.DesktopMediaService
import io.github.landwarderer.kon.desktop.novel.DesktopNovel
import io.github.landwarderer.kon.desktop.novel.DesktopNovelChapter
import io.github.landwarderer.kon.desktop.novel.DesktopNovelDetails
import io.github.landwarderer.kon.desktop.novel.DesktopNovelSearchOptions
import io.github.landwarderer.kon.desktop.novel.DesktopNovelFilterOptions
import io.github.landwarderer.kon.desktop.novel.DesktopNovelService
import io.github.landwarderer.kon.desktop.novel.DesktopNovelSortOrder
import io.github.landwarderer.kon.desktop.novel.download.DesktopNovelDownloadManager
import io.github.landwarderer.kon.desktop.novel.download.DesktopNovelDownloadStatus
import io.github.landwarderer.kon.desktop.platform.DesktopMangaLoaderContext
import io.github.landwarderer.kon.desktop.platform.DesktopLaunchRequest
import io.github.landwarderer.kon.desktop.platform.DesktopFileDialogs
import io.github.landwarderer.kon.desktop.source.DesktopSourceChallengeDetector
import io.github.landwarderer.kon.desktop.source.NetscapeCookieImporter
import io.github.landwarderer.kon.desktop.platform.LinuxDesktopDisplayDiagnostics
import io.github.landwarderer.kon.desktop.reader.DesktopReaderSettings
import io.github.landwarderer.kon.desktop.reader.DesktopReaderLayout
import io.github.landwarderer.kon.desktop.reader.DesktopReaderSettingsStore
import io.github.landwarderer.kon.desktop.reader.DesktopNovelReaderSettings
import io.github.landwarderer.kon.desktop.reader.DesktopNovelReaderSettingsStore
import io.github.landwarderer.kon.desktop.reader.DesktopSpeechService
import io.github.landwarderer.kon.desktop.reader.DesktopEInkHardwareController
import io.github.landwarderer.kon.desktop.reader.DesktopReaderImageRenderer
import io.github.landwarderer.kon.desktop.sync.DesktopConflictResolution
import io.github.landwarderer.kon.desktop.sync.DesktopSyncedBookmark
import io.github.landwarderer.kon.desktop.sync.DesktopSyncedManga
import io.github.landwarderer.kon.desktop.sync.DesktopSyncRepository
import io.github.landwarderer.kon.desktop.tracking.DesktopScrobblingManager
import io.github.landwarderer.kon.desktop.tracking.DesktopTrackingManga
import io.github.landwarderer.kon.desktop.tracking.DesktopTrackingService
import io.github.landwarderer.kon.desktop.tracking.DesktopTrackingStatus
import io.github.landwarderer.kon.desktop.tracking.DesktopTrackingUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop as AwtDesktop
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import org.gnome.gdk.ContentFormats
import org.gnome.gdk.DragAction
import org.gnome.gdk.FileList as GdkFileList
import org.gnome.gdk.Texture
import org.gnome.gtk.ContentFit
import org.gnome.gtk.DropTarget
import org.gnome.gtk.GestureClick
import org.gnome.gtk.InputPurpose
import org.gnome.gtk.Justification
import org.gnome.gobject.Value
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.koitharu.kotatsu.parsers.MangaParser
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.model.MangaListFilterCapabilities
import org.koitharu.kotatsu.parsers.model.MangaListFilterOptions
import org.koitharu.kotatsu.parsers.model.MangaTag
import org.koitharu.kotatsu.parsers.model.ContentRating
import org.koitharu.kotatsu.parsers.model.ContentType
import org.koitharu.kotatsu.parsers.model.Demographic
import org.koitharu.kotatsu.parsers.model.MangaState
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.koitharu.kotatsu.parsers.model.SortOrder
import org.koitharu.kotatsu.parsers.config.ConfigKey

private fun nativeReaderDisplayMode(settings: DesktopReaderSettings): String =
    DesktopReaderLayout.displayMode(settings)

private fun escapePangoMarkup(value: String): String = value
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")
    .replace("'", "&apos;")

private const val MAX_DROPPED_BOOKS = 20
private const val MAX_NATIVE_READER_BATCH_PIXELS = 40_000_000L
private const val MAX_NATIVE_READER_BATCH_ENCODED_BYTES = 128L * 1024L * 1024L

private fun createLocalBookDropTarget(onDrop: (List<Path>) -> Boolean): DropTarget {
    val fileListType = requireNotNull(GdkFileList.getType()) {
        "GTK did not register the native file-list type."
    }
    return DropTarget.builder()
        .setActions(DragAction.COPY)
        .setFormats(ContentFormats.forGtype(fileListType))
        .onMotion { _, _ -> setOf(DragAction.COPY) }
        .onDrop { value: Value?, _, _ ->
            val boxed = value?.getBoxed()
            if (boxed == null) {
                false
            } else {
                val files = GdkFileList(boxed).getFiles()
                val paths = files.mapNotNull { file ->
                    file?.getPath()?.toString()?.takeIf(String::isNotBlank)?.let(Path::of)
                }
                onDrop(paths)
            }
        }
        .build()
}

private enum class NativeSection(val title: String, val description: String) {
    HOME("Home", "Your reading workspace"),
    LIBRARY("Library", "Imported books and reading progress"),
    HISTORY("History", "Continue recently read books and manga"),
    BOOKMARKS("Bookmarks", "Manage bookmarks shared through phone sync"),
    DISCOVER("Manga", "Find manga and chapters"),
    NOVELS("Light novels", "Browse and read light novels"),
    NOVEL_READER("Novel reader", "Read a light novel chapter"),
    DOWNLOADS("Downloads", "Offline manga and novel downloads"),
    EXTENSIONS("Extensions", "Manage signed JVM extensions"),
    SOURCE_AUTH("Source authentication", "Configure source cookies and HTTP settings"),
    TRACKING("Tracking", "Connect reading-tracking accounts"),
    SYNC("Phone sync", "Encrypted device synchronization"),
    SETTINGS("Settings", "Reader and desktop preferences"),
    READER("Reader", "Local document reader"),
}

fun runGtkNativeApplication(
    args: Array<String>,
    launchRequest: DesktopLaunchRequest,
) {
    adwApplication("io.github.landwarderer.kon", emptyArray()) {
        val exit = { exitApplication() }
        ApplicationWindow(
            title = "Kon",
            onClose = exit,
            defaultWidth = 1120,
            defaultHeight = 780,
        ) {
            GtkNativeWorkspace(
                args = args,
                launchRequest = launchRequest,
                onExit = exit,
            )
        }
    }
}

@Composable
private fun GtkNativeWorkspace(
    args: Array<String>,
    launchRequest: DesktopLaunchRequest,
    onExit: () -> Unit,
) {
    val libraryStore = remember { DesktopLibraryStore() }
    val parserContext = remember { DesktopMangaLoaderContext() }
    val downloadManager = remember { DesktopDownloadManager(parserContext, libraryStore) }
    val novelService = remember(parserContext) {
        DesktopNovelService(parserContext.httpClient, parserContext.sourceSessions)
    }
    val novelDownloadManager = remember(novelService, libraryStore) {
        DesktopNovelDownloadManager(novelService, libraryStore)
    }
    val extensionManager = remember { DesktopExtensionManager() }
    val extensionRepositoryManager = remember { DesktopExtensionRepositoryManager() }
    val extensionRepositoryState by extensionRepositoryManager.state.collectAsState()
    val syncRepository = remember { DesktopSyncRepository() }
    val downloadPolicyStore = remember { DesktopDownloadPolicyStore() }
    val readerSettingsStore = remember { DesktopReaderSettingsStore() }
    val novelReaderSettingsStore = remember { DesktopNovelReaderSettingsStore() }
    val speechService = remember { DesktopSpeechService() }
    var scrobblingManager by remember { mutableStateOf<DesktopScrobblingManager?>(null) }
    val downloadQueue by downloadManager.state.collectAsState()
    val novelDownloadQueue by novelDownloadManager.state.collectAsState()
    val installedExtensions by extensionManager.state.collectAsState()
    val syncState by syncRepository.state.collectAsState()
    var trackingUsers by remember {
        mutableStateOf<Map<DesktopTrackingService, DesktopTrackingUser?>>(emptyMap())
    }
    var trackingManagerLoading by remember { mutableStateOf(false) }
    var trackingKeyringAvailable by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val splitState = rememberNavigationSplitViewState()

    var section by remember { mutableStateOf(NativeSection.HOME) }
    var libraryItems by remember { mutableStateOf<List<DesktopLibraryItem>>(emptyList()) }
    var libraryCategories by remember { mutableStateOf<List<DesktopLibraryCategory>>(emptyList()) }
    var selectedLibraryCategoryId by remember { mutableStateOf<String?>(null) }
    var libraryPinnedOnly by remember { mutableStateOf(false) }
    var newLibraryCategoryName by remember { mutableStateOf("") }
    var editingLibraryCategoryId by remember { mutableStateOf<String?>(null) }
    var editingLibraryCategoryName by remember { mutableStateOf("") }
    var deletingLibraryCategoryId by remember { mutableStateOf<String?>(null) }
    var libraryBusy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Native GTK4 and Libadwaita interface") }
    var isBusy by remember { mutableStateOf(false) }
    var inspectedExtension by remember { mutableStateOf<DesktopExtensionCandidate?>(null) }
    var signerFingerprintConfirmation by remember { mutableStateOf("") }
    val mangaSources = remember(parserContext) {
        parserContext.parsers.sources.filterNot { it.isBroken }.sortedBy { it.title.lowercase() }
    }

    var sourceAuthNovelTab by remember { mutableStateOf(false) }
    var selectedAuthMangaSourceIndex by remember { mutableStateOf(0) }
    var selectedAuthNovelSourceIndex by remember { mutableStateOf(0) }
    val selectedAuthMangaSource = mangaSources.getOrNull(selectedAuthMangaSourceIndex)
    val selectedAuthNovelSource = novelService.sources.getOrNull(selectedAuthNovelSourceIndex)
    val sourceAuthSessionName = if (sourceAuthNovelTab) {
        selectedAuthNovelSource?.name.orEmpty()
    } else {
        selectedAuthMangaSource?.title.orEmpty()
    }
    var sourceAuthHeaderValues by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var sourceAuthHeaderName by remember { mutableStateOf("") }
    var sourceAuthHeaderValue by remember { mutableStateOf("") }
    var sourceAuthCookieHeader by remember { mutableStateOf("") }
    var sourceAuthDomain by remember { mutableStateOf("") }
    var sourceAuthUserAgent by remember { mutableStateOf("") }
    var sourceAuthPersisted by remember { mutableStateOf(false) }
    var sourceAuthParserConfigKeys by remember { mutableStateOf<List<ConfigKey<*>>>(emptyList()) }
    var sourceAuthConfigValues by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var sourceAuthLoaded by remember { mutableStateOf(false) }
    var sourceAuthBusy by remember { mutableStateOf(false) }
    var sourceAuthMessage by remember { mutableStateOf<String?>(null) }
    var sourceAuthError by remember { mutableStateOf<String?>(null) }
    var selectedMangaSourceIndex by remember { mutableStateOf(0) }
    var mangaSearchQuery by remember { mutableStateOf("") }
    var mangaSearchResults by remember { mutableStateOf<List<Manga>>(emptyList()) }
    var selectedMangaDetails by remember { mutableStateOf<Manga?>(null) }
    var isDiscoverBusy by remember { mutableStateOf(false) }
    var mangaFilterOptions by remember { mutableStateOf<MangaListFilterOptions?>(null) }
    var mangaFilterCapabilities by remember { mutableStateOf<MangaListFilterCapabilities?>(null) }
    var mangaFilterLoading by remember { mutableStateOf(false) }
    var mangaIncludedTags by remember { mutableStateOf<Set<MangaTag>>(emptySet()) }
    var mangaExcludedTags by remember { mutableStateOf<Set<MangaTag>>(emptySet()) }
    var mangaStates by remember { mutableStateOf<Set<MangaState>>(emptySet()) }
    var mangaRatings by remember { mutableStateOf<Set<ContentRating>>(emptySet()) }
    var mangaTypes by remember { mutableStateOf<Set<ContentType>>(emptySet()) }
    var mangaDemographics by remember { mutableStateOf<Set<Demographic>>(emptySet()) }
    var mangaAuthor by remember { mutableStateOf("") }
    var mangaYearFrom by remember { mutableStateOf("") }
    var mangaYearTo by remember { mutableStateOf("") }
    var selectedNovelSourceIndex by remember { mutableStateOf(0) }
    var novelSearchQuery by remember { mutableStateOf("") }
    var novelSearchOptions by remember { mutableStateOf(DesktopNovelSearchOptions()) }
    var novelFilterOptions by remember { mutableStateOf(DesktopNovelFilterOptions()) }
    var novelFilterLoading by remember { mutableStateOf(false) }
    var novelSearchResults by remember { mutableStateOf<List<DesktopNovel>>(emptyList()) }
    var selectedNovelDetails by remember { mutableStateOf<DesktopNovelDetails?>(null) }
    var nativeNovelChapterIndex by remember { mutableStateOf<Int?>(null) }
    var nativeNovelChapterText by remember { mutableStateOf<String?>(null) }
    var isNovelBusy by remember { mutableStateOf(false) }
    var novelError by remember { mutableStateOf<String?>(null) }
    var nativeReaderItem by remember { mutableStateOf<DesktopLibraryItem?>(null) }
    var nativeReaderPageIndex by remember { mutableStateOf(0) }
    var nativeReaderTotalPages by remember { mutableStateOf(0) }
    var nativeReaderImageBytes by remember { mutableStateOf<ByteArray?>(null) }
    var nativeReaderSourceImageBytes by remember { mutableStateOf<ByteArray?>(null) }
    var nativeReaderSourcePageImages by remember { mutableStateOf<List<ByteArray>>(emptyList()) }
    var nativeReaderRenderedPageImages by remember { mutableStateOf<List<ByteArray>>(emptyList()) }
    var nativeReaderVisiblePageCount by remember { mutableStateOf(1) }
    var nativeReaderText by remember { mutableStateOf<String?>(null) }
    var nativeReaderControlsVisible by remember { mutableStateOf(true) }
    var nativeReaderZoomed by remember { mutableStateOf(false) }
    var nativeReaderLoading by remember { mutableStateOf(false) }
    var nativeReaderManga by remember { mutableStateOf<Manga?>(null) }
    var nativeReaderChapter by remember { mutableStateOf<MangaChapter?>(null) }
    var nativeReaderParser by remember { mutableStateOf<MangaParser?>(null) }
    var nativeReaderMangaPages by remember { mutableStateOf<List<MangaPage>>(emptyList()) }
    var nativeReaderPageUrls by remember { mutableStateOf<List<String>>(emptyList()) }

    var syncServerUrl by remember(syncState.serverUrl) { mutableStateOf(syncState.serverUrl) }
    var syncEmail by remember(syncState.email) { mutableStateOf(syncState.email.orEmpty()) }
    var syncMasterPassword by remember { mutableStateOf("") }
    var createSyncAccount by remember { mutableStateOf(false) }
    var syncOperationBusy by remember { mutableStateOf(false) }
    var oldSyncPassword by remember { mutableStateOf("") }
    var newSyncPassword by remember { mutableStateOf("") }
    var confirmSyncPassword by remember { mutableStateOf("") }
    var showSyncPasswordChange by remember { mutableStateOf(false) }
    var syncRecoveryKit by remember { mutableStateOf<Pair<String, String>?>(null) }
    var trackingServiceIndex by remember { mutableStateOf(0) }
    val trackingServices = remember { DesktopTrackingService.entries }
    val trackingService = trackingServices[trackingServiceIndex.coerceIn(trackingServices.indices)]
    val trackableLibraryItems = remember(libraryItems) {
        libraryItems.filter { it.sourceName != null && it.url != null && it.filePath == null }
    }
    var trackingLocalId by remember(trackableLibraryItems) {
        mutableStateOf(trackableLibraryItems.firstOrNull()?.id.orEmpty())
    }
    val trackingLocalItem = trackableLibraryItems.firstOrNull { it.id == trackingLocalId }
        ?: trackableLibraryItems.firstOrNull()
    var trackingClientId by remember(trackingService) { mutableStateOf("") }
    var trackingClientSecret by remember(trackingService) { mutableStateOf("") }
    var trackingRedirectUri by remember(trackingService) {
        mutableStateOf("http://localhost:43817/kon-auth")
    }
    var trackingCallbackUrl by remember(trackingService) { mutableStateOf("") }
    var trackingUsername by remember(trackingService) { mutableStateOf("") }
    var trackingPassword by remember(trackingService) { mutableStateOf("") }
    var trackingAuthorizationUrl by remember(trackingService) { mutableStateOf<String?>(null) }
    var trackingSearchQuery by remember { mutableStateOf("") }
    var trackingSearchResults by remember { mutableStateOf<List<DesktopTrackingManga>>(emptyList()) }
    var trackingStatusIndex by remember(trackingService) { mutableStateOf(0) }
    var trackingScore by remember(trackingService, trackingLocalId) { mutableStateOf("") }
    var trackingComment by remember(trackingService, trackingLocalId) { mutableStateOf("") }
    var trackingBusy by remember { mutableStateOf(false) }
    var trackingMessage by remember { mutableStateOf<String?>(null) }
    var trackingError by remember { mutableStateOf<String?>(null) }
    var downloadPolicy by remember { mutableStateOf(DesktopDownloadPolicy()) }
    var nativeReaderSettings by remember { mutableStateOf(DesktopReaderSettings()) }
    var nativeNovelReaderSettings by remember { mutableStateOf(DesktopNovelReaderSettings()) }
    var novelSettingsBusy by remember { mutableStateOf(false) }
    var speechAvailable by remember { mutableStateOf(false) }
    var speechSpeed by remember { mutableStateOf(DesktopSpeechService.DEFAULT_SPEED) }
    var einkHardwareAvailable by remember { mutableStateOf(false) }
    var repositoryUrl by remember { mutableStateOf("") }
    var displayDiagnostics by remember { mutableStateOf<List<String>>(emptyList()) }
    var settingsLoaded by remember { mutableStateOf(false) }
    var settingsBusy by remember { mutableStateOf(false) }
    var settingsError by remember { mutableStateOf<String?>(null) }
    var offPeakStartText by remember { mutableStateOf("22:00") }
    var offPeakEndText by remember { mutableStateOf("07:00") }

    fun searchLightNovels() {
        val source = novelService.sources.getOrNull(selectedNovelSourceIndex)
        if (source == null) {
            novelError = "No light-novel sources are available."
            return
        }
        if (isNovelBusy) return
        scope.launch {
            isNovelBusy = true
            novelError = null
            selectedNovelDetails = null
            nativeNovelChapterIndex = null
            nativeNovelChapterText = null
            try {
                novelSearchResults = withContext(Dispatchers.IO) {
                    novelService.search(
                        source.id,
                        novelSearchQuery.trim(),
                        options = novelSearchOptions,
                    )
                }
                message = if (novelSearchResults.isEmpty()) {
                    "No light novels matched this search."
                } else {
                    "Found " + novelSearchResults.size + " light novels from " + source.name + "."
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                novelError = failure.message ?: "Light-novel search failed."
            } finally {
                isNovelBusy = false
            }
        }
    }

    fun readLightNovelChapter(index: Int) {
        val details = selectedNovelDetails ?: return
        val chapter = details.chapters.getOrNull(index) ?: return
        if (chapter.isLocked) {
            novelError = "This chapter is marked as locked by the source. Unlock it on the source website first."
            return
        }
        if (isNovelBusy) return
        scope.launch {
            isNovelBusy = true
            novelError = null
            try {
                val content = withContext(Dispatchers.IO) {
                    novelService.read(chapter, details.novel.sourceId)
                }
                withContext(Dispatchers.IO) {
                    libraryStore.trackNovel(details.novel)
                    libraryStore.updateProgress(
                        id = "novel:${details.novel.sourceId}:${details.novel.id}",
                        chapterTitle = chapter.title,
                        pageIndex = 0,
                        pageCount = 1,
                        chapterId = index.toLong(),
                    )
                }
                libraryItems = withContext(Dispatchers.IO) { libraryStore.load() }
                nativeNovelChapterIndex = index
                nativeNovelChapterText = content.text
                section = NativeSection.NOVEL_READER
                message = "Opened " + details.novel.title + " · " + chapter.title + "."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                novelError = failure.message ?: "Unable to read this light-novel chapter."
            } finally {
                isNovelBusy = false
            }
        }
    }

    fun openLightNovelDetails(novel: DesktopNovel, resumeItem: DesktopLibraryItem? = null) {
        if (isNovelBusy) return
        scope.launch {
            isNovelBusy = true
            novelError = null
            var resumeChapterIndex: Int? = null
            var detailsLoaded = false
            try {
                val details = withContext(Dispatchers.IO) { novelService.details(novel) }
                selectedNovelDetails = details
                withContext(Dispatchers.IO) { libraryStore.trackNovel(details.novel) }
                libraryItems = withContext(Dispatchers.IO) { libraryStore.load() }
                if (resumeItem != null) {
                    val savedTitleIndex = resumeItem.chapterTitle
                        ?.takeIf(String::isNotBlank)
                        ?.let { savedTitle ->
                            details.chapters.indexOfFirst {
                                it.title.equals(savedTitle, ignoreCase = true)
                            }.takeIf { it >= 0 }
                        }
                    val savedIndex = if (resumeItem.pageCount > 0) {
                        resumeItem.chapterId.toInt().takeIf { it in details.chapters.indices }
                    } else {
                        null
                    }
                    resumeChapterIndex = savedTitleIndex ?: savedIndex
                }
                detailsLoaded = true
                message = "Loaded " + novel.title + "."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                novelError = failure.message ?: "Unable to load this light novel."
            } finally {
                isNovelBusy = false
            }

            if (resumeItem != null && detailsLoaded) {
                val savedIndex = resumeChapterIndex
                if (savedIndex != null) {
                    readLightNovelChapter(savedIndex)
                } else {
                    novelError = "The saved light-novel chapter is no longer listed by this source."
                }
            }
        }
    }

    fun enqueueLightNovelChapter(index: Int) {
        val details = selectedNovelDetails ?: return
        val chapter = details.chapters.getOrNull(index) ?: return
        if (chapter.isLocked || isNovelBusy) return
        scope.launch {
            isNovelBusy = true
            try {
                withContext(Dispatchers.IO) { novelDownloadManager.enqueue(details.novel, chapter) }
                message = "Added " + chapter.title + " to the novel download queue."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                novelError = failure.message ?: "Unable to queue the novel chapter."
            } finally {
                isNovelBusy = false
            }
        }
    }

    fun runNovelQueueAction(action: () -> Unit, successMessage: String) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
                message = successMessage
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to update the novel download queue."
            }
        }
    }

    fun addCompletedNovelDownloadToLibrary(savedPath: String) {
        scope.launch {
            try {
                val refreshed = withContext(Dispatchers.IO) {
                    val imported = DesktopMediaService.inspect(Path.of(savedPath))
                    libraryStore.save(libraryStore.load().filterNot { it.id == imported.id } + imported)
                    libraryStore.load()
                }
                libraryItems = refreshed
                section = NativeSection.LIBRARY
                message = "Added the downloaded novel EPUB to your library."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to import the downloaded novel."
            }
        }
    }

    suspend fun selectedSourceAuthUrl(): String {
        if (sourceAuthNovelTab) {
            return selectedAuthNovelSource?.baseUrl
                ?: throw IllegalStateException("Choose a light-novel source first.")
        }
        val source = selectedAuthMangaSource
            ?: throw IllegalStateException("Choose a manga source first.")
        val domain = withContext(Dispatchers.IO) {
            parserContext.newDesktopParserInstance(source).domain
        }
        return "https://" + domain
    }

    fun loadSourceAuthentication() {
        val selectedName = sourceAuthSessionName
        val selectedNovelTab = sourceAuthNovelTab
        val selectedSource = selectedAuthMangaSource
        if (selectedName.isBlank()) {
            sourceAuthLoaded = false
            sourceAuthError = "Choose a source first."
            return
        }
        scope.launch {
            sourceAuthBusy = true
            sourceAuthLoaded = false
            sourceAuthError = null
            sourceAuthMessage = null
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val session = parserContext.sourceSessions.load(selectedName)
                    val config = if (selectedNovelTab) emptyMap()
                    else parserContext.sourceConfigStore.snapshot(selectedName)
                    val configKeys = if (selectedNovelTab || selectedSource == null) {
                        emptyList()
                    } else {
                        val parser = parserContext.newDesktopParserInstance(selectedSource)
                        buildList<ConfigKey<*>> { parser.onCreateConfig(this) }
                    }
                    Pair(
                        Triple(session, parserContext.sourceSessions.isPersisted(selectedName), config),
                        configKeys,
                    )
                }
                if (sourceAuthSessionName != selectedName || sourceAuthNovelTab != selectedNovelTab) {
                    return@launch
                }
                sourceAuthHeaderValues = loaded.first.first.headers
                sourceAuthHeaderName = ""
                sourceAuthHeaderValue = ""
                sourceAuthCookieHeader = loaded.first.first.cookieHeader
                sourceAuthPersisted = loaded.first.second
                sourceAuthConfigValues = loaded.first.third
                sourceAuthParserConfigKeys = loaded.second
                sourceAuthDomain = loaded.first.third["domain"].orEmpty()
                sourceAuthUserAgent = loaded.first.third["user_agent"].orEmpty()
                sourceAuthLoaded = true
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                if (sourceAuthSessionName == selectedName && sourceAuthNovelTab == selectedNovelTab) {
                    sourceAuthError = failure.message ?: "Unable to load this source's session."
                }
            } finally {
                sourceAuthBusy = false
            }
        }
    }

    fun saveParserSourceOption(key: String, value: String?) {
        if (!sourceAuthLoaded || sourceAuthBusy || sourceAuthNovelTab || sourceAuthSessionName.isBlank()) return
        val selectedName = sourceAuthSessionName
        scope.launch {
            sourceAuthBusy = true
            sourceAuthError = null
            try {
                val values = withContext(Dispatchers.IO) {
                    parserContext.sourceConfigStore.put(selectedName, key, value)
                    parserContext.sourceConfigStore.snapshot(selectedName)
                }
                if (sourceAuthSessionName == selectedName && !sourceAuthNovelTab) {
                    sourceAuthConfigValues = values
                    sourceAuthMessage = "Parser setting saved. New parser instances will use this value."
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                sourceAuthError = failure.message ?: "Unable to save the parser setting."
            } finally {
                sourceAuthBusy = false
            }
        }
    }

    fun resetParserSourceOptions() {
        if (!sourceAuthLoaded || sourceAuthBusy || sourceAuthNovelTab || sourceAuthSessionName.isBlank()) return
        val selectedName = sourceAuthSessionName
        scope.launch {
            sourceAuthBusy = true
            sourceAuthError = null
            try {
                val values = withContext(Dispatchers.IO) {
                    sourceAuthParserConfigKeys.forEach { key ->
                        parserContext.sourceConfigStore.put(selectedName, key.key, null)
                    }
                    parserContext.sourceConfigStore.snapshot(selectedName)
                }
                if (sourceAuthSessionName == selectedName) {
                    sourceAuthConfigValues = values
                    sourceAuthDomain = ""
                    sourceAuthUserAgent = ""
                    sourceAuthMessage = "Parser settings restored to source defaults."
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                sourceAuthError = failure.message ?: "Unable to reset parser settings."
            } finally {
                sourceAuthBusy = false
            }
        }
    }

    fun saveSourceAuthentication() {
        if (!sourceAuthLoaded || sourceAuthBusy || sourceAuthSessionName.isBlank()) return
        val selectedName = sourceAuthSessionName
        val selectedNovelTab = sourceAuthNovelTab
        val headerText = sourceAuthHeaderValues.entries
            .sortedBy { it.key.lowercase() }
            .joinToString("\n") { it.key + ": " + it.value }
        val cookieHeader = sourceAuthCookieHeader
        val domainOverride = sourceAuthDomain.trim().takeIf { it.isNotEmpty() }
        val userAgentOverride = sourceAuthUserAgent.trim().takeIf { it.isNotEmpty() }
        scope.launch {
            sourceAuthBusy = true
            sourceAuthError = null
            try {
                val saved = withContext(Dispatchers.IO) {
                    if (domainOverride != null && !selectedNovelTab) {
                        require(Regex("[A-Za-z0-9.-]+(?::[0-9]{1,5})?").matches(domainOverride)) {
                            "Enter a valid source host name, optionally followed by a port."
                        }
                    }
                    val result = parserContext.sourceSessions.save(
                        selectedName,
                        headerText,
                        cookieHeader,
                    )
                    if (!selectedNovelTab) {
                        parserContext.sourceConfigStore.put(selectedName, "domain", domainOverride)
                        parserContext.sourceConfigStore.put(selectedName, "user_agent", userAgentOverride)
                    }
                    result
                }
                if (sourceAuthSessionName == selectedName && sourceAuthNovelTab == selectedNovelTab) {
                    sourceAuthPersisted = saved.persistedToKeyring
                    sourceAuthConfigValues = withContext(Dispatchers.IO) {
                        parserContext.sourceConfigStore.snapshot(selectedName)
                    }
                    sourceAuthMessage = saved.message
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                if (sourceAuthSessionName == selectedName && sourceAuthNovelTab == selectedNovelTab) {
                    sourceAuthError = failure.message ?: "Unable to save source authentication."
                }
            } finally {
                sourceAuthBusy = false
            }
        }
    }

    fun importSourceCookies() {
        if (!sourceAuthLoaded || sourceAuthBusy || sourceAuthSessionName.isBlank()) return
        scope.launch {
            sourceAuthBusy = true
            sourceAuthError = null
            sourceAuthMessage = null
            try {
                val imported = withContext(Dispatchers.IO) {
                    val selectedFile = DesktopFileDialogs.openFile(
                        "Import Netscape cookies.txt",
                        "cookies.txt",
                    ) ?: return@withContext null
                    val sourceUrl = selectedSourceAuthUrl().toHttpUrl()
                    val cookies = NetscapeCookieImporter.readCookies(selectedFile, sourceUrl)
                    parserContext.sourceSessions.importBrowserCookies(sourceAuthSessionName, cookies.cookies)
                }
                if (imported != null) {
                    sourceAuthPersisted = imported.persistedToKeyring
                    val refreshed = withContext(Dispatchers.IO) {
                        parserContext.sourceSessions.load(sourceAuthSessionName)
                    }
                    sourceAuthHeaderValues = refreshed.headers
                    sourceAuthCookieHeader = refreshed.cookieHeader
                    sourceAuthMessage = imported.message
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                sourceAuthError = failure.message ?: "Unable to import the selected cookie export."
            } finally {
                sourceAuthBusy = false
            }
        }
    }

    fun openSourceInBrowser() {
        if (sourceAuthSessionName.isBlank() || sourceAuthBusy) return
        scope.launch {
            sourceAuthBusy = true
            sourceAuthError = null
            try {
                val url = withContext(Dispatchers.IO) { selectedSourceAuthUrl() }
                withContext(Dispatchers.IO) {
                    if (!AwtDesktop.isDesktopSupported() ||
                        !AwtDesktop.getDesktop().isSupported(AwtDesktop.Action.BROWSE)
                    ) {
                        throw IllegalStateException("This desktop session does not expose a default browser.")
                    }
                    AwtDesktop.getDesktop().browse(URI(url))
                }
                sourceAuthMessage = "Opened the source. Complete its login or browser challenge, export cookies.txt, then import it here."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                sourceAuthError = failure.message ?: "Unable to open the source in the browser."
            } finally {
                sourceAuthBusy = false
            }
        }
    }

    fun clearSourceAuthentication() {
        if (sourceAuthSessionName.isBlank() || sourceAuthBusy) return
        scope.launch {
            sourceAuthBusy = true
            sourceAuthError = null
            try {
                withContext(Dispatchers.IO) {
                    parserContext.sourceSessions.clear(sourceAuthSessionName)
                }
                sourceAuthHeaderValues = emptyMap()
                sourceAuthHeaderName = ""
                sourceAuthHeaderValue = ""
                sourceAuthCookieHeader = ""
                sourceAuthPersisted = false
                sourceAuthMessage = "Saved cookies and custom headers cleared."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                sourceAuthError = failure.message ?: "Unable to clear source authentication."
            } finally {
                sourceAuthBusy = false
            }
        }
    }

    fun testSourceAuthentication() {
        if (sourceAuthSessionName.isBlank() || sourceAuthBusy) return
        scope.launch {
            sourceAuthBusy = true
            sourceAuthError = null
            sourceAuthMessage = "Testing the selected source…"
            try {
                val result = withContext(Dispatchers.IO) {
                    if (sourceAuthNovelTab) {
                        val source = selectedAuthNovelSource
                            ?: throw IllegalStateException("Choose a light-novel source first.")
                        val novels = novelService.search(source.id, "", page = 1)
                        "Source responded with " + novels.size + " catalogue entries."
                    } else {
                        val source = selectedAuthMangaSource
                            ?: throw IllegalStateException("Choose a manga source first.")
                        val parser = parserContext.newDesktopParserInstance(source)
                        val order = when {
                            SortOrder.UPDATED in parser.availableSortOrders -> SortOrder.UPDATED
                            SortOrder.RELEVANCE in parser.availableSortOrders -> SortOrder.RELEVANCE
                            else -> parser.availableSortOrders.firstOrNull()
                                ?: throw IllegalStateException("This source exposes no supported catalogue order.")
                        }
                        val results = parser.getList(0, order, MangaListFilter())
                        "Source responded with " + results.size + " manga entries."
                    }
                }
                sourceAuthMessage = result
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                sourceAuthError = failure.message ?: "Source authentication test failed."
            } finally {
                sourceAuthBusy = false
            }
        }
    }

    suspend fun refreshNativeLibraryState() {
        val loaded = withContext(Dispatchers.IO) {
            libraryStore.load() to libraryStore.categories()
        }
        libraryItems = loaded.first
        libraryCategories = loaded.second
    }

    fun mutateNativeLibrary(
        successMessage: String,
        mutation: () -> Unit,
        onSuccess: () -> Unit = {},
    ) {
        if (libraryBusy) return
        scope.launch {
            libraryBusy = true
            try {
                withContext(Dispatchers.IO) {
                    mutation()
                    if (syncState.enabled && syncState.signedIn && !syncRepository.state.value.isSyncing) {
                        syncRepository.mergeLocalLibrary(
                            libraryStore.load(),
                            libraryStore.categories(),
                            libraryStore.deletedCategorySyncIds(),
                        )
                    }
                }
                refreshNativeLibraryState()
                onSuccess()
                message = if (syncRepository.state.value.isSyncing) {
                    "$successMessage Changes are saved locally and will be included in the next phone sync."
                } else {
                    successMessage
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to update the library."
            } finally {
                libraryBusy = false
            }
        }
    }

    fun createNativeLibraryCategory() {
        val title = newLibraryCategoryName.trim()
        if (title.isBlank()) return
        mutateNativeLibrary(
            successMessage = "Created library category.",
            mutation = { libraryStore.createCategory(title) },
            onSuccess = { newLibraryCategoryName = "" },
        )
    }

    fun renameNativeLibraryCategory() {
        val syncId = editingLibraryCategoryId ?: return
        val title = editingLibraryCategoryName.trim()
        if (title.isBlank()) return
        mutateNativeLibrary(
            successMessage = "Renamed library category.",
            mutation = { libraryStore.updateCategory(syncId, title) },
            onSuccess = {
                editingLibraryCategoryId = null
                editingLibraryCategoryName = ""
            },
        )
    }

    fun deleteNativeLibraryCategory(syncId: String) {
        if (selectedLibraryCategoryId == syncId) selectedLibraryCategoryId = null
        if (editingLibraryCategoryId == syncId) {
            editingLibraryCategoryId = null
            editingLibraryCategoryName = ""
        }
        mutateNativeLibrary(
            successMessage = "Deleted library category. Other category assignments were preserved.",
            mutation = { libraryStore.deleteCategory(syncId) },
            onSuccess = { deletingLibraryCategoryId = null },
        )
    }

    fun assignNativeLibraryCategory(itemId: String, syncId: String, assigned: Boolean) {
        mutateNativeLibrary(
            successMessage = "Updated library category assignment.",
            mutation = { libraryStore.setCategoryAssignment(itemId, syncId, !assigned) },
        )
    }

    fun toggleNativeLibraryPin(itemId: String, pinned: Boolean) {
        mutateNativeLibrary(
            successMessage = if (pinned) "Pinned library item." else "Unpinned library item.",
            mutation = { libraryStore.setPinned(itemId, pinned) },
        )
    }

    fun removeNativeLibraryFavorite(itemId: String) {
        mutateNativeLibrary(
            successMessage = "Removed favorite. Reading history and local files were retained.",
            mutation = { libraryStore.removeFavorite(itemId) },
        )
    }

    fun saveNativeMangaFavorite(manga: Manga) {
        val id = DesktopLibraryStore.remoteId(manga)
        if (libraryItems.any { it.id == id && it.isFavorite }) {
            message = "This manga is already in your library."
            return
        }
        mutateNativeLibrary(
            successMessage = "Added manga to your library.",
            mutation = { libraryStore.addRemote(manga) },
        )
    }

    fun importSyncedMangaToDesktop(item: DesktopSyncedManga) {
        if (item.isHistory) return
        val id = "remote:${item.sourceName}:${item.id}"
        val now = System.currentTimeMillis()
        mutateNativeLibrary(
            successMessage = "Added phone favorite to this desktop library.",
            mutation = {
                val items = libraryStore.load().toMutableList()
                val index = items.indexOfFirst { it.id == id }
                val previous = items.getOrNull(index)
                val imported = DesktopLibraryItem(
                    id = id,
                    title = item.title,
                    sourceName = item.sourceName,
                    url = item.url,
                    publicUrl = item.publicUrl,
                    coverUrl = item.coverUrl,
                    addedAt = previous?.addedAt ?: now,
                    isFavorite = true,
                    lastReadAt = previous?.lastReadAt ?: 0L,
                    chapterTitle = previous?.chapterTitle,
                    chapterId = previous?.chapterId ?: 0L,
                    pageIndex = previous?.pageIndex ?: 0,
                    pageCount = previous?.pageCount ?: 0,
                    categorySyncIds = item.categorySyncIds,
                    isPinned = item.isPinned || previous?.isPinned == true,
                    updatedAt = now,
                )
                if (index >= 0) items[index] = imported else items += imported
                libraryStore.save(items)
            },
        )
    }

    fun reloadLibrary() {
        scope.launch {
            try {
                refreshNativeLibraryState()
                message = "Library refreshed."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to load the local library."
            }
        }
    }

    fun openLegacyWorkspace(vararg arguments: String) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    startLegacyWorkspace(*arguments)
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to start the full reading workspace."
            }
        }
    }

    fun renderNativeReaderPageImages(
        pages: List<ByteArray>,
        settings: DesktopReaderSettings = nativeReaderSettings,
        zoomed: Boolean = nativeReaderZoomed,
    ): List<ByteArray> {
        return when (nativeReaderDisplayMode(settings)) {
            "DOUBLE_PAGE" -> listOfNotNull(
                DesktopReaderImageRenderer.renderSpread(
                    firstEncoded = pages.getOrNull(0),
                    secondEncoded = pages.getOrNull(1),
                    settings = settings,
                    rightToLeft = settings.rightToLeft,
                    zoomed = zoomed,
                ),
            )
            "WEBTOON" -> pages.mapNotNull { page ->
                DesktopReaderImageRenderer.render(page, settings, zoomed)
            }
            else -> listOfNotNull(DesktopReaderImageRenderer.render(pages.firstOrNull(), settings, zoomed))
        }
    }

    fun nativeReaderPageStep(): Int =
        DesktopReaderLayout.pageStep(nativeReaderSettings)

    suspend fun loadNativeReaderPage(item: DesktopLibraryItem, requestedPage: Int) {
        val settingsForPage = nativeReaderSettings
        val totalPages = item.pageCount.takeIf { it > 0 } ?: withContext(Dispatchers.IO) {
            DesktopMediaService.pageCount(item)
        }
        require(totalPages > 0) { "This document does not contain readable pages." }
        val firstPage = DesktopReaderLayout.normalizePageIndex(
            requestedPage.coerceIn(0, totalPages - 1),
            settingsForPage,
        )
        val pagesToLoad = DesktopReaderLayout.batchSize(settingsForPage)
        val pageIndices = (firstPage until minOf(firstPage + pagesToLoad, totalPages)).toList()
        nativeReaderImageBytes = null
        nativeReaderSourcePageImages = emptyList()
        nativeReaderRenderedPageImages = emptyList()
        nativeReaderText = null
        val results = withContext(Dispatchers.IO) {
            var batchPixels = 0L
            pageIndices.map { pageIndex ->
                val mediaPage = DesktopMediaService.loadPage(item, pageIndex)
                val imageBytes = mediaPage.image?.let { image ->
                    batchPixels += image.width.toLong() * image.height.toLong()
                    require(batchPixels <= MAX_NATIVE_READER_BATCH_PIXELS) {
                        "The selected reader batch exceeds the desktop pixel-memory limit. Choose single-page mode or reduce the page size."
                    }
                    val output = ByteArrayOutputStream()
                    check(ImageIO.write(image, "png", output)) {
                        "Unable to encode the document page for the GTK reader."
                    }
                    output.toByteArray()
                }
                imageBytes to mediaPage.text
            }
        }
        val sourcePages = results.mapNotNull { it.first }
        nativeReaderTotalPages = totalPages
        nativeReaderPageIndex = firstPage
        nativeReaderVisiblePageCount = pageIndices.size
        nativeReaderSourcePageImages = sourcePages
        nativeReaderSourceImageBytes = sourcePages.firstOrNull()
        nativeReaderRenderedPageImages = withContext(Dispatchers.IO) {
            renderNativeReaderPageImages(sourcePages, settingsForPage)
        }
        nativeReaderImageBytes = nativeReaderRenderedPageImages.firstOrNull()
        nativeReaderText = results.firstOrNull()?.second

        libraryItems = withContext(Dispatchers.IO) {
            libraryStore.updateProgress(
                id = item.id,
                chapterTitle = null,
                pageIndex = firstPage,
                pageCount = totalPages,
            )
        }
    }

    suspend fun persistNativeRemoteProgress(manga: Manga, chapter: MangaChapter, pageIndex: Int, pageCount: Int) {
        withContext(Dispatchers.IO) {
            libraryStore.trackRemote(manga)
            libraryStore.updateProgress(
                id = DesktopLibraryStore.remoteId(manga),
                chapterTitle = chapter.title,
                pageIndex = pageIndex,
                pageCount = pageCount,
                chapterId = chapter.id,
            )
            if (syncState.enabled && syncState.signedIn && !syncState.isSyncing) {
                syncRepository.recordReadingProgress(manga, chapter, pageIndex, pageCount)
            }
        }
        libraryItems = withContext(Dispatchers.IO) { libraryStore.load() }
    }

    suspend fun updateNativeRemoteTrackingProgress(manga: Manga, chapter: MangaChapter) {
        val chapterNumber = chapter.number.takeIf { it > 0f }?.toInt()
            ?: Regex("(?:chapter|ch\\.?|episode|ep\\.?)[^0-9]*(\\d+)", RegexOption.IGNORE_CASE)
                .find(chapter.title ?: chapter.name)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: 0
        if (chapterNumber <= 0) return
        val manager = scrobblingManager ?: withContext(Dispatchers.IO) {
            DesktopScrobblingManager()
        }.also { initialized ->
            scrobblingManager = initialized
            trackingKeyringAvailable = withContext(Dispatchers.IO) { initialized.usesKeyring() }
        }
        withContext(Dispatchers.IO) {
            manager.updateProgress(DesktopLibraryStore.remoteId(manga), chapterNumber)
        }
    }

    fun addCurrentRemoteBookmark() {
        val manga = nativeReaderManga
        val chapter = nativeReaderChapter
        val page = nativeReaderMangaPages.getOrNull(nativeReaderPageIndex)
        val imageUrl = nativeReaderPageUrls.getOrNull(nativeReaderPageIndex)
        when {
            !syncState.enabled -> message = "Enable phone sync before saving bookmarks."
            !syncState.signedIn -> message = "Connect phone sync before saving bookmarks."
            syncState.isSyncing -> message = "Wait for the current phone sync to finish before saving a bookmark."
            manga == null || chapter == null || page == null || imageUrl.isNullOrBlank() ->
                message = "The current manga page cannot be bookmarked."
            else -> {
                syncRepository.addBookmark(
                    manga = manga,
                    chapter = chapter,
                    page = page,
                    pageIndex = nativeReaderPageIndex,
                    pageCount = nativeReaderTotalPages,
                    imageUrl = imageUrl,
                )
                message = "Bookmark saved in the encrypted phone-sync vault."
            }
        }
    }

    fun finishNativeRemoteChapter() {
        val manga = nativeReaderManga ?: return
        val chapter = nativeReaderChapter ?: return
        val pageCount = nativeReaderPageUrls.size
        if (nativeReaderLoading || pageCount <= 0) return
        scope.launch {
            nativeReaderLoading = true
            try {
                persistNativeRemoteProgress(manga, chapter, pageCount - 1, pageCount)
                updateNativeRemoteTrackingProgress(manga, chapter)
                message = "Chapter marked as finished."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to mark the chapter as finished."
            } finally {
                nativeReaderLoading = false
            }
        }
    }

    suspend fun loadNativeRemoteReaderPage(pageIndex: Int) {
        val parser = nativeReaderParser ?: throw IllegalStateException("The manga source parser is no longer available.")
        val manga = nativeReaderManga ?: throw IllegalStateException("No remote manga is open.")
        val chapter = nativeReaderChapter ?: throw IllegalStateException("No remote chapter is open.")
        val settingsForPage = nativeReaderSettings
        val pageUrls = nativeReaderPageUrls
        require(pageIndex in pageUrls.indices) { "Remote manga page $pageIndex does not exist." }
        val firstPage = DesktopReaderLayout.normalizePageIndex(pageIndex, settingsForPage)
        val pagesToLoad = DesktopReaderLayout.batchSize(settingsForPage)
        val pageIndices = (firstPage until minOf(firstPage + pagesToLoad, pageUrls.size)).toList()
        val encodedPages = withContext(Dispatchers.IO) {
            var batchEncodedBytes = 0L
            var batchPixels = 0L
            pageIndices.map { index ->
                val request = Request.Builder().url(pageUrls[index]).get()
                request.tag(MangaSource::class.java, parser.source)
                parser.getRequestHeaders().forEach { (name, value) -> request.header(name, value) }
                parserContext.httpClient.newCall(request.build()).execute().use { response ->
                    val body = response.body ?: throw IOException("The source returned an empty response.")
                    if (!response.isSuccessful) {
                        val sample = body.byteStream().use { it.readNBytes(64 * 1024) }
                        val challenge = DesktopSourceChallengeDetector.message(
                            parser.source.name,
                            response.code,
                            String(sample, StandardCharsets.UTF_8),
                        )
                        throw IOException(challenge ?: "HTTP ${response.code} while loading the manga page.")
                    }
                    val bytes = body.byteStream().use {
                        it.readNBytes(DesktopImageDecoder.MAX_ENCODED_BYTES + 1)
                    }
                    require(bytes.size <= DesktopImageDecoder.MAX_ENCODED_BYTES) {
                        "Remote page exceeds the desktop image download limit."
                    }
                    batchEncodedBytes += bytes.size
                    require(batchEncodedBytes <= MAX_NATIVE_READER_BATCH_ENCODED_BYTES) {
                        "The requested reader batch exceeds the desktop download-memory limit. Reduce the batch size or use single-page mode."
                    }
                    DesktopSourceChallengeDetector.message(
                        parser.source.name,
                        response.code,
                        String(bytes.take(64 * 1024).toByteArray(), StandardCharsets.UTF_8),
                    )?.let { throw IOException(it) }
                    val decoded = DesktopImageDecoder.decode(bytes)
                        ?: throw IOException("The source returned an unsupported image format.")
                    batchPixels += decoded.width.toLong() * decoded.height.toLong()
                    require(batchPixels <= MAX_NATIVE_READER_BATCH_PIXELS) {
                        "The requested reader batch exceeds the desktop pixel-memory limit. Reduce the batch size or use single-page mode."
                    }
                    val output = ByteArrayOutputStream()
                    check(ImageIO.write(decoded, "png", output)) {
                        "Unable to convert the manga page for the native GTK reader."
                    }
                    output.toByteArray()
                }
            }
        }
        nativeReaderTotalPages = pageUrls.size
        nativeReaderPageIndex = firstPage
        nativeReaderVisiblePageCount = pageIndices.size
        nativeReaderSourcePageImages = encodedPages
        nativeReaderSourceImageBytes = encodedPages.firstOrNull()
        nativeReaderRenderedPageImages = withContext(Dispatchers.IO) {
            renderNativeReaderPageImages(encodedPages, settingsForPage)
        }
        nativeReaderImageBytes = nativeReaderRenderedPageImages.firstOrNull()
        nativeReaderText = null
        val progressPageIndex = DesktopReaderLayout.progressPageIndex(
            firstPageIndex = firstPage,
            lastPageIndex = pageIndices.last(),
            settings = settingsForPage,
        )
        persistNativeRemoteProgress(manga, chapter, progressPageIndex, pageUrls.size)
        if (DesktopReaderLayout.shouldAutoCompleteChapter(settingsForPage) &&
            pageIndices.last() >= pageUrls.lastIndex
        ) {
            updateNativeRemoteTrackingProgress(manga, chapter)
        }
    }

    fun openRemoteMangaChapter(
        manga: Manga,
        chapter: MangaChapter,
        startPageIndex: Int = 0,
    ) {
        if (isDiscoverBusy) return
        scope.launch {
            isDiscoverBusy = true
            nativeReaderLoading = true
            message = "Loading chapter pages…"
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val source = manga.source as? ParserMangaSource
                        ?: throw IllegalArgumentException("The manga source is not available in the desktop parser bundle.")
                    val parser = parserContext.newDesktopParserInstance(source)
                    val pages = parser.getPages(chapter)
                    val urls = pages.map { page -> parser.getPageUrl(page) }
                    require(urls.isNotEmpty()) { "This chapter has no readable pages." }
                    Triple(parser, pages, urls)
                }
                val firstPage = DesktopReaderLayout.normalizePageIndex(
                    startPageIndex.coerceIn(0, loaded.third.lastIndex),
                    nativeReaderSettings,
                )
                nativeReaderManga = manga
                nativeReaderChapter = chapter
                nativeReaderControlsVisible = true
                nativeReaderParser = loaded.first
                nativeReaderMangaPages = loaded.second
                nativeReaderPageUrls = loaded.third
                nativeReaderItem = null
                nativeReaderImageBytes = null
                nativeReaderSourcePageImages = emptyList()
                nativeReaderRenderedPageImages = emptyList()
                nativeReaderVisiblePageCount = 1
                nativeReaderText = null
                nativeReaderTotalPages = loaded.third.size
                nativeReaderPageIndex = firstPage
                section = NativeSection.READER
                loadNativeRemoteReaderPage(firstPage)
                message = "Opened " + manga.title + " · " + chapter.title + "."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to open the remote manga chapter."
            } finally {
                nativeReaderLoading = false
                isDiscoverBusy = false
            }
        }
    }

    fun openNativeReader(item: DesktopLibraryItem, startPageIndex: Int = 0) {
        nativeReaderItem = item
        nativeReaderManga = null
        nativeReaderChapter = null
        nativeReaderParser = null
        nativeReaderMangaPages = emptyList()
        nativeReaderPageUrls = emptyList()
        nativeReaderPageIndex = startPageIndex.coerceAtLeast(0)
        nativeReaderTotalPages = item.pageCount
        nativeReaderImageBytes = null
        nativeReaderSourceImageBytes = null
        nativeReaderSourcePageImages = emptyList()
        nativeReaderRenderedPageImages = emptyList()
        nativeReaderVisiblePageCount = 1
        nativeReaderText = null
        nativeReaderControlsVisible = true
        section = NativeSection.READER
        scope.launch {
            nativeReaderLoading = true
            try {
                loadNativeReaderPage(item, startPageIndex)
                message = "Opened " + item.title + "."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to open the local document."
            } finally {
                nativeReaderLoading = false
            }
        }
    }

    fun changeNativeReaderPage(pageIndex: Int) {
        if (nativeReaderLoading || pageIndex !in 0 until nativeReaderTotalPages) return
        val normalizedPage = DesktopReaderLayout.normalizePageIndex(pageIndex, nativeReaderSettings)
        if (normalizedPage !in 0 until nativeReaderTotalPages) return
        nativeReaderZoomed = false
        val localItem = nativeReaderItem
        if (localItem == null && nativeReaderChapter == null) return
        scope.launch {
            nativeReaderLoading = true
            try {
                if (localItem != null) {
                    loadNativeReaderPage(localItem, normalizedPage)
                } else {
                    loadNativeRemoteReaderPage(normalizedPage)
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to render this page."
            } finally {
                nativeReaderLoading = false
            }
        }
    }

    fun importDroppedBooks(paths: List<Path>): Boolean {
        val distinctPaths = paths.distinct()
        if (isBusy || distinctPaths.isEmpty() || distinctPaths.size > MAX_DROPPED_BOOKS) {
            message = "Drop between 1 and ${MAX_DROPPED_BOOKS} local CBZ/PDF/EPUB files at a time."
            return false
        }
        scope.launch {
            isBusy = true
            try {
                val imported = withContext(Dispatchers.IO) {
                    val newItems = distinctPaths.map(DesktopMediaService::inspect)
                    val newIds = newItems.mapTo(HashSet<String>()) { it.id }
                    libraryStore.save(libraryStore.load().filterNot { it.id in newIds } + newItems)
                    newItems to libraryStore.load()
                }
                libraryItems = imported.second
                section = NativeSection.LIBRARY
                message = "Imported ${imported.first.size} dropped book(s) into your library."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to import the dropped files."
            } finally {
                isBusy = false
            }
        }
        return true
    }

    fun importLocalBook() {
        if (isBusy) return
        scope.launch {
            isBusy = true
            message = "Choose a CBZ, PDF, or EPUB file…"
            try {
                val selected = withContext(Dispatchers.IO) {
                    DesktopFileDialogs.openFile("Import a local book")
                } ?: return@launch
                message = "Validating ${selected.fileName}…"
                val item = withContext(Dispatchers.IO) { DesktopMediaService.inspect(selected) }
                libraryItems = withContext(Dispatchers.IO) {
                    val current = libraryStore.load()
                    libraryStore.save(current.filterNot { it.id == item.id } + item)
                    libraryStore.load()
                }
                section = NativeSection.LIBRARY
                message = "Imported ${item.title}."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to import the selected document."
            } finally {
                isBusy = false
            }
        }
    }

    DisposableEffect(downloadManager, novelDownloadManager, extensionManager, speechService) {
        onDispose {
            speechService.close()
            downloadManager.close()
            novelDownloadManager.close()
            extensionManager.close()
        }
    }

    fun searchMangaSources() {
        val source = mangaSources.getOrNull(selectedMangaSourceIndex)
        if (source == null) {
            message = "No working manga sources are available."
            return
        }
        if (isDiscoverBusy) return
        scope.launch {
            isDiscoverBusy = true
            message = "Searching " + source.title + "…"
            try {
                val startYear = mangaYearFrom.trim().takeIf(String::isNotEmpty)?.toIntOrNull() ?: 0
                val endYear = mangaYearTo.trim().takeIf(String::isNotEmpty)?.toIntOrNull() ?: 0
                require(startYear == 0 || startYear in 1900..2099) {
                    "The starting year must be between 1900 and 2099."
                }
                require(endYear == 0 || endYear in 1900..2099) {
                    "The ending year must be between 1900 and 2099."
                }
                require(startYear == 0 || endYear == 0 || startYear <= endYear) {
                    "The starting year cannot be later than the ending year."
                }
                val capabilities = mangaFilterCapabilities
                val appliedFilter = MangaListFilter(
                    query = mangaSearchQuery.trim().takeIf { it.isNotEmpty() },
                    tags = mangaIncludedTags,
                    tagsExclude = mangaExcludedTags,
                    states = mangaStates,
                    contentRating = mangaRatings,
                    types = mangaTypes,
                    demographics = mangaDemographics,
                    year = if (capabilities?.isYearSupported == true && capabilities.isYearRangeSupported.not()) startYear else 0,
                    yearFrom = if (capabilities?.isYearRangeSupported == true) startYear else 0,
                    yearTo = if (capabilities?.isYearRangeSupported == true) endYear else 0,
                    author = mangaAuthor.trim().takeIf { capabilities?.isAuthorSearchSupported == true && it.isNotEmpty() },
                )
                mangaSearchResults = withContext(Dispatchers.IO) {
                    val parser = parserContext.newDesktopParserInstance(source)
                    val order = when {
                        SortOrder.RELEVANCE in parser.availableSortOrders -> SortOrder.RELEVANCE
                        SortOrder.UPDATED in parser.availableSortOrders -> SortOrder.UPDATED
                        else -> parser.availableSortOrders.firstOrNull()
                            ?: throw IllegalStateException("This source does not provide a supported list order.")
                    }
                    parser.getList(0, order, appliedFilter)
                }
                message = if (mangaSearchResults.isEmpty()) "No manga matched this search." else {
                    "Found " + mangaSearchResults.size + " results."
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Manga search failed."
            } finally {
                isDiscoverBusy = false
            }
        }
    }

    fun openMangaDetails(manga: Manga, resumeItem: DesktopLibraryItem? = null) {
        if (isDiscoverBusy) return
        scope.launch {
            isDiscoverBusy = true
            message = if (resumeItem == null) "Loading manga details…" else "Restoring reading history…"
            var availableChapters: List<MangaChapter>? = null
            try {
                val details = withContext(Dispatchers.IO) {
                    val source = manga.source as? ParserMangaSource
                        ?: throw IllegalArgumentException("The selected manga source is unavailable.")
                    parserContext.newDesktopParserInstance(source).getDetails(manga)
                }
                selectedMangaDetails = details
                availableChapters = details.chapters.orEmpty()
                message = "Manga details loaded."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to load manga details."
            } finally {
                isDiscoverBusy = false
            }

            if (resumeItem != null && availableChapters != null) {
                val savedChapter = availableChapters.orEmpty().firstOrNull { it.id == resumeItem.chapterId }
                    ?: availableChapters.orEmpty().firstOrNull {
                        !resumeItem.chapterTitle.isNullOrBlank() &&
                            it.title.equals(resumeItem.chapterTitle, ignoreCase = true)
                    }
                if (savedChapter != null) {
                    openRemoteMangaChapter(manga, savedChapter, resumeItem.pageIndex)
                } else {
                    message = "The saved chapter is no longer listed by this source. Select a chapter to continue."
                }
            }
        }
    }

    fun openLibraryItem(item: DesktopLibraryItem) {
        if (!item.filePath.isNullOrBlank()) {
            openNativeReader(item, item.pageIndex)
            return
        }
        if (item.format == "novel" && !item.url.isNullOrBlank()) {
            val sourceIndex = novelService.sources.indexOfFirst { it.name == item.sourceName }
            val source = novelService.sources.getOrNull(sourceIndex)
            if (source == null) {
                message = "The saved light-novel source is no longer available."
                return
            }
            selectedNovelSourceIndex = sourceIndex
            section = NativeSection.NOVELS
            openLightNovelDetails(
                DesktopNovel(
                    id = item.url,
                    sourceId = source.id,
                    sourceName = source.name,
                    title = item.title,
                    url = item.url,
                    coverUrl = item.coverUrl,
                ),
                resumeItem = item,
            )
            return
        }

        val source = mangaSources.firstOrNull { it.name == item.sourceName }
        val mangaId = item.id.substringAfterLast(':').toLongOrNull()
        val mangaUrl = item.url
        if (source != null && mangaId != null && !mangaUrl.isNullOrBlank()) {
            selectedMangaSourceIndex = mangaSources.indexOfFirst { it.name == source.name }.coerceAtLeast(0)
            selectedMangaDetails = null
            section = NativeSection.DISCOVER
            openMangaDetails(
                Manga(
                    id = mangaId,
                    title = item.title,
                    altTitles = emptySet(),
                    url = mangaUrl,
                    publicUrl = item.publicUrl ?: mangaUrl,
                    rating = 0f,
                    contentRating = null,
                    coverUrl = item.coverUrl,
                    tags = emptySet(),
                    state = null,
                    authors = emptySet(),
                    source = source,
                ),
                resumeItem = item,
            )
            return
        }

        openLegacyWorkspace(
            "kon://library?item=" + URLEncoder.encode(item.id, StandardCharsets.UTF_8),
        )
    }


    fun openSyncedBookmark(bookmark: DesktopSyncedBookmark) {
        if (!syncState.enabled || !syncState.signedIn) {
            message = "Connect phone sync before opening synchronized bookmarks."
            return
        }
        val source = mangaSources.firstOrNull { it.name == bookmark.sourceName }
        if (source == null) {
            message = "The source used by this bookmark is no longer available."
            return
        }
        val mangaUrl = bookmark.mangaUrl?.takeIf { it.isNotBlank() }
        if (mangaUrl == null) {
            message = "This older bookmark does not contain a manga URL. Open the manga from Discover instead."
            return
        }
        val publicUrl = bookmark.mangaPublicUrl?.takeIf { it.isNotBlank() } ?: mangaUrl
        val resumeItem = DesktopLibraryItem(
            id = "remote:${source.name}:${bookmark.mangaId}",
            title = bookmark.mangaTitle,
            sourceName = source.name,
            url = mangaUrl,
            publicUrl = publicUrl,
            coverUrl = bookmark.mangaCoverUrl,
            chapterId = bookmark.chapterId,
            pageIndex = bookmark.page.coerceAtLeast(0),
        )
        selectedMangaSourceIndex = mangaSources.indexOfFirst { it.name == source.name }.coerceAtLeast(0)
        selectedMangaDetails = null
        section = NativeSection.DISCOVER
        openMangaDetails(
            Manga(
                id = bookmark.mangaId,
                title = bookmark.mangaTitle,
                altTitles = emptySet(),
                url = mangaUrl,
                publicUrl = publicUrl,
                rating = 0f,
                contentRating = null,
                coverUrl = bookmark.mangaCoverUrl,
                tags = emptySet(),
                state = null,
                authors = emptySet(),
                source = source,
            ),
            resumeItem = resumeItem,
        )
    }

    fun addCompletedDownloadToLibrary(outputPath: String) {
        if (isBusy) return
        scope.launch {
            isBusy = true
            try {
                libraryItems = withContext(Dispatchers.IO) {
                    val imported = DesktopMediaService.inspect(Path.of(outputPath))
                    libraryStore.save(libraryStore.load().filterNot { it.id == imported.id } + imported)
                    libraryStore.load()
                }
                section = NativeSection.LIBRARY
                message = "Added the completed download to your library."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to add the completed download to your library."
            } finally {
                isBusy = false
            }
        }
    }

    fun inspectExtensionJar() {
        if (isBusy) return
        scope.launch {
            isBusy = true
            try {
                val selected = withContext(Dispatchers.IO) {
                    DesktopFileDialogs.openFile("Inspect a signed Kon extension")
                } ?: return@launch
                inspectedExtension = withContext(Dispatchers.IO) { extensionManager.inspect(selected) }
                signerFingerprintConfirmation = ""
                message = "Review the details and verify the publisher fingerprint before installing."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to inspect the selected extension."
            } finally {
                isBusy = false
            }
        }
    }

    fun installInspectedExtension() {
        val candidate = inspectedExtension ?: return
        if (!signerFingerprintConfirmation.trim().equals(candidate.signerSha256, ignoreCase = true)) {
            message = "The fingerprint confirmation does not match the inspected signer."
            return
        }
        if (isBusy) return
        scope.launch {
            isBusy = true
            try {
                withContext(Dispatchers.IO) {
                    extensionManager.install(candidate, signerFingerprintConfirmation.trim())
                }
                inspectedExtension = null
                signerFingerprintConfirmation = ""
                message = "Installed " + candidate.name + "."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to install the extension."
            } finally {
                isBusy = false
            }
        }
    }

    fun uninstallExtension(id: String) {
        if (isBusy) return
        scope.launch {
            isBusy = true
            try {
                withContext(Dispatchers.IO) { extensionManager.uninstall(id) }
                message = "Extension removed."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to remove the extension."
            } finally {
                isBusy = false
            }
        }
    }

    fun setPhoneSyncEnabled(enabled: Boolean) {
        if (syncOperationBusy || syncState.isSyncing) return
        scope.launch {
            syncOperationBusy = true
            try {
                withContext(Dispatchers.IO) { syncRepository.setEnabled(enabled) }
                message = if (enabled) {
                    "Phone sync enabled. Sign in or create an account."
                } else {
                    syncRecoveryKit = null
                    "Phone sync disabled and the current account signed out."
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to update the phone-sync setting."
            } finally {
                syncOperationBusy = false
            }
        }
    }

    fun setPhoneSyncAutoSync(enabled: Boolean) {
        if (syncOperationBusy || syncState.isSyncing) return
        scope.launch {
            syncOperationBusy = true
            try {
                withContext(Dispatchers.IO) { syncRepository.setAutoSyncEnabled(enabled) }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to update automatic phone sync."
            } finally {
                syncOperationBusy = false
            }
        }
    }

    fun signOutPhoneSync() {
        if (syncOperationBusy || syncState.isSyncing) return
        scope.launch {
            syncOperationBusy = true
            try {
                withContext(Dispatchers.IO) { syncRepository.signOut() }
                syncRecoveryKit = null
                message = "Signed out of phone sync."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to sign out of phone sync."
            } finally {
                syncOperationBusy = false
            }
        }
    }

    fun disconnectTrackingProvider() {
        val manager = scrobblingManager ?: return
        if (trackingBusy) return
        scope.launch {
            trackingBusy = true
            try {
                withContext(Dispatchers.IO) { manager.disconnect(trackingService) }
                trackingSearchResults = emptyList()
                trackingMessage = "Disconnected from " + trackingService.label + "."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                trackingError = failure.message ?: "Unable to disconnect the tracking provider."
            } finally {
                trackingBusy = false
            }
        }
    }

    fun unlinkTrackingTitle() {
        val manager = scrobblingManager ?: return
        val item = trackingLocalItem ?: return
        if (trackingBusy) return
        scope.launch {
            trackingBusy = true
            try {
                val removed = withContext(Dispatchers.IO) {
                    manager.unlink(trackingService, item.id)
                }
                trackingMessage = if (removed) {
                    "Removed the local tracking link. The provider list entry was not changed."
                } else {
                    "The local tracking link was already removed."
                }
                trackingSearchResults = emptyList()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                trackingError = failure.message ?: "Unable to unlink this manga."
            } finally {
                trackingBusy = false
            }
        }
    }

    fun connectPhoneSync() {
        if (syncOperationBusy || syncMasterPassword.isEmpty()) return
        val password = syncMasterPassword.toCharArray()
        scope.launch {
            syncOperationBusy = true
            try {
                withContext(Dispatchers.IO) {
                    if (createSyncAccount) {
                        syncRepository.register(syncServerUrl.trim(), syncEmail.trim(), password)
                    } else {
                        syncRepository.signIn(syncServerUrl.trim(), syncEmail.trim(), password)
                    }
                    syncRepository.mergeLocalLibrary(
                        libraryStore.load(),
                        libraryStore.categories(),
                        libraryStore.deletedCategorySyncIds(),
                    )
                }
                syncMasterPassword = ""
                libraryItems = withContext(Dispatchers.IO) { libraryStore.load() }
                message = if (createSyncAccount) {
                    "Phone-sync account created. Run Sync now to initialize the vault."
                } else {
                    "Connected to your encrypted phone vault."
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to connect the phone-sync account."
            } finally {
                password.fill('\u0000')
                syncMasterPassword = ""
                syncOperationBusy = false
            }
        }
    }

    fun runPhoneSync() {
        if (syncOperationBusy || syncState.isSyncing || !syncState.signedIn) return
        scope.launch {
            syncOperationBusy = true
            try {
                withContext(Dispatchers.IO) {
                    val pendingDeletes = libraryStore.deletedCategorySyncIds()
                    syncRepository.syncNow(
                        libraryStore.load(),
                        libraryStore.categories(),
                        pendingDeletes,
                    )
                    libraryStore.clearDeletedCategorySyncIds(pendingDeletes)
                    libraryStore.replaceCategories(syncRepository.syncedCategories())
                }
                refreshNativeLibraryState()
                message = "Phone sync completed."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Phone synchronization failed."
            } finally {
                syncOperationBusy = false
            }
        }
    }

    fun resolvePhoneSyncConflict(resolution: DesktopConflictResolution) {
        if (syncOperationBusy || syncState.isSyncing) return
        scope.launch {
            syncOperationBusy = true
            try {
                withContext(Dispatchers.IO) {
                    syncRepository.resolveConflict(resolution)
                    libraryStore.replaceCategories(syncRepository.syncedCategories())
                }
                refreshNativeLibraryState()
                message = "Phone-sync conflict resolved."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to resolve the phone-sync conflict."
            } finally {
                syncOperationBusy = false
            }
        }
    }

    fun rotatePhoneSyncPassword() {
        if (syncOperationBusy || oldSyncPassword.isEmpty() || newSyncPassword.isEmpty() ||
            newSyncPassword != confirmSyncPassword
        ) return
        val oldPassword = oldSyncPassword.toCharArray()
        val newPassword = newSyncPassword.toCharArray()
        scope.launch {
            syncOperationBusy = true
            try {
                withContext(Dispatchers.IO) {
                    syncRepository.rotateMasterPassword(oldPassword, newPassword)
                }
                message = "Phone-sync master password changed."
                showSyncPasswordChange = false
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to change the phone-sync master password."
            } finally {
                oldPassword.fill('\u0000')
                newPassword.fill('\u0000')
                oldSyncPassword = ""
                newSyncPassword = ""
                confirmSyncPassword = ""
                syncOperationBusy = false
            }
        }
    }

    fun exportPhoneSyncRecoveryKit() {
        if (syncOperationBusy) return
        scope.launch {
            syncOperationBusy = true
            try {
                syncRecoveryKit = withContext(Dispatchers.IO) { syncRepository.generateRecoveryKit() }
                message = "Recovery kit generated. Save the JSON file and store its recovery code separately."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to generate the phone-sync recovery kit."
            } finally {
                syncOperationBusy = false
            }
        }
    }

    fun savePhoneSyncRecoveryFile() {
        val kit = syncRecoveryKit ?: return
        scope.launch {
            try {
                val destination = withContext(Dispatchers.IO) {
                    DesktopFileDialogs.saveFile("Save Kon recovery kit", "kon-recovery-kit.json")
                } ?: return@launch
                withContext(Dispatchers.IO) {
                    Files.writeString(
                        destination,
                        kit.second,
                        StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE,
                        java.nio.file.StandardOpenOption.TRUNCATE_EXISTING,
                        java.nio.file.StandardOpenOption.WRITE,
                    )
                    runCatching {
                        Files.setPosixFilePermissions(
                            destination,
                            setOf(
                                java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                                java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
                            ),
                        )
                    }
                }
                syncRecoveryKit = null
                message = "Recovery JSON saved. Keep the displayed recovery code separately."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to save the recovery JSON file."
            }
        }
    }

    fun searchTrackingProvider() {
        val manager = scrobblingManager ?: return
        if (trackingBusy || trackingSearchQuery.isBlank() || trackingLocalItem == null) return
        scope.launch {
            trackingBusy = true
            trackingError = null
            try {
                trackingSearchResults = withContext(Dispatchers.IO) {
                    manager.search(trackingService, trackingSearchQuery.trim())
                }
                trackingMessage = if (trackingSearchResults.isEmpty()) {
                    "No provider titles matched the search."
                } else {
                    "Found " + trackingSearchResults.size + " provider results."
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                trackingError = failure.message ?: "Tracking-provider search failed."
            } finally {
                trackingBusy = false
            }
        }
    }

    fun startTrackingAuthorization() {
        val manager = scrobblingManager ?: return
        if (trackingBusy || trackingClientId.isBlank() || trackingRedirectUri.isBlank()) return
        trackingBusy = true
        trackingError = null
        try {
            val url = manager.createAuthorizationUrl(
                trackingService,
                trackingClientId.trim(),
                trackingClientSecret,
                trackingRedirectUri.trim(),
            )
            trackingAuthorizationUrl = url
            trackingClientSecret = ""
            trackingMessage = "Copy the authorization URL into a browser, approve Kon, then paste the complete callback URL below."
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        if (AwtDesktop.isDesktopSupported() && AwtDesktop.getDesktop().isSupported(AwtDesktop.Action.BROWSE)) {
                            AwtDesktop.getDesktop().browse(URI(url))
                        }
                    }
                    trackingMessage = "Browser opened when supported. After approval, paste the complete callback URL below."
                } catch (failure: Exception) {
                    trackingMessage = "Authorization URL is ready. Copy it into a browser, then paste the callback URL below."
                } finally {
                    trackingBusy = false
                }
            }
        } catch (failure: Exception) {
            trackingError = failure.message ?: "Unable to start provider authorization."
            trackingBusy = false
        }
    }

    fun completeTrackingAuthorization() {
        val manager = scrobblingManager ?: return
        if (trackingBusy || trackingAuthorizationUrl == null || trackingCallbackUrl.isBlank()) return
        scope.launch {
            trackingBusy = true
            trackingError = null
            try {
                val connected = withContext(Dispatchers.IO) {
                    manager.completeOAuth(trackingService, trackingCallbackUrl.trim())
                }
                trackingCallbackUrl = ""
                trackingAuthorizationUrl = null
                trackingMessage = "Connected as " + connected.name + ". " +
                    manager.connectionMessage(trackingService)
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                trackingError = failure.message ?: "Provider authorization failed."
            } finally {
                trackingBusy = false
            }
        }
    }

    fun connectKitsuAccount() {
        val manager = scrobblingManager ?: return
        if (trackingBusy || trackingUsername.isBlank() || trackingPassword.isEmpty()) return
        val password = trackingPassword.toCharArray()
        scope.launch {
            trackingBusy = true
            trackingError = null
            try {
                val user = withContext(Dispatchers.IO) {
                    manager.connectKitsu(trackingUsername.trim(), password)
                }
                trackingPassword = ""
                trackingMessage = "Connected as " + user.name + ". " +
                    manager.connectionMessage(DesktopTrackingService.KITSU)
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                trackingError = failure.message ?: "Kitsu sign-in failed."
            } finally {
                password.fill('\u0000')
                trackingPassword = ""
                trackingBusy = false
            }
        }
    }

    fun linkTrackingTitle(result: DesktopTrackingManga) {
        val manager = scrobblingManager ?: return
        val item = trackingLocalItem ?: return
        if (trackingBusy) return
        scope.launch {
            trackingBusy = true
            trackingError = null
            try {
                withContext(Dispatchers.IO) {
                    manager.link(trackingService, item.id, result)
                }
                trackingMessage = "Linked " + item.title + " to " + result.title + "."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                trackingError = failure.message ?: "Unable to create the tracking link."
            } finally {
                trackingBusy = false
            }
        }
    }

    fun updateTrackingEntry() {
        val manager = scrobblingManager ?: return
        val item = trackingLocalItem ?: return
        val statuses = manager.supportedStatuses(trackingService)
        val selectedStatus = statuses.getOrNull(trackingStatusIndex) ?: statuses.firstOrNull() ?: return
        val score = trackingScore.toIntOrNull()
        if (trackingScore.isNotBlank() && score?.let { it !in 0..10 } != false) {
            trackingError = "Tracking score must be between 0 and 10."
            return
        }
        if (trackingBusy) return
        scope.launch {
            trackingBusy = true
            trackingError = null
            try {
                withContext(Dispatchers.IO) {
                    manager.updateEntry(
                        trackingService,
                        item.id,
                        selectedStatus,
                        score,
                        trackingComment,
                    )
                }
                trackingMessage = "Updated " +
                    (manager.linkedTitle(trackingService, item.id) ?: item.title) +
                    " on " + trackingService.label + "."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                trackingError = failure.message ?: "Unable to update the tracking entry."
            } finally {
                trackingBusy = false
            }
        }
    }

    LaunchedEffect(syncState.enabled, syncState.signedIn) {
        if (!syncState.enabled || syncState.signedIn) return@LaunchedEffect
        try {
            val restored = withContext(Dispatchers.IO) { syncRepository.restoreRememberedSession() }
            if (restored) {
                withContext(Dispatchers.IO) {
                    syncRepository.mergeLocalLibrary(
                        libraryStore.load(),
                        libraryStore.categories(),
                        libraryStore.deletedCategorySyncIds(),
                    )
                }
                libraryItems = withContext(Dispatchers.IO) { libraryStore.load() }
                message = "Restored the saved phone-sync session."
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            message = failure.message ?: "Unable to restore the saved phone-sync session."
        }
    }

    LaunchedEffect(syncState.signedIn, syncState.autoSyncEnabled) {
        if (!syncState.signedIn || !syncState.autoSyncEnabled) return@LaunchedEffect
        while (true) {
            delay(15L * 60L * 1000L)
            if (syncRepository.state.value.isSyncing) continue
            try {
                withContext(Dispatchers.IO) {
                    val pendingDeletes = libraryStore.deletedCategorySyncIds()
                    syncRepository.syncNow(
                        libraryStore.load(),
                        libraryStore.categories(),
                        pendingDeletes,
                    )
                    libraryStore.clearDeletedCategorySyncIds(pendingDeletes)
                    libraryStore.replaceCategories(syncRepository.syncedCategories())
                }
                refreshNativeLibraryState()
                message = "Automatic phone sync completed."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Automatic phone sync failed."
            }
        }
    }

    fun saveDownloadPolicy(update: (DesktopDownloadPolicy) -> DesktopDownloadPolicy) {
        if (settingsBusy) return
        val updated = try {
            update(downloadPolicy).validated()
        } catch (failure: Exception) {
            settingsError = failure.message ?: "The download policy is invalid."
            return
        }
        scope.launch {
            settingsBusy = true
            try {
                withContext(Dispatchers.IO) { downloadPolicyStore.save(updated) }
                downloadPolicy = updated
                offPeakStartText = updated.offPeakStart
                offPeakEndText = updated.offPeakEnd
                settingsError = null
                message = "Download policy saved."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                settingsError = failure.message ?: "Unable to save the download policy."
            } finally {
                settingsBusy = false
            }
        }
    }

    fun saveNativeReaderSettings(updated: DesktopReaderSettings) {
        if (settingsBusy) return
        scope.launch {
            settingsBusy = true
            try {
                val previousLayout = nativeReaderDisplayMode(nativeReaderSettings)
                withContext(Dispatchers.IO) { readerSettingsStore.save(updated) }
                nativeReaderSettings = updated
                if (previousLayout != nativeReaderDisplayMode(updated)) {
                    nativeReaderLoading = true
                    try {
                        val localItem = nativeReaderItem
                        when {
                            localItem != null -> loadNativeReaderPage(localItem, nativeReaderPageIndex)
                            nativeReaderChapter != null -> loadNativeRemoteReaderPage(nativeReaderPageIndex)
                        }
                    } finally {
                        nativeReaderLoading = false
                    }
                } else if (nativeReaderSourcePageImages.isNotEmpty()) {
                    nativeReaderRenderedPageImages = withContext(Dispatchers.IO) {
                        renderNativeReaderPageImages(nativeReaderSourcePageImages, updated)
                    }
                    nativeReaderImageBytes = nativeReaderRenderedPageImages.firstOrNull()
                }
                settingsError = null
                message = "Reader preferences saved."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                settingsError = failure.message ?: "Unable to save reader preferences."
            } finally {
                settingsBusy = false
            }
        }
    }

    fun saveNovelReaderSettings(updated: DesktopNovelReaderSettings) {
        if (novelSettingsBusy) return
        scope.launch {
            novelSettingsBusy = true
            try {
                withContext(Dispatchers.IO) { novelReaderSettingsStore.save(updated.validated()) }
                nativeNovelReaderSettings = updated
                speechSpeed = updated.speechRateWpm
                settingsError = null
                message = "Light-novel reader preferences saved."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                settingsError = failure.message ?: "Unable to save light-novel reader preferences."
            } finally {
                novelSettingsBusy = false
            }
        }
    }

    fun speakNativeNovelChapter() {
        val chapterText = nativeNovelChapterText ?: return
        scope.launch {
            try {
                withContext(Dispatchers.IO) { speechService.speak(chapterText, speechSpeed) }
                message = "Text-to-speech started."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                novelError = failure.message ?: "Unable to start text-to-speech."
            }
        }
    }

    fun refreshNativeEInkPage() {
        val bytes = nativeReaderSourceImageBytes
        if (bytes == null) {
            settingsError = "Open an image page before requesting a hardware refresh."
            return
        }
        scope.launch {
            settingsBusy = true
            try {
                withContext(Dispatchers.IO) {
                    val image = DesktopImageDecoder.decode(bytes)
                        ?: throw IOException("The current reader page cannot be decoded for E-Ink output.")
                    DesktopEInkHardwareController.refresh(
                        image,
                        waveform = nativeReaderSettings.einkWaveform,
                        flash = nativeReaderSettings.einkFlashEnabled,
                    )
                }
                message = "FBInk completed. Inspect the physical panel for ghosting, refresh artifacts, and readability."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                settingsError = failure.message ?: "The E-Ink hardware refresh failed."
            } finally {
                settingsBusy = false
            }
        }
    }

    fun toggleMangaTag(tag: MangaTag, include: Boolean) {
        if (include) {
            val supportsMultiple = mangaFilterCapabilities?.isMultipleTagsSupported == true
            mangaIncludedTags = if (tag in mangaIncludedTags) {
                mangaIncludedTags - tag
            } else {
                (if (supportsMultiple) mangaIncludedTags else emptySet()) + tag
            }
            mangaExcludedTags = mangaExcludedTags - tag
        } else {
            if (mangaFilterCapabilities?.isTagsExclusionSupported != true) return
            mangaExcludedTags = if (tag in mangaExcludedTags) mangaExcludedTags - tag else mangaExcludedTags + tag
            mangaIncludedTags = mangaIncludedTags - tag
        }
    }

    fun inspectRepositoryEntry(entry: DesktopExtensionRepositoryEntry) {
        if (isBusy) return
        scope.launch {
            isBusy = true
            try {
                inspectedExtension?.let(extensionManager::discard)
                inspectedExtension = withContext(Dispatchers.IO) {
                    extensionRepositoryManager.inspectExtension(entry, extensionManager)
                }
                signerFingerprintConfirmation = ""
                message = "Manifest, archive digest, signer, and extension metadata verified. Confirm the publisher fingerprint out of band before installing."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to inspect the repository extension."
            } finally {
                isBusy = false
            }
        }
    }

    fun addExtensionRepository() {
        try {
            extensionRepositoryManager.addRepository(repositoryUrl)
            repositoryUrl = ""
            message = "Extension repository added. Refresh it to load its catalogue."
        } catch (failure: Exception) {
            message = failure.message ?: "Unable to add the extension repository."
        }
    }

    fun refreshExtensionRepositories() {
        if (extensionRepositoryState.refreshing) return
        scope.launch {
            try {
                extensionRepositoryManager.refreshAll()
                message = "Extension repository refresh completed. Review repository errors above."
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to refresh extension repositories."
            }
        }
    }

    fun refreshDisplayDiagnostics() {
        if (settingsBusy) return
        scope.launch {
            settingsBusy = true
            try {
                displayDiagnostics = LinuxDesktopDisplayDiagnostics.describe()
                settingsError = null
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                settingsError = failure.message ?: "Unable to inspect the desktop display environment."
            } finally {
                settingsBusy = false
            }
        }
    }

    fun loadTrackingManager() {
        if (scrobblingManager != null || trackingManagerLoading) return
        scope.launch {
            trackingManagerLoading = true
            trackingError = null
            try {
                val manager = withContext(Dispatchers.IO) { DesktopScrobblingManager() }
                scrobblingManager = manager
                trackingKeyringAvailable = withContext(Dispatchers.IO) { manager.usesKeyring() }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                trackingError = failure.message ?: "Unable to initialize the tracking providers."
            } finally {
                trackingManagerLoading = false
            }
        }
    }

    LaunchedEffect(section, selectedMangaSourceIndex) {
        if (section == NativeSection.DISCOVER) {
            val source = mangaSources.getOrNull(selectedMangaSourceIndex)
            mangaFilterOptions = null
            mangaFilterCapabilities = null
            mangaIncludedTags = emptySet()
            mangaExcludedTags = emptySet()
            mangaStates = emptySet()
            mangaRatings = emptySet()
            mangaTypes = emptySet()
            mangaDemographics = emptySet()
            mangaAuthor = ""
            mangaYearFrom = ""
            mangaYearTo = ""
            if (source != null) {
                mangaFilterLoading = true
                try {
                    val filterData = withContext(Dispatchers.IO) {
                        val parser = parserContext.newDesktopParserInstance(source)
                        parser.filterCapabilities to parser.getFilterOptions()
                    }
                    mangaFilterCapabilities = filterData.first
                    mangaFilterOptions = filterData.second
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    message = failure.message ?: "This parser does not expose filter metadata."
                } finally {
                    mangaFilterLoading = false
                }
            }
        }
    }

    LaunchedEffect(selectedNovelSourceIndex) {
        novelSearchOptions = DesktopNovelSearchOptions()
        novelFilterOptions = DesktopNovelFilterOptions()
        val source = novelService.sources.getOrNull(selectedNovelSourceIndex)
        if (source != null) {
            novelFilterLoading = true
            try {
                novelFilterOptions = withContext(Dispatchers.IO) { novelService.filterOptions(source.id) }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                novelError = failure.message ?: "Unable to load light-novel filter options."
            } finally {
                novelFilterLoading = false
            }
        }
    }

    LaunchedEffect(section) {
        if (section == NativeSection.TRACKING) loadTrackingManager()
    }

    LaunchedEffect(section, sourceAuthSessionName, sourceAuthNovelTab) {
        if (section == NativeSection.SOURCE_AUTH) loadSourceAuthentication()
    }

    LaunchedEffect(scrobblingManager) {
        val manager = scrobblingManager ?: return@LaunchedEffect
        manager.state.collect { trackingUsers = it }
    }

    LaunchedEffect(Unit) {
        refreshNativeLibraryState()
        speechAvailable = withContext(Dispatchers.IO) { speechService.availableEngine() != null }
        einkHardwareAvailable = withContext(Dispatchers.IO) { DesktopEInkHardwareController.isAvailable() }
        val settings = withContext(Dispatchers.IO) {
            Triple(
                runCatching { downloadPolicyStore.load() },
                runCatching { readerSettingsStore.load() },
                runCatching { novelReaderSettingsStore.load() },
            )
        }
        settings.first.onSuccess {
            downloadPolicy = it
            offPeakStartText = it.offPeakStart
            offPeakEndText = it.offPeakEnd
        }.onFailure {
            settingsError = it.message ?: "Unable to load download policy."
        }
        settings.second.onSuccess { nativeReaderSettings = it }.onFailure {
            settingsError = it.message ?: "Unable to load reader preferences."
        }
        settings.third.onSuccess {
            nativeNovelReaderSettings = it
            speechSpeed = it.speechRateWpm
        }.onFailure {
            settingsError = it.message ?: "Unable to load light-novel reader preferences."
        }

        // GDK's GListModel and monitor objects belong to the GTK main context.
        runCatching { LinuxDesktopDisplayDiagnostics.describe() }
            .onSuccess { displayDiagnostics = it }
            .onFailure {
                settingsError = it.message ?: "Unable to inspect the desktop display environment."
            }
        if (args.contains("--gtk-smoke-test")) {
            displayDiagnostics.forEach { println("GTK_DISPLAY_DIAGNOSTIC: $it") }
        }
        settingsLoaded = true
        println("GTK_NATIVE_UI_READY")
        if (args.contains("--gtk-smoke-test")) {
            delay(if (args.contains("--gtk-url-smoke-test")) 10_000 else 500)
            onExit()
        }
    }

    LaunchedEffect(launchRequest) {
        try {
            when {
                launchRequest.filesToOpen.isNotEmpty() -> {
                    val imported = withContext(Dispatchers.IO) {
                        val newItems = launchRequest.filesToOpen.map { path -> DesktopMediaService.inspect(path) }
                        val newIds = newItems.mapTo(HashSet<String>()) { it.id }
                        libraryStore.save(libraryStore.load().filterNot { it.id in newIds } + newItems)
                        newItems to libraryStore.load()
                    }
                    libraryItems = imported.second
                    imported.first.firstOrNull()?.let(::openNativeReader)
                    if (launchRequest.openFileDialog) importLocalBook()
                    println("GTK_LAUNCH_REQUEST_HANDLED")
                }
                launchRequest.libraryItemId != null -> {
                    val item = withContext(Dispatchers.IO) {
                        libraryStore.load().firstOrNull { it.id == launchRequest.libraryItemId }
                    } ?: throw IllegalArgumentException("The linked Kon library item no longer exists.")
                    if (!item.filePath.isNullOrBlank()) {
                        openNativeReader(item)
                        println("GTK_LAUNCH_REQUEST_HANDLED")
                    } else {
                        val link = "kon://library?item=" +
                            URLEncoder.encode(item.id, StandardCharsets.UTF_8)
                        withContext(Dispatchers.IO) { startLegacyWorkspace(link) }
                        onExit()
                    }
                }
                launchRequest.openFileDialog -> importLocalBook()
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            println("GTK_LAUNCH_REQUEST_FAILED: " + (failure.message ?: failure.javaClass.simpleName))
            message = failure.message ?: "Unable to open the requested Kon content."
        }
    }

    NavigationSplitView(
        state = splitState,
        sidebar = {
            NavigationPage(title = "Kon") {
                VerticalBox(spacing = 8) {
                    Label("Kon", wrap = true)
                    NativeSection.entries.filterNot { it == NativeSection.READER || it == NativeSection.NOVEL_READER }.forEach { item ->
                        Button(
                            label = item.title,
                            onClick = { section = item },
                        )
                    }
                    Label("GTK4 · Libadwaita · Wayland", wrap = true)
                }
            }
        },
        content = {
            NavigationPage(title = section.title) {
                VerticalBox(
                    spacing = 10,
                    modifier = Modifier.expand().eventControllers {
                        listOf(createLocalBookDropTarget(::importDroppedBooks))
                    },
                ) {
                    HeaderBar(
                        title = { Label(section.title, wrap = true) },
                    )
                    ScrolledWindow(modifier = Modifier.expand()) {
                        VerticalBox(spacing = 10) {
                            when (section) {
                        NativeSection.HOME -> {
                            Label("A Linux-native reading workspace", wrap = true)
                            Label(
                                "This window is built from native GTK4 and Libadwaita widgets. " +
                                    "GNOME, KDE Plasma, Xfce and other GTK-capable desktops provide their own " +
                                    "window decorations, scaling and accessibility integration.",
                                wrap = true,
                            )
                            Button("Import a local book", onClick = ::importLocalBook)
                            Label("You can also drop CBZ, PDF or EPUB files anywhere in this window to import them.", wrap = true)
                            Button("Browse manga", onClick = { section = NativeSection.DISCOVER })
                            Button("Browse light novels", onClick = { section = NativeSection.NOVELS })
                            Button("Open settings", onClick = { section = NativeSection.SETTINGS })
                        }
                        NativeSection.LIBRARY -> {
                            Label("Your library", wrap = true)
                            Label(
                                "Local books, desktop favorites, custom categories, pinned items, and connected phone-library entries.",
                                wrap = true,
                            )
                            Button(
                                "Import CBZ / PDF / EPUB",
                                onClick = ::importLocalBook,
                                modifier = Modifier.sensitive(!libraryBusy && !isBusy),
                            )
                            HorizontalBox(spacing = 6) {
                                Button(
                                    "All",
                                    onClick = {
                                        selectedLibraryCategoryId = null
                                        libraryPinnedOnly = false
                                    },
                                )
                                Button(
                                    "Pinned",
                                    onClick = {
                                        selectedLibraryCategoryId = null
                                        libraryPinnedOnly = true
                                    },
                                )
                            }
                            libraryCategories.forEach { category ->
                                VerticalBox(spacing = 3) {
                                    HorizontalBox(spacing = 4) {
                                        Button(
                                            (if (selectedLibraryCategoryId == category.syncId && !libraryPinnedOnly) "✓ " else "") +
                                                category.title,
                                            onClick = {
                                                selectedLibraryCategoryId = category.syncId
                                                libraryPinnedOnly = false
                                            },
                                        )
                                        Button(
                                            "Rename",
                                            onClick = {
                                                editingLibraryCategoryId = category.syncId
                                                editingLibraryCategoryName = category.title
                                            },
                                            modifier = Modifier.sensitive(!libraryBusy),
                                        )
                                        if (deletingLibraryCategoryId == category.syncId) {
                                            Button(
                                                "Confirm delete",
                                                onClick = { deleteNativeLibraryCategory(category.syncId) },
                                                modifier = Modifier.sensitive(!libraryBusy),
                                            )
                                            Label(
                                                "Favorites assigned only to this category will be removed from the library. Other assignments and reading history are retained.",
                                                wrap = true,
                                            )
                                            Button(
                                                "Cancel delete",
                                                onClick = { deletingLibraryCategoryId = null },
                                                modifier = Modifier.sensitive(!libraryBusy),
                                            )
                                        } else {
                                            Button(
                                                "Delete",
                                                onClick = { deletingLibraryCategoryId = category.syncId },
                                                modifier = Modifier.sensitive(!libraryBusy),
                                            )
                                        }
                                    }
                                    if (editingLibraryCategoryId == category.syncId) {
                                        Entry(
                                            text = editingLibraryCategoryName,
                                            onTextChange = {
                                                editingLibraryCategoryName = it.take(DesktopLibraryStore.MAX_CATEGORY_TITLE_CHARS)
                                            },
                                            placeholderText = "Category name",
                                        )
                                        HorizontalBox(spacing = 4) {
                                            Button(
                                                "Save name",
                                                onClick = ::renameNativeLibraryCategory,
                                                modifier = Modifier.sensitive(!libraryBusy && editingLibraryCategoryName.isNotBlank()),
                                            )
                                            Button(
                                                "Cancel",
                                                onClick = {
                                                    editingLibraryCategoryId = null
                                                    editingLibraryCategoryName = ""
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                            HorizontalBox(spacing = 4) {
                                Entry(
                                    text = newLibraryCategoryName,
                                    onTextChange = {
                                        newLibraryCategoryName = it.take(DesktopLibraryStore.MAX_CATEGORY_TITLE_CHARS)
                                    },
                                    placeholderText = "New category",
                                )
                                Button(
                                    "Create",
                                    onClick = ::createNativeLibraryCategory,
                                    modifier = Modifier.sensitive(!libraryBusy && newLibraryCategoryName.isNotBlank()),
                                )
                            }

                            val visibleLibraryItems = libraryItems
                                .filter { item ->
                                    !item.filePath.isNullOrBlank() || item.isFavorite || item.lastReadAt > 0L
                                }
                                .filter { item ->
                                    selectedLibraryCategoryId == null || selectedLibraryCategoryId in item.categorySyncIds
                                }
                                .filter { item -> !libraryPinnedOnly || item.isPinned }
                                .sortedWith(
                                    compareByDescending<DesktopLibraryItem> { it.isPinned }
                                        .thenByDescending { it.lastReadAt },
                                )
                            val localItemIds = libraryItems.mapTo(HashSet()) { it.id }
                            val phoneLibraryItems = if (syncState.enabled && syncState.signedIn) {
                                syncRepository.syncedManga()
                                    .filter { "remote:${it.sourceName}:${it.id}" !in localItemIds }
                                    .filter { selectedLibraryCategoryId == null || selectedLibraryCategoryId in it.categorySyncIds }
                                    .filter { !libraryPinnedOnly || it.isPinned }
                                    .sortedWith(
                                        compareByDescending<DesktopSyncedManga> { it.isPinned }
                                            .thenBy { it.title.lowercase() },
                                    )
                            } else emptyList()

                            if (visibleLibraryItems.isEmpty() && phoneLibraryItems.isEmpty()) {
                                Label(
                                    if (!syncState.enabled || !syncState.signedIn) {
                                        "No library items match this view. Import a local document or add a manga from Discover."
                                    } else {
                                        "No library items match this view. Import a local document or add a manga favorite."
                                    },
                                    wrap = true,
                                )
                            } else {
                                ScrolledWindow(modifier = Modifier.expand()) {
                                    VerticalBox(spacing = 8) {
                                        visibleLibraryItems.forEach { item ->
                                            VerticalBox(spacing = 4) {
                                                Label(item.title, wrap = true)
                                                Label(
                                                    (item.sourceName ?: item.format?.uppercase().orEmpty()) +
                                                        if (item.filePath != null) " · " + (item.format ?: "local").uppercase() else "",
                                                    wrap = true,
                                                )
                                                if (item.lastReadAt > 0L) {
                                                    Label(
                                                        "Last read · " + (item.pageIndex + 1) +
                                                            (item.pageCount.takeIf { it > 0 }?.let { " / $it" } ?: "") +
                                                            (item.chapterTitle?.let { " · " + it } ?: ""),
                                                        wrap = true,
                                                    )
                                                }
                                                Button(
                                                    "Open",
                                                    onClick = { openLibraryItem(item) },
                                                    modifier = Modifier.sensitive(!libraryBusy),
                                                )
                                                HorizontalBox(spacing = 4) {
                                                    Button(
                                                        if (item.isPinned) "Unpin" else "Pin",
                                                        onClick = { toggleNativeLibraryPin(item.id, !item.isPinned) },
                                                        modifier = Modifier.sensitive(!libraryBusy),
                                                    )
                                                    if (item.isFavorite) {
                                                        Button(
                                                            "Remove favorite",
                                                            onClick = { removeNativeLibraryFavorite(item.id) },
                                                            modifier = Modifier.sensitive(!libraryBusy),
                                                        )
                                                    }
                                                }
                                                if (libraryCategories.isNotEmpty()) {
                                                    Label("Categories", wrap = true)
                                                    libraryCategories.forEach { category ->
                                                        val assigned = category.syncId in item.categorySyncIds
                                                        Button(
                                                            (if (assigned) "✓ " else "+ ") + category.title,
                                                            onClick = { assignNativeLibraryCategory(item.id, category.syncId, assigned) },
                                                            modifier = Modifier.sensitive(!libraryBusy),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        if (phoneLibraryItems.isNotEmpty()) {
                                            Label("From phone sync", wrap = true)
                                            phoneLibraryItems.forEach { item ->
                                                VerticalBox(spacing = 3) {
                                                    Label(item.title, wrap = true)
                                                    Label(
                                                        item.sourceName + if (item.isHistory) " · Phone history" else " · Phone favorite",
                                                        wrap = true,
                                                    )
                                                    if (item.categorySyncIds.isNotEmpty()) {
                                                        Label(
                                                            libraryCategories.filter { it.syncId in item.categorySyncIds }
                                                                .joinToString { it.title },
                                                            wrap = true,
                                                        )
                                                    }
                                                    if (item.isPinned) Label("Pinned on phone", wrap = true)
                                                    Button(
                                                        "Open",
                                                        onClick = {
                                                            val source = mangaSources.firstOrNull { it.name == item.sourceName }
                                                            if (source == null || item.url.isBlank() || item.publicUrl.isBlank()) {
                                                                message = "The phone record cannot be opened because its source or URL is missing."
                                                            } else {
                                                                openMangaDetails(
                                                                    Manga(
                                                                        id = item.id,
                                                                        title = item.title,
                                                                        altTitles = emptySet(),
                                                                        url = item.url,
                                                                        publicUrl = item.publicUrl,
                                                                        rating = 0f,
                                                                        contentRating = null,
                                                                        coverUrl = item.coverUrl,
                                                                        tags = emptySet(),
                                                                        state = null,
                                                                        authors = emptySet(),
                                                                        source = source,
                                                                    ),
                                                                )
                                                            }
                                                        },
                                                        modifier = Modifier.sensitive(!isDiscoverBusy),
                                                    )
                                                    if (!item.isHistory) {
                                                        Button(
                                                            "Add to desktop library",
                                                            onClick = { importSyncedMangaToDesktop(item) },
                                                            modifier = Modifier.sensitive(!libraryBusy),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            Button("Refresh library", onClick = ::reloadLibrary, modifier = Modifier.sensitive(!libraryBusy))
                        }
                        NativeSection.HISTORY -> {
                            Label("Reading history", wrap = true)
                            val history = libraryItems
                                .filter { it.lastReadAt > 0L }
                                .sortedByDescending { it.lastReadAt }
                            if (history.isEmpty()) {
                                Label("Books and manga you read on this desktop will appear here.", wrap = true)
                            } else {
                                history.forEach { item ->
                                    VerticalBox(spacing = 4) {
                                        Label(item.title, wrap = true)
                                        Label(
                                            (item.sourceName ?: item.format?.uppercase().orEmpty()) +
                                                " · Last read " + java.time.Instant.ofEpochMilli(item.lastReadAt),
                                            wrap = true,
                                        )
                                        if (!item.chapterTitle.isNullOrBlank()) {
                                            Label(
                                                item.chapterTitle + " · page " + (item.pageIndex + 1) +
                                                    (item.pageCount.takeIf { it > 0 }?.let { " / $it" } ?: ""),
                                                wrap = true,
                                            )
                                        }
                                        Button("Continue reading", onClick = { openLibraryItem(item) })
                                    }
                                }
                            }
                        }
                        NativeSection.BOOKMARKS -> {
                            Label("Bookmarks shared through phone sync", wrap = true)
                            Label(
                                "Bookmarks are stored in the encrypted phone-sync vault and become available on connected devices after synchronization.",
                                wrap = true,
                            )
                            if (!syncState.enabled || !syncState.signedIn) {
                                Label("Enable phone sync and connect an account to view or manage bookmarks.", wrap = true)
                                Button("Open phone sync", onClick = { section = NativeSection.SYNC })
                            } else {
                                val bookmarks = syncRepository.syncedBookmarks().sortedByDescending { it.createdAt }
                                if (bookmarks.isEmpty()) {
                                    Label("No synchronized bookmarks. Use Bookmark page while reading a remote manga chapter.", wrap = true)
                                } else {
                                    bookmarks.forEach { bookmark ->
                                        VerticalBox(spacing = 4) {
                                            Label(bookmark.mangaTitle, wrap = true)
                                            Label(bookmark.sourceName, wrap = true)
                                            Label(
                                                "Chapter " + bookmark.chapterId +
                                                    " · page " + (bookmark.page + 1) +
                                                    " · " + (bookmark.percent * 100).toInt() + "%",
                                                wrap = true,
                                            )
                                            Button(
                                                "Open bookmark",
                                                onClick = { openSyncedBookmark(bookmark) },
                                                modifier = Modifier.sensitive(
                                                    !isDiscoverBusy && !bookmark.mangaUrl.isNullOrBlank(),
                                                ),
                                            )
                                            Button(
                                                "Remove bookmark",
                                                onClick = {
                                                    syncRepository.removeBookmark(bookmark.mangaId, bookmark.pageId)
                                                    message = "Bookmark removal queued for the next sync."
                                                },
                                                modifier = Modifier.sensitive(!syncState.isSyncing),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        NativeSection.DISCOVER -> {
                            Label("Search manga sources", wrap = true)
                            if (selectedMangaDetails == null) {
                                val currentSource = mangaSources.getOrNull(selectedMangaSourceIndex)
                                Button(
                                    "Source: " + (currentSource?.title ?: "No source") + " · Change source",
                                    onClick = {
                                        if (mangaSources.isNotEmpty()) {
                                            selectedMangaSourceIndex = (selectedMangaSourceIndex + 1) % mangaSources.size
                                            mangaSearchResults = emptyList()
                                            selectedMangaDetails = null
                                        }
                                    },
                                )
                                Entry(
                                    text = mangaSearchQuery,
                                    onTextChange = { mangaSearchQuery = it },
                                    placeholderText = "Search manga by title",
                                    inputPurpose = InputPurpose.FREE_FORM,
                                    onActivate = ::searchMangaSources,
                                )
                                Button(
                                    "Search",
                                    onClick = ::searchMangaSources,
                                    modifier = Modifier.sensitive(!isDiscoverBusy),
                                )
                                Label(
                                    if (mangaFilterLoading) "Loading this parser's supported filter options…"
                                    else "Advanced filters · Only options advertised by the selected parser are enabled.",
                                    wrap = true,
                                )
                                val parserCapabilities = mangaFilterCapabilities
                                val parserFilters = mangaFilterOptions
                                if (parserCapabilities != null && parserFilters != null) {
                                    if (parserFilters.availableTags.isNotEmpty()) {
                                        Label("Genres", wrap = true)
                                        ScrolledWindow(modifier = Modifier.expand(), maxContentHeight = 190) {
                                            VerticalBox(spacing = 4) {
                                                parserFilters.availableTags.sortedBy { it.title.lowercase() }.forEach { tag ->
                                                    VerticalBox(spacing = 2) {
                                                        Label(tag.title, wrap = true)
                                                        Button(
                                                            (if (tag in mangaIncludedTags) "Included · " else "Include · ") + tag.title,
                                                            onClick = { toggleMangaTag(tag, true) },
                                                            modifier = Modifier.sensitive(
                                                                parserCapabilities.isMultipleTagsSupported ||
                                                                    mangaIncludedTags.isEmpty() || tag in mangaIncludedTags,
                                                            ),
                                                        )
                                                        if (parserCapabilities.isTagsExclusionSupported) {
                                                            Button(
                                                                (if (tag in mangaExcludedTags) "Excluded · " else "Exclude · ") + tag.title,
                                                                onClick = { toggleMangaTag(tag, false) },
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    if (parserFilters.availableStates.isNotEmpty()) {
                                        Label("Publication state", wrap = true)
                                        parserFilters.availableStates.sortedBy { it.name }.forEach { option ->
                                            Button(
                                                (if (option in mangaStates) "✓ " else "") + option.name.lowercase().replaceFirstChar { it.uppercase() },
                                                onClick = { mangaStates = if (option in mangaStates) mangaStates - option else mangaStates + option },
                                            )
                                        }
                                    }
                                    if (parserFilters.availableContentRating.isNotEmpty()) {
                                        Label("Content rating", wrap = true)
                                        parserFilters.availableContentRating.sortedBy { it.name }.forEach { option ->
                                            Button(
                                                (if (option in mangaRatings) "✓ " else "") + option.name.lowercase().replaceFirstChar { it.uppercase() },
                                                onClick = { mangaRatings = if (option in mangaRatings) mangaRatings - option else mangaRatings + option },
                                            )
                                        }
                                    }
                                    if (parserFilters.availableContentTypes.isNotEmpty()) {
                                        Label("Content type", wrap = true)
                                        parserFilters.availableContentTypes.sortedBy { it.name }.forEach { option ->
                                            Button(
                                                (if (option in mangaTypes) "✓ " else "") + option.name.lowercase().replaceFirstChar { it.uppercase() },
                                                onClick = { mangaTypes = if (option in mangaTypes) mangaTypes - option else mangaTypes + option },
                                            )
                                        }
                                    }
                                    if (parserFilters.availableDemographics.isNotEmpty()) {
                                        Label("Demographic", wrap = true)
                                        parserFilters.availableDemographics.sortedBy { it.name }.forEach { option ->
                                            Button(
                                                (if (option in mangaDemographics) "✓ " else "") + option.name.lowercase().replaceFirstChar { it.uppercase() },
                                                onClick = { mangaDemographics = if (option in mangaDemographics) mangaDemographics - option else mangaDemographics + option },
                                            )
                                        }
                                    }
                                    if (parserCapabilities.isYearRangeSupported) {
                                        Entry(
                                            text = mangaYearFrom,
                                            onTextChange = { mangaYearFrom = it.filter(Char::isDigit).take(4) },
                                            placeholderText = "Year from (1900–2099)",
                                            maxLength = 4,
                                        )
                                        Entry(
                                            text = mangaYearTo,
                                            onTextChange = { mangaYearTo = it.filter(Char::isDigit).take(4) },
                                            placeholderText = "Year to (1900–2099)",
                                            maxLength = 4,
                                        )
                                    } else if (parserCapabilities.isYearSupported) {
                                        Entry(
                                            text = mangaYearFrom,
                                            onTextChange = { mangaYearFrom = it.filter(Char::isDigit).take(4) },
                                            placeholderText = "Year (1900–2099)",
                                            maxLength = 4,
                                        )
                                    }
                                    if (parserCapabilities.isAuthorSearchSupported) {
                                        Entry(
                                            text = mangaAuthor,
                                            onTextChange = { mangaAuthor = it.take(160) },
                                            placeholderText = "Author name",
                                        )
                                    }
                                    Button(
                                        "Clear manga filters",
                                        onClick = {
                                            mangaIncludedTags = emptySet()
                                            mangaExcludedTags = emptySet()
                                            mangaStates = emptySet()
                                            mangaRatings = emptySet()
                                            mangaTypes = emptySet()
                                            mangaDemographics = emptySet()
                                            mangaAuthor = ""
                                            mangaYearFrom = ""
                                            mangaYearTo = ""
                                        },
                                    )
                                } else {
                                    Label("This parser has not supplied filter metadata. Title search remains available.", wrap = true)
                                }
                                if (mangaSearchResults.isEmpty()) {
                                    Label("Enter a title or search the selected source catalogue.", wrap = true)
                                } else {
                                    ScrolledWindow(modifier = Modifier.expand()) {
                                        VerticalBox(spacing = 8) {
                                            mangaSearchResults.forEach { manga ->
                                                VerticalBox(spacing = 4) {
                                                    Label(manga.title, wrap = true)
                                                    Button(
                                                        "View details",
                                                        onClick = { openMangaDetails(manga) },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                val details = checkNotNull(selectedMangaDetails)
                                Button(
                                    "Back to search results",
                                    onClick = { selectedMangaDetails = null },
                                )
                                Label(details.title, wrap = true)
                                Label(
                                    details.source.name + " · " + details.chapters.orEmpty().size + " chapters",
                                    wrap = true,
                                )
                                Label(
                                    details.chapters.orEmpty().size.toString() + " chapters",
                                    wrap = true,
                                )
                                val localFavorite = libraryItems.any {
                                    it.id == DesktopLibraryStore.remoteId(details) && it.isFavorite
                                }
                                Button(
                                    if (localFavorite) "Saved in library" else "Add to library",
                                    onClick = { saveNativeMangaFavorite(details) },
                                    modifier = Modifier.sensitive(!localFavorite && !libraryBusy),
                                )
                                Button(
                                    "Read latest chapter",
                                    onClick = {
                                        details.chapters.orEmpty().lastOrNull()?.let { chapter ->
                                            openRemoteMangaChapter(details, chapter)
                                        }
                                    },
                                    modifier = Modifier.sensitive(!isDiscoverBusy && !details.chapters.isNullOrEmpty()),
                                )
                                ScrolledWindow(modifier = Modifier.expand()) {
                                    VerticalBox(spacing = 8) {
                                        details.chapters.orEmpty().forEach { chapter ->
                                            VerticalBox(spacing = 4) {
                                                Label(chapter.title ?: chapter.name, wrap = true)
                                                Button(
                                                    "Read chapter",
                                                    onClick = { openRemoteMangaChapter(details, chapter) },
                                                    modifier = Modifier.sensitive(!isDiscoverBusy),
                                                )
                                                Button(
                                                    "Add to downloads",
                                                    onClick = {
                                                        downloadManager.enqueue(details, chapter)
                                                        section = NativeSection.DOWNLOADS
                                                        message = "Chapter added to the download queue."
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        NativeSection.READER -> {
                            val item = nativeReaderItem
                            val remoteManga = nativeReaderManga
                            val remoteChapter = nativeReaderChapter
                            if (item == null && remoteManga == null) {
                                Label("No document or manga chapter is open.", wrap = true)
                                Button("Return to library", onClick = { section = NativeSection.LIBRARY })
                            } else {
                                Label(
                                    item?.title ?: (remoteManga?.title.orEmpty() + " · " + remoteChapter?.title.orEmpty()),
                                    wrap = true,
                                )
                                Button(
                                    "Image fit: ${nativeReaderSettings.fitMode} · Change",
                                    onClick = {
                                        val values = listOf("CONTAIN", "COVER", "FILL_WIDTH", "FILL_HEIGHT")
                                        val next = (values.indexOf(nativeReaderSettings.fitMode).coerceAtLeast(0) + 1) % values.size
                                        saveNativeReaderSettings(nativeReaderSettings.copy(fitMode = values[next]))
                                    },
                                    modifier = Modifier.sensitive(settingsLoaded && !settingsBusy),
                                )
                                Button(
                                    "Layout: " + when (nativeReaderDisplayMode(nativeReaderSettings)) {
                                        "DOUBLE_PAGE" -> "Two-page spread"
                                        "WEBTOON" -> "Webtoon / continuous"
                                        else -> "Single-page"
                                    },
                                    onClick = {
                                        val layouts = listOf("PAGED", "DOUBLE_PAGE", "WEBTOON")
                                        val next = layouts[(layouts.indexOf(nativeReaderSettings.displayMode).coerceAtLeast(0) + 1) % layouts.size]
                                        saveNativeReaderSettings(nativeReaderSettings.copy(displayMode = next, orientationMode = "AUTO"))
                                    },
                                    modifier = Modifier.sensitive(settingsLoaded && !settingsBusy),
                                )
                                Button(
                                    if (nativeReaderSettings.rightToLeft) "Reading direction: right to left" else "Reading direction: left to right",
                                    onClick = {
                                        saveNativeReaderSettings(nativeReaderSettings.copy(rightToLeft = !nativeReaderSettings.rightToLeft))
                                    },
                                    modifier = Modifier.sensitive(settingsLoaded && !settingsBusy &&
                                        nativeReaderDisplayMode(nativeReaderSettings) == "DOUBLE_PAGE"),
                                )
                                Label(
                                    (item?.format ?: "manga").uppercase() + " · " +
                                        if (nativeReaderVisiblePageCount > 1) {
                                            "${nativeReaderPageIndex + 1}–${(nativeReaderPageIndex + nativeReaderVisiblePageCount).coerceAtMost(nativeReaderTotalPages)} / ${nativeReaderTotalPages}"
                                        } else {
                                            "${nativeReaderPageIndex + 1} / ${nativeReaderTotalPages}"
                                        },
                                    wrap = true,
                                )
                                if (nativeReaderLoading) {
                                    Label("Rendering page…", wrap = true)
                                } else {
                                    val currentImage = remember(nativeReaderImageBytes) {
                                        nativeReaderImageBytes?.let { bytes ->
                                            runCatching {
                                                ImageSource.forTexture(Texture.fromBytes(bytes))
                                            }.getOrNull()
                                        }
                                    }
                                    if (nativeReaderDisplayMode(nativeReaderSettings) == "WEBTOON" &&
                                        nativeReaderRenderedPageImages.isNotEmpty()
                                    ) {
                                        nativeReaderRenderedPageImages.forEachIndexed { index, pageBytes ->
                                            val pageImage = remember(pageBytes) {
                                                runCatching {
                                                    ImageSource.forTexture(Texture.fromBytes(pageBytes))
                                                }.getOrNull()
                                            }
                                            if (pageImage != null) {
                                                Picture(
                                                    image = pageImage,
                                                    modifier = Modifier.margin(2),
                                                    alternativeText = "Webtoon page ${nativeReaderPageIndex + index + 1} of " +
                                                        (item?.title ?: remoteManga?.title.orEmpty()),
                                                    contentFit = when (nativeReaderSettings.fitMode) {
                                                        "COVER" -> ContentFit.COVER
                                                        "FILL_WIDTH", "FILL_HEIGHT" -> ContentFit.FILL
                                                        else -> ContentFit.CONTAIN
                                                    },
                                                )
                                            }
                                        }
                                    } else if (currentImage != null) {
                                        Picture(
                                            image = currentImage,
                                            modifier = Modifier.expand().eventControllers { widget ->
                                                listOf(
                                                    GestureClick.builder()
                                                        .setButton(0)
                                                        .onPressed { presses, x, _ ->
                                                            if (presses >= 2) {
                                                                nativeReaderZoomed = !nativeReaderZoomed
                                                                scope.launch {
                                                                    nativeReaderRenderedPageImages = withContext(Dispatchers.IO) {
                                                                        renderNativeReaderPageImages(
                                                                            nativeReaderSourcePageImages,
                                                                            nativeReaderSettings,
                                                                            nativeReaderZoomed,
                                                                        )
                                                                    }
                                                                    nativeReaderImageBytes = nativeReaderRenderedPageImages.firstOrNull()
                                                                }
                                                            } else {
                                                                val width = widget.width.coerceAtLeast(1).toDouble()
                                                                val zone = (x / width * 3.0).toInt().coerceIn(0, 2)
                                                                val action = when (zone) {
                                                                    0 -> nativeReaderSettings.tapLeftAction
                                                                    1 -> nativeReaderSettings.tapCenterAction
                                                                    else -> nativeReaderSettings.tapRightAction
                                                                }
                                                                when (action) {
                                                                    "PREVIOUS" -> changeNativeReaderPage(nativeReaderPageIndex - nativeReaderPageStep())
                                                                    "NEXT" -> changeNativeReaderPage(nativeReaderPageIndex + nativeReaderPageStep())
                                                                    "TOGGLE_CONTROLS" -> nativeReaderControlsVisible = !nativeReaderControlsVisible
                                                                    else -> Unit
                                                                }
                                                            }
                                                        }
                                                        .build(),
                                                )
                                            },
                                            alternativeText = "Page " + (nativeReaderPageIndex + 1) + " of " +
                                                (item?.title ?: remoteManga?.title.orEmpty()),
                                            contentFit = when (nativeReaderSettings.fitMode) {
                                                "COVER" -> ContentFit.COVER
                                                "FILL_WIDTH", "FILL_HEIGHT" -> ContentFit.FILL
                                                else -> ContentFit.CONTAIN
                                            },
                                        )
                                    } else {
                                        Label(nativeReaderText ?: "This page has no displayable content.", wrap = true)
                                    }
                                }
                                if (nativeReaderControlsVisible) {
                                    if (remoteManga != null) {
                                        Button(
                                            "Bookmark page",
                                            onClick = ::addCurrentRemoteBookmark,
                                            modifier = Modifier.sensitive(
                                                syncState.enabled && syncState.signedIn && !syncState.isSyncing &&
                                                    !nativeReaderLoading && nativeReaderMangaPages.getOrNull(nativeReaderPageIndex) != null,
                                            ),
                                        )
                                    }
                                    Button(
                                        "Previous page",
                                        onClick = { changeNativeReaderPage(nativeReaderPageIndex - nativeReaderPageStep()) },
                                        modifier = Modifier.sensitive(nativeReaderPageIndex > 0 && !nativeReaderLoading),
                                    )
                                    Button(
                                        "Next page",
                                        onClick = { changeNativeReaderPage(nativeReaderPageIndex + nativeReaderPageStep()) },
                                        modifier = Modifier.sensitive(nativeReaderPageIndex + nativeReaderPageStep() < nativeReaderTotalPages && !nativeReaderLoading),
                                    )
                                    if (remoteManga != null &&
                                        nativeReaderDisplayMode(nativeReaderSettings) == "WEBTOON" &&
                                        nativeReaderPageIndex + nativeReaderVisiblePageCount >= nativeReaderTotalPages
                                    ) {
                                        Button(
                                            "Finish chapter",
                                            onClick = ::finishNativeRemoteChapter,
                                            modifier = Modifier.sensitive(!nativeReaderLoading),
                                        )
                                    }
                                }
                                if (nativeReaderSettings.einkMode) {
                                    Label("Software E-Ink mode · ${nativeReaderSettings.einkToneLevels} tones", wrap = true)
                                }
                                Button(
                                    if (remoteManga != null) "Back to manga details" else "Back to library",
                                    onClick = {
                                        nativeReaderItem = null
                                        nativeReaderManga = null
                                        nativeReaderChapter = null
                                        nativeReaderParser = null
                                        nativeReaderMangaPages = emptyList()
                                        nativeReaderPageUrls = emptyList()
                                        nativeReaderImageBytes = null
                                        nativeReaderSourceImageBytes = null
                                        nativeReaderSourcePageImages = emptyList()
                                        nativeReaderRenderedPageImages = emptyList()
                                        nativeReaderVisiblePageCount = 1
                                        nativeReaderText = null
                                        nativeReaderControlsVisible = true
                                        nativeReaderZoomed = false
                                        section = if (remoteManga != null) NativeSection.DISCOVER else NativeSection.LIBRARY
                                    },
                                )
                            }
                        }
                        NativeSection.NOVELS -> {
                            Label("Light-novel discovery", wrap = true)
                            val currentSource = novelService.sources.getOrNull(selectedNovelSourceIndex)
                            Button(
                                "Source: " + (currentSource?.name ?: "No source") + " · Change source",
                                onClick = {
                                    if (novelService.sources.isNotEmpty()) {
                                        selectedNovelSourceIndex = (selectedNovelSourceIndex + 1) % novelService.sources.size
                                        novelSearchResults = emptyList()
                                        selectedNovelDetails = null
                                        novelError = null
                                    }
                                },
                            )
                            Entry(
                                text = novelSearchQuery,
                                onTextChange = { novelSearchQuery = it },
                                placeholderText = "Search novels or browse the source catalogue",
                                inputPurpose = InputPurpose.FREE_FORM,
                                onActivate = ::searchLightNovels,
                            )
                            Button(
                                "Sort: " + novelSearchOptions.sortOrder.name.lowercase().replaceFirstChar { it.uppercase() } + " · Change",
                                onClick = {
                                    val orders = DesktopNovelSortOrder.entries
                                    val next = (orders.indexOf(novelSearchOptions.sortOrder) + 1).mod(orders.size)
                                    novelSearchOptions = novelSearchOptions.copy(sortOrder = orders[next])
                                },
                            )
                            if (novelFilterLoading) {
                                Label("Loading this source's genre filters…", wrap = true)
                            } else if (novelFilterOptions.availableTags.isNotEmpty()) {
                                Label("Genre filters", wrap = true)
                                ScrolledWindow(modifier = Modifier.expand(), maxContentHeight = 190) {
                                    VerticalBox(spacing = 4) {
                                        novelFilterOptions.availableTags.sorted().forEach { tag ->
                                            VerticalBox(spacing = 2) {
                                                Label(tag, wrap = true)
                                                Button(
                                                    (if (tag in novelSearchOptions.includeTags) "Included · " else "Include · ") + tag,
                                                    onClick = {
                                                        novelSearchOptions = novelSearchOptions.copy(
                                                            includeTags = if (tag in novelSearchOptions.includeTags) {
                                                                novelSearchOptions.includeTags - tag
                                                            } else novelSearchOptions.includeTags + tag,
                                                            excludeTags = novelSearchOptions.excludeTags - tag,
                                                        )
                                                    },
                                                )
                                                Button(
                                                    (if (tag in novelSearchOptions.excludeTags) "Excluded · " else "Exclude · ") + tag,
                                                    onClick = {
                                                        novelSearchOptions = novelSearchOptions.copy(
                                                            excludeTags = if (tag in novelSearchOptions.excludeTags) {
                                                                novelSearchOptions.excludeTags - tag
                                                            } else novelSearchOptions.excludeTags + tag,
                                                            includeTags = novelSearchOptions.includeTags - tag,
                                                        )
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                Label("This source does not currently expose genre filters.", wrap = true)
                            }
                            Button(
                                "Clear filters",
                                onClick = {
                                    novelSearchOptions = DesktopNovelSearchOptions(sortOrder = novelSearchOptions.sortOrder)
                                },
                            )
                            Button(
                                "Search / browse catalogue",
                                onClick = ::searchLightNovels,
                                modifier = Modifier.sensitive(!isNovelBusy),
                            )
                            if (isNovelBusy) Label("Loading light-novel source…", wrap = true)
                            novelError?.let { Label(it, wrap = true) }
                            selectedNovelDetails?.let { details ->
                                Button("Back to results", onClick = {
                                    selectedNovelDetails = null
                                    nativeNovelChapterIndex = null
                                    nativeNovelChapterText = null
                                })
                                Label(details.novel.title, wrap = true)
                                details.novel.author?.let { Label("Author: " + it, wrap = true) }
                                details.novel.description?.let { Label(it, wrap = true) }
                                Label(
                                    details.novel.sourceName + " · " + details.chapters.size + " chapters",
                                    wrap = true,
                                )
                                ScrolledWindow(modifier = Modifier.expand()) {
                                    VerticalBox(spacing = 8) {
                                        details.chapters.forEachIndexed { index, chapter ->
                                            VerticalBox(spacing = 4) {
                                                Label(chapter.title, wrap = true)
                                                if (chapter.isLocked) {
                                                    Label("Locked on source", wrap = true)
                                                } else {
                                                    Button(
                                                        "Read chapter",
                                                        onClick = { readLightNovelChapter(index) },
                                                        modifier = Modifier.sensitive(!isNovelBusy),
                                                    )
                                                    Button(
                                                        "Download chapter",
                                                        onClick = { enqueueLightNovelChapter(index) },
                                                        modifier = Modifier.sensitive(!isNovelBusy),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                Button(
                                    "Download all unlocked chapters",
                                    onClick = {
                                        if (!isNovelBusy) {
                                            val openChapters = details.chapters.filterNot { it.isLocked }
                                            scope.launch {
                                                isNovelBusy = true
                                                novelError = null
                                                try {
                                                    withContext(Dispatchers.IO) {
                                                        openChapters.forEach { chapter ->
                                                            novelDownloadManager.enqueue(details.novel, chapter)
                                                        }
                                                    }
                                                    message = "Queued " + openChapters.size + " unlocked novel chapters."
                                                } catch (failure: CancellationException) {
                                                    throw failure
                                                } catch (failure: Exception) {
                                                    novelError = failure.message ?: "Unable to queue all novel chapters."
                                                } finally {
                                                    isNovelBusy = false
                                                }
                                            }
                                        }
                                    },
                                    modifier = Modifier.sensitive(!isNovelBusy && details.chapters.any { !it.isLocked }),
                                )
                            } ?: run {
                                if (novelSearchResults.isEmpty()) {
                                    Label(
                                        "Choose one of the built-in novel adapters and search, or leave the query blank to browse its catalogue.",
                                        wrap = true,
                                    )
                                } else {
                                    ScrolledWindow(modifier = Modifier.expand()) {
                                        VerticalBox(spacing = 8) {
                                            novelSearchResults.forEach { novel ->
                                                VerticalBox(spacing = 4) {
                                                    Label(novel.title, wrap = true)
                                                    novel.author?.let { Label("Author: " + it, wrap = true) }
                                                    novel.description?.let { Label(it, wrap = true) }
                                                    Label(novel.sourceName, wrap = true)
                                                    Button(
                                                        "View chapters",
                                                        onClick = { openLightNovelDetails(novel) },
                                                        modifier = Modifier.sensitive(!isNovelBusy),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        NativeSection.NOVEL_READER -> {
                            val details = selectedNovelDetails
                            val chapterIndex = nativeNovelChapterIndex
                            val chapter = details?.chapters?.getOrNull(chapterIndex ?: -1)
                            if (details == null || chapter == null || chapterIndex == null || nativeNovelChapterText == null) {
                                Label("No light-novel chapter is open.", wrap = true)
                                Button("Return to light novels", onClick = { section = NativeSection.NOVELS })
                            } else {
                                Label(details.novel.title, wrap = true)
                                Label(chapter.title, wrap = true)
                                val novelParagraphs = remember(nativeNovelChapterText) {
                                    nativeNovelChapterText.orEmpty()
                                        .split(Regex("\\n\\s*\\n"))
                                        .filter(String::isNotBlank)
                                        .map(String::trim)
                                }
                                var novelPageIndex by remember(details.novel.id, chapter.id) { mutableStateOf(0) }
                                if (isNovelBusy) {
                                    Label("Loading chapter…", wrap = true)
                                } else {
                                    ScrolledWindow(modifier = Modifier.expand()) {
                                        VerticalBox(
                                            modifier = Modifier.margin(nativeNovelReaderSettings.pageMarginDp),
                                            spacing = (nativeNovelReaderSettings.paragraphMarginEm * 8f).toInt().coerceIn(0, 24),
                                        ) {
                                            val visibleParagraphs = if (nativeNovelReaderSettings.readingMode == "PAGED") {
                                                listOfNotNull(novelParagraphs.getOrNull(novelPageIndex))
                                            } else {
                                                novelParagraphs
                                            }
                                            visibleParagraphs.forEach { paragraph ->
                                                val foreground = when (nativeNovelReaderSettings.theme) {
                                                    "LIGHT" -> "#222222"
                                                    "SEPIA" -> "#493B2B"
                                                    "CUSTOM" -> nativeNovelReaderSettings.customTextColor
                                                    else -> "#E0E0E0"
                                                }
                                                val background = when (nativeNovelReaderSettings.theme) {
                                                    "LIGHT" -> "#F5F0E6"
                                                    "SEPIA" -> "#E8D8B5"
                                                    "OLED", "AMOLED" -> "#000000"
                                                    "CUSTOM" -> nativeNovelReaderSettings.customBackgroundColor
                                                    else -> "#242320"
                                                }
                                                val family = when (nativeNovelReaderSettings.fontFamily) {
                                                    "sans-serif" -> "Sans"
                                                    "monospace" -> "Monospace"
                                                    else -> "Serif"
                                                }
                                                val markup = "<span font_desc=\"${family} ${nativeNovelReaderSettings.fontSizeSp}\" foreground=\"${foreground}\" background=\"${background}\" line_height=\"${nativeNovelReaderSettings.lineSpacingMultiplier}\">${escapePangoMarkup(paragraph)}</span>"
                                                Label(
                                                    markup,
                                                    wrap = true,
                                                    useMarkup = true,
                                                    justify = if (nativeNovelReaderSettings.textAlignment == "JUSTIFY") {
                                                        Justification.FILL
                                                    } else {
                                                        Justification.LEFT
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                                if (nativeNovelReaderSettings.readingMode == "PAGED" && novelParagraphs.isNotEmpty()) {
                                    Label("Paragraph ${novelPageIndex + 1} of ${novelParagraphs.size}", wrap = true)
                                    Button(
                                        "Previous paragraph",
                                        onClick = { novelPageIndex = (novelPageIndex - 1).coerceAtLeast(0) },
                                        modifier = Modifier.sensitive(novelPageIndex > 0),
                                    )
                                    Button(
                                        "Next paragraph",
                                        onClick = { novelPageIndex = (novelPageIndex + 1).coerceAtMost(novelParagraphs.lastIndex) },
                                        modifier = Modifier.sensitive(novelPageIndex < novelParagraphs.lastIndex),
                                    )
                                }
                                Button(
                                    "Previous chapter",
                                    onClick = { readLightNovelChapter(chapterIndex - 1) },
                                    modifier = Modifier.sensitive(!isNovelBusy && chapterIndex > 0),
                                )
                                Button(
                                    "Next chapter",
                                    onClick = { readLightNovelChapter(chapterIndex + 1) },
                                    modifier = Modifier.sensitive(!isNovelBusy && chapterIndex < details.chapters.lastIndex),
                                )
                                Button(
                                    "Back to chapter list",
                                    onClick = {
                                        speechService.stop()
                                        nativeNovelChapterIndex = null
                                        nativeNovelChapterText = null
                                        novelError = null
                                        section = NativeSection.NOVELS
                                    },
                                )
                                Button(
                                    if (speechAvailable) "Read chapter aloud · ${speechSpeed} WPM"
                                    else "Install espeak-ng or espeak to enable speech",
                                    onClick = ::speakNativeNovelChapter,
                                    modifier = Modifier.sensitive(speechAvailable && !isNovelBusy),
                                )
                                Button(
                                    "Stop speech",
                                    onClick = { speechService.stop() },
                                    modifier = Modifier.sensitive(speechAvailable),
                                )
                                Button(
                                    "Speech speed: ${speechSpeed} words/min · Change",
                                    onClick = {
                                        val next = if (speechSpeed >= DesktopSpeechService.MAX_SPEED) {
                                            DesktopSpeechService.MIN_SPEED
                                        } else {
                                            (speechSpeed + 25).coerceAtMost(DesktopSpeechService.MAX_SPEED)
                                        }
                                        saveNovelReaderSettings(nativeNovelReaderSettings.copy(speechRateWpm = next))
                                    },
                                    modifier = Modifier.sensitive(speechAvailable && !novelSettingsBusy),
                                )
                                Button(
                                    "Text size: ${nativeNovelReaderSettings.fontSizeSp.toInt()} sp · A−",
                                    onClick = {
                                        saveNovelReaderSettings(nativeNovelReaderSettings.copy(
                                            fontSizeSp = (nativeNovelReaderSettings.fontSizeSp - 1f).coerceAtLeast(12f),
                                        ))
                                    },
                                    modifier = Modifier.sensitive(!novelSettingsBusy && nativeNovelReaderSettings.fontSizeSp > 12f),
                                )
                                Button(
                                    "Text size: ${nativeNovelReaderSettings.fontSizeSp.toInt()} sp · A+",
                                    onClick = {
                                        saveNovelReaderSettings(nativeNovelReaderSettings.copy(
                                            fontSizeSp = (nativeNovelReaderSettings.fontSizeSp + 1f).coerceAtMost(36f),
                                        ))
                                    },
                                    modifier = Modifier.sensitive(!novelSettingsBusy && nativeNovelReaderSettings.fontSizeSp < 36f),
                                )
                                Button(
                                    "Theme: ${nativeNovelReaderSettings.theme} · Change",
                                    onClick = {
                                        val values = DesktopNovelReaderSettings.THEMES.sorted()
                                        val next = (values.indexOf(nativeNovelReaderSettings.theme).coerceAtLeast(0) + 1) % values.size
                                        saveNovelReaderSettings(nativeNovelReaderSettings.copy(theme = values[next]))
                                    },
                                    modifier = Modifier.sensitive(!novelSettingsBusy),
                                )
                                Button(
                                    "Font family: ${nativeNovelReaderSettings.fontFamily} · Change",
                                    onClick = {
                                        val values = DesktopNovelReaderSettings.FONT_FAMILIES.sorted()
                                        val next = (values.indexOf(nativeNovelReaderSettings.fontFamily).coerceAtLeast(0) + 1) % values.size
                                        saveNovelReaderSettings(nativeNovelReaderSettings.copy(fontFamily = values[next]))
                                    },
                                    modifier = Modifier.sensitive(!novelSettingsBusy),
                                )
                                Button(
                                    "Text alignment: ${nativeNovelReaderSettings.textAlignment} · Change",
                                    onClick = {
                                        saveNovelReaderSettings(nativeNovelReaderSettings.copy(
                                            textAlignment = if (nativeNovelReaderSettings.textAlignment == "LEFT") "JUSTIFY" else "LEFT",
                                        ))
                                    },
                                    modifier = Modifier.sensitive(!novelSettingsBusy),
                                )
                                Button(
                                    "Line spacing: ${nativeNovelReaderSettings.lineSpacingMultiplier} · Change",
                                    onClick = {
                                        val values = listOf(1f, 1.2f, 1.4f, 1.6f, 1.8f, 2f, 2.2f, 2.4f)
                                        val next = (values.indexOf(nativeNovelReaderSettings.lineSpacingMultiplier).coerceAtLeast(0) + 1) % values.size
                                        saveNovelReaderSettings(nativeNovelReaderSettings.copy(lineSpacingMultiplier = values[next]))
                                    },
                                    modifier = Modifier.sensitive(!novelSettingsBusy),
                                )
                                Button(
                                    "Paragraph spacing: ${nativeNovelReaderSettings.paragraphMarginEm} em · Change",
                                    onClick = {
                                        val values = listOf(0f, 0.5f, 1f, 1.5f, 2f, 2.5f, 3f)
                                        val next = (values.indexOf(nativeNovelReaderSettings.paragraphMarginEm).coerceAtLeast(0) + 1) % values.size
                                        saveNovelReaderSettings(nativeNovelReaderSettings.copy(paragraphMarginEm = values[next]))
                                    },
                                    modifier = Modifier.sensitive(!novelSettingsBusy),
                                )
                                Button(
                                    "Reading mode: ${nativeNovelReaderSettings.readingMode} · Change",
                                    onClick = {
                                        saveNovelReaderSettings(nativeNovelReaderSettings.copy(
                                            readingMode = if (nativeNovelReaderSettings.readingMode == "PAGED") {
                                                "CONTINUOUS_SCROLL"
                                            } else {
                                                "PAGED"
                                            },
                                        ))
                                    },
                                    modifier = Modifier.sensitive(!novelSettingsBusy),
                                )
                            }
                        }
                        NativeSection.DOWNLOADS -> {
                            Label("Persistent manga download queue", wrap = true)
                            Button(
                                "Clear completed",
                                onClick = {
                                    downloadManager.clearCompleted()
                                    message = "Completed downloads cleared."
                                },
                            )
                            if (downloadQueue.isEmpty()) {
                                Label("The download queue is empty.", wrap = true)
                            } else {
                                ScrolledWindow(modifier = Modifier.expand()) {
                                    VerticalBox(spacing = 8) {
                                        downloadQueue.forEach { item ->
                                            VerticalBox(spacing = 4) {
                                                Label(item.mangaTitle, wrap = true)
                                                Label(item.chapterTitle, wrap = true)
                                                Label(
                                                    item.sourceName + " · " + item.status.label +
                                                        " · " + item.downloadedPages + "/" + item.totalPages + " pages",
                                                    wrap = true,
                                                )
                                                item.error?.let { Label(it, wrap = true) }
                                                when (item.status) {
                                                    DesktopDownloadStatus.QUEUED,
                                                    DesktopDownloadStatus.DOWNLOADING -> Button(
                                                        "Pause",
                                                        onClick = { downloadManager.pause(item.id) },
                                                    )
                                                    DesktopDownloadStatus.PAUSED -> Button(
                                                        "Resume",
                                                        onClick = { downloadManager.resume(item.id) },
                                                    )
                                                    DesktopDownloadStatus.FAILED -> Button(
                                                        "Retry",
                                                        onClick = { downloadManager.retry(item.id) },
                                                    )
                                                    DesktopDownloadStatus.COMPLETED -> {
                                                        item.outputPath?.let { path ->
                                                            Button(
                                                                "Add to library",
                                                                onClick = { addCompletedDownloadToLibrary(path) },
                                                            )
                                                        }
                                                    }
                                                }
                                                Button(
                                                    "Remove from queue",
                                                    onClick = { downloadManager.remove(item.id) },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Button("Edit download policy in Settings", onClick = { section = NativeSection.SETTINGS })
                            Label("Persistent light-novel EPUB queue", wrap = true)
                            Button(
                                "Clear completed novel downloads",
                                onClick = {
                                    runNovelQueueAction(novelDownloadManager::clearCompleted, "Completed novel downloads cleared.")
                                },
                                modifier = Modifier.sensitive(novelDownloadQueue.any {
                                    it.status == DesktopNovelDownloadStatus.COMPLETED
                                }),
                            )
                            if (novelDownloadQueue.isEmpty()) {
                                Label("The novel download queue is empty.", wrap = true)
                            } else {
                                ScrolledWindow(modifier = Modifier.expand()) {
                                    VerticalBox(spacing = 8) {
                                        novelDownloadQueue.forEach { item ->
                                            VerticalBox(spacing = 4) {
                                                Label(item.novelTitle, wrap = true)
                                                Label(item.chapterTitle, wrap = true)
                                                Label(item.sourceName + " · " + item.status.label, wrap = true)
                                                item.error?.let { Label(it, wrap = true) }
                                                when (item.status) {
                                                    DesktopNovelDownloadStatus.QUEUED,
                                                    DesktopNovelDownloadStatus.DOWNLOADING -> Button(
                                                        "Pause",
                                                        onClick = {
                                                            runNovelQueueAction(
                                                                { novelDownloadManager.pause(item.id) },
                                                                "Novel download paused.",
                                                            )
                                                        },
                                                    )
                                                    DesktopNovelDownloadStatus.PAUSED -> Button(
                                                        "Resume",
                                                        onClick = {
                                                            runNovelQueueAction(
                                                                { novelDownloadManager.resume(item.id) },
                                                                "Novel download resumed.",
                                                            )
                                                        },
                                                    )
                                                    DesktopNovelDownloadStatus.FAILED -> Button(
                                                        "Retry",
                                                        onClick = {
                                                            runNovelQueueAction(
                                                                { novelDownloadManager.retry(item.id) },
                                                                "Novel download retried.",
                                                            )
                                                        },
                                                    )
                                                    DesktopNovelDownloadStatus.COMPLETED -> {
                                                        item.savedPath?.let { savedPath ->
                                                            Button(
                                                                "Add EPUB to library",
                                                                onClick = { addCompletedNovelDownloadToLibrary(savedPath) },
                                                            )
                                                        }
                                                    }
                                                }
                                                Button(
                                                    "Remove from queue",
                                                    onClick = {
                                                        runNovelQueueAction(
                                                            { novelDownloadManager.remove(item.id) },
                                                            "Novel download removed.",
                                                        )
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        NativeSection.EXTENSIONS -> {
                            Label("Signed JVM extensions", wrap = true)
                            Label(
                                "Extensions execute with Kon's user permissions and are not sandboxed. " +
                                    "Install only publishers you trust, and compare the signing SHA-256 fingerprint out of band.",
                                wrap = true,
                            )
                            Button("Inspect extension JAR", onClick = ::inspectExtensionJar)
                            inspectedExtension?.let { candidate ->
                                Label(candidate.name + " · " + candidate.version, wrap = true)
                                Label("ID: " + candidate.id + " · API " + candidate.apiVersion, wrap = true)
                                Label("Signer SHA-256: " + candidate.signerSha256, wrap = true)
                                Entry(
                                    text = signerFingerprintConfirmation,
                                    onTextChange = { signerFingerprintConfirmation = it },
                                    placeholderText = "Retype the complete signer fingerprint",
                                )
                                Button(
                                    "Install after verifying fingerprint",
                                    onClick = ::installInspectedExtension,
                                    modifier = Modifier.sensitive(
                                        !isBusy && signerFingerprintConfirmation.trim().equals(candidate.signerSha256, ignoreCase = true),
                                    ),
                                )
                                Button(
                                    "Discard inspected JAR",
                                    onClick = {
                                        extensionManager.discard(candidate)
                                        inspectedExtension = null
                                        signerFingerprintConfirmation = ""
                                        message = "Inspected JAR discarded."
                                    },
                                )
                            }
                            if (installedExtensions.isEmpty()) {
                                Label("No signed extensions are installed.", wrap = true)
                            } else {
                                ScrolledWindow(modifier = Modifier.expand()) {
                                    VerticalBox(spacing = 8) {
                                        installedExtensions.forEach { extension ->
                                            VerticalBox(spacing = 4) {
                                                Label(extension.name + " · " + extension.version, wrap = true)
                                                Label(
                                                    "ID: " + extension.id + " · " + extension.sourceCount + " sources",
                                                    wrap = true,
                                                )
                                                Label("Signer SHA-256: " + extension.signerSha256, wrap = true)
                                                extension.error?.let { Label(it, wrap = true) }
                                                Button(
                                                    "Uninstall",
                                                    onClick = { uninstallExtension(extension.id) },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Label("HTTPS extension repositories", wrap = true)
                            Entry(
                                text = repositoryUrl,
                                onTextChange = { repositoryUrl = it.take(2_048) },
                                placeholderText = "https://example.org/kon/extensions.json",
                            )
                            Button(
                                "Add repository",
                                onClick = ::addExtensionRepository,
                                modifier = Modifier.sensitive(repositoryUrl.isNotBlank()),
                            )
                            Button(
                                if (extensionRepositoryState.refreshing) "Refreshing repositories…" else "Refresh all repositories",
                                onClick = ::refreshExtensionRepositories,
                                modifier = Modifier.sensitive(!extensionRepositoryState.refreshing),
                            )
                            extensionRepositoryState.repositories.forEach { repository ->
                                VerticalBox(spacing = 3) {
                                    Label("${repository.name} · ${repository.extensionCount} extensions", wrap = true)
                                    Label(repository.url, wrap = true)
                                    if (repository.lastRefreshedAt > 0L) {
                                        Label(
                                            "Last refreshed: " + java.time.Instant.ofEpochMilli(repository.lastRefreshedAt),
                                            wrap = true,
                                        )
                                    }
                                    repository.error?.let { Label("Repository error: " + it, wrap = true) }
                                    Button(
                                        "Remove repository",
                                        onClick = {
                                            runCatching { extensionRepositoryManager.removeRepository(repository.url) }
                                                .onSuccess { message = "Repository removed." }
                                                .onFailure { message = it.message ?: "Unable to remove repository." }
                                        },
                                    )
                                }
                            }
                            Label("Available repository extensions", wrap = true)
                            if (extensionRepositoryState.extensions.isEmpty()) {
                                Label("No repository extensions are loaded. Add an HTTPS manifest and refresh it.", wrap = true)
                            } else {
                                extensionRepositoryState.extensions.forEach { entry ->
                                    VerticalBox(spacing = 3) {
                                        Label("${entry.name} · ${entry.version} · ${entry.repositoryName}", wrap = true)
                                        Label("Signer SHA-256: " + entry.signerSha256, wrap = true)
                                        Button(
                                            "Inspect and verify " + entry.name,
                                            onClick = { inspectRepositoryEntry(entry) },
                                            modifier = Modifier.sensitive(!isBusy),
                                        )
                                    }
                                }
                            }
                        }
                        NativeSection.TRACKING -> {
                            val trackingManager = scrobblingManager
                            if (trackingManager == null) {
                                Label(
                                    if (trackingManagerLoading) "Loading keyring-backed tracking accounts…"
                                    else "Tracking accounts are not initialized.",
                                    wrap = true,
                                )
                                Button(
                                    "Retry tracking initialization",
                                    onClick = ::loadTrackingManager,
                                    modifier = Modifier.sensitive(!trackingManagerLoading),
                                )
                                trackingError?.let { Label(it, wrap = true) }
                            } else {
                            val trackingUser = trackingUsers[trackingService]
                            val linkedTitle = trackingLocalItem?.let {
                                trackingManager.linkedTitle(trackingService, it.id)
                            }
                            val linkedEntries = trackingManager.linkedEntries(trackingService)
                            val availableStatuses = trackingManager.supportedStatuses(trackingService)
                            val selectedStatus = availableStatuses.getOrNull(trackingStatusIndex)
                                ?: availableStatuses.firstOrNull()
                            Label("Tracking and scrobbling", wrap = true)
                            Label(
                                "Connect AniList, MyAnimeList, Kitsu, or Shikimori. Provider credentials are stored through Linux Secret Service when available.",
                                wrap = true,
                            )
                            Button(
                                "Provider: " + trackingService.label + " · Change provider",
                                onClick = {
                                    trackingServiceIndex = (trackingServiceIndex + 1) % trackingServices.size
                                    trackingSearchResults = emptyList()
                                    trackingAuthorizationUrl = null
                                    trackingCallbackUrl = ""
                                    trackingMessage = null
                                    trackingError = null
                                },
                            )
                            if (trackingUser == null) {
                                if (trackingService == DesktopTrackingService.KITSU) {
                                    Entry(
                                        text = trackingUsername,
                                        onTextChange = { trackingUsername = it },
                                        placeholderText = "Kitsu username or email",
                                    )
                                    Entry(
                                        text = trackingPassword,
                                        onTextChange = { trackingPassword = it },
                                        placeholderText = "Kitsu password",
                                        invisibleChar = '•',
                                    )
                                    Button(
                                        "Connect Kitsu",
                                        onClick = ::connectKitsuAccount,
                                        modifier = Modifier.sensitive(!trackingBusy && trackingUsername.isNotBlank() && trackingPassword.isNotEmpty()),
                                    )
                                } else {
                                    Entry(
                                        text = trackingClientId,
                                        onTextChange = { trackingClientId = it },
                                        placeholderText = "OAuth client ID",
                                    )
                                    if (trackingService != DesktopTrackingService.MYANIMELIST) {
                                        Entry(
                                            text = trackingClientSecret,
                                            onTextChange = { trackingClientSecret = it },
                                            placeholderText = "OAuth client secret",
                                            invisibleChar = '•',
                                        )
                                    }
                                    Entry(
                                        text = trackingRedirectUri,
                                        onTextChange = { trackingRedirectUri = it },
                                        placeholderText = "Registered redirect URI",
                                    )
                                    Button(
                                        "Authorize in browser",
                                        onClick = ::startTrackingAuthorization,
                                        modifier = Modifier.sensitive(!trackingBusy && trackingClientId.isNotBlank() && trackingRedirectUri.isNotBlank()),
                                    )
                                    trackingAuthorizationUrl?.let { url ->
                                        Label("Authorization URL: " + url, wrap = true)
                                        Entry(
                                            text = trackingCallbackUrl,
                                            onTextChange = { trackingCallbackUrl = it },
                                            placeholderText = "Paste the complete callback URL from your browser",
                                        )
                                        Button(
                                            "Complete sign-in",
                                            onClick = ::completeTrackingAuthorization,
                                            modifier = Modifier.sensitive(!trackingBusy && trackingCallbackUrl.isNotBlank()),
                                        )
                                    }
                                }
                                Label(
                                    "Create your own OAuth application in the provider's developer settings. Kon does not ship private OAuth secrets.",
                                    wrap = true,
                                )
                            } else {
                                Label("Connected as " + trackingUser.name, wrap = true)
                                Label(trackingManager.connectionMessage(trackingService), wrap = true)
                                Label(
                                    if (trackingKeyringAvailable) {
                                        "Credentials can be persisted through the OS keyring."
                                    } else {
                                        "The OS keyring is unavailable; credentials remain in memory until Kon exits."
                                    },
                                    wrap = true,
                                )
                                Button(
                                    "Disconnect " + trackingService.label,
                                    onClick = ::disconnectTrackingProvider,
                                    modifier = Modifier.sensitive(!trackingBusy),
                                )
                                if (trackableLibraryItems.isEmpty()) {
                                    Label("Add or discover a manga before linking a tracking entry.", wrap = true)
                                } else {
                                    Button(
                                        "Local manga: " + (trackingLocalItem?.title ?: "Select a title") + " · Next",
                                        onClick = {
                                            val index = trackableLibraryItems.indexOfFirst { it.id == trackingLocalItem?.id }
                                            trackingLocalId = trackableLibraryItems[(index + 1).mod(trackableLibraryItems.size)].id
                                            trackingSearchResults = emptyList()
                                            trackingScore = ""
                                            trackingComment = ""
                                            trackingStatusIndex = 0
                                        },
                                    )
                                    Entry(
                                        text = trackingSearchQuery,
                                        onTextChange = { trackingSearchQuery = it },
                                        placeholderText = "Search " + trackingService.label,
                                        onActivate = ::searchTrackingProvider,
                                    )
                                    Button(
                                        "Search provider",
                                        onClick = ::searchTrackingProvider,
                                        modifier = Modifier.sensitive(!trackingBusy && trackingSearchQuery.isNotBlank()),
                                    )
                                    if (trackingSearchResults.isNotEmpty()) {
                                        ScrolledWindow(modifier = Modifier.expand(), maxContentHeight = 260) {
                                            VerticalBox(spacing = 8) {
                                                trackingSearchResults.forEach { result ->
                                                    VerticalBox(spacing = 4) {
                                                        Label(result.title, wrap = true)
                                                        Label(result.url, wrap = true)
                                                        Button(
                                                            "Link to local manga",
                                                            onClick = { linkTrackingTitle(result) },
                                                            modifier = Modifier.sensitive(!trackingBusy),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    if (linkedTitle != null) {
                                        Label("Linked provider title: " + linkedTitle, wrap = true)
                                        Button(
                                            "Tracking status: " + (selectedStatus?.label ?: "Unavailable") + " · Change",
                                            onClick = {
                                                if (availableStatuses.isNotEmpty()) {
                                                    trackingStatusIndex = (trackingStatusIndex + 1) % availableStatuses.size
                                                }
                                            },
                                            modifier = Modifier.sensitive(availableStatuses.isNotEmpty()),
                                        )
                                        Entry(
                                            text = trackingScore,
                                            onTextChange = { value ->
                                                if (value.isEmpty() || value.all(Char::isDigit)) trackingScore = value
                                            },
                                            placeholderText = "Score 0–10 (optional)",
                                        )
                                        Entry(
                                            text = trackingComment,
                                            onTextChange = { trackingComment = it.take(2_000) },
                                            placeholderText = "Comment / notes (optional, 2,000 characters)",
                                        )
                                        Button(
                                            "Update provider entry",
                                            onClick = ::updateTrackingEntry,
                                            modifier = Modifier.sensitive(!trackingBusy && selectedStatus != null &&
                                                (trackingScore.isBlank() || trackingScore.toIntOrNull()?.let { it in 0..10 } == true)),
                                        )
                                        Button(
                                            "Unlink this local manga",
                                            onClick = ::unlinkTrackingTitle,
                                            modifier = Modifier.sensitive(!trackingBusy),
                                        )
                                    }
                                    if (linkedEntries.isNotEmpty()) {
                                        Label("Linked titles", wrap = true)
                                        linkedEntries.forEach { entry ->
                                            Button(
                                                "Open " + entry.title,
                                                onClick = {
                                                    trackingLocalId = entry.sourceKey
                                                    trackingSearchResults = emptyList()
                                                    trackingScore = ""
                                                    trackingComment = ""
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                            trackingMessage?.let { Label(it, wrap = true) }
                            trackingError?.let { Label(it, wrap = true) }
                            }
                        }
                        NativeSection.SYNC -> {
                            Label("Encrypted phone synchronization", wrap = true)
                            Label(
                                "Optional encrypted vault sync. The master password is never stored. Downloaded manga and novel files remain on this desktop.",
                                wrap = true,
                            )
                            Button(
                                if (syncState.enabled) "Disable phone sync" else "Enable phone sync",
                                onClick = {
                                    setPhoneSyncEnabled(!syncState.enabled)
                                },
                                modifier = Modifier.sensitive(!syncState.isSyncing && !syncOperationBusy),
                            )
                            if (!syncState.enabled) {
                                Label("Phone sync is off. Local reading and downloads work without an account.", wrap = true)
                            } else if (syncState.signedIn) {
                                Label("Connected account: " + syncState.email.orEmpty(), wrap = true)
                                Label(syncState.serverUrl + " · Vault version " + syncState.remoteVersion, wrap = true)
                                if (syncState.lastSyncedAt > 0L) {
                                    Label(
                                        "Last sync: " + java.time.Instant.ofEpochMilli(syncState.lastSyncedAt),
                                        wrap = true,
                                    )
                                }
                                Button(
                                    "Automatic sync: " + if (syncState.autoSyncEnabled) "ON" else "OFF",
                                    onClick = { setPhoneSyncAutoSync(!syncState.autoSyncEnabled) },
                                    modifier = Modifier.sensitive(!syncState.isSyncing),
                                )
                                Button(
                                    if (syncState.isSyncing || syncOperationBusy) "Syncing…" else "Sync now",
                                    onClick = ::runPhoneSync,
                                    modifier = Modifier.sensitive(!syncState.isSyncing && !syncOperationBusy),
                                )
                                syncState.conflict?.let { conflict ->
                                    Label("Sync conflict · phone vault version " + conflict.remoteVersion, wrap = true)
                                    Label(conflict.message, wrap = true)
                                    Button("Keep desktop version", onClick = {
                                        resolvePhoneSyncConflict(DesktopConflictResolution.KEEP_DESKTOP)
                                    }, modifier = Modifier.sensitive(!syncOperationBusy && !syncState.isSyncing))
                                    Button("Use phone version", onClick = {
                                        resolvePhoneSyncConflict(DesktopConflictResolution.USE_PHONE)
                                    }, modifier = Modifier.sensitive(!syncOperationBusy && !syncState.isSyncing))
                                    Button("Merge both", onClick = {
                                        resolvePhoneSyncConflict(DesktopConflictResolution.MERGE_BOTH)
                                    }, modifier = Modifier.sensitive(!syncOperationBusy && !syncState.isSyncing))
                                }
                                Button(
                                    if (showSyncPasswordChange) "Hide password change" else "Change master password",
                                    onClick = { showSyncPasswordChange = !showSyncPasswordChange },
                                    modifier = Modifier.sensitive(!syncState.isSyncing),
                                )
                                if (showSyncPasswordChange) {
                                    Entry(
                                        text = oldSyncPassword,
                                        onTextChange = { oldSyncPassword = it },
                                        placeholderText = "Current master password",
                                        invisibleChar = '•',
                                    )
                                    Entry(
                                        text = newSyncPassword,
                                        onTextChange = { newSyncPassword = it },
                                        placeholderText = "New master password",
                                        invisibleChar = '•',
                                    )
                                    Entry(
                                        text = confirmSyncPassword,
                                        onTextChange = { confirmSyncPassword = it },
                                        placeholderText = "Confirm new master password",
                                        invisibleChar = '•',
                                    )
                                    Button(
                                        "Change password",
                                        onClick = ::rotatePhoneSyncPassword,
                                        modifier = Modifier.sensitive(!syncOperationBusy && oldSyncPassword.isNotEmpty() &&
                                            newSyncPassword.isNotEmpty() && newSyncPassword == confirmSyncPassword &&
                                            oldSyncPassword != newSyncPassword),
                                    )
                                }
                                Button("Generate recovery kit", onClick = ::exportPhoneSyncRecoveryKit)
                                syncRecoveryKit?.let { kit ->
                                    Label("Recovery code (store separately): " + kit.first, wrap = true)
                                    Button("Save recovery JSON", onClick = ::savePhoneSyncRecoveryFile)
                                    Button("Close recovery kit", onClick = { syncRecoveryKit = null })
                                }
                                Button(
                                    "Sign out",
                                    onClick = ::signOutPhoneSync,
                                    modifier = Modifier.sensitive(!syncState.isSyncing && !syncOperationBusy),
                                )
                            } else {
                                Entry(
                                    text = syncServerUrl,
                                    onTextChange = { syncServerUrl = it },
                                    placeholderText = "Sync server URL (HTTPS)",
                                )
                                Entry(
                                    text = syncEmail,
                                    onTextChange = { syncEmail = it },
                                    placeholderText = "Email",
                                )
                                Entry(
                                    text = syncMasterPassword,
                                    onTextChange = { syncMasterPassword = it },
                                    placeholderText = "Master password",
                                    invisibleChar = '•',
                                )
                                Button(
                                    if (createSyncAccount) "Mode: create account · Switch to sign-in" else "Mode: sign in · Switch to create account",
                                    onClick = { createSyncAccount = !createSyncAccount },
                                )
                                Button(
                                    if (syncOperationBusy) "Connecting…" else if (createSyncAccount) "Create account" else "Connect account",
                                    onClick = ::connectPhoneSync,
                                    modifier = Modifier.sensitive(!syncOperationBusy && !syncState.isSyncing &&
                                        syncServerUrl.isNotBlank() && syncEmail.isNotBlank() && syncMasterPassword.isNotEmpty()),
                                )
                            }
                            syncState.message?.let { Label(it, wrap = true) }
                            syncState.error?.let { Label(it, wrap = true) }
                        }
                        NativeSection.SETTINGS -> {
                            Label("Application", wrap = true)
                            Label("Kon Desktop 10.0.0", wrap = true)
                            Label("Manga parser sources: ${mangaSources.size}", wrap = true)
                            Label("Light-novel sources: ${novelService.sources.size}", wrap = true)
                            Label("Local data directory: " + DesktopDownloadPolicyStore.defaultDataDirectory(), wrap = true)
                            Label("Supported local formats: CBZ, PDF, EPUB", wrap = true)
                            Label("Privacy", wrap = true)
                            val syncPrivacyStatus = when {
                                !syncState.enabled -> "disabled"
                                syncState.signedIn -> "enabled and connected"
                                else -> "enabled; sign-in required"
                            }
                            Label("Phone sync: " + syncPrivacyStatus, wrap = true)
                            Label(
                                "Phone sync runs only after it is enabled and signed in. Local library metadata uses owner-only file permissions where the filesystem supports POSIX permissions.",
                                wrap = true,
                            )
                            Label("Project origin and acknowledgements", wrap = true)
                            Label(
                                "Kon is an independent Linux-native fork/desktop port of AppFuton/Futon, itself derived from Kotatsu. " +
                                    "This PC application is not an official AppFuton or Kotatsu release.",
                                wrap = true,
                            )
                            Button(
                                "AppFuton/Futon project",
                                onClick = {
                                    runCatching { AwtDesktop.getDesktop().browse(URI("https://github.com/AppFuton/Futon")) }
                                        .onFailure { message = "Unable to open the Futon upstream project page: " + (it.message ?: "unknown error") }
                                },
                            )
                            Button(
                                "AppFuton/Futon contributors",
                                onClick = {
                                    runCatching { AwtDesktop.getDesktop().browse(URI("https://github.com/AppFuton/Futon/graphs/contributors")) }
                                        .onFailure { message = "Unable to open the Futon contributors page: " + (it.message ?: "unknown error") }
                                },
                            )
                            Button(
                                "Kotatsu project",
                                onClick = {
                                    runCatching { AwtDesktop.getDesktop().browse(URI("https://github.com/KotatsuApp/Kotatsu")) }
                                        .onFailure { message = "Unable to open the Kotatsu upstream project page: " + (it.message ?: "unknown error") }
                                },
                            )
                            Button(
                                "Kotatsu contributors",
                                onClick = {
                                    runCatching { AwtDesktop.getDesktop().browse(URI("https://github.com/KotatsuApp/Kotatsu/graphs/contributors")) }
                                        .onFailure { message = "Unable to open the Kotatsu contributors page: " + (it.message ?: "unknown error") }
                                },
                            )
                            Button(
                                "Kotatsu-Redo parser project",
                                onClick = {
                                    runCatching { AwtDesktop.getDesktop().browse(URI("https://github.com/Kotatsu-Redo/kotatsu-parsers-redo")) }
                                        .onFailure { message = "Unable to open the parser project page: " + (it.message ?: "unknown error") }
                                },
                            )
                            Button(
                                "GNU GPL version 3.0 license",
                                onClick = {
                                    runCatching { AwtDesktop.getDesktop().browse(URI("https://www.gnu.org/licenses/gpl-3.0.html")) }
                                        .onFailure { message = "Unable to open the GPL license page: " + (it.message ?: "unknown error") }
                                },
                            )
                            if (!settingsLoaded) {
                                Label("Loading saved preferences and desktop diagnostics…", wrap = true)
                            } else {
                                Label("Offline download policy", wrap = true)
                                Button(
                                    "Concurrent downloads: " + downloadPolicy.maxConcurrentPerQueue + " / 4",
                                    onClick = {
                                        saveDownloadPolicy {
                                            it.copy(maxConcurrentPerQueue = if (it.maxConcurrentPerQueue >= 4) 1 else it.maxConcurrentPerQueue + 1)
                                        }
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Label("Wait for an unmetered connection", wrap = true)
                                Switch(
                                    active = downloadPolicy.requireUnmeteredNetwork,
                                    onToggle = { enabled -> saveDownloadPolicy { it.copy(requireUnmeteredNetwork = enabled) } },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Label("Require external power", wrap = true)
                                Switch(
                                    active = downloadPolicy.requireExternalPower,
                                    onToggle = { enabled -> saveDownloadPolicy { it.copy(requireExternalPower = enabled) } },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Label("Download only during off-peak hours", wrap = true)
                                Switch(
                                    active = downloadPolicy.offPeakOnly,
                                    onToggle = { enabled -> saveDownloadPolicy { it.copy(offPeakOnly = enabled) } },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Entry(
                                    text = offPeakStartText,
                                    onTextChange = { offPeakStartText = it.take(5) },
                                    placeholderText = "Off-peak start (HH:mm)",
                                    maxLength = 5,
                                )
                                Entry(
                                    text = offPeakEndText,
                                    onTextChange = { offPeakEndText = it.take(5) },
                                    placeholderText = "Off-peak end (HH:mm)",
                                    maxLength = 5,
                                )
                                Button(
                                    "Save off-peak window",
                                    onClick = {
                                        saveDownloadPolicy {
                                            it.copy(offPeakStart = offPeakStartText, offPeakEnd = offPeakEndText)
                                        }
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Label("Desktop download notifications", wrap = true)
                                Switch(
                                    active = downloadPolicy.notificationsEnabled,
                                    onToggle = { enabled -> saveDownloadPolicy { it.copy(notificationsEnabled = enabled) } },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Button(
                                    "Maximum retries: " + downloadPolicy.maxRetries,
                                    onClick = {
                                        saveDownloadPolicy {
                                            it.copy(maxRetries = if (it.maxRetries >= 8) 0 else it.maxRetries + 1)
                                        }
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                val retryDelays = listOf(5L, 15L, 30L, 60L, 120L, 300L, 900L, 1_800L, 3_600L)
                                Button(
                                    "Retry backoff: " + downloadPolicy.retryBackoffSeconds + " seconds",
                                    onClick = {
                                        saveDownloadPolicy {
                                            val index = retryDelays.indexOf(it.retryBackoffSeconds)
                                            it.copy(retryBackoffSeconds = retryDelays[(index + 1).mod(retryDelays.size)])
                                        }
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Button(
                                    "Smart next chapters: " + downloadPolicy.smartDownloadNextChapters,
                                    onClick = {
                                        saveDownloadPolicy {
                                            it.copy(
                                                smartDownloadNextChapters = (it.smartDownloadNextChapters + 1).mod(21),
                                            )
                                        }
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Label("Native reader", wrap = true)
                                Button(
                                    "Image fit: " + if (nativeReaderSettings.fitMode == "COVER") "Crop to fill" else "Fit to page",
                                    onClick = {
                                        saveNativeReaderSettings(
                                            nativeReaderSettings.copy(
                                                fitMode = if (nativeReaderSettings.fitMode == "COVER") "CONTAIN" else "COVER",
                                            ),
                                        )
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Label("Manga and document reader settings", wrap = true)
                                Button(
                                    "Page layout: " + when (nativeReaderSettings.displayMode) {
                                        "DOUBLE_PAGE" -> "Two-page spread"
                                        "WEBTOON" -> "Webtoon / continuous"
                                        else -> "Single page"
                                    } + " · Change",
                                    onClick = {
                                        val layouts = listOf("PAGED", "DOUBLE_PAGE", "WEBTOON")
                                        val next = layouts[(layouts.indexOf(nativeReaderSettings.displayMode).coerceAtLeast(0) + 1) % layouts.size]
                                        saveNativeReaderSettings(nativeReaderSettings.copy(displayMode = next, orientationMode = "AUTO"))
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Button(
                                    "Orientation: ${nativeReaderSettings.orientationMode} · Change",
                                    onClick = {
                                        val modes = listOf("AUTO", "PORTRAIT_PAGE", "LANDSCAPE_SPREAD")
                                        val next = (modes.indexOf(nativeReaderSettings.orientationMode).coerceAtLeast(0) + 1) % modes.size
                                        saveNativeReaderSettings(nativeReaderSettings.copy(orientationMode = modes[next]))
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Switch(
                                    active = nativeReaderSettings.rightToLeft,
                                    onToggle = { enabled ->
                                        saveNativeReaderSettings(nativeReaderSettings.copy(rightToLeft = enabled))
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy &&
                                        nativeReaderDisplayMode(nativeReaderSettings) == "DOUBLE_PAGE"),
                                )
                                Label("Read pages right to left (Japanese manga)", wrap = true)
                                Button(
                                    "Palette: ${nativeReaderSettings.palette} · Change",
                                    onClick = {
                                        val values = listOf("LIGHT", "SEPIA", "DARK", "AMOLED")
                                        val next = (values.indexOf(nativeReaderSettings.palette).coerceAtLeast(0) + 1) % values.size
                                        saveNativeReaderSettings(nativeReaderSettings.copy(palette = values[next]))
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Button(
                                    "Rotation: ${nativeReaderSettings.rotationDegrees}° · Change",
                                    onClick = {
                                        val values = listOf(0, 90, 180, 270)
                                        val next = (values.indexOf(nativeReaderSettings.rotationDegrees).coerceAtLeast(0) + 1) % values.size
                                        saveNativeReaderSettings(nativeReaderSettings.copy(rotationDegrees = values[next]))
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Button(
                                    "Crop: ${nativeReaderSettings.cropPercent}% · Change",
                                    onClick = {
                                        val values = listOf(0, 5, 10, 15, 20, 25, 30, 35, 40)
                                        val next = (values.indexOf(nativeReaderSettings.cropPercent).coerceAtLeast(0) + 1) % values.size
                                        saveNativeReaderSettings(nativeReaderSettings.copy(cropPercent = values[next]))
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Label("E-Ink rendering and device refresh", wrap = true)
                                Switch(
                                    active = nativeReaderSettings.einkMode,
                                    onToggle = { enabled -> saveNativeReaderSettings(nativeReaderSettings.copy(einkMode = enabled)) },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Label("Software grayscale tone rendering", wrap = true)
                                Button(
                                    "Tone levels: ${nativeReaderSettings.einkToneLevels} · Change",
                                    onClick = {
                                        val values = listOf(2, 4, 16)
                                        val next = (values.indexOf(nativeReaderSettings.einkToneLevels).coerceAtLeast(0) + 1) % values.size
                                        saveNativeReaderSettings(nativeReaderSettings.copy(einkToneLevels = values[next], einkMode = true))
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Switch(
                                    active = nativeReaderSettings.einkFlashEnabled,
                                    onToggle = { enabled -> saveNativeReaderSettings(nativeReaderSettings.copy(einkFlashEnabled = enabled)) },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Label("Full flash requested for hardware page refresh", wrap = true)
                                Button(
                                    "Hardware waveform: ${nativeReaderSettings.einkWaveform} · Change",
                                    onClick = {
                                        val values = DesktopEInkHardwareController.supportedWaveforms.sorted()
                                        val next = (values.indexOf(nativeReaderSettings.einkWaveform).coerceAtLeast(0) + 1) % values.size
                                        saveNativeReaderSettings(nativeReaderSettings.copy(einkWaveform = values[next]))
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy && einkHardwareAvailable),
                                )
                                Switch(
                                    active = nativeReaderSettings.einkHardwareRefresh,
                                    onToggle = { enabled -> saveNativeReaderSettings(nativeReaderSettings.copy(einkHardwareRefresh = enabled)) },
                                    modifier = Modifier.sensitive(!settingsBusy && einkHardwareAvailable),
                                )
                                Label(
                                    if (einkHardwareAvailable) {
                                        "Device-specific FBInk waveform controls detected. This does not prove panel compatibility."
                                    } else {
                                        "No device-specific FBInk waveform backend was detected. Software E-Ink rendering remains available."
                                    },
                                    wrap = true,
                                )
                                Button(
                                    "Refresh current page on E-Ink hardware",
                                    onClick = ::refreshNativeEInkPage,
                                    modifier = Modifier.sensitive(
                                        einkHardwareAvailable && nativeReaderSettings.einkHardwareRefresh &&
                                            nativeReaderSourceImageBytes != null && !settingsBusy,
                                    ),
                                )
                                Label("Native tap-zone and gesture controls", wrap = true)
                                val tapActions = listOf("PREVIOUS", "NEXT", "TOGGLE_CONTROLS", "NONE")
                                Button(
                                    "Left zone: ${nativeReaderSettings.tapLeftAction} · Change",
                                    onClick = {
                                        val next = (tapActions.indexOf(nativeReaderSettings.tapLeftAction).coerceAtLeast(0) + 1) % tapActions.size
                                        saveNativeReaderSettings(nativeReaderSettings.copy(tapLeftAction = tapActions[next]))
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Button(
                                    "Center zone: ${nativeReaderSettings.tapCenterAction} · Change",
                                    onClick = {
                                        val next = (tapActions.indexOf(nativeReaderSettings.tapCenterAction).coerceAtLeast(0) + 1) % tapActions.size
                                        saveNativeReaderSettings(nativeReaderSettings.copy(tapCenterAction = tapActions[next]))
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Button(
                                    "Right zone: ${nativeReaderSettings.tapRightAction} · Change",
                                    onClick = {
                                        val next = (tapActions.indexOf(nativeReaderSettings.tapRightAction).coerceAtLeast(0) + 1) % tapActions.size
                                        saveNativeReaderSettings(nativeReaderSettings.copy(tapRightAction = tapActions[next]))
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Button(
                                    "Double-click zoom: ${nativeReaderSettings.doubleTapZoom}× · Change",
                                    onClick = {
                                        val next = if (nativeReaderSettings.doubleTapZoom >= 4f) {
                                            1.5f
                                        } else {
                                            (nativeReaderSettings.doubleTapZoom + 0.5f).coerceAtMost(4f)
                                        }
                                        saveNativeReaderSettings(nativeReaderSettings.copy(doubleTapZoom = next))
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                                Label("Light-novel typography and speech", wrap = true)
                                Button(
                                    "Novel font: ${nativeNovelReaderSettings.fontFamily} · Change",
                                    onClick = {
                                        val values = DesktopNovelReaderSettings.FONT_FAMILIES.sorted()
                                        val next = (values.indexOf(nativeNovelReaderSettings.fontFamily).coerceAtLeast(0) + 1) % values.size
                                        saveNovelReaderSettings(nativeNovelReaderSettings.copy(fontFamily = values[next]))
                                    },
                                    modifier = Modifier.sensitive(!novelSettingsBusy),
                                )
                                Button(
                                    "Novel theme: ${nativeNovelReaderSettings.theme} · Change",
                                    onClick = {
                                        val values = DesktopNovelReaderSettings.THEMES.sorted()
                                        val next = (values.indexOf(nativeNovelReaderSettings.theme).coerceAtLeast(0) + 1) % values.size
                                        saveNovelReaderSettings(nativeNovelReaderSettings.copy(theme = values[next]))
                                    },
                                    modifier = Modifier.sensitive(!novelSettingsBusy),
                                )
                                Label(
                                    if (speechAvailable) "Text-to-speech engine detected."
                                    else "Text-to-speech is not available. Install espeak-ng or espeak.",
                                    wrap = true,
                                )
                                Button(
                                    "Speech speed: ${speechSpeed} WPM · Change",
                                    onClick = {
                                        speechSpeed = if (speechSpeed >= DesktopSpeechService.MAX_SPEED) {
                                            DesktopSpeechService.MIN_SPEED
                                        } else {
                                            (speechSpeed + 25).coerceAtMost(DesktopSpeechService.MAX_SPEED)
                                        }
                                    },
                                    modifier = Modifier.sensitive(speechAvailable),
                                )
                                Button(
                                    "Reset native reader preferences",
                                    onClick = {
                                        saveNativeReaderSettings(DesktopReaderSettings())
                                        saveNovelReaderSettings(DesktopNovelReaderSettings())
                                    },
                                    modifier = Modifier.sensitive(!settingsBusy && !novelSettingsBusy),
                                )
                                Label("Desktop display diagnostics", wrap = true)
                                displayDiagnostics.forEach { diagnostic -> Label(diagnostic, wrap = true) }
                                Button(
                                    "Refresh display diagnostics",
                                    onClick = ::refreshDisplayDiagnostics,
                                    modifier = Modifier.sensitive(!settingsBusy),
                                )
                            }
                            settingsError?.let { Label(it, wrap = true) }
                        }
                        NativeSection.SOURCE_AUTH -> {
                            Label("Source authentication", wrap = true)
                            Label(
                                "Configure cookies, custom HTTP headers, and parser settings for sources you are permitted to access. Kon does not solve CAPTCHAs or browser challenges automatically.",
                                wrap = true,
                            )
                            Button(
                                if (sourceAuthNovelTab) "Source type: Light novels · Switch to manga"
                                else "Source type: Manga · Switch to light novels",
                                onClick = {
                                    sourceAuthNovelTab = !sourceAuthNovelTab
                                    sourceAuthLoaded = false
                                    sourceAuthHeaderValues = emptyMap()
                                    sourceAuthHeaderName = ""
                                    sourceAuthHeaderValue = ""
                                    sourceAuthCookieHeader = ""
                                    sourceAuthParserConfigKeys = emptyList()
                                    sourceAuthConfigValues = emptyMap()
                                    sourceAuthMessage = null
                                    sourceAuthError = null
                                },
                                modifier = Modifier.sensitive(!sourceAuthBusy),
                            )
                            val chosenName = if (sourceAuthNovelTab) {
                                selectedAuthNovelSource?.name
                            } else {
                                selectedAuthMangaSource?.title
                            }
                            Button(
                                "Selected source: " + (chosenName ?: "No source") + " · Next",
                                onClick = {
                                    if (sourceAuthNovelTab && novelService.sources.isNotEmpty()) {
                                        selectedAuthNovelSourceIndex =
                                            (selectedAuthNovelSourceIndex + 1) % novelService.sources.size
                                    } else if (!sourceAuthNovelTab && mangaSources.isNotEmpty()) {
                                        selectedAuthMangaSourceIndex =
                                            (selectedAuthMangaSourceIndex + 1) % mangaSources.size
                                    }
                                },
                                modifier = Modifier.sensitive(!sourceAuthBusy),
                            )
                            if (sourceAuthLoaded) {
                                Label(
                                    if (sourceAuthPersisted) "Credentials persisted in Linux Secret Service"
                                    else "Session available for this run only",
                                    wrap = true,
                                )
                                if (!sourceAuthNovelTab) {
                                    val domainDefault = sourceAuthParserConfigKeys
                                        .filterIsInstance<ConfigKey.Domain>().firstOrNull()?.defaultValue
                                    val userAgentDefault = sourceAuthParserConfigKeys
                                        .filterIsInstance<ConfigKey.UserAgent>().firstOrNull()?.defaultValue
                                    Entry(
                                        text = sourceAuthDomain,
                                        onTextChange = { sourceAuthDomain = it.take(256) },
                                        placeholderText = "Source domain or mirror" +
                                            (domainDefault?.let { " (default: $it)" } ?: " (optional)"),
                                    )
                                    Entry(
                                        text = sourceAuthUserAgent,
                                        onTextChange = { sourceAuthUserAgent = it.take(8_192) },
                                        placeholderText = "Custom user agent" +
                                            (userAgentDefault?.let { " (default: $it)" } ?: " (optional)"),
                                    )
                                    if (sourceAuthParserConfigKeys.isNotEmpty()) {
                                        Label("Advanced parser options", wrap = true)
                                        Label(
                                            "Values are stored per source and read by new parser instances. Unsupported challenge bypass remains disabled.",
                                            wrap = true,
                                        )
                                        sourceAuthParserConfigKeys.forEach { key ->
                                            when (key) {
                                                is ConfigKey.Domain,
                                                is ConfigKey.UserAgent -> Unit
                                                is ConfigKey.ShowSuspiciousContent -> {
                                                    Label("Show suspicious content", wrap = true)
                                                    Switch(
                                                        active = sourceAuthConfigValues[key.key]?.toBooleanStrictOrNull() ?: key.defaultValue,
                                                        onToggle = { enabled -> saveParserSourceOption(key.key, enabled.toString()) },
                                                        modifier = Modifier.sensitive(!sourceAuthBusy),
                                                    )
                                                }
                                                is ConfigKey.SplitByTranslations -> {
                                                    Label("Split listings by translations", wrap = true)
                                                    Switch(
                                                        active = sourceAuthConfigValues[key.key]?.toBooleanStrictOrNull() ?: key.defaultValue,
                                                        onToggle = { enabled -> saveParserSourceOption(key.key, enabled.toString()) },
                                                        modifier = Modifier.sensitive(!sourceAuthBusy),
                                                    )
                                                }
                                                is ConfigKey.PreferredImageServer -> {
                                                    val presets = key.presetValues.entries.toList()
                                                    val selectedValue = sourceAuthConfigValues[key.key] ?: key.defaultValue.orEmpty()
                                                    val selectedIndex = presets.indexOfFirst { it.key.orEmpty() == selectedValue }.coerceAtLeast(0)
                                                    val selectedLabel = presets.getOrNull(selectedIndex)?.value
                                                        ?: "Automatic image server"
                                                    Button(
                                                        "Preferred image server: ${selectedLabel} · Change",
                                                        onClick = {
                                                            if (presets.isNotEmpty()) {
                                                                val next = (selectedIndex + 1) % presets.size
                                                                saveParserSourceOption(key.key, presets[next].key.orEmpty())
                                                            }
                                                        },
                                                        modifier = Modifier.sensitive(!sourceAuthBusy && presets.isNotEmpty()),
                                                    )
                                                }
                                                is ConfigKey.DisableUpdateChecking -> {
                                                    Label("Disable background update checks · Manual browsing remains available.", wrap = true)
                                                    Switch(
                                                        active = sourceAuthConfigValues[key.key]?.toBooleanStrictOrNull() ?: key.defaultValue,
                                                        onToggle = { enabled -> saveParserSourceOption(key.key, enabled.toString()) },
                                                        modifier = Modifier.sensitive(!sourceAuthBusy),
                                                    )
                                                }
                                                is ConfigKey.InterceptCloudflare -> {
                                                    Label(
                                                        "Automated Cloudflare/CAPTCHA interception is not supported. Complete browser challenges manually, then import permitted cookies.",
                                                        wrap = true,
                                                    )
                                                }
                                            }
                                        }
                                        Button(
                                            "Reset parser settings to source defaults",
                                            onClick = ::resetParserSourceOptions,
                                            modifier = Modifier.sensitive(!sourceAuthBusy),
                                        )
                                    } else {
                                        Label("This parser has no advanced configuration options.", wrap = true)
                                    }
                                }
                                Label("Custom HTTP headers", wrap = true)
                                if (sourceAuthHeaderValues.isEmpty()) {
                                    Label("No custom headers are configured.", wrap = true)
                                } else {
                                    sourceAuthHeaderValues.toSortedMap(String.CASE_INSENSITIVE_ORDER).forEach { (name, value) ->
                                        VerticalBox(spacing = 4) {
                                            Label(name + ": " + value, wrap = true)
                                            Button(
                                                "Remove " + name,
                                                onClick = {
                                                    sourceAuthHeaderValues = sourceAuthHeaderValues
                                                        .filterKeys { !it.equals(name, ignoreCase = true) }
                                            }
                                            )
                                        }
                                    }
                                }
                                Entry(
                                    text = sourceAuthHeaderName,
                                    onTextChange = { sourceAuthHeaderName = it.take(120) },
                                    placeholderText = "Header name",
                                )
                                Entry(
                                    text = sourceAuthHeaderValue,
                                    onTextChange = { sourceAuthHeaderValue = it.take(8_192) },
                                    placeholderText = "Header value",
                                )
                                Button(
                                    "Add / replace HTTP header",
                                    onClick = {
                                        val name = sourceAuthHeaderName.trim()
                                        val value = sourceAuthHeaderValue.trim()
                                        if (name.isBlank() || value.isBlank() ||
                                            name.any { it.isWhitespace() || it == ':' || it.isISOControl() } ||
                                            value.any { it == '\r' || it == '\n' }
                                        ) {
                                            sourceAuthError = "Enter a valid one-line HTTP header name and value."
                                        } else if (name.equals("Cookie", ignoreCase = true) ||
                                            name.equals("Host", ignoreCase = true)
                                        ) {
                                            sourceAuthError = "Cookies have a dedicated field; the Host header is managed by Kon."
                                        } else {
                                            sourceAuthHeaderValues = sourceAuthHeaderValues
                                                .filterKeys { !it.equals(name, ignoreCase = true) } + (name to value)
                                            sourceAuthHeaderName = ""
                                            sourceAuthHeaderValue = ""
                                            sourceAuthError = null
                                        }
                                    },
                                    modifier = Modifier.sensitive(!sourceAuthBusy),
                                )
                                Label("Cookie header", wrap = true)
                                Entry(
                                    text = sourceAuthCookieHeader,
                                    onTextChange = { sourceAuthCookieHeader = it.take(32_768) },
                                    placeholderText = "session=…; cf_clearance=…",
                                )
                                Button("Save source session", onClick = ::saveSourceAuthentication, modifier = Modifier.sensitive(!sourceAuthBusy))
                                Button("Open source in browser", onClick = ::openSourceInBrowser, modifier = Modifier.sensitive(!sourceAuthBusy))
                                Button("Import Netscape cookies.txt", onClick = ::importSourceCookies, modifier = Modifier.sensitive(!sourceAuthBusy))
                                Button("Test source authentication", onClick = ::testSourceAuthentication, modifier = Modifier.sensitive(!sourceAuthBusy))
                                Button("Clear saved credentials", onClick = ::clearSourceAuthentication, modifier = Modifier.sensitive(!sourceAuthBusy))
                            } else {
                                Label(
                                    if (sourceAuthBusy) "Loading source session from the OS keyring…"
                                    else "Choose a source to load its session settings.",
                                    wrap = true,
                                )
                            }
                            sourceAuthMessage?.let { Label(it, wrap = true) }
                            sourceAuthError?.let { Label(it, wrap = true) }
                        }
                        else -> {
                            Label(section.description, wrap = true)
                            Label(
                                "This area is being migrated to the native GTK workspace. " +
                                    "Its existing implementation is still available in the compatibility workspace.",
                                wrap = true,
                            )
                            Button(
                                label = "Open " + section.title + " in the full workspace",
                                onClick = { openLegacyWorkspace() },
                            )
                        }
                            }
                        }
                    }
                    Label(message, wrap = true)
                }
            }
        },
    )
}

/**
 * Opens the retained Compose compatibility workspace from an installed package, AppImage,
 * portable application image, or the Gradle development runtime.
 */
private fun startLegacyWorkspace(vararg arguments: String) {
    val launcher = findKonLauncher()
    val command = when {
        launcher != null -> listOf(launcher.toString())
        else -> {
            val java = Path.of(System.getProperty("java.home"), "bin", "java")
            val classPath = System.getProperty("java.class.path").orEmpty()
            require(Files.isExecutable(java) && classPath.isNotBlank()) {
                "Could not locate Kon's launcher or the current JVM classpath."
            }
            listOf(java.toString(), "-cp", classPath, "io.github.landwarderer.kon.desktop.MainKt")
        }
    }
    ProcessBuilder(command + listOf("--legacy-ui") + arguments)
        .redirectInput(ProcessBuilder.Redirect.DISCARD)
        .start()
}

private fun findKonLauncher(): Path? {
    val candidates = buildList {
        System.getenv("APPIMAGE")?.takeIf(String::isNotBlank)?.let { add(Path.of(it)) }
        System.getenv("APPDIR")?.takeIf(String::isNotBlank)?.let { add(Path.of(it).resolve("AppRun")) }
        System.getProperty("jpackage.app-path")?.takeIf(String::isNotBlank)?.let { add(Path.of(it)) }
        Path.of(System.getProperty("java.home")).parent?.parent?.resolve("bin/kon")?.let(::add)
        add(Path.of("/opt/kon/bin/kon"))
        // Preserve compatibility with installations made before the Kon rename.
        add(Path.of("/opt/futon/bin/futon"))
        add(Path.of("/usr/bin/futon"))
    }
    candidates.firstOrNull { Files.isRegularFile(it) && Files.isExecutable(it) }?.let {
        return it.toAbsolutePath().normalize()
    }
    return runCatching {
        val process = ProcessBuilder("sh", "-lc", "command -v kon || command -v futon")
            .redirectErrorStream(true)
            .start()
        if (!process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS) || process.exitValue() != 0) {
            process.destroyForcibly()
            null
        } else {
            process.inputStream.bufferedReader().use { reader ->
                reader.readText().trim().takeIf(String::isNotBlank)?.let(Path::of)
            }
        }
    }.getOrNull()
}
