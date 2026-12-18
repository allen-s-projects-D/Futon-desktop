package io.github.landwarderer.futon.desktop.novel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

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
    fun parsesLnoriLibraryCardsAndMetadata() {
        val service = DesktopNovelService(okhttp3.OkHttpClient())
        val source = DesktopNovelCatalog.sources.first { it.id == "lnori" }
        val html = """
            <article class="card" data-t="The Glass Archive" data-a="A. Author"
                data-d="2024" data-v="7" data-rel="93" data-tags="Fantasy, Mystery">
                <a href="/series/glass-archive"><img src="/covers/glass.jpg"></a>
                <div class="popup-description">An archive of impossible records.</div>
            </article>
        """.trimIndent()

        val novels = service.parseLnoriCatalogHtml(source, html)
        assertEquals(1, novels.size)
        assertEquals("The Glass Archive", novels.single().title)
        assertEquals("A. Author", novels.single().author)
        assertEquals(listOf("fantasy", "mystery"), novels.single().tags)
        assertEquals(2024, novels.single().publishedYear)
        assertEquals(7, novels.single().volumeCount)
        assertEquals(93, novels.single().sourceRelevance)
        assertTrue(novels.single().url.endsWith("/series/glass-archive"))
    }

    @Test
    fun parsesLnoriJsonLdVolumesAndFallbackVolumeCards() {
        val service = DesktopNovelService(okhttp3.OkHttpClient())
        val source = DesktopNovelCatalog.sources.first { it.id == "lnori" }
        val jsonLd = """
            <script type="application/ld+json">
            {"@context":"https://schema.org","hasPart":[
              {"@type":"Book","name":"Volume One","url":"${source.baseUrl}/book/one","position":"1"},
              {"@type":"Book","name":"Volume Two","url":"${source.baseUrl}/book/two","position":"2"}
            ]}
            </script>
        """.trimIndent()
        val chapters = service.parseLnoriChapterHtml(source, "${source.baseUrl}/series/archive", jsonLd)
        assertEquals(listOf("Volume One", "Volume Two"), chapters.map { it.title })

        val fallback = """
            <section class="vol-grid">
              <article class="card"><a href="/book/one"><h3 class="card-title">Volume One</h3></a></article>
              <article class="card"><a href="/book/two"><h3 class="card-title">Volume Two</h3></a></article>
            </section>
        """.trimIndent()
        assertEquals(
            listOf("Volume One", "Volume Two"),
            service.parseLnoriChapterHtml(source, "${source.baseUrl}/series/archive", fallback).map { it.title },
        )
    }

    @Test
    fun parsesLuNovelSearchAndDetailsPayloads() {
        val service = DesktopNovelService(okhttp3.OkHttpClient())
        val source = DesktopNovelCatalog.sources.first { it.id == "lunovel" }
        val novel = service.parseLuNovelItem(
            source,
            kotlinx.serialization.json.Json.parseToJsonElement(
                """{"id":42,"slug":"glass-archive","title":"The Glass Archive","authorName":"A. Author","coverUrl":"https://img.lunovel.me/covers/42.jpg","chapterCount":120}""",
            ).jsonObject,
        )
        assertEquals("The Glass Archive", novel?.title)
        assertEquals("A. Author", novel?.author)
        assertEquals("https://img.lunovel.me/covers/42.jpg", novel?.coverUrl)
    }

    @Test
    fun parsesScrollerPubSearchApiPayload() {
        val service = DesktopNovelService(okhttp3.OkHttpClient())
        val source = DesktopNovelCatalog.sources.first { it.id == "scrollerspub" }
        val novels = service.parseScrollerSearch(
            source,
            """{"items":[{"id":12,"slug":"glass-archive","title":"The Glass Archive","synopsis":"A mystery.","cover_file":"glass.jpg","authors":["A. Author"]}]}""",
        )
        assertEquals(1, novels.size)
        assertEquals("The Glass Archive", novels.single().title)
        assertEquals("A. Author", novels.single().author)
    }

    @Test
    fun parsesRanobesEmbeddedChapterJson() {
        val service = DesktopNovelService(okhttp3.OkHttpClient())
        val document = org.jsoup.Jsoup.parse(
            """<script id="chapters-data" type="application/json">{"pages_count":3,"book_id":77,"chapters":[{"id":1,"title":"Chapter 1","link":"/novel/77/chapter/1"}]}</script>""",
        )
        val parsed = service.parseRanobesEmbeddedChapterData(document)
        assertEquals("3", parsed?.get("pages_count")?.jsonPrimitive?.contentOrNull)
        assertEquals("77", parsed?.get("book_id")?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun sourceUrlResolverRejectsExternalHosts() {
        val source = DesktopNovelCatalog.sources.first { it.id == "royalroad" }
        assertFailsWith<IllegalArgumentException> { source.resolve("https://not-royalroad.example/malware") }
    }
}
