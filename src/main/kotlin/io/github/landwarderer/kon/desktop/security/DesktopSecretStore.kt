package io.github.landwarderer.kon.desktop.security

import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

interface DesktopSecretStore {
    fun isAvailable(): Boolean
    fun put(key: String, value: String): Boolean
    fun get(key: String): String?
    fun delete(key: String): Boolean
}

/**
 * Host sessions use Secret Service through libsecret/secret-tool. Flatpak sessions use the
 * XDG Secret portal exposed by libsecret in the Freedesktop 26.08 runtime.
 *
 * Availability checks the bus service and interface, not whether a matching item already
 * exists. An empty keyring is still a working keyring.
 */
class LinuxSecretService(
    private val executable: String = "secret-tool",
) : DesktopSecretStore {
    override fun isAvailable(): Boolean = runCatching {
        if (!secretToolAvailable()) return@runCatching false
        DBusConnectionBuilder.forSessionBus().withShared(false).build().use { connection ->
            if (isFlatpak()) {
                if (connection.getDBusOwnerName(PORTAL_SERVICE) == null) {
                    false
                } else {
                    val portal = connection.getRemoteObject(
                        PORTAL_SERVICE,
                        PORTAL_PATH,
                        DBusIntrospectable::class.java,
                    )
                    portal.Introspect().contains("interface name=\"$PORTAL_SECRET_INTERFACE\"")
                }
            } else {
                connection.getDBusOwnerName(SECRET_SERVICE) != null
            }
        }
    }.getOrDefault(false)

    override fun put(key: String, value: String): Boolean {
        if (!isAvailable()) return false
        return runCatching {
            val (exitCode, output) = runSecretTool(
                "store", "--label=Kon desktop credentials",
                "application", "kon", "key", key,
                input = value,
            )
            if (exitCode != 0) throw IOException(output.take(500).ifBlank { "Secret Service rejected the credential." })
            true
        }.getOrDefault(false)
    }

    override fun get(key: String): String? {
        if (!isAvailable()) return null
        return runCatching {
            lookupSecret("kon", key) ?: lookupSecret("futon", key)
        }.getOrNull()
    }

    override fun delete(key: String): Boolean {
        if (!isAvailable()) return false
        return runCatching {
            val konDeleted = runSecretTool("clear", "application", "kon", "key", key).first == 0
            val legacyDeleted = runSecretTool("clear", "application", "futon", "key", key).first == 0
            konDeleted || legacyDeleted
        }.getOrDefault(false)
    }

    private fun runSecretTool(vararg arguments: String, input: String? = null): Pair<Int, String> {
        val process = ProcessBuilder(listOf(executable) + arguments)
            .redirectErrorStream(true)
            .start()
        if (input != null) process.outputStream.use { it.write(input.toByteArray(StandardCharsets.UTF_8)) }
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw IOException("Secret Service did not respond.")
        }
        val output = process.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        return process.exitValue() to output
    }

    private fun lookupSecret(application: String, key: String): String? {
        val (exitCode, output) = runSecretTool("lookup", "application", application, "key", key)
        return output.trimEnd('\r', '\n').takeIf { exitCode == 0 && it.isNotEmpty() }
    }

    private fun secretToolAvailable(): Boolean = runCatching {
        val process = ProcessBuilder(executable, "--help")
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .start()
        if (!process.waitFor(3, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            false
        } else {
            process.exitValue() == 0
        }
    }.getOrDefault(false)

    private fun isFlatpak(): Boolean = !System.getenv("FLATPAK_ID").isNullOrBlank()

    private companion object {
        const val SECRET_SERVICE = "org.freedesktop.secrets"
        const val PORTAL_SERVICE = "org.freedesktop.portal.Desktop"
        const val PORTAL_PATH = "/org/freedesktop/portal/desktop"
        const val PORTAL_SECRET_INTERFACE = "org.freedesktop.portal.Secret"
    }
}

@DBusInterfaceName("org.freedesktop.DBus.Introspectable")
interface DBusIntrospectable : DBusInterface {
    fun Introspect(): String
}

/** In-memory implementation for tests. */
class InMemoryDesktopSecretStore : DesktopSecretStore {
    private val values = java.util.concurrent.ConcurrentHashMap<String, String>()
    override fun isAvailable(): Boolean = true
    override fun put(key: String, value: String): Boolean { values[key] = value; return true }
    override fun get(key: String): String? = values[key]
    override fun delete(key: String): Boolean { values.remove(key); return true }
}
