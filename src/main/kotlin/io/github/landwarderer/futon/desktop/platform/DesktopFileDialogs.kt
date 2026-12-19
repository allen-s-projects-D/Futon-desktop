package io.github.landwarderer.futon.desktop.platform

import java.awt.EventQueue
import java.awt.FileDialog
import java.awt.Frame
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicReference

/**
 * Uses the XDG document portal on Linux. The portal grants access to the selected document
 * without exposing the rest of the user's home directory to sandboxed applications.
 */
object DesktopFileDialogs {
    fun openFile(title: String, suggestedName: String? = null): Path? {
        if (isLinux()) {
            try {
                return LinuxXdgDesktopPortal.openFile(title, suggestedName)
            } catch (failure: Exception) {
                if (!System.getenv("FLATPAK_ID").isNullOrBlank()) {
                    throw IOException(
                        "The desktop file portal is unavailable. Install or enable xdg-desktop-portal and its GNOME/Plasma backend.",
                        failure,
                    )
                }
                // On an unsandboxed host, retain a native AWT fallback for minimal desktops
                // which do not provide xdg-desktop-portal.
            }
        }
        return showAwtDialog(title, FileDialog.LOAD, suggestedName)
    }

    fun saveFile(title: String, suggestedName: String): Path? {
        require(suggestedName.isNotBlank()) { "A suggested save filename is required." }
        if (isLinux()) {
            try {
                return LinuxXdgDesktopPortal.saveFile(title, suggestedName)
            } catch (failure: Exception) {
                if (!System.getenv("FLATPAK_ID").isNullOrBlank()) {
                    throw IOException(
                        "The desktop save portal is unavailable. Install or enable xdg-desktop-portal and its GNOME/Plasma backend.",
                        failure,
                    )
                }
            }
        }
        return showAwtDialog(title, FileDialog.SAVE, suggestedName)
    }

    private fun showAwtDialog(title: String, mode: Int, suggestedName: String?): Path? {
        if (java.awt.GraphicsEnvironment.isHeadless()) {
            throw IOException("A graphical file chooser is unavailable in this session.")
        }
        val selected = AtomicReference<Path?>()
        val failure = AtomicReference<Throwable?>()
        val action = Runnable {
            try {
                val dialog = FileDialog(null as Frame?, title, mode)
                if (!suggestedName.isNullOrBlank()) dialog.file = suggestedName
                dialog.isVisible = true
                val filename = dialog.file
                val directory = dialog.directory
                if (filename != null && directory != null) {
                    val path = Path.of(directory, filename).toAbsolutePath().normalize()
                    selected.set(path)
                }
                dialog.dispose()
            } catch (error: Throwable) {
                failure.set(error)
            }
        }
        try {
            if (EventQueue.isDispatchThread()) action.run() else EventQueue.invokeAndWait(action)
        } catch (error: InvocationTargetException) {
            throw IOException("Unable to open the desktop file chooser.", error.targetException)
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("The file chooser was interrupted.", error)
        }
        failure.get()?.let { throw IOException("Unable to open the desktop file chooser.", it) }
        return selected.get()?.also { path ->
            if (mode == FileDialog.LOAD && (!Files.isRegularFile(path) || !Files.isReadable(path))) {
                throw IOException("The selected file is not readable.")
            }
        }
    }

    private fun isLinux(): Boolean =
        System.getProperty("os.name", "").contains("linux", ignoreCase = true)
}

/** Read-only host diagnostics; it never changes compositor or per-monitor scaling settings. */
object LinuxDesktopDisplayDiagnostics {
    fun describe(): List<String> {
        if (!System.getProperty("os.name", "").contains("linux", ignoreCase = true)) return emptyList()
        val output = mutableListOf<String>()
        output += "Desktop: ${System.getenv("XDG_CURRENT_DESKTOP") ?: System.getenv("DESKTOP_SESSION") ?: "unknown"}"
        output += "Session type: ${System.getenv("XDG_SESSION_TYPE") ?: "unknown"}"
        output += "Wayland display: ${System.getenv("WAYLAND_DISPLAY") ?: "not available"}"
        output += "X11 display: ${System.getenv("DISPLAY") ?: "not available"}"
        output += "Desktop scale hints: " + listOf("GDK_SCALE", "GDK_DPI_SCALE", "QT_SCALE_FACTOR", "XCURSOR_SIZE")
            .mapNotNull { key -> System.getenv(key)?.let { "$key=$it" } }
            .ifEmpty { listOf("none exported; compositor/toolkit defaults apply") }
            .joinToString(", ")
        runCatching {
            val environment = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
            val devices = environment.screenDevices
            output += "Detected displays: ${devices.size}"
            devices.forEachIndexed { index, device ->
                val configuration = device.defaultConfiguration
                val transform = configuration.defaultTransform
                val bounds = configuration.bounds
                output += "Display ${index + 1}: ${bounds.width}x${bounds.height} at ${bounds.x},${bounds.y}; " +
                    "scale ${"%.2f".format(transform.scaleX)}x${"%.2f".format(transform.scaleY)}"
            }
        }.onFailure {
            output += "Display geometry: unavailable (${it.javaClass.simpleName})"
        }
        return output
    }
}
