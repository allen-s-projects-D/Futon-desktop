package io.github.landwarderer.futon.desktop.download

import kotlinx.serialization.Serializable
import io.github.landwarderer.futon.desktop.platform.LinuxDesktopNotifications
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

internal const val MAX_DOWNLOAD_WORKER_SLOTS = 4

internal fun isDownloadWorkerSlotEnabled(workerIndex: Int, configuredLimit: Int): Boolean =
    workerIndex in 0 until configuredLimit.coerceIn(1, MAX_DOWNLOAD_WORKER_SLOTS)

@Serializable
data class DesktopDownloadPolicy(
    val maxConcurrentPerQueue: Int = 2,
    val requireUnmeteredNetwork: Boolean = false,
    val requireExternalPower: Boolean = false,
    val offPeakOnly: Boolean = false,
    val offPeakStart: String = "22:00",
    val offPeakEnd: String = "07:00",
    val smartDownloadNextChapters: Int = 0,
    val notificationsEnabled: Boolean = true,
    val maxRetries: Int = 3,
    val retryBackoffSeconds: Long = 30,
) {
    fun validated(): DesktopDownloadPolicy {
        require(maxConcurrentPerQueue in 1..4) { "Concurrent downloads must be between 1 and 4." }
        require(smartDownloadNextChapters in 0..20) { "Smart download must queue between 0 and 20 chapters." }
        require(maxRetries in 0..8) { "Download retries must be between 0 and 8." }
        require(retryBackoffSeconds in 5L..3_600L) { "Retry delay must be between 5 seconds and 1 hour." }
        LocalTime.parse(offPeakStart)
        LocalTime.parse(offPeakEnd)
        return this
    }
}

class DesktopDownloadPolicyStore(
    private val dataDirectory: Path = defaultDataDirectory(),
) {
    private val directory = dataDirectory.resolve("downloads")
    private val file = directory.resolve("policy.json")
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    @Synchronized
    fun load(): DesktopDownloadPolicy {
        if (!Files.isRegularFile(file)) return DesktopDownloadPolicy()
        return try {
            json.decodeFromString<DesktopDownloadPolicy>(Files.readString(file)).validated()
        } catch (error: Exception) {
            throw IOException("The Futon download policy is invalid. It was not overwritten.", error)
        }
    }

    @Synchronized
    fun save(policy: DesktopDownloadPolicy) {
        val validated = policy.validated()
        Files.createDirectories(directory)
        restrictPermissions(directory, DIRECTORY_PERMISSIONS)
        val temporary = Files.createTempFile(directory, ".download-policy-", ".tmp")
        try {
            Files.writeString(
                temporary,
                json.encodeToString(validated),
                Charsets.UTF_8,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING,
            )
            restrictPermissions(temporary, FILE_PERMISSIONS)
            try {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING)
            }
            restrictPermissions(file, FILE_PERMISSIONS)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun restrictPermissions(path: Path, permissions: Set<PosixFilePermission>) {
        runCatching { Files.setPosixFilePermissions(path, permissions) }
    }

    companion object {
        fun defaultDataDirectory(): Path {
            val xdg = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
            val base = xdg?.let { Path.of(it) }
                ?: Path.of(System.getProperty("user.home"), ".local", "share")
            return base.resolve("futon")
        }

        private val DIRECTORY_PERMISSIONS = setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.OWNER_EXECUTE,
        )
        private val FILE_PERMISSIONS = setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
        )
    }
}

data class DesktopDownloadConstraintResult(
    val allowed: Boolean,
    val reason: String? = null,
)

data class DesktopBackgroundServiceStatus(
    val installed: Boolean,
    val timerActive: Boolean?,
    val workerActive: Boolean?,
    val nextRun: String? = null,
    val lastResult: String? = null,
    val lingeringEnabled: Boolean? = null,
    val message: String? = null,
)

