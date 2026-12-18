package io.github.landwarderer.futon.desktop.novel

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import io.github.landwarderer.futon.desktop.source.DesktopSourceChallengeDetector
import io.github.landwarderer.futon.desktop.source.DesktopSourceSessionManager
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

data class DesktopNovelSource(
    val id: String,
    val name: String,
    val baseUrl: String,
    val resultSelector: String,
    val titleSelector: String,
    val coverSelector: String,
    val descriptionSelector: String,
    val authorSelector: String,
    val chapterSelector: String,
    val readerSelector: String,
) {
    fun searchUrl(query: String, page: Int = 1): String {
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8)
        val safePage = page.coerceAtLeast(1)
        return when (id) {
            "freewebnovel" -> "$baseUrl/search?keyword=$encoded&page=$safePage"
            "lnori" -> "$baseUrl/search?query=$encoded&page=$safePage"
            "royalroad" -> "$baseUrl/fictions/search?title=$encoded&page=$safePage"
            "scribblehub" -> "$baseUrl/series-finder/?sf=1&sh=$encoded&sort=pageviews&order=desc&pg=$safePage"
            "ranobes" -> "$baseUrl/search/$encoded/page/$safePage/"
            "wuxiaworld" -> "$baseUrl/search?query=$encoded&page=$safePage"
            "lncrawler" -> "$baseUrl/search?query=$encoded&page=$safePage"
            "novelroll" -> "$baseUrl/book?q=$encoded&page=$safePage"
            "lightnovelworld" -> "$baseUrl/page/$safePage/?s=$encoded"
            "novelnuku" -> "$baseUrl/page/$safePage/?s=$encoded"
            "lunovel" -> "$baseUrl/search?q=$encoded&page=$safePage"
            "scrollerspub" -> "$baseUrl/api/novels?offset=${(safePage - 1) * 20}&limit=20&search=$encoded&sort_by=views"
            "katnovels" -> "$baseUrl/page/$safePage/?s=$encoded&post_type=wp-novel"
            else -> throw IllegalArgumentException("Unknown light novel source: $id")
        }
    }

    fun catalogUrl(page: Int = 1): String = when (id) {
        "freewebnovel" -> "$baseUrl/sort/latest-release/$page"
        "lnori" -> "$baseUrl/"
        "royalroad" -> "$baseUrl/fictions/best-rated?page=$page"
        "scribblehub" -> "$baseUrl/series-finder/?sf=1&sort=pageviews&order=desc&pg=$page"
        "ranobes" -> "$baseUrl/novels/page/$page/"
        "wuxiaworld" -> "$baseUrl/browse?sort=popular&page=$page"
        "lncrawler" -> "$baseUrl/"
        "novelroll" -> "$baseUrl/book?page=$page"
        "lightnovelworld" -> "$baseUrl/novel/?order=popular&page=$page"
        "novelnuku" -> "$baseUrl/series/?page=$page"
        "lunovel" -> "$baseUrl/browse?page=$page"
        "scrollerspub" -> "$baseUrl/api/novels?offset=${(page - 1).coerceAtLeast(0) * 20}&limit=20&sort_by=views"
        "katnovels" -> "$baseUrl/all-series/"
        else -> baseUrl
    }

    fun resolve(rawUrl: String): String {
        val resolved = URI(baseUrl).resolve(rawUrl.trim()).normalize()
        val host = resolved.host?.lowercase(Locale.ROOT)
        val baseHost = URI(baseUrl).host.lowercase(Locale.ROOT)
        // Some publishers redirect between their apex domain and www host.
        // Allow only those two exact roots and their subdomains, never lookalike suffixes.
        val allowedHosts = setOf(baseHost, baseHost.removePrefix("www."))
        require(resolved.scheme.equals("https", ignoreCase = true) || resolved.scheme.equals("http", ignoreCase = true)) {
            "The source returned a non-web URL."
        }
        require(host != null && allowedHosts.any { allowed -> host == allowed || host.endsWith(".$allowed") }) {
            "The source returned a link outside its own website."
        }
        return resolved.toString()
    }
}

data class DesktopNovel(
    val id: String,
    val sourceId: String,
    val sourceName: String,
    val title: String,
    val url: String,
    val coverUrl: String? = null,
    val description: String? = null,
    val author: String? = null,
    val apiSourceSlug: String? = null,
    val apiSourceName: String? = null,
    val tags: List<String> = emptyList(),
    val publishedYear: Int? = null,
    val volumeCount: Int? = null,
    val sourceRelevance: Int? = null,
)

data class DesktopNovelChapter(
    val id: String,
    val title: String,
    val url: String,
    val index: Int,
    val isLocked: Boolean = false,
)

internal fun requireNovelChapterDownloadable(chapter: DesktopNovelChapter) {
    require(!chapter.isLocked) {
        "This chapter is marked as locked by the source. Unlock it on the source website before downloading."
    }
}

data class DesktopNovelDetails(
    val novel: DesktopNovel,
    val chapters: List<DesktopNovelChapter>,
)

data class DesktopNovelContent(
    val html: String,
    val text: String,
)

enum class DesktopNovelSortOrder {
    POPULARITY,
    NEWEST,
    ALPHABETICAL,
    RELEVANCE,
}

data class DesktopNovelSearchOptions(
    val includeTags: Set<String> = emptySet(),
    val excludeTags: Set<String> = emptySet(),
    val sortOrder: DesktopNovelSortOrder = DesktopNovelSortOrder.POPULARITY,
)

data class DesktopNovelFilterOptions(
    val availableTags: List<String> = emptyList(),
)

/**
 * Desktop-native light novel catalogue and reader adapter.
 *
 * The Android app has site-specific parser code. This desktop module ports those catalogue hosts
 * into a common JVM adapter; sources that depend on Android WebView challenges or private APIs
 * can still fail independently when a site changes.
 */
