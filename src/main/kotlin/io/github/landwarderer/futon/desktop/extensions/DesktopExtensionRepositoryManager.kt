package io.github.landwarderer.futon.desktop.extensions

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URI
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest

@Serializable
private data class StoredRepository(
    val url: String,
    val name: String,
)

@Serializable
private data class RepositoryManifest(
    val schemaVersion: Int = 1,
    val name: String,
    val extensions: List<RepositoryManifestExtension> = emptyList(),
)

@Serializable
private data class RepositoryManifestExtension(
    val id: String,
    val name: String,
    val version: String,
    val apiVersion: Int,
    val downloadUrl: String,
    val signerSha256: String,
    val sha256: String,
)

data class DesktopExtensionRepositoryInfo(
    val url: String,
    val name: String,
    val lastRefreshedAt: Long = 0L,
    val extensionCount: Int = 0,
    val error: String? = null,
)

data class DesktopExtensionRepositoryEntry(
    val repositoryUrl: String,
    val repositoryName: String,
    val id: String,
    val name: String,
    val version: String,
    val apiVersion: Int,
    val downloadUrl: String,
    val signerSha256: String,
    val sha256: String,
)

data class DesktopExtensionRepositoryState(
    val repositories: List<DesktopExtensionRepositoryInfo> = emptyList(),
    val extensions: List<DesktopExtensionRepositoryEntry> = emptyList(),
    val refreshing: Boolean = false,
)

/**
 * Fetches HTTPS extension catalogues. A repository can advertise a signed JAR, but it cannot
 * install or trust it: the archive digest and signing fingerprint are rechecked before the UI
 * asks the user to explicitly trust that publisher.
 */
