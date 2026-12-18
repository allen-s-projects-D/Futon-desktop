package io.github.landwarderer.futon.desktop.novel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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
    fun desktopSourceRegistryMatchesAndroidNovelParserSourceIdsAndDomains() {
        val androidSourceBaseUrls = linkedMapOf(
            "freewebnovel" to "https://freewebnovel.com",
            "lnori" to "https://lnori.com",
            "royalroad" to "https://www.royalroad.com",
            "scribblehub" to "https://www.scribblehub.com",
            "ranobes" to "https://ranobes.net",
            "wuxiaworld" to "https://www.wuxiaworld.com",
            "lncrawler" to "https://lncrawler.monster",
            "novelroll" to "https://novelroll.com",
            "lightnovelworld" to "https://lightnovelworld.net",
            "novelnuku" to "https://novelnuku.com",
            "lunovel" to "https://lunovel.me",
            "scrollerspub" to "https://www.scrollerspub.com",
            "katnovels" to "https://www.katnovels.com",
        )
        val desktopSources = DesktopNovelCatalog.sources.associateBy { it.id }
        assertEquals(androidSourceBaseUrls.keys, desktopSources.keys)
        androidSourceBaseUrls.forEach { (id, baseUrl) ->
            val desktopSource = checkNotNull(desktopSources[id])
            assertEquals(baseUrl, desktopSource.baseUrl, "$id base URL must match the Android source registry")
            assertTrue(desktopSource.resultSelector.isNotBlank(), "$id must have a catalogue selector")
            assertTrue(desktopSource.titleSelector.isNotBlank(), "$id must have a title selector")
            assertTrue(desktopSource.chapterSelector.isNotBlank(), "$id must have a chapter selector")
            assertTrue(desktopSource.readerSelector.isNotBlank(), "$id must have a reader selector")
            assertTrue(
                desktopSource.resolve(desktopSource.searchUrl("The Glass Archive", 3)).startsWith(baseUrl),
                "$id paged search URL must stay on its Android source host",
            )
            assertTrue(
                desktopSource.resolve(desktopSource.catalogUrl(2)).startsWith(baseUrl),
                "$id catalogue URL must stay on its Android source host",
            )
        }
    }

    @Test
    fun lnoriCataloguePaginationUsesDistinctHundredItemWindows() = kotlinx.coroutines.runBlocking {
        val html = buildString {
            repeat(205) { index ->
                val item = index + 1
                append(
                    """<article class="card" data-t="Novel $item" data-a="Author" data-d="2024" data-v="1" data-rel="${300 - item}" data-tags="Fantasy"><a href="/series/$item"><img src="/covers/$item.jpg"></a></article>""",
                )
            }
        }
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                assertEquals("/library", chain.request().url.encodedPath)
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val service = DesktopNovelService(client)
        val firstPage = service.search("lnori", "", 1)
        val secondPage = service.search("lnori", "", 2)
        assertEquals(100, firstPage.size)
        assertEquals(100, secondPage.size)
        assertTrue(firstPage.map { it.id }.toSet().intersect(secondPage.map { it.id }.toSet()).isEmpty())
        assertEquals(100, firstPage.size)
    }

    @Test
    fun sourceSearchUrlsEncodeQueryAndPage() {
        val royalRoad = DesktopNovelCatalog.sources.first { it.id == "royalroad" }
        assertEquals("https://www.royalroad.com/fictions/search?title=The+Beginning&page=2", royalRoad.searchUrl("The Beginning", 2))
        val freeWebNovel = DesktopNovelCatalog.sources.first { it.id == "freewebnovel" }
        assertTrue(freeWebNovel.searchUrl("dark", 3).endsWith("keyword=dark&page=3"))
    }


    @Test
    fun parsesDomCatalogFixturesForSevenAndroidSourceAdapters() {
        val fixtures = mapOf(
            "freewebnovel" to """
                <div class="li-row"><div class="tit"><a href="/novel/glass" title="The Glass Archive">The Glass Archive</a></div>
                <div class="pic"><img src="/covers/glass.jpg"></div><div class="desc">A mystery.</div></div>
            """,
            "royalroad" to """
                <div class="fiction-list-item"><h2 class="fiction-title"><a href="/fiction/1/glass">The Glass Archive</a></h2>
                <img src="/covers/glass.jpg"><div class="fiction-description">A mystery.</div><span class="author">A. Author</span></div>
            """,
            "scribblehub" to """
                <div class="search_main_box"><div class="search_title"><a href="/series/1/glass">The Glass Archive</a></div>
                <div class="search_img"><img src="/covers/glass.jpg"></div><div class="search_body">A mystery.</div>
                <span title="Author"><a>A. Author</a></span></div>
            """,
            "ranobes" to """
                <div class="rank-story"><h3 class="title"><a href="/novels/1-glass.html">The Glass Archive</a></h3>
                <img src="/covers/glass.jpg"><div class="description">A mystery.</div>
                <a href="/authors/author">A. Author</a></div>
            """,
            "novelroll" to """
                <section class="flex relative flex-col"><a data-card-link-type="title" href="/novel/glass">The Glass Archive</a>
                <img src="/posters/glass.jpg"><div class="prose">A mystery.</div><span class="author">A. Author</span></section>
            """,
            "lightnovelworld" to """
                <article class="maindet"><h2 itemprop="headline"><a href="/novel/glass">The Glass Archive</a></h2>
                <div class="mdthumb"><img src="/covers/glass.jpg"></div><div class="contexcerpt">A mystery.</div></article>
            """,
            "novelnuku" to """
                <article class="maindet"><h2 itemprop="headline"><a href="/novel/glass">The Glass Archive</a></h2>
                <div class="mdthumb"><img src="/covers/glass.jpg"></div><div class="contexcerpt">A mystery.</div></article>
            """,
        )
        val service = DesktopNovelService(okhttp3.OkHttpClient())
        fixtures.forEach { (id, html) ->
            val source = DesktopNovelCatalog.sources.first { it.id == id }
            val parsed = service.parseSearchDocument(source, html)
            assertEquals(1, parsed.size, "$id should parse exactly one catalogue card")
            assertEquals("The Glass Archive", parsed.single().title, "$id title selector")
            assertTrue(parsed.single().url.startsWith(source.baseUrl), "$id result URL must stay on source host")
            assertTrue(parsed.single().coverUrl?.contains("glass.jpg") == true, "$id cover selector")
        }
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
    fun searchesLNCrawlerApiAndPreservesSuggestedTranslation() = kotlinx.coroutines.runBlocking {
        val source = DesktopNovelCatalog.sources.first { it.id == "lncrawler" }
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                assertEquals("GET", chain.request().method)
                assertTrue(chain.request().url.toString().contains("page=2"))
                val body = """{"results":[{"slug":"glass-archive","suggested_source":{"title":"The Glass Archive","source_slug":"novelhulkcom","source_name":"Novel Hulk","cover_url":"https://api.lncrawler.monster/covers/glass.jpg","authors":["A. Author"]}}]}"""
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val result = DesktopNovelService(client).search("lncrawler", "glass", 2)
        assertEquals(1, result.size)
        assertEquals("The Glass Archive", result.single().title)
        assertEquals("novelhulkcom", result.single().apiSourceSlug)
        assertEquals("Novel Hulk", result.single().apiSourceName)
        assertEquals("A. Author", result.single().author)
    }

    @Test
    fun searchesKatNovelsThroughItsWordPressAjaxEndpoint() = kotlinx.coroutines.runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                assertEquals("POST", chain.request().method)
                assertTrue(chain.request().url.encodedPath.endsWith("/wp-admin/admin-ajax.php"))
                val body = """{"success":true,"data":[{"title":"The Glass Archive","url":"/novel/42/glass-archive/"}]}"""
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val result = DesktopNovelService(client).search("katnovels", "glass", 1)
        assertEquals(1, result.size)
        assertEquals("The Glass Archive", result.single().title)
        assertTrue(result.single().url.endsWith("/novel/42/glass-archive/"))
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
