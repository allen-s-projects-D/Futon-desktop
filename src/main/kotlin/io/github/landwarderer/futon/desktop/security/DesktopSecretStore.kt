package io.github.landwarderer.futon.desktop.security

import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

interface DesktopSecretStore {
    fun isAvailable(): Boolean
    fun put(key: String, value: String): Boolean
    fun get(key: String): String?
    fun delete(key: String): Boolean
}

/** Uses Linux Secret Service via secret-tool. Values are passed on stdin, not as process arguments. */
class LinuxSecretService(
    private val executable: String = "secret-tool",
) : DesktopSecretStore {
    override fun isAvailable(): Boolean = runCatching {
        // --help only proves the executable exists. A lookup exercises the actual session-bus
        // Secret Service connection and reports a locked/unavailable keyring as unavailable.
        val process = ProcessBuilder(executable, "search", "application", "futon")
            .redirectErrorStream(true)
            .start()
        if (!process.waitFor(4, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return@runCatching false
        }
        process.inputStream.use { it.readNBytes(4_096) }
        process.exitValue() == 0
    }.getOrDefault(false)

    override fun put(key: String, value: String): Boolean {
        if (!isAvailable()) return false
        return runCatching {
            val process = ProcessBuilder(
                executable, "store", "--label=Futon desktop credentials",
                "application", "futon", "key", key,
            ).start()
            process.outputStream.use { it.write(value.toByteArray(StandardCharsets.UTF_8)) }
            if (!process.waitFor(15, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                throw IOException("Secret Service did not respond while saving a credential.")
            }
            if (process.exitValue() != 0) {
                val reason = process.errorStream.bufferedReader().use { it.readText() }.take(500)
                throw IOException(reason.ifBlank { "Secret Service rejected the credential." })
            }
            true
        }.getOrDefault(false)
    }

    override fun get(key: String): String? {
        if (!isAvailable()) return null
        return runCatching {
            val process = ProcessBuilder(
                executable, "lookup", "application", "futon", "key", key,
            ).start()
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return@runCatching null
            }
            if (process.exitValue() != 0) return@runCatching null
            process.inputStream.bufferedReader(StandardCharsets.UTF_8).use {
                it.readText().trimEnd('\r', '\n')
            }.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    override fun delete(key: String): Boolean {
        if (!isAvailable()) return false
        return runCatching {
            val process = ProcessBuilder(
                executable, "clear", "application", "futon", "key", key,
            ).start()
            process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0
        }.getOrDefault(false)
    }
}

/** In-memory implementation for tests. */
class InMemoryDesktopSecretStore : DesktopSecretStore {
    private val values = java.util.concurrent.ConcurrentHashMap<String, String>()
    override fun isAvailable(): Boolean = true
    override fun put(key: String, value: String): Boolean { values[key] = value; return true }
    override fun get(key: String): String? = values[key]
    override fun delete(key: String): Boolean { values.remove(key); return true }
}