class DesktopNovelService(
    private val httpClient: OkHttpClient,
    private val sourceSessions: DesktopSourceSessionManager = DesktopSourceSessionManager(),
) {
    val sources: List<DesktopNovelSource> = DesktopNovelCatalog.sources
    private val lnoriCacheMutex = Mutex()
    private var lnoriCache: Pair<Long, List<DesktopNovel>>? = null
    private val wuxiaworldClient by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        DesktopWuxiaworldClient(httpClient, sources.first { it.id == "wuxiaworld" })
    }

    suspend fun search(
        sourceId: String,
        query: String,
        page: Int = 1,
        options: DesktopNovelSearchOptions = DesktopNovelSearchOptions(),
    ): List<DesktopNovel> {
        val source = source(sourceId)
        if (source.id == "wuxiaworld") return wuxiaworldClient.search(query, page)
        if (source.id == "lncrawler") return searchLncrawler(source, query, page)
        if (source.id == "lunovel") return searchLuNovel(source, query, page)
        if (source.id == "lnori") return searchLnori(source, query, page, options)
        if (source.id == "katnovels" && query.isNotBlank()) {
            val ajaxResults = searchKatNovels(source, query)
            if (ajaxResults.isNotEmpty()) return ajaxResults
        }
        val url = when (source.id) {
            "royalroad" -> if (query.isNotBlank()) {
                source.searchUrl(query, page)
            } else {
                "${source.baseUrl}/fictions/best-rated?page=${page.coerceAtLeast(1)}"
            }
            else -> if (query.isBlank()) source.catalogUrl(page) else source.searchUrl(query, page)
        }
        val body = fetchText(url, source)
        if (source.id == "scrollerspub" && body.trimStart().startsWith("{")) {
            return parseScrollerSearch(source, body)
        }
        return parseSearchDocument(source, body, url)
    }

    internal fun parseSearchDocument(
        source: DesktopNovelSource,
        body: String,
        documentUrl: String = source.baseUrl,
    ): List<DesktopNovel> {
        val document = Jsoup.parse(body, documentUrl)
        val cards = document.select(source.resultSelector).ifEmpty {
            document.select("a[href*='/novel/'], a[href*='/series/'], a[href*='/fiction/']")
        }
        val result = LinkedHashMap<String, DesktopNovel>()
        cards.forEach { card ->
            val titleElement = if (card.tagName() == "a") card else card.selectFirst(source.titleSelector)
            val title = titleElement?.attr("title")?.trim().orEmpty()
                .ifEmpty { titleElement?.text()?.trim().orEmpty() }
            val href = titleElement?.let { element ->
                element.absUrl("href").ifEmpty { element.attr("href") }
            }.orEmpty()
            if (title.length < 2 || href.isBlank()) return@forEach
            val absolute = runCatching { source.resolve(href) }.getOrNull() ?: return@forEach
            val coverElement = card.selectFirst(source.coverSelector)
            val cover = coverElement?.let {
                it.absUrl("data-src").ifEmpty { it.absUrl("src") }.ifEmpty {
                    it.attr("data-src").ifEmpty { it.attr("src") }
                }
            }?.takeIf { it.isNotBlank() }?.let { raw -> runCatching { source.resolve(raw) }.getOrNull() }
            val description = card.selectFirst(source.descriptionSelector)?.text()?.trim()?.takeIf { it.isNotBlank() }
            val author = card.selectFirst(source.authorSelector)?.text()?.trim()?.takeIf { it.isNotBlank() }
            val novel = DesktopNovel(
                id = absolute,
                sourceId = source.id,
                sourceName = source.name,
                title = title,
                url = absolute,
                coverUrl = cover,
                description = description,
                author = author,
            )
            result.putIfAbsent(novel.id, novel)
        }
        return result.values.take(100)
    }

    suspend fun details(novel: DesktopNovel): DesktopNovelDetails {
        val source = source(novel.sourceId)
        val url = source.resolve(novel.url)
        if (source.id == "wuxiaworld") return wuxiaworldClient.details(novel)
        if (source.id == "lncrawler") return detailsLncrawler(source, novel)
        if (source.id == "lunovel") return detailsLuNovel(source, novel)
        if (source.id == "lnori") return detailsLnori(source, novel)
        if (source.id == "scrollerspub") {
            val slugOrId = url.trimEnd('/').substringAfterLast('/')
            val response = Json.parseToJsonElement(
                fetchText("${source.baseUrl}/api/novel/$slugOrId", source),
            ).jsonObject
            val updatedNovel = parseScrollerNovel(source, response)?.copy(url = url) ?: novel
            val id = jsonValue(response, "id").ifBlank { slugOrId }
            return DesktopNovelDetails(
                updatedNovel,
                loadScrollerChapters(source, id),
            )
        }
        val document = Jsoup.parse(fetchText(url, source), url)
        if (source.id == "royalroad") return detailsRoyalRoad(source, novel, document)
        if (source.id == "ranobes") {
            return detailsRanobes(source, novel, document)
        }
        val title = document.selectFirst("h1, .series-title, .post-title h1")?.text()?.trim()
            ?.takeIf { it.isNotBlank() } ?: novel.title
        val coverElement = document.selectFirst(source.coverSelector)
            ?: document.selectFirst("meta[property='og:image']")
        val coverRaw = coverElement?.let {
            if (it.tagName() == "meta") it.attr("content")
            else it.absUrl("data-src").ifEmpty { it.absUrl("src") }.ifEmpty {
                it.attr("data-src").ifEmpty { it.attr("src") }
            }
        }.orEmpty()
        val cover = coverRaw.takeIf { it.isNotBlank() }?.let { runCatching { source.resolve(it) }.getOrNull() }
            ?: novel.coverUrl
        val description = document.selectFirst(source.descriptionSelector)?.text()?.trim()
            ?.takeIf { it.isNotBlank() } ?: novel.description
        val author = document.selectFirst(source.authorSelector)?.text()?.trim()
            ?.takeIf { it.isNotBlank() } ?: novel.author
        val links = document.select(source.chapterSelector).ifEmpty {
            document.select("a[href*='chapter'], a[href*='/book/']")
        }
        val chapters = LinkedHashMap<String, DesktopNovelChapter>()
        links.forEach { element ->
            val anchor = if (element.tagName() == "a") element else element.selectFirst("a[href]")
            val rawUrl = anchor?.absUrl("href").orEmpty().ifEmpty { anchor?.attr("href").orEmpty() }
            if (rawUrl.isBlank()) return@forEach
            val chapterUrl = runCatching { source.resolve(rawUrl) }.getOrNull() ?: return@forEach
            if (chapterUrl == url || chapterUrl == novel.url) return@forEach
            val chapterTitle = anchor?.attr("title")?.trim().orEmpty()
                .ifEmpty { anchor?.text()?.trim().orEmpty() }
                .ifEmpty { "Chapter ${chapters.size + 1}" }
            val chapter = DesktopNovelChapter(
                id = chapterUrl,
                title = chapterTitle,
                url = chapterUrl,
                index = chapters.size,
            )
            chapters.putIfAbsent(chapter.id, chapter)
        }
        val updatedNovel = novel.copy(title = title, coverUrl = cover, description = description, author = author)
        val sourceChapters = when (source.id) {
            "katnovels" -> loadKatNovelsChapters(source, url)
            "freewebnovel" -> loadFreeWebNovelChapters(source, url, document)
            "novelroll" -> loadNovelRollChapters(source, url)
            "lightnovelworld", "novelnuku" -> chapters.values.toList().asReversed()
                .mapIndexed { index, chapter -> chapter.copy(index = index) }
            else -> chapters.values.toList()
        }
        return DesktopNovelDetails(updatedNovel, sourceChapters)
    }

    suspend fun read(chapter: DesktopNovelChapter, sourceId: String): DesktopNovelContent {
        val source = source(sourceId)
        val url = if (source.id == "lncrawler") {
            val parsed = URI(chapter.url)
            require(
                parsed.scheme.equals("https", ignoreCase = true) &&
                    parsed.host.equals(LNCRAWLER_API_HOST, ignoreCase = true),
            ) { "LNCrawler returned a chapter URL outside its trusted API host." }
            parsed.toString()
        } else {
            source.resolve(chapter.url)
        }
        if (source.id == "katnovels") {
            val document = Jsoup.parse(fetchText(url, source, referer = source.baseUrl), url)
            val article = document.selectFirst(
                "article#cr-reading-content, #cr-reading-content, article.cr-content-area, .reading-content",
            ) ?: document.body()
            val blocked = article.selectFirst(".content-blocked, .premium-block") != null
            article.select(
                "script, style, iframe, .kts-wrap, .cr-bottom-nav, .cr-chapter-header, " +
                    "#novel-reading-nav-head, input, .action-icon, .content-blocked",
            ).remove()
            if (blocked && article.select("p").isEmpty()) {
                return DesktopNovelContent(
                    "<div class=\"reading-content\"><p>[Locked chapter; unlock it through the source.]</p></div>",
                    "[Locked chapter; unlock it through the source.]",
                )
            }
            article.select("p").filter { it.text().replace("\u00a0", "").isBlank() }.forEach { it.remove() }
            val html = article.html().take(MAX_CHAPTER_HTML_CHARS)
            val text = article.text().take(MAX_CHAPTER_TEXT_CHARS)
            require(text.isNotBlank()) { "KatNovels returned empty chapter content." }
            return DesktopNovelContent(html, text)
        }
        if (source.id == "lunovel") {
            val chapterId = url.substringAfterLast("/chapters/").substringBefore("?").toLongOrNull()
                ?: throw IOException("LuNovel returned an invalid chapter identifier.")
            val response = Json.parseToJsonElement(
                fetchText("$LUNOVEL_API_BASE/chapters/$chapterId", source, referer = source.baseUrl),
            ).jsonObject
            val rawText = jsonValue(response, "content")
            require(rawText.isNotBlank()) { "LuNovel returned empty chapter content." }
            val html = rawText.split(Regex("\\r?\\n\\s*\\r?\\n"))
                .map(String::trim)
                .filter(String::isNotBlank)
                .joinToString("\n") { "<p>${escapeHtml(it).replace("\n", "<br>")}</p>" }
            val parsed = Jsoup.parseBodyFragment(html, source.baseUrl)
            return DesktopNovelContent(
                parsed.body().html().take(MAX_CHAPTER_HTML_CHARS),
                parsed.body().text().take(MAX_CHAPTER_TEXT_CHARS),
            )
        }
        if (source.id == "lncrawler") {
            val response = Json.parseToJsonElement(fetchText(url, source, referer = source.baseUrl)).jsonObject
            val rawHtml = jsonValue(response, "body")
            require(rawHtml.isNotBlank()) { "LNCrawler returned empty chapter content." }
            val content = Jsoup.parseBodyFragment(rawHtml, source.baseUrl)
            content.select("script, style, iframe").remove()
            val html = content.body().html().take(MAX_CHAPTER_HTML_CHARS)
            val text = content.body().text().take(MAX_CHAPTER_TEXT_CHARS)
            require(text.isNotBlank()) { "LNCrawler did not return readable chapter text." }
            return DesktopNovelContent(html, text)
        }
        if (source.id == "scrollerspub") {
            val chapterId = url.trimEnd('/').substringAfterLast('/')
            val response = Json.parseToJsonElement(
                fetchText("${source.baseUrl}/api/chapter/$chapterId/read", source, referer = source.baseUrl),
            ).jsonObject
            val rawHtml = jsonValue(response, "content")
            require(rawHtml.isNotBlank()) { "ScrollersPub returned empty chapter content." }
            val content = Jsoup.parseBodyFragment(rawHtml, source.baseUrl)
            content.select(
                "ins, [id^=bg-ssp-], [id^=pf-], #frame, div.ads, div.ads-holder, script, style, iframe, " +
                    ".comments-widget, .ad-box",
            ).remove()
            val html = content.body().html().take(MAX_CHAPTER_HTML_CHARS)
            val text = content.body().text().take(MAX_CHAPTER_TEXT_CHARS)
            require(text.isNotBlank()) { "ScrollersPub did not return readable chapter text." }
            return DesktopNovelContent(html, text)
        }
        val document = Jsoup.parse(fetchText(url, source, referer = source.baseUrl), url)
        if (source.id == "wuxiaworld") {
            val article = document.selectFirst(".chapter-body, .fr-view, .chapter-content, #chapter-content") ?: document.body()
            article.select("script, style, iframe, button, .chapter-nav, .ad-box").remove()
            val html = article.html().take(MAX_CHAPTER_HTML_CHARS)
            val text = article.text().take(MAX_CHAPTER_TEXT_CHARS)
            require(text.isNotBlank()) { "Wuxiaworld returned empty chapter content." }
            return DesktopNovelContent(html, text)
        }
        if (source.id == "royalroad") {
            val article = document.selectFirst(".chapter-content") ?: document.body()
            article.select("script, style, .portlet-title, .author-note-portlet .btn, nav, form, button").remove()
            val html = article.html().take(MAX_CHAPTER_HTML_CHARS)
            val text = article.text().take(MAX_CHAPTER_TEXT_CHARS)
            require(text.isNotBlank()) { "Royal Road returned empty chapter content." }
            return DesktopNovelContent(html, text)
        }
        if (source.id == "novelroll") {
            val article = document.selectFirst("article.prose, article.chapter-section, article") ?: document.body()
            article.select(
                ".not-prose, script, style, iframe, button, dialog, form, .end-of-chapter, " +
                    ".comments-widget, #top-navbar, .navbar, .alert",
            ).remove()
            val html = article.html().take(MAX_CHAPTER_HTML_CHARS)
            val text = article.text().take(MAX_CHAPTER_TEXT_CHARS)
            require(text.isNotBlank()) { "NovelRoll returned empty chapter content." }
            return DesktopNovelContent(html, text)
        }
        val content = document.selectFirst(source.readerSelector)
            ?: document.selectFirst("article, main, #content, .entry-content")
            ?: document.body()
        if (source.id == "scribblehub") {
            content.select(
                "script, style, iframe, .modern-footnotes-footnote, .sp-head, .comments, .ad, .ads, " +
                    ".chp_nav, .chapter-nav, .chapter_actions",
            ).remove()
        } else {
            content.select("script, style, iframe, nav, header, footer, noscript, form, button, .ad, .ads, .advertisement, .comments").remove()
        }
        val html = content.html().take(MAX_CHAPTER_HTML_CHARS)
        val paragraphText = content.select("p, h1, h2, h3, blockquote").map { it.text().trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")
        val text = paragraphText.ifEmpty { content.text().trim() }.take(MAX_CHAPTER_TEXT_CHARS)
        require(text.isNotBlank()) { "No readable chapter text was found on this page." }
        return DesktopNovelContent(html = html, text = text)
    }

    private suspend fun fetchText(
        url: String,
        source: DesktopNovelSource,
        referer: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        postBody: FormBody? = null,
    ): String =
        withContext(Dispatchers.IO) {
            val requestUri = URI(url)
            val sourceHost = URI(source.baseUrl).host
                ?: throw IllegalArgumentException("The configured light-novel source has an invalid base URL.")
            val requestHost = requestUri.host
                ?: throw IllegalArgumentException("The light-novel request has an invalid host.")
            val session = if (io.github.landwarderer.futon.desktop.source.isSourceHostOrSubdomain(sourceHost, requestHost)) {
                sourceSessions.load(source.name)
            } else {
                io.github.landwarderer.futon.desktop.source.DesktopSourceSession()
            }
            val requestUrl = url.toHttpUrl()
            val requestBuilder = Request.Builder()
                .url(requestUrl)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.8")
                .header("Referer", referer ?: "${source.baseUrl}/")
                .apply {
                    session.headers.forEach { (name, value) -> header(name, value) }
                    extraHeaders.forEach { (name, value) -> header(name, value) }
                    val browserCookies = sourceSessions.browserCookiesFor(source.name, requestUrl)
                    val cookieParts = listOfNotNull(
                        "toc_show=10000; toc_sorder=asc".takeIf { source.id == "scribblehub" },
                        session.cookieHeader.takeIf { it.isNotBlank() },
                        browserCookies.joinToString("; ") { it.name + "=" + it.value }
                            .takeIf { browserCookies.isNotEmpty() },
                    )
                    if (cookieParts.isNotEmpty()) header("Cookie", cookieParts.joinToString("; "))
                }
            val request = (postBody?.let(requestBuilder::post) ?: requestBuilder.get()).build()
            httpClient.newCall(request).execute().use { response ->
                val body = response.body ?: throw IOException("${source.name} returned an empty response.")
                if (!response.isSuccessful) {
                    val sample = body.byteStream().use { it.readNBytes(64 * 1024) }
                    val sampleText = String(sample, StandardCharsets.UTF_8)
                    throw IOException(
                        DesktopSourceChallengeDetector.message(source.name, response.code, sampleText)
                            ?: "HTTP ${response.code} while contacting ${source.name}.",
                    )
                }
                require(body.contentLength() < 0L || body.contentLength() <= MAX_RESPONSE_BYTES) {
                    "${source.name} returned a page larger than the desktop limit."
                }
                val bytes = body.byteStream().use { stream -> stream.readNBytes(MAX_RESPONSE_BYTES.toInt() + 1) }
                require(bytes.size <= MAX_RESPONSE_BYTES.toInt()) {
                    "${source.name} returned a page larger than the desktop limit."
                }
                val text = String(bytes, StandardCharsets.UTF_8)
                DesktopSourceChallengeDetector.message(source.name, response.code, text)?.let {
                    throw IOException(it)
                }
                text
            }

        }

    private suspend fun searchKatNovels(source: DesktopNovelSource, query: String): List<DesktopNovel> {
        val body = FormBody.Builder()
            .add("action", "wp-novel-search-novel")
            .add("title", query.trim())
            .build()
        val response = Json.parseToJsonElement(
            fetchText(
                "${source.baseUrl}/wp-admin/admin-ajax.php",
                source,
                referer = source.baseUrl,
                extraHeaders = mapOf("X-Requested-With" to "XMLHttpRequest"),
                postBody = body,
            ),
        ).jsonObject
        if (response["success"]?.jsonPrimitive?.contentOrNull != "true") return emptyList()
        val entries = response["data"]?.jsonArray ?: return emptyList()
        return entries.mapNotNull { entry ->
            val value = entry.jsonObject
            val title = jsonValue(value, "title").trim()
            val rawUrl = jsonValue(value, "url").trim()
            if (title.isBlank() || rawUrl.isBlank()) return@mapNotNull null
            val url = runCatching { source.resolve(rawUrl) }.getOrNull() ?: return@mapNotNull null
            DesktopNovel(
                id = url,
                sourceId = source.id,
                sourceName = source.name,
                title = title,
                url = url,
            )
        }.take(100)
    }

    private suspend fun loadFreeWebNovelChapters(
        source: DesktopNovelSource,
        novelUrl: String,
        detailDocument: org.jsoup.nodes.Document,
    ): List<DesktopNovelChapter> {
        fun parseLinks(document: org.jsoup.nodes.Document): List<DesktopNovelChapter> {
            val links = document.select("#idData li a").ifEmpty {
                document.select("ul.ul-list5:last-of-type li a").ifEmpty {
                    document.select("ul.ul-list5 li a")
                }
            }
            val unique = LinkedHashMap<String, DesktopNovelChapter>()
            links.forEach { link ->
                val raw = link.absUrl("href").ifEmpty { link.attr("href") }
                val url = runCatching { source.resolve(raw) }.getOrNull() ?: return@forEach
                if (url == novelUrl) return@forEach
                val title = link.attr("title").ifBlank { link.text().trim() }
                    .ifBlank { "Chapter ${unique.size + 1}" }
                unique.putIfAbsent(url, DesktopNovelChapter(url, title, url, unique.size))
            }
            return unique.values.toList()
        }

        val totalChapters = detailDocument.selectFirst("#indexListPage")
            ?.attr("data-total-chapters")?.toIntOrNull() ?: 0
        if (totalChapters in 1..40 || detailDocument.selectFirst("#indexListPage") == null) {
            val direct = parseLinks(detailDocument)
            if (direct.isNotEmpty()) return direct
        }

        val totalPages: Int
        val chapters = LinkedHashMap<String, DesktopNovelChapter>()
        val firstUrl = "$novelUrl?ajax=chapters&page=1&pageSize=200"
        val firstBody = fetchText(
            firstUrl,
            source,
            referer = novelUrl,
            extraHeaders = mapOf(
                "Accept" to "application/json, text/javascript, */*; q=0.01",
                "X-Requested-With" to "XMLHttpRequest",
            ),
        )
        val first = Json.parseToJsonElement(firstBody).jsonObject
        if (jsonValue(first, "code").toIntOrNull() != 200) return parseLinks(detailDocument)
        totalPages = jsonValue(first, "totalPage").toIntOrNull()?.coerceIn(1, 100) ?: 1

        fun parseFragment(html: String) {
            val fragment = Jsoup.parseBodyFragment(html, source.baseUrl)
            val anchors = fragment.select("#idData li a, ul.ul-list5 li a, li a")
            anchors.forEach { link ->
                val raw = link.absUrl("href").ifEmpty { link.attr("href") }
                val url = runCatching { source.resolve(raw) }.getOrNull() ?: return@forEach
                val title = link.attr("title").ifBlank { link.text().trim() }
                if (title.isBlank()) return@forEach
                chapters.putIfAbsent(url, DesktopNovelChapter(url, title, url, chapters.size))
            }
        }
        parseFragment(jsonValue(first, "html"))
        for (page in 2..totalPages) {
            val response = Json.parseToJsonElement(
                fetchText(
                    "$novelUrl?ajax=chapters&page=$page&pageSize=200",
                    source,
                    referer = novelUrl,
                    extraHeaders = mapOf(
                        "Accept" to "application/json, text/javascript, */*; q=0.01",
                        "X-Requested-With" to "XMLHttpRequest",
                    ),
                ),
            ).jsonObject
            parseFragment(jsonValue(response, "html"))
        }
        return chapters.values.toList().ifEmpty { parseLinks(detailDocument) }
    }

    private fun detailsRoyalRoad(
        source: DesktopNovelSource,
        novel: DesktopNovel,
        document: org.jsoup.nodes.Document,
    ): DesktopNovelDetails {
        val title = document.selectFirst("h1, .fiction-title")?.text()?.trim()
            ?.takeIf(String::isNotBlank) ?: novel.title
        val cover = document.selectFirst(".cover-art-container img, img.cover")
            ?.let { it.absUrl("src").ifBlank { it.attr("src") } }
            ?.takeIf(String::isNotBlank) ?: novel.coverUrl
        val description = document.selectFirst(".description .portlet-body")
            ?.text()?.trim()?.takeIf(String::isNotBlank) ?: novel.description
        val author = document.selectFirst("h4 a[href*='/profile/']")
            ?.text()?.trim()?.takeIf(String::isNotBlank) ?: novel.author
        val chapterRows = document.select("#chapters tbody tr")
        val chapters = chapterRows.mapIndexedNotNull { index, row ->
            val link = row.selectFirst("a[href]") ?: return@mapIndexedNotNull null
            val raw = link.absUrl("href").ifBlank { link.attr("href") }
            val chapterUrl = runCatching { source.resolve(raw) }.getOrNull()
                ?: return@mapIndexedNotNull null
            val title = link.text().trim().ifBlank { "Chapter ${index + 1}" }
            DesktopNovelChapter(chapterUrl, title, chapterUrl, index)
        }
        return DesktopNovelDetails(
            novel.copy(title = title, coverUrl = cover, description = description, author = author),
            chapters,
        )
    }

    private suspend fun detailsRanobes(
        source: DesktopNovelSource,
        novel: DesktopNovel,
        document: org.jsoup.nodes.Document,
    ): DesktopNovelDetails {
        val poster = document.selectFirst(".poster, .show-poster, .r-fullstory-poster") ?: document
        val coverRaw = poster.selectFirst("img[src]")?.absUrl("src")
            ?: poster.selectFirst("img[src]")?.attr("src").orEmpty()
        val cover = coverRaw.takeIf(String::isNotBlank)?.let {
            it.replace("/thumbs/", "/")
        } ?: novel.coverUrl
        val description = document.selectFirst(".moreless__full, #fs-info .moreless, .story, #fs-info")
            ?.text()?.trim()?.takeIf(String::isNotBlank) ?: novel.description
        val author = document.select("a[href*='/authors/'], a[href*='/author/'], a[href*='/translater/']")
            .map { it.text().trim() }.filter(String::isNotBlank).firstOrNull() ?: novel.author
        val id = Regex("/novels/(\\d+)-").find(novel.url)?.groupValues?.get(1)
        val chapterIndexUrl = id?.let { "${source.baseUrl}/chapters/$it/" }
            ?: document.selectFirst("a[href*='/chapters/']")
                ?.absUrl("href")?.takeIf(String::isNotBlank)
        val chapters = chapterIndexUrl?.let { loadRanobesChapters(source, it, document) }
            ?: parseRanobesChapterLinks(source, document)
        return DesktopNovelDetails(
            novel.copy(coverUrl = cover, description = description, author = author),
            chapters,
        )
    }

    private suspend fun loadRanobesChapters(
        source: DesktopNovelSource,
        firstPageUrl: String,
        detailDocument: org.jsoup.nodes.Document,
    ): List<DesktopNovelChapter> {
        val maxPages = RANOBES_CHAPTER_MAX_PAGES
        val firstDocument = Jsoup.parse(fetchText(firstPageUrl, source), firstPageUrl)
        val firstData = parseRanobesEmbeddedChapterData(firstDocument)
            ?: return parseRanobesChapterLinks(source, firstDocument).ifEmpty {
                parseRanobesChapterLinks(source, detailDocument)
            }
        val totalPages = jsonValue(firstData, "pages_count").toIntOrNull()?.coerceIn(1, maxPages) ?: 1
        val bookId = jsonValue(firstData, "book_id").ifBlank {
            Regex("/chapters/(\\d+)").find(firstPageUrl)?.groupValues?.get(1).orEmpty()
        }
        val orderedPages = (1..totalPages).toList()
        val raw = LinkedHashMap<String, DesktopNovelChapter>()

        fun addPage(root: JsonObject, pageNumber: Int) {
            val items = root["chapters"]?.jsonArray ?: return
            items.forEach { element ->
                val value = element.jsonObject
                val rawLink = jsonValue(value, "link").trim()
                if (rawLink.isBlank()) return@forEach
                val url = runCatching {
                    source.resolve(rawLink.replace("ranobes.top", "ranobes.net"))
                }.getOrNull() ?: return@forEach
                val title = jsonValue(value, "title").ifBlank { "Chapter ${raw.size + 1}" }
                raw.putIfAbsent(url, DesktopNovelChapter(url, title, url, raw.size))
            }
        }
        addPage(firstData, 1)
        for (page in orderedPages.drop(1)) {
            val pageUrl = "${source.baseUrl}/chapters/$bookId/page/$page/"
            val document = Jsoup.parse(fetchText(pageUrl, source), pageUrl)
            parseRanobesEmbeddedChapterData(document)?.let { addPage(it, page) }
        }
        return raw.values.toList().asReversed().mapIndexed { index, chapter ->
            chapter.copy(index = index)
        }
    }

    internal fun parseRanobesEmbeddedChapterData(document: org.jsoup.nodes.Document): JsonObject? {
        val dataElement = document.selectFirst("#chapters-data, script[id=chapters-data]")
        val dataText = dataElement?.data()?.takeIf(String::isNotBlank)
            ?: dataElement?.html()?.takeIf(String::isNotBlank)
        if (!dataText.isNullOrBlank()) {
            runCatching { Json.parseToJsonElement(dataText.trim()).jsonObject }.getOrNull()?.let { return it }
        }
        val script = document.select("script").joinToString("\n") { it.data() }
        val rawObject = Regex(
            "window\\.__DATA__\\s*=\\s*(\\{.*?\\})\\s*;",
            RegexOption.DOT_MATCHES_ALL,
        ).find(script)?.groupValues?.get(1)
        return rawObject?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
    }

    private fun parseRanobesChapterLinks(
        source: DesktopNovelSource,
        document: org.jsoup.nodes.Document,
    ): List<DesktopNovelChapter> {
        val links = document.select(
            ".cat_block a, .cat_line a, #chapters-list a, .chapters-scroll a, .chapters-list a, a.chapter-item",
        )
        val unique = LinkedHashMap<String, DesktopNovelChapter>()
        links.forEach { anchor ->
            val raw = anchor.absUrl("href").ifEmpty { anchor.attr("href") }
            val url = runCatching { source.resolve(raw.replace("ranobes.top", "ranobes.net")) }.getOrNull()
                ?: return@forEach
            val title = anchor.text().trim().ifBlank { "Chapter ${unique.size + 1}" }
            unique.putIfAbsent(url, DesktopNovelChapter(url, title, url, unique.size))
        }
        return unique.values.toList()
    }

    private suspend fun loadNovelRollChapters(
        source: DesktopNovelSource,
        novelUrl: String,
    ): List<DesktopNovelChapter> {
        val tocUrl = if (novelUrl.contains("?")) "$novelUrl&toc" else "$novelUrl?toc"
        val first = Jsoup.parse(fetchText(tocUrl, source, referer = novelUrl), tocUrl)
        val totalPages = first.select("nav[aria-label='Chapter pages'] a[href*='page=']")
            .mapNotNull { Regex("[?&]page=(\\d+)").find(it.attr("href"))?.groupValues?.get(1)?.toIntOrNull() }
            .maxOrNull()?.coerceIn(1, 100) ?: 1
        val rows = LinkedHashMap<String, DesktopNovelChapter>()

        fun parseRows(document: org.jsoup.nodes.Document) {
            val chapterRows = document.select(
                "ul#chapters_list li.list-row[data-chapter-slug], li.list-row[data-chapter-slug]",
            ).ifEmpty {
                document.select("ul#chapters_list li a[href*='/chapter-']").mapNotNull { it.parent() }
            }
            chapterRows.forEach { row ->
                val link = row.selectFirst("a[href*='/chapter-']") ?: return@forEach
                val title = link.selectFirst("span")?.text()?.trim().orEmpty()
                    .ifBlank { link.attr("title").ifBlank { link.text().trim() } }
                if (title.isBlank()) return@forEach
                val rawUrl = link.absUrl("href").ifEmpty { link.attr("href") }
                val chapterUrl = runCatching { source.resolve(rawUrl) }.getOrNull() ?: return@forEach
                rows.putIfAbsent(
                    chapterUrl,
                    DesktopNovelChapter(chapterUrl, title, chapterUrl, rows.size),
                )
            }
        }

        parseRows(first)
        for (page in 2..totalPages) {
            val url = "$tocUrl&page=$page"
            parseRows(Jsoup.parse(fetchText(url, source, referer = novelUrl), url))
        }
        return rows.values.toList().asReversed().mapIndexed { index, chapter ->
            chapter.copy(index = index)
        }
    }

    internal fun parseKatNovelsChapterRows(
        source: DesktopNovelSource,
        html: String,
    ): List<DesktopNovelChapter> {
        val fragment = Jsoup.parseBodyFragment(html, source.baseUrl)
        return fragment.select("li.wp-novel-chapter").mapNotNull { row ->
            val link = row.selectFirst("a[href]") ?: return@mapNotNull null
            val title = link.text().trim()
            if (title.isBlank()) return@mapNotNull null
            val href = link.absUrl("href").ifEmpty { link.attr("href") }
            val url = runCatching { source.resolve(href) }.getOrNull() ?: return@mapNotNull null
            val coinText = row.selectFirst(".coin")?.text()
            val locked = row.hasClass("premium-block") ||
                (coinText != null && !coinText.contains("free", ignoreCase = true))
            DesktopNovelChapter(url, title, url, 0, locked)
        }.distinctBy { it.id }.mapIndexed { index, chapter -> chapter.copy(index = index) }
    }

    private suspend fun loadKatNovelsChapters(
        source: DesktopNovelSource,
        novelUrl: String,
    ): List<DesktopNovelChapter> {
        val cleanUrl = novelUrl.trimEnd('/')
        val firstHtml = fetchText(
            "$cleanUrl/ajax/chapters/?t=1",
            source,
            referer = novelUrl,
            extraHeaders = mapOf("X-Requested-With" to "XMLHttpRequest"),
            postBody = FormBody.Builder().build(),
        )
        if (firstHtml.isBlank()) return emptyList()
        val first = Jsoup.parseBodyFragment(firstHtml, source.baseUrl)
        val totalPages = first.select(".pagination span.page a[data-page]")
            .mapNotNull { it.attr("data-page").toIntOrNull() }
            .maxOrNull()?.coerceIn(1, 100) ?: 1
        val raw = LinkedHashMap<String, DesktopNovelChapter>()

        fun parseRows(fragment: org.jsoup.nodes.Document) {
            parseKatNovelsChapterRows(source, fragment.body().html()).forEach { chapter ->
                raw.putIfAbsent(
                    chapter.id,
                    chapter.copy(index = raw.size),
                )
            }
        }
        parseRows(first)
        for (page in 2..totalPages) {
            val html = fetchText(
                "$cleanUrl/ajax/chapters/?t=$page",
                source,
                referer = novelUrl,
                extraHeaders = mapOf("X-Requested-With" to "XMLHttpRequest"),
                postBody = FormBody.Builder().build(),
            )
            parseRows(Jsoup.parseBodyFragment(html, source.baseUrl))
        }
        return raw.values.toList().asReversed().mapIndexed { index, chapter ->
            chapter.copy(index = index)
        }
    }

    suspend fun filterOptions(sourceId: String): DesktopNovelFilterOptions {
        if (sourceId != "lnori") return DesktopNovelFilterOptions()
        val source = source(sourceId)
        val catalog = loadLnoriCatalog(source)
        return DesktopNovelFilterOptions(
            availableTags = catalog.flatMap { it.tags }
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter(String::isNotBlank)
                .distinct()
                .sorted(),
        )
    }

    private suspend fun searchLnori(
        source: DesktopNovelSource,
        query: String,
        page: Int,
        options: DesktopNovelSearchOptions,
    ): List<DesktopNovel> = filterLnoriCatalog(loadLnoriCatalog(source), query, page, options)

    private suspend fun loadLnoriCatalog(source: DesktopNovelSource): List<DesktopNovel> =
        lnoriCacheMutex.withLock {
            val cached = lnoriCache
            if (cached != null && System.currentTimeMillis() - cached.first < LNORI_CACHE_TTL_MS) {
                cached.second
            } else {
                val document = Jsoup.parse(fetchText("${source.baseUrl}/library", source), source.baseUrl)
                val fresh = parseLnoriCatalogDocument(source, document)
                lnoriCache = System.currentTimeMillis() to fresh
                fresh
            }
        }

    internal fun filterLnoriCatalog(
        catalog: List<DesktopNovel>,
        query: String,
        page: Int,
        options: DesktopNovelSearchOptions = DesktopNovelSearchOptions(),
    ): List<DesktopNovel> {
        val normalizedQuery = query.trim()
        val filtered = catalog.filter { novel ->
            val matchesQuery = normalizedQuery.isBlank() ||
                novel.title.contains(normalizedQuery, ignoreCase = true) ||
                novel.author.orEmpty().contains(normalizedQuery, ignoreCase = true)
            val tags = novel.tags.map { it.trim().lowercase(Locale.ROOT) }.toSet()
            val includesTags = options.includeTags.all { it.trim().lowercase(Locale.ROOT) in tags }
            val excludesTags = options.excludeTags.none { it.trim().lowercase(Locale.ROOT) in tags }
            matchesQuery && includesTags && excludesTags
        }
        val normalized = normalizedQuery.lowercase(Locale.ROOT)
        val titleOrder = compareBy<DesktopNovel> { it.title.lowercase(Locale.ROOT) }
            .thenBy { it.id }
        val ordered = when (options.sortOrder) {
            DesktopNovelSortOrder.NEWEST -> filtered.sortedWith(
                compareByDescending<DesktopNovel> { it.publishedYear ?: 0 }
                    .thenByDescending { it.sourceRelevance ?: 0 }
                    .then(titleOrder),
            )
            DesktopNovelSortOrder.ALPHABETICAL -> filtered.sortedWith(titleOrder)
            DesktopNovelSortOrder.POPULARITY -> filtered.sortedWith(
                compareByDescending<DesktopNovel> { it.sourceRelevance ?: 0 }
                    .then(titleOrder),
            )
            DesktopNovelSortOrder.RELEVANCE -> if (normalized.isBlank()) {
                filtered.sortedWith(compareByDescending<DesktopNovel> { it.sourceRelevance ?: 0 }.then(titleOrder))
            } else {
                filtered.sortedWith(
                    compareByDescending<DesktopNovel> { it.title.equals(normalized, ignoreCase = true) }
                        .thenByDescending { it.title.startsWith(normalized, ignoreCase = true) }
                        .thenByDescending { it.sourceRelevance ?: 0 }
                        .then(titleOrder),
                )
            }
        }
        val pageSize = 100
        val start = (page.coerceAtLeast(1) - 1) * pageSize
        return ordered.drop(start).take(pageSize)
    }

    internal fun parseLnoriCatalogHtml(source: DesktopNovelSource, html: String): List<DesktopNovel> =
        parseLnoriCatalogDocument(source, Jsoup.parse(html, source.baseUrl))

    private fun parseLnoriCatalogDocument(
        source: DesktopNovelSource,
        document: org.jsoup.nodes.Document,
    ): List<DesktopNovel> = document.select("article.card").mapNotNull { card ->
        val title = card.attr("data-t").trim().ifBlank {
            card.selectFirst(".card-title, h2, h3")?.text()?.trim().orEmpty()
        }
        if (title.isBlank()) return@mapNotNull null
        val link = card.selectFirst("a[href*='/series/']") ?: card.selectFirst("a[href]")
            ?: return@mapNotNull null
        val rawUrl = link.absUrl("href").ifBlank { link.attr("href") }
        val url = runCatching { source.resolve(rawUrl) }.getOrNull() ?: return@mapNotNull null
        val author = card.attr("data-a").trim().ifBlank {
            card.selectFirst(".popup-author")?.text()?.substringBefore('(')?.trim().orEmpty()
        }
        val tags = card.attr("data-tags").split(',')
            .map(String::trim).filter(String::isNotBlank)
            .map { it.lowercase(Locale.ROOT) }
        val image = card.selectFirst("img")
        val coverRaw = image?.absUrl("data-src").orEmpty()
            .ifBlank { image?.absUrl("src").orEmpty() }
            .ifBlank { image?.attr("data-src").orEmpty() }
            .ifBlank { image?.attr("src").orEmpty() }
        val cover = coverRaw.takeIf(String::isNotBlank)
            ?.let { runCatching { source.resolve(it) }.getOrNull() }
        DesktopNovel(
            id = url,
            sourceId = source.id,
            sourceName = source.name,
            title = title,
            url = url,
            coverUrl = cover,
            description = card.selectFirst(".popup-description")?.text()?.trim()
                ?.takeIf(String::isNotBlank),
            author = author.takeIf(String::isNotBlank),
            tags = tags,
            publishedYear = card.attr("data-d").toIntOrNull(),
            volumeCount = card.attr("data-v").toIntOrNull(),
            sourceRelevance = card.attr("data-rel").toIntOrNull(),
        )
    }

    internal fun parseLnoriChapterHtml(
        source: DesktopNovelSource,
        seriesUrl: String,
        html: String,
    ): List<DesktopNovelChapter> =
        parseLnoriChapters(source, seriesUrl, Jsoup.parse(html, seriesUrl))

    private suspend fun detailsLnori(
        source: DesktopNovelSource,
        novel: DesktopNovel,
    ): DesktopNovelDetails {
        val url = source.resolve(novel.url)
        val document = Jsoup.parse(fetchText(url, source), url)
        val title = document.selectFirst("h1.series-title, h1")?.text()?.trim()
            ?.takeIf(String::isNotBlank) ?: novel.title
        val cover = document.selectFirst(".series-cover img, figure img, img")
            ?.let { it.absUrl("src").ifBlank { it.absUrl("data-src") } }
            ?.takeIf(String::isNotBlank)
            ?.let { runCatching { source.resolve(it) }.getOrNull() } ?: novel.coverUrl
        val description = document.selectFirst(".series-synopsis, .series-description, p.synopsis, p.description")
            ?.text()?.trim()?.takeIf(String::isNotBlank) ?: novel.description
        val author = document.selectFirst(".series-author a, .series-author")
            ?.text()?.trim()?.takeIf(String::isNotBlank) ?: novel.author
        return DesktopNovelDetails(
            novel.copy(title = title, coverUrl = cover, description = description, author = author),
            parseLnoriChapters(source, url, document),
        )
    }

    internal fun parseLnoriChapters(
        source: DesktopNovelSource,
        seriesUrl: String,
        document: org.jsoup.nodes.Document,
    ): List<DesktopNovelChapter> {
        for (script in document.select("script[type='application/ld+json']")) {
            val raw = script.data().trim()
            if (!raw.contains("hasPart") && !raw.contains("Book")) continue
            val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: continue
            val parts = when (val part = root["hasPart"]) {
                is kotlinx.serialization.json.JsonArray -> part.toList()
                is JsonObject -> listOf(part)
                else -> emptyList()
            }
            val jsonChapters = parts.mapIndexedNotNull { index, element ->
                val value = element as? JsonObject ?: return@mapIndexedNotNull null
                val rawUrl = jsonValue(value, "url").trim()
                val chapterUrl = runCatching { source.resolve(rawUrl) }.getOrNull()
                    ?: return@mapIndexedNotNull null
                val name = jsonValue(value, "name").ifBlank { "Volume ${index + 1}" }
                val position = jsonValue(value, "position").toIntOrNull() ?: index + 1
                DesktopNovelChapter(chapterUrl, name, chapterUrl, position - 1)
            }
            if (jsonChapters.isNotEmpty()) return jsonChapters
        }
        val volumeCards = document.select(".vol-grid article.card, section.vol-grid article.card")
        val cards = volumeCards.mapIndexedNotNull { index, card ->
            val link = card.selectFirst("a[href*='/book/']") ?: return@mapIndexedNotNull null
            val rawUrl = link.absUrl("href").ifBlank { link.attr("href") }
            val chapterUrl = runCatching { source.resolve(rawUrl) }.getOrNull()
                ?: return@mapIndexedNotNull null
            val title = card.selectFirst(".card-title, h2, h3")?.text()?.trim()
                ?.takeIf(String::isNotBlank)
                ?: link.attr("aria-label").trim().ifBlank { "Volume ${index + 1}" }
            DesktopNovelChapter(chapterUrl, title, chapterUrl, index)
        }
        if (cards.isNotEmpty()) return cards
        val unique = LinkedHashMap<String, DesktopNovelChapter>()
        document.select("a[href*='/book/']").forEach { link ->
            val rawUrl = link.absUrl("href").ifBlank { link.attr("href") }
            val chapterUrl = runCatching { source.resolve(rawUrl) }.getOrNull() ?: return@forEach
            if (unique.containsKey(chapterUrl)) return@forEach
            val title = link.text().trim().takeIf(String::isNotBlank)
                ?: link.attr("aria-label").trim().ifBlank { "Volume ${unique.size + 1}" }
            unique[chapterUrl] = DesktopNovelChapter(chapterUrl, title, chapterUrl, unique.size)
        }
        if (unique.isEmpty()) {
            unique[seriesUrl] = DesktopNovelChapter(seriesUrl, "Complete Volume", seriesUrl, 0)
        }
        return unique.values.toList()
    }

    private suspend fun searchLuNovel(
        source: DesktopNovelSource,
        query: String,
        page: Int,
    ): List<DesktopNovel> {
        val responseUrl = if (query.isNotBlank()) {
            val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8)
            "$LUNOVEL_API_BASE/search?q=$encoded&type=all&page=${page.coerceAtLeast(1)}&limit=20"
        } else {
            "$LUNOVEL_API_BASE/novels?page=${page.coerceAtLeast(1)}&limit=20&sort=updated"
        }
        val root = Json.parseToJsonElement(fetchText(responseUrl, source)).jsonObject
        val items = root["data"]?.jsonArray ?: root["novels"]?.jsonArray ?: return emptyList()
        return items.mapNotNull { item ->
            val value = item.jsonObject
            if (jsonValue(value, "_type").isNotBlank() &&
                jsonValue(value, "_type") != "novel" &&
                value["chapterCount"] == null
            ) return@mapNotNull null
            parseLuNovelItem(source, value)
        }
    }

    private suspend fun detailsLuNovel(
        source: DesktopNovelSource,
        novel: DesktopNovel,
    ): DesktopNovelDetails {
        val slug = novel.url.substringAfterLast("/novel/").trimEnd('/').substringBefore('/')
            .ifBlank { novel.id }
        val response = Json.parseToJsonElement(
            fetchText("$LUNOVEL_API_BASE/novels/$slug", source),
        ).jsonObject
        val parsed = parseLuNovelItem(source, response)?.copy(url = novel.url) ?: novel
        return DesktopNovelDetails(
            parsed.copy(
                title = jsonValue(response, "title").ifBlank { parsed.title },
                author = jsonValue(response, "author").ifBlank { parsed.author },
                description = jsonValue(response, "synopsis").ifBlank {
                    jsonValue(response, "description")
                }.ifBlank { parsed.description },
            ),
            loadLuNovelChapters(source, slug),
        )
    }

    internal fun parseLuNovelItem(source: DesktopNovelSource, value: JsonObject): DesktopNovel? {
        val id = jsonValue(value, "id")
        val slug = jsonValue(value, "slug").ifBlank { id }
        val title = jsonValue(value, "title")
        if (slug.isBlank() || title.isBlank()) return null
        val url = source.resolve("${source.baseUrl}/novel/$slug")
        val rawCover = jsonValue(value, "coverUrl")
        val author = jsonValue(value, "authorName").ifBlank { jsonValue(value, "author") }
        val description = jsonValue(value, "description").ifBlank { jsonValue(value, "synopsis") }
        return DesktopNovel(
            id = slug,
            sourceId = source.id,
            sourceName = source.name,
            title = title,
            url = url,
            coverUrl = rawCover.takeIf(String::isNotBlank)?.let(::resolveLuNovelCover),
            description = description.takeIf(String::isNotBlank),
            author = author.takeIf(String::isNotBlank),
        )
    }

    private suspend fun loadLuNovelChapters(
        source: DesktopNovelSource,
        slug: String,
    ): List<DesktopNovelChapter> {
        val chapters = LinkedHashMap<String, DesktopNovelChapter>()
        var page = 1
        var totalPages = 1
        while (page <= totalPages && page <= 100) {
            val response = Json.parseToJsonElement(
                fetchText(
                    "$LUNOVEL_API_BASE/novels/$slug/chapters?page=$page&limit=100&sort=oldest",
                    source,
                ),
            ).jsonObject
            totalPages = jsonValue(response, "totalPages").toIntOrNull()?.coerceIn(1, 100) ?: 1
            val items = response["data"]?.jsonArray ?: break
            if (items.isEmpty()) break
            items.forEach { item ->
                val value = item.jsonObject
                val id = jsonValue(value, "id").ifBlank { return@forEach }
                val number = jsonValue(value, "chapterNumber").toDoubleOrNull()
                val title = jsonValue(value, "title").ifBlank {
                    "Chapter " + (number?.toString() ?: (chapters.size + 1).toString())
                }
                val url = source.resolve("${source.baseUrl}/novel/$slug/chapters/$id")
                chapters.putIfAbsent(id, DesktopNovelChapter(id, title, url, chapters.size))
            }
            page++
        }
        return chapters.values.toList()
    }

    private fun resolveLuNovelCover(raw: String): String? {
        val uri = runCatching { URI(raw.takeIf { it.startsWith("http") } ?: "https://img.lunovel.me/" + raw.trimStart('/')) }
            .getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            !uri.host.equals(LUNOVEL_IMAGE_HOST, ignoreCase = true)
        ) return null
        return uri.toString()
    }

    private fun escapeHtml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    private suspend fun searchLncrawler(
        source: DesktopNovelSource,
        query: String,
        page: Int,
    ): List<DesktopNovel> {
        val encodedQuery = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8)
        val url = buildString {
            append("https://api.lncrawler.monster/novels/search/?")
            if (query.isNotBlank()) append("query=").append(encodedQuery).append("&")
            append("sort_by=views&sort_order=desc&page=").append(page.coerceAtLeast(1))
            append("&page_size=20")
        }
        val root = try {
            Json.parseToJsonElement(fetchText(url, source)).jsonObject
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (_: Throwable) {
            return searchLncrawlerSitemap(source, page)
        }
        val results = root["results"]?.jsonArray ?: return emptyList()
        return results.mapNotNull { item ->
            val value = item.jsonObject
            val preferred = value["suggested_source"]?.jsonObject
                ?: value["prefered_source"]?.jsonObject
            val slug = jsonValue(value, "slug").trim()
            if (slug.isBlank()) return@mapNotNull null
            val title = jsonValue(preferred ?: value, "title").ifBlank { slug.toDisplayTitle() }
            val cover = jsonValue(preferred ?: value, "cover_min_url")
                .ifBlank { jsonValue(preferred ?: value, "cover_url") }
                .ifBlank { jsonValue(value, "cover_url") }
            val apiSource = jsonValue(preferred, "source_slug")
            val apiSourceName = jsonValue(preferred ?: JsonObject(emptyMap()), "source_name")
            DesktopNovel(
                id = slug,
                sourceId = source.id,
                sourceName = source.name,
                title = title,
                url = source.resolve("${source.baseUrl}/novels/$slug/"),
                coverUrl = cover.takeIf { it.isNotBlank() }?.let {
                    runCatching { source.resolve(it) }.getOrNull()
                },
                author = (preferred ?: value)["authors"]?.jsonArray?.firstOrNull()
                    ?.jsonPrimitive?.contentOrNull,
                apiSourceSlug = apiSource.takeIf { it.isNotBlank() },
                apiSourceName = apiSourceName.takeIf { it.isNotBlank() },
            )
        }.take(100)
    }

    private suspend fun searchLncrawlerSitemap(
        source: DesktopNovelSource,
        page: Int,
    ): List<DesktopNovel> {
        val pageSize = 20
        val sitemapPageSize = 1_000
        val offset = (page.coerceAtLeast(1) - 1) * pageSize
        val sitemapPage = (offset / sitemapPageSize) + 1
        val sitemapUrl = if (sitemapPage == 1) {
            "${source.baseUrl}/sitemap-novels.xml"
        } else {
            "${source.baseUrl}/sitemap-novels.xml?p=$sitemapPage"
        }
        val document = Jsoup.parse(
            fetchText(sitemapUrl, source),
            "",
            org.jsoup.parser.Parser.xmlParser(),
        )
        return document.select("url loc")
            .map { it.text().trim() }
            .filter(String::isNotBlank)
            .drop(offset % sitemapPageSize)
            .take(pageSize)
            .mapNotNull { rawUrl ->
                val url = runCatching { source.resolve(rawUrl) }.getOrNull() ?: return@mapNotNull null
                val slug = url.trimEnd('/').substringAfterLast('/')
                if (slug.isBlank()) return@mapNotNull null
                DesktopNovel(
                    id = slug,
                    sourceId = source.id,
                    sourceName = source.name,
                    title = slug.toDisplayTitle(),
                    url = url,
                )
            }
    }

    private suspend fun detailsLncrawler(source: DesktopNovelSource, novel: DesktopNovel): DesktopNovelDetails {
        val slug = novel.id.ifBlank { novel.url.trimEnd('/').substringAfterLast('/') }
        val baseResponse = Json.parseToJsonElement(
            fetchText("https://api.lncrawler.monster/novels/$slug/", source),
        ).jsonObject
        val preferred = baseResponse["suggested_source"]?.jsonObject
            ?: baseResponse["prefered_source"]?.jsonObject
        val availableSources = baseResponse["sources"]?.jsonArray.orEmpty().mapNotNull { it.jsonObject }
        val englishSource = availableSources.firstOrNull {
            jsonValue(it, "language").equals("en", ignoreCase = true)
        }
        val sourceSlug = novel.apiSourceSlug?.takeIf { it.isNotBlank() }
            ?: jsonValue(preferred ?: JsonObject(emptyMap()), "source_slug").takeIf { it.isNotBlank() }
            ?: jsonValue(englishSource ?: JsonObject(emptyMap()), "source_slug").takeIf { it.isNotBlank() }
            ?: availableSources.firstOrNull()?.let { jsonValue(it, "source_slug") }?.takeIf { it.isNotBlank() }
            ?: throw IOException("LNCrawler has no usable source for this novel.")
        val sourceResponse = Json.parseToJsonElement(
            fetchText("https://api.lncrawler.monster/novels/$slug/$sourceSlug/", source),
        ).jsonObject
        val synopsis = jsonValue(sourceResponse, "synopsis").takeIf { it.isNotBlank() }
        val cover = jsonValue(sourceResponse, "cover_url").ifBlank {
            jsonValue(sourceResponse, "cover_min_url")
        }.ifBlank {
            jsonValue(preferred ?: JsonObject(emptyMap()), "cover_url")
        }.ifBlank {
            jsonValue(preferred ?: JsonObject(emptyMap()), "cover_min_url")
        }
        val authors = sourceResponse["authors"]?.jsonArray?.mapNotNull {
            it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotBlank)
        }.orEmpty()
        val selectedSourceName = jsonValue(sourceResponse, "source_name")
            .ifBlank { novel.apiSourceName.orEmpty() }
            .ifBlank { jsonValue(preferred ?: JsonObject(emptyMap()), "source_name") }
            .ifBlank { sourceSlug }
        val updatedNovel = novel.copy(
            title = jsonValue(baseResponse, "title").ifBlank { jsonValue(sourceResponse, "title") }.ifBlank { novel.title },
            coverUrl = cover.takeIf { it.isNotBlank() }?.let { runCatching { source.resolve(it) }.getOrNull() }
                ?: novel.coverUrl,
            description = synopsis,
            author = authors.firstOrNull() ?: novel.author,
            apiSourceSlug = sourceSlug,
            apiSourceName = selectedSourceName,
        )
        val chapters = loadLncrawlerChapters(source, slug, sourceSlug, selectedSourceName)
        return DesktopNovelDetails(updatedNovel, chapters)
    }

    private suspend fun loadLncrawlerChapters(
        source: DesktopNovelSource,
        novelSlug: String,
        sourceSlug: String,
        sourceName: String,
    ): List<DesktopNovelChapter> {
        val api = "https://api.lncrawler.monster/novels/$novelSlug/$sourceSlug/chapters/"
        val result = LinkedHashMap<String, DesktopNovelChapter>()
        var page = 1
        var totalPages = 1
        while (page <= totalPages && page <= 100) {
            val response = Json.parseToJsonElement(
                fetchText("$api?page=$page&page_size=500", source),
            ).jsonObject
            totalPages = jsonValue(response, "total_pages").toIntOrNull()?.coerceAtLeast(1) ?: 1
            val items = response["chapters"]?.jsonArray ?: break
            if (items.isEmpty()) break
            items.forEach { item ->
                val value = item.jsonObject
                val id = jsonValue(value, "chapter_id").ifBlank {
                    jsonValue(value, "id")
                }
                if (id.isBlank()) return@forEach
                val title = jsonValue(value, "title").ifBlank {
                    jsonValue(value, "display_title")
                }.ifBlank { "Chapter $id" }
                val url = "$api".removeSuffix("/") + "/chapter/$id/"
                result.putIfAbsent(id, DesktopNovelChapter(id, title, url, result.size))
            }
            page++
        }
        if (result.isEmpty() && sourceName.isNotBlank()) {
            throw IOException("LNCrawler returned no chapters for the selected translation: $sourceName.")
        }
        return result.values.toList()
    }

    private fun String.toDisplayTitle(): String = split('-').filter(String::isNotBlank).joinToString(" ") {
        it.replaceFirstChar { char -> if (char.isLowerCase()) char.titlecase() else char.toString() }
    }

    internal fun parseScrollerSearch(source: DesktopNovelSource, body: String): List<DesktopNovel> {
        val root = Json.parseToJsonElement(body).jsonObject
        val items = root["items"]?.jsonArray ?: return emptyList()
        return items.mapNotNull { item -> parseScrollerNovel(source, item.jsonObject) }
    }

    private fun parseScrollerNovel(source: DesktopNovelSource, value: JsonObject): DesktopNovel? {
        val title = jsonValue(value, "title").trim()
        val slug = jsonValue(value, "slug").ifBlank { jsonValue(value, "id") }
        val id = jsonValue(value, "id").ifBlank { slug }
        if (title.isBlank() || slug.isBlank() || id.isBlank()) return null
        val href = jsonValue(value, "url").ifBlank { "${source.baseUrl}/novel/$slug" }
        val coverFile = jsonValue(value, "cover_file")
        val cover = jsonValue(value, "cover_url").ifBlank {
            coverFile.takeIf { it.isNotBlank() }?.let { "${source.baseUrl}/static/$it" }.orEmpty()
        }
        val authors = value["authors"]?.jsonArray?.mapNotNull {
            it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotBlank)
        }.orEmpty()
        return DesktopNovel(
            id = id,
            sourceId = source.id,
            sourceName = source.name,
            title = title,
            url = source.resolve(href),
            coverUrl = cover.takeIf { it.isNotBlank() }?.let { runCatching { source.resolve(it) }.getOrNull() },
            description = jsonValue(value, "synopsis").takeIf { it.isNotBlank() },
            author = authors.firstOrNull(),
        )
    }

    private suspend fun loadScrollerChapters(source: DesktopNovelSource, novelId: String): List<DesktopNovelChapter> {
        val limit = 5_000
        val maxChapters = 50_000
        val result = LinkedHashMap<String, DesktopNovelChapter>()
        var offset = 0
        var reportedTotal = Int.MAX_VALUE
        while (offset < maxChapters && offset < reportedTotal) {
            val response = Json.parseToJsonElement(
                fetchText(
                    "${source.baseUrl}/api/novel/$novelId/chapters?limit=$limit&offset=$offset",
                    source,
                ),
            ).jsonObject
            val items = response["items"]?.jsonArray ?: break
            if (items.isEmpty()) break
            reportedTotal = jsonValue(response, "total").toIntOrNull() ?: Int.MAX_VALUE
            items.forEach { item ->
                val value = item.jsonObject
                val id = jsonValue(value, "id").ifBlank { return@forEach }
                val title = jsonValue(value, "title").ifBlank {
                    "Chapter " + jsonValue(value, "serial").ifBlank { (result.size + 1).toString() }
                }
                val url = source.resolve("${source.baseUrl}/read/$id")
                result.putIfAbsent(id, DesktopNovelChapter(id, title, url, result.size))
            }
            offset += items.size
            if (items.size < limit) break
        }
        return result.values.toList()
    }

    private fun jsonValue(value: JsonObject?, key: String): String =
        value?.get(key)?.jsonPrimitive?.contentOrNull.orEmpty()

    private fun source(id: String): DesktopNovelSource =
        sources.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Unknown light novel source: $id")

    companion object {
        private const val LNCRAWLER_API_HOST = "api.lncrawler.monster"
        private const val LUNOVEL_API_BASE = "https://api.lunovel.me/api/v1"
        private const val LUNOVEL_IMAGE_HOST = "img.lunovel.me"
        private const val RANOBES_CHAPTER_MAX_PAGES = 50
        private const val LNORI_CACHE_TTL_MS = 60L * 60L * 1000L
        private const val MAX_RESPONSE_BYTES = 16L * 1024L * 1024L
        private const val MAX_CHAPTER_HTML_CHARS = 8_000_000
        private const val MAX_CHAPTER_TEXT_CHARS = 4_000_000
        private const val USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Safari/537.36"
    }
}