internal fun parseSystemdShowProperties(output: String): Map<String, String> =
    output.lineSequence()
        .mapNotNull { line ->
            val separator = line.indexOf('=')
            if (separator <= 0) null else line.substring(0, separator) to line.substring(separator + 1)
        }
        .toMap()

internal fun parseMeteredNetworkStatus(output: String): Boolean? {
    val statuses = output.lineSequence()
        .map { it.substringAfter(':', it).trim().lowercase() }
        .filter(String::isNotEmpty)
        .toList()
    return when {
        statuses.any { it in setOf("yes", "true", "1") } -> true
        statuses.isNotEmpty() && statuses.all { it in setOf("no", "false", "0") } -> false
        else -> null
    }
}

object DesktopDownloadConstraints {
    fun evaluate(
        policy: DesktopDownloadPolicy,
        now: ZonedDateTime = ZonedDateTime.now(),
        metered: Boolean? = detectMeteredNetwork(),
        externalPower: Boolean = detectExternalPower(),
    ): DesktopDownloadConstraintResult {
        policy.validated()
        if (policy.requireUnmeteredNetwork && metered != false) {
            return DesktopDownloadConstraintResult(
                false,
                if (metered == true) "Waiting for an unmetered network." else "Waiting for network status.",
            )
        }
        if (policy.requireExternalPower && !externalPower) {
            return DesktopDownloadConstraintResult(false, "Waiting for external power.")
        }
        if (policy.offPeakOnly && !isWithinWindow(now.toLocalTime(), policy.offPeakStart, policy.offPeakEnd)) {
            return DesktopDownloadConstraintResult(false, "Waiting for the off-peak download window.")
        }
        return DesktopDownloadConstraintResult(true)
    }

    fun isWithinWindow(time: LocalTime, startText: String, endText: String): Boolean {
        val start = LocalTime.parse(startText)
        val end = LocalTime.parse(endText)
        if (start == end) return true
        return if (start.isBefore(end)) {
            !time.isBefore(start) && time.isBefore(end)
        } else {
            !time.isBefore(start) || time.isBefore(end)
        }
    }

    private fun detectMeteredNetwork(): Boolean? {
        val output = runCommand("nmcli", "-t", "-f", "GENERAL.METERED", "connection", "show", "--active")
            ?: return null
        return parseMeteredNetworkStatus(output)
    }

    private fun detectExternalPower(): Boolean {
        val root = Path.of("/sys/class/power_supply")
        if (!Files.isDirectory(root)) return true
        return runCatching {
            Files.list(root).use { devices ->
                val paths = devices.toList()
                val mainsOnline = paths.any { path ->
                    val type = runCatching { Files.readString(path.resolve("type")).trim() }.getOrNull()
                    type in setOf("Mains", "USB", "USB_C") &&
                        runCatching { Files.readString(path.resolve("online")).trim() == "1" }.getOrDefault(false)
                }
                val batteries = paths.filter { path ->
                    runCatching { Files.readString(path.resolve("type")).trim() == "Battery" }.getOrDefault(false)
                }
                mainsOnline || batteries.isEmpty() || batteries.any { path ->
                    val status = runCatching { Files.readString(path.resolve("status")).trim() }.getOrNull()
                    status == "Charging" || status == "Full"
                }
            }
        }.getOrDefault(true)
    }

