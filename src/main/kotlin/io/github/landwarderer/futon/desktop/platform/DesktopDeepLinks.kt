package io.github.landwarderer.futon.desktop.platform

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

sealed interface DesktopLaunchTarget {
    data class OpenFile(val path: Path) : DesktopLaunchTarget
    data class OpenLibraryItem(val itemId: String) : DesktopLaunchTarget
}

data class DesktopLaunchRequest(
    val filesToOpen: List<Path> = emptyList(),
    val libraryItemId: String? = null,
    val openFileDialog: Boolean = false,
)

/**
 * Version 1 of Futon's desktop deep-link contract.
 *
 *   futon://open?path=%2Fabsolute%2Fpath%2Fbook.cbz
 *   futon://library?item=<existing-local-library-item-id>
 *
 * Links can only target a local reader document or an existing local library record.
 * The handler never downloads a URL, invokes a shell, or accepts arbitrary remote schemes.
 */
object DesktopDeepLinks {
    const val SCHEME = "futon"
    private val supportedExtensions = setOf("cbz", "pdf", "epub")
    private val libraryIdPattern = Regex("[A-Za-z0-9:_-]{1,256}")

    fun parse(value: String): DesktopLaunchTarget? {
        val uri = try {
            URI(value)
        } catch (error: Exception) {
            if (value.startsWith("$SCHEME:", ignoreCase = true)) {
                throw IllegalArgumentException("The Futon link is malformed.", error)
            }
            return null
        }
        if (!uri.scheme.equals(SCHEME, ignoreCase = true)) return null
        require(uri.rawUserInfo == null && uri.port == -1) { "Futon links cannot contain user information or ports." }
        require(uri.rawFragment == null) { "Futon links cannot contain fragments." }
        val command = uri.host?.lowercase(Locale.ROOT)
            ?: throw IllegalArgumentException("The Futon link does not specify an action.")
        val parameters = parseQuery(uri.rawQuery)
        return when (command) {
            "open" -> {
                require(uri.rawPath.isNullOrEmpty() || uri.rawPath == "/") {
                    "The Futon open link has an unexpected path."
                }
                require(parameters.keys == setOf("path")) {
                    "Futon open links require exactly one 'path' parameter."
                }
                val rawPath = parameters.getValue("path")
                val path = Path.of(rawPath)
                require(path.isAbsolute) { "Futon links can open only absolute local file paths." }
                val normalized = path.normalize()
                val extension = normalized.fileName?.toString()?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)
                require(extension in supportedExtensions) {
                    "Futon links support only CBZ, PDF, and EPUB files."
                }
                require(Files.isRegularFile(normalized) && Files.isReadable(normalized)) {
                    "The file referenced by this Futon link does not exist or is not readable."
                }
                DesktopLaunchTarget.OpenFile(normalized)
            }
            "library" -> {
                require(uri.rawPath.isNullOrEmpty() || uri.rawPath == "/") {
                    "The Futon library link has an unexpected path."
                }
                require(parameters.keys == setOf("item")) {
                    "Futon library links require exactly one 'item' parameter."
                }
                val id = parameters.getValue("item")
                require(isValidLibraryItemId(id)) { "The Futon library item identifier is invalid." }
                DesktopLaunchTarget.OpenLibraryItem(id)
            }
            else -> throw IllegalArgumentException("Unsupported Futon link action: $command")
        }
    }

    fun fromArguments(args: Array<String>): DesktopLaunchRequest {
        val files = linkedSetOf<Path>()
        var libraryItemId: String? = null
        var openFileDialog = false

        args.forEach { argument ->
            when {
                argument == "--import-file" -> openFileDialog = true
                argument.startsWith("--") -> Unit
                argument.startsWith("$SCHEME:", ignoreCase = true) -> when (val target = parse(argument)) {
                    is DesktopLaunchTarget.OpenFile -> files.add(target.path)
                    is DesktopLaunchTarget.OpenLibraryItem -> {
                        require(libraryItemId == null || libraryItemId == target.itemId) {
                            "A Futon launch can open only one library item at a time."
                        }
                        libraryItemId = target.itemId
                    }
                    null -> Unit
                }
                else -> parseFileArgument(argument)?.let(files::add)
            }
        }
        require(files.isEmpty() || libraryItemId == null) {
            "A Futon launch cannot open a file and a library item simultaneously."
        }
        return DesktopLaunchRequest(files.toList(), libraryItemId, openFileDialog)
    }

    private fun isValidLibraryItemId(id: String): Boolean {
        if (libraryIdPattern.matches(id)) return true
        if (!id.startsWith("local:") || id.length > 4096 || id.any { it.isISOControl() }) return false

        val path = runCatching { Path.of(id.removePrefix("local:")) }.getOrNull() ?: return false
        return path.isAbsolute && path == path.normalize()
    }

    private fun parseFileArgument(value: String): Path? = runCatching {
        val uri = runCatching { URI(value) }.getOrNull()
        val path = if (uri?.scheme != null) {
            require(uri.scheme.equals("file", ignoreCase = true) && uri.rawAuthority.isNullOrBlank()) {
                "Only local file URIs can be opened by Futon."
            }
            Path.of(uri)
        } else {
            Path.of(value)
        }
        path.toAbsolutePath().normalize().takeIf { Files.isRegularFile(it) && Files.isReadable(it) }
    }.getOrNull()

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        require(!rawQuery.isNullOrBlank()) { "The Futon link is missing its required parameter." }
        val result = linkedMapOf<String, String>()
        rawQuery.split('&').forEach { pair ->
            require(pair.isNotBlank()) { "The Futon link contains an empty parameter." }
            val separator = pair.indexOf('=')
            require(separator > 0) { "The Futon link contains a malformed parameter." }
            val key = URLDecoder.decode(pair.substring(0, separator), StandardCharsets.UTF_8)
            val value = URLDecoder.decode(pair.substring(separator + 1), StandardCharsets.UTF_8)
            require(key.isNotBlank() && value.isNotBlank()) { "Futon link parameters cannot be empty." }
            require(result.putIfAbsent(key, value) == null) { "Futon links cannot repeat parameters." }
        }
        return result
    }
}
