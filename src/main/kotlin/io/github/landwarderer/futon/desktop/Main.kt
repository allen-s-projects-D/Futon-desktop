package io.github.landwarderer.futon.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.landwarderer.futon.desktop.data.DesktopLibraryCategory
import io.github.landwarderer.futon.desktop.data.DesktopLibraryItem
import io.github.landwarderer.futon.desktop.download.DesktopDownloadManager
import io.github.landwarderer.futon.desktop.download.DesktopDownloadItem
import io.github.landwarderer.futon.desktop.download.DesktopDownloadStatus
import io.github.landwarderer.futon.desktop.download.DesktopDownloadPolicy
import io.github.landwarderer.futon.desktop.download.DesktopBackgroundServiceStatus
import io.github.landwarderer.futon.desktop.download.DesktopDownloadPolicyStore
import io.github.landwarderer.futon.desktop.download.DesktopBackgroundServiceInstaller
import io.github.landwarderer.futon.desktop.download.DesktopBackgroundDownloadWorker
import io.github.landwarderer.futon.desktop.data.DesktopLibraryStore
import io.github.landwarderer.futon.desktop.media.DesktopMediaService
import io.github.landwarderer.futon.desktop.novel.DesktopNovel
import io.github.landwarderer.futon.desktop.novel.DesktopNovelChapter
import io.github.landwarderer.futon.desktop.novel.DesktopNovelDetails
import io.github.landwarderer.futon.desktop.novel.DesktopNovelFilterOptions
import io.github.landwarderer.futon.desktop.novel.DesktopNovelSearchOptions
import io.github.landwarderer.futon.desktop.novel.DesktopNovelSortOrder
import io.github.landwarderer.futon.desktop.novel.DesktopNovelService
import io.github.landwarderer.futon.desktop.novel.download.DesktopNovelDownloadManager
import io.github.landwarderer.futon.desktop.novel.download.DesktopNovelDownloadItem
import io.github.landwarderer.futon.desktop.novel.download.DesktopNovelDownloadStatus
import io.github.landwarderer.futon.desktop.platform.DesktopMangaLoaderContext
import io.github.landwarderer.futon.desktop.platform.DesktopFileDialogs
import io.github.landwarderer.futon.desktop.platform.LinuxDesktopDisplayDiagnostics
import io.github.landwarderer.futon.desktop.platform.LinuxXdgDesktopPortal
import io.github.landwarderer.futon.desktop.platform.DesktopDeepLinks
import io.github.landwarderer.futon.desktop.reader.DesktopReaderSettings
import io.github.landwarderer.futon.desktop.reader.DesktopReaderSettingsStore
import io.github.landwarderer.futon.desktop.reader.DesktopEInkRenderer
import io.github.landwarderer.futon.desktop.reader.DesktopEInkHardwareController
import io.github.landwarderer.futon.desktop.reader.DesktopNovelReaderSettings
import io.github.landwarderer.futon.desktop.reader.DesktopNovelReaderSettingsStore
import io.github.landwarderer.futon.desktop.sync.DesktopSyncRepository
import io.github.landwarderer.futon.desktop.sync.DesktopConflictResolution
import io.github.landwarderer.futon.desktop.sync.DesktopSyncState
import io.github.landwarderer.futon.desktop.sync.DesktopSyncedManga
import io.github.landwarderer.futon.desktop.sync.DesktopSyncedBookmark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.distinctUntilChanged
import okhttp3.Request
import org.koitharu.kotatsu.parsers.MangaParser
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaListFilter
import org.koitharu.kotatsu.parsers.model.MangaPage
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import org.koitharu.kotatsu.parsers.model.SortOrder
import org.koitharu.kotatsu.parsers.config.ConfigKey
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import io.github.landwarderer.futon.desktop.source.FirefoxCookieImporter
import io.github.landwarderer.futon.desktop.source.FirefoxCookieProfile
import io.github.landwarderer.futon.desktop.source.ChromiumCookieImporter
import io.github.landwarderer.futon.desktop.source.ChromiumCookieProfile
import io.github.landwarderer.futon.desktop.source.NetscapeCookieImporter
import io.github.landwarderer.futon.desktop.source.SafariCookieImporter
import io.github.landwarderer.futon.desktop.source.DesktopSourceChallengeDetector
import java.io.IOException
import java.awt.Desktop
import java.io.ByteArrayInputStream
import java.net.URL
import java.net.URI
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import javax.imageio.ImageIO
import io.github.landwarderer.futon.desktop.media.DesktopImageDecoder

private val Onyx = Color(0xFF171716)
private val Panel = Color(0xFF22211F)
private val PanelRaised = Color(0xFF2B2925)
private val Gold = Color(0xFFD7B16D)
private val Muted = Color(0xFFB8B1A5)
private val AppScheme: ColorScheme = darkColorScheme(
    primary = Gold,
    onPrimary = Color(0xFF20170B),
    secondary = Color(0xFFC49651),
    background = Onyx,
    onBackground = Color(0xFFF3F0E9),
    surface = Panel,
    onSurface = Color(0xFFF3F0E9),
    surfaceVariant = PanelRaised,
    onSurfaceVariant = Muted,
)

private enum class ReaderDisplayMode(val label: String) {
    PAGED("Paged"),
    DOUBLE_PAGE("Two-page"),
    WEBTOON("Webtoon"),
}

private enum class ReaderPalette(val label: String) {
    LIGHT("Light"),
    SEPIA("Sepia"),
    DARK("Dark"),
    AMOLED("AMOLED"),
}

private enum class ReaderFitMode(val label: String) {
    CONTAIN("Fit"),
    COVER("Crop to fill"),
    FILL_WIDTH("Fit width"),
    FILL_HEIGHT("Fit height"),
}

private enum class ReaderOrientationMode(val label: String) {
    AUTO("Automatic"),
    PORTRAIT_PAGE("Single-page layout"),
    LANDSCAPE_SPREAD("Two-page spread"),
}

private enum class ReaderTapAction(val label: String) {
    PREVIOUS("Previous page"),
    NEXT("Next page"),
    TOGGLE_CONTROLS("Toggle controls"),
    NONE("No action"),
}

private data class ReaderPageContent(val image: ImageBitmap? = null, val text: String? = null)

private enum class Destination(val label: String) {
    Home("Home"),
    Explore("Discover"),
    Novels("Light novels"),
    Sources("Source authentication"),
    Extensions("Extensions"),
    Tracking("Tracking"),
    Library("Library"),
    Downloads("Downloads"),
    History("History"),
    Bookmarks("Bookmarks"),
    Sync("Phone sync"),
    Settings("Settings"),
    Details("Manga details"),
    Reader("Reader"),
}

fun main(args: Array<String>) {
    if (args.contains("--diagnostics")) {
        printDesktopDiagnostics()
        return
    }
    if (args.contains("--version") || args.contains("-V")) {
        println("Futon Desktop 10.0.0")
        return
    }
    if (args.contains("--help") || args.contains("-h")) {
        println("Futon Desktop 10.0.0")
        println("Usage: futon [--version] [--help] [--diagnostics] [--background-download-worker] [--legacy-ui] [--gtk-smoke-test] [--gtk-url-smoke-test] [--import-file] [FILE|file://URI|futon://LINK...]")
        return
    }
    if (args.contains("--background-download-worker")) {
        DesktopBackgroundDownloadWorker.run()
        return
    }
    val launchRequest = DesktopDeepLinks.fromArguments(args)
    if (args.contains("--legacy-ui") || !System.getProperty("os.name", "").contains("linux", ignoreCase = true)) {
        runLegacyComposeDesktop(launchRequest)
    } else {
        runGtkNativeApplication(args, launchRequest)
    }
}

private fun runLegacyComposeDesktop(launchRequest: io.github.landwarderer.futon.desktop.platform.DesktopLaunchRequest) {
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "Futon",
            state = rememberWindowState(width = 1440.dp, height = 940.dp),
        ) {
            FutonDesktopApp(
                initialFiles = launchRequest.filesToOpen,
                openFileDialogOnLaunch = launchRequest.openFileDialog,
                openLibraryItemId = launchRequest.libraryItemId,
            )
        }
    }
}

private fun printDesktopDiagnostics() {
    val home = Path.of(System.getProperty("user.home"))
    val dataHome = System.getenv("XDG_DATA_HOME")
        ?.takeIf { it.isNotBlank() }
        ?.let(Path::of)
        ?: home.resolve(".local/share")
    val dataDirectory = dataHome.resolve("futon")
    val javaVersion = System.getProperty("java.version")
    val architecture = System.getProperty("os.arch")
    val osName = System.getProperty("os.name")
    val graphicsAvailable = runCatching { !java.awt.GraphicsEnvironment.isHeadless() }.getOrDefault(false)
    val ffmpeg = findExecutable("ffmpeg")
    val einkHardwareAvailable = DesktopEInkHardwareController.isAvailable()
    val secretTool = findExecutable("secret-tool")
    val systemctl = findExecutable("systemctl")
    val formats = runCatching {
        ImageIO.scanForPlugins()
        ImageIO.getReaderFileSuffixes().map(String::lowercase).distinct().sorted()
    }.getOrDefault(emptyList())
    val writable = runCatching {
        Files.createDirectories(dataDirectory)
        val probe = Files.createTempFile(dataDirectory, ".futon-diagnostics-", ".tmp")
        Files.deleteIfExists(probe)
        true
    }.getOrDefault(false)
    val systemdUserManager = systemctl != null &&
        runDiagnosticProcess(listOf(systemctl, "--user", "show-environment")) != null
    val lingering = if (systemdUserManager) {
        runDiagnosticProcess(listOf("loginctl", "show-user", "--property=Linger", "--value"))?.trim() == "yes"
    } else {
        false
    }
    println("Futon Desktop diagnostics")
    println("Operating system: $osName")
    println("Architecture: $architecture")
    println("Java runtime: $javaVersion")
    println("Application data: $dataDirectory (${if (writable) "writable" else "NOT WRITABLE"})")
    println("Graphics session: ${if (graphicsAvailable) "available" else "headless or unavailable"}")
    println("ImageIO reader suffixes: ${formats.joinToString(", ").ifBlank { "none discovered" }}")
    println("AVIF reader: ${if ("avif" in formats) "available" else "unavailable"}")
    println("WebP reader: ${if ("webp" in formats) "available" else "unavailable"}")
    println("HEIC/HEIF reader: ${if ("heic" in formats || "heif" in formats) "available" else "unavailable"}")
    println("JPEG XL reader: ${if ("jxl" in formats) "available" else "unavailable"}")
    println("FFmpeg fallback: ${ffmpeg ?: "not installed"}")
    println("FFmpeg HEIC/JXL fallback: ${ffmpeg ?: "not installed"}")
    println(
        "E-Ink hardware refresh: " +
            if (einkHardwareAvailable) "FBInk waveform control available" else "device-specific FBInk unavailable",
    )
    println("Secret Service CLI: ${secretTool ?: "not installed"}")
    println("systemd user manager: ${if (systemdUserManager) "available" else "unavailable"}")
    println("systemd lingering: ${if (lingering) "enabled" else "not enabled or unavailable"}")
    println(
        "Display variables: DISPLAY=${System.getenv("DISPLAY").orEmpty().ifBlank { "(unset)" }}; " +
            "WAYLAND_DISPLAY=${System.getenv("WAYLAND_DISPLAY").orEmpty().ifBlank { "(unset)" }}",
    )
    println("XDG file chooser portal: ${if (LinuxXdgDesktopPortal.isAvailable()) "available" else "unavailable"}")
    LinuxDesktopDisplayDiagnostics.describe().forEach(::println)
}

private fun findExecutable(name: String): String? =
    runDiagnosticProcess(listOf("sh", "-lc", "command -v " + name))?.trim()?.takeIf { it.isNotBlank() }

private fun runDiagnosticProcess(command: List<String>): String? = runCatching {
    val process = ProcessBuilder(command).redirectErrorStream(true).start()
    if (!process.waitFor(4, java.util.concurrent.TimeUnit.SECONDS)) {
        process.destroyForcibly()
        null
    } else {
        val output = process.inputStream.bufferedReader().use { it.readText() }
        if (process.exitValue() == 0) output else null
    }
}.getOrNull()

