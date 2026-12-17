package io.github.landwarderer.futon.desktop.novel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class DesktopNovelServiceTest {
    @Test
    fun includesAllBuiltInAndroidNovelSources() {
        val ids = DesktopNovelCatalog.sources.map { it.id }
        assertEquals(13, ids.size)
        assertEquals(13, ids.distinct().size)
        assertTrue(ids.containsAll(listOf("freewebnovel", "lnori", "royalroad", "scribblehub", "ranobes", "wuxiaworld", "lncrawler", "novelroll", "lightnovelworld", "novelnuku", "lunovel", "scrollerspub", "katnovels")))
    }

    @Test
    fun sourceSearchUrlsEncodeQueryAndPage() {
        val royalRoad = DesktopNovelCatalog.sources.first { it.id == "royalroad" }
        assertEquals("https://www.royalroad.com/fictions/search?title=The+Beginning&page=2", royalRoad.searchUrl("The Beginning", 2))
        val freeWebNovel = DesktopNovelCatalog.sources.first { it.id == "freewebnovel" }
        assertTrue(freeWebNovel.searchUrl("dark", 3).endsWith("keyword=dark&page=3"))
    }

    @Test
    fun sourceUrlResolverRejectsExternalHosts() {
        val source = DesktopNovelCatalog.sources.first { it.id == "royalroad" }
        assertFailsWith<IllegalArgumentException> { source.resolve("https://not-royalroad.example/malware") }
    }
}
