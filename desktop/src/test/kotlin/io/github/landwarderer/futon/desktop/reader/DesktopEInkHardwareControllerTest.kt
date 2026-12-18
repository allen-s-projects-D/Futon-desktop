package io.github.landwarderer.futon.desktop.reader

import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopEInkHardwareControllerTest {
    @Test
    fun reportsUnavailableWhenGenericBuildDoesNotExposeWaveformControl() {
        val directory = Files.createTempDirectory("futon-fbink-generic")
        val executable = directory.resolve("fbink")
        val dollar = '$'
        writeExecutable(
            executable,
            """
            #!/bin/sh
            if [ "${dollar}1" = "--help" ]; then
              printf '%s\n' 'Usage: fbink --image file=PATH'
              printf '%s\\n' 'Clear mode honors -W, --waveform when supported.'
              exit 0
            fi
            exit 99
            """.trimIndent(),
        )

        assertFalse(DesktopEInkHardwareController.isAvailable(executable.toString()))
    }

    @Test
    fun sendsRenderedPngAndSelectedWaveformToDeviceBinary() {
        val directory = Files.createTempDirectory("futon-fbink-device")
        val executable = directory.resolve("fbink")
        val argumentsFile = directory.resolve("arguments.txt")
        val dollar = '$'
        writeExecutable(
            executable,
            """
            #!/bin/sh
            if [ "${dollar}1" = "--help" ]; then
              printf '%s\n' 'Usage: fbink --image -W, --waveform MODE'
              exit 0
            fi
            printf '%s\n' "${dollar}@" > "$argumentsFile"
            for argument in "${dollar}@"; do
              case "${dollar}argument" in
                file=*)
                  image_argument="${dollar}{argument#file=}"
                  image_path="${dollar}{image_argument%%,*}"
                  test -s "${dollar}image_path" || exit 22
                  ;;
              esac
            done
            exit 0
            """.trimIndent(),
        )

        val image = BufferedImage(8, 6, BufferedImage.TYPE_BYTE_GRAY)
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
        assertTrue(imageArgument.endsWith(",w=-2,h=-2"))
        val imagePath = imageArgument.removePrefix("file=").substringBefore(',')
        assertFalse(Files.exists(Path.of(imagePath)))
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
