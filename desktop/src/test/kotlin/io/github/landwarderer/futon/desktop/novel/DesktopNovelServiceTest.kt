package io.github.landwarderer.futon.desktop.novel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import io.github.landwarderer.futon.desktop.security.InMemoryDesktopSecretStore
import io.github.landwarderer.futon.desktop.source.DesktopSourceSessionManager
import okhttp3.Cookie
import java.io.IOException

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
    fun novelRequestsUseSavedHeadersAndImportedBrowserCookies() = kotlinx.coroutines.runBlocking {
        val sessions = DesktopSourceSessionManager(InMemoryDesktopSecretStore())
        sessions.save("FreeWebNovel", "X-Reader-Token: reader-token", "manual_session=manual")
        sessions.importBrowserCookies(
            "FreeWebNovel",
            listOf(
                Cookie.Builder()
                    .name("browser_session")
                    .value("browser-value")
                    .hostOnlyDomain("freewebnovel.com")
                    .path("/")
                    .build(),
            ),
        )
        var captured: Request? = null
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                captured = chain.request()
                val html = """
                    <div class="li-row">
                      <h3 class="tit"><a href="/novel/glass">The Glass Archive</a></h3>
                      <div class="pic"><img src="/covers/glass.jpg"></div>
                    </div>
                """.trimIndent()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()

        val results = DesktopNovelService(client, sessions).search("freewebnovel", "glass")

        assertEquals("The Glass Archive", results.single().title)
        assertEquals("reader-token", captured?.header("X-Reader-Token"))
        assertTrue(captured?.header("Cookie").orEmpty().contains("manual_session=manual"))
        assertTrue(captured?.header("Cookie").orEmpty().contains("browser_session=browser-value"))
    }

    @Test
    fun novelRequestsExplainManualBrowserVerificationWithoutAttemptingChallengeBypass() =
        kotlinx.coroutines.runBlocking {
            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(403)
                        .message("Forbidden")
                        .body(
                            "<html><title>Just a moment...</title><div id='cf-chl-widget'>Verify you are human</div></html>"
                                .toResponseBody("text/html; charset=utf-8".toMediaType()),
                        )
                        .build()
                }
                .build()

            val error = kotlin.test.assertFailsWith<IOException> {
                DesktopNovelService(client).search("freewebnovel", "glass")
            }

            assertTrue(error.message.orEmpty().contains("complete any verification manually"))
            assertTrue(error.message.orEmpty().contains("does not solve CAPTCHA"))
        }

    @Test
    fun lnoriFiltersRequireEveryIncludedTagAndExcludeAnyExcludedTag() {
        val service = DesktopNovelService(OkHttpClient())
        val catalog = listOf(
            DesktopNovel(
                id = "a",
                sourceId = "lnori",
                sourceName = "Lnori",
                title = "Alpha",
                url = "https://lnori.com/series/a",
                author = "Author",
                tags = listOf("fantasy", "action"),
            ),
            DesktopNovel(
                id = "b",
                sourceId = "lnori",
                sourceName = "Lnori",
                title = "Beta",
                url = "https://lnori.com/series/b",
                author = "Other",
                tags = listOf("fantasy"),
            ),
            DesktopNovel(
                id = "c",
                sourceId = "lnori",
                sourceName = "Lnori",
                title = "Gamma",
                url = "https://lnori.com/series/c",
                tags = listOf("fantasy", "action", "horror"),
            ),
        )

        val filtered = service.filterLnoriCatalog(
            catalog,
            query = "",
            page = 1,
            options = DesktopNovelSearchOptions(
                includeTags = setOf("Fantasy", "ACTION"),
                excludeTags = setOf("horror"),
            ),
        )

        assertEquals(listOf("Alpha"), filtered.map { it.title })
    }

    @Test
    fun lnoriSearchUsesTitleAndAuthorAndSupportsAndroidSortModes() {
        val service = DesktopNovelService(OkHttpClient())
        val catalog = listOf(
            DesktopNovel(
                id = "z",
                sourceId = "lnori",
                sourceName = "Lnori",
                title = "The Glass Archive",
                url = "https://lnori.com/series/z",
                author = "Author Z",
                publishedYear = 2025,
                sourceRelevance = 20,
            ),
            DesktopNovel(
                id = "a",
                sourceId = "lnori",
                sourceName = "Lnori",
                title = "Glass",
                url = "https://lnori.com/series/a",
                author = "Other",
                publishedYear = 2020,
                sourceRelevance = 10,
            ),
            DesktopNovel(
                id = "b",
                sourceId = "lnori",
                sourceName = "Lnori",
                title = "A Story",
                url = "https://lnori.com/series/b",
                author = "Glass Author",
                publishedYear = 2022,
                sourceRelevance = 5,
            ),
        )

        val queryResults = service.filterLnoriCatalog(catalog, "glass author", 1)
        assertEquals(listOf("A Story"), queryResults.map { it.title })

        val defaultQueryResults = service.filterLnoriCatalog(catalog, "glass", 1)
        assertEquals(listOf("The Glass Archive", "Glass", "A Story"), defaultQueryResults.map { it.title })

        val relevanceResults = service.filterLnoriCatalog(
            catalog,
            "glass",
            1,
            DesktopNovelSearchOptions(sortOrder = DesktopNovelSortOrder.RELEVANCE),
        )
        assertEquals(listOf("Glass", "The Glass Archive", "A Story"), relevanceResults.map { it.title })

        val alphabetical = service.filterLnoriCatalog(
            catalog,
            "",
            1,
            DesktopNovelSearchOptions(sortOrder = DesktopNovelSortOrder.ALPHABETICAL),
        )
        assertEquals(listOf("A Story", "Glass", "The Glass Archive"), alphabetical.map { it.title })

        val newest = service.filterLnoriCatalog(
            catalog,
            "",
            1,
            DesktopNovelSearchOptions(sortOrder = DesktopNovelSortOrder.NEWEST),
        )
        assertEquals(listOf("The Glass Archive", "A Story", "Glass"), newest.map { it.title })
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
    fun fallsBackToLNCrawlerNovelSitemapWhenCatalogueApiFails() = kotlinx.coroutines.runBlocking {
        val requests = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requests += request.url.toString()
                when {
                    request.url.host == "api.lncrawler.monster" -> Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(503)
                        .message("Unavailable")
                        .body("temporarily unavailable".toResponseBody("text/plain".toMediaType()))
                        .build()
                    request.url.encodedPath == "/sitemap-novels.xml" -> {
                        val urls = (1..25).joinToString("") { index ->
                            "<url><loc>https://lncrawler.monster/novels/novel-$index/</loc></url>"
                        }
                        Response.Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(
                                ("<?xml version='1.0'?><urlset>$urls</urlset>")
                                    .toResponseBody("application/xml".toMediaType()),
                            )
                            .build()
                    }
                    else -> error("Unexpected LNCrawler request: ${request.url}")
                }
            }
            .build()

        val results = DesktopNovelService(client).search("lncrawler", "", 2)

        assertEquals(5, results.size)
        assertEquals(
            listOf("Novel 21", "Novel 22", "Novel 23", "Novel 24", "Novel 25"),
            results.map { it.title },
        )
        assertTrue(requests.any { it.contains("/novels/search/") })
        assertTrue(requests.any { it.endsWith("/sitemap-novels.xml") })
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
    fun sourceUrlResolverAllowsApexAndWwwAliasesButRejectsLookalikeDomains() {
        val source = DesktopNovelCatalog.sources.first { it.id == "royalroad" }
        assertTrue(source.resolve("https://royalroad.com/fiction/1/glass").startsWith("https://royalroad.com/"))
        assertTrue(source.resolve("https://www.royalroad.com/fiction/1/glass").startsWith("https://www.royalroad.com/"))
        assertTrue(source.resolve("https://cdn.royalroad.com/covers/glass.jpg").startsWith("https://cdn.royalroad.com/"))
        assertFailsWith<IllegalArgumentException> {
            source.resolve("https://royalroad.com.attacker.example/fiction/1/glass")
        }
        assertFailsWith<IllegalArgumentException> {
            source.resolve("https://notroyalroad.com/fiction/1/glass")
        }
    }

    @Test
    fun loadsLuNovelDetailsAcrossApiPagesAndReadsEscapedChapterText() = kotlinx.coroutines.runBlocking {
        val requests = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath
                requests += request.url.toString()
                val body = when {
                    path == "/api/v1/novels/glass-archive" ->
                        """{"id":42,"slug":"glass-archive","title":"The Glass Archive","authorName":"A. Author","coverUrl":"https://img.lunovel.me/covers/42.jpg","synopsis":"A mystery."}"""
                    path == "/api/v1/novels/glass-archive/chapters" &&
                        request.url.queryParameter("page") == "1" ->
                        """{"totalPages":2,"data":[{"id":76,"chapterNumber":1,"title":"Chapter One"}]}"""
                    path == "/api/v1/novels/glass-archive/chapters" &&
                        request.url.queryParameter("page") == "2" ->
                        """{"totalPages":2,"data":[{"id":77,"chapterNumber":2,"title":"Chapter Two"}]}"""
                    path == "/api/v1/chapters/77" ->
                        """{"content":"A <b>literal</b> line.\n\nSecond paragraph & more."}"""
                    else -> error("Unexpected LuNovel request: ${request.method} ${request.url}")
                }
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val novel = DesktopNovel(
            id = "glass-archive",
            sourceId = "lunovel",
            sourceName = "LuNovel",
            title = "Old title",
            url = "https://lunovel.me/novel/glass-archive",
        )
        val service = DesktopNovelService(client)
        val details = service.details(novel)
        assertEquals("The Glass Archive", details.novel.title)
        assertEquals("A. Author", details.novel.author)
        assertEquals(listOf("Chapter One", "Chapter Two"), details.chapters.map { it.title })
        assertEquals(listOf(0, 1), details.chapters.map { it.index })

        val content = service.read(details.chapters[1], "lunovel")
        assertTrue(content.text.contains("A <b>literal</b> line."))
        assertTrue(content.text.contains("Second paragraph & more."))
        assertTrue(!content.html.contains("<b>literal</b>"), "API-provided text must be escaped before rendering.")
        assertEquals(4, requests.size)
    }

    @Test
    fun loadsLNCrawlerTranslationChaptersAndSanitizesApiReaderHtml() = kotlinx.coroutines.runBlocking {
        val requests = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath
                requests += request.url.toString()
                val body = when {
                    path == "/novels/glass-archive/" ->
                        """{"title":"The Glass Archive","suggested_source":{"source_slug":"novelhulkcom","source_name":"Novel Hulk"},"sources":[{"language":"en","source_slug":"novelhulkcom"}]}"""
                    path == "/novels/glass-archive/novelhulkcom/" ->
                        """{"title":"The Glass Archive","source_name":"Novel Hulk","synopsis":"An archive mystery.","cover_url":"https://lncrawler.monster/covers/glass.jpg","authors":["A. Author"]}"""
                    path == "/novels/glass-archive/novelhulkcom/chapters/" ->
                        """{"total_pages":1,"chapters":[{"chapter_id":"101","title":"Chapter 1"}]}"""
                    path == "/novels/glass-archive/novelhulkcom/chapters/chapter/101/" ->
                        """{"body":"<article><p>Visible chapter text.</p><script>steal()</script><iframe src='ad'></iframe></article>"}"""
                    else -> error("Unexpected LNCrawler request: ${request.method} ${request.url}")
                }
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val novel = DesktopNovel(
            id = "glass-archive",
            sourceId = "lncrawler",
            sourceName = "LNCrawler",
            title = "The Glass Archive",
            url = "https://lncrawler.monster/novels/glass-archive/",
        )
        val service = DesktopNovelService(client)
        val details = service.details(novel)
        assertEquals("Novel Hulk", details.novel.apiSourceName)
        assertEquals("novelhulkcom", details.novel.apiSourceSlug)
        assertEquals("A. Author", details.novel.author)
        assertEquals(1, details.chapters.size)
        assertEquals("Chapter 1", details.chapters.single().title)

        val content = service.read(details.chapters.single(), "lncrawler")
        assertEquals("Visible chapter text.", content.text)
        assertTrue(!content.html.contains("steal()"))
        assertTrue(!content.html.contains("iframe"))
        assertEquals(4, requests.size)
    }

    @Test
    fun loadsScrollersPubDetailsChaptersAndRemovesReaderAds() = kotlinx.coroutines.runBlocking {
        val requests = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath
                requests += request.url.toString()
                val body = when {
                    path == "/api/novel/glass-archive" ->
                        """{"id":12,"slug":"glass-archive","title":"The Glass Archive","synopsis":"A mystery.","cover_file":"glass.jpg","authors":["A. Author"]}"""
                    path == "/api/novel/12/chapters" ->
                        """{"total":1,"items":[{"id":99,"title":"Chapter One","serial":1}]}"""
                    path == "/api/chapter/99/read" ->
                        """{"content":"<article><p>Readable chapter.</p><div class='ads'>paid click</div><script>track()</script><iframe src='ad'></iframe></article>"}"""
                    else -> error("Unexpected ScrollersPub request: ${request.method} ${request.url}")
                }
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val novel = DesktopNovel(
            id = "glass-archive",
            sourceId = "scrollerspub",
            sourceName = "ScrollersPub",
            title = "Old title",
            url = "https://www.scrollerspub.com/novel/glass-archive",
        )
        val service = DesktopNovelService(client)
        val details = service.details(novel)
        assertEquals("The Glass Archive", details.novel.title)
        assertEquals("A. Author", details.novel.author)
        assertEquals(1, details.chapters.size)
        assertEquals("Chapter One", details.chapters.single().title)

        val content = service.read(details.chapters.single(), "scrollerspub")
        assertEquals("Readable chapter.", content.text)
        assertTrue(!content.html.contains("paid click"))
        assertTrue(!content.html.contains("track()"))
        assertTrue(!content.html.contains("iframe"))
        assertEquals(3, requests.size)
    }

    @Test
    fun readsKatNovelsWithoutNavigationScriptsOrBlockedOverlays() = kotlinx.coroutines.runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val body = when (request.url.encodedPath) {
                    "/chapter/1/" ->
                        """<article id="cr-reading-content"><p>Visible chapter.</p><script>track()</script><nav class="cr-bottom-nav">next</nav><div class="content-blocked">overlay</div></article>"""
                    "/chapter/2/" ->
                        """<article id="cr-reading-content"><div class="premium-block">Locked</div></article>"""
                    else -> error("Unexpected KatNovels request: ${request.method} ${request.url}")
                }
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("text/html; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val service = DesktopNovelService(client)
        val visible = service.read(
            DesktopNovelChapter("1", "Chapter 1", "https://www.katnovels.com/chapter/1/", 0),
            "katnovels",
        )
        assertEquals("Visible chapter.", visible.text)
        assertTrue(!visible.html.contains("track()"))
        assertTrue(!visible.html.contains("cr-bottom-nav"))

        val locked = service.read(
            DesktopNovelChapter("2", "Chapter 2", "https://www.katnovels.com/chapter/2/", 1),
            "katnovels",
        )
        assertEquals("[Locked chapter; unlock it through the source.]", locked.text)
    }

    @Test
    fun paginatesFreeWebNovelChapterAjaxBeyondFirstResponse() = kotlinx.coroutines.runBlocking {
        val pages = mutableListOf<Int>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val page = request.url.queryParameter("page")?.toIntOrNull()
                if (request.url.encodedPath == "/novel/glass-archive.html" && request.url.queryParameter("ajax") == null) {
                    val html = """<html><h1>The Glass Archive</h1><div id="indexListPage" data-total-chapters="250"></div></html>"""
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
                        .build()
                } else {
                    val requestedPage = page ?: error("Missing FreeWebNovel page: ${request.url}")
                    pages += requestedPage
                    val label = if (requestedPage == 1) "Chapter One" else "Chapter Two"
                    val href = if (requestedPage == 1) "/chapter/glass-1.html" else "/chapter/glass-2.html"
                    val html = """{"code":200,"totalPage":2,"html":"<ul id='idData'><li><a href='$href'>$label</a></li></ul>"}"""
                    Response.Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(html.toResponseBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                }
            }
            .build()
        val novel = DesktopNovel(
            id = "glass-archive",
            sourceId = "freewebnovel",
            sourceName = "FreeWebNovel",
            title = "The Glass Archive",
            url = "https://freewebnovel.com/novel/glass-archive.html",
        )
        val details = DesktopNovelService(client).details(novel)
        assertEquals(listOf(1, 2), pages)
        assertEquals(listOf("Chapter One", "Chapter Two"), details.chapters.map { it.title })
        assertEquals(listOf(0, 1), details.chapters.map { it.index })
    }

    @Test
    fun parsesRoyalRoadDetailsAndCleansChapterReader() = kotlinx.coroutines.runBlocking {
        val requests = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requests += request.url.toString()
                val html = when (request.url.encodedPath) {
                    "/fiction/1/glass-archive" ->
                        """<h1>The Glass Archive</h1><div class="cover-art-container"><img src="/covers/glass.jpg"></div><div class="description"><div class="portlet-body">A mystery.</div></div><h4><a href="/profile/a-author">A. Author</a></h4><table id="chapters"><tbody><tr><td><a href="/fiction/1/glass-archive/chapter-one">Chapter One</a></td></tr></tbody></table>"""
                    "/fiction/1/glass-archive/chapter-one" ->
                        """<div class="chapter-content"><p>Visible Royal Road chapter.</p><script>track()</script><nav>next</nav><div class="author-note-portlet"><button>follow</button></div></div>"""
                    else -> error("Unexpected Royal Road request: ${request.method} ${request.url}")
                }
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val novel = DesktopNovel(
            id = "glass-archive",
            sourceId = "royalroad",
            sourceName = "Royal Road",
            title = "Old title",
            url = "https://www.royalroad.com/fiction/1/glass-archive",
        )
        val service = DesktopNovelService(client)
        val details = service.details(novel)
        assertEquals("The Glass Archive", details.novel.title)
        assertEquals("A. Author", details.novel.author)
        assertEquals("https://www.royalroad.com/covers/glass.jpg", details.novel.coverUrl)
        assertEquals("Chapter One", details.chapters.single().title)

        val content = service.read(details.chapters.single(), "royalroad")
        assertEquals("Visible Royal Road chapter.", content.text)
        assertTrue(!content.html.contains("track()"))
        assertTrue(!content.html.contains("<nav"))
        assertEquals(2, requests.size)
    }

    @Test
    fun loadsRanobesEmbeddedChapterIndexAcrossPages() = kotlinx.coroutines.runBlocking {
        val requestedPaths = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requestedPaths += request.url.encodedPath
                val html = when (request.url.encodedPath) {
                    "/novels/77-glass-archive.html" ->
                        """<h1>The Glass Archive</h1><div class="poster"><img src="/thumbs/glass.jpg"></div><div class="moreless__full">A mystery.</div><a href="/authors/a-author">A. Author</a>"""
                    "/chapters/77/" ->
                        """<script id="chapters-data" type="application/json">{"pages_count":2,"book_id":77,"chapters":[{"id":1,"title":"Chapter One","link":"/read/chapter-one"}]}</script>"""
                    "/chapters/77/page/2/" ->
                        """<script id="chapters-data" type="application/json">{"pages_count":2,"book_id":77,"chapters":[{"id":2,"title":"Chapter Two","link":"/read/chapter-two"}]}</script>"""
                    else -> error("Unexpected Ranobes request: ${request.method} ${request.url}")
                }
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val novel = DesktopNovel(
            id = "77-glass-archive",
            sourceId = "ranobes",
            sourceName = "Ranobes",
            title = "The Glass Archive",
            url = "https://ranobes.net/novels/77-glass-archive.html",
        )
        val details = DesktopNovelService(client).details(novel)
        assertEquals(listOf("/novels/77-glass-archive.html", "/chapters/77/", "/chapters/77/page/2/"), requestedPaths)
        assertEquals(listOf("Chapter Two", "Chapter One"), details.chapters.map { it.title })
        assertEquals(listOf(0, 1), details.chapters.map { it.index })
        assertEquals("https://ranobes.net/glass.jpg", details.novel.coverUrl)
    }

    @Test
    fun paginatesNovelRollTableOfContentsAndReversesNewestFirstRows() = kotlinx.coroutines.runBlocking {
        val requestedUrls = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requestedUrls += request.url.toString()
                val html = when {
                    request.url.encodedPath == "/novel/glass-archive" && request.url.query == null ->
                        """<h1>The Glass Archive</h1><p class="description">A mystery.</p>"""
                    request.url.query == "toc" ->
                        """<ul id="chapters_list"><li class="list-row" data-chapter-slug="one"><a href="/novel/glass-archive/chapter-one"><span>Chapter One</span></a></li></ul><nav aria-label="Chapter pages"><a href="?toc&page=2">2</a></nav>"""
                    request.url.query == "toc&page=2" ->
                        """<ul id="chapters_list"><li class="list-row" data-chapter-slug="two"><a href="/novel/glass-archive/chapter-two"><span>Chapter Two</span></a></li></ul>"""
                    else -> error("Unexpected NovelRoll request: ${request.method} ${request.url}")
                }
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val novel = DesktopNovel(
            id = "glass-archive",
            sourceId = "novelroll",
            sourceName = "NovelRoll",
            title = "The Glass Archive",
            url = "https://novelroll.com/novel/glass-archive",
        )
        val details = DesktopNovelService(client).details(novel)
        assertEquals(listOf("Chapter Two", "Chapter One"), details.chapters.map { it.title })
        assertEquals(listOf(0, 1), details.chapters.map { it.index })
        assertEquals(3, requestedUrls.size)
        assertTrue(requestedUrls[2].contains("page=2"))
    }

    @Test
    fun returnsLightNovelWorldChaptersInAscendingReadingOrder() = kotlinx.coroutines.runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val html = """<h1>The Glass Archive</h1><div class="eplister"><ul><li><a href="/chapter/chapter-two">Chapter Two</a></li><li><a href="/chapter/chapter-one">Chapter One</a></li></ul></div>"""
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val novel = DesktopNovel(
            id = "glass-archive",
            sourceId = "lightnovelworld",
            sourceName = "Light Novel World",
            title = "The Glass Archive",
            url = "https://lightnovelworld.net/novel/glass-archive",
        )
        val details = DesktopNovelService(client).details(novel)
        assertEquals(listOf("Chapter One", "Chapter Two"), details.chapters.map { it.title })
        assertEquals(listOf(0, 1), details.chapters.map { it.index })
    }

    @Test
    fun returnsNovelNukuChaptersInAscendingReadingOrder() = kotlinx.coroutines.runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val html = """
                    <h1>The Glass Archive</h1>
                    <div class="eplister"><ul>
                      <li><a href="/chapter/chapter-two">Chapter Two</a></li>
                      <li><a href="/chapter/chapter-one">Chapter One</a></li>
                    </ul></div>
                """.trimIndent()
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val novel = DesktopNovel(
            id = "glass-archive",
            sourceId = "novelnuku",
            sourceName = "NovelNuku",
            title = "The Glass Archive",
            url = "https://novelnuku.com/novel/glass-archive",
        )

        val details = DesktopNovelService(client).details(novel)

        assertEquals(listOf("Chapter One", "Chapter Two"), details.chapters.map { it.title })
        assertEquals(listOf(0, 1), details.chapters.map { it.index })
    }

    @Test
    fun stripsScribbleHubReaderDecorations() = kotlinx.coroutines.runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val html = """<div id="chp_raw"><p>Visible Scribble Hub text.</p><div class="ads">promoted link</div><div class="chp_nav">previous next</div><script>track()</script><iframe src="ad"></iframe></div>"""
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val content = DesktopNovelService(client).read(
            DesktopNovelChapter(
                id = "chapter-one",
                title = "Chapter One",
                url = "https://www.scribblehub.com/read/123/456789/",
                index = 0,
            ),
            "scribblehub",
        )
        assertEquals("Visible Scribble Hub text.", content.text)
        assertTrue(!content.html.contains("promoted link"))
        assertTrue(!content.html.contains("previous next"))
        assertTrue(!content.html.contains("track()"))
        assertTrue(!content.html.contains("iframe"))
    }

    @Test
    fun stripsWuxiaworldReaderNavigationAndScripts() = kotlinx.coroutines.runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val html = """<article class="chapter-body"><p>Visible Wuxiaworld text.</p><div class="ad-box">promoted</div><div class="chapter-nav">next</div><script>track()</script></article>"""
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(html.toResponseBody("text/html; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val content = DesktopNovelService(client).read(
            DesktopNovelChapter(
                id = "chapter-one",
                title = "Chapter One",
                url = "https://www.wuxiaworld.com/novel/glass-archive/chapter-one",
                index = 0,
            ),
            "wuxiaworld",
        )
        assertEquals("Visible Wuxiaworld text.", content.text)
        assertTrue(!content.html.contains("promoted"))
        assertTrue(!content.html.contains("chapter-nav"))
        assertTrue(!content.html.contains("track()"))
    }

    @Test
    fun parsesKatNovelsLockedAndFreeChapterBadgesLikeAndroid() {
        val service = DesktopNovelService(OkHttpClient())
        val source = DesktopNovelCatalog.sources.first { it.id == "katnovels" }
        val html = """
            <ul>
              <li class="wp-novel-chapter premium-block">
                <a href="/chapter/paid">Premium Chapter</a><span class="coin">10 coins</span>
              </li>
              <li class="wp-novel-chapter">
                <a href="/chapter/free">Free Chapter</a><span class="coin">Free</span>
              </li>
              <li class="wp-novel-chapter">
                <a href="/chapter/no-badge">Chapter Without Badge</a>
              </li>
            </ul>
        """.trimIndent()

        val chapters = service.parseKatNovelsChapterRows(source, html)

        assertEquals(listOf("Premium Chapter", "Free Chapter", "Chapter Without Badge"), chapters.map { it.title })
        assertEquals(listOf(true, false, false), chapters.map { it.isLocked })
        assertEquals(listOf(0, 1, 2), chapters.map { it.index })
    }

    @Test
    fun sourceUrlResolverRejectsExternalHosts() {
        val source = DesktopNovelCatalog.sources.first { it.id == "royalroad" }
        assertFailsWith<IllegalArgumentException> { source.resolve("https://not-royalroad.example/malware") }
    }
}
