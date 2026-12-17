package io.github.landwarderer.futon.desktop.sync

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonPrimitive

/**
 * Maps the encrypted Android /api/items payloads to and from the phone's 11-section
 * VaultSnapshotDocument. This adapter intentionally leaves phone-only snapshot sections intact.
 */
internal object DesktopGranularVaultAdapter {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    data class Applied(
        val snapshot: JsonObject,
        val changed: Boolean,
    )

    fun apply(snapshot: JsonObject, item: DesktopVaultItem, payload: JsonObject): Applied {
        val kind = payload.stringValue("type") ?: return Applied(snapshot, false)
        val deletedAt = maxOf(item.deletedAt ?: 0L, payload.longValue("deleted_at") ?: 0L)
        return when (kind) {
            "category" -> applyCategory(snapshot, item, payload, deletedAt)
            "history" -> applyHistory(snapshot, payload, deletedAt)
            "favourite" -> applyFavourite(snapshot, item, payload, deletedAt)
            "bookmark" -> applyBookmark(snapshot, payload, deletedAt)
            "bookmark_tombstone" -> applyBookmarkTombstone(snapshot, payload, deletedAt)
            else -> Applied(snapshot, false)
        }
    }

    fun applyLocalTombstones(
        initialSnapshot: JsonObject,
        tombstones: Collection<DesktopSyncTombstone>,
    ): JsonObject {
        return tombstones.fold(initialSnapshot) { current, tombstone ->
            val item = DesktopVaultItem(
                id = tombstone.id,
                encryptedPayload = "",
                version = 0L,
                deletedAt = tombstone.deletedAt,
                createdAt = tombstone.deletedAt,
                updatedAt = tombstone.deletedAt,
            )
            apply(current, item, tombstone.payload).snapshot
        }
    }

    fun mergeSnapshots(
        remote: JsonObject,
        local: JsonObject,
        localChangesSinceTimestamp: Long = 0L,
    ): JsonObject {
        val merged = remote.toMutableMap()
        val localHistory = local["history"].asArray().changedSince(localChangesSinceTimestamp, "updated_at")
        val localCategories = local["categories"].asArray().changedSince(
            localChangesSinceTimestamp,
            "updated_at",
            fallbackTimestampKey = "created_at",
        )
        val localFavourites = local["favourites"].asArray().changedSince(
            localChangesSinceTimestamp,
            "updated_at",
            fallbackTimestampKey = "created_at",
        )
        val localBookmarks = local["bookmarks"].asArray().changedBookmarksSince(localChangesSinceTimestamp)

        merged["history"] = mergeArray(
            remote["history"].asArray(),
            localHistory,
            primaryKey = "manga_id",
            timestampKey = "updated_at",
        )
        merged["categories"] = mergeArray(
            remote["categories"].asArray(),
            localCategories,
            primaryKey = "sync_id",
            timestampKey = "updated_at",
            fallbackPrimaryKey = "category_id",
        )
        merged["favourites"] = mergeArray(
            remote["favourites"].asArray(),
            localFavourites,
            primaryKey = "manga_id",
            secondaryKey = "category_sync_id",
            fallbackSecondaryKey = "category_id",
            timestampKey = "updated_at",
            fallbackTimestampKey = "created_at",
        )
        merged["bookmarks"] = mergeBookmarks(
            remote["bookmarks"].asArray(),
            localBookmarks,
        )
        return JsonObject(merged)
    }

    fun knownBookmarkIds(snapshot: JsonObject): Set<String> = buildSet {
        snapshot["bookmarks"].asArray().orEmpty().forEach { groupElement ->
            val group = groupElement as? JsonObject ?: return@forEach
            val mangaId = group["manga"]?.asObject()?.longValue("id") ?: return@forEach
            group["bookmarks"].asArray().orEmpty().forEach { bookmarkElement ->
                val bookmark = bookmarkElement as? JsonObject ?: return@forEach
                val pageId = bookmark.longValue("page_id") ?: return@forEach
                add(bookmarkId(mangaId, pageId))
            }
        }
    }

