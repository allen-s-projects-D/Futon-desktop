package io.github.landwarderer.kon.desktop.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopSyncedBookmarkTest {
    @Test
    fun mapsMangaUrlsAndPageMetadataFromEncryptedVaultRecords() {
        val manga = Json.parseToJsonElement(
            """
            {
              "id": 42,
              "title": "Example manga",
              "source": "Example source",
              "url": "/series/example",
              "public_url": "https://example.invalid/series/example",
              "cover_url": "https://example.invalid/covers/example.jpg"
            }
            """.trimIndent(),
        ).jsonObject
        val bookmark = Json.parseToJsonElement(
            """
            {
              "page_id": 99,
              "chapter_id": 7,
              "page": 12,
              "image_url": "https://example.invalid/pages/12.jpg",
              "created_at": 123456,
              "percent": 0.42
            }
            """.trimIndent(),
        ).jsonObject

        val mapped = desktopSyncedBookmarkFromVaultRecord(manga, bookmark)

        assertEquals(42L, mapped?.mangaId)
        assertEquals("Example manga", mapped?.mangaTitle)
        assertEquals("Example source", mapped?.sourceName)
        assertEquals(99L, mapped?.pageId)
        assertEquals(7L, mapped?.chapterId)
        assertEquals(12, mapped?.page)
        assertEquals("https://example.invalid/pages/12.jpg", mapped?.imageUrl)
        assertEquals(123456L, mapped?.createdAt)
        assertEquals(0.42f, mapped?.percent)
        assertEquals("/series/example", mapped?.mangaUrl)
        assertEquals("https://example.invalid/series/example", mapped?.mangaPublicUrl)
        assertEquals("https://example.invalid/covers/example.jpg", mapped?.mangaCoverUrl)
    }

    @Test
    fun ignoresMalformedBookmarkRecordsWithoutIdentifiers() {
        val manga = Json.parseToJsonElement("""{"id": 42, "title": "Example"}""").jsonObject
        val bookmark = Json.parseToJsonElement("""{"chapter_id": 7, "page": 12}""").jsonObject

        assertNull(desktopSyncedBookmarkFromVaultRecord(manga, bookmark))
    }

    @Test
    fun toleratesOlderBookmarksWithoutMangaUrls() {
        val manga = Json.parseToJsonElement(
            """{"id": 42, "title": "Legacy manga", "source": "Legacy source"}""",
        ).jsonObject
        val bookmark = Json.parseToJsonElement("""{"page_id": 99}""").jsonObject

        val mapped = desktopSyncedBookmarkFromVaultRecord(manga, bookmark)

        assertEquals(null, mapped?.mangaUrl)
        assertEquals(null, mapped?.mangaPublicUrl)
        assertEquals(null, mapped?.mangaCoverUrl)
    }
}
