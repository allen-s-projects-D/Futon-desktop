package io.github.landwarderer.futon.desktop.extensions

import io.github.landwarderer.kon.desktop.extensions.DesktopExtensionManager
import io.github.landwarderer.kon.desktop.extensions.KonDesktopExtension
import io.github.landwarderer.kon.desktop.extensions.KonDesktopFilter
import io.github.landwarderer.kon.desktop.extensions.KonDesktopManga
import io.github.landwarderer.kon.desktop.extensions.KonMihonCatalogueSource
import io.github.landwarderer.kon.desktop.extensions.KonMihonChapter
import io.github.landwarderer.kon.desktop.extensions.KonMihonExtension
import io.github.landwarderer.kon.desktop.extensions.KonMihonManga
import io.github.landwarderer.kon.desktop.extensions.KonMihonPage

import java.nio.file.Files
import java.util.jar.Attributes
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.jar.Manifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopExtensionManagerTest {
    @Test
    fun extensionIdsAreRestrictedToSafeFileNames() {
        assertEquals(true, DesktopExtensionManager.isSafeId("reader.example_1"))
        assertFalse(DesktopExtensionManager.isSafeId("../outside"))
        assertFalse(DesktopExtensionManager.isSafeId("Uppercase"))
    }

    @Test
    fun unsignedExtensionIsRejectedBeforeItCanBeInstalled() {
        val directory = Files.createTempDirectory("kon-extension-test")
        val jar = directory.resolve("unsigned.jar")
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            mainAttributes.putValue(DesktopExtensionManager.ATTR_KON_ID, "example.extension")
            mainAttributes.putValue(DesktopExtensionManager.ATTR_KON_NAME, "Example extension")
            mainAttributes.putValue(DesktopExtensionManager.ATTR_KON_VERSION, "1.0.0")
            mainAttributes.putValue(DesktopExtensionManager.ATTR_KON_API, "1")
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

    @Test
    fun konExtensionAliasRetainsTheFutonV1JvmInterface() {
        assertEquals(FutonDesktopExtension::class.java, KonDesktopExtension::class.java)
    }

    @Test
    fun existingFutonV1ManifestAttributesAreAccepted() {
        val directory = Files.createTempDirectory("kon-legacy-extension-test")
        val jar = directory.resolve("legacy-futon-extension.jar")
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            mainAttributes.putValue("Futon-Extension-Id", "legacy.reader")
            mainAttributes.putValue("Futon-Extension-Name", "Legacy reader")
            mainAttributes.putValue("Futon-Extension-Version", "1.0.0")
            mainAttributes.putValue("Futon-Extension-API", "1")
        }
        JarOutputStream(Files.newOutputStream(jar), manifest).use { output ->
            output.putNextEntry(JarEntry("legacy/Extension.class"))
            output.write(byteArrayOf(1, 2, 3))
            output.closeEntry()
        }

        val manager = DesktopExtensionManager(directory.resolve("data"))
        val failure = assertFailsWith<IllegalArgumentException> { manager.inspect(jar) }
        assertTrue(failure.message.orEmpty().contains("Extension JAR must be signed."))
        manager.close()
    }

    @Test
    fun mihonCatalogueAdapterMapsPopularSearchChaptersAndPages() = kotlinx.coroutines.runBlocking {
        val extension = object : KonMihonExtension {
            override val id = "test.mihon"
            override val name = "Mihon Test"
            override val version = "1.0"
            override fun createMihonSources(): List<KonMihonCatalogueSource> = listOf(
                object : KonMihonCatalogueSource {
                    override val id = "test.source"
                    override val name = "Test Source"
                    override val lang = "en"
                    override val baseUrl = "https://example.org"
                    override val supportsLatest = true
                    override suspend fun getMangaDetails(manga: KonMihonManga) =
                        manga.copy(description = "Full details from source", author = "A. Author")

                    override suspend fun getPopularManga(page: Int) = listOf(
                        KonMihonManga("1", "Popular", "https://example.org/1"),
                    )
                    override suspend fun getLatestUpdates(page: Int) = listOf(
                        KonMihonManga("2", "Latest", "https://example.org/2"),
                    )
                    override suspend fun getSearchManga(
                        query: String,
                        page: Int,
                        filters: List<KonDesktopFilter>,
                    ) = listOf(KonMihonManga("3", query, "https://example.org/3"))
                    override suspend fun getChapterList(manga: KonMihonManga) = listOf(
                        KonMihonChapter("c1", "Chapter 1", "https://example.org/1/ch1", 1f),
                    )
                    override suspend fun getPageList(chapter: KonMihonChapter) = listOf(
                        KonMihonPage(0, imageUrl = "https://example.org/page.jpg"),
                    )
                },
            )
        }
        val source = extension.createSources().single()
        assertEquals("en", source.language)
        assertEquals("https://example.org", source.baseUrl)
        val detailed = source.details(KonDesktopManga("3", "Glass", "https://example.org/3"))
        assertEquals("Full details from source", detailed.description)
        assertEquals("A. Author", detailed.author)
        assertEquals("Popular", source.popular(1).single().title)
        assertEquals("Latest", source.latestUpdates(1).single().title)
        assertEquals("query", source.search("query").single().title)
        val manga = source.search("query").single()
        assertEquals(1f, source.chapters(manga).single().number)
        assertEquals("https://example.org/page.jpg", source.pages(source.chapters(manga).single()).single().imageUrl)
    }

}