    fun buildUpserts(
        snapshot: JsonObject,
        userId: String,
        vaultKey: ByteArray,
        crypto: DesktopSyncCrypto,
        lastLocalPushTimestamp: Long,
        forceAll: Boolean,
        tombstones: List<DesktopSyncTombstone>,
        knownBookmarkIds: Set<String>,
    ): List<DesktopVaultItemUpsert> {
        val result = linkedMapOf<String, DesktopVaultItemUpsert>()

        fun add(
            id: String,
            payload: JsonObject,
            deletedAt: Long? = null,
        ) {
            val plaintext = json.encodeToString(JsonObject.serializer(), payload).toByteArray(Charsets.UTF_8)
            val envelope = try {
                crypto.encryptEnvelope(vaultKey, plaintext, itemAad(userId, id))
            } finally {
                plaintext.fill(0)
            }
            result[id] = DesktopVaultItemUpsert(id = id, encryptedPayload = envelope, deletedAt = deletedAt)
        }

        snapshot["categories"].asArray().orEmpty().forEach { element ->
            val category = element as? JsonObject ?: return@forEach
            val id = category.stringValue("sync_id") ?: return@forEach
            val updatedAt = maxOf(category.longValue("updated_at") ?: 0L, category.longValue("created_at") ?: 0L)
            if (forceAll || updatedAt >= lastLocalPushTimestamp) {
                add(
                    id = "category:$id",
                    payload = buildJsonObject {
                        put("type", "category")
                        put("category", category)
                        put("updated_at", updatedAt)
                        put("deleted_at", 0)
                    },
                )
            }
        }

        snapshot["history"].asArray().orEmpty().forEach { element ->
            val history = element as? JsonObject ?: return@forEach
            val mangaId = history.longValue("manga_id") ?: return@forEach
            val updatedAt = history.longValue("updated_at") ?: history.longValue("created_at") ?: 0L
            if (forceAll || updatedAt >= lastLocalPushTimestamp) {
                add(
                    id = "history:$mangaId",
                    payload = buildJsonObject {
                        put("type", "history")
                        put("history", history)
                        put("deleted_at", 0)
                    },
                )
            }
        }

        snapshot["favourites"].asArray().orEmpty().forEach { element ->
            val favourite = element as? JsonObject ?: return@forEach
            val mangaId = favourite.longValue("manga_id") ?: return@forEach
            val categorySyncId = favourite.stringValue("category_sync_id")
                ?: favourite.longValue("category_id")?.toString()
                ?: return@forEach
            val createdAt = favourite.longValue("created_at") ?: 0L
            val updatedAt = maxOf(createdAt, favourite.longValue("updated_at") ?: 0L)
            if (forceAll || updatedAt >= lastLocalPushTimestamp) {
                add(
                    id = "favourite:$mangaId:$categorySyncId",
                    payload = buildJsonObject {
                        put("type", "favourite")
                        put("favourite", favourite)
                        put("category_sync_id", categorySyncId)
                        put("deleted_at", 0)
                    },
                )
            }
        }

        val currentBookmarkIds = knownBookmarkIds(snapshot)
        snapshot["bookmarks"].asArray().orEmpty().forEach { groupElement ->
            val group = groupElement as? JsonObject ?: return@forEach
            val manga = group["manga"]?.asObject() ?: return@forEach
            val mangaId = manga.longValue("id") ?: return@forEach
            val tags = group["tags"]?.asArray() ?: JsonArray(emptyList())
            group["bookmarks"].asArray().orEmpty().forEach { bookmarkElement ->
                val bookmark = bookmarkElement as? JsonObject ?: return@forEach
                val pageId = bookmark.longValue("page_id") ?: return@forEach
                val createdAt = bookmark.longValue("created_at") ?: 0L
                if (forceAll || createdAt >= lastLocalPushTimestamp || bookmarkId(mangaId, pageId) !in knownBookmarkIds) {
                    add(
                        id = bookmarkId(mangaId, pageId),
                        payload = buildJsonObject {
                            put("type", "bookmark")
                            put("manga", manga.withoutTags())
                            put("tags", tags)
                            put("bookmark", bookmark)
                            put("deleted_at", 0)
                        },
                    )
                }
            }
        }

        // The Android client derives bookmark deletions from its last known ID set.
        (knownBookmarkIds - currentBookmarkIds).forEach { id ->
            parseBookmarkId(id)?.let { (mangaId, pageId) ->
                val deletedAt = System.currentTimeMillis()
                add(
                    id = id,
                    payload = buildJsonObject {
                        put("type", "bookmark_tombstone")
                        put("manga_id", mangaId)
                        put("page_id", pageId)
                        put("deleted_at", deletedAt)
                    },
                    deletedAt = deletedAt,
                )
            }
        }

        for (tombstone in tombstones) {
            add(tombstone.id, tombstone.payload, tombstone.deletedAt)
        }
        return result.values.toList()
    }

