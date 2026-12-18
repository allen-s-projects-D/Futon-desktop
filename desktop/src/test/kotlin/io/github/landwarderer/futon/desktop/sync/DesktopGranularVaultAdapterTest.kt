package io.github.landwarderer.futon.desktop.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.encodeToString
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DesktopGranularVaultAdapterTest {
    private val crypto = DesktopSyncCrypto()
    private val key = ByteArray(32) { (it + 1).toByte() }
    private val userId = "phone-user"
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun appliesAndroidHistoryCategoryFavouriteAndBookmarkPayloads() {
        var snapshot = baseSnapshot()

        val category = buildJsonObject {
            put("category_id", 5)
            put("created_at", 10L)
            put("updated_at", 10L)
            put("sort_key", 0)
            put("title", "Phone favorites")
            put("order", "NEWEST")
            put("track", true)
            put("show_in_lib", true)
            put("sync_id", "phone-category")
        }
        snapshot = apply(snapshot, "category:phone-category", buildJsonObject {
            put("type", "category")
            put("category", category)
            put("updated_at", 10L)
            put("deleted_at", 0L)
        })

        val manga = manga()
        val history = buildJsonObject {
            put("manga_id", 42L)
            put("created_at", 10L)
            put("updated_at", 20L)
            put("chapter_id", 3L)
            put("page", 7)
            put("scroll", 0f)
            put("percent", 0.7f)
            put("chapters", 10)
            put("manga", manga)
        }
        snapshot = apply(snapshot, "history:42", buildJsonObject {
            put("type", "history")
            put("history", history)
            put("deleted_at", 0L)
        })

        val favourite = buildJsonObject {
            put("manga_id", 42L)
            put("category_id", 5L)
            put("sort_key", 0)
            put("pinned", false)
            put("created_at", 21L)
            put("manga", manga)
            put("category_sync_id", "phone-category")
        }
        snapshot = apply(snapshot, "favourite:42:phone-category", buildJsonObject {
            put("type", "favourite")
            put("favourite", favourite)
            put("category_sync_id", "phone-category")
            put("deleted_at", 0L)
        })

        val bookmark = buildJsonObject {
            put("manga_id", 42L)
            put("page_id", 9001L)
            put("chapter_id", 3L)
            put("page", 7)
            put("scroll", 12)
            put("image_url", "https://example.test/page.png")
            put("created_at", 22L)
            put("percent", 0.7f)
        }
        snapshot = apply(snapshot, "bookmark:42:9001", buildJsonObject {
            put("type", "bookmark")
            put("manga", manga)
            put("tags", JsonArray(emptyList()))
            put("bookmark", bookmark)
            put("deleted_at", 0L)
        })

        assertEquals("Phone favorites", snapshot["categories"]!!.jsonArray.jsonObjectAt(0).string("title"))
        assertEquals(42L, snapshot["history"]!!.jsonArray.jsonObjectAt(0).number("manga_id"))
        assertEquals("phone-category", snapshot["favourites"]!!.jsonArray.jsonObjectAt(0).string("category_sync_id"))
        assertEquals(9001L, snapshot["bookmarks"]!!.jsonArray.jsonObjectAt(0)["bookmarks"]!!.jsonArray.jsonObjectAt(0).number("page_id"))
    }

    @Test
    fun favouriteUpsertIsIgnoredWhenItsCategoryWasDeleted() {
        val initial = baseSnapshot().let { base ->
            val deletedFavouriteCategory = buildJsonObject {
                put("category_id", 5)
                put("created_at", 10L)
                put("updated_at", 20L)
                put("deleted_at", 30L)
                put("title", "Removed")
                put("sync_id", "removed-category")
            }
            JsonObject(base.toMutableMap() + ("categories" to JsonArray(listOf(deletedFavouriteCategory))))
        }
        val favourite = buildJsonObject {
            put("manga_id", 42L)
            put("category_id", 5L)
            put("sort_key", 0)
            put("pinned", false)
            put("created_at", 40L)
            put("manga", manga())
            put("category_sync_id", "removed-category")
        }
        val payload = buildJsonObject {
            put("type", "favourite")
            put("favourite", favourite)
            put("category_sync_id", "removed-category")
            put("deleted_at", 0L)
        }

        val updated = apply(initial, "favourite:42:removed-category", payload)

        assertTrue(updated["favourites"]!!.jsonArray.isEmpty())
    }

    @Test
    fun bookmarkTombstoneRemovesOnlyTheMatchingPage() {
        val initial = baseSnapshot().let { base ->
            val bookmarkGroup = buildJsonObject {
                put("manga", manga())
                put("tags", JsonArray(emptyList()))
                put("bookmarks", JsonArray(listOf(
                    buildJsonObject { put("manga_id", 42L); put("page_id", 10L); put("created_at", 10L) },
                    buildJsonObject { put("manga_id", 42L); put("page_id", 11L); put("created_at", 11L) },
                )))
            }
            JsonObject(base.toMutableMap() + ("bookmarks" to JsonArray(listOf(bookmarkGroup))))
        }

        val payload = buildJsonObject {
            put("type", "bookmark_tombstone")
            put("manga_id", 42L)
            put("page_id", 10L)
            put("deleted_at", 50L)
        }
        val updated = apply(initial, "bookmark:42:10", payload)

        val remaining = updated["bookmarks"]!!.jsonArray.jsonObjectAt(0)["bookmarks"]!!.jsonArray
        assertEquals(1, remaining.size)
        assertEquals(11L, remaining.single().jsonObject.number("page_id"))
    }

    @Test
    fun buildUpsertsEncryptsAllFiveAndroidRecordTypesWithCanonicalAad() {
        val snapshot = baseSnapshot().let { base ->
            val category = buildJsonObject {
                put("category_id", 1)
                put("created_at", 1L)
                put("updated_at", 1L)
                put("title", "Default")
                put("sync_id", "default-category")
            }
            val history = buildJsonObject {
                put("manga_id", 42L)
                put("created_at", 1L)
                put("updated_at", 1L)
                put("chapter_id", 3L)
                put("page", 1)
                put("scroll", 0f)
                put("percent", 0.1f)
                put("chapters", 10)
                put("manga", manga())
            }
            val favourite = buildJsonObject {
                put("manga_id", 42L)
                put("category_id", 1L)
                put("sort_key", 0)
                put("pinned", false)
                put("created_at", 1L)
                put("category_sync_id", "default-category")
                put("manga", manga())
            }
            val bookmark = buildJsonObject {
                put("manga_id", 42L)
                put("page_id", 9001L)
                put("chapter_id", 3L)
                put("page", 1)
                put("scroll", 0)
                put("image_url", "https://example.test/page.png")
                put("created_at", 1L)
                put("percent", 0.1f)
            }
            val group = buildJsonObject {
                put("manga", manga())
                put("tags", JsonArray(emptyList()))
                put("bookmarks", JsonArray(listOf(bookmark)))
            }
            JsonObject(base.toMutableMap() + mapOf(
                "categories" to JsonArray(listOf(category)),
                "history" to JsonArray(listOf(history)),
                "favourites" to JsonArray(listOf(favourite)),
                "bookmarks" to JsonArray(listOf(group)),
            ))
        }

        val items = DesktopGranularVaultAdapter.buildUpserts(
            snapshot = snapshot,
            userId = userId,
            vaultKey = key,
            crypto = crypto,
            lastLocalPushTimestamp = 0L,
            forceAll = true,
            tombstones = emptyList(),
            knownBookmarkIds = emptySet(),
        )

        assertEquals(
            setOf(
                "category:default-category",
                "history:42",
                "favourite:42:default-category",
                "bookmark:42:9001",
            ),
            items.map { it.id }.toSet(),
        )
        val types = items.map { item ->
            val plaintext = crypto.decryptEnvelope(key, item.encryptedPayload, "item:$userId:${item.id}")
            try {
                json.parseToJsonElement(plaintext.toString(Charsets.UTF_8)).jsonObject.string("type")
            } finally {
                plaintext.fill(0)
            }
        }.toSet()
        assertEquals(setOf("category", "history", "favourite", "bookmark"), types)
    }

    @Test
    fun snapshotMergeDoesNotResurrectStaleLocalRecordsAfterPhoneDeletion() {
        val phone = buildJsonObject {
            put("history", JsonArray(emptyList()))
            put("categories", JsonArray(emptyList()))
            put("favourites", JsonArray(emptyList()))
            put("bookmarks", JsonArray(emptyList()))
        }
        val desktop = buildJsonObject {
            put("history", JsonArray(listOf(
                buildJsonObject { put("manga_id", 10L); put("updated_at", 99L) },
                buildJsonObject { put("manga_id", 11L); put("updated_at", 120L) },
            )))
            put("categories", JsonArray(listOf(
                buildJsonObject { put("sync_id", "old"); put("created_at", 20L); put("updated_at", 30L) },
                buildJsonObject { put("sync_id", "new"); put("created_at", 110L); put("updated_at", 130L) },
            )))
            put("favourites", JsonArray(listOf(
                buildJsonObject { put("manga_id", 10L); put("category_sync_id", "cat"); put("created_at", 30L) },
                buildJsonObject { put("manga_id", 11L); put("category_sync_id", "cat"); put("created_at", 130L) },
            )))
            put("bookmarks", JsonArray(listOf(
                buildJsonObject {
                    put("manga", manga())
                    put("tags", JsonArray(emptyList()))
                    put("bookmarks", JsonArray(listOf(
                        buildJsonObject { put("page_id", 5L); put("created_at", 20L) },
                        buildJsonObject { put("page_id", 6L); put("created_at", 120L) },
                    )))
                },
            )))
        }

        val merged = DesktopGranularVaultAdapter.mergeSnapshots(
            remote = phone,
            local = desktop,
            localChangesSinceTimestamp = 100L,
        )

        assertEquals(listOf(11L), merged["history"]!!.jsonArray.map { it.jsonObject.number("manga_id") })
        assertEquals(listOf("new"), merged["categories"]!!.jsonArray.map { it.jsonObject.string("sync_id") })
        assertEquals(listOf(11L), merged["favourites"]!!.jsonArray.map { it.jsonObject.number("manga_id") })
        assertEquals(
            listOf(6L),
            merged["bookmarks"]!!.jsonArray.single().jsonObject["bookmarks"]!!.jsonArray.map { it.jsonObject.number("page_id") },
        )
    }

    @Test
    fun mergeKeepsPhoneOnlySectionsAndCombinesBookmarks() {
        val phone = buildJsonObject {
            put("schema_version", 1)
            put("settings", buildJsonObject { put("theme", "sepia") })
            put("sources", JsonArray(listOf(buildJsonObject { put("source", "phone-source") })))
            put("scrobbling", JsonArray(listOf(buildJsonObject { put("scrobbler", 2) })))
            put("statistics", JsonArray(listOf(buildJsonObject { put("pages", 100) })))
            put("saved_filters", JsonArray(listOf(buildJsonObject { put("id", 8) })))
            put("bookmarks", JsonArray(listOf(
                buildJsonObject {
                    put("manga", manga())
                    put("tags", JsonArray(emptyList()))
                    put("bookmarks", JsonArray(listOf(buildJsonObject { put("page_id", 1L); put("created_at", 1L) })))
                },
            )))
        }
        val desktop = buildJsonObject {
            put("history", JsonArray(listOf(buildJsonObject { put("manga_id", 77L); put("updated_at", 20L) })))
            put("bookmarks", JsonArray(listOf(
                buildJsonObject {
                    put("manga", manga())
                    put("tags", JsonArray(emptyList()))
                    put("bookmarks", JsonArray(listOf(buildJsonObject { put("page_id", 2L); put("created_at", 2L) })))
                },
            )))
        }

        val merged = DesktopGranularVaultAdapter.mergeSnapshots(phone, desktop)

        assertEquals("sepia", merged["settings"]!!.jsonObject.string("theme"))
        assertEquals("phone-source", merged["sources"]!!.jsonArray.single().jsonObject.string("source"))
        assertEquals(2, merged["bookmarks"]!!.jsonArray.single().jsonObject["bookmarks"]!!.jsonArray.size)
        assertEquals(77L, merged["history"]!!.jsonArray.single().jsonObject.number("manga_id"))
        assertTrue(merged.containsKey("scrobbling"))
        assertTrue(merged.containsKey("statistics"))
        assertTrue(merged.containsKey("saved_filters"))
    }

    private fun apply(snapshot: JsonObject, id: String, payload: JsonObject): JsonObject {
        val plaintext = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        val encrypted = crypto.encryptEnvelope(key, plaintext, "item:$userId:$id")
        plaintext.fill(0)
        val item = DesktopVaultItem(
            id = id,
            encryptedPayload = encrypted,
            version = 1,
            createdAt = 1,
            updatedAt = 1,
        )
        val decoded = crypto.decryptEnvelope(key, item.encryptedPayload, "item:$userId:$id")
        val parsed = try {
            json.parseToJsonElement(decoded.toString(Charsets.UTF_8)).jsonObject
        } finally {
            decoded.fill(0)
        }
        return DesktopGranularVaultAdapter.apply(snapshot, item, parsed).snapshot
    }

    private fun baseSnapshot() = buildJsonObject {
        put("schema_version", 1)
        put("categories", JsonArray(emptyList()))
        put("history", JsonArray(emptyList()))
        put("favourites", JsonArray(emptyList()))
        put("bookmarks", JsonArray(emptyList()))
        put("settings", buildJsonObject { put("theme", "system") })
        put("reader_grid", buildJsonObject {})
        put("sources", JsonArray(emptyList()))
        put("scrobbling", JsonArray(emptyList()))
        put("statistics", JsonArray(emptyList()))
        put("saved_filters", JsonArray(emptyList()))
    }

    private fun manga() = buildJsonObject {
        put("id", 42L)
        put("title", "Phone manga")
        put("alt_title", JsonNull)
        put("url", "https://example.test/manga/42")
        put("public_url", "https://example.test/manga/42")
        put("rating", -1f)
        put("nsfw", false)
        put("content_rating", JsonNull)
        put("cover_url", "https://example.test/cover.jpg")
        put("large_cover_url", JsonNull)
        put("state", JsonNull)
        put("author", JsonNull)
        put("source", "test-source")
        put("tags", JsonArray(emptyList()))
    }

    private fun JsonArray.jsonObjectAt(index: Int) = this[index].jsonObject
    private fun JsonObject.string(key: String) = this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.number(key: String) = this[key]?.jsonPrimitive?.contentOrNull?.toLong()
    private fun kotlinx.serialization.json.JsonElement?.asObject(): JsonObject? = this as? JsonObject
    @Test
    fun snapshotMergePreservesNewerPinAndCategoryMetadataChanges() {
        val remoteCategory = buildJsonObject {
            put("category_id", 1)
            put("sync_id", "category-a")
            put("title", "Reading")
            put("created_at", 10L)
            put("updated_at", 10L)
        }
        val remoteFavourite = buildJsonObject {
            put("manga_id", 42L)
            put("category_id", 1L)
            put("category_sync_id", "category-a")
            put("pinned", false)
            put("created_at", 20L)
            put("updated_at", 100L)
        }
        val localCategory = remoteCategory.toMutableMap().also {
            it["title"] = kotlinx.serialization.json.JsonPrimitive("Finished")
            it["updated_at"] = kotlinx.serialization.json.JsonPrimitive(220L)
        }
        val localFavourite = remoteFavourite.toMutableMap().also {
            it["pinned"] = kotlinx.serialization.json.JsonPrimitive(true)
            it["updated_at"] = kotlinx.serialization.json.JsonPrimitive(230L)
        }

        val remote = JsonObject(baseSnapshot().toMutableMap() + mapOf(
            "categories" to JsonArray(listOf(remoteCategory)),
            "favourites" to JsonArray(listOf(remoteFavourite)),
        ))
        val local = JsonObject(baseSnapshot().toMutableMap() + mapOf(
            "categories" to JsonArray(listOf(JsonObject(localCategory))),
            "favourites" to JsonArray(listOf(JsonObject(localFavourite))),
        ))

        val merged = DesktopGranularVaultAdapter.mergeSnapshots(
            remote = remote,
            local = local,
            localChangesSinceTimestamp = 150L,
        )

        assertEquals("Finished", merged["categories"]!!.jsonArray.jsonObjectAt(0).string("title"))
        assertTrue(merged["favourites"]!!.jsonArray.jsonObjectAt(0).boolean("pinned"))
        assertEquals(230L, merged["favourites"]!!.jsonArray.jsonObjectAt(0).number("updated_at"))
    }


private fun JsonObject.boolean(key: String): Boolean =
    this[key]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false


}
