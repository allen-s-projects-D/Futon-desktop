package io.github.landwarderer.kon.desktop.platform

import java.io.IOException
import java.nio.file.CopyOption
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.COPY_ATTRIBUTES
import java.nio.file.attribute.PosixFilePermission

/**
 * Moves or merges the old Futon Desktop data directory into Kon's XDG data directory.
 *
 * Existing Kon files are never overwritten. When both directories exist, the legacy directory
 * is deliberately retained as a recovery copy; only files missing from the Kon directory are
 * copied. Symbolic links in the legacy tree are ignored so migration cannot copy data from
 * outside the user's application-data directory.
 */
object KonDataMigration {
    private const val LEGACY_FLATPAK_APP_ID = "io.github.landwarderer.futon"

    fun currentDataDirectory(): Path {
        val xdgDataHome = System.getenv("XDG_DATA_HOME")
            ?.takeIf(String::isNotBlank)
            ?.let(Path::of)
            ?: Path.of(System.getProperty("user.home"), ".local", "share")
        return xdgDataHome.toAbsolutePath().normalize().resolve("kon")
    }

    /**
     * Migrate the host XDG directory and, when accessible, the previous Flatpak app's private
     * data directory. Call before constructing any persistent store.
     */
    @Throws(IOException::class)
    fun migrateCurrentUserData(): List<String> {
        val destination = currentDataDirectory()
        val home = Path.of(System.getProperty("user.home")).toAbsolutePath().normalize()
        val xdgDataHome = destination.parent
        val legacyDirectories = linkedSetOf(
            xdgDataHome.resolve("futon"),
            home.resolve(".var/app").resolve(LEGACY_FLATPAK_APP_ID).resolve("data/futon"),
        ).filterNot { it == destination }
        val reports = mutableListOf<String>()
        for (legacy in legacyDirectories) {
            migrateDirectory(legacy, destination)?.let(reports::add)
        }
        return reports
    }

    internal fun migrateDirectory(legacy: Path, destination: Path): String? {
        val source = legacy.toAbsolutePath().normalize()
        val target = destination.toAbsolutePath().normalize()
        if (source == target || !Files.isDirectory(source) || Files.isSymbolicLink(source)) return null
        if (Files.exists(target) && !Files.isDirectory(target)) {
            throw IOException("Kon data path exists but is not a directory: $target")
        }
        Files.createDirectories(target.parent)

        if (!Files.exists(target)) {
            try {
                Files.move(source, target, ATOMIC_MOVE)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(source, target)
            }
            restrictDirectoryPermissions(target)
            return "Moved existing Futon data into $target."
        }

        var copied = 0
        Files.walk(source).use { paths ->
            val iterator = paths.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry == source || Files.isSymbolicLink(entry)) continue
                val relative = source.relativize(entry)
                val output = target.resolve(relative).normalize()
                require(output.startsWith(target)) { "Legacy data contains an unsafe path." }
                if (Files.exists(output)) continue
                when {
                    Files.isDirectory(entry) -> Files.createDirectories(output)
                    Files.isRegularFile(entry) -> {
                        Files.createDirectories(output.parent)
                        copyPreservingAttributes(entry, output)
                        copied += 1
                    }
                }
            }
        }
        restrictDirectoryPermissions(target)
        return "Copied $copied missing file(s) from legacy Futon data. The original directory was retained because Kon data already existed."
    }

    private fun copyPreservingAttributes(source: Path, destination: Path) {
        try {
            Files.copy(source, destination, COPY_ATTRIBUTES)
        } catch (_: UnsupportedOperationException) {
            Files.copy(source, destination)
        } catch (_: java.nio.file.FileSystemException) {
            Files.copy(source, destination)
        }
        runCatching {
            Files.setPosixFilePermissions(
                destination,
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
            )
        }
    }

    private fun restrictDirectoryPermissions(path: Path) {
        runCatching {
            Files.setPosixFilePermissions(
                path,
                setOf(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE,
                ),
            )
        }
    }
}