    fun bookmarkId(mangaId: Long, pageId: Long): String = "bookmark:$mangaId:$pageId"

    fun itemAad(userId: String, itemId: String): String = "item:$userId:$itemId"

    fun parseBookmarkId(id: String): Pair<Long, Long>? {
        val parts = id.split(':')
        if (parts.size != 3 || parts[0] != "bookmark") return null
        val mangaId = parts[1].toLongOrNull() ?: return null
        val pageId = parts[2].toLongOrNull() ?: return null
        return mangaId to pageId
    }

    fun categoryTombstone(category: JsonObject, deletedAt: Long): DesktopSyncTombstone {
        val syncId = checkNotNull(category.stringValue("sync_id")) { "Category is missing its sync ID." }
        return DesktopSyncTombstone(
            id = "category:$syncId",
            deletedAt = deletedAt,
            payload = buildJsonObject {
                put("type", "category")
                put("category", category)
                put("updated_at", deletedAt)
                put("deleted_at", deletedAt)
            },
        )
    }

    fun historyTombstone(history: JsonObject, deletedAt: Long): DesktopSyncTombstone {
        val mangaId = checkNotNull(history.longValue("manga_id")) { "History row is missing its manga ID." }
        return DesktopSyncTombstone(
            id = "history:$mangaId",
            deletedAt = deletedAt,
            payload = buildJsonObject {
                put("type", "history")
                put("history", history)
                put("deleted_at", deletedAt)
            },
        )
    }

    fun favouriteTombstone(favourite: JsonObject, deletedAt: Long): DesktopSyncTombstone {
        val mangaId = checkNotNull(favourite.longValue("manga_id")) { "Favorite is missing its manga ID." }
        val categoryId = favourite.stringValue("category_sync_id")
            ?: favourite.longValue("category_id")?.toString()
            ?: error("Favorite is missing its category ID.")
        return DesktopSyncTombstone(
            id = "favourite:$mangaId:$categoryId",
            deletedAt = deletedAt,
            payload = buildJsonObject {
                put("type", "favourite")
                put("favourite", favourite)
                put("category_sync_id", categoryId)
                put("deleted_at", deletedAt)
            },
        )
    }

    private fun applyCategory(snapshot: JsonObject, item: DesktopVaultItem, payload: JsonObject, deletedAt: Long): Applied {
        val category = payload["category"]?.asObject() ?: return Applied(snapshot, false)
        val syncId = category.stringValue("sync_id") ?: item.id.removePrefix("category:")
        val existing = snapshot["categories"].asArray().orEmpty()
        val old = existing.firstOrNull { (it as? JsonObject)?.stringValue("sync_id") == syncId } as? JsonObject
        val oldTime = old?.let { maxOf(it.longValue("updated_at") ?: 0L, it.longValue("deleted_at") ?: 0L) } ?: -1L
        val remoteTime = maxOf(category.longValue("updated_at") ?: 0L, payload.longValue("updated_at") ?: 0L, deletedAt)
        if (remoteTime < oldTime) return Applied(snapshot, false)
        val updated = if (deletedAt > 0L) {
            JsonArray(existing.filterNot { (it as? JsonObject)?.stringValue("sync_id") == syncId })
        } else {
            val normalized = if (category.stringValue("sync_id") == null) {
                JsonObject(category.toMutableMap() + ("sync_id" to JsonPrimitive(syncId)))
            } else category
            JsonArray((existing.filterNot { (it as? JsonObject)?.stringValue("sync_id") == syncId } + normalized))
        }
        return Applied(snapshot.withArrays("categories" to updated), true)
    }

