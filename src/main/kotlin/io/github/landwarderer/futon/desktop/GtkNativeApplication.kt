package io.github.landwarderer.futon.desktop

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
import io.github.gardencompose.gtk.components.Label
import io.github.gardencompose.gtk.components.ScrolledWindow
import io.github.gardencompose.gtk.components.VerticalBox
import io.github.gardencompose.modifier.Modifier
import io.github.gardencompose.modifier.expand
import io.github.landwarderer.futon.desktop.data.DesktopLibraryItem
import io.github.landwarderer.futon.desktop.data.DesktopLibraryStore
import io.github.landwarderer.futon.desktop.download.DesktopDownloadManager
import io.github.landwarderer.futon.desktop.download.DesktopDownloadStatus
import io.github.landwarderer.futon.desktop.extensions.DesktopExtensionCandidate
import io.github.landwarderer.futon.desktop.extensions.DesktopExtensionManager
import io.github.landwarderer.futon.desktop.media.DesktopMediaService
import io.github.landwarderer.futon.desktop.platform.DesktopMangaLoaderContext
import io.github.landwarderer.futon.desktop.platform.DesktopLaunchRequest
import io.github.landwarderer.futon.desktop.platform.DesktopFileDialogs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

private enum class NativeSection(val title: String, val description: String) {
    HOME("Home", "Your reading workspace"),
    LIBRARY("Library", "Imported books and reading progress"),
    DISCOVER("Discover", "Find manga and light novels"),
    DOWNLOADS("Downloads", "Offline manga and novel downloads"),
    EXTENSIONS("Extensions", "Manage signed JVM extensions"),
    TRACKING("Tracking", "Connect reading-tracking accounts"),
    SYNC("Phone sync", "Encrypted device synchronization"),
    SETTINGS("Settings", "Reader and desktop preferences"),
}

