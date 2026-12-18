package io.github.landwarderer.futon.desktop.novel

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * JVM-only Wuxiaworld gRPC-Web client.
 *
 * The wire reader is deliberately small and bounds every frame, field and response so that
 * malformed server data cannot allocate unbounded buffers. No Android or protobuf runtime is used.
 */
internal class DesktopWuxiaworldClient(
    private val httpClient: OkHttpClient,
    private val source: DesktopNovelSource,
) {
    private val catalogMutex = Mutex()
    private var cachedCatalog: List<DesktopNovel>? = null

    suspend fun search(query: String, page: Int): List<DesktopNovel> {
        val safePage = page.coerceAtLeast(1)
        return try {
            if (query.isNotBlank()) {
                val first = callGrpc(
                    "wuxiaworld.api.v2.Novels/SearchNovels",
                    buildSearchRequest(query.trim(), sortType = 1, sortDirection = 1, count = 100),
                ) ?: return searchHtml(query, safePage)
                val (firstBatch, firstCursor) = parseSearchResponse(first)
                val all = firstBatch.toMutableList()
                var cursor = firstCursor
                var pages = 1
                while (all.size >= 100 && cursor != null && pages < MAX_SEARCH_PAGES) {
                    val nextResponse = callGrpc(
                        "wuxiaworld.api.v2.Novels/SearchNovels",
                        buildSearchRequest(query.trim(), 1, 1, 100, cursor),
                    ) ?: break
                    val (batch, nextCursor) = parseSearchResponse(nextResponse)
                    if (batch.isEmpty() || nextCursor == cursor) break
                    all += batch
                    cursor = nextCursor
                    pages++
                }
                all.distinctBy { it.id }.drop((safePage - 1) * PAGE_SIZE).take(PAGE_SIZE)
            } else {
                val novels = catalogMutex.withLock {
                    cachedCatalog ?: fetchAllNovels().also { if (it.isNotEmpty()) cachedCatalog = it }
                }
                novels.drop((safePage - 1) * PAGE_SIZE).take(PAGE_SIZE).ifEmpty {
                    searchHtml(query, safePage)
                }
            }
        } catch (_: Exception) {
            searchHtml(query, safePage)
        }
    }

    suspend fun details(novel: DesktopNovel): DesktopNovelDetails {
        val slug = novel.url.substringAfterLast("/novel/").trimEnd('/').substringBefore('/')
        val html = fetchText(novel.url)
        val document = Jsoup.parse(html, novel.url)
        val item = extractReactQuery(html)?.let { findNovelItem(it, slug) }
        val fromJson = item?.let(::parseNovelJson)
        val fromGrpc = if (fromJson == null) fetchNovel(slug) else null
        val title = fromJson?.title ?: fromGrpc?.title
            ?: document.selectFirst("h1, h2.font-bold")?.text()?.trim()?.takeIf { it != "Ongoing" }
            ?: novel.title
        val cover = fromJson?.coverUrl ?: fromGrpc?.coverUrl
            ?: document.selectFirst("img[src*='covers'], img.cover")?.absUrl("src")
            ?: novel.coverUrl
        val description = fromJson?.description ?: fromGrpc?.description
            ?: document.selectFirst(".synopsis, .description, div[class*=synopsis]")?.text()?.trim()
            ?: novel.description
        val author = fromJson?.author ?: fromGrpc?.author
            ?: document.selectFirst("span[class*=author], div[class*=author]")?.text()?.trim()
            ?: novel.author
        val tags = fromJson?.tags?.takeIf { it.isNotEmpty() }
            ?: fromGrpc?.tags?.takeIf { it.isNotEmpty() }
            ?: novel.tags
        val novelId = item?.let { jsonText(it, "id").toIntOrNull() }
            ?: extractNovelId(html, slug)
        val chapters = novelId?.let { fetchChapters(it, slug) }.orEmpty().ifEmpty {
            parseChapterLinks(document, slug)
        }
        return DesktopNovelDetails(
            novel.copy(
                title = title,
                coverUrl = cover,
                description = description,
                author = author,
                tags = tags,
            ),
            chapters,
        )
    }

    private suspend fun fetchAllNovels(): List<DesktopNovel> {
        val novels = mutableListOf<DesktopNovel>()
        var cursor: Int? = null
        var pages = 0
        do {
            val response = callGrpc(
                "wuxiaworld.api.v2.Novels/SearchNovels",
                buildSearchRequest(null, 1, 1, 100, cursor),
            ) ?: break
            val (batch, nextCursor) = parseSearchResponse(response)
            if (batch.isEmpty() || nextCursor == cursor) break
            novels += batch
            pages++
            cursor = nextCursor
        } while (novels.size < MAX_CACHED_NOVELS && pages < MAX_SEARCH_PAGES && cursor != null)
        return novels.distinctBy { it.id }.take(MAX_CACHED_NOVELS)
    }

    private suspend fun searchHtml(query: String, page: Int): List<DesktopNovel> {
        val queryParam = java.net.URLEncoder.encode(query, Charsets.UTF_8)
        val url = if (query.isBlank()) {
            "${source.baseUrl}/novels?page=$page"
        } else {
            "${source.baseUrl}/novels?search=$queryParam&page=$page"
        }
        val html = fetchText(url)
        val state = extractReactQuery(html)
        val fromState = state?.let(::parseNovelsFromReactQuery).orEmpty()
        if (fromState.isNotEmpty()) {
            val filtered = if (query.isBlank()) fromState else fromState.filter {
                it.title.contains(query, ignoreCase = true)
            }
            return filtered.drop((page - 1) * 20).take(20)
        }
        val document = Jsoup.parse(html, url)
        return document.select(".grid > div, div[class*=grid-cols] > div, div[class*=gap]")
            .mapNotNull { card ->
                val link = card.selectFirst("a[href*='/novel/']") ?: return@mapNotNull null
                val title = link.attr("title").ifBlank { link.text().trim() }
                val href = link.absUrl("href").ifBlank { link.attr("href") }
                if (title.isBlank() || href.isBlank()) return@mapNotNull null
                val cover = card.selectFirst("img")?.let {
                    it.absUrl("src").ifBlank { it.attr("src") }
                }?.takeIf(String::isNotBlank)
                DesktopNovel(
                    id = href.substringAfterLast("/novel/"),
                    sourceId = source.id,
                    sourceName = source.name,
                    title = title,
                    url = href,
                    coverUrl = cover,
                    description = card.selectFirst(".synopsis, .description")?.text()?.trim(),
                    author = card.selectFirst("span[class*=author], a[href*=profile]")?.text()?.trim(),
                )
            }.distinctBy { it.url }.drop((page - 1) * 20).take(20)
    }

    private suspend fun fetchNovel(slug: String): DesktopNovel? {
        val response = callGrpc("wuxiaworld.api.v2.Novels/GetNovel", buildGetNovelRequest(slug))
            ?: return null
        for (message in grpcMessages(response)) {
            val reader = ProtoReader(message)
            while (reader.hasRemaining()) {
                val tag = reader.readVarint().toInt()
                val field = tag ushr 3
                val wire = tag and 7
                if (wire == 2) {
                    val length = reader.readLength()
                    if (field == 1) return parseNovelProto(reader.subReader(length)).novel
                    reader.skip(length)
                } else reader.skipByWire(wire)
            }
        }
        return null
    }

    private suspend fun fetchChapters(novelId: Int, novelSlug: String): List<DesktopNovelChapter> {
        val payload = byteArrayOf(0x08) + encodeVarint(novelId.toLong())
        val response = callGrpc("wuxiaworld.api.v2.Chapters/GetChapterList", payload) ?: return emptyList()
        val chapters = mutableListOf<DesktopNovelChapter>()
        for (message in grpcMessages(response)) {
            val reader = ProtoReader(message)
            while (reader.hasRemaining()) {
                val tag = reader.readVarint().toInt()
                val field = tag ushr 3
                val wire = tag and 7
                if (wire == 2) {
                    val length = reader.readLength()
                    if (field != 1) {
                        reader.skip(length)
                        continue
                    }
                    val group = reader.subReader(length)
                    while (group.hasRemaining()) {
                        val groupTag = group.readVarint().toInt()
                        val groupField = groupTag ushr 3
                        val groupWire = groupTag and 7
                        if (groupWire != 2) {
                            group.skipByWire(groupWire)
                            continue
                        }
                        val groupLength = group.readLength()
                        if (groupField != 6) {
                            group.skip(groupLength)
                            continue
                        }
                        val chapter = group.subReader(groupLength)
                        var title = ""
                        var slug = ""
                        while (chapter.hasRemaining()) {
                            val chapterTag = chapter.readVarint().toInt()
                            val chapterField = chapterTag ushr 3
                            val chapterWire = chapterTag and 7
                            if (chapterWire == 2) {
                                val chapterLength = chapter.readLength()
                                when (chapterField) {
                                    2 -> title = chapter.readString(chapterLength)
                                    3 -> slug = chapter.readString(chapterLength)
                                    else -> chapter.skip(chapterLength)
                                }
                            } else chapter.skipByWire(chapterWire)
                        }
                        if (slug.isNotBlank()) {
                            val url = "${source.baseUrl}/novel/$novelSlug/$slug"
                            chapters += DesktopNovelChapter(
                                id = url,
                                title = title.ifBlank { "Chapter ${chapters.size + 1}" },
                                url = url,
                                index = chapters.size,
                            )
                        }
                    }
                } else reader.skipByWire(wire)
            }
        }
        return chapters
    }

    private suspend fun callGrpc(method: String, payload: ByteArray): ByteArray? = withContext(Dispatchers.IO) {
        require(payload.size <= MAX_GRPC_MESSAGE_BYTES) { "Wuxiaworld request exceeds the gRPC size limit." }
        val frame = buildGrpcFrame(payload)
        val request = Request.Builder()
            .url("https://api2.wuxiaworld.com/$method")
            .header("User-Agent", USER_AGENT)
            .header("Content-Type", "application/grpc-web+proto")
            .header("x-grpc-web", "1")
            .header("Accept", "application/grpc-web+proto")
            .post(frame.toRequestBody("application/grpc-web+proto".toMediaType()))
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@withContext null
            val body = response.body ?: return@withContext null
            body.byteStream().use { input ->
                val bytes = input.readNBytes(MAX_GRPC_RESPONSE_BYTES + 1)
                if (bytes.size > MAX_GRPC_RESPONSE_BYTES) {
                    throw IOException("Wuxiaworld gRPC response exceeded the size limit.")
                }
                bytes
            }
        }
    }

    private fun buildSearchRequest(
        query: String?,
        sortType: Int,
        sortDirection: Int,
        count: Int,
        searchAfterId: Int? = null,
    ): ByteArray {
        val output = ByteArrayOutputStream()
        if (!query.isNullOrBlank()) {
            val queryBytes = query.toByteArray(Charsets.UTF_8)
            val inner = ByteArrayOutputStream().apply {
                write(0x0A)
                write(encodeVarint(queryBytes.size.toLong()))
                write(queryBytes)
            }.toByteArray()
            output.write(0x0A)
            output.write(encodeVarint(inner.size.toLong()))
            output.write(inner)
        }
        output.write(0x20)
        output.write(encodeVarint(sortType.toLong()))
        output.write(0x28)
        output.write(encodeVarint(sortDirection.toLong()))
        if (searchAfterId != null && searchAfterId > 0) {
            val inner = ByteArrayOutputStream().apply {
                write(0x08)
                write(encodeVarint(searchAfterId.toLong()))
            }.toByteArray()
            output.write(0x32)
            output.write(encodeVarint(inner.size.toLong()))
            output.write(inner)
        }
        output.write(0x38)
        output.write(encodeVarint(count.toLong()))
        return output.toByteArray()
    }

    private fun buildGetNovelRequest(slug: String): ByteArray {
        val bytes = slug.toByteArray(Charsets.UTF_8)
        return ByteArrayOutputStream().apply {
            write(0x12)
            write(encodeVarint(bytes.size.toLong()))
            write(bytes)
        }.toByteArray()
    }

    private fun parseSearchResponse(bytes: ByteArray): Pair<List<DesktopNovel>, Int?> {
        val novels = mutableListOf<DesktopNovel>()
        var lastId: Int? = null
        for (message in grpcMessages(bytes)) {
            val reader = ProtoReader(message)
            while (reader.hasRemaining()) {
                val tag = reader.readVarint().toInt()
                val field = tag ushr 3
                val wire = tag and 7
                if (wire == 2) {
                    val length = reader.readLength()
                    if (field == 1) {
                        val (novel, id) = parseNovelProto(reader.subReader(length))
                        novel?.let(novels::add)
                        if (id != null) lastId = id
                    } else reader.skip(length)
                } else reader.skipByWire(wire)
            }
        }
        return novels to lastId
    }

    private fun parseNovelProto(reader: ProtoReader): PairNovel {
        var id = 0
        var title = ""
        var slug = ""
        var status = -1
        var synopsis = ""
        var cover = ""
        var author = ""
        var rating = 0f
        val tags = linkedSetOf<String>()
        while (reader.hasRemaining()) {
            val tag = reader.readVarint().toInt()
            val field = tag ushr 3
            val wire = tag and 7
            when (wire) {
                0 -> {
                    val value = reader.readVarint().toInt()
                    if (field == 1) id = value
                    if (field == 4) status = value
                }
                1 -> reader.skip(8)
                2 -> {
                    val length = reader.readLength()
                    when (field) {
                        2 -> title = reader.readString(length)
                        3 -> slug = reader.readString(length)
                        8, 9 -> synopsis = reader.readStringValue(length).ifBlank { synopsis }
                        10 -> cover = reader.readStringValue(length)
                        13 -> author = reader.readStringValue(length)
                        15, 16 -> reader.readString(length).trim().takeIf { it.isNotBlank() }?.let(tags::add)
                        17 -> rating = reader.readRating(length)
                        else -> reader.skip(length)
                    }
                }
                5 -> reader.skip(4)
                else -> throw IOException("Unsupported protobuf wire type $wire.")
            }
        }
        if (title.isBlank() && slug.isBlank()) return PairNovel(null, id.takeIf { it > 0 })
        val url = "${source.baseUrl}/novel/$slug"
        val statusTag = when (status) {
            0 -> "Finished"
            1 -> "Ongoing"
            2 -> "Paused"
            else -> null
        }
        val allTags = (tags + listOfNotNull(statusTag)).toList()
        return PairNovel(
            DesktopNovel(
                id = slug,
                sourceId = source.id,
                sourceName = source.name,
                title = title.ifBlank { slug },
                url = url,
                coverUrl = cover.ifBlank { null },
                description = synopsis.takeIf { it.isNotBlank() }?.let { Jsoup.parse(it).text() },
                author = author.takeIf { it.isNotBlank() },
                tags = allTags,
            ),
            id.takeIf { it > 0 },
        )
    }

    private data class PairNovel(val novel: DesktopNovel?, val lastId: Int?)

    private fun extractReactQuery(html: String): JsonObject? {
        val marker = "window.__REACT_QUERY_STATE__ ="
        val start = html.indexOf(marker)
        if (start < 0) return null
        val brace = html.indexOf('{', start + marker.length)
        if (brace < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (index in brace until html.length) {
            val c = html[index]
            if (inString) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') inString = false
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return runCatching { Json.parseToJsonElement(html.substring(brace, index + 1)).jsonObject }
                                .getOrNull()
                        }
                    }
                }
            }
        }
        return null
    }

    private fun findNovelItem(root: JsonObject, slug: String): JsonObject? =
        root["queries"]?.jsonArray?.firstNotNullOfOrNull { query ->
            val item = query.jsonObject["state"]?.jsonObject?.get("data")?.jsonObject?.get("item")?.jsonObject
                ?: return@firstNotNullOfOrNull null
            if (jsonText(item, "slug").equals(slug, ignoreCase = true)) item else null
        }

    private fun parseNovelsFromReactQuery(root: JsonObject): List<DesktopNovel> =
        root["queries"]?.jsonArray.orEmpty().flatMap { query ->
            val value = query.jsonObject
            val key = value["queryKey"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull
            if (key != "novels") return@flatMap emptyList()
            value["state"]?.jsonObject?.get("data")?.jsonObject?.get("pages")?.jsonArray.orEmpty()
                .flatMap { page ->
                    page.jsonObject["items"]?.jsonArray.orEmpty().mapNotNull { item ->
                        parseNovelJson(item.jsonObject)
                    }
                }
        }

    private fun parseNovelJson(item: JsonObject): DesktopNovel? {
        val name = jsonText(item, "name").ifBlank { jsonText(item, "title") }
        val slug = jsonText(item, "slug")
        if (name.isBlank() && slug.isBlank()) return null
        val url = "${source.baseUrl}/novel/$slug"
        val cover = nestedString(item, "coverUrl")
        val author = nestedString(item, "authorName")
        val status = jsonText(item, "status").toIntOrNull()
        val tags = (item["genres"]?.jsonArray.orEmpty() + item["tags"]?.jsonArray.orEmpty())
            .mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf(String::isNotBlank) }
            .toMutableList()
        when (status) {
            0 -> tags += "Finished"
            1 -> tags += "Ongoing"
            2 -> tags += "Paused"
        }
        val rating = item["reviewInfo"]?.jsonObject?.get("rating")?.let {
            if (it is JsonObject) it["value"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull()
            else it.jsonPrimitive.contentOrNull?.toFloatOrNull()
        }
        return DesktopNovel(
            id = slug,
            sourceId = source.id,
            sourceName = source.name,
            title = name.ifBlank { slug },
            url = url,
            coverUrl = cover,
            description = nestedString(item, "synopsis").ifBlank { nestedString(item, "description") }
                .takeIf(String::isNotBlank)?.let { Jsoup.parse(it).text() },
            author = author.takeIf(String::isNotBlank),
            tags = tags.distinct(),
        )
    }

    private fun nestedString(value: JsonObject, key: String): String =
        when (val element = value[key]) {
            is JsonObject -> jsonText(element, "value")
            else -> element?.jsonPrimitive?.contentOrNull.orEmpty()
        }

    private fun jsonText(value: JsonObject, key: String): String =
        value[key]?.jsonPrimitive?.contentOrNull.orEmpty()

    private fun parseChapterLinks(document: org.jsoup.nodes.Document, slug: String): List<DesktopNovelChapter> {
        val seen = linkedSetOf<String>()
        return document.select("a[href*='/chapter/'], a[href*='chapter-'], a[href*='snd-']")
            .mapNotNull { link ->
                val url = link.absUrl("href").ifBlank { link.attr("href") }
                if (!url.contains("/novel/") || !seen.add(url)) return@mapNotNull null
                DesktopNovelChapter(url, link.text().trim().ifBlank { "Chapter" }, url, seen.size - 1)
            }
    }

    private fun extractNovelId(html: String, slug: String): Int? {
        val patterns = listOf(
            Regex(""""id":\s*(\d+)[^}]*"slug":\s*"$slug""""),
            Regex(""""slug":\s*"$slug"[^}]*"id":\s*(\d+)""""),
            Regex(""""novelId":\s*(\d+)""""),
            Regex(""""id":\s*(\d+),\s*"name":""""),
        )
        return patterns.firstNotNullOfOrNull { regex -> regex.find(html)?.groupValues?.get(1)?.toIntOrNull() }
    }

    private suspend fun fetchText(url: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Wuxiaworld request failed: HTTP ${response.code}")
            val body = response.body ?: throw IOException("Wuxiaworld returned an empty response.")
            if (body.contentLength() > MAX_HTML_BYTES) throw IOException("Wuxiaworld HTML exceeded the size limit.")
            body.byteStream().use { input ->
                val bytes = input.readNBytes(MAX_HTML_BYTES + 1)
                if (bytes.size > MAX_HTML_BYTES) throw IOException("Wuxiaworld HTML exceeded the size limit.")
                String(bytes, Charsets.UTF_8)
            }
        }
    }

    private fun grpcMessages(bytes: ByteArray): List<ByteArray> = decodeGrpcWebFrames(bytes)

    internal fun encodeGrpcWebFrameForTest(payload: ByteArray): ByteArray = buildGrpcFrame(payload)

    internal fun decodeGrpcWebFramesForTest(bytes: ByteArray): List<ByteArray> = grpcMessages(bytes)

    private fun decodeGrpcWebFrames(bytes: ByteArray): List<ByteArray> {
        if (bytes.size > MAX_GRPC_RESPONSE_BYTES) throw IOException("Wuxiaworld gRPC-Web response is too large.")
        val result = mutableListOf<ByteArray>()
        var offset = 0
        while (offset < bytes.size) {
            if (offset + 5 > bytes.size) throw IOException("Truncated Wuxiaworld gRPC-Web frame header.")
            val flag = bytes[offset].toInt() and 0xff
            val length = ByteBuffer.wrap(bytes, offset + 1, 4).order(ByteOrder.BIG_ENDIAN).int
            offset += 5
            if (length < 0 || length > MAX_GRPC_MESSAGE_BYTES || offset + length > bytes.size) {
                throw IOException("Malformed Wuxiaworld gRPC-Web frame.")
            }
            if (flag == 0) result += bytes.copyOfRange(offset, offset + length)
            else if (flag and 0x80 == 0) throw IOException("Unsupported Wuxiaworld gRPC-Web frame flag.")
            offset += length
        }
        return result
    }

    private fun buildGrpcFrame(payload: ByteArray): ByteArray {
        require(payload.size <= MAX_GRPC_MESSAGE_BYTES) { "Wuxiaworld request exceeded the gRPC message limit." }
        return ByteBuffer.allocate(5 + payload.size).order(ByteOrder.BIG_ENDIAN)
            .put(0.toByte()).putInt(payload.size).put(payload).array()
    }

    private fun encodeVarint(input: Long): ByteArray {
        val output = ByteArrayOutputStream()
        var value = input
        while ((value and 0x7f.inv().toLong()) != 0L) {
            output.write(((value and 0x7f) or 0x80).toInt())
            value = value ushr 7
        }
        output.write((value and 0x7f).toInt())
        return output.toByteArray()
    }

    private class ProtoReader(
        private val bytes: ByteArray,
        private var position: Int = 0,
        private val limit: Int = bytes.size,
    ) {
        fun hasRemaining(): Boolean = position < limit

        fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (position < limit && shift < 64) {
                val byte = bytes[position++].toInt() and 0xff
                result = result or ((byte and 0x7f).toLong() shl shift)
                if (byte and 0x80 == 0) return result
                shift += 7
            }
            throw IOException("Malformed protobuf varint.")
        }

        fun readLength(): Int {
            val length = readVarint()
            if (length < 0 || length > MAX_GRPC_MESSAGE_BYTES || length > (limit - position)) {
                throw IOException("Invalid protobuf field length.")
            }
            return length.toInt()
        }

        fun readString(length: Int): String {
            if (length < 0 || length > limit - position) throw IOException("Invalid protobuf string length.")
            val value = String(bytes, position, length, Charsets.UTF_8)
            position += length
            return value
        }

        fun skip(length: Int) {
            if (length < 0 || length > limit - position) throw IOException("Invalid protobuf skip length.")
            position += length
        }

        fun skipByWire(wire: Int) {
            when (wire) {
                0 -> readVarint()
                1 -> skip(8)
                2 -> skip(readLength())
                5 -> skip(4)
                else -> throw IOException("Unsupported protobuf wire type.")
            }
        }

        fun subReader(length: Int): ProtoReader {
            if (length < 0 || length > limit - position) throw IOException("Invalid protobuf message length.")
            val sub = ProtoReader(bytes, position, position + length)
            position += length
            return sub
        }

        fun readStringValue(length: Int): String {
            val child = subReader(length)
            var result = ""
            while (child.hasRemaining()) {
                val tag = child.readVarint().toInt()
                val field = tag ushr 3
                val wire = tag and 7
                if (wire == 2) {
                    val size = child.readLength()
                    if (field == 1) result = child.readString(size) else child.skip(size)
                } else child.skipByWire(wire)
            }
            return result
        }

        fun readRating(length: Int): Float {
            val child = subReader(length)
            var rating = 0f
            while (child.hasRemaining()) {
                val tag = child.readVarint().toInt()
                val field = tag ushr 3
                val wire = tag and 7
                if (wire != 2) {
                    child.skipByWire(wire)
                    continue
                }
                val size = child.readLength()
                if (field != 2) {
                    child.skip(size)
                    continue
                }
                val ratingMessage = child.subReader(size)
                while (ratingMessage.hasRemaining()) {
                    val ratingTag = ratingMessage.readVarint().toInt()
                    if ((ratingTag ushr 3) == 1 && (ratingTag and 7) == 1) {
                        if (ratingMessage.limit - ratingMessage.position < 8) {
                            throw IOException("Invalid Wuxiaworld rating payload.")
                        }
                        val bits = ByteBuffer.wrap(
                            bytes,
                            ratingMessage.position,
                            8,
                        ).order(ByteOrder.LITTLE_ENDIAN).long
                        ratingMessage.position += 8
                        val number = java.lang.Double.longBitsToDouble(bits)
                        if (number.isFinite() && number > 0) rating = number.toFloat().coerceIn(0f, 1f)
                    } else {
                        ratingMessage.skipByWire(ratingTag and 7)
                    }
                }
            }
            return rating
        }
    }

    companion object {
        private const val USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/122 Safari/537.36"
        private const val MAX_GRPC_MESSAGE_BYTES = 4 * 1024 * 1024
        private const val MAX_GRPC_RESPONSE_BYTES = 16 * 1024 * 1024
        private const val MAX_HTML_BYTES = 8 * 1024 * 1024
        private const val PAGE_SIZE = 100
        private const val MAX_CACHED_NOVELS = 1_000
        private const val MAX_SEARCH_PAGES = 10
    }
}
