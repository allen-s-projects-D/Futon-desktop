package io.github.landwarderer.futon.desktop.platform

import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.DBusMemberName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.net.URI
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Linux portal bridge. FileChooser uses the active desktop portal backend (GTK on GNOME,
 * Qt on Plasma) and returns document-portal file URIs, preserving sandbox grants.
 */
object LinuxXdgDesktopPortal {
    private const val SERVICE = "org.freedesktop.portal.Desktop"
    private const val DESKTOP_PATH = "/org/freedesktop/portal/desktop"
    private const val FILE_CHOOSER_PATH = DESKTOP_PATH
    private const val RESPONSE_TIMEOUT_SECONDS = 300L

    fun isAvailable(): Boolean = runCatching {
        sessionConnection().use { connection ->
            connection.getDBusOwnerName(SERVICE) != null
        }
    }.getOrDefault(false)

    fun openFile(title: String, suggestedName: String? = null): Path? =
        chooseFile(title, suggestedName, save = false)

    fun saveFile(title: String, suggestedName: String): Path? =
        chooseFile(title, suggestedName, save = true)

    private fun chooseFile(title: String, suggestedName: String?, save: Boolean): Path? {
        require(title.isNotBlank()) { "A file-dialog title is required." }
        val connection = sessionConnection()
        return connection.use { bus ->
            val portalOwner = bus.getDBusOwnerName(SERVICE)
                ?: throw IllegalStateException("The XDG desktop portal is not running on this session bus.")
            val chooser = bus.getRemoteObject(SERVICE, FILE_CHOOSER_PATH, PortalFileChooser::class.java)
            val requestToken = "futon_${UUID.randomUUID().toString().replace("-", "")}"
            val sender = bus.uniqueName
                ?: throw IllegalStateException("The session bus did not assign a unique sender name.")
            val senderToken = sender.removePrefix(":").replace('.', '_')
            val requestPath = "$DESKTOP_PATH/request/$senderToken/$requestToken"
            val result = AtomicReference<PortalRequest.Response?>()
            val completed = CountDownLatch(1)
            val handler = DBusSigHandler<PortalRequest.Response> { signal ->
                // A portal request object is created by OpenFile/SaveFile itself. Subscribe
                // by portal owner before making that call and filter on the predicted path.
                if (signal.path == requestPath) {
                    result.set(signal)
                    completed.countDown()
                }
            }
            val registration = bus.addSigHandler(
                PortalRequest.Response::class.java,
                portalOwner,
                handler,
            )
            try {
                val options = linkedMapOf<String, Variant<*>>(
                    "handle_token" to Variant(requestToken),
                )
                if (save && !suggestedName.isNullOrBlank()) {
                    options["current_name"] = Variant(suggestedName.take(255))
                }
                val request = if (save) {
                    chooser.SaveFile("", title, options)
                } else {
                    chooser.OpenFile("", title, options)
                }
                if (request.path != requestPath) {
                    throw IllegalStateException("The XDG portal returned an unexpected request handle.")
                }
                if (!completed.await(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    throw IllegalStateException("The XDG portal file chooser did not respond before timing out.")
                }
                val response = result.get()
                    ?: throw IllegalStateException("The XDG portal returned an empty response.")
                when (response.response.toLong()) {
                    0L -> {
                        val uris = response.results["uris"]?.value
                        val rawUri = when (uris) {
                            is List<*> -> uris.firstOrNull() as? String
                            is Array<*> -> uris.firstOrNull() as? String
                            else -> null
                        } ?: throw IllegalStateException("The XDG portal did not return a selected file URI.")
                        val uri = URI(rawUri)
                        require(uri.scheme.equals("file", ignoreCase = true)) {
                            "The XDG portal returned an unsupported non-file URI."
                        }
                        Path.of(uri)
                    }
                    1L -> null
                    else -> throw IllegalStateException("The XDG portal could not complete the file selection.")
                }
            } finally {
                registration.close()
            }
        }
    }

    private fun sessionConnection(): DBusConnection =
        DBusConnectionBuilder.forSessionBus().withShared(false).build()

    @DBusInterfaceName("org.freedesktop.portal.FileChooser")
    interface PortalFileChooser : DBusInterface {
        fun OpenFile(parentWindow: String, title: String, options: Map<String, Variant<*>>): DBusPath
        fun SaveFile(parentWindow: String, title: String, options: Map<String, Variant<*>>): DBusPath
    }

    @DBusInterfaceName("org.freedesktop.portal.Request")
    interface PortalRequest : DBusInterface {
        @DBusMemberName("Response")
        class Response(
            objectPath: String,
            val response: UInt32,
            val results: Map<String, Variant<*>>,
        ) : DBusSignal(objectPath, response, results)
    }
}