    private fun applyHistory(snapshot: JsonObject, payload: JsonObject, deletedAt: Long): Applied {
        val history = payload["history"]?.asObject() ?: return Applied(snapshot, false)
        val mangaId = history.longValue("manga_id") ?: return Applied(snapshot, false)
        val existing = snapshot["history"].asArray().orEmpty()
        val old = existing.firstOrNull { (it as? JsonObject)?.longValue("manga_id") == mangaId } as? JsonObject
        val oldTime = old?.let { maxOf(it.longValue("updated_at") ?: 0L, it.longValue("deleted_at") ?: 0L) } ?: -1L
        val remoteTime = maxOf(history.longValue("updated_at") ?: 0L, deletedAt)
        if (remoteTime < oldTime) return Applied(snapshot, false)
        val updated = if (deletedAt > 0L) {
            JsonArray(existing.filterNot { (it as? JsonObject)?.longValue("manga_id") == mangaId })
        } else {
            JsonArray(existing.filterNot { (it as? JsonObject)?.longValue("manga_id") == mangaId } + history)
        }
        return Applied(snapshot.withArrays("history" to updated), true)
    }

    private fun applyFavourite(snapshot: JsonObject, item: DesktopVaultItem, payload: JsonObject, deletedAt: Long): Applied {
        val favourite = payload["favourite"]?.asObject() ?: return Applied(snapshot, false)
        val mangaId = favourite.longValue("manga_id") ?: return Applied(snapshot, false)
        val categorySyncId = payload.stringValue("category_sync_id")
            ?: favourite.stringValue("category_sync_id")
            ?: item.id.substringAfterLast(':')
        if (categorySyncId.isBlank()) return Applied(snapshot, false)
        if (deletedAt == 0L) {
            val hasActiveCategory = snapshot["categories"].asArray().orEmpty().any { element ->
                val category = element as? JsonObject ?: return@any false
                val categoryId = category.stringValue("sync_id")
                    ?: category.longValue("category_id")?.toString()
                categoryId == categorySyncId && (category.longValue("deleted_at") ?: 0L) == 0L
            }
            if (!hasActiveCategory) return Applied(snapshot, false)
        }
        val normalized = if (favourite.stringValue("category_sync_id") == null) {
            JsonObject(favourite.toMutableMap() + ("category_sync_id" to JsonPrimitive(categorySyncId)))
        } else favourite
        val existing = snapshot["favourites"].asArray().orEmpty()
        val old = existing.firstOrNull {
            val record = it as? JsonObject ?: return@firstOrNull false
            record.longValue("manga_id") == mangaId && record.favouriteCategoryId() == categorySyncId
        } as? JsonObject
        val oldTime = old?.let {
            maxOf(it.longValue("created_at") ?: 0L, it.longValue("updated_at") ?: 0L, it.longValue("deleted_at") ?: 0L)
        } ?: -1L
        val remoteTime = maxOf(
            favourite.longValue("created_at") ?: 0L,
            favourite.longValue("updated_at") ?: 0L,
            item.updatedAt,
            deletedAt,
        )
        if (remoteTime < oldTime) return Applied(snapshot, false)
        val updated = if (deletedAt > 0L) {
            JsonArray(existing.filterNot {
                val record = it as? JsonObject ?: return@filterNot true
                record.longValue("manga_id") == mangaId && record.favouriteCategoryId() == categorySyncId
            })
        } else {
            JsonArray(existing.filterNot {
                val record = it as? JsonObject ?: return@filterNot true
                record.longValue("manga_id") == mangaId && record.favouriteCategoryId() == categorySyncId
            } + normalized)
        }
        return Applied(snapshot.withArrays("favourites" to updated), true)
    }

