package io.github.landwarderer.kon.desktop.extensions
import io.github.landwarderer.futon.desktop.extensions.*

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLClassLoader
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest
import java.util.Properties
import java.util.jar.JarFile

data class DesktopExtensionCandidate(
    val id: String,
    val name: String,
    val version: String,
    val apiVersion: Int,
    val signerSha256: String,
    val sourceFile: Path,
)

data class DesktopInstalledExtension(
    val id: String,
    val name: String,
    val version: String,
    val signerSha256: String,
    val sourceCount: Int,
    val error: String? = null,
)

private data class LoadedExtension(
    val descriptor: DesktopInstalledExtension,
    val classLoader: URLClassLoader?,
    val extension: FutonDesktopExtension?,
)

/**
 * Installs and loads publisher-signed JVM extension jars. Android APK/DEX packages are not
 * executed. Java has no supported in-process sandbox for arbitrary extension code, so a user
 * must explicitly trust the displayed signing-certificate fingerprint before installation.
 */
class DesktopExtensionManager(
    private val dataDirectory: Path = defaultDataDirectory(),
    private val httpClient: OkHttpClient = OkHttpClient.Builder().followRedirects(true).build(),
) : AutoCloseable {
    private val extensionDirectory = dataDirectory.resolve("extensions")
    private val stagingDirectory = dataDirectory.resolve("extension-staging")
    private val trustFile = extensionDirectory.resolve("trusted.properties")
    private val mutableState = MutableStateFlow<List<DesktopInstalledExtension>>(emptyList())
    private var runtimes: List<LoadedExtension> = emptyList()

    val state: StateFlow<List<DesktopInstalledExtension>> = mutableState.asStateFlow()

    init {
        reload()
    }

    fun inspect(sourceFile: Path): DesktopExtensionCandidate {
        val file = sourceFile.toAbsolutePath().normalize()
        require(Files.isRegularFile(file)) { "Choose a regular extension JAR file." }
        require(file.fileName.toString().endsWith(".jar", ignoreCase = true)) {
            "Kon Desktop extensions must be JVM .jar files. Android .apk extensions cannot run here."
        }
        require(Files.size(file) in 1..MAX_EXTENSION_BYTES) {
            "The selected extension exceeds the desktop size limit."
        }
        JarFile(file.toFile(), true).use { jar ->
            val attrs = jar.manifest?.mainAttributes
                ?: throw IllegalArgumentException("Extension JAR is missing META-INF/MANIFEST.MF.")
            // Prefer the Kon manifest contract and keep accepting already-published Futon v1 JARs.
            val id = (attrs.getValue(ATTR_KON_ID) ?: attrs.getValue(ATTR_ID))?.trim().orEmpty()
            val name = (attrs.getValue(ATTR_KON_NAME) ?: attrs.getValue(ATTR_NAME))?.trim().orEmpty()
            val version = (attrs.getValue(ATTR_KON_VERSION) ?: attrs.getValue(ATTR_VERSION))?.trim().orEmpty()
            val apiVersion = (attrs.getValue(ATTR_KON_API) ?: attrs.getValue(ATTR_API))?.toIntOrNull()
                ?: throw IllegalArgumentException("Extension manifest is missing Kon-Extension-API (or the legacy Futon-Extension-API key).")
            require(isSafeId(id)) { "Extension ID must use lowercase letters, digits, dots, underscores, or hyphens." }
            require(name.isNotBlank() && name.length <= 120) { "Extension manifest has an invalid display name." }
            require(version.isNotBlank() && version.length <= 64) { "Extension manifest has an invalid version." }
            require(apiVersion == SUPPORTED_API_VERSION) {
                "Extension targets API " + apiVersion + ", but this Kon Desktop build supports API " + SUPPORTED_API_VERSION + "."
            }
            val signer = verifyJarAndGetSigner(jar)
            return DesktopExtensionCandidate(id, name, version, apiVersion, signer, file)
        }
    }

    /**
     * Downloads a JAR from HTTPS, verifies its archive structure and signature, then returns
     * metadata for the explicit publisher-fingerprint confirmation dialog.
     */
    suspend fun downloadAndInspect(urlText: String): DesktopExtensionCandidate = withContext(Dispatchers.IO) {
        val uri = java.net.URI(urlText.trim())
        require(uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() && uri.userInfo == null) {
            "Extension download URLs must use HTTPS and must not contain embedded credentials."
        }
        val request = Request.Builder().url(uri.toString()).header("Accept", "application/java-archive, application/octet-stream, */*").get().build()
        val bytes = httpClient.newCall(request).execute().use { response ->
            require(response.request.url.isHttps) { "Extension downloads may not redirect to a non-HTTPS URL." }
            if (!response.isSuccessful) throw IOException("Extension download returned HTTP " + response.code)
            val body = response.body ?: throw IOException("Extension download returned an empty response.")
            require(body.contentLength() < 0L || body.contentLength() <= MAX_EXTENSION_BYTES) {
                "The extension exceeds the 64 MiB download limit."
            }
            val bytes = body.byteStream().use { input ->
                input.readNBytes(MAX_EXTENSION_BYTES.toInt() + 1)
            }
            require(bytes.isNotEmpty() && bytes.size.toLong() <= MAX_EXTENSION_BYTES) {
                "The extension is empty or exceeds the 64 MiB download limit."
            }
            bytes
        }
        Files.createDirectories(stagingDirectory)
        restrictPermissions(stagingDirectory, DIRECTORY_PERMISSIONS)
        val temporary = Files.createTempFile(stagingDirectory, ".download-", ".jar")
        try {
            Files.write(temporary, bytes)
            restrictPermissions(temporary, FILE_PERMISSIONS)
            inspect(temporary)
        } catch (error: Throwable) {
            Files.deleteIfExists(temporary)
            throw error
        }
    }

    /** Discards an inspected but not installed temporary download. */
    fun discard(candidate: DesktopExtensionCandidate) {
        val path = candidate.sourceFile.toAbsolutePath().normalize()
        if (path.parent == stagingDirectory.toAbsolutePath().normalize()) {
            Files.deleteIfExists(path)
        }
    }

    fun install(candidate: DesktopExtensionCandidate, trustedFingerprint: String) {
        require(trustedFingerprint.equals(candidate.signerSha256, ignoreCase = true)) {
            "The signing fingerprint confirmation does not match the inspected extension."
        }
        Files.createDirectories(extensionDirectory)
        restrictPermissions(extensionDirectory, DIRECTORY_PERMISSIONS)
        val destination = extensionDirectory.resolve(candidate.id + ".jar")
        val temporary = Files.createTempFile(extensionDirectory, ".extension-", ".jar")
        try {
            Files.copy(candidate.sourceFile, temporary, StandardCopyOption.REPLACE_EXISTING)
            restrictPermissions(temporary, FILE_PERMISSIONS)
            val checkedCopy = inspect(temporary)
            val inspectedDigest = sha256(Files.readAllBytes(candidate.sourceFile))
            val copiedDigest = sha256(Files.readAllBytes(temporary))
            require(
                checkedCopy.id == candidate.id &&
                    checkedCopy.name == candidate.name &&
                    checkedCopy.version == candidate.version &&
                    checkedCopy.apiVersion == candidate.apiVersion &&
                    checkedCopy.signerSha256 == candidate.signerSha256 &&
                    inspectedDigest == copiedDigest,
            ) {
                "The extension changed after it was inspected."
            }
            try {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING)
            }
            restrictPermissions(destination, FILE_PERMISSIONS)
            val trust = readTrust()
            trust.setProperty(candidate.id, candidate.signerSha256)
            writeTrust(trust)
            discard(candidate)
        } finally {
            Files.deleteIfExists(temporary)
        }
        reload()
    }

    fun uninstall(id: String) {
        require(isSafeId(id)) { "Invalid extension ID." }
        closeRuntime(id)
        Files.deleteIfExists(extensionDirectory.resolve(id + ".jar"))
        val trust = readTrust()
        trust.remove(id)
        writeTrust(trust)
        reload()
    }

    fun sources(): List<FutonDesktopSource> = runtimes.flatMap { runtime ->
        runCatching { runtime.extension?.createSources().orEmpty() }.getOrDefault(emptyList())
    }

    fun reload() {
        closeRuntimes()
        if (!Files.isDirectory(extensionDirectory)) {
            mutableState.value = emptyList()
            return
        }
        val trust = readTrust()
        val loaded = mutableListOf<LoadedExtension>()
        Files.list(extensionDirectory).use { paths ->
            paths.filter { it.fileName.toString().endsWith(".jar", ignoreCase = true) }
                .sorted()
                .forEach { jarPath ->
                    val candidate = runCatching { inspect(jarPath) }.getOrElse { error ->
                        loaded += LoadedExtension(
                            DesktopInstalledExtension(
                                id = jarPath.fileName.toString(),
                                name = jarPath.fileName.toString(),
                                version = "unknown",
                                signerSha256 = "",
                                sourceCount = 0,
                                error = error.message ?: "Invalid extension archive.",
                            ),
                            null,
                            null,
                        )
                        return@forEach
                    }
                    val trusted = trust.getProperty(candidate.id)
                    if (!candidate.signerSha256.equals(trusted, ignoreCase = true)) {
                        loaded += LoadedExtension(
                            DesktopInstalledExtension(
                                id = candidate.id,
                                name = candidate.name,
                                version = candidate.version,
                                signerSha256 = candidate.signerSha256,
                                sourceCount = 0,
                                error = "Publisher fingerprint is not trusted. Re-install and explicitly approve this signer.",
                            ),
                            null,
                            null,
                        )
                        return@forEach
                    }
                    val classLoader = URLClassLoader(
                        arrayOf(jarPath.toUri().toURL()),
                        FutonDesktopExtension::class.java.classLoader,
                    )
                    val extension = runCatching {
                        java.util.ServiceLoader.load(FutonDesktopExtension::class.java, classLoader)
                            .toList()
                            .singleOrNull { it.id == candidate.id }
                            ?: throw IllegalStateException(
                                "JAR must provide exactly one KonDesktopExtension (legacy FutonDesktopExtension ABI) with ID '" + candidate.id + "'.",
                            )
                    }.getOrElse { error ->
                        classLoader.close()
                        loaded += LoadedExtension(
                            DesktopInstalledExtension(
                                candidate.id,
                                candidate.name,
                                candidate.version,
                                candidate.signerSha256,
                                0,
                                error.message ?: "Extension failed to load.",
                            ),
                            null,
                            null,
                        )
                        return@forEach
                    }
                    val sources = runCatching { extension.createSources() }.getOrElse { error ->
                        classLoader.close()
                        loaded += LoadedExtension(
                            DesktopInstalledExtension(
                                candidate.id,
                                candidate.name,
                                candidate.version,
                                candidate.signerSha256,
                                0,
                                error.message ?: "Extension source initialization failed.",
                            ),
                            null,
                            null,
                        )
                        return@forEach
                    }
                    val sourceIds = sources.map { it.id }
                    if (sourceIds.any { it.isBlank() } || sourceIds.size != sourceIds.distinct().size) {
                        classLoader.close()
                        loaded += LoadedExtension(
                            DesktopInstalledExtension(
                                candidate.id,
                                candidate.name,
                                candidate.version,
                                candidate.signerSha256,
                                0,
                                "Extension exposes invalid or duplicate source IDs.",
                            ),
                            null,
                            null,
                        )
                        return@forEach
                    }
                    loaded += LoadedExtension(
                        DesktopInstalledExtension(
                            candidate.id,
                            extension.name,
                            extension.version,
                            candidate.signerSha256,
                            sources.size,
                        ),
                        classLoader,
                        extension,
                    )
                }
        }
        runtimes = loaded
        mutableState.value = loaded.map { it.descriptor }
    }

    override fun close() = closeRuntimes()

    private fun verifyJarAndGetSigner(jar: JarFile): String {
        val fingerprints = linkedSetOf<String>()
        var verifiedEntries = 0
        var uncompressedBytes = 0L
        val entries = jar.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (entry.isDirectory || entry.name.startsWith("META-INF/", ignoreCase = true)) continue
            require(entry.name.length <= MAX_ENTRY_NAME_CHARS) {
                "Extension JAR contains an excessively long entry name."
            }
            verifiedEntries++
            require(verifiedEntries <= MAX_SIGNED_ENTRIES) {
                "Extension JAR contains too many entries."
            }
            jar.getInputStream(entry).use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    uncompressedBytes += read
                    require(uncompressedBytes <= MAX_UNCOMPRESSED_EXTENSION_BYTES) {
                        "Extension JAR expands beyond the 256 MiB safety limit."
                    }
                }
            }
            val signers = entry.codeSigners
                ?: throw IllegalArgumentException("Extension JAR must be signed. Unsigned entry: " + entry.name)
            val entryFingerprints = signers.flatMap { signer ->
                signer.signerCertPath.certificates.map { certificate -> sha256(certificate.encoded) }
            }.toSet()
            require(entryFingerprints.size == 1) { "Each JAR entry must have one unambiguous publisher certificate." }
            fingerprints += entryFingerprints
        }
        require(verifiedEntries > 0 && fingerprints.size == 1) {
            "Extension JAR must contain signed classes and use a single publisher certificate."
        }
        return fingerprints.single()
    }

    private fun readTrust(): Properties = Properties().also { properties ->
        if (Files.isRegularFile(trustFile)) Files.newInputStream(trustFile).use(properties::load)
    }

    private fun writeTrust(properties: Properties) {
        Files.createDirectories(extensionDirectory)
        val temporary = Files.createTempFile(extensionDirectory, ".trusted-", ".tmp")
        try {
            Files.newOutputStream(temporary).use {
                properties.store(it, "Kon Desktop trusted extension publishers")
            }
            restrictPermissions(temporary, FILE_PERMISSIONS)
            try {
                Files.move(temporary, trustFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, trustFile, StandardCopyOption.REPLACE_EXISTING)
            }
            restrictPermissions(trustFile, FILE_PERMISSIONS)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun closeRuntime(id: String) {
        runtimes.filter { it.descriptor.id == id }.forEach { runtime ->
            runCatching { runtime.classLoader?.close() }
        }
        runtimes = runtimes.filterNot { it.descriptor.id == id }
    }

    private fun closeRuntimes() {
        runtimes.forEach { runtime -> runCatching { runtime.classLoader?.close() } }
        runtimes = emptyList()
    }

    private fun sha256(value: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(value)
        .joinToString("") { "%02x".format(it) }

    companion object {
        const val SUPPORTED_API_VERSION = 1
        const val MAX_EXTENSION_BYTES = 64L * 1024L * 1024L
        const val MAX_UNCOMPRESSED_EXTENSION_BYTES = 256L * 1024L * 1024L
        const val MAX_SIGNED_ENTRIES = 20_000
        const val MAX_ENTRY_NAME_CHARS = 1_024
        const val ATTR_KON_ID = "Kon-Extension-Id"
        const val ATTR_KON_NAME = "Kon-Extension-Name"
        const val ATTR_KON_VERSION = "Kon-Extension-Version"
        const val ATTR_KON_API = "Kon-Extension-API"
        @Deprecated("Use ATTR_KON_ID; retained for existing Futon extension JARs.")
        const val ATTR_ID = "Futon-Extension-Id"
        @Deprecated("Use ATTR_KON_NAME; retained for existing Futon extension JARs.")
        const val ATTR_NAME = "Futon-Extension-Name"
        @Deprecated("Use ATTR_KON_VERSION; retained for existing Futon extension JARs.")
        const val ATTR_VERSION = "Futon-Extension-Version"
        @Deprecated("Use ATTR_KON_API; retained for existing Futon extension JARs.")
        const val ATTR_API = "Futon-Extension-API"

        fun isSafeId(id: String): Boolean = SAFE_ID.matches(id)

        private val SAFE_ID = Regex("[a-z0-9][a-z0-9._-]{1,63}")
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
            val base = if (xdg != null) Path.of(xdg) else Path.of(System.getProperty("user.home"), ".local", "share")
            return base.resolve("kon")
        }

        private fun restrictPermissions(path: Path, permissions: Set<PosixFilePermission>) {
            runCatching { Files.setPosixFilePermissions(path, permissions) }
        }
    }
}