@Composable
private fun FutonDesktopApp(
    initialFiles: List<Path> = emptyList(),
    openFileDialogOnLaunch: Boolean = false,
    openLibraryItemId: String? = null,
) {
    val parserContext = remember { DesktopMangaLoaderContext() }
    val novelService = remember { DesktopNovelService(parserContext.httpClient, parserContext.sourceSessions) }
    val libraryStore = remember { DesktopLibraryStore() }
    val readerSettingsStore = remember { DesktopReaderSettingsStore() }
    val readerSettingsLoad = remember { runCatching { readerSettingsStore.load() } }
    val savedReaderSettings = readerSettingsLoad.getOrDefault(DesktopReaderSettings())
    val novelReaderSettingsStore = remember { DesktopNovelReaderSettingsStore() }
    val novelReaderSettingsLoad = remember { runCatching { novelReaderSettingsStore.load() } }
    val savedNovelReaderSettings = novelReaderSettingsLoad.getOrDefault(DesktopNovelReaderSettings())
    val downloadPolicyStore = remember { DesktopDownloadPolicyStore() }
    val downloadPolicyLoad = remember { runCatching { downloadPolicyStore.load() } }
    val savedDownloadPolicy = downloadPolicyLoad.getOrDefault(DesktopDownloadPolicy())
    val novelDownloadManager = remember {
        DesktopNovelDownloadManager(novelService, libraryStore, policyStore = downloadPolicyStore)
    }
    val novelDownloadTasks by novelDownloadManager.state.collectAsState()
    val speechService = remember { io.github.landwarderer.futon.desktop.reader.DesktopSpeechService() }
    val speechAvailable = remember { speechService.availableEngine() != null }
    val syncRepository = remember { DesktopSyncRepository() }
    val scrobblingManager = remember { io.github.landwarderer.futon.desktop.tracking.DesktopScrobblingManager(httpClient = parserContext.httpClient) }
    val trackingUsers by scrobblingManager.state.collectAsState()
    val downloadManager = remember {
        DesktopDownloadManager(parserContext, libraryStore, policyStore = downloadPolicyStore)
    }
    val extensionManager = remember { io.github.landwarderer.futon.desktop.extensions.DesktopExtensionManager() }
    val installedExtensions by extensionManager.state.collectAsState()
    val extensionRepositoryManager = remember {
        io.github.landwarderer.futon.desktop.extensions.DesktopExtensionRepositoryManager()
    }
    val extensionRepositoryState by extensionRepositoryManager.state.collectAsState()
    val downloadQueue by downloadManager.state.collectAsState()
    DisposableEffect(downloadManager, extensionManager, novelDownloadManager, speechService) {
        onDispose {
            downloadManager.close()
            extensionManager.close()
            novelDownloadManager.close()
            speechService.close()
        }
    }
    val scope = rememberCoroutineScope()
    val syncState by syncRepository.state.collectAsState()

    val sources = remember(parserContext) {
        parserContext.parsers.sources.filterNot { it.isBroken }.sortedBy { it.title.lowercase() }
    }
    var selectedSource by remember { mutableStateOf(sources.firstOrNull()) }
    var destination by remember { mutableStateOf(Destination.Home) }
    var library by remember { mutableStateOf(runCatching { libraryStore.load() }.getOrDefault(emptyList())) }
    var libraryCategories by remember {
        mutableStateOf(runCatching { libraryStore.categories() }.getOrDefault(emptyList()))
    }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<Manga>>(emptyList()) }
    var selectedManga by remember { mutableStateOf<Manga?>(null) }
    var selectedParser by remember { mutableStateOf<MangaParser?>(null) }
    var selectedChapter by remember { mutableStateOf<MangaChapter?>(null) }
    var remotePages by remember { mutableStateOf<List<MangaPage>>(emptyList()) }
    var remotePageUrls by remember { mutableStateOf<List<String>>(emptyList()) }
    var localReaderItem by remember { mutableStateOf<DesktopLibraryItem?>(null) }
    var readerPageIndex by remember { mutableStateOf(0) }
    var readerImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var readerNextImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var readerText by remember { mutableStateOf<String?>(null) }
    var readerNextText by remember { mutableStateOf<String?>(null) }
    var readerDisplayMode by remember {
        mutableStateOf(runCatching { ReaderDisplayMode.valueOf(savedReaderSettings.displayMode) }.getOrDefault(ReaderDisplayMode.PAGED))
    }
    var readerRightToLeft by remember { mutableStateOf(savedReaderSettings.rightToLeft) }
    var novelReaderSettings by remember { mutableStateOf(savedNovelReaderSettings) }
    var downloadPolicy by remember { mutableStateOf(savedDownloadPolicy) }
    var backgroundServiceInstalled by remember { mutableStateOf(false) }
    var backgroundServiceStatus by remember { mutableStateOf<DesktopBackgroundServiceStatus?>(null) }
    var backgroundServiceMessage by remember { mutableStateOf<String?>(null) }
    var smartDownloadTriggered by remember { mutableStateOf(emptySet<String>()) }
    var readerPalette by remember {
        mutableStateOf(runCatching { ReaderPalette.valueOf(savedReaderSettings.palette) }.getOrDefault(ReaderPalette.DARK))
    }
    var readerFitMode by remember {
        mutableStateOf(runCatching { ReaderFitMode.valueOf(savedReaderSettings.fitMode) }.getOrDefault(ReaderFitMode.CONTAIN))
    }
    var readerOrientationMode by remember {
        mutableStateOf(runCatching { ReaderOrientationMode.valueOf(savedReaderSettings.orientationMode) }.getOrDefault(ReaderOrientationMode.AUTO))
    }
    var readerRotationDegrees by remember { mutableStateOf(savedReaderSettings.rotationDegrees) }
    var readerEinkMode by remember { mutableStateOf(savedReaderSettings.einkMode) }
    var readerEinkToneLevels by remember { mutableStateOf(savedReaderSettings.einkToneLevels) }
    var readerEinkFlashEnabled by remember { mutableStateOf(savedReaderSettings.einkFlashEnabled) }
    var readerEinkFlashColor by remember {
        mutableStateOf(runCatching { savedReaderSettings.einkFlashColor }.getOrDefault("WHITE"))
    }
    var readerEinkHardwareRefresh by remember { mutableStateOf(savedReaderSettings.einkHardwareRefresh) }
    var readerEinkWaveform by remember { mutableStateOf(savedReaderSettings.einkWaveform) }
    var readerEinkHardwareAvailable by remember { mutableStateOf(false) }
    var readerCropPercent by remember { mutableStateOf(savedReaderSettings.cropPercent) }
    var readerTapLeftAction by remember {
        mutableStateOf(runCatching { ReaderTapAction.valueOf(savedReaderSettings.tapLeftAction) }.getOrDefault(ReaderTapAction.PREVIOUS))
    }
    var readerTapCenterAction by remember {
        mutableStateOf(runCatching { ReaderTapAction.valueOf(savedReaderSettings.tapCenterAction) }.getOrDefault(ReaderTapAction.TOGGLE_CONTROLS))
    }
    var readerTapRightAction by remember {
        mutableStateOf(runCatching { ReaderTapAction.valueOf(savedReaderSettings.tapRightAction) }.getOrDefault(ReaderTapAction.NEXT))
    }
    var readerDoubleTapZoom by remember { mutableStateOf(savedReaderSettings.doubleTapZoom) }
    var readerLoading by remember { mutableStateOf(false) }
    var searchLoading by remember { mutableStateOf(false) }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var readerSettingsLoadError by remember {
        mutableStateOf(readerSettingsLoad.exceptionOrNull()?.message)
    }
    var novelReaderSettingsLoadError by remember {
        mutableStateOf(novelReaderSettingsLoad.exceptionOrNull()?.message)
    }
    var downloadPolicyLoadError by remember {
        mutableStateOf(downloadPolicyLoad.exceptionOrNull()?.message)
    }
    var sourceTestRunning by remember { mutableStateOf(false) }
    var sourceTestMessage by remember { mutableStateOf<String?>(null) }
    var pendingOfflineNovel by remember { mutableStateOf<DesktopNovelDownloadItem?>(null) }

    LaunchedEffect(Unit) {
        readerEinkHardwareAvailable = withContext(Dispatchers.IO) {
            DesktopEInkHardwareController.isAvailable()
        }
    }

    LaunchedEffect(Unit) {
        val status = withContext(Dispatchers.IO) { DesktopBackgroundServiceInstaller.status() }
        backgroundServiceStatus = status
        backgroundServiceInstalled = status.installed
    }

    fun refreshLibrary() {
        library = runCatching { libraryStore.load() }.getOrElse {
            errorMessage = it.message ?: "Unable to read the local library."
            emptyList()
        }
        libraryCategories = runCatching { libraryStore.categories() }.getOrElse {
            errorMessage = it.message ?: "Unable to read local library categories."
            emptyList()
        }
    }

    fun refreshCategoriesFromSync() {
        if (!syncState.enabled || !syncState.signedIn) return
        runCatching { libraryStore.replaceCategories(syncRepository.syncedCategories()) }
            .onFailure { errorMessage = it.message ?: "Unable to refresh synchronized categories." }
        libraryCategories = runCatching { libraryStore.categories() }.getOrDefault(emptyList())
    }

    fun mergeLibraryIntoPhoneVault() {
        if (syncState.enabled && syncState.signedIn && !syncState.isSyncing) {
            syncRepository.mergeLocalLibrary(libraryStore.load(), libraryStore.categories(), libraryStore.deletedCategorySyncIds())
        }
    }

    LaunchedEffect(
        readerDisplayMode,
        readerRightToLeft,
        readerPalette,
        readerFitMode,
        readerOrientationMode,
        readerRotationDegrees,
        readerEinkMode,
        readerEinkToneLevels,
        readerEinkFlashEnabled,
        readerEinkFlashColor,
        readerEinkHardwareRefresh,
        readerEinkWaveform,
        readerCropPercent,
        readerTapLeftAction,
        readerTapCenterAction,
        readerTapRightAction,
        readerDoubleTapZoom,
        readerSettingsLoadError,
    ) {
        if (readerSettingsLoadError != null) return@LaunchedEffect
        readerSettingsStore.save(
            DesktopReaderSettings(
                displayMode = readerDisplayMode.name,
                rightToLeft = readerRightToLeft,
                palette = readerPalette.name,
                fitMode = readerFitMode.name,
                orientationMode = readerOrientationMode.name,
                rotationDegrees = readerRotationDegrees,
                einkMode = readerEinkMode,
                einkToneLevels = readerEinkToneLevels,
                einkFlashEnabled = readerEinkFlashEnabled,
                einkFlashColor = readerEinkFlashColor,
                einkHardwareRefresh = readerEinkHardwareRefresh,
                einkWaveform = readerEinkWaveform,
                cropPercent = readerCropPercent,
                tapLeftAction = readerTapLeftAction.name,
                tapCenterAction = readerTapCenterAction.name,
                tapRightAction = readerTapRightAction.name,
                doubleTapZoom = readerDoubleTapZoom,
            ),
        )
    }

    LaunchedEffect(downloadPolicy, downloadPolicyLoadError) {
        if (downloadPolicyLoadError != null) return@LaunchedEffect
        runCatching { downloadPolicyStore.save(downloadPolicy.validated()) }
            .onFailure {
                downloadPolicyLoadError = it.message ?: "Unable to save download policy."
                errorMessage = downloadPolicyLoadError
            }
    }

    LaunchedEffect(novelReaderSettings, novelReaderSettingsLoadError) {
        if (novelReaderSettingsLoadError != null) return@LaunchedEffect
        runCatching { novelReaderSettingsStore.save(novelReaderSettings.validated()) }
            .onFailure {
                novelReaderSettingsLoadError = it.message ?: "Unable to save light-novel reader preferences."
                errorMessage = novelReaderSettingsLoadError
            }
    }

    LaunchedEffect(downloadPolicyLoadError, novelReaderSettingsLoadError) {
        listOfNotNull(downloadPolicyLoadError, novelReaderSettingsLoadError).firstOrNull()?.let {
            errorMessage = it + " Change a setting to replace the invalid saved file."
        }
    }

    LaunchedEffect(syncState.enabled) {
        if (!syncState.enabled || syncState.signedIn) return@LaunchedEffect
        try {
            if (syncRepository.restoreRememberedSession()) {
                syncRepository.mergeLocalLibrary(libraryStore.load(), libraryStore.categories(), libraryStore.deletedCategorySyncIds())
                refreshLibrary()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            errorMessage = error.message ?: "Unable to restore the saved phone-sync session."
        }
    }

    LaunchedEffect(syncState.signedIn, syncState.autoSyncEnabled) {
        if (!syncState.signedIn || !syncState.autoSyncEnabled) return@LaunchedEffect
        while (true) {
            delay(AUTO_SYNC_INTERVAL_MS)
            if (syncRepository.state.value.isSyncing) continue
            try {
                val pendingCategoryDeletes = libraryStore.deletedCategorySyncIds()
                syncRepository.syncNow(libraryStore.load(), libraryStore.categories(), pendingCategoryDeletes)
                libraryStore.clearDeletedCategorySyncIds(pendingCategoryDeletes)
                refreshCategoriesFromSync()
                refreshLibrary()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                errorMessage = error.message ?: "Automatic phone synchronization failed."
            }
        }
    }

    fun openManga(manga: Manga) {
        scope.launch {
            errorMessage = null
            busyMessage = "Loading manga details…"
            try {
                val parser = withContext(Dispatchers.IO) {
                    val source = manga.source as? ParserMangaSource
                        ?: error("This manga source is not available in the current parser bundle.")
                    parserContext.newDesktopParserInstance(source)
                }
                val details = withContext(Dispatchers.IO) { parser.getDetails(manga) }
                selectedManga = details
                selectedParser = parser
                selectedChapter = null
                destination = Destination.Details
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                errorMessage = error.message ?: "Unable to load manga details."
            } finally {
                busyMessage = null
            }
        }
    }

    fun openSyncedManga(item: DesktopSyncedManga) {
        val source = parserContext.parsers.findSource(item.sourceName)
        if (source == null) {
            errorMessage = "The source '" + item.sourceName + "' is not included in the installed parser bundle."
            return
        }
        if (item.url.isBlank() || item.publicUrl.isBlank()) {
            errorMessage = "This phone record does not contain a URL that the desktop parser can open."
            return
        }
        openManga(
            Manga(
                id = item.id,
                title = item.title,
                altTitles = emptySet(),
                url = item.url,
                publicUrl = item.publicUrl,
                rating = -1f,
                contentRating = null,
                coverUrl = item.coverUrl,
                tags = emptySet(),
                state = null,
                authors = emptySet(),
                source = source,
            ),
        )
    }

    fun search() {
        val source = selectedSource
        if (source == null) {
            errorMessage = "No working manga sources are available."
            return
        }
        scope.launch {
            searchLoading = true
            errorMessage = null
            try {
                val results = withContext(Dispatchers.IO) {
                    val parser = parserContext.newDesktopParserInstance(source)
                    val order = when {
                        SortOrder.RELEVANCE in parser.availableSortOrders -> SortOrder.RELEVANCE
                        SortOrder.UPDATED in parser.availableSortOrders -> SortOrder.UPDATED
                        else -> parser.availableSortOrders.first()
                    }
                    parser.getList(
                        0,
                        order,
                        MangaListFilter(query = searchQuery.trim().takeIf { it.isNotEmpty() }),
                    )
                }
                searchResults = results
                if (results.isEmpty()) busyMessage = "No manga matched this search."
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                errorMessage = error.message ?: "Search failed for this source."
            } finally {
                searchLoading = false
            }
        }
    }

    fun openRemoteChapter(manga: Manga, parser: MangaParser, chapter: MangaChapter) {
        scope.launch {
            busyMessage = "Loading chapter pages…"
            errorMessage = null
            try {
                val result = withContext(Dispatchers.IO) {
                    val pages = parser.getPages(chapter)
                    val urls = pages.map { page -> parser.getPageUrl(page) }
                    pages to urls
                }
                selectedManga = manga
                selectedParser = parser
                selectedChapter = chapter
                remotePages = result.first
                remotePageUrls = result.second
                localReaderItem = null
                readerPageIndex = 0
                readerImage = null
                readerText = null
                library = libraryStore.trackRemote(manga)
                library = libraryStore.updateProgress(
                    id = DesktopLibraryStore.remoteId(manga),
                    chapterTitle = chapter.name,
                    pageIndex = 0,
                    pageCount = result.first.size,
                    chapterId = chapter.id,
                )
                if (syncState.enabled && syncState.signedIn && !syncState.isSyncing && result.first.isNotEmpty()) {
                    syncRepository.recordReadingProgress(manga, chapter, 0, result.first.size)
                }
                destination = Destination.Reader
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                errorMessage = error.message ?: "Unable to open this chapter."
            } finally {
                busyMessage = null
            }
        }
    }

    fun openLocalItem(item: DesktopLibraryItem) {
        scope.launch {
            try {
                val count = withContext(Dispatchers.IO) { DesktopMediaService.pageCount(item) }
                require(count > 0) { "This document has no readable pages." }
                localReaderItem = item.copy(pageCount = count)
                selectedManga = null
                selectedChapter = null
                selectedParser = null
                remotePages = emptyList()
                remotePageUrls = emptyList()
                readerPageIndex = item.pageIndex.coerceIn(0, count - 1)
                destination = Destination.Reader
            } catch (error: Throwable) {
                errorMessage = error.message ?: "Unable to open this file."
            }
        }
    }

    LaunchedEffect(initialFiles, openFileDialogOnLaunch, openLibraryItemId) {
        try {
            val filesToOpen = when {
                initialFiles.isNotEmpty() -> initialFiles
                openFileDialogOnLaunch -> listOfNotNull(
                    withContext(Dispatchers.IO) {
                        DesktopFileDialogs.openFile("Import CBZ, PDF, or EPUB")
                    },
                )
                else -> emptyList()
            }
            if (filesToOpen.isNotEmpty()) {
                val imported = withContext(Dispatchers.IO) {
                    filesToOpen.map(DesktopMediaService::inspect)
                }
                val existing = libraryStore.load()
                libraryStore.save(existing.filterNot { old -> imported.any { it.id == old.id } } + imported)
                refreshLibrary()
                openLocalItem(imported.first())
            } else if (openLibraryItemId != null) {
                val item = withContext(Dispatchers.IO) {
                    libraryStore.load().firstOrNull { it.id == openLibraryItemId }
                } ?: throw IllegalArgumentException("The linked Futon library item no longer exists.")
                require(item.filePath != null) {
                    "This Futon library link does not identify an imported local document."
                }
                openLocalItem(item)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            errorMessage = error.message ?: "Unable to open the selected file."
        }
    }

    fun openLibraryItem(item: DesktopLibraryItem) {
        if (item.filePath != null) {
            openLocalItem(item)
            return
        }
        val sourceName = item.sourceName
        val remoteId = item.id.substringAfterLast(':').toLongOrNull()
        if (sourceName == null || remoteId == null) {
            errorMessage = "This library entry cannot be opened because its source information is incomplete."
            return
        }
        openSyncedManga(
            DesktopSyncedManga(
                id = remoteId,
                title = item.title,
                sourceName = sourceName,
                url = item.url.orEmpty(),
                publicUrl = item.publicUrl.orEmpty(),
                coverUrl = item.coverUrl,
                isHistory = item.lastReadAt > 0L,
            ),
        )
    }

    fun importLocalMedia() {
        scope.launch {
            try {
                val selected = withContext(Dispatchers.IO) {
                    DesktopFileDialogs.openFile("Import CBZ, PDF, or EPUB")
                } ?: return@launch
                val item = withContext(Dispatchers.IO) { DesktopMediaService.inspect(selected) }
                libraryStore.save(libraryStore.load().filterNot { it.id == item.id } + item)
                refreshLibrary()
                destination = Destination.Library
                errorMessage = null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                errorMessage = error.message ?: "Unable to import the selected file."
            }
        }
    }

    fun saveFavorite(manga: Manga) {
        library = libraryStore.addRemote(manga)
        if (syncState.enabled && syncState.signedIn && !syncState.isSyncing) {
            syncRepository.addFavorite(manga)
            busyMessage = "Saved locally. Run Phone sync to upload this favorite."
        } else if (syncState.enabled && syncState.signedIn) {
            busyMessage = "Saved locally. It will be added to phone sync after the current sync finishes."
        } else {
            busyMessage = "Saved to this desktop library."
        }
    }

    fun saveReaderProgress(pageIndex: Int) {
        readerPageIndex = pageIndex
        val local = localReaderItem
        if (local != null) {
            library = libraryStore.updateProgress(
                id = local.id,
                chapterTitle = local.format?.uppercase(),
                pageIndex = pageIndex,
                pageCount = local.pageCount,
            )
        } else {
            val manga = selectedManga
            val chapter = selectedChapter
            if (manga != null && chapter != null) {
                library = libraryStore.trackRemote(manga)
                library = libraryStore.updateProgress(
                    id = DesktopLibraryStore.remoteId(manga),
                    chapterTitle = chapter.name,
                    pageIndex = pageIndex,
                    pageCount = remotePages.size,
                    chapterId = chapter.id,
                )
                if (syncState.enabled && syncState.signedIn && !syncState.isSyncing) {
                    syncRepository.recordReadingProgress(manga, chapter, pageIndex, remotePages.size)
                }
                if (remotePages.isNotEmpty() && pageIndex >= remotePages.lastIndex) {
                    val chapterNumber = chapter.number.takeIf { it > 0f }?.toInt()
                        ?: Regex("(?:chapter|ch\\.?|episode|ep\\.?)[^0-9]*(\\d+)", RegexOption.IGNORE_CASE)
                            .find(chapter.name)?.groupValues?.getOrNull(1)?.toIntOrNull()
                        ?: 0
                    if (chapterNumber > 0) {
                        scope.launch {
                            runCatching {
                                scrobblingManager.updateProgress(DesktopLibraryStore.remoteId(manga), chapterNumber)
                            }.onFailure {
                                if (it !is CancellationException) {
                                    errorMessage = it.message ?: "Unable to update tracking progress."
                                }
                            }
                        }
                    }
                    val triggerKey = DesktopLibraryStore.remoteId(manga) + ":" + chapter.id
                    val autoCount = downloadPolicy.smartDownloadNextChapters
                    if (autoCount > 0 && triggerKey !in smartDownloadTriggered) {
                        smartDownloadTriggered = smartDownloadTriggered + triggerKey
                        val chapters = manga.chapters.orEmpty()
                        val currentIndex = chapters.indexOfFirst { it.id == chapter.id }
                        if (currentIndex >= 0) {
                            val nextChapters = chapters.drop(currentIndex + 1).take(autoCount)
                            nextChapters.forEach { nextChapter -> downloadManager.enqueue(manga, nextChapter) }
                            if (nextChapters.isNotEmpty()) {
                                busyMessage = "Smart downloads queued the next " + nextChapters.size + " chapters."
                            }
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(
        destination,
        readerPageIndex,
        localReaderItem?.id,
        selectedChapter?.id,
        remotePageUrls,
        readerEinkMode,
        readerEinkToneLevels,
        readerEinkHardwareRefresh,
        readerEinkWaveform,
        readerEinkFlashEnabled,
    ) {
        if (destination != Destination.Reader) return@LaunchedEffect
        readerLoading = true
        readerImage = null
        readerNextImage = null
        readerText = null
        readerNextText = null
        try {
            val local = localReaderItem
            if (local != null) {
                val currentPage = withContext(Dispatchers.IO) { DesktopMediaService.loadPage(local, readerPageIndex) }
                val currentImage = if (readerEinkMode) {
                    currentPage.image?.let { DesktopEInkRenderer.render(it, readerEinkToneLevels) }
                } else currentPage.image
                if (readerEinkMode && readerEinkHardwareRefresh && currentImage != null) {
                    withContext(Dispatchers.IO) {
                        DesktopEInkHardwareController.refresh(
                            currentImage,
                            readerEinkWaveform,
                            readerEinkFlashEnabled,
                        )
                    }
                }
                readerImage = currentImage?.toComposeImageBitmap()
                readerText = currentPage.text
                if (readerPageIndex + 1 < local.pageCount) {
                    val nextPage = withContext(Dispatchers.IO) { DesktopMediaService.loadPage(local, readerPageIndex + 1) }
                    val nextImage = if (readerEinkMode) {
                        nextPage.image?.let { DesktopEInkRenderer.render(it, readerEinkToneLevels) }
                    } else nextPage.image
                    readerNextImage = nextImage?.toComposeImageBitmap()
                    readerNextText = nextPage.text
                }
            } else {
                val imageUrl = remotePageUrls.getOrNull(readerPageIndex)
                if (imageUrl != null) {
                    readerImage = withContext(Dispatchers.IO) {
                        loadRemoteImage(
                            parserContext,
                            selectedParser,
                            imageUrl,
                            if (readerEinkMode) readerEinkToneLevels else null,
                            refreshHardware = readerEinkMode && readerEinkHardwareRefresh,
                            hardwareWaveform = readerEinkWaveform,
                            hardwareFlash = readerEinkFlashEnabled,
                        )
                    }
                }
                val nextImageUrl = remotePageUrls.getOrNull(readerPageIndex + 1)
                if (nextImageUrl != null) {
                    readerNextImage = withContext(Dispatchers.IO) {
                        loadRemoteImage(parserContext, selectedParser, nextImageUrl, if (readerEinkMode) readerEinkToneLevels else null)
                    }
                }
            }
        } catch (error: Throwable) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            errorMessage = error.message ?: "Unable to render this page."
        } finally {
            readerLoading = false
        }
    }

    MaterialTheme(colorScheme = AppScheme) {
        Row(Modifier.fillMaxSize().background(Onyx)) {
            Sidebar(destination = destination, onNavigate = { destination = it })
            Column(
                Modifier.fillMaxSize().padding(horizontal = 30.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        val heading = when (destination) {
                            Destination.Details -> "Manga details"
                            Destination.Reader -> "Reading"
                            else -> destination.label
                        }
                        Text(heading, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                        Text("Manga and light novels across your devices", color = Muted, fontSize = 13.sp)
                    }
                    if (busyMessage != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(busyMessage.orEmpty(), color = Muted, fontSize = 12.sp)
                        }
                    }
                }
                if (errorMessage != null) {
                    Card(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(errorMessage.orEmpty(), Modifier.weight(1f), color = Color(0xFFFFB4A9))
                            TextButton(onClick = { errorMessage = null }) { Text("Dismiss") }
                        }
                    }
                }
                when (destination) {
                    Destination.Home -> HomeScreen(
                        library = library,
                        onOpenItem = ::openLibraryItem,
                        onNavigate = { destination = it },
                        onImport = ::importLocalMedia,
                    )
                    Destination.Explore -> ExploreScreen(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        sources = sources,
                        selectedSource = selectedSource,
                        onSourceSelected = { selectedSource = it },
                        results = searchResults,
                        loading = searchLoading,
                        onSearch = ::search,
                        onSelect = ::openManga,
                    )
                    Destination.Library -> LibraryScreen(
                        entries = library,
                        synced = syncRepository.syncedManga(),
                        categories = libraryCategories,
                        onOpenItem = ::openLibraryItem,
                        onOpenSynced = ::openSyncedManga,
                        onImportSynced = { item ->
                            if (!item.isHistory) {
                                val id = "remote:" + item.sourceName + ":" + item.id
                                val currentItems = libraryStore.load().toMutableList()
                                val old = currentItems.firstOrNull { it.id == id }
                                val now = System.currentTimeMillis()
                                val imported = DesktopLibraryItem(
                                    id = id,
                                    title = item.title,
                                    sourceName = item.sourceName,
                                    url = item.url,
                                    publicUrl = item.publicUrl,
                                    coverUrl = item.coverUrl,
                                    addedAt = old?.addedAt ?: now,
                                    isFavorite = true,
                                    lastReadAt = old?.lastReadAt ?: 0L,
                                    chapterTitle = old?.chapterTitle,
                                    chapterId = old?.chapterId ?: 0L,
                                    pageIndex = old?.pageIndex ?: 0,
                                    pageCount = old?.pageCount ?: 0,
                                    categorySyncIds = old?.categorySyncIds?.takeIf { it.isNotEmpty() }
                                        ?: item.categorySyncIds,
                                    isPinned = old?.isPinned ?: item.isPinned,
                                    updatedAt = now,
                                )
                                val index = currentItems.indexOfFirst { it.id == id }
                                if (index >= 0) currentItems[index] = imported else currentItems += imported
                                libraryStore.save(currentItems)
                                refreshLibrary()
                                mergeLibraryIntoPhoneVault()
                            }
                        },
                        onImport = ::importLocalMedia,
                        onCreateCategory = { title ->
                            runCatching { libraryStore.createCategory(title) }
                                .onFailure { errorMessage = it.message ?: "Unable to create category." }
                                .onSuccess {
                                    refreshLibrary()
                                    mergeLibraryIntoPhoneVault()
                                }
                        },
                        onRenameCategory = { syncId, title ->
                            runCatching { libraryStore.updateCategory(syncId, title) }
                                .onFailure { errorMessage = it.message ?: "Unable to rename category." }
                                .onSuccess {
                                    refreshLibrary()
                                    mergeLibraryIntoPhoneVault()
                                }
                        },
                        onDeleteCategory = { syncId ->
                            runCatching {
                                libraryStore.deleteCategory(syncId)
                                if (syncState.enabled && syncState.signedIn && !syncState.isSyncing) {
                                    syncRepository.removeCategory(syncId)
                                    syncRepository.mergeLocalLibrary(libraryStore.load(), libraryStore.categories(), libraryStore.deletedCategorySyncIds())
                                }
                            }.onFailure { errorMessage = it.message ?: "Unable to delete category." }
                            refreshLibrary()
                        },
                        onToggleCategory = { itemId, syncId, assigned ->
                            runCatching { libraryStore.setCategoryAssignment(itemId, syncId, !assigned) }
                                .onFailure { errorMessage = it.message ?: "Unable to update category assignment." }
                                .onSuccess {
                                    refreshLibrary()
                                    mergeLibraryIntoPhoneVault()
                                }
                        },
                        onTogglePinned = { itemId, pinned ->
                            runCatching { libraryStore.setPinned(itemId, pinned) }
                                .onFailure { errorMessage = it.message ?: "Unable to update pinned status." }
                                .onSuccess {
                                    refreshLibrary()
                                    mergeLibraryIntoPhoneVault()
                                }
                        },
                        onRemoveFavorite = { itemId ->
                            runCatching { libraryStore.removeFavorite(itemId) }
                                .onFailure { errorMessage = it.message ?: "Unable to remove favorite." }
                                .onSuccess {
                                    refreshLibrary()
                                    mergeLibraryIntoPhoneVault()
                                }
                        },
                    )
                    Destination.Downloads -> DownloadsScreen(
                        entries = library.filter { it.format == "cbz" },
                        tasks = downloadQueue,
                        novelTasks = novelDownloadTasks,
                        onOpen = ::openLocalItem,
                        onImport = ::importLocalMedia,
                        onPause = downloadManager::pause,
                        onResume = downloadManager::resume,
                        onRetry = downloadManager::retry,
                        onRemove = downloadManager::remove,
                        onPriority = downloadManager::updatePriority,
                        onPriorityNovel = novelDownloadManager::updatePriority,
                        onPauseNovel = novelDownloadManager::pause,
                        onResumeNovel = novelDownloadManager::resume,
                        onRetryNovel = novelDownloadManager::retry,
                        onRemoveNovel = novelDownloadManager::remove,
                        onOpenNovel = { task ->
                            pendingOfflineNovel = task
                            destination = Destination.Novels
                        },
                        policy = downloadPolicy,
                        onPolicyChange = {
                            downloadPolicy = it
                            downloadPolicyLoadError = null
                        },
                        backgroundServiceInstalled = backgroundServiceInstalled,
                        backgroundServiceStatus = backgroundServiceStatus,
                        backgroundServiceMessage = backgroundServiceMessage,
                        onInstallBackgroundService = {
                            scope.launch {
                                try {
                                    backgroundServiceMessage = withContext(Dispatchers.IO) {
                                        val message = DesktopBackgroundServiceInstaller.install()
                                        DesktopBackgroundServiceInstaller.trigger()
                                        message
                                    }
                                } catch (failure: CancellationException) {
                                    throw failure
                                } catch (failure: Throwable) {
                                    backgroundServiceMessage = failure.message ?: "Unable to enable background downloads."
                                }
                                val status = withContext(Dispatchers.IO) { DesktopBackgroundServiceInstaller.status() }
                                backgroundServiceStatus = status
                                backgroundServiceInstalled = status.installed
                            }
                        },
                        onRemoveBackgroundService = {
                            scope.launch {
                                try {
                                    backgroundServiceMessage = withContext(Dispatchers.IO) {
                                        DesktopBackgroundServiceInstaller.uninstall()
                                    }
                                } catch (failure: CancellationException) {
                                    throw failure
                                } catch (failure: Throwable) {
                                    backgroundServiceMessage = failure.message ?: "Unable to disable background downloads."
                                }
                                val status = withContext(Dispatchers.IO) { DesktopBackgroundServiceInstaller.status() }
                                backgroundServiceStatus = status
                                backgroundServiceInstalled = status.installed
                            }
                        },
                    )
                    Destination.History -> HistoryScreen(
                        entries = library.filter { it.lastReadAt > 0L },
                        onOpenItem = ::openLibraryItem,
                    )
                    Destination.Bookmarks -> BookmarksScreen(
                        bookmarks = syncRepository.syncedBookmarks(),
                        mutationsEnabled = !syncState.isSyncing,
                        onRemove = { mangaId, pageId ->
                            syncRepository.removeBookmark(mangaId, pageId)
                            busyMessage = "Bookmark removal queued for the next sync."
                        },
                    )
                    Destination.Sync -> SyncScreen(
                        state = syncState,
                        onToggleEnabled = syncRepository::setEnabled,
                        onToggleAutoSync = syncRepository::setAutoSyncEnabled,
                        onRotateMasterPassword = { oldPassword, newPassword ->
                            scope.launch {
                                val oldSecret = oldPassword.toCharArray()
                                val newSecret = newPassword.toCharArray()
                                try {
                                    syncRepository.rotateMasterPassword(oldSecret, newSecret)
                                    errorMessage = null
                                    busyMessage = "Master password changed."
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Throwable) {
                                    errorMessage = error.message ?: "Unable to rotate the master password."
                                } finally {
                                    oldSecret.fill('\u0000')
                                    newSecret.fill('\u0000')
                                }
                            }
                        },
                        onExportRecovery = syncRepository::generateRecoveryKit,
                        onResolveConflict = { resolution ->
                            scope.launch {
                                try {
                                    syncRepository.resolveConflict(resolution)
                                    refreshCategoriesFromSync()
                                    errorMessage = null
                                    refreshLibrary()
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Throwable) {
                                    errorMessage = error.message ?: "Unable to resolve sync conflict."
                                }
                            }
                        },
                        onSignIn = { url, email, password ->
                            scope.launch {
                                val secret = password.toCharArray()
                                try {
                                    syncRepository.signIn(url, email, secret)
                                    syncRepository.mergeLocalLibrary(libraryStore.load(), libraryStore.categories(), libraryStore.deletedCategorySyncIds())
                                    errorMessage = null
                                    busyMessage = "Connected to your phone vault."
                                } catch (error: Throwable) {
                                    if (error is kotlinx.coroutines.CancellationException) throw error
                                    errorMessage = error.message ?: "Unable to connect the phone account."
                                } finally {
                                    secret.fill('\u0000')
                                }
                            }
                        },
                        onRegister = { url, email, password ->
                            scope.launch {
                                val secret = password.toCharArray()
                                try {
                                    syncRepository.register(url, email, secret)
                                    syncRepository.mergeLocalLibrary(libraryStore.load(), libraryStore.categories(), libraryStore.deletedCategorySyncIds())
                                    errorMessage = null
                                    busyMessage = "Account created. Run Sync now to initialize the vault."
                                } catch (error: Throwable) {
                                    if (error is kotlinx.coroutines.CancellationException) throw error
                                    errorMessage = error.message ?: "Unable to create the phone account."
                                } finally {
                                    secret.fill('\u0000')
                                }
                            }
                        },
                        onSync = {
                            scope.launch {
                                try {
                                    val pendingCategoryDeletes = libraryStore.deletedCategorySyncIds()
                                    syncRepository.syncNow(libraryStore.load(), libraryStore.categories(), pendingCategoryDeletes)
                                    libraryStore.clearDeletedCategorySyncIds(pendingCategoryDeletes)
                                    refreshCategoriesFromSync()
                                    errorMessage = null
                                    refreshLibrary()
                                } catch (error: Throwable) {
                                    if (error is kotlinx.coroutines.CancellationException) throw error
                                    errorMessage = error.message ?: "Phone synchronization failed."
                                }
                            }
                        },
                        onSignOut = syncRepository::signOut,
                    )
                    Destination.Novels -> NovelWorkspace(
                        service = novelService,
                        libraryStore = libraryStore,
                        downloadManager = novelDownloadManager,
                        downloadToOpen = pendingOfflineNovel,
                        speechService = speechService,
                        speechAvailable = speechAvailable,
                        readerSettings = novelReaderSettings,
                        onReaderSettingsChange = {
                            novelReaderSettings = it
                            novelReaderSettingsLoadError = null
                        },
                        onDownloadedNovelOpened = { pendingOfflineNovel = null },
                        onLibraryChanged = ::refreshLibrary,
                    )
                    Destination.Sources -> SourceAuthenticationScreen(
                        sources = sources,
                        parserContext = parserContext,
                        sessionManager = parserContext.sourceSessions,
                        novelSources = novelService.sources,
                        onTest = { source ->
                            scope.launch {
                                sourceTestMessage = null
                                sourceTestRunning = true
                                try {
                                    val count = withContext(Dispatchers.IO) {
                                        val parser = parserContext.newDesktopParserInstance(source)
                                        val sort = parser.availableSortOrders.firstOrNull() ?: SortOrder.UPDATED
                                        parser.getList(0, sort, MangaListFilter(query = null)).size
                                    }
                                    sourceTestMessage = "Connection succeeded. " + count + " titles returned."
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Throwable) {
                                    sourceTestMessage = error.message ?: "Source test failed."
                                } finally {
                                    sourceTestRunning = false
                                }
                            }
                        },
                        testing = sourceTestRunning,
                        testMessage = sourceTestMessage,
                    )
                    Destination.Extensions -> ExtensionManagementScreen(
                        manager = extensionManager,
                        installed = installedExtensions,
                        repositoryManager = extensionRepositoryManager,
                        repositoryState = extensionRepositoryState,
                        context = parserContext,
                    )
                    Destination.Tracking -> TrackingScreen(
                        manager = scrobblingManager,
                        users = trackingUsers,
                        library = library.filter { it.sourceName != null && it.url != null && it.filePath == null },
                    )
                    Destination.Settings -> SettingsScreen(
                        sourceCount = sources.size,
                        libraryPath = libraryPathDescription(),
                        syncEnabled = syncState.enabled,
                        readerSettingsError = readerSettingsLoadError,
                        onResetReaderSettings = {
                            runCatching {
                                readerSettingsStore.save(DesktopReaderSettings())
                                readerDisplayMode = ReaderDisplayMode.PAGED
                                readerRightToLeft = false
                                readerPalette = ReaderPalette.DARK
                                readerSettingsLoadError = null
                            }.onFailure {
                                readerSettingsLoadError = it.message ?: "Unable to reset reader preferences."
                            }
                        },
                    )
                    Destination.Details -> {
                        val manga = selectedManga
                        if (manga == null) {
                            EmptyState("Select a manga from Discover or Library.")
                        } else {
                            DetailsScreen(
                                manga = manga,
                                parser = selectedParser,
                                onBack = { destination = Destination.Explore },
                                onFavorite = { saveFavorite(manga) },
                                onRead = { chapter ->
                                    val parser = selectedParser
                                    if (parser != null) openRemoteChapter(manga, parser, chapter)
                                    else errorMessage = "This manga source is no longer available."
                                },
                                onDownload = { chapter ->
                                    downloadManager.enqueue(manga, chapter)
                                    busyMessage = "Added chapter to the offline download queue."
                                    destination = Destination.Downloads
                                },
                                onDownloadAll = {
                                    val chapters = manga.chapters.orEmpty()
                                    chapters.forEach { chapter -> downloadManager.enqueue(manga, chapter) }
                                    busyMessage = "Added " + chapters.size + " chapters to the offline download queue."
                                    destination = Destination.Downloads
                                },
                            )
                        }
                    }
                    Destination.Reader -> ReaderScreen(
                        title = localReaderItem?.title ?: selectedManga?.title ?: "Reader",
                        chapterTitle = localReaderItem?.chapterTitle
                            ?: selectedChapter?.name
                            ?: localReaderItem?.format?.uppercase(),
                        pageIndex = readerPageIndex,
                        pageCount = localReaderItem?.pageCount ?: remotePages.size,
                        image = readerImage,
                        nextImage = readerNextImage,
                        text = readerText,
                        nextText = readerNextText,
                        loading = readerLoading,
                        displayMode = readerDisplayMode,
                        onDisplayModeChange = { readerDisplayMode = it },
                        rightToLeft = readerRightToLeft,
                        onRightToLeftChange = { readerRightToLeft = it },
                        palette = readerPalette,
                        onPaletteChange = { readerPalette = it },
                        fitMode = readerFitMode,
                        onFitModeChange = { readerFitMode = it },
                        orientationMode = readerOrientationMode,
                        onOrientationModeChange = { readerOrientationMode = it },
                        rotationDegrees = readerRotationDegrees,
                        onRotationDegreesChange = { readerRotationDegrees = it },
                        einkMode = readerEinkMode,
                        onEinkModeChange = { readerEinkMode = it },
                        einkToneLevels = readerEinkToneLevels,
                        onEinkToneLevelsChange = { readerEinkToneLevels = it },
                        einkFlashEnabled = readerEinkFlashEnabled,
                        onEinkFlashEnabledChange = { readerEinkFlashEnabled = it },
                        einkFlashColor = readerEinkFlashColor,
                        onEinkFlashColorChange = { readerEinkFlashColor = it },
                        einkHardwareAvailable = readerEinkHardwareAvailable,
                        einkHardwareRefresh = readerEinkHardwareRefresh,
                        onEinkHardwareRefreshChange = { readerEinkHardwareRefresh = it },
                        einkWaveform = readerEinkWaveform,
                        onEinkWaveformChange = { readerEinkWaveform = it },
                        cropPercent = readerCropPercent,
                        onCropPercentChange = { readerCropPercent = it },
                        tapLeftAction = readerTapLeftAction,
                        onTapLeftActionChange = { readerTapLeftAction = it },
                        tapCenterAction = readerTapCenterAction,
                        onTapCenterActionChange = { readerTapCenterAction = it },
                        tapRightAction = readerTapRightAction,
                        onTapRightActionChange = { readerTapRightAction = it },
                        doubleTapZoom = readerDoubleTapZoom,
                        onDoubleTapZoomChange = { readerDoubleTapZoom = it },
                        onLoadPage = { index ->
                            val local = localReaderItem
                            if (local != null) {
                                val page = withContext(Dispatchers.IO) { DesktopMediaService.loadPage(local, index) }
                                val image = if (readerEinkMode) {
                                    page.image?.let { DesktopEInkRenderer.render(it, readerEinkToneLevels) }
                                } else page.image
                                ReaderPageContent(image = image?.toComposeImageBitmap(), text = page.text)
                            } else {
                                val imageUrl = remotePageUrls.getOrNull(index)
                                ReaderPageContent(
                                    image = if (imageUrl != null) withContext(Dispatchers.IO) {
                                        loadRemoteImage(
                                            parserContext,
                                            selectedParser,
                                            imageUrl,
                                            if (readerEinkMode) readerEinkToneLevels else null,
                                            refreshHardware = false,
                                        )
                                    } else null,
                                )
                            }
                        },
                        canBookmark = syncState.enabled && syncState.signedIn && !syncState.isSyncing &&
                            localReaderItem == null && selectedManga != null && selectedChapter != null,
                        onBookmark = {
                            val manga = selectedManga
                            val chapter = selectedChapter
                            val page = remotePages.getOrNull(readerPageIndex)
                            val pageUrl = remotePageUrls.getOrNull(readerPageIndex)
                            if (manga != null && chapter != null && page != null && pageUrl != null) {
                                syncRepository.addBookmark(manga, chapter, page, readerPageIndex, remotePages.size, pageUrl)
                                busyMessage = "Bookmark saved for the next phone sync."
                            }
                        },
                        onPageChange = ::saveReaderProgress,
                        onBack = {
                            if (localReaderItem != null) destination = Destination.Library
                            else destination = Destination.Details
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun Sidebar(destination: Destination, onNavigate: (Destination) -> Unit) {
    Column(
        Modifier.width(224.dp).fillMaxHeight().background(Panel).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Futon", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Gold)
        Text("READ WITHOUT LIMITS", color = Muted, fontSize = 10.sp, letterSpacing = 1.5.sp)
        Spacer(Modifier.height(18.dp))
        listOf(
            Destination.Home,
            Destination.Explore,
            Destination.Novels,
            Destination.Sources,
            Destination.Extensions,
            Destination.Tracking,
            Destination.Library,
            Destination.Downloads,
            Destination.History,
            Destination.Bookmarks,
            Destination.Sync,
            Destination.Settings,
        ).forEach { item ->
            val active = destination == item ||
                (destination == Destination.Details && item == Destination.Explore) ||
                (destination == Destination.Reader && item == Destination.Library)
            Surface(
                color = if (active) PanelRaised else Color.Transparent,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().clickable { onNavigate(item) },
            ) {
                Text(
                    item.label,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    color = if (active) Gold else Color(0xFFE5E0D7),
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        Text("Linux desktop • JVM", color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun HomeScreen(
    library: List<DesktopLibraryItem>,
    onOpenItem: (DesktopLibraryItem) -> Unit,
    onNavigate: (Destination) -> Unit,
    onImport: () -> Unit,
) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(22.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Your library, on Linux.", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Explore manga sources, read local files, and optionally connect your phone.",
                        color = Muted,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { onNavigate(Destination.Explore) }) { Text("Discover manga") }
                        OutlinedButton(onClick = onImport) { Text("Import a file") }
                    }
                }
                Text("F", color = Gold, fontSize = 84.sp, fontWeight = FontWeight.Bold)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SummaryCard("Library", library.size.toString())
            SummaryCard("Recently read", library.count { it.lastReadAt > 0L }.toString())
            SummaryCard("Offline files", library.count { it.filePath != null }.toString())
        }
        Text("Continue reading", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        val recent = library.filter { it.lastReadAt > 0L }.take(5)
        if (recent.isEmpty()) EmptyState("Your recent reading will appear here.")
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(recent, key = { it.id }) { item -> LibraryRow(item = item, onClick = { onOpenItem(item) }) }
        }
    }
}

@Composable
private fun RowScope.SummaryCard(label: String, value: String) {
    Card(Modifier.widthIn(min = 140.dp).weight(1f)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(value, color = Gold, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text(label, color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ExploreScreen(
    query: String,
    onQueryChange: (String) -> Unit,
    sources: List<ParserMangaSource>,
    selectedSource: ParserMangaSource?,
    onSourceSelected: (ParserMangaSource) -> Unit,
    results: List<Manga>,
    loading: Boolean,
    onSearch: () -> Unit,
    onSelect: (Manga) -> Unit,
) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                label = { Text("Search manga or light novels") },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            SourcePicker(sources, selectedSource, onSourceSelected)
            Button(onClick = onSearch, enabled = !loading && selectedSource != null) {
                if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text("Search")
            }
        }
        Text(
            sources.size.toString() + " available sources. Source websites may apply rate limits or browser verification.",
            color = Muted,
            fontSize = 12.sp,
        )
        if (results.isEmpty() && !loading) EmptyState("Search a source to browse its catalogue.")
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(results, key = { it.source.name + ":" + it.id }) { manga ->
                MangaResultRow(manga, onClick = { onSelect(manga) })
            }
        }
    }
}

@Composable
private fun SourcePicker(
    sources: List<ParserMangaSource>,
    selected: ParserMangaSource?,
    onSelected: (ParserMangaSource) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text(selected?.title ?: "Choose source", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.width(320.dp).heightIn(max = 420.dp),
        ) {
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(sources, key = { it.name }) { source ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(source.title)
                                Text(
                                    source.locale.ifBlank { source.contentType.name },
                                    color = Muted,
                                    fontSize = 11.sp,
                                )
                            }
                        },
                        onClick = {
                            onSelected(source)
                            expanded = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun MangaResultRow(manga: Manga, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            RemoteCover(manga.coverUrl, Modifier.size(width = 70.dp, height = 92.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(manga.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(manga.source.name, color = Muted, fontSize = 12.sp)
                Text(manga.authors.joinToString().ifBlank { "Author not listed" }, color = Muted, fontSize = 12.sp)
            }
            Text("Open", color = Gold)
        }
    }
}

@Composable
private fun DetailsScreen(
    manga: Manga,
    parser: MangaParser?,
    onBack: () -> Unit,
    onFavorite: () -> Unit,
    onRead: (MangaChapter) -> Unit,
    onDownload: (MangaChapter) -> Unit,
    onDownloadAll: () -> Unit,
) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            RemoteCover(manga.largeCoverUrl ?: manga.coverUrl, Modifier.size(width = 160.dp, height = 218.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(manga.title, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                Text(manga.source.name, color = Muted, fontSize = 12.sp)
                if (manga.authors.isNotEmpty()) Text(manga.authors.joinToString(), color = Muted)
                Text(manga.description.orEmpty().take(1600), maxLines = 8, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = onFavorite) { Text("Add to library") }
                    OutlinedButton(onClick = onBack) { Text("Back") }
                }
            }
        }
        HorizontalDivider(color = PanelRaised)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Chapters", modifier = Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            val chapterCount = manga.chapters.orEmpty().size
            OutlinedButton(onClick = onDownloadAll, enabled = chapterCount > 0) {
                Text("Download all ($chapterCount)")
            }
        }
        val chapters = manga.chapters.orEmpty()
        if (chapters.isEmpty()) EmptyState("No chapters were returned by this source.")
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(chapters, key = { it.id }) { chapter ->
                Card(Modifier.fillMaxWidth().clickable { onRead(chapter) }) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(chapter.name, fontWeight = FontWeight.Medium)
                            Text(chapter.scanlator.orEmpty(), fontSize = 11.sp, color = Muted)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { onDownload(chapter) }) { Text("Download") }
                            Text("Read", color = Gold)
                        }
                    }
                }
            }
        }
        if (parser == null) Text("This source is no longer available.", color = Muted)
    }
}

@Composable
private fun LibraryScreen(
    entries: List<DesktopLibraryItem>,
    synced: List<DesktopSyncedManga>,
    categories: List<DesktopLibraryCategory>,
    onOpenItem: (DesktopLibraryItem) -> Unit,
    onOpenSynced: (DesktopSyncedManga) -> Unit,
    onImportSynced: (DesktopSyncedManga) -> Unit,
    onImport: () -> Unit,
    onCreateCategory: (String) -> Unit,
    onRenameCategory: (String, String) -> Unit,
    onDeleteCategory: (String) -> Unit,
    onToggleCategory: (String, String, Boolean) -> Unit,
    onTogglePinned: (String, Boolean) -> Unit,
    onRemoveFavorite: (String) -> Unit,
) {
    var selectedCategoryId by remember { mutableStateOf<String?>(null) }
    var pinnedOnly by remember { mutableStateOf(false) }
    var newCategoryName by remember { mutableStateOf("") }
    var editingCategory by remember { mutableStateOf<DesktopLibraryCategory?>(null) }
    var editingName by remember { mutableStateOf("") }
    var deletingCategory by remember { mutableStateOf<DesktopLibraryCategory?>(null) }

    LaunchedEffect(categories) {
        if (selectedCategoryId != null && categories.none { it.syncId == selectedCategoryId }) {
            selectedCategoryId = null
        }
    }

    val visibleEntries = entries
        .filter { item -> selectedCategoryId == null || selectedCategoryId in item.categorySyncIds }
        .filter { item -> !pinnedOnly || item.isPinned }
        .sortedWith(compareByDescending<DesktopLibraryItem> { it.isPinned }.thenByDescending { it.lastReadAt })

    val localIds = entries.mapTo(HashSet()) { it.id }
    val visibleSynced = synced
        .filter { item -> "remote:" + item.sourceName + ":" + item.id !in localIds }
        .filter { item -> selectedCategoryId == null || selectedCategoryId in item.categorySyncIds }
        .filter { item -> !pinnedOnly || item.isPinned }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Your library", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Text("Local files, favorites, categories, and phone-library entries", color = Muted, fontSize = 12.sp)
            }
            Button(onClick = onImport) { Text("Import file") }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (selectedCategoryId == null && !pinnedOnly) {
                Button(onClick = { selectedCategoryId = null; pinnedOnly = false }) { Text("All") }
            } else {
                OutlinedButton(onClick = { selectedCategoryId = null; pinnedOnly = false }) { Text("All") }
            }
            if (pinnedOnly) {
                Button(onClick = { pinnedOnly = true; selectedCategoryId = null }) { Text("Pinned") }
            } else {
                OutlinedButton(onClick = { pinnedOnly = true; selectedCategoryId = null }) { Text("Pinned") }
            }
        }

        if (categories.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(categories, key = { it.syncId }) { category ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (selectedCategoryId == category.syncId && !pinnedOnly) {
                            Button(onClick = { selectedCategoryId = category.syncId; pinnedOnly = false }) {
                                Text(category.title)
                            }
                        } else {
                            OutlinedButton(onClick = { selectedCategoryId = category.syncId; pinnedOnly = false }) {
                                Text(category.title)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            TextButton(onClick = {
                                editingCategory = category
                                editingName = category.title
                            }) { Text("Rename") }
                            TextButton(onClick = { deletingCategory = category }) { Text("Delete") }
                        }
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = newCategoryName,
                onValueChange = { newCategoryName = it.take(DesktopLibraryStore.MAX_CATEGORY_TITLE_CHARS) },
                modifier = Modifier.weight(1f),
                label = { Text("New category") },
                singleLine = true,
            )
            Button(
                onClick = {
                    onCreateCategory(newCategoryName)
                    newCategoryName = ""
                },
                enabled = newCategoryName.isNotBlank(),
            ) { Text("Create") }
        }

        if (visibleEntries.isEmpty() && visibleSynced.isEmpty()) {
            EmptyState("Import a CBZ, PDF, or EPUB, add a manga favorite, or enable phone sync.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                items(visibleEntries, key = { it.id }) { item ->
                    LibraryCategoryRow(
                        item = item,
                        categories = categories,
                        onOpen = { onOpenItem(item) },
                        onToggleCategory = { categoryId, assigned ->
                            onToggleCategory(item.id, categoryId, assigned)
                        },
                        onTogglePinned = { onTogglePinned(item.id, !item.isPinned) },
                        onRemoveFavorite = { onRemoveFavorite(item.id) },
                    )
                }
                items(visibleSynced, key = { "phone:" + it.sourceName + ":" + it.id }) { item ->
                    Card(Modifier.fillMaxWidth().clickable { onOpenSynced(item) }) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            RemoteCover(item.coverUrl, Modifier.size(width = 56.dp, height = 72.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.title, fontWeight = FontWeight.Medium)
                                Text(item.sourceName, color = Muted, fontSize = 11.sp)
                                Text(if (item.isHistory) "Phone history" else "Phone favorite", color = Gold, fontSize = 11.sp)
                                if (item.categorySyncIds.isNotEmpty()) {
                                    Text(
                                        categories.filter { it.syncId in item.categorySyncIds }.joinToString { it.title },
                                        color = Muted,
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                    )
                                }
                                if (item.isPinned) Text("Pinned on phone", color = Gold, fontSize = 10.sp)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("Open", color = Gold, fontSize = 11.sp)
                                if (!item.isHistory) {
                                    TextButton(onClick = { onImportSynced(item) }) { Text("Add locally") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editingCategory?.let { category ->
        AlertDialog(
            onDismissRequest = { editingCategory = null },
            title = { Text("Rename category") },
            text = {
                OutlinedTextField(
                    value = editingName,
                    onValueChange = { editingName = it.take(DesktopLibraryStore.MAX_CATEGORY_TITLE_CHARS) },
                    label = { Text("Category name") },
                    singleLine = true,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRenameCategory(category.syncId, editingName)
                        editingCategory = null
                    },
                    enabled = editingName.isNotBlank(),
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingCategory = null }) { Text("Cancel") }
            },
        )
    }

    deletingCategory?.let { category ->
        AlertDialog(
            onDismissRequest = { deletingCategory = null },
            title = { Text("Delete " + category.title + "?") },
            text = { Text("Favorites assigned only to this category will be removed from the library. Other category assignments are preserved.") },
            confirmButton = {
                Button(onClick = {
                    onDeleteCategory(category.syncId)
                    deletingCategory = null
                }) { Text("Delete category") }
            },
            dismissButton = {
                TextButton(onClick = { deletingCategory = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun LibraryCategoryRow(
    item: DesktopLibraryItem,
    categories: List<DesktopLibraryCategory>,
    onOpen: () -> Unit,
    onToggleCategory: (String, Boolean) -> Unit,
    onTogglePinned: () -> Unit,
    onRemoveFavorite: () -> Unit,
) {
    var categoryMenuExpanded by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (item.coverUrl != null) {
                RemoteCover(item.coverUrl, Modifier.size(width = 52.dp, height = 68.dp))
            } else {
                Box(
                    Modifier.size(width = 52.dp, height = 68.dp).background(PanelRaised, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) { Text(item.format?.uppercase() ?: "F", color = Gold, fontSize = 11.sp) }
            }
            Column(Modifier.weight(1f).clickable(onClick = onOpen), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(item.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.sourceName ?: item.format?.uppercase().orEmpty(), color = Muted, fontSize = 11.sp)
                val assignedNames = categories.filter { it.syncId in item.categorySyncIds }.joinToString { it.title }
                if (assignedNames.isNotBlank()) {
                    Text(assignedNames, color = Gold, fontSize = 10.sp, maxLines = 1)
                }
                if (item.lastReadAt > 0L) {
                    Text(
                        "Last read • page " + (item.pageIndex + 1) +
                            (item.chapterTitle?.let { " • " + it } ?: ""),
                        color = Muted,
                        fontSize = 10.sp,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (item.isFavorite) {
                    TextButton(onClick = onTogglePinned) { Text(if (item.isPinned) "Unpin" else "Pin") }
                    TextButton(onClick = onRemoveFavorite) { Text("Remove favorite") }
                } else {
                    TextButton(onClick = onOpen) { Text("Open") }
                }
                Box {
                    OutlinedButton(
                        onClick = { categoryMenuExpanded = true },
                        enabled = categories.isNotEmpty(),
                    ) { Text("Categories") }
                    DropdownMenu(
                        expanded = categoryMenuExpanded,
                        onDismissRequest = { categoryMenuExpanded = false },
                    ) {
                        categories.forEach { category ->
                            val assigned = category.syncId in item.categorySyncIds
                            DropdownMenuItem(
                                text = { Text((if (assigned) "✓ " else "") + category.title) },
                                onClick = {
                                    onToggleCategory(category.syncId, assigned)
                                    categoryMenuExpanded = false
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadsScreen(
    entries: List<DesktopLibraryItem>,
    tasks: List<DesktopDownloadItem>,
    novelTasks: List<DesktopNovelDownloadItem>,
    onOpen: (DesktopLibraryItem) -> Unit,
    onImport: () -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onRetry: (String) -> Unit,
    onRemove: (String) -> Unit,
    onPriority: (String, Int) -> Unit,
    onPriorityNovel: (String, Int) -> Unit,
    onPauseNovel: (String) -> Unit,
    onResumeNovel: (String) -> Unit,
    onRetryNovel: (String) -> Unit,
    onRemoveNovel: (String) -> Unit,
    onOpenNovel: (DesktopNovelDownloadItem) -> Unit,
    policy: DesktopDownloadPolicy,
    onPolicyChange: (DesktopDownloadPolicy) -> Unit,
    backgroundServiceInstalled: Boolean,
    backgroundServiceStatus: DesktopBackgroundServiceStatus?,
    backgroundServiceMessage: String?,
    onInstallBackgroundService: () -> Unit,
    onRemoveBackgroundService: () -> Unit,
) {
    var showDownloadSettings by remember { mutableStateOf(false) }
    var startMenuExpanded by remember { mutableStateOf(false) }
    var endMenuExpanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Offline files", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Text("Manga and novel chapter queues, plus imported offline files", color = Muted, fontSize = 12.sp)
            }
            OutlinedButton(onClick = { showDownloadSettings = !showDownloadSettings }) { Text("Download settings") }
            OutlinedButton(onClick = onImport) { Text("Import") }
        }
        if (showDownloadSettings) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Background download policy", fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Maximum concurrent jobs per queue: " + policy.maxConcurrentPerQueue, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            onPolicyChange(policy.copy(maxConcurrentPerQueue = (policy.maxConcurrentPerQueue - 1).coerceAtLeast(1)))
                        }) { Text("−") }
                        TextButton(onClick = {
                            onPolicyChange(policy.copy(maxConcurrentPerQueue = (policy.maxConcurrentPerQueue + 1).coerceAtMost(4)))
                        }) { Text("+") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = policy.requireUnmeteredNetwork, onCheckedChange = {
                            onPolicyChange(policy.copy(requireUnmeteredNetwork = it))
                        })
                        Text("Require an unmetered network")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = policy.requireExternalPower, onCheckedChange = {
                            onPolicyChange(policy.copy(requireExternalPower = it))
                        })
                        Text("Require external power")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = policy.offPeakOnly, onCheckedChange = {
                            onPolicyChange(policy.copy(offPeakOnly = it))
                        })
                        Text("Restrict downloads to off-peak hours")
                    }
                    if (policy.offPeakOnly) {
                        val hours = listOf("20:00", "21:00", "22:00", "23:00", "00:00", "01:00", "02:00", "03:00", "04:00", "05:00", "06:00", "07:00", "08:00")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box {
                                OutlinedButton(onClick = { startMenuExpanded = true }) { Text("Start " + policy.offPeakStart) }
                                DropdownMenu(expanded = startMenuExpanded, onDismissRequest = { startMenuExpanded = false }) {
                                    hours.forEach { hour ->
                                        DropdownMenuItem(text = { Text(hour) }, onClick = {
                                            onPolicyChange(policy.copy(offPeakStart = hour))
                                            startMenuExpanded = false
                                        })
                                    }
                                }
                            }
                            Box {
                                OutlinedButton(onClick = { endMenuExpanded = true }) { Text("End " + policy.offPeakEnd) }
                                DropdownMenu(expanded = endMenuExpanded, onDismissRequest = { endMenuExpanded = false }) {
                                    hours.forEach { hour ->
                                        DropdownMenuItem(text = { Text(hour) }, onClick = {
                                            onPolicyChange(policy.copy(offPeakEnd = hour))
                                            endMenuExpanded = false
                                        })
                                    }
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = policy.smartDownloadNextChapters > 0, onCheckedChange = {
                            onPolicyChange(policy.copy(smartDownloadNextChapters = if (it) 2 else 0))
                        })
                        Text("Automatically download the next 2 chapters after finishing a chapter")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = policy.notificationsEnabled, onCheckedChange = {
                            onPolicyChange(policy.copy(notificationsEnabled = it))
                        })
                        Text("Show desktop notifications")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Run when Futon is closed", fontWeight = FontWeight.Medium)
                            Text("A five-minute systemd timer resumes queued work. After-logout and post-reboot runs require systemd lingering, which Futon will request when you enable this option.", color = Muted, fontSize = 11.sp)
                        }
                        if (backgroundServiceInstalled) OutlinedButton(onClick = onRemoveBackgroundService) { Text("Disable") }
                        else Button(onClick = onInstallBackgroundService) { Text("Enable") }
                    }
                    backgroundServiceStatus?.let { status ->
                        val state = when {
                            !status.installed -> "not installed"
                            status.timerActive == true && status.workerActive == true -> "timer active; worker running"
                            status.timerActive == true -> "timer active"
                            status.timerActive == false -> "installed but timer inactive"
                            else -> "installed; service status unavailable"
                        }
                        Text(
                            "Systemd: " + state +
                                (status.nextRun?.let { " · next: $it" } ?: "") +
                                (status.lastResult?.let { " · last result: $it" } ?: "") +
                                (status.lingeringEnabled?.let { " · after logout: " + if (it) "enabled" else "disabled" } ?: ""),
                            color = Muted,
                            fontSize = 11.sp,
                        )
                        status.message?.let { Text(it, color = Muted, fontSize = 11.sp) }
                    }
                    backgroundServiceMessage?.let { Text(it, color = Gold, fontSize = 11.sp) }
                    Text("Network, power and time restrictions are checked before tasks start. Queues and files remain local.", color = Muted, fontSize = 11.sp)
                }
            }
        }
        if (tasks.isEmpty() && novelTasks.isEmpty() && entries.isEmpty()) EmptyState("Queue manga or novel chapters for offline reading, or import a local CBZ archive.")
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            items(tasks, key = { it.id }) { task ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(task.mangaTitle, fontWeight = FontWeight.Medium)
                        Text(task.chapterTitle, color = Muted, fontSize = 12.sp)
                        Text(task.status.label + if (task.totalPages > 0) " • ${task.downloadedPages}/${task.totalPages} pages" else "", color = Muted, fontSize = 11.sp)
                        Text("Priority " + task.priority + " • Attempts " + task.attemptCount, color = Muted, fontSize = 10.sp)
                        if (task.error != null) Text(task.error, color = Color(0xFFFFB4A9), fontSize = 11.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { onPriority(task.id, (task.priority - 1).coerceAtLeast(-5)) }) { Text("Lower priority") }
                            TextButton(onClick = { onPriority(task.id, (task.priority + 1).coerceAtMost(5)) }) { Text("Raise priority") }
                            when (task.status) {
                                DesktopDownloadStatus.QUEUED, DesktopDownloadStatus.DOWNLOADING -> OutlinedButton(onClick = { onPause(task.id) }) { Text("Pause") }
                                DesktopDownloadStatus.PAUSED -> Button(onClick = { onResume(task.id) }) { Text("Resume") }
                                DesktopDownloadStatus.FAILED -> Button(onClick = { onRetry(task.id) }) { Text("Retry") }
                                DesktopDownloadStatus.COMPLETED -> Unit
                            }
                            TextButton(onClick = { onRemove(task.id) }) { Text("Remove") }
                        }
                    }
                }
            }
            items(novelTasks, key = { "novel:" + it.id }) { task ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(task.novelTitle, fontWeight = FontWeight.Medium)
                        Text(task.chapterTitle + " • " + task.sourceName, color = Muted, fontSize = 12.sp)
                        Text(
                            task.status.label + " • priority " + task.priority + " • attempts " + task.attemptCount,
                            color = if (task.status == DesktopNovelDownloadStatus.FAILED) Color(0xFFFFB4A9) else Muted,
                            fontSize = 11.sp,
                        )
                        if (task.error != null) Text(task.error, color = Color(0xFFFFB4A9), fontSize = 11.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { onPriorityNovel(task.id, (task.priority - 1).coerceAtLeast(-5)) }) { Text("Lower") }
                            TextButton(onClick = { onPriorityNovel(task.id, (task.priority + 1).coerceAtMost(5)) }) { Text("Raise") }
                            when (task.status) {
                                DesktopNovelDownloadStatus.QUEUED, DesktopNovelDownloadStatus.DOWNLOADING ->
                                    OutlinedButton(onClick = { onPauseNovel(task.id) }) { Text("Pause") }
                                DesktopNovelDownloadStatus.PAUSED ->
                                    Button(onClick = { onResumeNovel(task.id) }) { Text("Resume") }
                                DesktopNovelDownloadStatus.FAILED ->
                                    Button(onClick = { onRetryNovel(task.id) }) { Text("Retry") }
                                DesktopNovelDownloadStatus.COMPLETED ->
                                    Button(onClick = { onOpenNovel(task) }) { Text("Read offline") }
                            }
                            TextButton(onClick = { onRemoveNovel(task.id) }) { Text("Remove") }
                        }
                    }
                }
            }
            items(entries, key = { it.id }) { item -> LibraryRow(item, onClick = { onOpen(item) }) }
        }
    }
}

@Composable
private fun HistoryScreen(
    entries: List<DesktopLibraryItem>,
    onOpenItem: (DesktopLibraryItem) -> Unit,
) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Reading history", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        if (entries.isEmpty()) EmptyState("Books you read on this desktop will appear here.")
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            items(entries.sortedByDescending { it.lastReadAt }, key = { it.id }) { item ->
                LibraryRow(item, onClick = { onOpenItem(item) })
            }
        }
    }
}

@Composable
private fun LibraryRow(item: DesktopLibraryItem, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (item.coverUrl != null) RemoteCover(item.coverUrl, Modifier.size(width = 52.dp, height = 68.dp))
            else Box(
                Modifier.size(width = 52.dp, height = 68.dp).background(PanelRaised, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(item.format?.uppercase() ?: "F", color = Gold, fontSize = 11.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(item.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.sourceName ?: item.format?.uppercase().orEmpty(), color = Muted, fontSize = 11.sp)
                if (item.lastReadAt > 0L) {
                    Text(
                        "Last read • page " + (item.pageIndex + 1) +
                            (item.chapterTitle?.let { " • " + it } ?: ""),
                        color = Muted,
                        fontSize = 11.sp,
                    )
                }
            }
            Text("Open", color = Gold, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ReaderScreen(
    title: String,
    chapterTitle: String?,
    pageIndex: Int,
    pageCount: Int,
    image: ImageBitmap?,
    nextImage: ImageBitmap?,
    text: String?,
    nextText: String?,
    loading: Boolean,
    displayMode: ReaderDisplayMode,
    onDisplayModeChange: (ReaderDisplayMode) -> Unit,
    rightToLeft: Boolean,
    onRightToLeftChange: (Boolean) -> Unit,
    palette: ReaderPalette,
    onPaletteChange: (ReaderPalette) -> Unit,
    fitMode: ReaderFitMode,
    onFitModeChange: (ReaderFitMode) -> Unit,
    orientationMode: ReaderOrientationMode,
    onOrientationModeChange: (ReaderOrientationMode) -> Unit,
    rotationDegrees: Int,
    onRotationDegreesChange: (Int) -> Unit,
    einkMode: Boolean,
    onEinkModeChange: (Boolean) -> Unit,
    einkToneLevels: Int,
    onEinkToneLevelsChange: (Int) -> Unit,
    einkFlashEnabled: Boolean,
    onEinkFlashEnabledChange: (Boolean) -> Unit,
    einkFlashColor: String,
    onEinkFlashColorChange: (String) -> Unit,
    einkHardwareAvailable: Boolean,
    einkHardwareRefresh: Boolean,
    onEinkHardwareRefreshChange: (Boolean) -> Unit,
    einkWaveform: String,
    onEinkWaveformChange: (String) -> Unit,
    cropPercent: Int,
    onCropPercentChange: (Int) -> Unit,
    tapLeftAction: ReaderTapAction,
    onTapLeftActionChange: (ReaderTapAction) -> Unit,
    tapCenterAction: ReaderTapAction,
    onTapCenterActionChange: (ReaderTapAction) -> Unit,
    tapRightAction: ReaderTapAction,
    onTapRightActionChange: (ReaderTapAction) -> Unit,
    doubleTapZoom: Float,
    onDoubleTapZoomChange: (Float) -> Unit,
    onLoadPage: suspend (Int) -> ReaderPageContent,
    canBookmark: Boolean,
    onBookmark: () -> Unit,
    onPageChange: (Int) -> Unit,
    onBack: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    var paletteMenuExpanded by remember { mutableStateOf(false) }
    var fitMenuExpanded by remember { mutableStateOf(false) }
    var orientationMenuExpanded by remember { mutableStateOf(false) }
    var leftActionMenuExpanded by remember { mutableStateOf(false) }
    var centerActionMenuExpanded by remember { mutableStateOf(false) }
    var rightActionMenuExpanded by remember { mutableStateOf(false) }
    var zoomMenuExpanded by remember { mutableStateOf(false) }
    var flashColorMenuExpanded by remember { mutableStateOf(false) }
    var einkToneMenuExpanded by remember { mutableStateOf(false) }
    var einkWaveformMenuExpanded by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var flashVisible by remember { mutableStateOf(false) }
    var previousFlashPage by remember { mutableStateOf(pageIndex) }

    val effectiveDisplayMode = when {
        displayMode == ReaderDisplayMode.WEBTOON -> ReaderDisplayMode.WEBTOON
        orientationMode == ReaderOrientationMode.PORTRAIT_PAGE -> ReaderDisplayMode.PAGED
        orientationMode == ReaderOrientationMode.LANDSCAPE_SPREAD -> ReaderDisplayMode.DOUBLE_PAGE
        else -> displayMode
    }
    val readerBackground = when (palette) {
        ReaderPalette.LIGHT -> Color(0xFFF5F0E6)
        ReaderPalette.SEPIA -> Color(0xFFE8D8B5)
        ReaderPalette.DARK -> Color(0xFF242320)
        ReaderPalette.AMOLED -> Color(0xFF000000)
    }
    val readerForeground = when (palette) {
        ReaderPalette.LIGHT -> Color(0xFF26231E)
        ReaderPalette.SEPIA -> Color(0xFF3B2D1F)
        ReaderPalette.DARK, ReaderPalette.AMOLED -> Color(0xFFECE7DE)
    }
    val imageContentScale = when (fitMode) {
        ReaderFitMode.CONTAIN -> ContentScale.Fit
        ReaderFitMode.COVER -> ContentScale.Crop
        ReaderFitMode.FILL_WIDTH -> ContentScale.FillWidth
        ReaderFitMode.FILL_HEIGHT -> ContentScale.FillHeight
    }
    val imageScale = 1f + cropPercent.coerceIn(0, 40) / 100f
    val imageFilter = remember(einkMode) {
        if (einkMode) ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) else null
    }
    val step = if (effectiveDisplayMode == ReaderDisplayMode.DOUBLE_PAGE) 2 else 1
    val safeLastPage = (pageCount - 1).coerceAtLeast(0)
    val movePrevious = { onPageChange((pageIndex - step).coerceAtLeast(0)) }
    val moveNext = { onPageChange((pageIndex + step).coerceAtMost(safeLastPage)) }

    fun performTapAction(action: ReaderTapAction) {
        when (action) {
            ReaderTapAction.PREVIOUS -> movePrevious()
            ReaderTapAction.NEXT -> moveNext()
            ReaderTapAction.TOGGLE_CONTROLS -> controlsVisible = !controlsVisible
            ReaderTapAction.NONE -> Unit
        }
    }

    LaunchedEffect(focusRequester) {
        focusRequester.requestFocus()
    }
    LaunchedEffect(pageIndex, einkMode, einkFlashEnabled) {
        if (einkMode && einkFlashEnabled && pageIndex != previousFlashPage) {
            flashVisible = true
            delay(90)
            flashVisible = false
        }
        previousFlashPage = pageIndex
    }

    Column(
        Modifier.fillMaxSize()
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> {
                        if (rightToLeft) moveNext() else movePrevious()
                        true
                    }
                    Key.DirectionRight -> {
                        if (rightToLeft) movePrevious() else moveNext()
                        true
                    }
                    Key.PageUp -> {
                        movePrevious()
                        true
                    }
                    Key.PageDown, Key.Spacebar -> {
                        moveNext()
                        true
                    }
                    Key.Escape -> {
                        if (!controlsVisible) controlsVisible = true else onBack()
                        true
                    }
                    else -> false
                }
            },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (controlsVisible) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text(chapterTitle.orEmpty(), color = Muted, fontSize = 12.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (canBookmark) OutlinedButton(onClick = onBookmark, enabled = !loading) { Text("Bookmark") }
                    OutlinedButton(
                        onClick = { onRightToLeftChange(!rightToLeft) },
                        enabled = effectiveDisplayMode != ReaderDisplayMode.WEBTOON,
                    ) { Text(if (rightToLeft) "RTL" else "LTR") }
                    Box {
                        OutlinedButton(onClick = { paletteMenuExpanded = true }) { Text(palette.label) }
                        DropdownMenu(expanded = paletteMenuExpanded, onDismissRequest = { paletteMenuExpanded = false }) {
                            ReaderPalette.entries.forEach { option ->
                                DropdownMenuItem(text = { Text(option.label) }, onClick = {
                                    onPaletteChange(option)
                                    paletteMenuExpanded = false
                                })
                            }
                        }
                    }
                    Box {
                        OutlinedButton(onClick = { fitMenuExpanded = true }) { Text(fitMode.label) }
                        DropdownMenu(expanded = fitMenuExpanded, onDismissRequest = { fitMenuExpanded = false }) {
                            ReaderFitMode.entries.forEach { option ->
                                DropdownMenuItem(text = { Text(option.label) }, onClick = {
                                    onFitModeChange(option)
                                    fitMenuExpanded = false
                                })
                            }
                        }
                    }
                    Box {
                        OutlinedButton(onClick = { orientationMenuExpanded = true }) { Text(orientationMode.label) }
                        DropdownMenu(expanded = orientationMenuExpanded, onDismissRequest = { orientationMenuExpanded = false }) {
                            ReaderOrientationMode.entries.forEach { option ->
                                DropdownMenuItem(text = { Text(option.label) }, onClick = {
                                    onOrientationModeChange(option)
                                    orientationMenuExpanded = false
                                })
                            }
                        }
                    }
                    OutlinedButton(onClick = { onEinkModeChange(!einkMode) }) { Text(if (einkMode) "E-Ink on" else "E-Ink off") }
                    Box {
                        OutlinedButton(onClick = { einkToneMenuExpanded = true }, enabled = einkMode) {
                            Text("$einkToneLevels levels")
                        }
                        DropdownMenu(expanded = einkToneMenuExpanded, onDismissRequest = { einkToneMenuExpanded = false }) {
                            listOf(2, 4, 16).forEach { levels ->
                                DropdownMenuItem(text = { Text("$levels tone levels") }, onClick = {
                                    onEinkToneLevelsChange(levels)
                                    einkToneMenuExpanded = false
                                })
                            }
                        }
                    }
                OutlinedButton(onClick = {
                    onRotationDegreesChange((rotationDegrees + 90) % 360)
                }) { Text("Rotate " + rotationDegrees + "°") }
                    OutlinedButton(onClick = onBack) { Text("Close") }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReaderDisplayMode.entries.forEach { mode ->
                    if (mode == displayMode) Button(onClick = {}, enabled = false) { Text(mode.label) }
                    else OutlinedButton(onClick = { onDisplayModeChange(mode) }) { Text(mode.label) }
                }
                OutlinedButton(onClick = { onEinkFlashEnabledChange(!einkFlashEnabled) }) {
                    Text(if (einkFlashEnabled) "Flash on turn" else "No flash")
                }
                OutlinedButton(
                    onClick = { onEinkHardwareRefreshChange(!einkHardwareRefresh) },
                    enabled = einkMode && einkHardwareAvailable,
                ) {
                    Text(if (einkHardwareRefresh) "Device refresh on" else "Device refresh off")
                }
                Box {
                    OutlinedButton(
                        onClick = { einkWaveformMenuExpanded = true },
                        enabled = einkMode && einkHardwareAvailable && einkHardwareRefresh,
                    ) { Text("Waveform " + einkWaveform) }
                    DropdownMenu(
                        expanded = einkWaveformMenuExpanded,
                        onDismissRequest = { einkWaveformMenuExpanded = false },
                    ) {
                        DesktopEInkHardwareController.supportedWaveforms.sorted().forEach { waveform ->
                            DropdownMenuItem(
                                text = { Text(waveform) },
                                onClick = {
                                    onEinkWaveformChange(waveform)
                                    einkWaveformMenuExpanded = false
                                },
                            )
                        }
                    }
                }
                Box {
                    OutlinedButton(onClick = { flashColorMenuExpanded = true }) { Text("Flash " + einkFlashColor.lowercase()) }
                    DropdownMenu(expanded = flashColorMenuExpanded, onDismissRequest = { flashColorMenuExpanded = false }) {
                        listOf("WHITE", "BLACK").forEach { color ->
                            DropdownMenuItem(text = { Text(color.lowercase().replaceFirstChar { it.uppercase() }) }, onClick = {
                                onEinkFlashColorChange(color)
                                flashColorMenuExpanded = false
                            })
                        }
                    }
                }
                Box {
                    OutlinedButton(onClick = { zoomMenuExpanded = true }) { Text("Double tap " + doubleTapZoom + "x") }
                    DropdownMenu(expanded = zoomMenuExpanded, onDismissRequest = { zoomMenuExpanded = false }) {
                        listOf(1.5f, 2f, 2.5f, 3f, 4f).forEach { value ->
                            DropdownMenuItem(text = { Text(value.toString() + "x") }, onClick = {
                                onDoubleTapZoomChange(value)
                                zoomMenuExpanded = false
                            })
                        }
                    }
                }
            }
            if (einkMode && !einkHardwareAvailable) {
                Text(
                    "Hardware refresh unavailable. Install a device-specific FBInk build with waveform support; " +
                        "set FUTON_FBINK to its executable. Software E-Ink rendering remains active.",
                    color = Muted,
                    fontSize = 11.sp,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Crop", color = Muted, fontSize = 12.sp)
                Slider(
                    value = cropPercent.toFloat(),
                    onValueChange = { onCropPercentChange(it.toInt().coerceIn(0, 40)) },
                    valueRange = 0f..40f,
                    modifier = Modifier.weight(1f),
                )
                Text(cropPercent.toString() + "%", color = Muted, fontSize = 12.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Tap zones", color = Muted, fontSize = 11.sp)
                Box {
                    OutlinedButton(onClick = { leftActionMenuExpanded = true }) { Text("Left: " + tapLeftAction.label) }
                    DropdownMenu(expanded = leftActionMenuExpanded, onDismissRequest = { leftActionMenuExpanded = false }) {
                        ReaderTapAction.entries.forEach { action ->
                            DropdownMenuItem(text = { Text(action.label) }, onClick = {
                                onTapLeftActionChange(action)
                                leftActionMenuExpanded = false
                            })
                        }
                    }
                }
                Box {
                    OutlinedButton(onClick = { centerActionMenuExpanded = true }) { Text("Center: " + tapCenterAction.label) }
                    DropdownMenu(expanded = centerActionMenuExpanded, onDismissRequest = { centerActionMenuExpanded = false }) {
                        ReaderTapAction.entries.forEach { action ->
                            DropdownMenuItem(text = { Text(action.label) }, onClick = {
                                onTapCenterActionChange(action)
                                centerActionMenuExpanded = false
                            })
                        }
                    }
                }
                Box {
                    OutlinedButton(onClick = { rightActionMenuExpanded = true }) { Text("Right: " + tapRightAction.label) }
                    DropdownMenu(expanded = rightActionMenuExpanded, onDismissRequest = { rightActionMenuExpanded = false }) {
                        ReaderTapAction.entries.forEach { action ->
                            DropdownMenuItem(text = { Text(action.label) }, onClick = {
                                onTapRightActionChange(action)
                                rightActionMenuExpanded = false
                            })
                        }
                    }
                }
            }
        }

        if (effectiveDisplayMode == ReaderDisplayMode.WEBTOON) {
            WebtoonReader(
                pageCount = pageCount,
                initialPage = pageIndex,
                onLoadPage = onLoadPage,
                onPageChange = onPageChange,
                textColor = readerForeground,
                backgroundColor = readerBackground,
                modifier = Modifier.fillMaxWidth().weight(1f)
                    .background(readerBackground, RoundedCornerShape(10.dp)),
            )
        } else {
            var zoom by remember(title, chapterTitle) { mutableStateOf(1f) }
            val transformState = rememberTransformableState { zoomChange, _, _ ->
                zoom = (zoom * zoomChange).coerceIn(1f, 4f)
            }
            Box(
                Modifier.fillMaxWidth().weight(1f)
                    .background(readerBackground, RoundedCornerShape(10.dp))
                    .padding(12.dp)
                    .clipToBounds()
                    .transformable(transformState)
                    .pointerInput(pageIndex, pageCount, rightToLeft, effectiveDisplayMode, tapLeftAction, tapCenterAction, tapRightAction) {
                        detectTapGestures(
                            onTap = { offset ->
                                val zone = (offset.x / size.width * 3f).toInt().coerceIn(0, 2)
                                val action = when (zone) {
                                    0 -> tapLeftAction
                                    1 -> tapCenterAction
                                    else -> tapRightAction
                                }
                                performTapAction(action)
                            },
                            onDoubleTap = {
                                zoom = if (zoom > 1f) 1f else doubleTapZoom
                            },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                when {
                    loading -> CircularProgressIndicator()
                    image != null && effectiveDisplayMode == ReaderDisplayMode.DOUBLE_PAGE -> {
                        Row(
                            Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val pages = if (rightToLeft) listOf(nextImage, image) else listOf(image, nextImage)
                            pages.forEachIndexed { index, pageImage ->
                                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                                    if (pageImage != null) {
                                        Image(
                                            bitmap = pageImage,
                                            contentDescription = "Reading page " + (pageIndex + index + 1),
                                            modifier = Modifier.fillMaxSize().graphicsLayer(
                                                scaleX = zoom * imageScale,
                                                scaleY = zoom * imageScale,
                                                rotationZ = rotationDegrees.toFloat(),
                                            ),
                                            contentScale = imageContentScale,
                                            colorFilter = imageFilter,
                                        )
                                    } else if (index == 1) {
                                        Text("End of chapter", color = Muted)
                                    }
                                }
                            }
                        }
                    }
                    image != null -> Image(
                        bitmap = image,
                        contentDescription = "Reading page " + (pageIndex + 1),
                        modifier = Modifier.fillMaxSize().graphicsLayer(
                            scaleX = zoom * imageScale,
                            scaleY = zoom * imageScale,
                            rotationZ = rotationDegrees.toFloat(),
                        ),
                        contentScale = imageContentScale,
                        colorFilter = imageFilter,
                    )
                    text != null -> LazyColumn(Modifier.fillMaxSize().widthIn(max = 900.dp)) {
                        item {
                            Text(
                                text,
                                modifier = Modifier.padding(24.dp),
                                fontSize = 17.sp,
                                lineHeight = 27.sp,
                                color = readerForeground,
                            )
                        }
                    }
                    else -> Text("No page content is available.", color = Muted)
                }
                if (flashVisible) {
                    Box(
                        Modifier.fillMaxSize().background(
                            if (einkFlashColor == "BLACK") Color.Black else Color.White,
                        ),
                    )
                }
            }
        }
        if (controlsVisible) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                OutlinedButton(onClick = movePrevious, enabled = pageIndex > 0 && !loading) { Text("Previous") }
                val displayedPage = if (effectiveDisplayMode == ReaderDisplayMode.DOUBLE_PAGE) {
                    (pageIndex + 1).toString() + "–" +
                        (pageIndex + minOf(2, pageCount - pageIndex)).coerceAtLeast(pageIndex + 1)
                } else (pageIndex + 1).toString()
                Text("  " + displayedPage + " / " + pageCount + "  ", color = Muted)
                Button(onClick = moveNext, enabled = pageIndex < pageCount - 1 && !loading) { Text("Next") }
            }
        }
    }
}

@Composable
private fun WebtoonReader(
    pageCount: Int,
    initialPage: Int,
    onLoadPage: suspend (Int) -> ReaderPageContent,
    onPageChange: (Int) -> Unit,
    textColor: Color,
    backgroundColor: Color,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0)))
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect(onPageChange)
    }
    LazyColumn(
        modifier = modifier,
        state = listState,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items(pageCount, key = { it }) { index ->
            WebtoonPage(index = index, onLoadPage = onLoadPage, textColor = textColor, backgroundColor = backgroundColor)
        }
    }
}