fun runGtkNativeApplication(
    args: Array<String>,
    launchRequest: DesktopLaunchRequest,
) {
    adwApplication("io.github.landwarderer.futon", emptyArray()) {
        val exit = { exitApplication() }
        ApplicationWindow(
            title = "Futon",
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
    val extensionManager = remember { DesktopExtensionManager() }
    val downloadQueue by downloadManager.state.collectAsState()
    val installedExtensions by extensionManager.state.collectAsState()
    val scope = rememberCoroutineScope()
    val splitState = rememberNavigationSplitViewState()

    var section by remember { mutableStateOf(NativeSection.HOME) }
    var libraryItems by remember { mutableStateOf<List<DesktopLibraryItem>>(emptyList()) }
    var message by remember { mutableStateOf("Native GTK4 and Libadwaita interface") }
    var isBusy by remember { mutableStateOf(false) }
    var inspectedExtension by remember { mutableStateOf<DesktopExtensionCandidate?>(null) }
    var signerFingerprintConfirmation by remember { mutableStateOf("") }

    fun reloadLibrary() {
        scope.launch {
            try {
                libraryItems = withContext(Dispatchers.IO) { libraryStore.load() }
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

    fun openLibraryItem(item: DesktopLibraryItem) {
        if (item.filePath.isNullOrBlank()) {
            message = "Only imported local documents can be opened from the native Library screen."
            return
        }
        openLegacyWorkspace(
            "futon://library?item=" + URLEncoder.encode(item.id, StandardCharsets.UTF_8),
        )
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

    DisposableEffect(downloadManager, extensionManager) {
        onDispose {
            downloadManager.close()
            extensionManager.close()
        }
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
                    DesktopFileDialogs.openFile("Inspect a signed Futon extension")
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

    LaunchedEffect(Unit) {
        libraryItems = withContext(Dispatchers.IO) { libraryStore.load() }
        println("GTK_NATIVE_UI_READY")
        if (args.contains("--gtk-smoke-test")) {
            delay(500)
            onExit()
        }
    }

    LaunchedEffect(launchRequest) {
        // Existing reader/search/download flows are preserved behind an explicit compatibility
        // entry point until their individual screens are migrated to native GTK widgets.
        if (launchRequest.filesToOpen.isNotEmpty() ||
            launchRequest.libraryItemId != null ||
            launchRequest.openFileDialog
        ) {
            val legacyArguments = buildList {
                add("--legacy-ui")
                addAll(launchRequest.filesToOpen.map(Path::toString))
                launchRequest.libraryItemId?.let {
                    add("futon://library?item=" + URLEncoder.encode(it, StandardCharsets.UTF_8))
                }
                if (launchRequest.openFileDialog) add("--import-file")
            }
            try {
                withContext(Dispatchers.IO) { startLegacyWorkspace(*legacyArguments.drop(1).toTypedArray()) }
                onExit()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                message = failure.message ?: "Unable to open the linked Futon content."
            }
        }
    }

    NavigationSplitView(
        state = splitState,
        sidebar = {
            NavigationPage(title = "Futon") {
                VerticalBox(spacing = 8) {
                    Label("Futon", wrap = true)
                    NativeSection.entries.forEach { item ->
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
                VerticalBox(spacing = 10) {
                    HeaderBar(
                        title = { Label(section.title, wrap = true) },
                    )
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
                            Button("Open the full reading workspace", onClick = { openLegacyWorkspace() })
                        }
                        NativeSection.LIBRARY -> {
                            Label("Imported local books", wrap = true)
                            Button("Import CBZ / PDF / EPUB", onClick = ::importLocalBook)
                            if (libraryItems.isEmpty()) {
                                Label("Your library is empty. Import a local document to get started.", wrap = true)
                            } else {
                                ScrolledWindow(modifier = Modifier.expand()) {
                                    VerticalBox(spacing = 8) {
                                        libraryItems.forEach { item ->
                                            VerticalBox(spacing = 4) {
                                                Label(item.title, wrap = true)
                                                Label(
                                                    (item.format ?: "local").uppercase() +
                                                        " · " + (item.pageCount.takeIf { it > 0 }?.toString() ?: "pages unknown") +
                                                        " · " + (item.filePath ?: ""),
                                                    wrap = true,
                                                )
                                                Button(
                                                    label = "Open in reader",
                                                    onClick = { openLibraryItem(item) },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Button("Refresh library", onClick = ::reloadLibrary)
                        }
                        NativeSection.DOWNLOADS -> {
                            Label("Persistent chapter download queue", wrap = true)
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
                            Button("Open advanced download settings", onClick = { openLegacyWorkspace() })
                        }
                        NativeSection.EXTENSIONS -> {
                            Label("Signed JVM extensions", wrap = true)
                            Label(
                                "Extensions execute with Futon's user permissions and are not sandboxed. " +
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
                            Button("Open extension repositories and source management", onClick = { openLegacyWorkspace() })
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
    val launcher = findFutonLauncher()
    val command = when {
        launcher != null -> listOf(launcher.toString())
        else -> {
            val java = Path.of(System.getProperty("java.home"), "bin", "java")
            val classPath = System.getProperty("java.class.path").orEmpty()
            require(Files.isExecutable(java) && classPath.isNotBlank()) {
                "Could not locate Futon's launcher or the current JVM classpath."
            }
            listOf(java.toString(), "-cp", classPath, "io.github.landwarderer.futon.desktop.MainKt")
        }
    }
    ProcessBuilder(command + listOf("--legacy-ui") + arguments)
        .redirectInput(ProcessBuilder.Redirect.DISCARD)
        .start()
}

private fun findFutonLauncher(): Path? {
    val candidates = buildList {
        System.getenv("APPIMAGE")?.takeIf(String::isNotBlank)?.let { add(Path.of(it)) }
        System.getenv("APPDIR")?.takeIf(String::isNotBlank)?.let { add(Path.of(it).resolve("AppRun")) }
        System.getProperty("jpackage.app-path")?.takeIf(String::isNotBlank)?.let { add(Path.of(it)) }
        Path.of(System.getProperty("java.home")).parent?.parent?.resolve("bin/futon")?.let(::add)
        add(Path.of("/opt/futon/bin/futon"))
    }
    candidates.firstOrNull { Files.isRegularFile(it) && Files.isExecutable(it) }?.let {
        return it.toAbsolutePath().normalize()
    }
    return runCatching {
        val process = ProcessBuilder("sh", "-lc", "command -v futon")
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