    private fun runCommand(vararg command: String): String? = runCatching {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        if (!process.waitFor(3, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return@runCatching null
        }
        if (process.exitValue() != 0) return@runCatching null
        process.inputStream.bufferedReader().use { it.readText().take(4_096) }
    }.getOrNull()
}

class DesktopDownloadProcessLock private constructor(
    private val channel: FileChannel,
    private val lock: FileLock,
) : AutoCloseable {
    override fun close() {
        runCatching { lock.release() }
        runCatching { channel.close() }
    }

    companion object {
        fun tryAcquire(path: Path): DesktopDownloadProcessLock? {
            Files.createDirectories(path.toAbsolutePath().parent)
            val channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            return try {
                val fileLock = try {
                    channel.tryLock()
                } catch (_: OverlappingFileLockException) {
                    null
                }
                if (fileLock == null) {
                    channel.close()
                    null
                } else {
                    runCatching {
                        Files.setPosixFilePermissions(
                            path,
                            setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                        )
                    }
                    DesktopDownloadProcessLock(channel, fileLock)
                }
            } catch (error: Throwable) {
                channel.close()
                throw error
            }
        }
    }
}

object DesktopDownloadNotifications {
    fun completed(title: String, detail: String, enabled: Boolean) {
        if (enabled) LinuxDesktopNotifications.send(title, detail)
    }

    fun failed(title: String, detail: String, enabled: Boolean) {
        if (enabled) LinuxDesktopNotifications.send(title, detail, urgent = true)
    }
}

internal fun requireHostSystemdIntegrationAllowed(flatpakId: String?) {
    require(flatpakId.isNullOrBlank()) {
        "The Flatpak sandbox cannot install a host systemd service. Install the native Debian/RPM package or portable application to enable downloads after logout."
    }
}

internal fun buildLingerEnableCommands(userName: String): List<List<String>> {
    require(userName.isNotBlank() && userName.none { it.code == 0 || it.code == 10 || it.code == 13 }) {
        "A valid local account name is required to enable background downloads after logout."
    }
    return listOf(
        listOf("loginctl", "enable-linger", userName),
        listOf("pkexec", "loginctl", "enable-linger", userName),
    )
}

internal fun selectExecutableLauncher(candidates: Iterable<Path>): Path? =
    candidates.firstOrNull { Files.isRegularFile(it) && Files.isExecutable(it) }

object DesktopBackgroundServiceInstaller {
    private const val UNIT_NAME = "futon-download-worker"
    private val userUnitDirectory: Path
        get() {
            val configHome = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }?.let(Path::of)
                ?: Path.of(System.getProperty("user.home"), ".config")
            return configHome.resolve("systemd").resolve("user")
        }

    fun isInstalled(): Boolean =
        Files.isRegularFile(userUnitDirectory.resolve(UNIT_NAME + ".service")) &&
            Files.isRegularFile(userUnitDirectory.resolve(UNIT_NAME + ".timer"))

    fun status(): DesktopBackgroundServiceStatus {
        if (!isInstalled()) {
            return DesktopBackgroundServiceStatus(
                installed = false,
                timerActive = false,
                workerActive = false,
                message = "Background download scheduling is not installed.",
            )
        }
        val timer = runCatching {
            parseSystemdShowProperties(
                runSystemctlOutput(
                    "show",
                    "--no-pager",
                    "--property=ActiveState",
                    "--property=NextElapseUSecRealtime",
                    UNIT_NAME + ".timer",
                ),
            )
        }.getOrNull()
        val worker = runCatching {
            parseSystemdShowProperties(
                runSystemctlOutput(
                    "show",
                    "--no-pager",
                    "--property=ActiveState",
                    "--property=Result",
                    UNIT_NAME + ".service",
                ),
            )
        }.getOrNull()
        val linger = runCatching {
            runExternalCommand(
                listOf("loginctl", "show-user", System.getProperty("user.name"), "--property=Linger", "--value"),
            ) == "yes"
        }.getOrNull()
        if (timer == null || worker == null) {
            return DesktopBackgroundServiceStatus(
                installed = true,
                timerActive = null,
                workerActive = null,
                lingeringEnabled = linger,
                message = "The unit files exist, but the systemd user manager could not be queried.",
            )
        }
        val timerState = timer["ActiveState"]
        val workerState = worker["ActiveState"]
        return DesktopBackgroundServiceStatus(
            installed = true,
            timerActive = timerState == "active",
            workerActive = workerState == "active" || workerState == "activating",
            nextRun = timer["NextElapseUSecRealtime"]?.takeUnless { it == "n/a" || it == "0" },
            lastResult = worker["Result"]?.takeUnless { it == "success" || it == "n/a" },
            lingeringEnabled = linger,
            message = when {
                timerState != "active" -> "The scheduler is installed but its timer is not active."
                linger == false -> "The timer runs in the login session; logout persistence is disabled."
                else -> "The scheduler is active."
            },
        )
    }

