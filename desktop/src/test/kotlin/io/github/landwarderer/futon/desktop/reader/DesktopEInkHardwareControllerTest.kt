package io.github.landwarderer.futon.desktop.reader

import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopEInkHardwareControllerTest {
    @Test
    fun reportsUnavailableWhenGenericBuildDoesNotExposeWaveformControl() {
        val directory = Files.createTempDirectory("futon-fbink-generic")
        val executable = directory.resolve("fbink")
        writeExecutable(
            executable,
            """#!/bin/sh
if [ "$1" = "--help" ]; then
  printf '%s\n' 'Usage: fbink --image file=PATH'
  exit 0
fi
exit 99
""",
        )

        assertFalse(DesktopEInkHardwareController.isAvailable(executable.toString()))
    }

    @Test
    fun sendsRenderedPngAndSelectedWaveformToDeviceBinary() {
        val directory = Files.createTempDirectory("futon-fbink-device")
        val executable = directory.resolve("fbink")
        val argumentsFile = directory.resolve("arguments.txt")
        writeExecutable(
            executable,
            """#!/bin/sh
if [ "$1" = "--help" ]; then
  printf '%s\n' 'Usage: fbink --image --waveform'
  exit 0
fi
printf '%s\n' "$@" > "$argumentsFile"
for argument in "$@"; do
  case "$argument" in
    file=*) test -s "${argument#file=}" || exit 22 ;;
  esac
done
exit 0
""",
        )

        val image = BufferedImage(8, 6, BufferedImage.TYPE_BYTE_GRAY)
        val expectedPng = directory.resolve("expected-page.png")
        ImageIO.write(image, "png", expectedPng)

        DesktopEInkHardwareController.refresh(
            image = image,
            waveform = "GC16",
            flash = true,
            executable = executable.toString(),
        )

        val arguments = Files.readAllLines(argumentsFile)
        assertTrue(arguments.contains("-g"))
        assertTrue(arguments.contains("-W"))
        assertTrue(arguments.contains("GC16"))
        assertTrue(arguments.contains("-f"))
        assertTrue(arguments.contains("-w"))
        val imageArgument = arguments.first { it.startsWith("file=") }
        assertFalse(Files.exists(Path.of(imageArgument.removePrefix("file="))))
    }

    private fun writeExecutable(path: Path, script: String) {
        Files.writeString(path, script)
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