@Composable
private fun WebtoonPage(
    index: Int,
    onLoadPage: suspend (Int) -> ReaderPageContent,
    textColor: Color,
    backgroundColor: Color,
) {
    val latestLoader by rememberUpdatedState(onLoadPage)
    var content by remember(index) { mutableStateOf<ReaderPageContent?>(null) }
    var failure by remember(index) { mutableStateOf<String?>(null) }
    LaunchedEffect(index) {
        try {
            content = latestLoader(index)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            failure = error.message ?: "Unable to load this page."
        }
    }
    Box(
        Modifier.fillMaxWidth().background(backgroundColor).padding(horizontal = 12.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            content?.image != null -> Image(
                bitmap = content!!.image!!,
                contentDescription = "Webtoon page " + (index + 1),
                modifier = Modifier.fillMaxWidth().heightIn(max = 1200.dp),
                contentScale = ContentScale.FillWidth,
            )
            content?.text != null -> Text(
                content!!.text.orEmpty(),
                modifier = Modifier.widthIn(max = 900.dp).fillMaxWidth().padding(24.dp),
                fontSize = 17.sp,
                lineHeight = 27.sp,
                color = textColor,
            )
            failure != null -> Text(failure.orEmpty(), color = Color(0xFFFFB4A9))
            else -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
    }
}


@Composable
private fun NovelWorkspace(
    service: DesktopNovelService,
    libraryStore: DesktopLibraryStore,
    downloadManager: DesktopNovelDownloadManager,
    downloadToOpen: DesktopNovelDownloadItem?,
    speechService: io.github.landwarderer.futon.desktop.reader.DesktopSpeechService,
    speechAvailable: Boolean,
    readerSettings: DesktopNovelReaderSettings,
    onReaderSettingsChange: (DesktopNovelReaderSettings) -> Unit,
    onDownloadedNovelOpened: () -> Unit,
    onLibraryChanged: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var sourceId by remember { mutableStateOf(service.sources.first().id) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<DesktopNovel>>(emptyList()) }
    var selectedDetails by remember { mutableStateOf<DesktopNovelDetails?>(null) }
    var activeChapterIndex by remember { mutableStateOf<Int?>(null) }
    var chapterContent by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var novelSearchOptions by remember { mutableStateOf(DesktopNovelSearchOptions()) }
    var novelFilterOptions by remember { mutableStateOf(DesktopNovelFilterOptions()) }

    LaunchedEffect(sourceId) {
        novelSearchOptions = DesktopNovelSearchOptions()
        novelFilterOptions = DesktopNovelFilterOptions()
        if (sourceId == "lnori") {
            try {
                novelFilterOptions = service.filterOptions(sourceId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                errorMessage = error.message ?: "Unable to load Lnori filter options."
            }
        }
    }

    fun search() {
        scope.launch {
            isLoading = true
            errorMessage = null
            selectedDetails = null
            activeChapterIndex = null
            chapterContent = null
            try {
                results = service.search(sourceId, query, options = novelSearchOptions)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                errorMessage = error.message ?: "Unable to search this light novel source."
            } finally {
                isLoading = false
            }
        }
    }

    fun openNovel(novel: DesktopNovel) {
        scope.launch {
            isLoading = true
            errorMessage = null
            try {
                val details = service.details(novel)
                selectedDetails = details
                libraryStore.trackNovel(details.novel)
                onLibraryChanged()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                errorMessage = error.message ?: "Unable to load this novel."
            } finally {
                isLoading = false
            }
        }
    }

    fun openChapter(index: Int) {
        val details = selectedDetails ?: return
        val chapter = details.chapters.getOrNull(index) ?: return
        scope.launch {
            isLoading = true
            errorMessage = null
            activeChapterIndex = index
            chapterContent = ""
            try {
                val chapterPath = runCatching { Path.of(chapter.url) }.getOrNull()
                val contentText = if (chapterPath != null && Files.isRegularFile(chapterPath)) {
                    withContext(Dispatchers.IO) { Files.readString(chapterPath) }
                } else {
                    service.read(chapter, details.novel.sourceId).text
                }
                chapterContent = contentText
                libraryStore.trackNovel(details.novel)
                libraryStore.updateProgress(
                    id = "novel:${details.novel.sourceId}:${details.novel.id}",
                    chapterTitle = chapter.title,
                    pageIndex = 0,
                    pageCount = 1,
                    chapterId = index.toLong(),
                )
                onLibraryChanged()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                activeChapterIndex = null
                chapterContent = null
                errorMessage = error.message ?: "Unable to load this chapter."
            } finally {
                isLoading = false
            }
        }
    }

    fun openOfflineNovel(item: DesktopLibraryItem) {
        val localPath = item.filePath ?: return
        scope.launch {
            isLoading = true
            errorMessage = null
            try {
                val sourceName = item.sourceName ?: "Offline novel"
                val source = service.sources.firstOrNull { it.name == sourceName }
                val novel = DesktopNovel(
                    id = item.id,
                    sourceId = source?.id ?: sourceName,
                    sourceName = sourceName,
                    title = item.title,
                    url = item.url.orEmpty(),
                    coverUrl = item.coverUrl,
                )
                val chapter = DesktopNovelChapter(
                    id = item.chapterId.toString(),
                    title = item.chapterTitle ?: "Downloaded chapter",
                    url = localPath,
                    index = 0,
                )
                selectedDetails = DesktopNovelDetails(novel, listOf(chapter))
                activeChapterIndex = 0
                chapterContent = withContext(Dispatchers.IO) {
                    DesktopMediaService.loadPage(item, 0).text.orEmpty()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                errorMessage = error.message ?: "Unable to open the downloaded novel chapter."
            } finally {
                isLoading = false
            }
        }
    }

    LaunchedEffect(downloadToOpen?.id, downloadToOpen?.status) {
        val task = downloadToOpen
        if (task != null && task.status == DesktopNovelDownloadStatus.COMPLETED && !task.savedPath.isNullOrBlank()) {
            try {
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
                    url = task.savedPath,
                    index = task.chapterIndex,
                )
                selectedDetails = DesktopNovelDetails(novel, listOf(chapter))
                activeChapterIndex = 0
                val localItem = DesktopLibraryItem(
                    id = "novel-offline:" + task.id,
                    title = task.novelTitle,
                    sourceName = task.sourceName,
                    url = task.novelUrl,
                    publicUrl = task.novelUrl,
                    coverUrl = task.coverUrl,
                    filePath = task.savedPath,
                    format = "epub",
                    isFavorite = false,
                    chapterTitle = task.chapterTitle,
                    chapterId = task.chapterIndex.toLong(),
                    pageCount = 1,
                )
                chapterContent = withContext(Dispatchers.IO) {
                    DesktopMediaService.loadPage(localItem, 0).text.orEmpty()
                }
                errorMessage = null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                errorMessage = error.message ?: "Unable to read the completed novel download."
            } finally {
                onDownloadedNovelOpened()
            }
        }
    }

    val details = selectedDetails
    val chapterIndex = activeChapterIndex
    val chapter = details?.chapters?.getOrNull(chapterIndex ?: -1)
    when {
        details != null && chapter != null && chapterContent != null -> NovelReaderScreen(
            novelTitle = details.novel.title,
            chapter = chapter,
            content = chapterContent.orEmpty(),
            loading = isLoading,
            hasPrevious = chapterIndex!! > 0,
            hasNext = chapterIndex < details.chapters.lastIndex,
            speechService = speechService,
            speechAvailable = speechAvailable,
            settings = readerSettings,
            onSettingsChange = onReaderSettingsChange,
            onBack = { activeChapterIndex = null; chapterContent = null; errorMessage = null },
            onPrevious = { openChapter(chapterIndex - 1) },
            onNext = { openChapter(chapterIndex + 1) },
        )
        details != null -> NovelDetailsScreen(
            details = details,
            loading = isLoading,
            error = errorMessage,
            onBack = { selectedDetails = null; errorMessage = null },
            onRead = ::openChapter,
            onDownload = { index ->
                details.chapters.getOrNull(index)?.let { chapter ->
                    downloadManager.enqueue(details.novel, chapter)
                    errorMessage = null
                }
            },
            onDownloadAll = {
                details.chapters.filterNot { it.isLocked }.forEach { chapter ->
                    downloadManager.enqueue(details.novel, chapter)
                }
                errorMessage = if (details.chapters.all { it.isLocked }) {
                    "All listed chapters are marked as locked by the source."
                } else {
                    null
                }
            },
        )
        else -> NovelBrowseScreen(
            sources = service.sources,
            selectedSourceId = sourceId,
            query = query,
            results = results,
            loading = isLoading,
            error = errorMessage,
            novelFilterOptions = novelFilterOptions,
            novelSearchOptions = novelSearchOptions,
            onNovelSearchOptionsChange = { novelSearchOptions = it },
            recent = libraryStore.load().filter {
                it.format == "novel" ||
                    (it.format == "epub" && it.sourceName != null && it.url != null && it.chapterTitle != null)
            }.take(6),
            onSourceChanged = { sourceId = it; results = emptyList(); errorMessage = null },
            onQueryChanged = { query = it },
            onSearch = ::search,
            onOpen = ::openNovel,
            onResume = { item ->
                if (item.format == "novel-offline" && item.filePath != null) {
                    openOfflineNovel(item)
                } else {
                    val source = service.sources.firstOrNull { it.name == item.sourceName }
                    if (source == null || item.url.isNullOrBlank()) {
                        errorMessage = "This saved novel source is no longer available."
                    } else {
                        openNovel(
                            DesktopNovel(
                                id = item.url,
                                sourceId = source.id,
                                sourceName = source.name,
                                title = item.title,
                                url = item.url,
                                coverUrl = item.coverUrl,
                            ),
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun NovelBrowseScreen(
    sources: List<io.github.landwarderer.futon.desktop.novel.DesktopNovelSource>,
    selectedSourceId: String,
    query: String,
    results: List<DesktopNovel>,
    loading: Boolean,
    error: String?,
    novelFilterOptions: DesktopNovelFilterOptions,
    novelSearchOptions: DesktopNovelSearchOptions,
    onNovelSearchOptionsChange: (DesktopNovelSearchOptions) -> Unit,
    recent: List<DesktopLibraryItem>,
    onSourceChanged: (String) -> Unit,
    onQueryChanged: (String) -> Unit,
    onSearch: () -> Unit,
    onOpen: (DesktopNovel) -> Unit,
    onResume: (DesktopLibraryItem) -> Unit,
) {
    var sourceMenuExpanded by remember { mutableStateOf(false) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var filtersExpanded by remember { mutableStateOf(false) }
    val selectedSource = sources.first { it.id == selectedSourceId }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Light novels", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box {
                OutlinedButton(onClick = { sourceMenuExpanded = true }) { Text(selectedSource.name) }
                DropdownMenu(expanded = sourceMenuExpanded, onDismissRequest = { sourceMenuExpanded = false }) {
                    sources.forEach { source ->
                        DropdownMenuItem(
                            text = { Text(source.name) },
                            onClick = { onSourceChanged(source.id); sourceMenuExpanded = false },
                        )
                    }
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChanged,
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("Search novels") },
            )
            Button(onClick = onSearch, enabled = !loading) { Text("Search") }
        }
        if (selectedSourceId == "lnori") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { filtersExpanded = !filtersExpanded }) {
                    val activeCount = novelSearchOptions.includeTags.size + novelSearchOptions.excludeTags.size
                    Text(if (activeCount == 0) "Tag filters" else "Tag filters ($activeCount)")
                }
                Box {
                    OutlinedButton(onClick = { sortMenuExpanded = true }) {
                        Text("Sort: " + novelSearchOptions.sortOrder.name.lowercase().replaceFirstChar { it.uppercase() })
                    }
                    DropdownMenu(
                        expanded = sortMenuExpanded,
                        onDismissRequest = { sortMenuExpanded = false },
                    ) {
                        DesktopNovelSortOrder.entries.forEach { order ->
                            DropdownMenuItem(
                                text = { Text(order.name.lowercase().replaceFirstChar { it.uppercase() }) },
                                onClick = {
                                    onNovelSearchOptionsChange(novelSearchOptions.copy(sortOrder = order))
                                    sortMenuExpanded = false
                                },
                            )
                        }
                    }
                }
                Text("Include requires every selected tag; exclude removes any matching tag.", color = Muted, fontSize = 10.sp)
            }
            if (filtersExpanded) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Available Lnori tags", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Text("Include", color = Muted, fontSize = 10.sp)
                            Spacer(Modifier.width(20.dp))
                            Text("Exclude", color = Muted, fontSize = 10.sp)
                        }
                        Column {
                            novelFilterOptions.availableTags.forEach { tag ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(tag, modifier = Modifier.weight(1f), fontSize = 12.sp)
                                    Checkbox(
                                        checked = tag in novelSearchOptions.includeTags,
                                        onCheckedChange = { checked ->
                                            val included = novelSearchOptions.includeTags.toMutableSet()
                                            val excluded = novelSearchOptions.excludeTags - tag
                                            if (checked) included += tag else included -= tag
                                            onNovelSearchOptionsChange(
                                                novelSearchOptions.copy(includeTags = included, excludeTags = excluded),
                                            )
                                        },
                                    )
                                    Checkbox(
                                        checked = tag in novelSearchOptions.excludeTags,
                                        onCheckedChange = { checked ->
                                            val excluded = novelSearchOptions.excludeTags.toMutableSet()
                                            val included = novelSearchOptions.includeTags - tag
                                            if (checked) excluded += tag else excluded -= tag
                                            onNovelSearchOptionsChange(
                                                novelSearchOptions.copy(includeTags = included, excludeTags = excluded),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (error != null) Text(error, color = Color(0xFFFFB4A9))
        if (loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        if (recent.isNotEmpty() && results.isEmpty()) {
            Text("Continue reading", color = Muted, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                recent.take(4).forEach { item ->
                    OutlinedButton(onClick = { onResume(item) }) { Text(item.title.take(24), maxLines = 1) }
                }
            }
        }
        if (results.isEmpty() && !loading) {
            EmptyState("Choose a source and search its catalogue. Source availability and selectors depend on each website.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(results, key = { it.id }) { novel ->
                    Card(Modifier.fillMaxWidth().clickable { onOpen(novel) }) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (!novel.coverUrl.isNullOrBlank()) RemoteCover(novel.coverUrl, Modifier.size(width = 54.dp, height = 72.dp))
                            else Box(Modifier.size(width = 54.dp, height = 72.dp).background(PanelRaised, RoundedCornerShape(7.dp)))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(novel.title, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(novel.author ?: novel.sourceName, color = Muted, fontSize = 11.sp)
                                if (novel.tags.isNotEmpty()) {
                                    Text(novel.tags.take(5).joinToString(" · "), color = Muted, fontSize = 10.sp)
                                }
                                if (novel.publishedYear != null || novel.volumeCount != null) {
                                    Text(
                                        listOfNotNull(
                                            novel.publishedYear?.toString(),
                                            novel.volumeCount?.let { "$it volumes" },
                                        ).joinToString(" · "),
                                        color = Muted,
                                        fontSize = 10.sp,
                                    )
                                }
                                novel.description?.let { Text(it, color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 11.sp) }
                            }
                            Text("Open", color = Gold, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NovelDetailsScreen(
    details: DesktopNovelDetails,
    loading: Boolean,
    error: String?,
    onBack: () -> Unit,
    onRead: (Int) -> Unit,
    onDownload: (Int) -> Unit,
    onDownloadAll: () -> Unit,
) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(details.novel.title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text(details.novel.author ?: details.novel.sourceName, color = Muted, fontSize = 12.sp)
            }
            OutlinedButton(onClick = onBack) { Text("Back") }
            Button(
                onClick = onDownloadAll,
                enabled = !loading && details.chapters.any { !it.isLocked },
            ) { Text("Download available") }
        }
        details.novel.description?.let { Text(it, color = Muted, maxLines = 5, overflow = TextOverflow.Ellipsis) }
        if (error != null) Text(error, color = Color(0xFFFFB4A9))
        val availableChapters = details.chapters.count { !it.isLocked }
        val lockedChapters = details.chapters.count { it.isLocked }
        Text(
            "${details.chapters.size} chapters • $availableChapters available" +
                if (lockedChapters > 0) " • $lockedChapters locked" else "",
            color = Muted,
            fontSize = 12.sp,
        )
        if (loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            items(details.chapters, key = { it.id }) { chapter ->
                Row(
                    Modifier.fillMaxWidth().clickable { onRead(chapter.index) }.background(Panel, RoundedCornerShape(8.dp)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(chapter.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (chapter.isLocked) {
                            Text("Locked by source • unlock required", color = Muted, fontSize = 10.sp)
                        }
                    }
                    TextButton(
                        onClick = { onDownload(chapter.index) },
                        enabled = !loading && !chapter.isLocked,
                    ) { Text(if (chapter.isLocked) "Locked" else "Download") }
                    TextButton(onClick = { onRead(chapter.index) }, enabled = !loading) { Text("Read") }
                }
            }
        }
    }
}

private enum class NovelReadingTheme(val label: String) {
    LIGHT("Light"),
    SEPIA("Sepia"),
    DARK("Dark"),
    AMOLED("AMOLED"),
    OLED("OLED"),
    CUSTOM("Custom"),
}

private fun paginateNovelParagraphs(
    paragraphs: List<String>,
    textMeasurer: TextMeasurer,
    textStyle: TextStyle,
    maxWidthPx: Int,
    maxHeightPx: Int,
    paragraphGapPx: Float,
): List<List<String>> {
    if (paragraphs.isEmpty()) return listOf(listOf(""))
    if (maxWidthPx <= 0 || maxHeightPx <= 0) return listOf(paragraphs)

    val pages = mutableListOf<List<String>>()
    val currentPage = mutableListOf<String>()
    var currentHeight = 0f

    fun finishPage() {
        if (currentPage.isNotEmpty()) {
            pages += currentPage.toList()
            currentPage.clear()
            currentHeight = 0f
        }
    }

    fun appendSegment(segment: String, heightPx: Float) {
        if (segment.isBlank()) return
        val gap = if (currentPage.isEmpty()) 0f else paragraphGapPx
        if (currentPage.isNotEmpty() && currentHeight + gap + heightPx > maxHeightPx) {
            finishPage()
        }
        val actualGap = if (currentPage.isEmpty()) 0f else paragraphGapPx
        currentPage += segment
        currentHeight += actualGap + heightPx
    }

    paragraphs.forEach { paragraph ->
        val layout = textMeasurer.measure(
            text = AnnotatedString(paragraph),
            style = textStyle,
            constraints = Constraints(maxWidth = maxWidthPx),
        )
        val paragraphHeight = layout.size.height.toFloat()
        if (paragraphHeight <= maxHeightPx) {
            appendSegment(paragraph, paragraphHeight)
            return@forEach
        }

        // Long paragraphs are split only at measured line boundaries, never in the middle of a word.
        finishPage()
        var firstLine = 0
        while (firstLine < layout.lineCount) {
            val availableHeight = (maxHeightPx - currentHeight -
                if (currentPage.isEmpty()) 0f else paragraphGapPx).coerceAtLeast(0f)
            var nextLine = firstLine
            var segmentHeight = 0f

            while (nextLine < layout.lineCount) {
                val lineHeight = layout.getLineBottom(nextLine) - layout.getLineTop(nextLine)
                if (segmentHeight + lineHeight > availableHeight && nextLine > firstLine) break
                if (segmentHeight + lineHeight > availableHeight && currentPage.isNotEmpty()) break
                segmentHeight += lineHeight
                nextLine++
                if (segmentHeight >= availableHeight) break
            }

            if (nextLine == firstLine) {
                finishPage()
                continue
            }

            val start = layout.getLineStart(firstLine)
            val end = layout.getLineEnd(nextLine - 1)
            val segment = paragraph.substring(start, end).trim()
            appendSegment(segment, segmentHeight)
            firstLine = nextLine
            if (firstLine < layout.lineCount) finishPage()
        }
    }

    finishPage()
    return pages.ifEmpty { listOf(listOf("")) }
}

@Composable
private fun NovelReaderScreen(
    novelTitle: String,
    chapter: DesktopNovelChapter,
    content: String,
    loading: Boolean,
    hasPrevious: Boolean,
    hasNext: Boolean,
    speechService: io.github.landwarderer.futon.desktop.reader.DesktopSpeechService,
    speechAvailable: Boolean,
    settings: DesktopNovelReaderSettings,
    onSettingsChange: (DesktopNovelReaderSettings) -> Unit,
    onBack: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    var themeMenuExpanded by remember { mutableStateOf(false) }
    var fontMenuExpanded by remember { mutableStateOf(false) }
    var alignmentMenuExpanded by remember { mutableStateOf(false) }
    var modeMenuExpanded by remember { mutableStateOf(false) }
    var speechError by remember { mutableStateOf<String?>(null) }
    var currentPage by remember(chapter.id, content) { mutableStateOf(0) }
    val theme = runCatching { NovelReadingTheme.valueOf(settings.theme) }.getOrDefault(NovelReadingTheme.DARK)
    val readerBackground = when (theme) {
        NovelReadingTheme.LIGHT -> Color(0xFFF5F0E6)
        NovelReadingTheme.SEPIA -> Color(0xFFE8D8B5)
        NovelReadingTheme.DARK -> Color(0xFF242320)
        NovelReadingTheme.AMOLED, NovelReadingTheme.OLED -> Color.Black
        NovelReadingTheme.CUSTOM -> parseNovelReaderColor(settings.customBackgroundColor, Color(0xFF141414))
    }
    val readerForeground = when (theme) {
        NovelReadingTheme.LIGHT -> Color(0xFF26231E)
        NovelReadingTheme.SEPIA -> Color(0xFF3B2D1F)
        NovelReadingTheme.DARK, NovelReadingTheme.AMOLED, NovelReadingTheme.OLED -> Color(0xFFECE7DE)
        NovelReadingTheme.CUSTOM -> parseNovelReaderColor(settings.customTextColor, Color(0xFFE0E0E0))
    }
    val fontFamily = when (settings.fontFamily) {
        "sans-serif" -> FontFamily.SansSerif
        "monospace" -> FontFamily.Monospace
        else -> FontFamily.Serif
    }
    val textAlignment = if (settings.textAlignment == "JUSTIFY") TextAlign.Justify else TextAlign.Start
    val paragraphs = remember(content) {
        content.split(Regex("\\n\\s*\\n"))
            .map(String::trim)
            .filter(String::isNotEmpty)
            .ifEmpty { listOf(content) }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(novelTitle, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(chapter.title, color = Muted, fontSize = 12.sp)
            }
            TextButton(onClick = { onSettingsChange(settings.copy(fontSizeSp = (settings.fontSizeSp - 1f).coerceAtLeast(12f))) }) { Text("A−") }
            Text(settings.fontSizeSp.toInt().toString() + " sp", color = Muted, fontSize = 11.sp)
            TextButton(onClick = { onSettingsChange(settings.copy(fontSizeSp = (settings.fontSizeSp + 1f).coerceAtMost(36f))) }) { Text("A+") }
            Box {
                OutlinedButton(onClick = { themeMenuExpanded = true }) { Text(theme.label) }
                DropdownMenu(expanded = themeMenuExpanded, onDismissRequest = { themeMenuExpanded = false }) {
                    NovelReadingTheme.entries.forEach { option ->
                        DropdownMenuItem(text = { Text(option.label) }, onClick = {
                            onSettingsChange(settings.copy(theme = option.name))
                            themeMenuExpanded = false
                        })
                    }
                }
            }
            Box {
                OutlinedButton(onClick = { fontMenuExpanded = true }) { Text(settings.fontFamily) }
                DropdownMenu(expanded = fontMenuExpanded, onDismissRequest = { fontMenuExpanded = false }) {
                    listOf("serif", "sans-serif", "monospace").forEach { family ->
                        DropdownMenuItem(text = { Text(family) }, onClick = {
                            onSettingsChange(settings.copy(fontFamily = family))
                            fontMenuExpanded = false
                        })
                    }
                }
            }
            Box {
                OutlinedButton(onClick = { alignmentMenuExpanded = true }) { Text(settings.textAlignment) }
                DropdownMenu(expanded = alignmentMenuExpanded, onDismissRequest = { alignmentMenuExpanded = false }) {
                    listOf("LEFT", "JUSTIFY").forEach { alignment ->
                        DropdownMenuItem(text = { Text(alignment) }, onClick = {
                            onSettingsChange(settings.copy(textAlignment = alignment))
                            alignmentMenuExpanded = false
                        })
                    }
                }
            }
            Box {
                OutlinedButton(onClick = { modeMenuExpanded = true }) { Text(if (settings.readingMode == "PAGED") "Paged" else "Scroll") }
                DropdownMenu(expanded = modeMenuExpanded, onDismissRequest = { modeMenuExpanded = false }) {
                    listOf("CONTINUOUS_SCROLL", "PAGED").forEach { mode ->
                        DropdownMenuItem(text = { Text(if (mode == "PAGED") "Paged" else "Continuous scroll") }, onClick = {
                            currentPage = 0
                            onSettingsChange(settings.copy(readingMode = mode))
                            modeMenuExpanded = false
                        })
                    }
                }
            }
            OutlinedButton(
                onClick = {
                    speechError = null
                    runCatching { speechService.speak(content) }
                        .onFailure { speechError = it.message ?: "Unable to start text-to-speech." }
                },
                enabled = speechAvailable && !loading,
            ) { Text("Speak") }
            OutlinedButton(onClick = speechService::stop) { Text("Stop voice") }
            OutlinedButton(onClick = onBack) { Text("Close") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Line spacing", color = Muted, fontSize = 11.sp)
            Slider(
                value = settings.lineSpacingMultiplier,
                onValueChange = { onSettingsChange(settings.copy(lineSpacingMultiplier = it)) },
                valueRange = 1f..2.4f,
                modifier = Modifier.weight(1f),
            )
            Text("%.1fx".format(settings.lineSpacingMultiplier), color = Muted, fontSize = 11.sp)
            Spacer(Modifier.width(8.dp))
            Text("Paragraph gap", color = Muted, fontSize = 11.sp)
            Slider(
                value = settings.paragraphMarginEm,
                onValueChange = { onSettingsChange(settings.copy(paragraphMarginEm = it)) },
                valueRange = 0f..3f,
                modifier = Modifier.weight(1f),
            )
            Text("%.1f".format(settings.paragraphMarginEm), color = Muted, fontSize = 11.sp)
            Spacer(Modifier.width(8.dp))
            Text("Margins", color = Muted, fontSize = 11.sp)
            Slider(
                value = settings.pageMarginDp.toFloat(),
                onValueChange = { onSettingsChange(settings.copy(pageMarginDp = it.toInt())) },
                valueRange = 0f..48f,
                modifier = Modifier.weight(1f),
            )
            Text(settings.pageMarginDp.toString() + " dp", color = Muted, fontSize = 11.sp)
        }
        if (theme == NovelReadingTheme.CUSTOM) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = settings.customBackgroundColor,
                    onValueChange = { onSettingsChange(settings.copy(customBackgroundColor = it.uppercase())) },
                    modifier = Modifier.weight(1f),
                    label = { Text("Background color (#RRGGBB)") },
                    singleLine = true,
                    isError = runCatching { settings.copy(customBackgroundColor = settings.customBackgroundColor).validated() }.isFailure,
                )
                OutlinedTextField(
                    value = settings.customTextColor,
                    onValueChange = { onSettingsChange(settings.copy(customTextColor = it.uppercase())) },
                    modifier = Modifier.weight(1f),
                    label = { Text("Text color (#RRGGBB)") },
                    singleLine = true,
                    isError = runCatching { settings.copy(customTextColor = settings.customTextColor).validated() }.isFailure,
                )
            }
        }
        if (speechError != null) Text(speechError.orEmpty(), color = Color(0xFFFFB4A9), fontSize = 11.sp)
        if (!speechAvailable) Text("Install espeak-ng or espeak to enable text-to-speech.", color = Muted, fontSize = 11.sp)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val density = LocalDensity.current
            val pageMargin = settings.pageMarginDp.dp
            val textWidthPx = with(density) {
                minOf((maxWidth - pageMargin * 2).coerceAtLeast(1.dp), 900.dp).roundToPx()
            }
            // Reserve the bottom navigation row and inter-item spacing before measuring a page.
            val textHeightPx = with(density) {
                (maxHeight - 52.dp - pageMargin * 2).coerceAtLeast(1.dp).roundToPx()
            }
            val paragraphGap = (settings.fontSizeSp * settings.paragraphMarginEm).dp
            val paragraphGapPx = with(density) { paragraphGap.toPx() }
            val textStyle = TextStyle(
                fontSize = settings.fontSizeSp.sp,
                lineHeight = (settings.fontSizeSp * settings.lineSpacingMultiplier).sp,
                color = readerForeground,
                fontFamily = fontFamily,
                textAlign = textAlignment,
            )
            val textMeasurer = rememberTextMeasurer()
            val pages = remember(
                paragraphs,
                textMeasurer,
                textStyle,
                textWidthPx,
                textHeightPx,
                paragraphGapPx,
                settings.readingMode,
            ) {
                if (settings.readingMode == "PAGED") {
                    paginateNovelParagraphs(
                        paragraphs = paragraphs,
                        textMeasurer = textMeasurer,
                        textStyle = textStyle,
                        maxWidthPx = textWidthPx,
                        maxHeightPx = textHeightPx,
                        paragraphGapPx = paragraphGapPx,
                    )
                } else {
                    listOf(paragraphs)
                }
            }
            val totalPages = pages.size.coerceAtLeast(1)
            val safePage = currentPage.coerceIn(0, totalPages - 1)
            val visibleParagraphs = if (settings.readingMode == "PAGED") pages[safePage] else paragraphs

            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier.fillMaxWidth().weight(1f)
                        .background(readerBackground, RoundedCornerShape(10.dp))
                        .padding(pageMargin),
                ) {
                    when {
                        loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                        else -> SelectionContainer {
                            LazyColumn(Modifier.fillMaxSize().widthIn(max = 900.dp)) {
                                itemsIndexed(visibleParagraphs) { index, paragraph ->
                                    Text(
                                        paragraph,
                                        modifier = Modifier.fillMaxWidth(),
                                        fontSize = settings.fontSizeSp.sp,
                                        lineHeight = (settings.fontSizeSp * settings.lineSpacingMultiplier).sp,
                                        color = readerForeground,
                                        fontFamily = fontFamily,
                                        textAlign = textAlignment,
                                    )
                                    if (index < visibleParagraphs.lastIndex) {
                                        Spacer(Modifier.height(paragraphGap))
                                    }
                                }
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (settings.readingMode == "PAGED") {
                        OutlinedButton(
                            onClick = { currentPage = (safePage - 1).coerceAtLeast(0) },
                            enabled = safePage > 0 && !loading,
                        ) {
                            Text("Previous page")
                        }
                        Text("  Page " + (safePage + 1) + " / " + totalPages + "  ", color = Muted)
                        Button(
                            onClick = { currentPage = (safePage + 1).coerceAtMost(totalPages - 1) },
                            enabled = safePage < totalPages - 1 && !loading,
                        ) {
                            Text("Next page")
                        }
                        Spacer(Modifier.width(12.dp))
                    }
                    OutlinedButton(onClick = onPrevious, enabled = hasPrevious && !loading) { Text("Previous chapter") }
                    Spacer(Modifier.width(12.dp))
                    Button(onClick = onNext, enabled = hasNext && !loading) { Text("Next chapter") }
                }
            }
        }
    }
}

private fun parseNovelReaderColor(value: String, fallback: Color): Color {
    val rgb = value.removePrefix("#").toLongOrNull(16) ?: return fallback
    if (rgb !in 0..0xFFFFFF) return fallback
    return Color(0xFF000000L or rgb)
}

@Composable
private fun SyncScreen(
    state: DesktopSyncState,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleAutoSync: (Boolean) -> Unit,
    onRotateMasterPassword: (String, String) -> Unit,
    onExportRecovery: () -> Pair<String, String>,
    onResolveConflict: (DesktopConflictResolution) -> Unit,
    onSignIn: (String, String, String) -> Unit,
    onRegister: (String, String, String) -> Unit,
    onSync: () -> Unit,
    onSignOut: () -> Unit,
) {
    var serverUrl by remember(state.serverUrl) { mutableStateOf(state.serverUrl) }
    var email by remember(state.email) { mutableStateOf(state.email.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var createAccount by remember { mutableStateOf(false) }
    var showPasswordChangeDialog by remember { mutableStateOf(false) }
    var oldMasterPassword by remember { mutableStateOf("") }
    var newMasterPassword by remember { mutableStateOf("") }
    var confirmMasterPassword by remember { mutableStateOf("") }
    var recoveryKit by remember { mutableStateOf<Pair<String, String>?>(null) }
    var recoveryError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().widthIn(max = 760.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Sync with Futon on Android", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                        Text("Optional. It remains disabled until you turn it on.", color = Muted, fontSize = 12.sp)
                    }
                    Switch(checked = state.enabled, onCheckedChange = onToggleEnabled, enabled = !state.isSyncing)
                }
                Text(
                    "When enabled, desktop and phone synchronize encrypted full-vault snapshots and per-record " +
                        "history, categories, favorites, and bookmarks. Phone-only settings, source preferences, " +
                        "tracking, statistics, and saved filters are preserved. The master password is never stored. " +
                        "When Linux Secret Service is available, the bearer token and vault key are saved in the OS " +
                        "keyring; the separate local vault cache remains encrypted.",
                    color = Muted,
                    fontSize = 13.sp,
                )
            }
        }
        if (!state.enabled) {
            EmptyState("Phone sync is off. Local reading and downloads work without an account.")
        } else if (state.signedIn) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Connected account", fontWeight = FontWeight.SemiBold)
                    Text(state.email.orEmpty())
                    Text(state.serverUrl, color = Muted, fontSize = 12.sp)
                    Text("Vault version: " + state.remoteVersion, color = Muted, fontSize = 12.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Automatic sync", fontWeight = FontWeight.Medium)
                            Text("Sync every 15 minutes while Futon is running.", color = Muted, fontSize = 11.sp)
                        }
                        Switch(checked = state.autoSyncEnabled, onCheckedChange = onToggleAutoSync, enabled = !state.isSyncing)
                    }
                    if (state.lastSyncedAt > 0L) {
                        Text(
                            "Last sync: " + java.time.Instant.ofEpochMilli(state.lastSyncedAt),
                            color = Muted,
                            fontSize = 12.sp,
                        )
                    }
                    if (state.conflict != null) {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Sync conflict detected", color = Color(0xFFFFD08A), fontWeight = FontWeight.SemiBold)
                                Text(state.conflict.message, color = Muted, fontSize = 12.sp)
                                Text("Phone vault version: " + state.conflict.remoteVersion, color = Muted, fontSize = 11.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { onResolveConflict(DesktopConflictResolution.KEEP_DESKTOP) }, enabled = !state.isSyncing) { Text("Keep desktop") }
                                    OutlinedButton(onClick = { onResolveConflict(DesktopConflictResolution.USE_PHONE) }, enabled = !state.isSyncing) { Text("Use phone") }
                                    Button(onClick = { onResolveConflict(DesktopConflictResolution.MERGE_BOTH) }, enabled = !state.isSyncing) { Text("Merge both") }
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = onSync, enabled = !state.isSyncing) {
                            if (state.isSyncing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            else Text("Sync now")
                        }
                        OutlinedButton(onClick = { showPasswordChangeDialog = true }, enabled = !state.isSyncing) {
                            Text("Change password")
                        }
                        OutlinedButton(
                            onClick = {
                                recoveryError = null
                                recoveryKit = runCatching(onExportRecovery).getOrElse {
                                    recoveryError = it.message ?: "Unable to generate a recovery kit."
                                    null
                                }
                            },
                            enabled = !state.isSyncing,
                        ) { Text("Recovery kit") }
                        OutlinedButton(onClick = onSignOut, enabled = !state.isSyncing) { Text("Sign out") }
                    }
                    if (recoveryError != null) Text(recoveryError.orEmpty(), color = Color(0xFFFFB4A9), fontSize = 12.sp)
                }
            }
        } else {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Connect to your phone account", fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        label = { Text("Sync server URL (HTTPS)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text("Email") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Master password") },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = createAccount, onCheckedChange = { createAccount = it })
                        Text("Create a new sync account")
                    }
                    Button(
                        onClick = {
                            if (createAccount) onRegister(serverUrl, email, password)
                            else onSignIn(serverUrl, email, password)
                            password = ""
                        },
                        enabled = email.isNotBlank() && password.isNotEmpty() && serverUrl.isNotBlank(),
                    ) {
                        Text(if (createAccount) "Create account" else "Connect account")
                    }
                }
            }
        }
        if (showPasswordChangeDialog) {
        AlertDialog(
            onDismissRequest = { showPasswordChangeDialog = false },
            title = { Text("Change Futon master password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Your existing vault key is rewrapped with the new password. The encrypted phone vault itself is not re-encrypted.", color = Muted, fontSize = 12.sp)
                    OutlinedTextField(
                        value = oldMasterPassword,
                        onValueChange = { oldMasterPassword = it },
                        label = { Text("Current master password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = newMasterPassword,
                        onValueChange = { newMasterPassword = it },
                        label = { Text("New master password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = confirmMasterPassword,
                        onValueChange = { confirmMasterPassword = it },
                        label = { Text("Confirm new master password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        isError = confirmMasterPassword.isNotEmpty() && confirmMasterPassword != newMasterPassword,
                    )
                    if (confirmMasterPassword.isNotEmpty() && confirmMasterPassword != newMasterPassword) {
                        Text("The new passwords do not match.", color = Color(0xFFFFB4A9), fontSize = 11.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRotateMasterPassword(oldMasterPassword, newMasterPassword)
                        oldMasterPassword = ""
                        newMasterPassword = ""
                        confirmMasterPassword = ""
                        showPasswordChangeDialog = false
                    },
                    enabled = oldMasterPassword.isNotEmpty() &&
                        newMasterPassword.isNotEmpty() &&
                        newMasterPassword == confirmMasterPassword &&
                        oldMasterPassword != newMasterPassword,
                ) { Text("Change password") }
            },
            dismissButton = {
                TextButton(onClick = {
                    oldMasterPassword = ""
                    newMasterPassword = ""
                    confirmMasterPassword = ""
                    showPasswordChangeDialog = false
                }) { Text("Cancel") }
            },
        )
    }

    recoveryKit?.let { (recoveryCode, recoveryJson) ->
        AlertDialog(
            onDismissRequest = { recoveryKit = null },
            title = { Text("Futon recovery kit") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Save the JSON recovery file, then store this recovery code separately (for example, offline). Anyone with both can unlock your encrypted Futon vault.", color = Muted, fontSize = 12.sp)
                    Text("Recovery code", fontWeight = FontWeight.SemiBold)
                    SelectionContainer {
                        Text(recoveryCode, color = Gold, fontWeight = FontWeight.Bold)
                    }
                    Text("The recovery file does not contain your master password or login token.", color = Muted, fontSize = 11.sp)
                }
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        try {
                            val selected = withContext(Dispatchers.IO) {
                                DesktopFileDialogs.saveFile("Save Futon recovery kit", "futon-recovery-kit.json")
                            }
                            if (selected != null) {
                                withContext(Dispatchers.IO) { saveRecoveryKit(selected, recoveryJson) }
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Throwable) {
                            recoveryError = error.message ?: "Unable to save the recovery kit."
                        } finally {
                            recoveryKit = null
                        }
                    }
                }) { Text("Save recovery file") }
            },
            dismissButton = {
                TextButton(onClick = { recoveryKit = null }) { Text("Close") }
            },
        )
    }

    if (state.message != null) Text(state.message, color = Gold, fontSize = 12.sp)
        if (state.error != null) Text(state.error, color = Color(0xFFFFB4A9), fontSize = 12.sp)
        Text(
            "Run Sync on both devices after reading or editing your library. Full snapshots preserve Android-only " +
                "settings and tracking data; granular sync exchanges reading progress, favorites, categories, and bookmarks.",
            color = Muted,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun SettingsScreen(
    sourceCount: Int,
    libraryPath: String,
    syncEnabled: Boolean,
    readerSettingsError: String?,
    onResetReaderSettings: () -> Unit,
) {
    Column(Modifier.fillMaxSize().widthIn(max = 760.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Application", fontWeight = FontWeight.SemiBold)
                Text("Futon desktop 10.0.0")
                Text("Parser sources available: " + sourceCount, color = Muted, fontSize = 12.sp)
                Text("Local library data: " + libraryPath, color = Muted, fontSize = 12.sp)
            }
        }
        if (readerSettingsError != null) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Reader preferences could not be loaded", color = Color(0xFFFFB4A9), fontWeight = FontWeight.SemiBold)
                    Text(readerSettingsError, color = Muted, fontSize = 12.sp)
                    Text(
                        "Futon has started with default reader settings and has not overwritten the damaged file.",
                        color = Muted,
                        fontSize = 12.sp,
                    )
                    Button(onClick = onResetReaderSettings) { Text("Reset reader preferences") }
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Privacy", fontWeight = FontWeight.SemiBold)
                Text("Phone sync: " + if (syncEnabled) "enabled" else "disabled")
                Text("The desktop app does not start account synchronization unless you enable it and sign in.", color = Muted)
                Text("Local library metadata is stored with owner-only permissions where the filesystem supports POSIX permissions.", color = Muted)
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Supported local formats", fontWeight = FontWeight.SemiBold)
                Text("CBZ image archives, PDF documents, and EPUB novels.")
                Text("RAR archives and Android-specific extensions are not yet available in the desktop target.", color = Muted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun RemoteCover(url: String?, modifier: Modifier = Modifier) {
    var image by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        image = if (url.isNullOrBlank()) null else withContext(Dispatchers.IO) {
            runCatching {
                val connection = URL(url).openConnection().apply {
                    connectTimeout = 12_000
                    readTimeout = 20_000
                }
                connection.getInputStream().use { input ->
                    DesktopImageDecoder.decode(input.readNBytes(DesktopImageDecoder.MAX_ENCODED_BYTES + 1))
                        ?.toComposeImageBitmap()
                }
            }.getOrNull()
        }
    }
    if (image != null) {
        Image(
            bitmap = image!!,
            contentDescription = null,
            modifier = modifier,
            contentScale = ContentScale.Crop,
        )
    } else {
        Box(modifier.background(PanelRaised, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
            Text("F", color = Gold, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun EmptyState(message: String) {
    Box(Modifier.fillMaxWidth().padding(26.dp), contentAlignment = Alignment.Center) {
        Text(message, color = Muted)
    }
}

private suspend fun loadRemoteImage(
    context: DesktopMangaLoaderContext,
    parser: MangaParser?,
    url: String,
    einkToneLevels: Int? = null,
    refreshHardware: Boolean = false,
    hardwareWaveform: String = "AUTO",
    hardwareFlash: Boolean = false,
    requestHeaders: Map<String, String> = emptyMap(),
): ImageBitmap? {
    val builder = Request.Builder().url(url).get()
    parser?.source?.let { builder.tag(org.koitharu.kotatsu.parsers.model.MangaSource::class.java, it) }
    parser?.getRequestHeaders()?.forEach { (name, value) -> builder.header(name, value) }
    requestHeaders.forEach { (name, value) -> builder.header(name, value) }
    return context.httpClient.newCall(builder.build()).execute().use { response ->
        val responseBody = response.body ?: return@use null
        if (!response.isSuccessful) {
            val sample = responseBody.byteStream().use { it.readNBytes(64 * 1024) }
            val message = DesktopSourceChallengeDetector.message(
                parser?.source?.name ?: "This source",
                response.code,
                String(sample, Charsets.UTF_8),
            )
            throw IOException(message ?: "HTTP ${response.code} while loading the manga page.")
        }
        val bytes = responseBody.byteStream().use {
            it.readNBytes(DesktopImageDecoder.MAX_ENCODED_BYTES + 1)
        }
        DesktopSourceChallengeDetector.message(
            parser?.source?.name ?: "This source",
            response.code,
            String(bytes.take(64 * 1024).toByteArray(), Charsets.UTF_8),
        )?.let { throw IOException(it) }
        val decoded = DesktopImageDecoder.decode(bytes) ?: return@use null
        val rendered = einkToneLevels?.let { DesktopEInkRenderer.render(decoded, it) } ?: decoded
        if (refreshHardware && einkToneLevels != null) {
            DesktopEInkHardwareController.refresh(rendered, hardwareWaveform, hardwareFlash)
        }
        rendered.toComposeImageBitmap()
    }
}

private fun libraryPathDescription(): String {
    val xdg = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
    return (xdg?.let { Path.of(it) } ?: Path.of(System.getProperty("user.home"), ".local", "share"))
        .resolve("futon")
        .toString()
}


@Composable
private fun BookmarksScreen(
    bookmarks: List<DesktopSyncedBookmark>,
    mutationsEnabled: Boolean,
    onRemove: (Long, Long) -> Unit,
) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Bookmarks shared with your phone", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        Text("These encrypted bookmark records are synchronized with Futon on Android.", color = Muted, fontSize = 12.sp)
        if (bookmarks.isEmpty()) {
            EmptyState("No synchronized bookmarks. Use Bookmark page while reading a remote chapter.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(bookmarks, key = { "${it.mangaId}:${it.pageId}" }) { bookmark ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(bookmark.mangaTitle, fontWeight = FontWeight.SemiBold)
                                Text(bookmark.sourceName, color = Muted, fontSize = 11.sp)
                                Text(
                                    "Chapter ${bookmark.chapterId} • page ${bookmark.page + 1} • ${(bookmark.percent * 100).toInt()}%",
                                    color = Muted,
                                    fontSize = 11.sp,
                                )
                            }
                            OutlinedButton(
                                onClick = { onRemove(bookmark.mangaId, bookmark.pageId) },
                                enabled = mutationsEnabled,
                            ) {
                                Text("Remove")
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun saveRecoveryKit(destination: Path, contents: String) {
    val directory = destination.toAbsolutePath().parent
        ?: throw IllegalArgumentException("Choose a valid recovery-file destination.")
    require(Files.isDirectory(directory)) { "The selected recovery-file directory does not exist." }
    val temporary = Files.createTempFile(directory, ".futon-recovery-", ".tmp")
    val ownerOnly = setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
    try {
        Files.writeString(
            temporary,
            contents,
            Charsets.UTF_8,
            StandardOpenOption.WRITE,
            StandardOpenOption.TRUNCATE_EXISTING,
        )
        runCatching { Files.setPosixFilePermissions(temporary, ownerOnly) }
        try {
            Files.move(
                temporary,
                destination,
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING)
        }
        runCatching { Files.setPosixFilePermissions(destination, ownerOnly) }
    } finally {
        Files.deleteIfExists(temporary)
    }
}

private const val AUTO_SYNC_INTERVAL_MS = 15L * 60L * 1000L


@Composable
private fun SourceAuthenticationScreen(
    sources: List<ParserMangaSource>,
    novelSources: List<io.github.landwarderer.futon.desktop.novel.DesktopNovelSource>,
    parserContext: DesktopMangaLoaderContext,
    sessionManager: io.github.landwarderer.futon.desktop.source.DesktopSourceSessionManager,
    onTest: (ParserMangaSource) -> Unit,
    testing: Boolean,
    testMessage: String?,
) {
    val scope = rememberCoroutineScope()
    var novelSourceTab by remember { mutableStateOf(false) }
    var selectedSourceName by remember(sources, novelSources) { mutableStateOf(sources.firstOrNull()?.name.orEmpty()) }
    var selectedNovelSourceId by remember(novelSources) { mutableStateOf(novelSources.firstOrNull()?.id.orEmpty()) }
    val selectedSource = if (novelSourceTab) null else sources.firstOrNull { it.name == selectedSourceName }
    val selectedNovelSource = if (novelSourceTab) novelSources.firstOrNull { it.id == selectedNovelSourceId } else null
    val sessionName = selectedNovelSource?.name ?: selectedSourceName
    val savedSession = remember(sessionName) { sessionManager.load(sessionName) }
    val parserConfigKeys = remember(selectedSourceName) {
        selectedSource?.let { source ->
            runCatching {
                val parser = parserContext.newDesktopParserInstance(source)
                val keys = arrayListOf<ConfigKey<*>>()
                parser.onCreateConfig(keys)
                keys
            }.getOrDefault(emptyList())
        }.orEmpty()
    }
    var sourceConfigValues by remember(sessionName) {
        mutableStateOf(if (novelSourceTab) emptyMap() else parserContext.sourceConfigStore.snapshot(sessionName))
    }
    var imageServerMenuExpanded by remember(sessionName) { mutableStateOf(false) }
    var headers by remember(sessionName) {
        mutableStateOf(savedSession.headers.entries.joinToString("\n") { entry -> entry.key + ": " + entry.value })
    }
    var cookies by remember(sessionName) { mutableStateOf(savedSession.cookieHeader) }
    var message by remember(sessionName) { mutableStateOf<String?>(null) }
    var persisted by remember(sessionName) { mutableStateOf(sessionManager.isPersisted(sessionName)) }
    val firefoxProfiles = remember { FirefoxCookieImporter.discoverProfiles() }
    var selectedFirefoxProfile by remember(firefoxProfiles) {
        mutableStateOf(firefoxProfiles.firstOrNull())
    }
    var firefoxProfileMenuExpanded by remember { mutableStateOf(false) }
    val chromiumProfiles = remember { ChromiumCookieImporter.discoverProfiles() }
    var selectedChromiumProfile by remember(chromiumProfiles) {
        mutableStateOf(chromiumProfiles.firstOrNull())
    }
    var chromiumProfileMenuExpanded by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }

    fun saveSourceConfig(key: String, value: String?) {
        runCatching {
            parserContext.sourceConfigStore.put(sessionName, key, value)
            sourceConfigValues = parserContext.sourceConfigStore.snapshot(sessionName)
            message = "Source setting saved. New parser requests will use this value."
        }.onFailure {
            message = it.message ?: "Unable to save this source setting."
        }
    }

    Column(Modifier.fillMaxSize().widthIn(max = 900.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Source authentication", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Configure HTTP headers and browser cookies for sources that require an account or a browser challenge. " +
                "Only enter credentials for sites you are permitted to access.",
            color = Muted,
            fontSize = 12.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { novelSourceTab = false; menuExpanded = false }) {
                Text("Manga sources")
            }
            OutlinedButton(onClick = { novelSourceTab = true; menuExpanded = false }) {
                Text("Light novel sources")
            }
        }
        Box {
            OutlinedButton(
                onClick = { menuExpanded = true },
                enabled = if (novelSourceTab) novelSources.isNotEmpty() else sources.isNotEmpty(),
            ) {
                Text(selectedNovelSource?.name ?: selectedSource?.title ?: "No sources available")
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                if (novelSourceTab) {
                    novelSources.forEach { source ->
                        DropdownMenuItem(
                            text = { Text(source.name) },
                            onClick = { selectedNovelSourceId = source.id; menuExpanded = false },
                        )
                    }
                } else {
                    sources.forEach { source ->
                        DropdownMenuItem(
                            text = { Text(source.title) },
                            onClick = { selectedSourceName = source.name; menuExpanded = false },
                        )
                    }
                }
            }
        }
        if (selectedSource != null && parserConfigKeys.isNotEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Parser source settings", fontWeight = FontWeight.SemiBold)
                    Text(
                        "These settings are stored per source and read when new parser instances are created.",
                        color = Muted,
                        fontSize = 11.sp,
                    )
                    parserConfigKeys.forEach { key ->
                        when (key) {
                            is ConfigKey.Domain -> {
                                OutlinedTextField(
                                    value = sourceConfigValues[key.key] ?: key.defaultValue,
                                    onValueChange = { saveSourceConfig(key.key, it) },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Source domain / mirror") },
                                    singleLine = true,
                                    supportingText = { Text("Default: " + key.defaultValue) },
                                )
                            }
                            is ConfigKey.UserAgent -> {
                                OutlinedTextField(
                                    value = sourceConfigValues[key.key] ?: key.defaultValue,
                                    onValueChange = { saveSourceConfig(key.key, it) },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("User agent") },
                                    singleLine = true,
                                    supportingText = { Text("Default: " + key.defaultValue) },
                                )
                            }
                            is ConfigKey.ShowSuspiciousContent -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Show suspicious content")
                                        Text("Include items flagged by the source.", color = Muted, fontSize = 11.sp)
                                    }
                                    Switch(
                                        checked = sourceConfigValues[key.key]?.toBooleanStrictOrNull() ?: key.defaultValue,
                                        onCheckedChange = { saveSourceConfig(key.key, it.toString()) },
                                    )
                                }
                            }
                            is ConfigKey.SplitByTranslations -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Split by translations")
                                        Text("Separate source listings by translation group when supported.", color = Muted, fontSize = 11.sp)
                                    }
                                    Switch(
                                        checked = sourceConfigValues[key.key]?.toBooleanStrictOrNull() ?: key.defaultValue,
                                        onCheckedChange = { saveSourceConfig(key.key, it.toString()) },
                                    )
                                }
                            }
                            is ConfigKey.PreferredImageServer -> {
                                val selectedValue = sourceConfigValues[key.key] ?: key.defaultValue.orEmpty()
                                Box {
                                    OutlinedButton(onClick = { imageServerMenuExpanded = true }) {
                                        Text(key.presetValues[selectedValue] ?: "Automatic image server")
                                    }
                                    DropdownMenu(
                                        expanded = imageServerMenuExpanded,
                                        onDismissRequest = { imageServerMenuExpanded = false },
                                    ) {
                                        key.presetValues.forEach { (value, label) ->
                                            DropdownMenuItem(
                                                text = { Text(label ?: "Automatic") },
                                                onClick = {
                                                    saveSourceConfig(key.key, value.orEmpty())
                                                    imageServerMenuExpanded = false
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                            is ConfigKey.DisableUpdateChecking -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Disable background update checks")
                                        Text("Manual browsing remains available.", color = Muted, fontSize = 11.sp)
                                    }
                                    Switch(
                                        checked = sourceConfigValues[key.key]?.toBooleanStrictOrNull() ?: key.defaultValue,
                                        onCheckedChange = { saveSourceConfig(key.key, it.toString()) },
                                    )
                                }
                            }
                            is ConfigKey.InterceptCloudflare -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Enable Cloudflare interception")
                                        Text("Uses only challenge handling implemented by the parser.", color = Muted, fontSize = 11.sp)
                                    }
                                    Switch(
                                        checked = sourceConfigValues[key.key]?.toBooleanStrictOrNull() ?: key.defaultValue,
                                        onCheckedChange = { saveSourceConfig(key.key, it.toString()) },
                                    )
                                }
                            }
                        }
                    }
                    TextButton(onClick = {
                        parserConfigKeys.forEach { key -> parserContext.sourceConfigStore.put(sessionName, key.key, null) }
                        sourceConfigValues = parserContext.sourceConfigStore.snapshot(sessionName)
                        message = "Parser settings restored to the source defaults."
                    }) { Text("Reset parser settings") }
                }
            }
        }
        if (selectedSource != null || selectedNovelSource != null) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Custom HTTP headers", fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = headers,
                        onValueChange = { headers = it; message = null },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp),
                        label = { Text("One header per line") },
                        placeholder = { Text("Authorization: Bearer …\nX-Api-Key: …") },
                        minLines = 3,
                    )
                    Text("Browser cookies", fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = cookies,
                        onValueChange = { cookies = it; message = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Cookie header") },
                        placeholder = { Text("session=…; cf_clearance=…") },
                        singleLine = true,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (persisted) "Saved in Linux Secret Service" else "Not saved to the keyring")
                            Text(
                                "Futon does not write these secrets to JSON files. Without an unlocked Secret Service, " +
                                    "the session remains in memory until Futon closes.",
                                color = Muted,
                                fontSize = 11.sp,
                            )
                        }
                        OutlinedButton(onClick = {
                            val result = runCatching {
                                sessionManager.save(sessionName, headers, cookies)
                            }.getOrElse {
                                message = it.message ?: "Unable to save source settings."
                                return@OutlinedButton
                            }
                            persisted = result.persistedToKeyring
                            message = result.message
                        }) { Text("Save session") }
                    }
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Browser cookie import", fontWeight = FontWeight.SemiBold)
                            Text(
                                "Complete a login or browser challenge in the browser, then import cookies that match this source.",
                                color = Muted,
                                fontSize = 11.sp,
                            )
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        val sourceUrl = selectedNovelSource?.baseUrl ?: selectedSource?.let {
                                            "https://" + parserContext.newDesktopParserInstance(it).domain
                                        } ?: error("Choose a source first.")
                                        require(Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                                            "This desktop session does not expose a default browser."
                                        }
                                        Desktop.getDesktop().browse(URI(sourceUrl))
                                        message = "Opened $sourceUrl. Complete the site's login or challenge, then import the browser cookies."
                                    }.onFailure {
                                        message = it.message ?: "Unable to open the source in your browser."
                                    }
                                },
                                enabled = selectedSource != null || selectedNovelSource != null,
                            ) { Text("Open source in browser") }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(Modifier.weight(1f)) {
                                    OutlinedButton(
                                        onClick = { firefoxProfileMenuExpanded = true },
                                        enabled = firefoxProfiles.isNotEmpty(),
                                    ) {
                                        Text(selectedFirefoxProfile?.name ?: "No Firefox profile found")
                                    }
                                    DropdownMenu(
                                        expanded = firefoxProfileMenuExpanded,
                                        onDismissRequest = { firefoxProfileMenuExpanded = false },
                                    ) {
                                        firefoxProfiles.forEach { profile ->
                                            DropdownMenuItem(
                                                text = { Text(profile.name) },
                                                onClick = {
                                                    selectedFirefoxProfile = profile
                                                    firefoxProfileMenuExpanded = false
                                                },
                                            )
                                        }
                                    }
                                }
                                Button(
                                    onClick = {
                                        scope.launch {
                                            try {
                                                val result = withContext(Dispatchers.IO) {
                                                    val sourceUrl = when {
                                                        selectedNovelSource != null -> selectedNovelSource.baseUrl.toHttpUrl()
                                                        selectedSource != null -> {
                                                            val domain = parserContext.newDesktopParserInstance(selectedSource).domain
                                                            HttpUrl.Builder().scheme("https").host(domain).build()
                                                        }
                                                        else -> error("Choose a source first.")
                                                    }
                                                    val database = selectedFirefoxProfile?.cookiesDatabase
                                                        ?: DesktopFileDialogs.openFile("Select Firefox cookies.sqlite", "cookies.sqlite")
                                                        ?: return@withContext null
                                                    val imported = FirefoxCookieImporter.readCookies(database, sourceUrl)
                                                    sessionManager.importBrowserCookies(sessionName, imported.cookies)
                                                }
                                                if (result != null) {
                                                    persisted = result.persistedToKeyring
                                                    message = result.message
                                                }
                                            } catch (failure: CancellationException) {
                                                throw failure
                                            } catch (failure: Throwable) {
                                                message = failure.message ?: "Unable to import Firefox cookies."
                                            }
                                        }
                                    },
                                    enabled = firefoxProfiles.isNotEmpty() || selectedSource != null || selectedNovelSource != null,
                                ) { Text("Import Firefox cookies") }
                            }
                            if (selectedFirefoxProfile != null) {
                                Text(
                                    selectedFirefoxProfile!!.directory.toString(),
                                    color = Muted,
                                    fontSize = 10.sp,
                                )
                            } else {
                                Text(
                                    "No default profile was discovered. Choose cookies.sqlite from your Firefox profile directory.",
                                    color = Muted,
                                    fontSize = 10.sp,
                                )
                            }
                            Text("Chrome, Chromium, Brave, Edge, Vivaldi and Opera profiles", fontWeight = FontWeight.Medium, fontSize = 12.sp)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(Modifier.weight(1f)) {
                                    OutlinedButton(
                                        onClick = { chromiumProfileMenuExpanded = true },
                                        enabled = chromiumProfiles.isNotEmpty(),
                                    ) {
                                        Text(
                                            selectedChromiumProfile?.let { "${it.browser} — ${it.name}" }
                                                ?: "No Chromium-based browser profile found",
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = chromiumProfileMenuExpanded,
                                        onDismissRequest = { chromiumProfileMenuExpanded = false },
                                    ) {
                                        chromiumProfiles.forEach { profile ->
                                            DropdownMenuItem(
                                                text = { Text("${profile.browser} — ${profile.name}") },
                                                onClick = {
                                                    selectedChromiumProfile = profile
                                                    chromiumProfileMenuExpanded = false
                                                },
                                            )
                                        }
                                    }
                                }
                                Button(
                                    onClick = {
                                        scope.launch {
                                            try {
                                                val result = withContext(Dispatchers.IO) {
                                                    val sourceUrl = when {
                                                        selectedNovelSource != null -> selectedNovelSource.baseUrl.toHttpUrl()
                                                        selectedSource != null -> {
                                                            val domain = parserContext.newDesktopParserInstance(selectedSource).domain
                                                            HttpUrl.Builder().scheme("https").host(domain).build()
                                                        }
                                                        else -> error("Choose a source first.")
                                                    }
                                                    val profile = selectedChromiumProfile
                                                        ?: error("Choose a Chromium-based browser profile first.")
                                                    val imported = ChromiumCookieImporter.readCookies(profile, sourceUrl)
                                                    sessionManager.importBrowserCookies(sessionName, imported.cookies)
                                                }
                                                persisted = result.persistedToKeyring
                                                message = result.message
                                            } catch (failure: CancellationException) {
                                                throw failure
                                            } catch (failure: Throwable) {
                                                message = failure.message ?: "Unable to import Chromium-based browser cookies."
                                            }
                                        }
                                    },
                                    enabled = chromiumProfiles.isNotEmpty() &&
                                        (selectedSource != null || selectedNovelSource != null),
                                ) { Text("Import cookies") }
                            }
                            selectedChromiumProfile?.let { profile ->
                                Text(profile.cookiesDatabase.toString(), color = Muted, fontSize = 10.sp)
                            }
                            Text("Safari browser cookies", fontWeight = FontWeight.Medium, fontSize = 12.sp)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    "Import Safari's native Cookies.binarycookies file on macOS. Close Safari before importing.",
                                    color = Muted,
                                    fontSize = 10.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            try {
                                                val result = withContext(Dispatchers.IO) {
                                                    val sourceUrl = when {
                                                        selectedNovelSource != null -> selectedNovelSource.baseUrl.toHttpUrl()
                                                        selectedSource != null -> {
                                                            val domain = parserContext.newDesktopParserInstance(selectedSource).domain
                                                            HttpUrl.Builder().scheme("https").host(domain).build()
                                                        }
                                                        else -> error("Choose a source first.")
                                                    }
                                                    val database = SafariCookieImporter.discoverCookieFile()
                                                        ?: DesktopFileDialogs.openFile(
                                                            "Select Safari Cookies.binarycookies",
                                                            "Cookies.binarycookies",
                                                        )
                                                        ?: return@withContext null
                                                    val imported = SafariCookieImporter.readCookies(database, sourceUrl)
                                                    sessionManager.importBrowserCookies(sessionName, imported.cookies)
                                                }
                                                if (result != null) {
                                                    persisted = result.persistedToKeyring
                                                    message = result.message
                                                }
                                            } catch (failure: CancellationException) {
                                                throw failure
                                            } catch (failure: Throwable) {
                                                message = failure.message ?: "Unable to import Safari cookies."
                                            }
                                        }
                                    },
                                    enabled = selectedSource != null || selectedNovelSource != null,
                                ) { Text("Import Safari cookies") }
                            }
                            Text("Portable cookies.txt export", fontWeight = FontWeight.Medium, fontSize = 12.sp)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    "Import a Netscape-format cookies.txt exported by a browser extension. This also works for Safari exports on macOS.",
                                    color = Muted,
                                    fontSize = 10.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            try {
                                                val result = withContext(Dispatchers.IO) {
                                                    val sourceUrl = when {
                                                        selectedNovelSource != null -> selectedNovelSource.baseUrl.toHttpUrl()
                                                        selectedSource != null -> {
                                                            val domain = parserContext.newDesktopParserInstance(selectedSource).domain
                                                            HttpUrl.Builder().scheme("https").host(domain).build()
                                                        }
                                                        else -> error("Choose a source first.")
                                                    }
                                                    val selected = DesktopFileDialogs.openFile(
                                                        "Select exported cookies.txt",
                                                        "cookies.txt",
                                                    ) ?: return@withContext null
                                                    val imported = NetscapeCookieImporter.readCookies(selected, sourceUrl)
                                                    sessionManager.importBrowserCookies(sessionName, imported.cookies)
                                                }
                                                if (result != null) {
                                                    persisted = result.persistedToKeyring
                                                    message = result.message
                                                }
                                            } catch (failure: CancellationException) {
                                                throw failure
                                            } catch (failure: Throwable) {
                                                message = failure.message ?: "Unable to import the cookies.txt export."
                                            }
                                        }
                                    },
                                    enabled = selectedSource != null || selectedNovelSource != null,
                                ) { Text("Import cookies.txt") }
                            }
                            Text(
                                "Automatic CAPTCHA or anti-bot challenge solving is not performed. Open the source in your browser, complete the challenge yourself, then import the matching cookies.",
                                color = Muted,
                                fontSize = 10.sp,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    val target = when {
                                        selectedNovelSource != null -> selectedNovelSource.baseUrl
                                        selectedSource != null -> {
                                            val domain = parserContext.newDesktopParserInstance(selectedSource).domain
                                            "https://$domain"
                                        }
                                        else -> error("Choose a source first.")
                                    }
                                    Desktop.getDesktop().browse(URI(target))
                                    message = "Opened the source in your browser. Complete any challenge there, then import its cookies."
                                }.onFailure {
                                    message = it.message ?: "Unable to open the source in your browser."
                                }
                            },
                            enabled = selectedSource != null || selectedNovelSource != null,
                        ) { Text("Open source in browser") }
                        if (selectedSource != null) {
                            Button(onClick = { onTest(selectedSource) }, enabled = !testing) {
                                if (testing) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                else Text("Test source")
                            }
                        }
                        OutlinedButton(onClick = {
                            sessionManager.clear(sessionName)
                            headers = ""
                            cookies = ""
                            persisted = false
                            message = "Saved credentials cleared."
                        }) { Text("Clear credentials") }
                    }
                    message?.let { Text(it, color = Gold, fontSize = 12.sp) }
                    testMessage?.let { Text(it, color = Muted, fontSize = 12.sp) }
                }
            }
        }
    }
}


