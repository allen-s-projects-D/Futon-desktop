package io.github.landwarderer.futon.desktop.download

import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopDownloadConstraintsTest {
    @Test
    fun overnightOffPeakWindowIncludesLateNightAndEarlyMorning() {
        assertTrue(DesktopDownloadConstraints.isWithinWindow(LocalTime.of(23, 30), "22:00", "07:00"))
        assertTrue(DesktopDownloadConstraints.isWithinWindow(LocalTime.of(6, 59), "22:00", "07:00"))
        assertFalse(DesktopDownloadConstraints.isWithinWindow(LocalTime.NOON, "22:00", "07:00"))
    }

    @Test
    fun daytimeOffPeakWindowIncludesStartAndExcludesEnd() {
        assertTrue(DesktopDownloadConstraints.isWithinWindow(LocalTime.of(22, 0), "22:00", "23:30"))
        assertFalse(DesktopDownloadConstraints.isWithinWindow(LocalTime.of(23, 30), "22:00", "23:30"))
    }

    @Test
    fun equalStartAndEndMeansAllDay() {
        assertTrue(DesktopDownloadConstraints.isWithinWindow(LocalTime.NOON, "00:00", "00:00"))
    }

    @Test
    fun meteredStateConsidersEveryActiveNetworkConnection() {
        assertEquals(true, parseMeteredNetworkStatus("GENERAL.METERED:no\nGENERAL.METERED:yes"))
        assertEquals(true, parseMeteredNetworkStatus("GENERAL.METERED:yes\nGENERAL.METERED:no"))
        assertEquals(false, parseMeteredNetworkStatus("GENERAL.METERED:no\nGENERAL.METERED:false"))
        assertEquals(null, parseMeteredNetworkStatus("GENERAL.METERED:unknown"))
        assertEquals(null, parseMeteredNetworkStatus(""))
    }

    @Test
    fun concurrencyLimitEnablesOnlyConfiguredWorkerSlots() {
        assertTrue(isDownloadWorkerSlotEnabled(0, 1))
        assertFalse(isDownloadWorkerSlotEnabled(1, 1))
        assertTrue(isDownloadWorkerSlotEnabled(1, 2))
        assertTrue(isDownloadWorkerSlotEnabled(3, 4))
        assertFalse(isDownloadWorkerSlotEnabled(4, 4))
        assertFalse(isDownloadWorkerSlotEnabled(3, 2))
        assertTrue(isDownloadWorkerSlotEnabled(0, 0))
        assertTrue(isDownloadWorkerSlotEnabled(0, 99))
    }

    @Test
    fun policyRejectsUnsafeValues() {
        val error = runCatching {
            DesktopDownloadPolicy(maxConcurrentPerQueue = 20).validated()
        }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }
    @Test
    fun backgroundServiceRejectsHostInstallFromFlatpak() {
        val error = kotlin.test.assertFailsWith<IllegalArgumentException> {
            requireHostSystemdIntegrationAllowed("io.github.landwarderer.futon")
        }
        assertTrue(error.message.orEmpty().contains("Flatpak"))
        assertTrue(error.message.orEmpty().contains("portable"))
    }

    @Test
    fun backgroundServiceAllowsHostInstallOutsideFlatpak() {
        requireHostSystemdIntegrationAllowed(null)
        requireHostSystemdIntegrationAllowed("")
    }

    @Test
    fun backgroundServiceEnablesLingerForCurrentUserAndFallsBackToPolkit() {
        assertEquals(
            listOf(
                listOf("loginctl", "enable-linger", "reader"),
                listOf("pkexec", "loginctl", "enable-linger", "reader"),
            ),
            buildLingerEnableCommands("reader"),
        )
    }

    @Test
    fun backgroundServiceRejectsUnsafeLingerUserNames() {
        val error = runCatching { buildLingerEnableCommands("reader\nloginctl disable-linger") }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun backgroundServiceSelectsTheFirstAvailableLauncherCandidate() {
        val directory = Files.createTempDirectory("futon-launcher-resolution")
        val packaged = directory.resolve("opt/futon/bin/futon")
        val portable = directory.resolve("portable/bin/futon")
        Files.createDirectories(packaged.parent)
        Files.createDirectories(portable.parent)
        Files.writeString(packaged, "#!/bin/sh\\n")
        Files.writeString(portable, "#!/bin/sh\\n")
        packaged.toFile().setExecutable(true)
        portable.toFile().setExecutable(true)

        assertEquals(packaged, selectExecutableLauncher(listOf(packaged, portable)))
        assertEquals(portable, selectExecutableLauncher(listOf(directory.resolve("missing"), portable)))
        assertEquals(null, selectExecutableLauncher(listOf(directory.resolve("missing"))))
    }

}
