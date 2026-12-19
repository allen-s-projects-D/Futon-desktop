package io.github.landwarderer.kon.desktop.platform

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KonDataMigrationTest {
    @Test
    fun movesLegacyDirectoryWhenKonHasNoExistingData() {
        val root = Files.createTempDirectory("kon-data-migration")
        val legacy = root.resolve("futon")
        val destination = root.resolve("kon")
        Files.createDirectories(legacy.resolve("downloads"))
        Files.writeString(legacy.resolve("library.json"), """{"items":[]}""")
        Files.writeString(legacy.resolve("downloads/queue.json"), """{"tasks":[]}""")

        val report = KonDataMigration.migrateDirectory(legacy, destination)

        assertTrue(report.orEmpty().startsWith("Moved existing Futon data"))
        assertEquals("""{"items":[]}""", Files.readString(destination.resolve("library.json")))
        assertEquals("""{"tasks":[]}""", Files.readString(destination.resolve("downloads/queue.json")))
        assertFalse(Files.exists(legacy))
    }

    @Test
    fun mergesMissingFilesWithoutOverwritingKonDataOrDeletingLegacyData() {
        val root = Files.createTempDirectory("kon-data-merge")
        val legacy = root.resolve("futon")
        val destination = root.resolve("kon")
        Files.createDirectories(legacy.resolve("downloads"))
        Files.createDirectories(destination.resolve("downloads"))
        Files.writeString(legacy.resolve("library.json"), "old-library")
        Files.writeString(legacy.resolve("downloads/queue.json"), "legacy-queue")
        Files.writeString(destination.resolve("downloads/queue.json"), "kon-queue")

        val report = KonDataMigration.migrateDirectory(legacy, destination)

        assertTrue(report.orEmpty().contains("original directory was retained"))
        assertEquals("old-library", Files.readString(destination.resolve("library.json")))
        assertEquals("kon-queue", Files.readString(destination.resolve("downloads/queue.json")))
        assertTrue(Files.exists(legacy.resolve("library.json")))
    }

    @Test
    fun doesNotFollowLegacySymbolicLinks() {
        val root = Files.createTempDirectory("kon-data-symlink")
        val legacy = root.resolve("futon")
        val destination = root.resolve("kon")
        val outside = root.resolve("outside-secret.txt")
        Files.createDirectories(legacy)
        Files.writeString(legacy.resolve("library.json"), "legacy-library")
        Files.writeString(outside, "do-not-copy")
        runCatching { Files.createSymbolicLink(legacy.resolve("linked.txt"), outside) }
            .getOrElse { return }

        val report = KonDataMigration.migrateDirectory(legacy, destination)

        assertTrue(report.orEmpty().contains("Symbolic links were skipped"))
        assertEquals("legacy-library", Files.readString(destination.resolve("library.json")))
        assertFalse(Files.exists(destination.resolve("linked.txt")))
        assertTrue(Files.exists(legacy.resolve("linked.txt")))
        assertTrue(Files.exists(legacy.resolve("library.json")))
        assertEquals("do-not-copy", Files.readString(outside))
    }

    @Test
    fun ignoresMissingLegacyDirectories() {
        val root = Files.createTempDirectory("kon-data-empty")
        assertEquals(null, KonDataMigration.migrateDirectory(root.resolve("futon"), root.resolve("kon")))
    }
}