    fun install(): String {
        requireHostSystemdIntegrationAllowed(System.getenv("FLATPAK_ID"))
        val launcher = detectLauncher()
        val dataHome = System.getenv("XDG_DATA_HOME")
            ?.takeIf { it.isNotBlank() }
            ?: Path.of(System.getProperty("user.home"), ".local", "share").toString()
        Files.createDirectories(userUnitDirectory)
        val service = """
            [Unit]
            Description=Futon background manga and novel downloads
            After=network-online.target
            Wants=network-online.target

            [Service]
            Type=oneshot
            Environment=XDG_DATA_HOME=${quoteSystemd(dataHome)}
            ExecStart=$launcher --background-download-worker
            TimeoutStartSec=6h
        """.trimIndent() + "\n"
        val timer = """
            [Unit]
            Description=Resume queued Futon downloads periodically

            [Timer]
            OnCalendar=*:0/5
            AccuracySec=1min
            Persistent=true
            Unit=$UNIT_NAME.service

            [Install]
            WantedBy=timers.target
        """.trimIndent() + "\n"
        try {
            writeAtomic(userUnitDirectory.resolve(UNIT_NAME + ".service"), service)
            writeAtomic(userUnitDirectory.resolve(UNIT_NAME + ".timer"), timer)
            runSystemctl("daemon-reload")
            runSystemctl("enable", "--now", UNIT_NAME + ".timer")
            runSystemctl("start", "--no-block", UNIT_NAME + ".service")
        } catch (error: Throwable) {
            runCatching { runSystemctl("disable", "--now", UNIT_NAME + ".timer") }
            runCatching { runSystemctl("stop", UNIT_NAME + ".service") }
            runCatching { Files.deleteIfExists(userUnitDirectory.resolve(UNIT_NAME + ".timer")) }
            runCatching { Files.deleteIfExists(userUnitDirectory.resolve(UNIT_NAME + ".service")) }
            runCatching { runSystemctl("daemon-reload") }
            throw error
        }
        val currentUser = System.getProperty("user.name").takeIf { it.isNotBlank() }
        val lingeringEnabled = currentUser?.let { user ->
            runCatching { enableLingeringForUser(user) }.getOrDefault(false)
        } == true
        return if (lingeringEnabled) {
            "Background downloads are scheduled every five minutes and can continue after logout and resume after reboot. " +
                "Systemd user lingering is enabled for this account; remove the scheduler to stop Futon jobs."
        } else {
            "Background downloads are scheduled every five minutes while your login session is active. " +
                "This system could not enable systemd lingering; run 'loginctl enable-linger' to allow work after logout."
        }
    }

    fun uninstall(): String {
        if (!isInstalled()) return "The background download service is not installed."
        runCatching { runSystemctl("disable", "--now", UNIT_NAME + ".timer") }
        runCatching { runSystemctl("stop", UNIT_NAME + ".service") }
        Files.deleteIfExists(userUnitDirectory.resolve(UNIT_NAME + ".timer"))
        Files.deleteIfExists(userUnitDirectory.resolve(UNIT_NAME + ".service"))
        runSystemctl("daemon-reload")
        return "Background download scheduling was removed. Existing queues were preserved."
    }

    fun trigger() {
        if (isInstalled()) runCatching { runSystemctl("start", "--no-block", UNIT_NAME + ".service") }
    }

