package io.github.landwarderer.futon.desktop.platform

import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.util.concurrent.TimeUnit

/**
 * Uses the desktop notification portal in Flatpak, the standard Freedesktop notification
 * service on a host session, then notify-send as a compatibility fallback.
 */
object LinuxDesktopNotifications {
    private const val PORTAL_SERVICE = "org.freedesktop.portal.Desktop"
    private const val PORTAL_PATH = "/org/freedesktop/portal/desktop"
    private const val NOTIFICATION_ID = "futon-download"

    fun send(title: String, body: String, urgent: Boolean = false) {
        if (title.isBlank()) return
        val safeTitle = title.take(256)
        val safeBody = body.take(2_048)
        val inFlatpak = !System.getenv("FLATPAK_ID").isNullOrBlank()
        val delivered = if (inFlatpak) {
            runCatching { sendThroughPortal(safeTitle, safeBody) }.isSuccess
        } else {
            runCatching { sendThroughNotificationDaemon(safeTitle, safeBody, urgent) }.isSuccess
        }
        if (!delivered) sendWithNotifySend(safeTitle, safeBody, urgent)
    }

    private fun sendThroughPortal(title: String, body: String) {
        DBusConnectionBuilder.forSessionBus().withShared(false).build().use { connection ->
            val portal = connection.getRemoteObject(
                PORTAL_SERVICE,
                PORTAL_PATH,
                PortalNotification::class.java,
            )
            val notification = linkedMapOf<String, Variant<*>>(
                "title" to Variant(title),
                "body" to Variant(body),
            )
            portal.AddNotification(NOTIFICATION_ID, notification)
        }
    }

    private fun sendThroughNotificationDaemon(title: String, body: String, urgent: Boolean) {
        DBusConnectionBuilder.forSessionBus().withShared(false).build().use { connection ->
            val daemon = connection.getRemoteObject(
                "org.freedesktop.Notifications",
                "/org/freedesktop/Notifications",
                FreedesktopNotifications::class.java,
            )
            val hints = if (urgent) {
                mapOf(
                    "urgency" to Variant(1.toByte()),
                    "desktop-entry" to Variant("io.github.landwarderer.futon"),
                )
            } else {
                mapOf("desktop-entry" to Variant("io.github.landwarderer.futon"))
            }
            daemon.Notify(
                "Futon",
                UInt32(0),
                "io.github.landwarderer.futon",
                title,
                body,
                emptyList(),
                hints,
                5_000,
            )
        }
    }

    private fun sendWithNotifySend(title: String, body: String, urgent: Boolean) {
        runCatching {
            val command = mutableListOf(
                "notify-send",
                "--app-name=Futon",
                "--icon=io.github.landwarderer.futon",
            )
            if (urgent) command += "--urgency=normal"
            command += title
            command += body
            val process = ProcessBuilder(command)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start()
            if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
        }
    }

    @DBusInterfaceName("org.freedesktop.portal.Notification")
    private interface PortalNotification : DBusInterface {
        fun AddNotification(id: String, notification: Map<String, Variant<*>>)
    }

    @DBusInterfaceName("org.freedesktop.Notifications")
    private interface FreedesktopNotifications : DBusInterface {
        fun Notify(
            appName: String,
            replacesId: UInt32,
            appIcon: String,
            summary: String,
            body: String,
            actions: List<String>,
            hints: Map<String, Variant<*>>,
            expireTimeout: Int,
        ): UInt32
    }
}