internal object DesktopNovelCatalog {
    val sources = listOf(
        DesktopNovelSource("freewebnovel", "FreeWebNovel", "https://freewebnovel.com", "div.li-row", "h3.tit a, .tit a", "div.pic img, .pic img", ".desc, .inner", "a[href*='/author/']", "#idData li a, ul.ul-list5 li a", "#article, div#article"),
        DesktopNovelSource("lnori", "Lnori", "https://lnori.com", "article.card", ".card-title, h2, h3", "img", ".popup-description, .series-synopsis", ".popup-author, .series-author", "a[href*='/book/']", "article.content-body, article.reader-content"),
        DesktopNovelSource("royalroad", "Royal Road", "https://www.royalroad.com", ".fiction-list-item", "h2.fiction-title a", "img", ".fiction-description, .description", "span.author, a[href*='/profile/']", "#chapters tbody tr a[href]", ".chapter-content"),
        DesktopNovelSource("scribblehub", "Scribble Hub", "https://www.scribblehub.com", ".search_main_box", ".search_title a", ".search_img img", ".search_body, .wi_fic_desc", "span[title='Author'] a, .auth_name_fic", ".toc_ol li a.toc_a, .toc_ol li a, .wi_fic_table.toc a", "#chp_raw, .chp_raw"),
        DesktopNovelSource("ranobes", "Ranobes", "https://ranobes.net", ".rank-story, article.story, .shortstory, .story_line", "h3.title a, .title a, h2 a, a[href]", "img[src]", ".story, .description, .moreless__full", "a[href*='/authors/'], a[href*='/author/']", ".cat_block a, .cat_line a, #chapters-list a, .chapters-list a, a.chapter-item", "#article, #arrticle, .entry-content"),
        DesktopNovelSource("wuxiaworld", "Wuxiaworld", "https://www.wuxiaworld.com", "div[class*='grid'] > div, .grid > div", "a[href*='/novel/'], h3, h4, strong", "img[src*='covers'], img", ".synopsis, .description, div[class*='synopsis']", "span[class*='author'], div[class*='author']", "a[href*='/chapter/'], a[href*='chapter-'], a[href*='snd-']", ".chapter-body, .fr-view, .chapter-content, #chapter-content"),
        DesktopNovelSource("lncrawler", "LNCrawler", "https://lncrawler.monster", "article, .novel-item, .book-item", "h2 a, h3 a, a[href*='/novel/']", "img[src]", ".description, .summary", ".author", "a[href*='chapter']", ".chapter-content, .reader-content, article"),
        DesktopNovelSource("novelroll", "NovelRoll", "https://novelroll.com", "section.flex.relative.flex-col, div.card, a[data-card-link-type='poster']", "a[data-card-link-type='title'], h3 a, a[title]", "img[src*='posters'], img", "div.prose, p", ".author", "ul#chapters_list li.list-row a[href*='/chapter-'], a[href*='/chapter-']", "article.prose, article.chapter-section"),
        DesktopNovelSource("lightnovelworld", "Light Novel World", "https://lightnovelworld.net", "article.maindet, .listupd article", "h2[itemprop=headline] a, h2 a, a.tip", ".mdthumb img, img.ts-post-image, img", ".contexcerpt p, .contexcerpt, .entry-content", ".serl", ".eplister ul li a, .eplisterfull ul li a, #chapterlist li a", ".epcontent.entry-content, .epcontent"),
        DesktopNovelSource("novelnuku", "NovelNuku", "https://novelnuku.com", "article.maindet, .listupd article", "h2[itemprop=headline] a, h2 a, a.tip", ".mdthumb img, img.ts-post-image, img", ".contexcerpt p, .contexcerpt, .entry-content", ".serl", ".eplister ul li a, .eplisterfull ul li a, #chapterlist li a", ".epcontent.entry-content, .epcontent"),
        DesktopNovelSource("lunovel", "LuNovel", "https://lunovel.me", "article", "h3 a, a[href^='/novel/']", "img", "p, .synopsis", "a[href*='/author/']", "a[href*='/chapters/']", "article, #article"),
        DesktopNovelSource("scrollerspub", "ScrollersPub", "https://www.scrollerspub.com", "article, .novel-card", "a[href*='/novel/'], h2 a, h3 a", "img", ".synopsis, .description", ".author", "a[href*='chapter']", "article, #chapter-content"),
        DesktopNovelSource("katnovels", "KatNovels", "https://www.katnovels.com", ".search-lists .novel__item, .novel__item", ".post-title h2 a, .post-title a", ".novel__thumb img, .novel__thumb_item img, img", ".novel-excerpt, .summary__content", ".author-content", ".wp-novel-chapter a[href], a[href*='/chapter/']", "#cr-reading-content, .reading-content, article.cr-content-area"),
    )
}