    private fun detectLauncher(): String {
        val candidates = mutableListOf<Path>()
        System.getenv("APPIMAGE")?.takeIf { it.isNotBlank() }?.let { candidates.add(Path.of(it)) }
        System.getenv("APPDIR")?.takeIf { it.isNotBlank() }?.let {
            candidates.add(Path.of(it).resolve("AppRun"))
        }

        // jpackage places the launcher beside lib/runtime in both native packages
        // (/opt/futon) and portable application images.
        val javaHome = runCatching { Path.of(System.getProperty("java.home")) }.getOrNull()
        javaHome?.parent?.parent?.resolve("bin")?.resolve("futon")?.let { candidates.add(it) }
        candidates.add(Path.of("/opt/futon/bin/futon"))

        val fromPath = runCatching {
            val process = ProcessBuilder("sh", "-lc", "command -v futon").start()
            if (!process.waitFor(2, TimeUnit.SECONDS) || process.exitValue() != 0) null
            else process.inputStream.bufferedReader().use { it.readText().trim() }
                .takeIf { it.isNotBlank() }
                ?.let(Path::of)
        }.getOrNull()
        fromPath?.let { candidates.add(it) }

        val launcher = selectExecutableLauncher(candidates)
            ?: throw IllegalStateException(
                "Could not locate Futon's launcher. Reinstall the native package or run its bundled bin/futon launcher before enabling background downloads.",
            )
        return quoteSystemd(launcher.toAbsolutePath().normalize().toString())
    }

    private fun runSystemctl(vararg args: String) {
        runSystemctlOutput(*args)
    }

    private fun runSystemctlOutput(vararg args: String): String {
        val process = ProcessBuilder(listOf("systemctl", "--user") + args)
            .redirectErrorStream(true)
            .start()
        if (!process.waitFor(10, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw IOException("systemctl did not respond.")
        }
        val output = process.inputStream.bufferedReader().use { it.readText() }.take(4_096)
        if (process.exitValue() != 0) {
            throw IOException(output.ifBlank { "systemctl " + args.joinToString(" ") + " failed." })
        }
        return output
    }

    private fun enableLingeringForUser(userName: String): Boolean {
        if (userName.any { it.code == 0 || it.code == 10 || it.code == 13 }) return false
        val statusCommand = listOf("loginctl", "show-user", userName, "--property=Linger", "--value")
        fun isEnabled(): Boolean =
            runCatching { runExternalCommand(statusCommand) == "yes" }.getOrDefault(false)

        if (isEnabled()) return true
        for (command in buildLingerEnableCommands(userName)) {
            runCatching { runExternalCommand(command, timeoutSeconds = 45) }
            if (isEnabled()) return true
        }
        return false
    }

    private fun runExternalCommand(command: List<String>, timeoutSeconds: Long = 10): String {
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw IOException(command.first() + " did not respond.")
        }
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim().take(500)
        if (process.exitValue() != 0) {
            throw IOException(output.ifBlank { command.joinToString(" ") + " failed." })
        }
        return output
    }

    private fun runLoginctl(vararg args: String): String {
        val process = ProcessBuilder(listOf("loginctl") + args).redirectErrorStream(true).start()
        if (!process.waitFor(10, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw IOException("loginctl did not respond.")
        }
        val output = process.inputStream.bufferedReader().use { it.readText().trim() }.take(500)
        if (process.exitValue() != 0) {
            throw IOException(output.ifBlank { "loginctl " + args.joinToString(" ") + " failed." })
        }
        return output
    }

    private fun writeAtomic(destination: Path, contents: String) {
        val temporary = Files.createTempFile(userUnitDirectory, ".futon-unit-", ".tmp")
        try {
            Files.writeString(temporary, contents, Charsets.UTF_8)
            try {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun quoteSystemd(value: String): String {
        require('\n' !in value && '\r' !in value) { "Systemd values cannot contain line breaks." }
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("%", "%%") + "\""
    }
}
