package io.github.landwarderer.futon.desktop.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import java.security.GeneralSecurityException
import java.util.UUID

data class DesktopSyncState(
    val enabled: Boolean = false,
    val signedIn: Boolean = false,
    val email: String? = null,
    val serverUrl: String = "",
    val remoteVersion: Long = 0L,
    val lastSyncedAt: Long = 0L,
    val isSyncing: Boolean = false,
    val message: String? = null,
    val error: String? = null,
)

data class DesktopSyncedManga(
    val id: Long,
    val title: String,
    val sourceName: String,
    val url: String,
    val publicUrl: String,
    val coverUrl: String?,
    val isHistory: Boolean,
)

class DesktopSyncRepository(
    private val api: DesktopSyncApi = DesktopSyncApi(),
    private val crypto: DesktopSyncCrypto = DesktopSyncCrypto(),
) {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private val _state = MutableStateFlow(DesktopSyncState())
    val state: StateFlow<DesktopSyncState> = _state.asStateFlow()

    private var token: String? = null
    private var userId: String? = null
    private var vaultKey: ByteArray? = null
    private var snapshot: JsonObject? = null
    private var localChangesPending = false
    private var granularSinceTimestamp = 0L

    fun setEnabled(enabled: Boolean) {
        if (!enabled) signOut()
        _state.update { it.copy(enabled = enabled, error = null) }
    }

    suspend fun register(serverUrl: String, email: String, password: CharArray) {
        check(_state.value.enabled) { "Enable phone synchronization before creating an account." }
        val normalizedEmail = crypto.normalizeEmail(email)
        require(normalizedEmail.contains('@')) { "Enter a valid email address." }
        val salt = crypto.generateKdfSaltBase64()
        val derived = crypto.deriveKeys(
            password = password,
            kdfSaltBase64 = salt,
            memoryKb = DesktopSyncCrypto.DEFAULT_KDF_MEMORY_KB,
            iterations = DesktopSyncCrypto.DEFAULT_KDF_ITERATIONS,
            parallelism = DesktopSyncCrypto.DEFAULT_KDF_PARALLELISM,
        )
        val key = crypto.generateVaultKey()
        try {
            val response = api.register(
                serverUrl,
                DesktopRegisterRequest(
                    email = normalizedEmail,
                    clientAuthKey = derived.clientAuthKeyBase64,
                    kdfSalt = salt,
                    kdfMemoryKb = DesktopSyncCrypto.DEFAULT_KDF_MEMORY_KB,
                    kdfIterations = DesktopSyncCrypto.DEFAULT_KDF_ITERATIONS,
                    kdfParallelism = DesktopSyncCrypto.DEFAULT_KDF_PARALLELISM,
                    wrappedVaultKey = crypto.wrapVaultKey(derived.wrappingKey, key, normalizedEmail),
                ),
            )
            establishSession(
                serverUrl = serverUrl,
                email = response.email,
                id = response.userId,
                accessToken = response.token,
                unlockedVaultKey = key.copyOf(),
            )
            snapshot = emptyVaultSnapshot()
            localChangesPending = true
            _state.update { it.copy(message = "Account created. Run Sync to initialize the encrypted vault.") }
        } finally {
            derived.clear()
            key.fill(0)
        }
    }

    suspend fun signIn(serverUrl: String, email: String, password: CharArray) {
        check(_state.value.enabled) { "Enable phone synchronization before signing in." }
        val normalizedEmail = crypto.normalizeEmail(email)
        require(normalizedEmail.contains('@')) { "Enter a valid email address." }
        val params = api.getAuthParams(serverUrl, normalizedEmail)
        crypto.validateKdfParams(
            params.kdfSalt,
            params.kdfMemoryKb,
            params.kdfIterations,
            params.kdfParallelism,
        )
        val initialKeys = crypto.deriveKeys(
            password,
            params.kdfSalt,
            params.kdfMemoryKb,
            params.kdfIterations,
            params.kdfParallelism,
        )
        var loginKeys = initialKeys
        var extraKeys: DesktopSyncCrypto.DerivedKeys? = null
        var unlockedKey: ByteArray? = null
        try {
            val response = api.login(
                serverUrl,
                DesktopLoginRequest(normalizedEmail, initialKeys.clientAuthKeyBase64),
            )
            crypto.validateKdfParams(
                response.kdfSalt,
                response.kdfMemoryKb,
                response.kdfIterations,
                response.kdfParallelism,
            )
            if (
                response.kdfSalt != params.kdfSalt ||
                response.kdfMemoryKb != params.kdfMemoryKb ||
                response.kdfIterations != params.kdfIterations ||
                response.kdfParallelism != params.kdfParallelism
            ) {
                extraKeys = crypto.deriveKeys(
                    password,
                    response.kdfSalt,
                    response.kdfMemoryKb,
                    response.kdfIterations,
                    response.kdfParallelism,
                )
                loginKeys = checkNotNull(extraKeys)
            }
            val unwrappedKey = crypto.unwrapVaultKey(
                wrappingKey = loginKeys.wrappingKey,
                wrappedVaultKey = response.wrappedVaultKey,
                userId = response.userId,
                email = normalizedEmail,
            )
            unlockedKey = unwrappedKey
            establishSession(
                serverUrl = serverUrl,
                email = normalizedEmail,
                id = response.userId,
                accessToken = response.token,
                unlockedVaultKey = unwrappedKey.copyOf(),
            )
            pullAfterLogin()
        } finally {
            initialKeys.clear()
            extraKeys?.clear()
            unlockedKey?.fill(0)
        }
    }

    suspend fun syncNow() {
        check(_state.value.enabled) { "Phone synchronization is disabled." }
        val activeToken = checkNotNull(token) { "Sign in to your Futon sync account first." }
        val activeUserId = checkNotNull(userId) { "The sync account is not initialized." }
        val activeVaultKey = checkNotNull(vaultKey) { "The sync vault is locked." }
        val serverUrl = _state.value.serverUrl
        _state.update { it.copy(isSyncing = true, error = null, message = "Checking phone changes…") }
        try {
            var workingSnapshot = snapshot ?: emptyVaultSnapshot()
            var version = _state.value.remoteVersion
            var synced = false

            for (attempt in 0 until MAX_CONFLICT_RETRIES) {
                val meta = api.vaultMeta(serverUrl, activeToken)
                val remoteVersion = if (meta.exists) meta.version ?: 0L else 0L

                if (remoteVersion > version) {
                    when (val download = api.downloadVault(serverUrl, activeToken)) {
                        is DesktopVaultDownload.Snapshot -> {
                            val remoteJson = crypto.decryptSnapshotBlob(activeVaultKey, download.encryptedBlob, activeUserId)
                            val remoteSnapshot = try {
                                decodeSnapshot(remoteJson)
                            } finally {
                                remoteJson.fill(0)
                            }
                            workingSnapshot = if (localChangesPending) {
                                mergeSnapshots(workingSnapshot, remoteSnapshot)
                            } else {
                                remoteSnapshot
                            }
                            version = download.version
                        }
                        DesktopVaultDownload.NotFound -> {
                            if (version > 0L) throw IllegalStateException("The sync server lost the current vault snapshot.")
                        }
                        DesktopVaultDownload.NotModified -> Unit
                    }
                } else if (!meta.exists && snapshot == null) {
                    workingSnapshot = emptyVaultSnapshot()
                    localChangesPending = true
                }

                val granularResult = syncGranularItems(
                    serverUrl = serverUrl,
                    token = activeToken,
                    activeUserId = activeUserId,
                    vaultKey = activeVaultKey,
                    initialSnapshot = workingSnapshot,
                    pushLocalChanges = localChangesPending,
                )
                workingSnapshot = granularResult.snapshot
                if (granularResult.remoteChangesApplied) localChangesPending = true
                granularSinceTimestamp = maxOf(granularSinceTimestamp, granularResult.serverTimestamp)

                if (!localChangesPending && version == remoteVersion) {
                    snapshot = workingSnapshot
                    _state.update {
                        it.copy(
                            remoteVersion = version,
                            lastSyncedAt = System.currentTimeMillis(),
                            message = "Phone library is synchronized.",
                        )
                    }
                    synced = true
                    break
                }

                if (localChangesPending) {
                    val encrypted = crypto.encryptSnapshotBlob(
                        activeVaultKey,
                        json.encodeToString(JsonObject.serializer(), workingSnapshot).toByteArray(Charsets.UTF_8),
                        activeUserId,
                    )
                    try {
                        val response = api.uploadVault(
                            baseUrl = serverUrl,
                            token = activeToken,
                            encryptedBlob = encrypted,
                            expectedVersion = remoteVersion.takeIf { it > 0L },
                        )
                        version = response.version
                        snapshot = workingSnapshot
                        localChangesPending = false
                        synced = true
                        _state.update {
                            it.copy(
                                remoteVersion = version,
                                lastSyncedAt = System.currentTimeMillis(),
                                message = "Phone library synchronized (vault v$version).",
                            )
                        }
                        break
                    } catch (error: DesktopSyncException) {
                        if (error.statusCode != 412) throw error
                        // Another device wrote first. Re-fetch, merge and retry compare-and-swap.
                        version = 0L
                    } finally {
                        encrypted.fill(0)
                    }
                } else {
                    snapshot = workingSnapshot
                    _state.update {
                        it.copy(
                            remoteVersion = version,
                            lastSyncedAt = System.currentTimeMillis(),
                            message = "Phone library is synchronized.",
                        )
                    }
                    synced = true
                    break
                }
            }

            if (!synced || localChangesPending) {
                throw IllegalStateException("The phone vault changed repeatedly. Run Sync again after the other device finishes.")
            }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Throwable) {
            _state.update { it.copy(error = error.message ?: "Synchronization failed.", message = null) }
            throw error
        } finally {
            _state.update { it.copy(isSyncing = false) }
        }
    }

    fun addFavorite(manga: Manga) {
        val current = snapshot ?: return
        val categories = current["categories"]?.asArray().orEmpty().toMutableList()
        if (categories.isEmpty()) {
            val now = System.currentTimeMillis()
            val syncId = UUID.randomUUID().toString()
            categories += buildJsonObject {
                put("category_id", 1)
                put("created_at", now)
                put("sort_key", 0)
                put("title", "Default")
                put("order", "NEWEST")
                put("track", true)
                put("show_in_lib", true)
                put("updated_at", now)
                put("sync_id", syncId)
            }
        }
        var category = categories.first().jsonObject
        val categoryId = category.longValue("category_id")?.toInt() ?: 1
        val categorySyncId = category.stringValue("sync_id") ?: UUID.randomUUID().toString()
        if (category.stringValue("sync_id").isNullOrBlank()) {
            category = JsonObject(category.toMutableMap() + ("sync_id" to JsonPrimitive(categorySyncId)))
            categories[0] = category
        }
        val favourites = current["favourites"]?.asArray().orEmpty().toMutableList()
        val alreadySaved = favourites.any { item ->
            val favourite = item as? JsonObject ?: return@any false
            favourite.longValue("manga_id") == manga.id &&
                favourite.stringValue("category_sync_id") == categorySyncId
        }
        if (!alreadySaved) {
            val sortKey = (favourites.maxOfOrNull { (it as? JsonObject)?.longValue("sort_key")?.toInt() ?: -1 } ?: -1) + 1
            favourites += buildJsonObject {
                put("manga_id", manga.id)
                put("category_id", categoryId)
                put("sort_key", sortKey)
                put("pinned", false)
                put("created_at", System.currentTimeMillis())
                put("manga", mangaBackup(manga))
                put("category_sync_id", categorySyncId)
            }
        }
        snapshot = current.withArrays("categories" to JsonArray(categories), "favourites" to JsonArray(favourites))
        localChangesPending = true
    }

    fun recordReadingProgress(manga: Manga, chapter: MangaChapter, pageIndex: Int, pageCount: Int) {
        val current = snapshot ?: return
        val history = current["history"]?.asArray().orEmpty().toMutableList()
        val existing = history.firstOrNull { (it as? JsonObject)?.longValue("manga_id") == manga.id } as? JsonObject
        val now = System.currentTimeMillis()
        val createdAt = existing?.longValue("created_at") ?: now
        val progress = if (pageCount > 0) ((pageIndex + 1).toFloat() / pageCount).coerceIn(0f, 1f) else 0f
        val replacement = buildJsonObject {
            put("manga_id", manga.id)
            put("created_at", createdAt)
            put("updated_at", now)
            put("chapter_id", chapter.id)
            put("page", pageIndex)
            put("scroll", 0f)
            put("percent", progress)
            put("chapters", manga.chapters?.size ?: 0)
            put("manga", mangaBackup(manga))
        }
        if (existing == null) history += replacement
        else {
            val index = history.indexOf(existing)
            history[index] = replacement
        }
        snapshot = current.withArrays("history" to JsonArray(history))
        localChangesPending = true
    }

    fun syncedManga(): List<DesktopSyncedManga> {
        val current = snapshot ?: return emptyList()
        val favourites = current["favourites"]?.asArray().orEmpty().mapNotNull { record ->
            val favourite = record as? JsonObject ?: return@mapNotNull null
            favourite["manga"]?.asMangaRecord(isHistory = false)
        }
        val history = current["history"]?.asArray().orEmpty().mapNotNull { record ->
            val historyItem = record as? JsonObject ?: return@mapNotNull null
            historyItem["manga"]?.asMangaRecord(isHistory = true)
        }
        return (favourites + history).distinctBy { it.sourceName to it.id }
    }

    fun signOut() {
        vaultKey?.fill(0)
        token = null
        userId = null
        vaultKey = null
        snapshot = null
        localChangesPending = false
        granularSinceTimestamp = 0L
        _state.update { previous ->
            DesktopSyncState(
                enabled = previous.enabled,
                serverUrl = previous.serverUrl,
                message = if (previous.enabled) "Signed out. Local files and the phone account are unchanged." else null,
            )
        }
    }

    private suspend fun pullAfterLogin() {
        val activeToken = checkNotNull(token)
        val meta = api.vaultMeta(_state.value.serverUrl, activeToken)
        if (!meta.exists) {
            snapshot = emptyVaultSnapshot()
            localChangesPending = true
            _state.update { it.copy(remoteVersion = 0L, message = "Account connected. No phone vault exists yet.") }
            return
        }
        when (val download = api.downloadVault(_state.value.serverUrl, activeToken)) {
            is DesktopVaultDownload.Snapshot -> {
                val activeKey = checkNotNull(vaultKey)
                val activeUser = checkNotNull(userId)
                val plaintext = crypto.decryptSnapshotBlob(activeKey, download.encryptedBlob, activeUser)
                snapshot = decodeSnapshot(plaintext)
                plaintext.fill(0)
                _state.update {
                    it.copy(
                        remoteVersion = download.version,
                        message = "Connected to the phone vault. Sync is ready.",
                    )
                }
            }
            DesktopVaultDownload.NotFound -> {
                snapshot = emptyVaultSnapshot()
                localChangesPending = true
            }
            DesktopVaultDownload.NotModified -> error("The sync server unexpectedly returned 304 without a version.")
        }
    }

    private fun establishSession(
        serverUrl: String,
        email: String,
        id: String,
        accessToken: String,
        unlockedVaultKey: ByteArray,
    ) {
        vaultKey?.fill(0)
        token = accessToken
        userId = id
        vaultKey = unlockedVaultKey
        _state.update {
            it.copy(
                signedIn = true,
                email = email,
                serverUrl = serverUrl.trim().trimEnd('/'),
                error = null,
                message = "Signed in to the Futon sync account.",
            )
        }
    }

    private data class GranularSyncResult(
        val snapshot: JsonObject,
        val serverTimestamp: Long,
        val remoteChangesApplied: Boolean,
    )

    /**
     * Implements the same /api/items protocol as Android. Unknown payload types (for example
     * bookmarks) remain server-owned and are not deleted or rewritten by this desktop client.
     */
    private suspend fun syncGranularItems(
        serverUrl: String,
        token: String,
        activeUserId: String,
        vaultKey: ByteArray,
        initialSnapshot: JsonObject,
        pushLocalChanges: Boolean,
    ): GranularSyncResult {
        var updatedSnapshot = initialSnapshot
        var serverTimestamp = granularSinceTimestamp
        var cursor: String? = null
        var remoteChanges = false
        var pageCount = 0

        while (true) {
            val page = api.getItems(
                baseUrl = serverUrl,
                token = token,
                sinceTimestampMs = granularSinceTimestamp.takeIf { it > 0L },
                cursor = cursor,
            )
            serverTimestamp = maxOf(serverTimestamp, page.serverTimestamp)
            for (item in page.items) {
                val plaintext = crypto.decryptEnvelope(
                    key = vaultKey,
                    envelope = item.encryptedPayload,
                    aad = "item:$activeUserId:${item.id}",
                )
                val payload = try {
                    json.parseToJsonElement(plaintext.toString(Charsets.UTF_8)).jsonObject
                } finally {
                    plaintext.fill(0)
                }
                val merged = applyGranularPayload(updatedSnapshot, item, payload)
                updatedSnapshot = merged.first
                remoteChanges = remoteChanges || merged.second
            }
            pageCount++
            if (!page.hasMore || page.nextCursor.isNullOrBlank()) break
            check(pageCount < MAX_GRANULAR_PULL_PAGES) {
                "Exceeded the maximum number of phone sync pages ($MAX_GRANULAR_PULL_PAGES)."
            }
            cursor = page.nextCursor
        }

        if (pushLocalChanges) {
            val outgoing = buildGranularUpserts(updatedSnapshot, activeUserId, vaultKey)
            for (batch in outgoing.chunked(MAX_GRANULAR_BATCH_ITEMS)) {
                val response = api.postItems(serverUrl, token, DesktopPostItemsRequest(batch))
                serverTimestamp = maxOf(serverTimestamp, response.serverTimestamp)
            }
        }

        return GranularSyncResult(
            snapshot = updatedSnapshot,
            serverTimestamp = serverTimestamp,
            remoteChangesApplied = remoteChanges,
        )
    }

    private fun applyGranularPayload(
        current: JsonObject,
        item: DesktopVaultItem,
        payload: JsonObject,
    ): Pair<JsonObject, Boolean> {
        val kind = payload.stringValue("type") ?: return current to false
        val deletedAt = item.deletedAt ?: payload.longValue("deleted_at") ?: 0L
        return when (kind) {
            "category" -> {
                val category = payload["category"] as? JsonObject ?: return current to false
                val syncId = category.stringValue("sync_id") ?: item.id.removePrefix("category:")
                val record = if (category.stringValue("sync_id") == null) {
                    JsonObject(category.toMutableMap() + ("sync_id" to JsonPrimitive(syncId)))
                } else category
                val existing = current["categories"].asArray().orEmpty()
                val updated = if (deletedAt > 0L) {
                    JsonArray(existing.filterNot { (it as? JsonObject)?.stringValue("sync_id") == syncId })
                } else {
                    mergeArray(existing, JsonArray(listOf(record)), "sync_id", "updated_at")
                }
                current.withArrays("categories" to updated) to true
            }
            "history" -> {
                val history = payload["history"] as? JsonObject ?: return current to false
                val mangaId = history.longValue("manga_id") ?: return current to false
                val existing = current["history"].asArray().orEmpty()
                val updated = if (deletedAt > 0L) {
                    JsonArray(existing.filterNot { (it as? JsonObject)?.longValue("manga_id") == mangaId })
                } else {
                    mergeArray(existing, JsonArray(listOf(history)), "manga_id", "updated_at")
                }
                current.withArrays("history" to updated) to true
            }
            "favourite" -> {
                val favourite = payload["favourite"] as? JsonObject ?: return current to false
                val mangaId = favourite.longValue("manga_id") ?: return current to false
                val categorySyncId = payload.stringValue("category_sync_id")
                    ?: favourite.stringValue("category_sync_id")
                    ?: item.id.substringAfterLast(':', "")
                if (categorySyncId.isBlank()) return current to false
                val record = if (favourite.stringValue("category_sync_id") == null) {
                    JsonObject(favourite.toMutableMap() + ("category_sync_id" to JsonPrimitive(categorySyncId)))
                } else favourite
                val existing = current["favourites"].asArray().orEmpty()
                val updated = if (deletedAt > 0L) {
                    JsonArray(existing.filterNot {
                        val value = it as? JsonObject ?: return@filterNot true
                        value.longValue("manga_id") == mangaId &&
                            (value.stringValue("category_sync_id") ?: value.longValue("category_id")?.toString()) == categorySyncId
                    })
                } else {
                    mergeArray(existing, JsonArray(listOf(record)), "manga_id", "created_at", "category_sync_id")
                }
                current.withArrays("favourites" to updated) to true
            }
            // Bookmarks and future record types are retained in the server's granular store and
            // in the phone-owned snapshot. This client does not mutate those records.
            else -> current to false
        }
    }

    private fun buildGranularUpserts(
        snapshot: JsonObject,
        userId: String,
        vaultKey: ByteArray,
    ): List<DesktopVaultItemUpsert> {
        val output = ArrayList<DesktopVaultItemUpsert>()
        fun add(itemId: String, kind: String, key: String, value: JsonObject, updatedAt: Long) {
            val payload = buildJsonObject {
                put("type", kind)
                put(key, value)
                if (kind == "category") put("updated_at", updatedAt)
                put("deleted_at", 0)
                if (kind == "favourite") {
                    value.stringValue("category_sync_id")?.let { put("category_sync_id", it) }
                }
            }
            val plaintext = json.encodeToString(JsonObject.serializer(), payload).toByteArray(Charsets.UTF_8)
            val encrypted = try {
                crypto.encryptEnvelope(vaultKey, plaintext, "item:$userId:$itemId")
            } finally {
                plaintext.fill(0)
            }
            output += DesktopVaultItemUpsert(id = itemId, encryptedPayload = encrypted)
        }

        snapshot["categories"].asArray().orEmpty().forEach { element ->
            val category = element as? JsonObject ?: return@forEach
            val syncId = category.stringValue("sync_id") ?: return@forEach
            add(
                itemId = "category:$syncId",
                kind = "category",
                key = "category",
                value = category,
                updatedAt = category.longValue("updated_at") ?: category.longValue("created_at") ?: 0L,
            )
        }
        snapshot["history"].asArray().orEmpty().forEach { element ->
            val history = element as? JsonObject ?: return@forEach
            val mangaId = history.longValue("manga_id") ?: return@forEach
            add(
                itemId = "history:$mangaId",
                kind = "history",
                key = "history",
                value = history,
                updatedAt = history.longValue("updated_at") ?: 0L,
            )
        }
        snapshot["favourites"].asArray().orEmpty().forEach { element ->
            val favourite = element as? JsonObject ?: return@forEach
            val mangaId = favourite.longValue("manga_id") ?: return@forEach
            val categorySyncId = favourite.stringValue("category_sync_id")
                ?: favourite.longValue("category_id")?.toString()
                ?: return@forEach
            add(
                itemId = "favourite:$mangaId:$categorySyncId",
                kind = "favourite",
                key = "favourite",
                value = favourite,
                updatedAt = favourite.longValue("created_at") ?: 0L,
            )
        }
        return output
    }

    private fun decodeSnapshot(bytes: ByteArray): JsonObject {
        val document = json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
        val version = document.longValue("schema_version") ?: 1L
        require(version == 1L) { "This phone vault uses an unsupported snapshot schema ($version)." }
        return document
    }

    private fun emptyVaultSnapshot(): JsonObject {
        val now = System.currentTimeMillis()
        return buildJsonObject {
            put("schema_version", 1)
            putJsonObject("index") {
                put("app_id", "io.github.landwarderer.futon")
                put("app_version", 100000)
                put("created_at", now)
            }
            put("history", JsonArray(emptyList()))
            put("categories", JsonArray(emptyList()))
            put("favourites", JsonArray(emptyList()))
            put("settings", JsonObject(emptyMap()))
            put("reader_grid", JsonObject(emptyMap()))
            put("bookmarks", JsonArray(emptyList()))
            put("sources", JsonArray(emptyList()))
            put("scrobbling", JsonArray(emptyList()))
            put("statistics", JsonArray(emptyList()))
            put("saved_filters", JsonArray(emptyList()))
        }
    }

    private fun mergeSnapshots(local: JsonObject, remote: JsonObject): JsonObject {
        val merged = remote.toMutableMap()
        // Desktop edits only history, categories, and favourites. Every other phone-owned section
        // remains untouched so a partial desktop snapshot cannot discard Android-only data.
        merged["history"] = mergeArray(remote["history"].asArray(), local["history"].asArray(), "manga_id", "updated_at")
        merged["categories"] = mergeArray(remote["categories"].asArray(), local["categories"].asArray(), "sync_id", "updated_at")
        merged["favourites"] = mergeArray(
            remote["favourites"].asArray(),
            local["favourites"].asArray(),
            "manga_id",
            "created_at",
            secondaryKey = "category_sync_id",
        )
        return JsonObject(merged)
    }

    private fun mergeArray(
        remote: JsonArray?,
        local: JsonArray?,
        key: String,
        timestampKey: String? = null,
        secondaryKey: String? = null,
    ): JsonArray {
        val records = linkedMapOf<String, JsonElement>()
        fun recordKey(element: JsonElement): String? {
            val item = element as? JsonObject ?: return null
            val primary = when (key) {
                "manga" -> item["manga"]?.jsonObject?.longValue("id")?.toString()
                "sync_id" -> item.stringValue("sync_id") ?: item.longValue("category_id")?.toString()
                else -> item.stringValue(key) ?: item.longValue(key)?.toString()
            } ?: return null
            val secondary = secondaryKey?.let { field ->
                item.stringValue(field) ?: if (field == "category_sync_id") {
                    item.longValue("category_id")?.toString()
                } else {
                    item.longValue(field)?.toString()
                }
            }
            return if (secondary == null) primary else "$primary:$secondary"
        }
        remote.orEmpty().forEach { element -> recordKey(element)?.let { records[it] = element } }
        local.orEmpty().forEach { element ->
            val keyValue = recordKey(element) ?: return@forEach
            val old = records[keyValue]
            if (old == null || timestampKey == null ||
                ((element as? JsonObject)?.longValue(timestampKey) ?: 0L) >=
                ((old as? JsonObject)?.longValue(timestampKey) ?: 0L)
            ) {
                records[keyValue] = element
            }
        }
        return JsonArray(records.values.toList())
    }

    private fun mangaBackup(manga: Manga): JsonObject = buildJsonObject {
        put("id", manga.id)
        put("title", manga.title)
        put("alt_title", manga.altTitles.joinToString(", ").takeIf { it.isNotBlank() }?.let(::JsonPrimitive) ?: JsonNull)
        put("url", manga.url)
        put("public_url", manga.publicUrl)
        put("rating", manga.rating)
        put("nsfw", manga.isNsfw)
        put(
            "content_rating",
            manga.contentRating?.name?.let(::JsonPrimitive) ?: JsonNull,
        )
        put("cover_url", manga.coverUrl ?: "")
        put("large_cover_url", manga.largeCoverUrl?.let(::JsonPrimitive) ?: JsonNull)
        put("state", manga.state?.name?.let(::JsonPrimitive) ?: JsonNull)
        put("author", manga.authors.joinToString(", ").takeIf { it.isNotBlank() }?.let(::JsonPrimitive) ?: JsonNull)
        put("source", manga.source.name)
        put("tags", JsonArray(manga.tags.map { tag ->
            buildJsonObject {
                put("id", stableTagId(tag.source.name, tag.key))
                put("title", tag.title)
                put("key", tag.key)
                put("source", tag.source.name)
                put("pinned", false)
            }
        }))
    }

    private fun stableTagId(source: String, key: String): Long {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$source:$key".toByteArray(Charsets.UTF_8))
        var value = 0L
        repeat(Long.SIZE_BYTES) { index ->
            value = (value shl 8) or (digest[index].toLong() and 0xffL)
        }
        return (value and Long.MAX_VALUE).coerceAtLeast(1L)
    }

    private fun JsonObject.withArrays(vararg arrays: Pair<String, JsonArray>): JsonObject {
        val updated = toMutableMap()
        arrays.forEach { (key, value) -> updated[key] = value }
        return JsonObject(updated)
    }

    private fun JsonElement?.asArray(): JsonArray? = this as? JsonArray

    private fun JsonElement?.asMangaRecord(isHistory: Boolean): DesktopSyncedManga? {
        val manga = this as? JsonObject ?: return null
        val id = manga.longValue("id") ?: return null
        val title = manga.stringValue("title") ?: return null
        val source = manga.stringValue("source") ?: return null
        return DesktopSyncedManga(
            id = id,
            title = title,
            sourceName = source,
            url = manga.stringValue("url").orEmpty(),
            publicUrl = manga.stringValue("public_url").orEmpty(),
            coverUrl = manga.stringValue("cover_url"),
            isHistory = isHistory,
        )
    }

    private fun JsonObject.stringValue(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull

    private fun JsonObject.longValue(key: String): Long? =
        this[key]?.jsonPrimitive?.contentOrNull?.toLongOrNull()

    private fun JsonElement?.longValue(key: String): Long? =
        (this as? JsonObject)?.longValue(key)

    private companion object {
        const val MAX_CONFLICT_RETRIES = 3
        const val MAX_GRANULAR_PULL_PAGES = 100
        const val MAX_GRANULAR_BATCH_ITEMS = 100
    }
}
