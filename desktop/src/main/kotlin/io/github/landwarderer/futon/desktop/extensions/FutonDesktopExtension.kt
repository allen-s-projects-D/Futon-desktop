package io.github.landwarderer.futon.desktop.extensions

/** Public SPI implemented by trusted, signed JVM extensions for Futon Desktop. */
interface FutonDesktopExtension {
    val id: String
    val name: String
    val version: String
    fun createSources(): List<FutonDesktopSource> = emptyList()
}

/**
 * Source contract exposed to desktop extensions. Extension code executes with the current user's
 * permissions and must be trusted by the person installing it.
 */
interface FutonDesktopSource {
    val id: String
    val name: String
    suspend fun search(query: String): List<FutonDesktopManga>
    suspend fun chapters(manga: FutonDesktopManga): List<FutonDesktopChapter>
    suspend fun read(chapter: FutonDesktopChapter): String
}

data class FutonDesktopManga(
    val id: String,
    val title: String,
    val url: String,
    val coverUrl: String? = null,
    val description: String? = null,
)

data class FutonDesktopChapter(
    val id: String,
    val title: String,
    val url: String,
)
