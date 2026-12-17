package io.github.landwarderer.futon.desktop.extensions

import java.nio.file.Files
import java.util.jar.Attributes
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.jar.Manifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class DesktopExtensionManagerTest {
    @Test
    fun extensionIdsAreRestrictedToSafeFileNames() {
        assertEquals(true, DesktopExtensionManager.isSafeId("reader.example_1"))
        assertFalse(DesktopExtensionManager.isSafeId("../outside"))
        assertFalse(DesktopExtensionManager.isSafeId("Uppercase"))
    }

    @Test
    fun unsignedExtensionIsRejectedBeforeItCanBeInstalled() {
        val directory = Files.createTempDirectory("futon-extension-test")
        val jar = directory.resolve("unsigned.jar")
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            mainAttributes.putValue(DesktopExtensionManager.ATTR_ID, "example.extension")
            mainAttributes.putValue(DesktopExtensionManager.ATTR_NAME, "Example extension")
            mainAttributes.putValue(DesktopExtensionManager.ATTR_VERSION, "1.0.0")
            mainAttributes.putValue(DesktopExtensionManager.ATTR_API, "1")
        }
        JarOutputStream(Files.newOutputStream(jar), manifest).use { output ->
            output.putNextEntry(JarEntry("example/Extension.class"))
            output.write(byteArrayOf(1, 2, 3))
            output.closeEntry()
        }
        val manager = DesktopExtensionManager(directory.resolve("data"))
        assertFailsWith<IllegalArgumentException> { manager.inspect(jar) }
        manager.close()
    }
}