@Composable
private fun ExtensionManagementScreen(
    manager: io.github.landwarderer.futon.desktop.extensions.DesktopExtensionManager,
    installed: List<io.github.landwarderer.futon.desktop.extensions.DesktopInstalledExtension>,
    repositoryManager: io.github.landwarderer.futon.desktop.extensions.DesktopExtensionRepositoryManager,
    repositoryState: io.github.landwarderer.futon.desktop.extensions.DesktopExtensionRepositoryState,
    context: DesktopMangaLoaderContext,
) {
    val scope = rememberCoroutineScope()
    val nativeSources = remember(installed) { manager.sources() }
    var suwayomiSources by remember {
        mutableStateOf<List<io.github.landwarderer.futon.desktop.extensions.SuwayomiDesktopSource>>(emptyList())
    }
    val sources = nativeSources + suwayomiSources
    var suwayomiBaseUrl by remember { mutableStateOf("http://127.0.0.1:4567") }
    var suwayomiUsername by remember { mutableStateOf("") }
    var suwayomiPassword by remember { mutableStateOf("") }
    var suwayomiCookie by remember { mutableStateOf("") }
    var suwayomiClient by remember {
        mutableStateOf<io.github.landwarderer.futon.desktop.extensions.SuwayomiServerClient?>(null)
    }
    var connectingSuwayomi by remember { mutableStateOf(false) }
    var extensionPageUrls by remember { mutableStateOf<List<String>>(emptyList()) }
    var extensionPageIndex by remember { mutableStateOf(0) }
    var extensionPageImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var extensionPageHeaders by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var candidate by remember { mutableStateOf<io.github.landwarderer.futon.desktop.extensions.DesktopExtensionCandidate?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var downloadUrl by remember { mutableStateOf("") }
    var repositoryUrl by remember { mutableStateOf("") }
    var checkingDownload by remember { mutableStateOf(false) }
    var selectedSourceId by remember(nativeSources) { mutableStateOf(nativeSources.firstOrNull()?.id.orEmpty()) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<io.github.landwarderer.futon.desktop.extensions.FutonDesktopManga>>(emptyList()) }
    var chapters by remember { mutableStateOf<List<io.github.landwarderer.futon.desktop.extensions.FutonDesktopChapter>>(emptyList()) }
    var selectedManga by remember { mutableStateOf<io.github.landwarderer.futon.desktop.extensions.FutonDesktopManga?>(null) }
    var readingTitle by remember { mutableStateOf<String?>(null) }
    var readingContent by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var catalogMode by remember(selectedSourceId) { mutableStateOf("POPULAR") }
    var catalogPage by remember(selectedSourceId) { mutableStateOf(1) }
    var searchFilters by remember(selectedSourceId) {
        mutableStateOf<List<io.github.landwarderer.futon.desktop.extensions.FutonDesktopFilter>>(emptyList())
    }
    var filterMenus by remember { mutableStateOf(emptySet<String>()) }
    val selectedSource = sources.firstOrNull { it.id == selectedSourceId }

    LaunchedEffect(selectedSource) {
        results = emptyList()
        selectedManga = null
        chapters = emptyList()
        readingContent = null
        extensionPageUrls = emptyList()
        extensionPageImage = null
        extensionPageHeaders = emptyMap()
        searchFilters = try {
            selectedSource?.searchFilters().orEmpty()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Throwable) {
            error = failure.message ?: "Unable to load extension source filters."
            emptyList()
        }
        catalogPage = 1
    }

    fun loadCatalog(page: Int = catalogPage) {
        val source = selectedSource ?: return
        scope.launch {
            loading = true
            error = null
            try {
                catalogPage = page.coerceAtLeast(1)
                results = when (catalogMode) {
                    "LATEST" -> source.latestUpdates(catalogPage)
                    "SEARCH" -> source.search(query, catalogPage, searchFilters)
                    else -> source.popular(catalogPage)
                }
                selectedManga = null
                chapters = emptyList()
                readingContent = null
                extensionPageUrls = emptyList()
                extensionPageImage = null
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                error = failure.message ?: "Extension catalogue request failed."
            } finally {
                loading = false
            }
        }
    }

    fun loadExternalPage(index: Int) {
        val imageUrl = extensionPageUrls.getOrNull(index) ?: return
        scope.launch {
            loading = true
            error = null
            extensionPageImage = null
            try {
                val suwayomiSource = selectedSource as? io.github.landwarderer.futon.desktop.extensions.SuwayomiDesktopSource
                val refreshedHeaders = suwayomiSource?.imageRequestHeadersForPage().orEmpty()
                val pageHeaders = buildMap {
                    putAll(refreshedHeaders)
                    extensionPageHeaders["Referer"]?.let { put("Referer", it) }
                }
                extensionPageImage = withContext(Dispatchers.IO) {
                    loadRemoteImage(
                        context,
                        null,
                        imageUrl,
                        requestHeaders = pageHeaders,
                    )
                }
                extensionPageIndex = index
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                error = failure.message ?: "Unable to load the extension page."
            } finally {
                loading = false
            }
        }
    }

    fun connectSuwayomi(refresh: Boolean = false) {
        scope.launch {
            connectingSuwayomi = true
            error = null
            try {
                val client = if (refresh) {
                    suwayomiClient ?: throw IllegalStateException("Connect a Suwayomi server first.")
                } else {
                    io.github.landwarderer.futon.desktop.extensions.SuwayomiServerClient(
                        baseUrl = suwayomiBaseUrl,
                        username = suwayomiUsername,
                        password = suwayomiPassword,
                        cookieHeader = suwayomiCookie,
                        httpClient = context.httpClient,
                    )
                }
                val discovered = client.discoverSources()
                suwayomiClient = client
                suwayomiSources = discovered
                if (discovered.isNotEmpty()) {
                    selectedSourceId = discovered.first().id
                    query = ""
                    results = emptyList()
                    selectedManga = null
                    chapters = emptyList()
                }
                suwayomiPassword = ""
                suwayomiCookie = ""
                extensionPageUrls = emptyList()
                extensionPageImage = null
                if (discovered.isEmpty()) {
                    error = "Connected to Suwayomi, but no compatible sources are installed. Install Mihon/Tachiyomi APK extensions in Suwayomi first."
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                error = failure.message ?: "Unable to connect to Suwayomi."
            } finally {
                connectingSuwayomi = false
            }
        }
    }

    fun chooseExtension() {
        scope.launch {
            error = null
            try {
                val selected = withContext(Dispatchers.IO) {
                    DesktopFileDialogs.openFile("Install signed Futon Desktop extension", "extension.jar")
                } ?: return@launch
                candidate = withContext(Dispatchers.IO) { manager.inspect(selected) }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Throwable) {
                error = failure.message ?: "The selected extension is invalid."
                candidate = null
            }
        }
    }

    Column(Modifier.fillMaxSize().widthIn(max = 1000.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Desktop extensions", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Install signed JVM .jar extensions directly, or connect a running Suwayomi server to browse and read " +
                "sources provided by Mihon/Tachiyomi APK extensions.",
            color = Muted,
            fontSize = 12.sp,
        )
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Extension trust", fontWeight = FontWeight.SemiBold)
                Text(
                    "Extensions execute with the same permissions as Futon and can access files and network resources " +
                        "available to your user account. There is no Java in-process sandbox. Install only code from " +
                        "publishers you trust and verify the displayed SHA-256 signing fingerprint.",
                    color = Muted,
                    fontSize = 12.sp,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(installed.size.toString() + " installed", modifier = Modifier.weight(1f), color = Muted)
                    Button(onClick = ::chooseExtension) { Text("Choose local JAR") }
                    OutlinedButton(onClick = { manager.reload() }) { Text("Reload") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = downloadUrl,
                        onValueChange = { downloadUrl = it },
                        modifier = Modifier.weight(1f),
                        label = { Text("HTTPS extension JAR URL") },
                        singleLine = true,
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                checkingDownload = true
                                error = null
                                try {
                                    candidate?.let(manager::discard)
                                    candidate = manager.downloadAndInspect(downloadUrl)
                                    downloadUrl = ""
                                } catch (failure: CancellationException) {
                                    throw failure
                                } catch (failure: Throwable) {
                                    error = failure.message ?: "Unable to inspect the downloaded extension."
                                } finally {
                                    checkingDownload = false
                                }
                            }
                        },
                        enabled = !checkingDownload && downloadUrl.isNotBlank(),
                    ) {
                        if (checkingDownload) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        else Text("Download and inspect")
                    }
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Mihon/Tachiyomi compatibility (Suwayomi)", fontWeight = FontWeight.SemiBold)
                Text(
                    "Run Suwayomi-Server separately from Futon and configure that server with its own Java 21+ runtime. Suwayomi executes Mihon/Tachiyomi APK/DEX extensions; Futon only connects to its GraphQL API and image endpoint. Android code is never loaded into the Futon process.",
                    color = Muted,
                    fontSize = 11.sp,
                )
                OutlinedTextField(
                    value = suwayomiBaseUrl,
                    onValueChange = { suwayomiBaseUrl = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Suwayomi server URL") },
                    singleLine = true,
                    enabled = suwayomiClient == null && !connectingSuwayomi,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = suwayomiUsername,
                        onValueChange = { suwayomiUsername = it },
                        modifier = Modifier.weight(1f),
                        label = { Text("Username (optional)") },
                        singleLine = true,
                        enabled = suwayomiClient == null && !connectingSuwayomi,
                    )
                    OutlinedTextField(
                        value = suwayomiPassword,
                        onValueChange = { suwayomiPassword = it },
                        modifier = Modifier.weight(1f),
                        label = { Text("Password (optional)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        enabled = suwayomiClient == null && !connectingSuwayomi,
                    )
                }
                OutlinedTextField(
                    value = suwayomiCookie,
                    onValueChange = { suwayomiCookie = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Session cookie (optional, for simple_login)") },
                    placeholder = { Text("session=…; suwayomi-server-token=…") },
                    singleLine = true,
                    enabled = suwayomiClient == null && !connectingSuwayomi,
                )
                Text(
                    "Supports ui_login JWT, basic_auth, and a browser session cookie for simple_login. " +
                        "Open Suwayomi in your browser, sign in, and paste its session cookie only when using simple_login.",
                    color = Muted,
                    fontSize = 10.sp,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (suwayomiClient != null) {
                            "Connected • " + suwayomiSources.size + " sources"
                        } else {
                            "Not connected"
                        },
                        modifier = Modifier.weight(1f),
                        color = Muted,
                        fontSize = 11.sp,
                    )
                    if (suwayomiClient != null) {
                        OutlinedButton(
                            onClick = { connectSuwayomi(refresh = true) },
                            enabled = !connectingSuwayomi,
                        ) { Text("Refresh sources") }
                        TextButton(onClick = {
                            suwayomiClient = null
                            suwayomiSources = emptyList()
                            suwayomiUsername = ""
                            suwayomiPassword = ""
                            suwayomiCookie = ""
                            extensionPageUrls = emptyList()
                            extensionPageImage = null
                            extensionPageHeaders = emptyMap()
                            extensionPageIndex = 0
                            readingContent = null
                            readingTitle = null
                            selectedManga = null
                            chapters = emptyList()
                            results = emptyList()
                            selectedSourceId = nativeSources.firstOrNull()?.id.orEmpty()
                        }) { Text("Disconnect") }
                    } else {
                        Button(
                            onClick = { connectSuwayomi() },
                            enabled = !connectingSuwayomi && suwayomiBaseUrl.isNotBlank(),
                        ) {
                            if (connectingSuwayomi) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                            else Text("Connect")
                        }
                    }
                }
                Text(
                    "Credentials stay in memory for this session. Remote servers must use HTTPS; plain HTTP is allowed only for localhost.",
                    color = Muted,
                    fontSize = 10.sp,
                )
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Extension repositories", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Repositories provide signed JAR catalogues. Every download is checksum-checked and still requires explicit publisher trust.",
                            color = Muted,
                            fontSize = 11.sp,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                try {
                                    repositoryManager.refreshAll()
                                } catch (failure: CancellationException) {
                                    throw failure
                                } catch (failure: Throwable) {
                                    error = failure.message ?: "Unable to refresh extension repositories."
                                }
                            }
                        },
                        enabled = !repositoryState.refreshing && repositoryState.repositories.isNotEmpty(),
                    ) {
                        if (repositoryState.refreshing) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        else Text("Refresh")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = repositoryUrl,
                        onValueChange = { repositoryUrl = it },
                        modifier = Modifier.weight(1f),
                        label = { Text("HTTPS repository manifest URL") },
                        singleLine = true,
                    )
                    Button(
                        onClick = {
                            runCatching {
                                repositoryManager.addRepository(repositoryUrl)
                                repositoryUrl = ""
                            }.onFailure { error = it.message ?: "Unable to add this repository." }
                        },
                        enabled = repositoryUrl.isNotBlank(),
                    ) { Text("Add") }
                }
                if (repositoryState.repositories.isEmpty()) {
                    Text("No extension repositories configured.", color = Muted, fontSize = 11.sp)
                } else {
                    repositoryState.repositories.forEach { repository ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(repository.name, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    repository.url + " • " + repository.extensionCount + " extensions",
                                    color = Muted,
                                    fontSize = 10.sp,
                                )
                                repository.error?.let { Text(it, color = Color(0xFFFFB4A9), fontSize = 10.sp) }
                            }
                            TextButton(onClick = {
                                runCatching { repositoryManager.removeRepository(repository.url) }
                                    .onFailure { error = it.message ?: "Unable to remove this repository." }
                            }) { Text("Remove") }
                        }
                    }
                }
                if (repositoryState.extensions.isNotEmpty()) {
                    Text("Available from repositories", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    LazyColumn(Modifier.heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(
                            repositoryState.extensions,
                            key = { it.repositoryUrl + ":" + it.id },
                        ) { entry ->
                            Card(Modifier.fillMaxWidth()) {
                                Row(
                                    Modifier.fillMaxWidth().padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(entry.name, fontWeight = FontWeight.Medium)
                                        Text(entry.id + " • " + entry.version, color = Muted, fontSize = 10.sp)
                                        Text("Publisher SHA-256: " + entry.signerSha256, color = Muted, fontSize = 9.sp)
                                        Text("Repository: " + entry.repositoryName, color = Muted, fontSize = 9.sp)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                checkingDownload = true
                                                error = null
                                                try {
                                                    candidate?.let(manager::discard)
                                                    candidate = repositoryManager.inspectExtension(entry, manager)
                                                } catch (failure: CancellationException) {
                                                    throw failure
                                                } catch (failure: Throwable) {
                                                    error = failure.message ?: "Unable to verify repository extension."
                                                } finally {
                                                    checkingDownload = false
                                                }
                                            }
                                        },
                                        enabled = !checkingDownload,
                                    ) {
                                        if (checkingDownload) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                        else Text("Verify and install")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        error?.let { Text(it, color = Color(0xFFFFB4A9), fontSize = 12.sp) }
        if (installed.isEmpty()) EmptyState("No desktop extensions are installed.")
        else {
            LazyColumn(Modifier.heightIn(max = 270.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                items(installed, key = { it.id }) { extension ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(extension.name, fontWeight = FontWeight.SemiBold)
                                    Text(extension.id + " • " + extension.version, color = Muted, fontSize = 11.sp)
                                }
                                OutlinedButton(onClick = {
                                    runCatching { manager.uninstall(extension.id) }
                                        .onFailure { error = it.message ?: "Unable to remove this extension." }
                                }) { Text("Remove") }
                            }
                            Text("Publisher SHA-256: " + extension.signerSha256, color = Muted, fontSize = 10.sp)
                            Text("Sources: " + extension.sourceCount, color = Muted, fontSize = 11.sp)
                            extension.error?.let { Text(it, color = Color(0xFFFFB4A9), fontSize = 11.sp) }
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = PanelRaised)
        Text("Extension-provided sources", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        if (sources.isEmpty()) {
            EmptyState("Installed extensions have not registered any desktop sources yet.")
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    OutlinedButton(onClick = { menuExpanded = true }) {
                        Text(selectedSource?.name ?: "Choose source")
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        sources.forEach { source ->
                            DropdownMenuItem(
                                text = { Text(source.name) },
                                onClick = {
                                    selectedSourceId = source.id
                                    results = emptyList()
                                    selectedManga = null
                                    chapters = emptyList()
                                    readingContent = null
                                    extensionPageUrls = emptyList()
                                    extensionPageImage = null
                                    extensionPageHeaders = emptyMap()
                                    catalogPage = 1
                                    catalogMode = "POPULAR"
                                    menuExpanded = false
                                },
                            )
                        }
                    }
                }
                if (catalogMode == "SEARCH") {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        label = { Text("Search extension source") },
                        singleLine = true,
                    )
                } else {
                    Text(
                        if (catalogMode == "LATEST") "Latest updates" else "Popular catalogue",
                        modifier = Modifier.weight(1f),
                        color = Muted,
                    )
                }
                OutlinedButton(
                    onClick = { catalogMode = "POPULAR"; loadCatalog(1) },
                    enabled = !loading && selectedSource != null,
                ) { Text("Popular") }
                OutlinedButton(
                    onClick = { catalogMode = "LATEST"; loadCatalog(1) },
                    enabled = !loading && selectedSource?.supportsLatestUpdates == true,
                ) { Text("Latest") }
                Button(
                    onClick = { catalogMode = "SEARCH"; loadCatalog(1) },
                    enabled = !loading && selectedSource != null && query.isNotBlank(),
                ) { Text("Search") }
            }
            if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            if (selectedManga == null && readingContent == null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Page " + catalogPage + " • " + results.size + " results",
                        modifier = Modifier.weight(1f),
                        color = Muted,
                        fontSize = 11.sp,
                    )
                    OutlinedButton(
                        onClick = { loadCatalog((catalogPage - 1).coerceAtLeast(1)) },
                        enabled = !loading && catalogPage > 1,
                    ) { Text("Previous") }
                    OutlinedButton(
                        onClick = { loadCatalog(catalogPage + 1) },
                        enabled = !loading && results.isNotEmpty(),
                    ) { Text("Next") }
                }
            }
            if (catalogMode == "SEARCH" && searchFilters.isNotEmpty() && selectedManga == null && readingContent == null) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Source filters", fontWeight = FontWeight.SemiBold)
                        searchFilters.forEach { filter ->
                            if (filter.options.isNotEmpty()) {
                                Box {
                                    OutlinedButton(onClick = { filterMenus = filterMenus + filter.id }) {
                                        Text(filter.label + ": " + (filter.value ?: "Any"))
                                    }
                                    DropdownMenu(
                                        expanded = filter.id in filterMenus,
                                        onDismissRequest = { filterMenus = filterMenus - filter.id },
                                    ) {
                                        (listOf("") + filter.options).forEach { option ->
                                            DropdownMenuItem(
                                                text = { Text(option.ifBlank { "Any" }) },
                                                onClick = {
                                                    searchFilters = searchFilters.map {
                                                        if (it.id == filter.id) it.copy(value = option.ifBlank { null }) else it
                                                    }
                                                    filterMenus = filterMenus - filter.id
                                                },
                                            )
                                        }
                                    }
                                }
                            } else {
                                OutlinedTextField(
                                    value = filter.value.orEmpty(),
                                    onValueChange = { value ->
                                        searchFilters = searchFilters.map {
                                            if (it.id == filter.id) it.copy(value = value) else it
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text(filter.label) },
                                    singleLine = true,
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = { loadCatalog(1) },
                            enabled = !loading && query.isNotBlank(),
                        ) { Text("Apply filters") }
                    }
                }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (readingContent != null) {
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(readingTitle.orEmpty(), modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                    TextButton(onClick = { readingContent = null }) { Text("Close reader") }
                                }
                                SelectionContainer { Text(readingContent.orEmpty(), fontSize = 15.sp, lineHeight = 24.sp) }
                            }
                        }
                    }
                } else if (extensionPageUrls.isNotEmpty()) {
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(readingTitle.orEmpty(), modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                    TextButton(onClick = {
                                        extensionPageUrls = emptyList()
                                        extensionPageImage = null
                                        extensionPageHeaders = emptyMap()
                                    }) { Text("Back to chapters") }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { loadExternalPage(extensionPageIndex - 1) },
                                        enabled = !loading && extensionPageIndex > 0,
                                    ) { Text("Previous") }
                                    Text(
                                        "Page " + (extensionPageIndex + 1) + " / " + extensionPageUrls.size,
                                        modifier = Modifier.weight(1f),
                                        color = Muted,
                                        textAlign = TextAlign.Center,
                                    )
                                    Button(
                                        onClick = { loadExternalPage(extensionPageIndex + 1) },
                                        enabled = !loading && extensionPageIndex < extensionPageUrls.lastIndex,
                                    ) { Text("Next") }
                                }
                                if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                extensionPageImage?.let { pageImage ->
                                    Image(
                                        bitmap = pageImage,
                                        contentDescription = "Extension chapter page " + (extensionPageIndex + 1),
                                        modifier = Modifier.fillMaxWidth().heightIn(max = 1100.dp),
                                        contentScale = ContentScale.FillWidth,
                                    )
                                }
                            }
                        }
                    }
                } else if (selectedManga != null) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(selectedManga!!.title, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            TextButton(onClick = {
                                selectedManga = null
                                chapters = emptyList()
                                extensionPageUrls = emptyList()
                                extensionPageImage = null
                            }) { Text("Back") }
                        }
                    }
                    items(chapters, key = { it.id }) { chapter ->
                        OutlinedButton(
                            onClick = {
                                val source = selectedSource ?: return@OutlinedButton
                                scope.launch {
                                    loading = true
                                    error = null
                                    try {
                                        readingTitle = chapter.title
                                        readingContent = null
                                        extensionPageUrls = emptyList()
                                        extensionPageImage = null
                                        extensionPageHeaders = emptyMap()
                                        val pages = source.pages(chapter)
                                        val imagePages = pages.mapNotNull { it.imageUrl }
                                        if (imagePages.isNotEmpty()) {
                                            extensionPageUrls = imagePages
                                            extensionPageIndex = 0
                                            val suwayomiHeaders = (source as? io.github.landwarderer.futon.desktop.extensions.SuwayomiDesktopSource)
                                                ?.imageRequestHeadersForPage().orEmpty()
                                            val pageHeaders = buildMap {
                                                putAll(suwayomiHeaders)
                                                pages.firstNotNullOfOrNull { it.referer }
                                                    ?.let { put("Referer", it) }
                                            }
                                            extensionPageHeaders = pageHeaders
                                            readingContent = null
                                            extensionPageImage = withContext(Dispatchers.IO) {
                                                loadRemoteImage(
                                                    context,
                                                    null,
                                                    imagePages.first(),
                                                    requestHeaders = pageHeaders,
                                                )
                                            }
                                        } else {
                                            extensionPageHeaders = emptyMap()
                                            val pageText = pages.mapNotNull { it.text }.joinToString("\n\n")
                                            readingContent = pageText.ifBlank { source.read(chapter) }
                                        }
                                    } catch (failure: CancellationException) {
                                        throw failure
                                    } catch (failure: Throwable) {
                                        error = failure.message ?: "Extension reader failed."
                                    } finally {
                                        loading = false
                                    }
                                }
                            },
                            enabled = !loading,
                        ) { Text(chapter.title) }
                    }
                } else {
                    items(results, key = { it.id }) { manga ->
                        Card(Modifier.fillMaxWidth().clickable {
                            val source = selectedSource ?: return@clickable
                            scope.launch {
                                loading = true
                                error = null
                                try {
                                    readingTitle = null
                                    readingContent = null
                                    extensionPageUrls = emptyList()
                                    extensionPageImage = null
                                    extensionPageHeaders = emptyMap()
                                    val detailedManga = source.details(manga)
                                    selectedManga = detailedManga
                                    chapters = source.chapters(detailedManga)
                                } catch (failure: CancellationException) {
                                    throw failure
                                } catch (failure: Throwable) {
                                    selectedManga = null
                                    error = failure.message ?: "Extension chapter lookup failed."
                                } finally {
                                    loading = false
                                }
                            }
                        }) {
                            Column(Modifier.padding(12.dp)) {
                                Text(manga.title, fontWeight = FontWeight.Medium)
                                Text(manga.url, color = Muted, fontSize = 10.sp)
                            }
                        }
                    }
                }
            }
        }
    }

    candidate?.let { inspected ->
        AlertDialog(
            onDismissRequest = { manager.discard(inspected); candidate = null },
            title = { Text("Trust and install " + inspected.name + "?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Version " + inspected.version + " • API " + inspected.apiVersion)
                    Text("Publisher signing fingerprint (SHA-256):")
                    SelectionContainer {
                        Text(inspected.signerSha256, color = Gold)
                    }
                    Text(
                        "This publisher's code will run with Futon's user-level permissions. Continue only when " +
                            "you have independently verified this fingerprint and trust the extension.",
                        color = Muted,
                        fontSize = 12.sp,
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    runCatching { manager.install(inspected, inspected.signerSha256) }
                        .onFailure { error = it.message ?: "Extension installation failed." }
                    candidate = null
                }) { Text("Trust publisher and install") }
            },
            dismissButton = {
                TextButton(onClick = { manager.discard(inspected); candidate = null }) { Text("Cancel") }
            },
        )
    }
}



