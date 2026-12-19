package io.github.landwarderer.futon.desktop.extensions

import io.github.landwarderer.kon.desktop.extensions.DesktopExtensionRepositoryManager

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DesktopExtensionRepositoryManagerTest {
    @Test
    fun repositoryUrlsMustUseHttpsAndCannotContainCredentialsOrQueries() {
        assertEquals(
            "https://extensions.example.org/catalog.json",
            DesktopExtensionRepositoryManager.normalizeRepositoryUrl("https://extensions.example.org/catalog.json"),
        )
        assertFailsWith<IllegalArgumentException> {
            DesktopExtensionRepositoryManager.normalizeRepositoryUrl("http://extensions.example.org/catalog.json")
        }
        assertFailsWith<IllegalArgumentException> {
            DesktopExtensionRepositoryManager.normalizeRepositoryUrl("https://user:pass@extensions.example.org/catalog.json")
        }
        assertFailsWith<IllegalArgumentException> {
            DesktopExtensionRepositoryManager.normalizeRepositoryUrl("https://extensions.example.org/catalog.json?token=secret")
        }
    }

    @Test
    fun repositoriesPersistAndCanBeRemoved() {
        val directory = Files.createTempDirectory("futon-extension-repositories")
        val manager = DesktopExtensionRepositoryManager(directory)
        manager.addRepository("https://extensions.example.org/catalog.json")
        manager.addRepository("https://another.example.org/index.json")

        val restored = DesktopExtensionRepositoryManager(directory)
        assertEquals(2, restored.state.value.repositories.size)
        assertTrue(restored.state.value.repositories.any { it.url == "https://extensions.example.org/catalog.json" })

        restored.removeRepository("https://extensions.example.org/catalog.json")
        assertEquals(1, restored.state.value.repositories.size)
        assertEquals("https://another.example.org/index.json", restored.state.value.repositories.single().url)
    }

    @Test
    fun duplicateRepositoriesAreRejected() {
        val manager = DesktopExtensionRepositoryManager(Files.createTempDirectory("futon-extension-repositories-duplicate"))
        manager.addRepository("https://extensions.example.org/catalog.json")
        assertFailsWith<IllegalArgumentException> {
            manager.addRepository("https://extensions.example.org/catalog.json")
        }
    }
}