    private fun applyBookmark(snapshot: JsonObject, payload: JsonObject, deletedAt: Long): Applied {
        val bookmark = payload["bookmark"]?.asObject() ?: return Applied(snapshot, false)
        val manga = payload["manga"]?.asObject() ?: return Applied(snapshot, false)
        val mangaId = manga.longValue("id") ?: bookmark.longValue("manga_id") ?: return Applied(snapshot, false)
        val pageId = bookmark.longValue("page_id") ?: return Applied(snapshot, false)
        val existingGroups = snapshot["bookmarks"].asArray().orEmpty().toMutableList()
        val groupIndex = existingGroups.indexOfFirst {
            ((it as? JsonObject)?.get("manga")?.asObject()?.longValue("id")) == mangaId
        }
        val oldGroup = existingGroups.getOrNull(groupIndex) as? JsonObject
        val existingBookmarks = oldGroup?.get("bookmarks").asArray().orEmpty()
        val oldBookmark = existingBookmarks.firstOrNull { (it as? JsonObject)?.longValue("page_id") == pageId } as? JsonObject
        val oldTime = maxOf(oldBookmark?.longValue("created_at") ?: 0L, oldBookmark?.longValue("deleted_at") ?: 0L)
        val remoteTime = maxOf(bookmark.longValue("created_at") ?: 0L, deletedAt)
        if (remoteTime < oldTime) return Applied(snapshot, false)

        val updatedBookmarks = if (deletedAt > 0L) {
            existingBookmarks.filterNot { (it as? JsonObject)?.longValue("page_id") == pageId }
        } else {
            existingBookmarks.filterNot { (it as? JsonObject)?.longValue("page_id") == pageId } + bookmark
        }
        if (updatedBookmarks.isEmpty()) {
            if (groupIndex >= 0) existingGroups.removeAt(groupIndex)
        } else {
            val oldTags = oldGroup?.get("tags").asArray().orEmpty()
            val remoteTags = payload["tags"].asArray().orEmpty()
            val mergedTags = mergeArray(
                JsonArray(oldTags),
                JsonArray(remoteTags),
                primaryKey = "id",
            )
            val updatedGroup = buildJsonObject {
                put("manga", manga.withoutTags())
                put("tags", mergedTags)
                put("bookmarks", JsonArray(updatedBookmarks))
            }
            if (groupIndex >= 0) existingGroups[groupIndex] = updatedGroup else existingGroups += updatedGroup
        }
        return Applied(snapshot.withArrays("bookmarks" to JsonArray(existingGroups)), true)
    }

    private fun applyBookmarkTombstone(snapshot: JsonObject, payload: JsonObject, deletedAt: Long): Applied {
        val mangaId = payload.longValue("manga_id") ?: return Applied(snapshot, false)
        val pageId = payload.longValue("page_id") ?: return Applied(snapshot, false)
        val existingGroups = snapshot["bookmarks"].asArray().orEmpty().toMutableList()
        val groupIndex = existingGroups.indexOfFirst {
            ((it as? JsonObject)?.get("manga")?.asObject()?.longValue("id")) == mangaId
        }
        if (groupIndex < 0) return Applied(snapshot, false)
        val group = existingGroups[groupIndex] as? JsonObject ?: return Applied(snapshot, false)
        val bookmarks = group["bookmarks"].asArray().orEmpty()
        val current = bookmarks.firstOrNull { (it as? JsonObject)?.longValue("page_id") == pageId } as? JsonObject
        if (current != null && (current.longValue("created_at") ?: 0L) > deletedAt) {
            return Applied(snapshot, false)
        }
        val remaining = bookmarks.filterNot { (it as? JsonObject)?.longValue("page_id") == pageId }
        if (remaining.isEmpty()) existingGroups.removeAt(groupIndex)
        else existingGroups[groupIndex] = JsonObject(group.toMutableMap() + ("bookmarks" to JsonArray(remaining)))
        return Applied(snapshot.withArrays("bookmarks" to JsonArray(existingGroups)), true)
    }

    private fun JsonArray?.changedSince(
        timestamp: Long,
        timestampKey: String,
        fallbackTimestampKey: String? = null,
    ): JsonArray {
        return JsonArray(orEmpty().filter { element ->
            val record = element as? JsonObject ?: return@filter false
            val modifiedAt = record.longValue(timestampKey)
                ?: fallbackTimestampKey?.let { key -> record.longValue(key) }
                ?: 0L
            modifiedAt >= timestamp
        })
    }

    private fun JsonArray?.changedBookmarksSince(timestamp: Long): JsonArray {
        return JsonArray(orEmpty().mapNotNull { element ->
            val group = element as? JsonObject ?: return@mapNotNull null
            val pages = group["bookmarks"].asArray().orEmpty().filter { pageElement ->
                val page = pageElement as? JsonObject ?: return@filter false
                (page.longValue("created_at") ?: 0L) >= timestamp
            }
            if (pages.isEmpty()) null
            else JsonObject(group.toMutableMap() + ("bookmarks" to JsonArray(pages)))
        })
    }