@Composable
private fun TrackingScreen(
    manager: io.github.landwarderer.futon.desktop.tracking.DesktopScrobblingManager,
    users: Map<io.github.landwarderer.futon.desktop.tracking.DesktopTrackingService, io.github.landwarderer.futon.desktop.tracking.DesktopTrackingUser?>,
    library: List<DesktopLibraryItem>,
) {
    val scope = rememberCoroutineScope()
    val services = io.github.landwarderer.futon.desktop.tracking.DesktopTrackingService.entries
    var selectedService by remember { mutableStateOf(services.first()) }
    var selectedLocalId by remember(library) { mutableStateOf(library.firstOrNull()?.id.orEmpty()) }
    var clientId by remember(selectedService) { mutableStateOf("") }
    var clientSecret by remember(selectedService) { mutableStateOf("") }
    var redirectUri by remember(selectedService) { mutableStateOf("http://localhost:43817/futon-auth") }
    var callbackUrl by remember(selectedService) { mutableStateOf("") }
    var username by remember(selectedService) { mutableStateOf("") }
    var password by remember(selectedService) { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<io.github.landwarderer.futon.desktop.tracking.DesktopTrackingManga>>(emptyList()) }
    var trackingStatus by remember(selectedService) {
        mutableStateOf(io.github.landwarderer.futon.desktop.tracking.DesktopTrackingStatus.READING)
    }
    var trackingScore by remember(selectedService, selectedLocalId) { mutableStateOf("") }
    var trackingComment by remember(selectedService, selectedLocalId) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var authUrl by remember(selectedService) { mutableStateOf<String?>(null) }
    var localMenu by remember { mutableStateOf(false) }
    var serviceMenu by remember { mutableStateOf(false) }
    var trackingStatusMenu by remember { mutableStateOf(false) }
    var providerMetadata by remember(selectedService, selectedLocalId) {
        mutableStateOf<io.github.landwarderer.futon.desktop.tracking.DesktopTrackingMetadata?>(null)
    }

    val user = users[selectedService]
    val localItem = library.firstOrNull { it.id == selectedLocalId }
    val linkedEntries = manager.linkedEntries(selectedService)

    Column(Modifier.fillMaxSize().widthIn(max = 980.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Tracking and scrobbling", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Link local manga to your account on AniList, MyAnimeList, Kitsu, or Shikimori. Completed chapters " +
                "are submitted after you finish reading them.",
            color = Muted,
            fontSize = 12.sp,
        )
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Tracking provider", fontWeight = FontWeight.SemiBold)
                        Text(if (user != null) "Connected as " + user.name else "Not connected", color = Muted, fontSize = 12.sp)
                    }
                    Box {
                        OutlinedButton(onClick = { serviceMenu = true }) { Text(selectedService.label) }
                        DropdownMenu(expanded = serviceMenu, onDismissRequest = { serviceMenu = false }) {
                            services.forEach { service ->
                                DropdownMenuItem(
                                    text = { Text(service.label) },
                                    onClick = { selectedService = service; serviceMenu = false; authUrl = null; callbackUrl = ""; message = null; failure = null },
                                )
                            }
                        }
                    }
                }
                if (user == null) {
                    if (selectedService == io.github.landwarderer.futon.desktop.tracking.DesktopTrackingService.KITSU) {
                        OutlinedTextField(value = username, onValueChange = { username = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Kitsu username or email") }, singleLine = true)
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Kitsu password") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                        )
                        Button(
                            onClick = {
                                scope.launch {
                                    busy = true; failure = null; message = null
                                    val secret = password.toCharArray()
                                    try {
                                        manager.connectKitsu(username, secret)
                                        password = ""
                                        message = manager.connectionMessage(selectedService)
                                    } catch (error: CancellationException) {
                                        throw error
                                    } catch (error: Throwable) {
                                        failure = error.message ?: "Kitsu sign-in failed."
                                    } finally {
                                        secret.fill('\u0000')
                                        busy = false
                                    }
                                }
                            },
                            enabled = !busy && username.isNotBlank() && password.isNotEmpty(),
                        ) { Text("Connect Kitsu") }
                    } else {
                        OutlinedTextField(value = clientId, onValueChange = { clientId = it }, modifier = Modifier.fillMaxWidth(), label = { Text("OAuth client ID") }, singleLine = true)
                        if (selectedService != io.github.landwarderer.futon.desktop.tracking.DesktopTrackingService.MYANIMELIST) {
                            OutlinedTextField(
                                value = clientSecret,
                                onValueChange = { clientSecret = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("OAuth client secret") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                            )
                        }
                        OutlinedTextField(value = redirectUri, onValueChange = { redirectUri = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Registered redirect URI") }, singleLine = true)
                        Button(
                            onClick = {
                                runCatching {
                                    val url = manager.createAuthorizationUrl(selectedService, clientId, clientSecret, redirectUri)
                                    authUrl = url
                                    java.awt.Desktop.getDesktop().browse(java.net.URI(url))
                                    message = "Browser opened. Authorize Futon, then paste the complete callback URL below."
                                }.onFailure { failure = it.message ?: "Unable to start provider authorization." }
                            },
                            enabled = !busy && clientId.isNotBlank() && redirectUri.isNotBlank(),
                        ) { Text("Authorize in browser") }
                        if (authUrl != null) {
                            Text("Copy the callback URL from the browser after approval:", color = Muted, fontSize = 12.sp)
                            OutlinedTextField(
                                value = callbackUrl,
                                onValueChange = { callbackUrl = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Complete callback URL") },
                                singleLine = true,
                            )
                            Button(
                                onClick = {
                                    scope.launch {
                                        busy = true; failure = null; message = null
                                        try {
                                            val connected = manager.completeOAuth(selectedService, callbackUrl)
                                            message = "Connected as " + connected.name + ". " + manager.connectionMessage(selectedService)
                                            callbackUrl = ""
                                            authUrl = null
                                        } catch (error: CancellationException) {
                                            throw error
                                        } catch (error: Throwable) {
                                            failure = error.message ?: "Provider authorization failed."
                                        } finally {
                                            busy = false
                                        }
                                    }
                                },
                                enabled = !busy && callbackUrl.isNotBlank(),
                            ) { Text("Complete sign-in") }
                        }
                    }
                    Text(
                        "Create your own OAuth application in the provider's developer settings. Futon does not ship private client secrets.",
                        color = Muted,
                        fontSize = 11.sp,
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Account: " + user.name, modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = {
                            manager.disconnect(selectedService)
                            message = "Disconnected from " + selectedService.label + "."
                            results = emptyList()
                        }) { Text("Disconnect") }
                    }
                    Text(manager.connectionMessage(selectedService), color = Muted, fontSize = 11.sp)
                }
                message?.let { Text(it, color = Gold, fontSize = 12.sp) }
                failure?.let { Text(it, color = Color(0xFFFFB4A9), fontSize = 12.sp) }
            }
        }

        if (user != null) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Link a manga", fontWeight = FontWeight.SemiBold)
                    Box {
                        OutlinedButton(onClick = { localMenu = true }, enabled = library.isNotEmpty()) {
                            Text(localItem?.title ?: "Select a manga from your local library")
                        }
                        DropdownMenu(expanded = localMenu, onDismissRequest = { localMenu = false }) {
                            library.forEach { item ->
                                DropdownMenuItem(
                                    text = { Text(item.title) },
                                    onClick = { selectedLocalId = item.id; localMenu = false; message = null; failure = null },
                                )
                            }
                        }
                    }
                    TextFieldOrSearchPlaceholder(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = "Search " + selectedService.label,
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                busy = true; failure = null
                                try {
                                    results = manager.search(selectedService, query)
                                    if (results.isEmpty()) message = "No matching titles were returned."
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Throwable) {
                                    failure = error.message ?: "Tracking search failed."
                                } finally {
                                    busy = false
                                }
                            }
                        },
                        enabled = !busy && query.isNotBlank() && localItem != null,
                    ) { Text("Search provider") }
                    LazyColumn(Modifier.heightIn(max = 370.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(results, key = { it.id }) { manga ->
                            Card(Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(manga.title, fontWeight = FontWeight.Medium)
                                        Text(manga.url, color = Muted, fontSize = 10.sp)
                                        Text(manga.coverUrl.orEmpty(), color = Muted, fontSize = 10.sp, maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val item = localItem ?: return@OutlinedButton
                                            scope.launch {
                                                busy = true; failure = null
                                                try {
                                                    manager.link(selectedService, item.id, manga)
                                                    message = "Linked " + item.title + " to " + manga.title + "."
                                                } catch (error: CancellationException) {
                                                    throw error
                                                } catch (error: Throwable) {
                                                    failure = error.message ?: "Unable to create tracking link."
                                                } finally {
                                                    busy = false
                                                }
                                            }
                                        },
                                        enabled = !busy && localItem != null,
                                    ) { Text("Link") }
                                }
                            }
                        }
                    }
                    localItem?.let { item ->
                        val linked = manager.linkedTitle(selectedService, item.id)
                        if (linked != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Currently linked to: " + linked, modifier = Modifier.weight(1f), color = Gold, fontSize = 12.sp)
                                TextButton(
                                    onClick = {
                                        manager.unlink(selectedService, item.id)
                                        providerMetadata = null
                                        message = "Removed the local tracking link. The provider list entry was not changed."
                                    },
                                    enabled = !busy,
                                ) { Text("Unlink") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            busy = true; failure = null
                                            try {
                                                providerMetadata = manager.loadMetadata(selectedService, item.id)
                                                message = "Provider metadata refreshed."
                                            } catch (error: CancellationException) {
                                                throw error
                                            } catch (error: Throwable) {
                                                failure = error.message ?: "Unable to refresh provider metadata."
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    },
                                    enabled = !busy,
                                ) { Text("Refresh metadata") }
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            val entry = manager.linkedEntries(selectedService, item.id).firstOrNull()
                                                ?: error("This tracking link no longer exists.")
                                            java.awt.Desktop.getDesktop().browse(java.net.URI(entry.url))
                                        }.onFailure { failure = it.message ?: "Unable to open provider title." }
                                    },
                                    enabled = !busy,
                                ) { Text("Open provider title") }
                            }
                            Text("Provider list entry", fontWeight = FontWeight.SemiBold)
                            Box {
                                OutlinedButton(onClick = { trackingStatusMenu = true }) {
                                    Text(trackingStatus.label)
                                }
                                DropdownMenu(
                                    expanded = trackingStatusMenu,
                                    onDismissRequest = { trackingStatusMenu = false },
                                ) {
                                    manager.supportedStatuses(selectedService).forEach { option ->
                                        DropdownMenuItem(
                                            text = { Text(option.label) },
                                            onClick = {
                                                trackingStatus = option
                                                trackingStatusMenu = false
                                            },
                                        )
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = trackingScore,
                                onValueChange = { value ->
                                    if (value.isEmpty() || value.all(Char::isDigit)) trackingScore = value
                                },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Score (0–10, optional)") },
                                singleLine = true,
                                isError = trackingScore.toIntOrNull()?.let { it !in 0..10 } == true,
                            )
                            OutlinedTextField(
                                value = trackingComment,
                                onValueChange = { trackingComment = it.take(2_000) },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Comment / notes (optional)") },
                                minLines = 2,
                                maxLines = 4,
                            )
                            Button(
                                onClick = {
                                    scope.launch {
                                        busy = true; failure = null
                                        try {
                                            manager.updateEntry(
                                                selectedService,
                                                item.id,
                                                trackingStatus,
                                                trackingScore.toIntOrNull(),
                                                trackingComment,
                                            )
                                            message = "Updated " + linked + " on " + selectedService.label + "."
                                        } catch (error: CancellationException) {
                                            throw error
                                        } catch (error: Throwable) {
                                            failure = error.message ?: "Unable to update tracking entry."
                                        } finally {
                                            busy = false
                                        }
                                    }
                                },
                                enabled = !busy && (trackingScore.isBlank() || trackingScore.toIntOrNull()?.let { it in 0..10 } == true),
                            ) { Text("Update provider entry") }
                        }
                    }
                }
            }
            if (linkedEntries.isNotEmpty()) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Linked titles on " + selectedService.label, fontWeight = FontWeight.SemiBold)
                        linkedEntries.forEach { entry ->
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(entry.title, fontWeight = FontWeight.Medium)
                                    Text(
                                        (library.firstOrNull { it.id == entry.sourceKey }?.title ?: entry.sourceKey) +
                                            " • provider ID " + entry.externalMangaId,
                                        color = Muted,
                                        fontSize = 11.sp,
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        selectedLocalId = entry.sourceKey
                                        providerMetadata = null
                                        trackingScore = ""
                                        trackingComment = ""
                                    },
                                ) { Text("Manage") }
                                TextButton(
                                    onClick = {
                                        runCatching {
                                            java.awt.Desktop.getDesktop().browse(java.net.URI(entry.url))
                                        }.onFailure { failure = it.message ?: "Unable to open provider title." }
                                    },
                                ) { Text("Open") }
                                TextButton(
                                    onClick = {
                                        manager.unlink(entry.service, entry.sourceKey)
                                        if (selectedLocalId == entry.sourceKey) providerMetadata = null
                                        message = "Removed the local link for " + entry.title + "."
                                    },
                                ) { Text("Unlink") }
                            }
                            HorizontalDivider(color = PanelRaised)
                        }
                    }
                }
            }
            providerMetadata?.let { metadata ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Provider metadata", fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                            if (metadata.coverUrl != null) {
                                RemoteCover(metadata.coverUrl, Modifier.size(76.dp, 108.dp))
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(metadata.title, fontWeight = FontWeight.Medium)
                                Text(metadata.url, color = Muted, fontSize = 10.sp)
                                val facts = listOfNotNull(
                                    metadata.providerStatus?.let { "Status: " + it },
                                    metadata.score?.let {
                                        "Your score: " + it + (metadata.scoreScale?.let { scale -> " ($scale)" } ?: "")
                                    },
                                    metadata.progress?.let { "Chapters read: " + it },
                                    metadata.volumeProgress?.let { "Volumes read: " + it },
                                    metadata.chapters?.let { "Total chapters: " + it },
                                    metadata.volumes?.let { "Total volumes: " + it },
                                    metadata.communityRating?.let { metadata.communityRatingLabel + ": " + it },
                                    metadata.rank?.let { metadata.rankLabel + ": " + it },
                                    metadata.popularity?.let { metadata.popularityLabel + ": " + it },
                                ).joinToString(" · ")
                                if (facts.isNotBlank()) Text(facts, color = Muted, fontSize = 11.sp)
                            }
                        }
                        metadata.supplementalMetadataSource?.let { source ->
                            Text("Supplemental catalogue data: " + source, color = Muted, fontSize = 10.sp)
                        }
                        metadata.genres.takeIf { it.isNotEmpty() }?.let {
                            Text("Genres: " + it.joinToString(" · "), color = Muted, fontSize = 11.sp)
                        }
                        metadata.availabilityNotes.takeIf { it.isNotEmpty() }?.let { notes ->
                            Text(
                                "Not returned for this title: " + notes.joinToString(" · "),
                                color = Muted,
                                fontSize = 10.sp,
                            )
                        }
                        metadata.synopsis?.takeIf { it.isNotBlank() }?.let { synopsis ->
                            SelectionContainer {
                                Text(synopsis, maxLines = 6, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TextFieldOrSearchPlaceholder(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier,
    label: String,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = { Text(label) },
        singleLine = true,
    )
}
