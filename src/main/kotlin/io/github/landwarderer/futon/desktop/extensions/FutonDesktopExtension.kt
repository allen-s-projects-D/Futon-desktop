package io.github.landwarderer.futon.desktop.extensions

/**
 * Legacy v1 JVM binary SPI retained for already-published Futon Desktop extension JARs.
 *
 * New Kon extension sources should import KonDesktopExtension and the matching KonDesktop*
 * typealiases from io.github.landwarderer.kon.desktop.extensions. These aliases compile to
 * this same JVM ABI, so existing ServiceLoader registration and signed JARs remain compatible.
 * Android APK/DEX packages must be ported to this JVM SPI before they can be loaded.
 */
interface FutonDesktopExtension {
    val id: String
    val name: String
    val version: String
    fun createSources(): List<FutonDesktopSource> = emptyList()
}

/**
 * Desktop source contract. The minimal methods remain compatible with the first desktop SPI;
 * the richer defaults support paged catalogues and Mihon-style catalogue workflows.
 */
interface FutonDesktopSource {
    val id: String
    val name: String
    val language: String get() = "en"
    val baseUrl: String get() = ""
    val supportsLatestUpdates: Boolean get() = false

    suspend fun search(query: String): List<FutonDesktopManga>
    suspend fun chapters(manga: FutonDesktopManga): List<FutonDesktopChapter>
    suspend fun read(chapter: FutonDesktopChapter): String

    suspend fun details(manga: FutonDesktopManga): FutonDesktopManga = manga
    suspend fun search(query: String, page: Int, filters: List<FutonDesktopFilter>): List<FutonDesktopManga> =
        search(query)

    suspend fun popular(page: Int): List<FutonDesktopManga> = search("")
    suspend fun latestUpdates(page: Int): List<FutonDesktopManga> = emptyList()
    suspend fun searchFilters(): List<FutonDesktopFilter> = emptyList()
    suspend fun pages(chapter: FutonDesktopChapter): List<FutonDesktopPage> = emptyList()
}

data class FutonDesktopManga(
    val id: String,
    val title: String,
    val url: String,
    val coverUrl: String? = null,
    val description: String? = null,
    val author: String? = null,
    val artist: String? = null,
    val status: String? = null,
    val genres: List<String> = emptyList(),
)

data class FutonDesktopChapter(
    val id: String,
    val title: String,
    val url: String,
    val number: Float? = null,
    val scanlator: String? = null,
    val uploadDateMillis: Long? = null,
)

data class FutonDesktopPage(
    val index: Int,
    val imageUrl: String? = null,
    val text: String? = null,
    val referer: String? = null,
)

data class FutonDesktopFilter(
    val id: String,
    val label: String,
    val value: String? = null,
    val options: List<String> = emptyList(),
)

/**
 * JVM compatibility surface for Mihon/Tachiyomi-style catalogue sources.
 *
 * This deliberately mirrors catalogue concepts rather than Android framework classes. Existing
 * Android extension APKs still require a JVM port; they cannot be loaded as DEX in this process.
 */
interface FutonMihonExtension : FutonDesktopExtension {
    fun createMihonSources(): List<FutonMihonCatalogueSource>

    override fun createSources(): List<FutonDesktopSource> =
        createMihonSources().map(::FutonMihonSourceAdapter)
}

interface FutonMihonCatalogueSource {
    val id: String
    val name: String
    val lang: String
    val baseUrl: String
    val supportsLatest: Boolean get() = false

    suspend fun getPopularManga(page: Int): List<FutonMihonManga>
    suspend fun getLatestUpdates(page: Int): List<FutonMihonManga> = emptyList()
    suspend fun getFilterList(): List<FutonDesktopFilter> = emptyList()
    suspend fun getSearchManga(
        query: String,
        page: Int,
        filters: List<FutonDesktopFilter>,
    ): List<FutonMihonManga>