    private fun mergeBookmarks(remote: JsonArray?, local: JsonArray?): JsonArray {
        val groups = linkedMapOf<Long, JsonObject>()
        remote.orEmpty().forEach { element ->
            val group = element as? JsonObject ?: return@forEach
            group["manga"]?.asObject()?.longValue("id")?.let { groups[it] = group }
        }
        local.orEmpty().forEach { element ->
            val localGroup = element as? JsonObject ?: return@forEach
            val mangaId = localGroup["manga"]?.asObject()?.longValue("id") ?: return@forEach
            val remoteGroup = groups[mangaId]
            if (remoteGroup == null) {
                groups[mangaId] = localGroup
                return@forEach
            }
            val merged = mergeArray(
                remoteGroup["bookmarks"].asArray(),
                localGroup["bookmarks"].asArray(),
                primaryKey = "page_id",
                timestampKey = "created_at",
            )
            val tags = mergeArray(
                remoteGroup["tags"].asArray(),
                localGroup["tags"].asArray(),
                primaryKey = "id",
            )
            groups[mangaId] = buildJsonObject {
                put("manga", localGroup["manga"] ?: remoteGroup["manga"] ?: JsonNull)
                put("tags", tags)
                put("bookmarks", merged)
            }
        }
        return JsonArray(groups.values.filter { it["bookmarks"].asArray().orEmpty().isNotEmpty() })
    }

    private fun mergeArray(
        remote: JsonArray?,
        local: JsonArray?,
        primaryKey: String,
        timestampKey: String? = null,
        fallbackTimestampKey: String? = null,
        secondaryKey: String? = null,
        fallbackPrimaryKey: String? = null,
        fallbackSecondaryKey: String? = null,
    ): JsonArray {
        val records = linkedMapOf<String, JsonElement>()
        fun recordKey(element: JsonElement): String? {
            val item = element as? JsonObject ?: return null
            val primary = item.stringValue(primaryKey)
                ?: item.longValue(primaryKey)?.toString()
                ?: fallbackPrimaryKey?.let { item.stringValue(it) ?: item.longValue(it)?.toString() }
                ?: return null
            val secondary = secondaryKey?.let { field ->
                item.stringValue(field)
                    ?: item.longValue(field)?.toString()
                    ?: fallbackSecondaryKey?.let { item.stringValue(it) ?: item.longValue(it)?.toString() }
            }
            return if (secondary == null) primary else "$primary:$secondary"
        }
        remote.orEmpty().forEach { element -> recordKey(element)?.let { records[it] = element } }
        local.orEmpty().forEach { element ->
            val keyValue = recordKey(element) ?: return@forEach
            val old = records[keyValue]
            if (
                old == null ||
                timestampKey == null ||
                ((element as? JsonObject)?.longValue(timestampKey)
                    ?: fallbackTimestampKey?.let { (element as? JsonObject)?.longValue(it) }
                    ?: 0L) >=
                ((old as? JsonObject)?.longValue(timestampKey)
                    ?: fallbackTimestampKey?.let { (old as? JsonObject)?.longValue(it) }
                    ?: 0L)
            ) {
                records[keyValue] = element
            }
        }
        return JsonArray(records.values.toList())
    }

    private fun JsonObject.favouriteCategoryId(): String =
        stringValue("category_sync_id") ?: longValue("category_id")?.toString().orEmpty()

    private fun JsonObject.withoutTags(): JsonObject =
        JsonObject(toMutableMap().also { it["tags"] = JsonArray(emptyList()) })

    private fun JsonObject.withArrays(vararg arrays: Pair<String, JsonArray>): JsonObject {
        val updated = toMutableMap()
        arrays.forEach { (key, value) -> updated[key] = value }
        return JsonObject(updated)
    }

    private fun JsonObject.stringValue(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

    private fun JsonObject.longValue(key: String): Long? = this[key]?.jsonPrimitive?.contentOrNull?.toLongOrNull()

    private fun JsonElement?.asArray(): JsonArray? = this as? JsonArray

    private fun JsonElement?.asObject(): JsonObject? = this as? JsonObject

    private fun JsonElement?.longValue(key: String): Long? = (this as? JsonObject)?.longValue(key)
}