class DesktopExtensionRepositoryManager(
    private val dataDirectory: Path = defaultDataDirectory(),
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(java.time.Duration.ofSeconds(15))
        .readTimeout(java.time.Duration.ofSeconds(25))
        .callTimeout(java.time.Duration.ofSeconds(35))
        .build(),
) {
    private val repositoryFile = dataDirectory.resolve("extension-repositories.json")
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }
    private val refreshMutex = Mutex()
    private val mutableState = MutableStateFlow(loadState())
    val state: StateFlow<DesktopExtensionRepositoryState> = mutableState.asStateFlow()

    @Synchronized
    fun addRepository(urlText: String) {
        val url = normalizeRepositoryUrl(urlText)
        val current = mutableState.value
        require(current.repositories.none { it.url == url }) { "This extension repository is already added." }
        val info = DesktopExtensionRepositoryInfo(url = url, name = URI(url).host)
        mutableState.value = current.copy(repositories = current.repositories + info)
        persistRepositories()
    }

    @Synchronized
    fun removeRepository(urlText: String) {
        val url = normalizeRepositoryUrl(urlText)
        val current = mutableState.value
        mutableState.value = current.copy(
            repositories = current.repositories.filterNot { it.url == url },
            extensions = current.extensions.filterNot { it.repositoryUrl == url },
        )
        persistRepositories()
    }

    suspend fun refreshAll() = refreshMutex.withLock {
        mutableState.value = mutableState.value.copy(refreshing = true)
        try {
            val initialRepositories = mutableState.value.repositories
            for (repository in initialRepositories) {
                try {
                    val manifest = fetchManifest(repository.url)
                    val entries = validateManifest(repository.url, manifest)
                    val latest = mutableState.value
                    mutableState.value = latest.copy(
                        repositories = latest.repositories.map { current ->
                            if (current.url == repository.url) {
                                current.copy(
                                    name = manifest.name,
                                    lastRefreshedAt = System.currentTimeMillis(),
                                    extensionCount = entries.size,
                                    error = null,
                                )
                            } else current
                        },
                        extensions = latest.extensions.filterNot { it.repositoryUrl == repository.url } + entries,
                    )
                    persistRepositories()
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    val latest = mutableState.value
                    mutableState.value = latest.copy(
                        repositories = latest.repositories.map { current ->
                            if (current.url == repository.url) {
                                current.copy(error = error.message ?: "Repository refresh failed.")
                            } else current
                        },
                    )
                }
            }
        } finally {
            mutableState.value = mutableState.value.copy(refreshing = false)
        }
    }

    suspend fun inspectExtension(
        entry: DesktopExtensionRepositoryEntry,
        extensionManager: DesktopExtensionManager,
    ): DesktopExtensionCandidate = withContext(Dispatchers.IO) {
        val candidate = extensionManager.downloadAndInspect(entry.downloadUrl)
        try {
            require(candidate.id == entry.id) { "Downloaded extension ID does not match the repository entry." }
            require(candidate.name == entry.name) { "Downloaded extension name does not match the repository entry." }
            require(candidate.version == entry.version) { "Downloaded extension version does not match the repository entry." }
            require(candidate.apiVersion == entry.apiVersion) { "Downloaded extension API does not match the repository entry." }
            require(candidate.signerSha256.equals(entry.signerSha256, ignoreCase = true)) {
                "Downloaded extension publisher fingerprint does not match the repository entry."
            }
            val actualDigest = sha256(Files.readAllBytes(candidate.sourceFile))
            require(actualDigest.equals(entry.sha256, ignoreCase = true)) {
                "Downloaded extension checksum does not match the repository entry."
            }
            candidate
        } catch (error: Throwable) {
            extensionManager.discard(candidate)
            throw error
        }
    }

    private suspend fun fetchManifest(url: String): RepositoryManifest = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "Futon Desktop Extension Repository")
            .get()
            .build()
        httpClient.newCall(request).execute().use { response ->
            require(response.request.url.isHttps) { "Extension repositories must remain on HTTPS." }
            if (response.code in 300..399) {
                throw IOException("Extension repository redirects are not followed. Update its URL.")
            }
            if (!response.isSuccessful) throw IOException("Repository returned HTTP " + response.code + ".")
            val body = response.body ?: throw IOException("Repository returned an empty response.")
            require(body.contentLength() < 0L || body.contentLength() <= MAX_MANIFEST_BYTES) {
                "Repository manifest exceeds the 2 MiB limit."
            }
            val bytes = body.byteStream().use { it.readNBytes(MAX_MANIFEST_BYTES.toInt() + 1) }
            require(bytes.size <= MAX_MANIFEST_BYTES.toInt()) { "Repository manifest exceeds the 2 MiB limit." }
            json.decodeFromString<RepositoryManifest>(String(bytes, Charsets.UTF_8))
        }
    }

    private fun validateManifest(
        repositoryUrl: String,
        manifest: RepositoryManifest,
    ): List<DesktopExtensionRepositoryEntry> {
        require(manifest.schemaVersion == SUPPORTED_SCHEMA_VERSION) {
            "Unsupported repository schema version " + manifest.schemaVersion + "."
        }
        require(manifest.name.isNotBlank() && manifest.name.length <= MAX_REPOSITORY_NAME_CHARS) {
            "Repository manifest has an invalid name."
        }
        require(manifest.extensions.size <= MAX_EXTENSIONS_PER_REPOSITORY) {
            "Repository advertises too many extensions."
        }
        val seenIds = HashSet<String>()
        return manifest.extensions.map { extension ->
            require(DesktopExtensionManager.isSafeId(extension.id)) { "Repository contains an unsafe extension ID." }
            require(seenIds.add(extension.id)) { "Repository contains duplicate extension IDs." }
            require(extension.name.isNotBlank() && extension.name.length <= MAX_EXTENSION_NAME_CHARS) {
                "Repository contains an invalid extension name."
            }
            require(extension.version.isNotBlank() && extension.version.length <= MAX_EXTENSION_VERSION_CHARS) {
                "Repository contains an invalid extension version."
            }
            require(extension.apiVersion == DesktopExtensionManager.SUPPORTED_API_VERSION) {
                "Extension " + extension.id + " requires an incompatible desktop API."
            }
            val downloadUrl = validateHttpsUrl(extension.downloadUrl).toString()
            require(SHA256_PATTERN.matches(extension.signerSha256)) {
                "Extension " + extension.id + " has an invalid publisher fingerprint."
            }
            require(SHA256_PATTERN.matches(extension.sha256)) {
                "Extension " + extension.id + " has an invalid archive checksum."
            }
            DesktopExtensionRepositoryEntry(
                repositoryUrl = repositoryUrl,
                repositoryName = manifest.name,
                id = extension.id,
                name = extension.name,
                version = extension.version,
                apiVersion = extension.apiVersion,
                downloadUrl = downloadUrl,
                signerSha256 = extension.signerSha256.lowercase(),
                sha256 = extension.sha256.lowercase(),
            )
        }
    }

    private fun loadState(): DesktopExtensionRepositoryState {
        if (!Files.isRegularFile(repositoryFile)) return DesktopExtensionRepositoryState()
        val stored = runCatching {
            json.decodeFromString<List<StoredRepository>>(Files.readString(repositoryFile))
        }.getOrElse {
            return DesktopExtensionRepositoryState(
                repositories = emptyList(),
                extensions = emptyList(),
            )
        }
        return DesktopExtensionRepositoryState(
            repositories = stored.mapNotNull { value ->
                runCatching {
                    val url = normalizeRepositoryUrl(value.url)
                    DesktopExtensionRepositoryInfo(url = url, name = value.name.ifBlank { URI(url).host })
                }.getOrNull()
            },
        )
    }

    @Synchronized
    private fun persistRepositories() {
        Files.createDirectories(dataDirectory)
        restrictPermissions(dataDirectory, DIRECTORY_PERMISSIONS)
        val stored = mutableState.value.repositories.map { StoredRepository(it.url, it.name) }
        val temporary = Files.createTempFile(dataDirectory, ".extension-repositories-", ".tmp")
        try {
            Files.writeString(
                temporary,
                json.encodeToString(stored),
                Charsets.UTF_8,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING,
            )
            restrictPermissions(temporary, FILE_PERMISSIONS)
            try {
                Files.move(temporary, repositoryFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, repositoryFile, StandardCopyOption.REPLACE_EXISTING)
            }
            restrictPermissions(repositoryFile, FILE_PERMISSIONS)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

    companion object {
        const val SUPPORTED_SCHEMA_VERSION = 1
        const val MAX_MANIFEST_BYTES = 2L * 1024L * 1024L
        const val MAX_EXTENSIONS_PER_REPOSITORY = 500
        const val MAX_REPOSITORY_NAME_CHARS = 100
        const val MAX_EXTENSION_NAME_CHARS = 120
        const val MAX_EXTENSION_VERSION_CHARS = 64
        private val SHA256_PATTERN = Regex("[0-9a-fA-F]{64}")
        private val DIRECTORY_PERMISSIONS = setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.OWNER_EXECUTE,
        )
        private val FILE_PERMISSIONS = setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
        )

        fun normalizeRepositoryUrl(value: String): String {
            val uri = validateHttpsUrl(value)
            require(uri.rawQuery == null && uri.rawFragment == null) {
                "Repository manifest URL must not contain a query or fragment."
            }
            return uri.toString()
        }

        private fun validateHttpsUrl(value: String): URI {
            val uri = runCatching { URI(value.trim()) }
                .getOrElse { throw IllegalArgumentException("Enter a valid HTTPS URL.") }
            require(uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()) {
                "Extension repositories and downloads must use HTTPS."
            }
            require(uri.userInfo == null) { "URLs must not contain embedded credentials." }
            return uri
        }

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