    suspend fun getMangaDetails(manga: FutonMihonManga): FutonMihonManga = manga
    suspend fun getChapterList(manga: FutonMihonManga): List<FutonMihonChapter>
    suspend fun getPageList(chapter: FutonMihonChapter): List<FutonMihonPage>
    suspend fun getChapterText(chapter: FutonMihonChapter): String =
        getPageList(chapter).mapNotNull { it.text }.joinToString("\n\n")
}

data class FutonMihonManga(
    val id: String,
    val title: String,
    val url: String,
    val thumbnailUrl: String? = null,
    val description: String? = null,
    val author: String? = null,
    val artist: String? = null,
    val status: String? = null,
    val genres: List<String> = emptyList(),
)

data class FutonMihonChapter(
    val id: String,
    val name: String,
    val url: String,
    val chapterNumber: Float? = null,
    val scanlator: String? = null,
    val uploadDateMillis: Long? = null,
)

data class FutonMihonPage(
    val index: Int,
    val imageUrl: String? = null,
    val text: String? = null,
    val referer: String? = null,
)

private class FutonMihonSourceAdapter(
    private val delegate: FutonMihonCatalogueSource,
) : FutonDesktopSource {
    override val id: String get() = delegate.id
    override val name: String get() = delegate.name
    override val language: String get() = delegate.lang
    override val baseUrl: String get() = delegate.baseUrl
    override val supportsLatestUpdates: Boolean get() = delegate.supportsLatest

    override suspend fun search(query: String): List<FutonDesktopManga> =
        search(query, 1, emptyList())

    override suspend fun details(manga: FutonDesktopManga): FutonDesktopManga =
        delegate.getMangaDetails(manga.toMihon()).toDesktop()

    override suspend fun search(
        query: String,
        page: Int,
        filters: List<FutonDesktopFilter>,
    ): List<FutonDesktopManga> =
        delegate.getSearchManga(query, page, filters).map { item -> item.toDesktop() }

    override suspend fun popular(page: Int): List<FutonDesktopManga> =
        delegate.getPopularManga(page).map { item -> item.toDesktop() }

    override suspend fun latestUpdates(page: Int): List<FutonDesktopManga> =
        if (supportsLatestUpdates) delegate.getLatestUpdates(page).map { item -> item.toDesktop() } else emptyList()

    override suspend fun searchFilters(): List<FutonDesktopFilter> = delegate.getFilterList()

    override suspend fun chapters(manga: FutonDesktopManga): List<FutonDesktopChapter> {
        val sourceManga = manga.toMihon()
        return delegate.getChapterList(sourceManga).map { chapter ->
            FutonDesktopChapter(
                id = chapter.id,
                title = chapter.name,
                url = chapter.url,
                number = chapter.chapterNumber,
                scanlator = chapter.scanlator,
                uploadDateMillis = chapter.uploadDateMillis,
            )
        }
    }

    override suspend fun pages(chapter: FutonDesktopChapter): List<FutonDesktopPage> =
        delegate.getPageList(chapter.toMihon()).map { page ->
            FutonDesktopPage(page.index, page.imageUrl, page.text, page.referer)
        }

    override suspend fun read(chapter: FutonDesktopChapter): String =
        delegate.getChapterText(chapter.toMihon())

    private fun FutonMihonManga.toDesktop() = FutonDesktopManga(
        id = id,
        title = title,
        url = url,
        coverUrl = thumbnailUrl,
        description = description,
        author = author,
        artist = artist,
        status = status,
        genres = genres,
    )

    private fun FutonDesktopManga.toMihon() = FutonMihonManga(
        id = id,
        title = title,
        url = url,
        thumbnailUrl = coverUrl,
        description = description,
        author = author,
        artist = artist,
        status = status,
        genres = genres,
    )

    private fun FutonDesktopChapter.toMihon() = FutonMihonChapter(
        id = id,
        name = title,
        url = url,
        chapterNumber = number,
        scanlator = scanlator,
        uploadDateMillis = uploadDateMillis,
    )
}
