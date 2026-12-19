package io.github.landwarderer.kon.desktop.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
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
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.jsonPrimitive
import io.github.landwarderer.kon.desktop.data.DesktopLibraryCategory
import io.github.landwarderer.kon.desktop.data.DesktopLibraryItem
import org.koitharu.kotatsu.parsers.model.Manga
import org.koitharu.kotatsu.parsers.model.MangaChapter
import org.koitharu.kotatsu.parsers.model.MangaPage
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.UUID

enum class DesktopConflictResolution {
    KEEP_DESKTOP,
    USE_PHONE,
    MERGE_BOTH,
}

data class DesktopSyncConflict(
    val remoteVersion: Long,
    val message: String,
)

data class DesktopSyncState(
    val enabled: Boolean = false,
    val signedIn: Boolean = false,
    val email: String? = null,
    val serverUrl: String = "",
    val remoteVersion: Long = 0L,
    val itemsSinceTimestamp: Long = 0L,
    val lastSyncedAt: Long = 0L,
    val isSyncing: Boolean = false,
    val autoSyncEnabled: Boolean = false,
    val conflict: DesktopSyncConflict? = null,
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
    val categorySyncIds: List<String> = emptyList(),
    val isPinned: Boolean = false,
)

data class DesktopSyncedBookmark(
    val mangaId: Long,
    val mangaTitle: String,
    val sourceName: String,
    val pageId: Long,
    val chapterId: Long,
    val page: Int,
    val imageUrl: String,
    val createdAt: Long,
    val percent: Float,
    val mangaUrl: String? = null,
    val mangaPublicUrl: String? = null,
    val mangaCoverUrl: String? = null,
) 

/**
 * Maps a bookmark and its parent manga record from the encrypted vault snapshot.
 * URLs remain nullable because older or partially migrated snapshots may not contain them.
 */
internal fun desktopSyncedBookmarkFromVaultRecord(
    manga: JsonObject,
    bookmark: JsonObject,
): DesktopSyncedBookmark? {
    fun mangaString(key: String): String? = manga[key]?.jsonPrimitive?.contentOrNull
    fun mangaLong(key: String): Long? = manga[key]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
    fun bookmarkLong(key: String): Long? = bookmark[key]?.jsonPrimitive?.contentOrNull?.toLongOrNull()

    val mangaId = mangaLong("id") ?: return null
    val pageId = bookmarkLong("page_id") ?: return null
    return DesktopSyncedBookmark(
        mangaId = mangaId,
        mangaTitle = mangaString("title") ?: "Unknown manga",
        sourceName = mangaString("source") ?: "Unknown source",
        pageId = pageId,
        chapterId = bookmarkLong("chapter_id") ?: 0L,
        page = bookmarkLong("page")?.toInt() ?: 0,
        imageUrl = bookmark["image_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        createdAt = bookmarkLong("created_at") ?: 0L,
        percent = bookmark["percent"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull() ?: 0f,
        mangaUrl = mangaString("url"),
        mangaPublicUrl = mangaString("public_url"),
        mangaCoverUrl = mangaString("cover_url")?.takeIf { it.isNotBlank() },
    )
}


class DesktopSyncRepository(
    private val api: DesktopSyncApi = DesktopSyncApi(),
    private val crypto: DesktopSyncCrypto = DesktopSyncCrypto(),
    private val cacheStore: DesktopSyncCacheStore = DesktopSyncCacheStore(),
    private val rememberedSessionStore: DesktopSyncRememberedSessionStore = DesktopSyncRememberedSessionStore(),
) {
    private val syncMutex = Mutex()
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private val _state = kotlinx.coroutines.flow.MutableStateFlow(DesktopSyncState())
    val state: kotlinx.coroutines.flow.StateFlow<DesktopSyncState> = _state.asStateFlow()

    private var token: String? = null
    private var userId: String? = null
    private var vaultKey: ByteArray? = null
    private var snapshot: JsonObject? = null
    private var snapshotVersion = 0L
    private var granularSinceTimestamp = 0L
    private var lastLocalPushTimestamp = 0L
    private var lastSnapshotUploadTimestamp = 0L
    private var mayUploadInitialSnapshot = false
    private var lastSyncTimestamp = 0L
    private var localChangesPending = false
    private var autoSyncEnabled = false
    private var knownBookmarkIds = emptySet<String>()
    private val localTombstones = linkedMapOf<String, DesktopSyncTombstone>()
    private val decryptFailures = linkedMapOf<String, Int>()

    fun setEnabled(enabled: Boolean) {
        if (!enabled) signOut()
        _state.update { it.copy(enabled = enabled, error = null) }
    }

    fun setAutoSyncEnabled(enabled: Boolean) {
        autoSyncEnabled = enabled
        _state.update { it.copy(autoSyncEnabled = enabled) }
        persistCache()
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
        val newVaultKey = crypto.generateVaultKey()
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
                    wrappedVaultKey = crypto.wrapVaultKey(derived.wrappingKey, newVaultKey, normalizedEmail),
                ),
            )
            clearSyncMemory()
            establishSession(
                serverUrl = serverUrl,
                email = response.email,
                id = response.userId,
                accessToken = response.token,
                unlockedVaultKey = newVaultKey.copyOf(),
            )
            snapshot = emptyVaultSnapshot()
            localChangesPending = true
            mayUploadInitialSnapshot = true
            persistCache()
            _state.update {
                it.copy(message = "Account created. Run Sync now to initialize your encrypted phone vault.")
            }
        } finally {
            derived.clear()
            newVaultKey.fill(0)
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
        var additionalKeys: DesktopSyncCrypto.DerivedKeys? = null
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
                additionalKeys = crypto.deriveKeys(
                    password,
                    response.kdfSalt,
                    response.kdfMemoryKb,
                    response.kdfIterations,
                    response.kdfParallelism,
                )
                loginKeys = checkNotNull(additionalKeys)
            }
            val key = crypto.unwrapVaultKey(
                wrappingKey = loginKeys.wrappingKey,
                wrappedVaultKey = response.wrappedVaultKey,
                userId = response.userId,
                email = normalizedEmail,
            )
            unlockedKey = key
            clearSyncMemory()
            establishSession(
                serverUrl = serverUrl,
                email = normalizedEmail,
                id = response.userId,
                accessToken = response.token,
                unlockedVaultKey = key.copyOf(),
            )
            try {
                restoreLocalCache(response.userId, key, _state.value.serverUrl, normalizedEmail)
            } catch (error: Throwable) {
                rememberedSessionStore.clear()
                clearSyncMemory()
                _state.update {
                    it.copy(
                        signedIn = false,
                        email = null,
                        error = error.message ?: "The encrypted local sync cache could not be unlocked. Sign in again.",
                    )
                }
                throw error
            }
            try {
                pullAfterLogin()
            } catch (error: DesktopSyncException) {
                handleSessionExpiry(error)
                throw error
            }
        } finally {
            initialKeys.clear()
            additionalKeys?.clear()
            unlockedKey?.fill(0)
        }
    }

    /**
     * Restores a previously authenticated session from Linux Secret Service. The server validates
     * the bearer token before the cached vault key is unlocked. The master password is never saved.
     */
    suspend fun restoreRememberedSession(): Boolean {
        check(_state.value.enabled) { "Enable phone synchronization before restoring a saved session." }
        if (_state.value.signedIn) return true
        val remembered = try {
            rememberedSessionStore.load()
        } catch (error: Throwable) {
            _state.update { it.copy(error = error.message ?: "Unable to read the saved phone-sync session.") }
            return false
        } ?: return false

        val key = remembered.vaultKey
        var sessionEstablished = false
        return try {
            val normalizedServer = api.normalizeBaseUrl(remembered.serverUrl)
            val account = api.me(normalizedServer, remembered.accessToken)
            require(account.userId == remembered.userId) {
                "The saved phone-sync token belongs to a different account. Sign in again."
            }
            require(crypto.normalizeEmail(account.email) == crypto.normalizeEmail(remembered.email)) {
                "The saved phone-sync token email does not match the account. Sign in again."
            }
            clearSyncMemory()
            establishSession(
                serverUrl = normalizedServer,
                email = account.email,
                id = account.userId,
                accessToken = remembered.accessToken,
                unlockedVaultKey = key.copyOf(),
            )
            sessionEstablished = true
            restoreLocalCache(account.userId, key, normalizedServer, account.email)
            try {
                pullAfterLogin()
                _state.update {
                    it.copy(message = "Restored the encrypted phone-sync session from Linux Secret Service.")
                }
            } catch (error: DesktopSyncException) {
                if (error.statusCode == 401) {
                    handleSessionExpiry(error)
                    return false
                }
                _state.update { it.copy(error = error.message ?: "Unable to refresh the phone vault.") }
            } catch (error: Throwable) {
                _state.update { it.copy(error = error.message ?: "Unable to refresh the phone vault.") }
            }
            true
        } catch (error: DesktopSyncException) {
            if (error.statusCode == 401) {
                rememberedSessionStore.clear()
            }
            _state.update {
                it.copy(
                    signedIn = false,
                    email = null,
                    error = if (error.statusCode == 401) {
                        "The saved phone-sync session expired. Sign in again."
                    } else {
                        error.message ?: "Unable to restore the saved phone-sync session."
                    },
                )
            }
            false
        } catch (error: Throwable) {
            if (sessionEstablished) {
                rememberedSessionStore.clear()
                clearSyncMemory()
                _state.update {
                    it.copy(
                        signedIn = false,
                        email = null,
                        isSyncing = false,
                        conflict = null,
                        error = error.message ?: "The saved vault key could not unlock the local sync cache. Sign in again.",
                    )
                }
            } else {
                _state.update {
                    it.copy(error = error.message ?: "Unable to restore the saved phone-sync session.")
                }
            }
            false
        } finally {
            key.fill(0)
        }
    }

    suspend fun rotateMasterPassword(
        oldMasterPassword: CharArray,
        newMasterPassword: CharArray,
    ) = syncMutex.withLock {
        val activeToken = checkNotNull(token) { "Sign in to your Kon sync account first." }
        val activeUser = checkNotNull(userId) { "The sync account is not initialized." }
        val activeVaultKey = checkNotNull(vaultKey) { "The sync vault is locked." }
        require(newMasterPassword.isNotEmpty()) { "Enter a new master password." }
        require(!oldMasterPassword.contentEquals(newMasterPassword)) { "The new master password must be different." }

        val account = try {
            api.me(_state.value.serverUrl, activeToken)
        } catch (error: DesktopSyncException) {
            handleSessionExpiry(error)
            throw error
        }
        require(account.userId == activeUser) { "The sync server returned a different account identity." }
        crypto.validateKdfParams(
            account.kdfSalt,
            account.kdfMemoryKb,
            account.kdfIterations,
            account.kdfParallelism,
        )
        val oldKeys = crypto.deriveKeys(
            oldMasterPassword,
            account.kdfSalt,
            account.kdfMemoryKb,
            account.kdfIterations,
            account.kdfParallelism,
        )
        val newSalt = crypto.generateKdfSaltBase64()
        val newKeys = crypto.deriveKeys(
            newMasterPassword,
            newSalt,
            DesktopSyncCrypto.DEFAULT_KDF_MEMORY_KB,
            DesktopSyncCrypto.DEFAULT_KDF_ITERATIONS,
            DesktopSyncCrypto.DEFAULT_KDF_PARALLELISM,
        )
        var verifiedVaultKey: ByteArray? = null
        try {
            verifiedVaultKey = crypto.unwrapVaultKey(
                wrappingKey = oldKeys.wrappingKey,
                wrappedVaultKey = account.wrappedVaultKey,
                userId = activeUser,
                email = account.email,
            )
            check(MessageDigest.isEqual(verifiedVaultKey, activeVaultKey)) {
                "The old password did not unlock this desktop's active phone vault."
            }
            val newWrappedVaultKey = crypto.wrapVaultKey(
                wrappingKey = newKeys.wrappingKey,
                vaultKey = verifiedVaultKey,
                aadSubject = activeUser,
            )
            try {
                api.rotatePassword(
                    _state.value.serverUrl,
                    activeToken,
                    DesktopRotatePasswordRequest(
                    oldClientAuthKey = oldKeys.clientAuthKeyBase64,
                    newClientAuthKey = newKeys.clientAuthKeyBase64,
                    newKdfSalt = newSalt,
                    newKdfMemoryKb = DesktopSyncCrypto.DEFAULT_KDF_MEMORY_KB,
                    newKdfIterations = DesktopSyncCrypto.DEFAULT_KDF_ITERATIONS,
                    newKdfParallelism = DesktopSyncCrypto.DEFAULT_KDF_PARALLELISM,
                        newWrappedVaultKey = newWrappedVaultKey,
                    ),
                )
            } catch (error: DesktopSyncException) {
                handleSessionExpiry(error)
                throw error
            }
            _state.update { it.copy(message = "Master password changed. Your encrypted phone vault was not re-encrypted.") }
        } finally {
            verifiedVaultKey?.fill(0)
            oldKeys.clear()
            newKeys.clear()
        }
    }

    fun generateRecoveryKit(): Pair<String, String> {
        val accountEmail = checkNotNull(_state.value.email) { "Sign in to your Kon sync account first." }
        val accountId = checkNotNull(userId) { "The sync account is not initialized." }
        val activeKey = checkNotNull(vaultKey) { "The sync vault is locked." }.copyOf()
        val (recoveryCode, recoveryKey) = crypto.generateRecoveryCode()
        return try {
            val kit = crypto.exportRecoveryKit(
                email = accountEmail,
                userId = accountId,
                syncUrl = _state.value.serverUrl,
                vaultKey = activeKey,
                recoveryKey = recoveryKey,
            )
            recoveryCode to kit
        } finally {
            activeKey.fill(0)
            recoveryKey.fill(0)
        }
    }

    fun inspectRecoveryKit(recoveryKitJson: String, recoveryCode: String): DesktopSyncCrypto.RecoveryKitDocument {
        val recoveryKey = crypto.parseRecoveryCode(recoveryCode)
        return try {
            val (document, recoveredVaultKey) = crypto.importRecoveryKit(recoveryKitJson, recoveryKey)
            try {
                require(recoveredVaultKey.size == 32) { "The recovery kit contains an invalid vault key." }
                document
            } finally {
                recoveredVaultKey.fill(0)
            }
        } finally {
            recoveryKey.fill(0)
        }
    }

    /**
     * Synchronizes both Kon wire protocols in the same order as Android:
     * 1. Download/merge a newer full vault snapshot.
     * 2. Pull every encrypted /api/items page and apply history, category, favorite and bookmark records.
     * 3. Push changed records and deletion tombstones.
     * 4. Upload the complete 11-section snapshot with optimistic version checking.
     *
     * All local sync metadata is cached in an AES-GCM envelope encrypted by the account vault key.
     */
    suspend fun syncNow(
        localLibrary: List<DesktopLibraryItem>? = null,
        localCategories: List<DesktopLibraryCategory> = emptyList(),
        localDeletedCategorySyncIds: Collection<String> = emptyList(),
    ) = syncMutex.withLock {
        localLibrary?.let { mergeLocalLibrary(it, localCategories, localDeletedCategorySyncIds) }
        performSync(forceSnapshotOverwrite = false)
    }

    suspend fun resolveConflict(resolution: DesktopConflictResolution) = syncMutex.withLock {
        val activeToken = checkNotNull(token) { "Sign in to your Kon sync account first." }
        val activeUser = checkNotNull(userId) { "The sync account is not initialized." }
        val activeKey = checkNotNull(vaultKey) { "The sync vault is locked." }
        val serverUrl = _state.value.serverUrl
        _state.update { it.copy(isSyncing = true, error = null, message = "Resolving phone-vault conflict…") }
        try {
            when (resolution) {
                DesktopConflictResolution.KEEP_DESKTOP -> {
                    performSync(forceSnapshotOverwrite = true)
                }
                DesktopConflictResolution.USE_PHONE -> {
                    val remote = downloadLatestSnapshot(serverUrl, activeToken, activeUser, activeKey)
                        ?: throw IllegalStateException("The phone does not have a vault snapshot to restore.")
                    snapshot = remote.second
                    snapshotVersion = remote.first.version
                    localChangesPending = false
                    localTombstones.clear()
                    granularSinceTimestamp = 0L
                    lastLocalPushTimestamp = System.currentTimeMillis()
                    knownBookmarkIds = DesktopGranularVaultAdapter.knownBookmarkIds(remote.second)
                    lastSnapshotUploadTimestamp = System.currentTimeMillis()
                    mayUploadInitialSnapshot = true
                    performSync(forceSnapshotOverwrite = false)
                    _state.update {
                        it.copy(
                            conflict = null,
                            message = "Phone vault restored to this desktop.",
                        )
                    }
                }
                DesktopConflictResolution.MERGE_BOTH -> {
                    val remote = downloadLatestSnapshot(serverUrl, activeToken, activeUser, activeKey)
                        ?: throw IllegalStateException("The phone does not have a vault snapshot to merge.")
                    val local = snapshot ?: emptyVaultSnapshot()
                    snapshot = DesktopGranularVaultAdapter.mergeSnapshots(remote.second, local, localSnapshotMergeSinceTimestamp())
                    snapshotVersion = remote.first.version
                    if (lastSnapshotUploadTimestamp == 0L) granularSinceTimestamp = 0L
                    localChangesPending = true
                    persistCache()
                    performSync(forceSnapshotOverwrite = false)
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            if (error is DesktopSyncException) handleSessionExpiry(error)
            val message = if (error is DesktopSyncException && error.statusCode == 401) {
                "Session expired. Sign in again to continue phone synchronization."
            } else {
                error.message ?: "Unable to resolve the sync conflict."
            }
            _state.update { it.copy(error = message, message = null) }
            throw error
        } finally {
            _state.update { it.copy(isSyncing = false) }
        }
    }

    fun addFavorite(manga: Manga) {
        val current = snapshot ?: return
        val categories = current["categories"].asArray().orEmpty().toMutableList()
        var defaultCategory = categories.firstOrNull { (it as? JsonObject)?.stringValue("sync_id") == DEFAULT_CATEGORY_SYNC_ID }
            as? JsonObject
        if (defaultCategory == null) {
            val now = System.currentTimeMillis()
            val nextCategoryId = (categories.maxOfOrNull {
                (it as? JsonObject)?.longValue("category_id")?.toInt() ?: 0
            } ?: 0) + 1
            defaultCategory = buildJsonObject {
                put("category_id", nextCategoryId)
                put("created_at", now)
                put("sort_key", 0)
                put("title", "Default")
                put("order", "NEWEST")
                put("track", true)
                put("show_in_lib", true)
                put("updated_at", now)
                put("sync_id", DEFAULT_CATEGORY_SYNC_ID)
            }
            categories += defaultCategory
        }
        val categoryId = defaultCategory.longValue("category_id")?.toInt() ?: 1
        val favourites = current["favourites"].asArray().orEmpty().toMutableList()
        val existing = favourites.any { element ->
            val favourite = element as? JsonObject ?: return@any false
            favourite.longValue("manga_id") == manga.id &&
                favourite.categorySyncId() == DEFAULT_CATEGORY_SYNC_ID
        }
        if (!existing) {
            val now = System.currentTimeMillis()
            val sortKey = (favourites.maxOfOrNull { (it as? JsonObject)?.longValue("sort_key")?.toInt() ?: -1 } ?: -1) + 1
            favourites += buildJsonObject {
                put("manga_id", manga.id)
                put("category_id", categoryId)
                put("sort_key", sortKey)
                put("pinned", false)
                put("created_at", now)
                put("manga", mangaBackup(manga))
                put("category_sync_id", DEFAULT_CATEGORY_SYNC_ID)
            }
        }
        snapshot = current.withArrays(
            "categories" to JsonArray(categories),
            "favourites" to JsonArray(favourites),
        )
        localChangesPending = true
        persistCache()
    }

    fun removeFavorite(mangaId: Long, categorySyncId: String) {
        val current = snapshot ?: return
        val favourites = current["favourites"].asArray().orEmpty()
        val target = favourites.firstOrNull {
            val favourite = it as? JsonObject ?: return@firstOrNull false
            favourite.longValue("manga_id") == mangaId && favourite.categorySyncId() == categorySyncId
        } as? JsonObject ?: return
        val deletedAt = System.currentTimeMillis()
        val tombstone = DesktopGranularVaultAdapter.favouriteTombstone(target, deletedAt)
        localTombstones[tombstone.id] = tombstone
        snapshot = current.withArrays(
            "favourites" to JsonArray(favourites.filterNot { it == target }),
        )
        localChangesPending = true
        persistCache()
    }

    fun removeHistory(mangaId: Long) {
        val current = snapshot ?: return
        val history = current["history"].asArray().orEmpty()
        val target = history.firstOrNull { (it as? JsonObject)?.longValue("manga_id") == mangaId } as? JsonObject ?: return
        val tombstone = DesktopGranularVaultAdapter.historyTombstone(target, System.currentTimeMillis())
        localTombstones[tombstone.id] = tombstone
        snapshot = current.withArrays(
            "history" to JsonArray(history.filterNot { it == target }),
        )
        localChangesPending = true
        persistCache()
    }

    fun removeCategory(syncId: String) {
        require(syncId.isNotBlank()) { "A category sync ID is required." }
        val current = snapshot ?: return
        val categories = current["categories"].asArray().orEmpty()
        val category = categories.firstOrNull {
            (it as? JsonObject)?.stringValue("sync_id") == syncId
        } as? JsonObject ?: buildJsonObject {
            // The category may already be absent from the cached snapshot while an offline
            // deletion still needs to be replayed against the current server snapshot.
            put("category_id", 0)
            put("created_at", 0L)
            put("sort_key", 0)
            put("title", "")
            put("order", "NEWEST")
            put("track", true)
            put("show_in_lib", true)
            put("updated_at", 0L)
            put("sync_id", syncId)
        }
        val deletedAt = System.currentTimeMillis()
        val categoryTombstone = DesktopGranularVaultAdapter.categoryTombstone(category, deletedAt)
        localTombstones[categoryTombstone.id] = categoryTombstone

        val favourites = current["favourites"].asArray().orEmpty()
        val removedFavourites = favourites.filter {
            (it as? JsonObject)?.categorySyncId() == syncId
        }
        removedFavourites.forEach { element ->
            val favourite = element as? JsonObject ?: return@forEach
            val tombstone = DesktopGranularVaultAdapter.favouriteTombstone(favourite, deletedAt)
            localTombstones[tombstone.id] = tombstone
        }
        snapshot = current.withArrays(
            "categories" to JsonArray(categories.filterNot {
                (it as? JsonObject)?.stringValue("sync_id") == syncId
            }),
            "favourites" to JsonArray(favourites - removedFavourites.toSet()),
        )
        localChangesPending = true
        persistCache()
    }

    fun recordReadingProgress(manga: Manga, chapter: MangaChapter, pageIndex: Int, pageCount: Int) {
        val current = snapshot ?: return
        val history = current["history"].asArray().orEmpty().toMutableList()
        val existing = history.firstOrNull { (it as? JsonObject)?.longValue("manga_id") == manga.id } as? JsonObject
        val now = System.currentTimeMillis()
        val createdAt = existing?.longValue("created_at") ?: now
        val progress = if (pageCount > 0) ((pageIndex + 1).toFloat() / pageCount).coerceIn(0f, 1f) else 0f
        val replacement = buildJsonObject {
            put("manga_id", manga.id)
            put("created_at", createdAt)
            put("updated_at", now)
            put("chapter_id", chapter.id)
            put("page", pageIndex.coerceAtLeast(0))
            put("scroll", 0f)
            put("percent", progress)
            put("chapters", manga.chapters?.size ?: pageCount)
            put("manga", mangaBackup(manga))
        }
        if (existing == null) history += replacement
        else history[history.indexOf(existing)] = replacement
        snapshot = current.withArrays("history" to JsonArray(history))
        localChangesPending = true
        persistCache()
    }

    fun addBookmark(
        manga: Manga,
        chapter: MangaChapter,
        page: MangaPage,
        pageIndex: Int,
        pageCount: Int,
        imageUrl: String,
    ) {
        val current = snapshot ?: return
        val mangaJson = mangaBackup(manga)
        val tags = mangaJson["tags"].asArray().orEmpty()
        val mangaWithoutTags = mangaJson.withoutTags()
        val bookmarks = current["bookmarks"].asArray().orEmpty().toMutableList()
        val groupIndex = bookmarks.indexOfFirst {
            ((it as? JsonObject)?.get("manga") as? JsonObject)?.longValue("id") == manga.id
        }
        val oldGroup = bookmarks.getOrNull(groupIndex) as? JsonObject
        val pages = oldGroup?.get("bookmarks").asArray().orEmpty().toMutableList()
        val now = System.currentTimeMillis()
        val bookmark = buildJsonObject {
            put("manga_id", manga.id)
            put("page_id", page.id)
            put("chapter_id", chapter.id)
            put("page", pageIndex)
            put("scroll", 0)
            put("image_url", imageUrl)
            put("created_at", now)
            put("percent", if (pageCount > 0) ((pageIndex + 1).toFloat() / pageCount).coerceIn(0f, 1f) else 0f)
        }
        val previous = pages.indexOfFirst { (it as? JsonObject)?.longValue("page_id") == page.id }
        if (previous >= 0) pages[previous] = bookmark else pages += bookmark
        val group = buildJsonObject {
            put("manga", mangaWithoutTags)
            put("tags", JsonArray(tags))
            put("bookmarks", JsonArray(pages))
        }
        if (groupIndex >= 0) bookmarks[groupIndex] = group else bookmarks += group
        snapshot = current.withArrays("bookmarks" to JsonArray(bookmarks))
        localChangesPending = true
        persistCache()
    }

    fun removeBookmark(mangaId: Long, pageId: Long) {
        val current = snapshot ?: return
        val groups = current["bookmarks"].asArray().orEmpty().toMutableList()
        val groupIndex = groups.indexOfFirst {
            ((it as? JsonObject)?.get("manga") as? JsonObject)?.longValue("id") == mangaId
        }
        if (groupIndex < 0) return
        val group = groups[groupIndex] as? JsonObject ?: return
        val pages = group["bookmarks"].asArray().orEmpty()
        if (pages.none { (it as? JsonObject)?.longValue("page_id") == pageId }) return
        val deletedAt = System.currentTimeMillis()
        val tombstonePayload = buildJsonObject {
            put("type", "bookmark_tombstone")
            put("manga_id", mangaId)
            put("page_id", pageId)
            put("deleted_at", deletedAt)
        }
        val tombstoneId = DesktopGranularVaultAdapter.bookmarkId(mangaId, pageId)
        localTombstones[tombstoneId] = DesktopSyncTombstone(
            id = tombstoneId,
            deletedAt = deletedAt,
            payload = tombstonePayload,
        )
        val remaining = pages.filterNot { (it as? JsonObject)?.longValue("page_id") == pageId }
        if (remaining.isEmpty()) groups.removeAt(groupIndex)
        else groups[groupIndex] = JsonObject(group.toMutableMap() + ("bookmarks" to JsonArray(remaining)))
        snapshot = current.withArrays("bookmarks" to JsonArray(groups))
        localChangesPending = true
        persistCache()
    }

    /**
     * Brings locally-read or locally-favorited desktop items into the shared phone snapshot.
     * Existing phone records win unless the desktop copy has a newer timestamp.
     */
    fun mergeLocalLibrary(
        items: List<DesktopLibraryItem>,
        localCategories: List<DesktopLibraryCategory> = emptyList(),
        localDeletedCategorySyncIds: Collection<String> = emptyList(),
    ) {
        var current = snapshot ?: return
        for (syncId in localDeletedCategorySyncIds.distinct()) {
            removeCategory(syncId)
            current = snapshot ?: current
        }
        val pushAll = lastLocalPushTimestamp <= 0L
        val existingCategories = current["categories"].asArray().orEmpty().toMutableList()
        val categoryIds = existingCategories.mapNotNull { element ->
            val value = element as? JsonObject ?: return@mapNotNull null
            value.stringValue("sync_id")?.let { it to value }
        }.toMap().toMutableMap()
        var nextCategoryId = (existingCategories.maxOfOrNull {
            (it as? JsonObject)?.longValue("category_id")?.toInt() ?: 0
        } ?: 0) + 1

        // Merge the desktop's category definitions first so favorite rows can reference stable sync IDs.
        for (local in localCategories) {
            val old = categoryIds[local.syncId]
            if (old != null && !pushAll && local.updatedAt < lastLocalPushTimestamp) continue
            val categoryId = old?.longValue("category_id")?.toInt() ?: nextCategoryId++
            val createdAt = old?.longValue("created_at") ?: local.createdAt
            val updatedAt = maxOf(local.updatedAt, old?.longValue("updated_at") ?: 0L)
            val replacement = buildJsonObject {
                put("category_id", categoryId)
                put("created_at", createdAt)
                put("sort_key", local.sortKey)
                put("title", local.title)
                put("order", local.order)
                put("track", local.isTrackingEnabled)
                put("show_in_lib", local.isVisibleInLibrary)
                put("deleted_at", 0)
                put("updated_at", updatedAt)
                put("sync_id", local.syncId)
            }
            existingCategories.removeAll {
                (it as? JsonObject)?.stringValue("sync_id") == local.syncId
            }
            existingCategories += replacement
            categoryIds[local.syncId] = replacement
        }

        val changedLocalItems = items.filter { item ->
            item.id.startsWith("remote:") &&
                item.sourceName != null &&
                item.url != null &&
                (pushAll || item.updatedAt >= lastLocalPushTimestamp)
        }
        val needsDefaultCategory = changedLocalItems.any { it.isFavorite && it.categorySyncIds.isEmpty() }
        if (needsDefaultCategory && DEFAULT_CATEGORY_SYNC_ID !in categoryIds) {
            val now = System.currentTimeMillis()
            val defaultCategory = buildJsonObject {
                put("category_id", nextCategoryId++)
                put("created_at", now)
                put("sort_key", -1)
                put("title", "Default")
                put("order", "NEWEST")
                put("track", true)
                put("show_in_lib", true)
                put("deleted_at", 0)
                put("updated_at", now)
                put("sync_id", DEFAULT_CATEGORY_SYNC_ID)
            }
            existingCategories += defaultCategory
            categoryIds[DEFAULT_CATEGORY_SYNC_ID] = defaultCategory
        }

        val favourites = current["favourites"].asArray().orEmpty().toMutableList()
        val history = current["history"].asArray().orEmpty().toMutableList()

        for (item in changedLocalItems) {
            val mangaId = remoteId(item.id)
            val manga = localMangaBackup(item)
            val targets = if (item.isFavorite) {
                item.categorySyncIds.ifEmpty { listOf(DEFAULT_CATEGORY_SYNC_ID) }.distinct()
            } else {
                emptyList()
            }
            val existingForManga = favourites.mapNotNull { element ->
                (element as? JsonObject)?.takeIf { it.longValue("manga_id") == mangaId }
            }
            existingForManga.filter { old ->
                old.categorySyncId() !in targets
            }.forEach { stale ->
                val tombstone = DesktopGranularVaultAdapter.favouriteTombstone(stale, item.updatedAt)
                localTombstones[tombstone.id] = tombstone
                favourites.removeAll { it == stale }
            }

            for (categorySyncId in targets) {
                val category = categoryIds[categorySyncId] ?: continue
                val categoryId = category.longValue("category_id") ?: continue
                val oldIndex = favourites.indexOfFirst {
                    val old = it as? JsonObject ?: return@indexOfFirst false
                    old.longValue("manga_id") == mangaId && old.categorySyncId() == categorySyncId
                }
                val old = favourites.getOrNull(oldIndex) as? JsonObject
                val favoriteCreatedAt = old?.longValue("created_at") ?: item.addedAt
                val favorite = buildJsonObject {
                    put("manga_id", mangaId)
                    put("category_id", categoryId)
                    put("sort_key", old?.longValue("sort_key")?.toInt() ?: 0)
                    put("pinned", item.isPinned)
                    put("created_at", favoriteCreatedAt)
                    put("updated_at", maxOf(item.updatedAt, old?.longValue("updated_at") ?: 0L))
                    put("manga", manga)
                    put("category_sync_id", categorySyncId)
                }
                if (oldIndex < 0) favourites += favorite else favourites[oldIndex] = favorite
            }

            if (item.lastReadAt > 0L) {
                val read = buildJsonObject {
                    put("manga_id", mangaId)
                    put("created_at", item.addedAt)
                    put("updated_at", item.lastReadAt)
                    put("chapter_id", item.chapterId)
                    put("page", item.pageIndex)
                    put("scroll", 0f)
                    put(
                        "percent",
                        if (item.pageCount > 0) ((item.pageIndex + 1).toFloat() / item.pageCount).coerceIn(0f, 1f) else 0f,
                    )
                    put("chapters", item.pageCount)
                    put("manga", manga)
                }
                val index = history.indexOfFirst {
                    (it as? JsonObject)?.longValue("manga_id") == mangaId
                }
                if (index < 0) history += read
                else if (((history[index] as? JsonObject)?.longValue("updated_at") ?: 0L) <= item.lastReadAt) {
                    history[index] = read
                }
            }
        }

        current = current.withArrays(
            "categories" to JsonArray(existingCategories),
            "favourites" to JsonArray(favourites),
            "history" to JsonArray(history),
        )
        if (current != snapshot) {
            snapshot = current
            localChangesPending = true
            persistCache()
        }
    }

    fun syncedCategories(): List<DesktopLibraryCategory> {
        val current = snapshot ?: return emptyList()
        return current["categories"].asArray().orEmpty().mapNotNull { element ->
            val category = element as? JsonObject ?: return@mapNotNull null
            val syncId = category.stringValue("sync_id") ?: return@mapNotNull null
            DesktopLibraryCategory(
                syncId = syncId,
                title = category.stringValue("title") ?: return@mapNotNull null,
                sortKey = category.longValue("sort_key")?.toInt() ?: 0,
                order = category.stringValue("order") ?: "NEWEST",
                createdAt = category.longValue("created_at") ?: 0L,
                updatedAt = category.longValue("updated_at") ?: category.longValue("created_at") ?: 0L,
                isTrackingEnabled = category["track"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: true,
                isVisibleInLibrary = category["show_in_lib"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: true,
            )
        }.sortedBy { it.sortKey }
    }

    fun syncedManga(): List<DesktopSyncedManga> {
        val current = snapshot ?: return emptyList()
        val favouriteRows = current["favourites"].asArray().orEmpty().mapNotNull { element ->
            val favourite = element as? JsonObject ?: return@mapNotNull null
            val manga = favourite["manga"].asMangaRecord(isHistory = false) ?: return@mapNotNull null
            manga to favourite
        }
        val favourites = favouriteRows
            .groupBy { (manga, _) -> manga.sourceName to manga.id }
            .values
            .map { rows ->
                val first = rows.first().first
                first.copy(
                    categorySyncIds = rows.mapNotNull { (_, favourite) ->
                        favourite.categorySyncId().takeIf { it.isNotBlank() }
                    }.distinct(),
                    isPinned = rows.any { (_, favourite) ->
                        favourite["pinned"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
                    },
                )
            }
        val history = current["history"].asArray().orEmpty().mapNotNull { record ->
            (record as? JsonObject)?.get("manga")?.asMangaRecord(isHistory = true)
        }
        return (favourites + history).distinctBy { it.sourceName to it.id }
    }

    fun syncedBookmarks(): List<DesktopSyncedBookmark> {
        val current = snapshot ?: return emptyList()
        return current["bookmarks"].asArray().orEmpty().flatMap { groupElement ->
            val group = groupElement as? JsonObject ?: return@flatMap emptyList()
            val manga = group["manga"] as? JsonObject ?: return@flatMap emptyList()
            group["bookmarks"].asArray().orEmpty().mapNotNull { element ->
                val item = element as? JsonObject ?: return@mapNotNull null
                desktopSyncedBookmarkFromVaultRecord(manga, item)
            }
        }
    }

    fun signOut() {
        rememberedSessionStore.clear()
        clearSyncMemory()
        _state.update { previous ->
            DesktopSyncState(
                enabled = previous.enabled,
                serverUrl = previous.serverUrl,
                autoSyncEnabled = autoSyncEnabled,
                message = if (previous.enabled) "Signed out. The encrypted local cache and phone vault are unchanged." else null,
            )
        }
    }

    private suspend fun performSync(forceSnapshotOverwrite: Boolean) {
        val activeToken = checkNotNull(token) { "Sign in to your Kon sync account first." }
        val activeUser = checkNotNull(userId) { "The sync account is not initialized." }
        val activeKey = checkNotNull(vaultKey) { "The sync vault is locked." }
        val serverUrl = _state.value.serverUrl
        _state.update { it.copy(isSyncing = true, error = null, message = "Synchronizing encrypted phone data…") }

        var workingSnapshot = snapshot ?: emptyVaultSnapshot()
        var version = snapshotVersion
        var conflictVersion = 0L
        var succeeded = false
        try {
            for (attempt in 0 until MAX_CONFLICT_RETRIES) {
                val meta = api.vaultMeta(serverUrl, activeToken)
                val remoteVersion = if (meta.exists) meta.version ?: 0L else 0L
                conflictVersion = remoteVersion

                if (meta.exists) mayUploadInitialSnapshot = true
                if (forceSnapshotOverwrite && attempt == 0) mayUploadInitialSnapshot = true

                if (
                    !(forceSnapshotOverwrite && attempt == 0) &&
                    meta.exists &&
                    (version == 0L || remoteVersion > version)
                ) {
                    val remote = downloadLatestSnapshot(serverUrl, activeToken, activeUser, activeKey)
                        ?: throw IllegalStateException("The sync server reported a vault but returned no snapshot.")
                    val needsGranularRebase = lastSnapshotUploadTimestamp == 0L
                    workingSnapshot = if (localChangesPending) {
                        DesktopGranularVaultAdapter.mergeSnapshots(
                            remote.second,
                            workingSnapshot,
                            localSnapshotMergeSinceTimestamp(),
                        )
                    } else {
                        remote.second
                    }
                    if (needsGranularRebase) granularSinceTimestamp = 0L
                    version = remote.first.version
                    if (lastLocalPushTimestamp == 0L && knownBookmarkIds.isEmpty()) {
                        knownBookmarkIds = DesktopGranularVaultAdapter.knownBookmarkIds(remote.second)
                    }
                } else if (!meta.exists && version > 0L) {
                    throw IllegalStateException("The sync server no longer has the vault version stored by this desktop.")
                }

                val granular = syncGranularItems(
                    serverUrl = serverUrl,
                    accessToken = activeToken,
                    accountId = activeUser,
                    key = activeKey,
                    startingSnapshot = workingSnapshot,
                    pullRemoteItems = !(forceSnapshotOverwrite && attempt == 0),
                    forceAllLocalRecords = forceSnapshotOverwrite && attempt == 0,
                )
                workingSnapshot = granular.snapshot
                granularSinceTimestamp = granular.itemsSinceTimestamp
                lastLocalPushTimestamp = granular.lastLocalPushTimestamp
                knownBookmarkIds = granular.knownBookmarkIds
                decryptFailures.clear()
                decryptFailures.putAll(granular.decryptFailures)
                localTombstones.clear()
                localTombstones.putAll(granular.remainingTombstones)
                localChangesPending = localChangesPending || granular.remoteChangesApplied
                workingSnapshot = DesktopGranularVaultAdapter.applyLocalTombstones(
                    workingSnapshot,
                    localTombstones.values,
                )
                snapshot = workingSnapshot
                snapshotVersion = version
                check(persistCache()) {
                    "The merged phone data could not be saved to the encrypted local cache."
                }

                // An existing phone account may have granular records before its first full snapshot.
                // Desktop cannot reconstruct Android-only settings/tracking data from /api/items, so it
                // must not initialize that snapshot with empty defaults unless this desktop created
                // the account or the user explicitly chose Keep desktop.
                if (!meta.exists && version == 0L && !mayUploadInitialSnapshot && !forceSnapshotOverwrite) {
                    snapshot = workingSnapshot
                    lastSyncTimestamp = System.currentTimeMillis()
                    localChangesPending = true
                    check(persistCache()) {
                        "Granular sync completed, but the encrypted local sync cache could not be saved."
                    }
                    _state.update {
                        it.copy(
                            remoteVersion = 0L,
                            itemsSinceTimestamp = granularSinceTimestamp,
                            lastSyncedAt = lastSyncTimestamp,
                            conflict = null,
                            error = null,
                            message = "Encrypted library records synchronized. Waiting for the phone's first full-vault snapshot; phone-only settings and tracking were not overwritten.",
                        )
                    }
                    succeeded = true
                    break
                }

                // The phone's syncAll flow uploads the full 11-section backup after granular deltas.
                // Desktop uploads a consolidated snapshot only when a phone snapshot already exists
                // or this desktop created the account, preserving Android-only data on first sync.
                val snapshotBytes = json.encodeToString(JsonObject.serializer(), workingSnapshot)
                    .toByteArray(Charsets.UTF_8)
                val encrypted = try {
                    crypto.encryptSnapshotBlob(activeKey, snapshotBytes, activeUser)
                } finally {
                    snapshotBytes.fill(0)
                }

                val expectedVersion = if (forceSnapshotOverwrite && attempt == 0) null else version.takeIf { it > 0L }
                val upload = try {
                    api.uploadVault(serverUrl, activeToken, encrypted, expectedVersion)
                } catch (error: DesktopSyncException) {
                    if (error.statusCode != 412) throw error
                    localChangesPending = true
                    snapshot = workingSnapshot
                    persistCache()
                    if (attempt == MAX_CONFLICT_RETRIES - 1) {
                        _state.update {
                            it.copy(
                                conflict = DesktopSyncConflict(
                                    remoteVersion = conflictVersion,
                                    message = "The phone vault changed during sync. Choose how to resolve both versions.",
                                ),
                                message = null,
                                error = null,
                            )
                        }
                    }
                    continue
                } finally {
                    encrypted.fill(0)
                }

                snapshot = workingSnapshot
                snapshotVersion = upload.version
                lastSyncTimestamp = System.currentTimeMillis()
                lastSnapshotUploadTimestamp = lastSyncTimestamp
                mayUploadInitialSnapshot = false
                localChangesPending = false
                localTombstones.clear()
                check(persistCache()) {
                    "The remote vault was uploaded, but the encrypted local sync cache could not be saved."
                }
                _state.update {
                    it.copy(
                        remoteVersion = snapshotVersion,
                        itemsSinceTimestamp = granularSinceTimestamp,
                        lastSyncedAt = lastSyncTimestamp,
                        conflict = null,
                        error = null,
                        message = if (granular.decryptWarningCount > 0) {
                            "Sync completed; ${granular.decryptWarningCount} unreadable item(s) were skipped after repeated failures."
                        } else {
                            "Phone and desktop libraries synchronized."
                        },
                    )
                }
                succeeded = true
                break
            }
            if (!succeeded && _state.value.conflict == null) {
                _state.update {
                    it.copy(
                        conflict = DesktopSyncConflict(
                            remoteVersion = conflictVersion,
                            message = "The phone vault changed repeatedly during synchronization.",
                        ),
                        error = null,
                        message = null,
                    )
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            if (error is DesktopSyncException) handleSessionExpiry(error)
            val message = if (error is DesktopSyncException && error.statusCode == 401) {
                "Session expired. Sign in again to continue phone synchronization."
            } else {
                error.message ?: "Synchronization failed."
            }
            _state.update { it.copy(error = message, message = null) }
            throw error
        } finally {
            _state.update { it.copy(isSyncing = false) }
        }
    }

    private data class GranularResult(
        val snapshot: JsonObject,
        val itemsSinceTimestamp: Long,
        val lastLocalPushTimestamp: Long,
        val knownBookmarkIds: Set<String>,
        val decryptFailures: Map<String, Int>,
        val remainingTombstones: Map<String, DesktopSyncTombstone>,
        val remoteChangesApplied: Boolean,
        val decryptWarningCount: Int,
    )

    private suspend fun syncGranularItems(
        serverUrl: String,
        accessToken: String,
        accountId: String,
        key: ByteArray,
        startingSnapshot: JsonObject,
        pullRemoteItems: Boolean = true,
        forceAllLocalRecords: Boolean = false,
    ): GranularResult {
        var nextCursor: String? = null
        var serverTimestamp = granularSinceTimestamp
        var pages = 0
        val pulledItems = ArrayList<DesktopVaultItem>()

        if (pullRemoteItems) {
            do {
                val page = api.getItems(
                    baseUrl = serverUrl,
                    token = accessToken,
                    sinceTimestampMs = granularSinceTimestamp.takeIf { it > 0L },
                    cursor = nextCursor,
                )
                pulledItems += page.items
                serverTimestamp = maxOf(serverTimestamp, page.serverTimestamp)
                pages++
                check(pages <= MAX_GRANULAR_PULL_PAGES) {
                    "Exceeded the maximum number of phone sync pages ($MAX_GRANULAR_PULL_PAGES)."
                }
                nextCursor = page.nextCursor.takeIf { page.hasMore && !it.isNullOrBlank() }
            } while (nextCursor != null)
        }

        val updatedFailures = decryptFailures.toMutableMap()
        val decodedItems = ArrayList<Pair<DesktopVaultItem, JsonObject>>(pulledItems.size)
        var skippedCorrupt = 0
        for (item in pulledItems) {
            val plaintext = try {
                crypto.decryptEnvelope(
                    key = key,
                    envelope = item.encryptedPayload,
                    aad = DesktopGranularVaultAdapter.itemAad(accountId, item.id),
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: GeneralSecurityException) {
                val attempts = (updatedFailures[item.id] ?: 0) + 1
                if (attempts < MAX_DECRYPT_ATTEMPTS) {
                    updatedFailures[item.id] = attempts
                    decryptFailures[item.id] = attempts
                    persistCache()
                    throw IllegalStateException(
                        "Sync paused: item ${item.id} could not be decrypted (attempt $attempts/$MAX_DECRYPT_ATTEMPTS).",
                        error,
                    )
                }
                updatedFailures.remove(item.id)
                decryptFailures.remove(item.id)
                skippedCorrupt++
                continue
            } catch (error: IllegalArgumentException) {
                val attempts = (updatedFailures[item.id] ?: 0) + 1
                if (attempts < MAX_DECRYPT_ATTEMPTS) {
                    updatedFailures[item.id] = attempts
                    decryptFailures[item.id] = attempts
                    persistCache()
                    throw IllegalStateException(
                        "Sync paused: item ${item.id} has an invalid encrypted envelope (attempt $attempts/$MAX_DECRYPT_ATTEMPTS).",
                        error,
                    )
                }
                updatedFailures.remove(item.id)
                skippedCorrupt++
                continue
            }

            val payload = try {
                json.parseToJsonElement(plaintext.toString(Charsets.UTF_8)) as? JsonObject
            } catch (_: SerializationException) {
                null
            } finally {
                plaintext.fill(0)
            }
            if (payload == null || payload.stringValue("type") == null) continue
            updatedFailures.remove(item.id)
            decryptFailures.remove(item.id)
            decodedItems += item to payload
        }

        val ordered = decodedItems.sortedBy { (_, payload) ->
            when (payload.stringValue("type")) {
                "category" -> 0
                "history" -> 1
                "favourite" -> 2
                "bookmark", "bookmark_tombstone" -> 3
                else -> 4
            }
        }
        var updatedSnapshot = startingSnapshot
        var remoteChanges = false
        for ((item, payload) in ordered) {
            val applied = DesktopGranularVaultAdapter.apply(updatedSnapshot, item, payload)
            updatedSnapshot = applied.snapshot
            remoteChanges = remoteChanges || applied.changed
        }

        val pushStartTimestamp = System.currentTimeMillis()
        val pendingTombstones = localTombstones.toMap()
        val outgoing = DesktopGranularVaultAdapter.buildUpserts(
            snapshot = updatedSnapshot,
            userId = accountId,
            vaultKey = key,
            crypto = crypto,
            lastLocalPushTimestamp = lastLocalPushTimestamp,
            forceAll = forceAllLocalRecords || lastLocalPushTimestamp == 0L,
            tombstones = pendingTombstones.values.toList(),
            knownBookmarkIds = knownBookmarkIds,
        )
        // Keep tombstones queued until the consolidated snapshot is successfully uploaded too.
        // A 412 after granular upload must not resurrect a deleted record during snapshot merge.
        val remainingTombstones = pendingTombstones.toMutableMap()
        for (batch in chunkGranularUpserts(outgoing)) {
            val response = api.postItems(serverUrl, accessToken, DesktopPostItemsRequest(batch))
            val acknowledged = response.synced.mapTo(HashSet()) { it.id }
            val missing = batch.asSequence().map { it.id }.filterNot(acknowledged::contains).toList()
            check(missing.isEmpty()) {
                "The sync server did not acknowledge ${missing.size} record(s); the local push cursor was not advanced."
            }
        }

        return GranularResult(
            snapshot = updatedSnapshot,
            itemsSinceTimestamp = serverTimestamp,
            lastLocalPushTimestamp = pushStartTimestamp,
            knownBookmarkIds = DesktopGranularVaultAdapter.knownBookmarkIds(updatedSnapshot),
            decryptFailures = updatedFailures,
            remainingTombstones = remainingTombstones,
            remoteChangesApplied = remoteChanges,
            decryptWarningCount = skippedCorrupt,
        )
    }

    private fun chunkGranularUpserts(items: List<DesktopVaultItemUpsert>): List<List<DesktopVaultItemUpsert>> {
        val batches = ArrayList<List<DesktopVaultItemUpsert>>()
        var batch = ArrayList<DesktopVaultItemUpsert>()
        for (item in items) {
            val candidate = batch + item
            val encodedSize = json.encodeToString(DesktopPostItemsRequest(candidate)).toByteArray(Charsets.UTF_8).size
            if (encodedSize > MAX_GRANULAR_BATCH_BYTES && batch.isNotEmpty()) {
                batches += batch
                batch = arrayListOf(item)
                val singleSize = json.encodeToString(DesktopPostItemsRequest(batch)).toByteArray(Charsets.UTF_8).size
                require(singleSize <= MAX_GRANULAR_BATCH_BYTES) {
                    "A single encrypted phone-library item exceeds the safe sync batch size."
                }
            } else {
                require(encodedSize <= MAX_GRANULAR_BATCH_BYTES) {
                    "A single encrypted phone-library item exceeds the safe sync batch size."
                }
                batch += item
            }
        }
        if (batch.isNotEmpty()) batches += batch
        return batches
    }

    private suspend fun downloadLatestSnapshot(
        serverUrl: String,
        accessToken: String,
        accountId: String,
        key: ByteArray,
    ): Pair<DesktopVaultDownload.Snapshot, JsonObject>? {
        return when (val result = api.downloadVault(serverUrl, accessToken)) {
            is DesktopVaultDownload.Snapshot -> {
                val plaintext = crypto.decryptSnapshotBlob(key, result.encryptedBlob, accountId)
                val decoded = try {
                    decodeSnapshot(plaintext)
                } finally {
                    plaintext.fill(0)
                }
                result to decoded
            }
            DesktopVaultDownload.NotFound -> null
            DesktopVaultDownload.NotModified -> throw IllegalStateException(
                "The sync server returned 304 without a conditional snapshot request.",
            )
        }
    }

    private suspend fun pullAfterLogin() {
        val activeToken = checkNotNull(token)
        val activeKey = checkNotNull(vaultKey)
        val activeUser = checkNotNull(userId)
        val meta = api.vaultMeta(_state.value.serverUrl, activeToken)
        val cacheIsDirty = localChangesPending
        if (meta.exists) {
            val remoteVersion = meta.version ?: 0L
            if (snapshot == null || snapshotVersion == 0L || remoteVersion > snapshotVersion) {
                val remote = downloadLatestSnapshot(_state.value.serverUrl, activeToken, activeUser, activeKey)
                    ?: throw IllegalStateException("The sync server reported a vault but returned no snapshot.")
                val previous = snapshot
                snapshot = if (cacheIsDirty && previous != null) {
                    DesktopGranularVaultAdapter.mergeSnapshots(remote.second, previous, localSnapshotMergeSinceTimestamp())
                } else {
                    remote.second
                }
                snapshotVersion = remote.first.version
                if (lastSnapshotUploadTimestamp == 0L) granularSinceTimestamp = 0L
                if (knownBookmarkIds.isEmpty() && lastLocalPushTimestamp == 0L) {
                    knownBookmarkIds = DesktopGranularVaultAdapter.knownBookmarkIds(remote.second)
                }
            }
        } else if (snapshotVersion > 0L) {
            throw IllegalStateException("The phone sync server no longer has the previously cached vault.")
        } else if (snapshot == null) {
            snapshot = emptyVaultSnapshot()
            localChangesPending = true
        }
        persistCache()
        _state.update {
            it.copy(
                remoteVersion = snapshotVersion,
                itemsSinceTimestamp = granularSinceTimestamp,
                lastSyncedAt = lastSyncTimestamp,
                autoSyncEnabled = autoSyncEnabled,
                message = when {
                    meta.exists -> "Connected to the phone vault. Run Sync to exchange the latest changes."
                    mayUploadInitialSnapshot -> "New desktop account. Run Sync to initialize its encrypted full vault."
                    else -> "Connected. The phone must create its first full-vault snapshot before desktop can upload phone-wide settings and tracking safely."
                },
                error = null,
            )
        }
    }

    /**
     * Full snapshot merges use a different baseline from granular pushes. Before the first full
     * snapshot upload/download, previously pushed records are recoverable from /api/items, so
     * only changes newer than the last granular push are treated as local-only. Once a full
     * snapshot has been established, use its own timestamp as the merge baseline.
     */
    private fun localSnapshotMergeSinceTimestamp(): Long =
        lastSnapshotUploadTimestamp.takeIf { it > 0L }
            ?: lastLocalPushTimestamp

    private fun restoreLocalCache(accountId: String, key: ByteArray, serverUrl: String, email: String) {
        val cache = cacheStore.load(accountId, key, crypto)
        if (cache == null) {
            snapshot = null
            snapshotVersion = 0L
            granularSinceTimestamp = 0L
            lastLocalPushTimestamp = 0L
            lastSnapshotUploadTimestamp = 0L
            mayUploadInitialSnapshot = false
            lastSyncTimestamp = 0L
            localChangesPending = false
            autoSyncEnabled = false
            knownBookmarkIds = emptySet()
            localTombstones.clear()
            decryptFailures.clear()
            return
        }
        snapshot = cache.snapshot
        snapshotVersion = cache.snapshotVersion
        granularSinceTimestamp = cache.itemsSinceTimestamp
        lastLocalPushTimestamp = cache.lastLocalPushTimestamp
        lastSnapshotUploadTimestamp = cache.lastSnapshotUploadTimestamp
        mayUploadInitialSnapshot = cache.mayUploadInitialSnapshot
        lastSyncTimestamp = cache.lastSyncTimestamp
        localChangesPending = cache.localChangesPending
        autoSyncEnabled = cache.autoSyncEnabled
        knownBookmarkIds = cache.knownBookmarkIds
        localTombstones.clear()
        cache.tombstones.forEach { localTombstones[it.id] = it }
        decryptFailures.clear()
        decryptFailures.putAll(cache.decryptFailures)
        _state.update {
            it.copy(
                autoSyncEnabled = autoSyncEnabled,
                remoteVersion = snapshotVersion,
                itemsSinceTimestamp = granularSinceTimestamp,
                lastSyncedAt = lastSyncTimestamp,
            )
        }
        // The cache is keyed by account ID, so a user can intentionally connect the same
        // account identity through a different sync host. Keep the encrypted local records as
        // mergeable data, but never carry ETags, cursors, or bookmark baselines across servers.
        if (api.normalizeBaseUrl(cache.serverUrl) != api.normalizeBaseUrl(serverUrl)) {
            snapshotVersion = 0L
            granularSinceTimestamp = 0L
            lastLocalPushTimestamp = 0L
            lastSnapshotUploadTimestamp = 0L
            lastSyncTimestamp = 0L
            mayUploadInitialSnapshot = false
            knownBookmarkIds = emptySet()
            decryptFailures.clear()
            localChangesPending = true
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
        val normalizedServer = api.normalizeBaseUrl(serverUrl)
        val remembered = runCatching {
            rememberedSessionStore.save(
                serverUrl = normalizedServer,
                email = email,
                userId = id,
                accessToken = accessToken,
                vaultKey = unlockedVaultKey,
            )
        }.getOrDefault(false)
        _state.update {
            it.copy(
                signedIn = true,
                email = email,
                serverUrl = normalizedServer,
                remoteVersion = snapshotVersion,
                itemsSinceTimestamp = granularSinceTimestamp,
                lastSyncedAt = lastSyncTimestamp,
                autoSyncEnabled = autoSyncEnabled,
                conflict = null,
                error = null,
                message = if (remembered) {
                    "Signed in. Your session is saved in Linux Secret Service on this device."
                } else {
                    "Signed in. Secret Service is unavailable, so you will sign in again after restarting Kon."
                },
            )
        }
    }

    private fun persistCache(): Boolean {
        val accountId = userId ?: return true
        val key = vaultKey ?: return true
        val currentSnapshot = snapshot ?: return true
        return try {
            cacheStore.save(
                DesktopSyncCache(
                    userId = accountId,
                    serverUrl = _state.value.serverUrl,
                    email = _state.value.email.orEmpty(),
                    snapshot = currentSnapshot,
                    snapshotVersion = snapshotVersion,
                    itemsSinceTimestamp = granularSinceTimestamp,
                    lastLocalPushTimestamp = lastLocalPushTimestamp,
                    lastSnapshotUploadTimestamp = lastSnapshotUploadTimestamp,
                    mayUploadInitialSnapshot = mayUploadInitialSnapshot,
                    lastSyncTimestamp = lastSyncTimestamp,
                    localChangesPending = localChangesPending,
                    autoSyncEnabled = autoSyncEnabled,
                    knownBookmarkIds = knownBookmarkIds,
                    tombstones = localTombstones.values.toList(),
                    decryptFailures = decryptFailures.toMap(),
                ),
                vaultKey = key,
                crypto = crypto,
            )
            true
        } catch (error: Throwable) {
            _state.update { it.copy(error = "Unable to save the encrypted local sync cache: ${error.message}") }
            false
        }
    }

    private fun handleSessionExpiry(error: DesktopSyncException) {
        if (error.statusCode != 401) return
        rememberedSessionStore.clear()
        clearSyncMemory()
        _state.update {
            it.copy(
                signedIn = false,
                email = null,
                isSyncing = false,
                conflict = null,
                message = null,
                error = "Session expired. Sign in again to continue phone synchronization.",
            )
        }
    }

    private fun clearSyncMemory() {
        vaultKey?.fill(0)
        token = null
        userId = null
        vaultKey = null
        snapshot = null
        snapshotVersion = 0L
        granularSinceTimestamp = 0L
        lastLocalPushTimestamp = 0L
        lastSnapshotUploadTimestamp = 0L
        mayUploadInitialSnapshot = false
        lastSyncTimestamp = 0L
        localChangesPending = false
        knownBookmarkIds = emptySet()
        localTombstones.clear()
        decryptFailures.clear()
        autoSyncEnabled = false
    }

    private fun localMangaBackup(item: io.github.landwarderer.kon.desktop.data.DesktopLibraryItem): JsonObject =
        buildJsonObject {
            put("id", remoteId(item.id))
            put("title", item.title)
            put("alt_title", JsonNull)
            put("url", item.url.orEmpty())
            put("public_url", item.publicUrl ?: item.url.orEmpty())
            put("rating", -1f)
            put("nsfw", false)
            put("content_rating", JsonNull)
            put("cover_url", item.coverUrl.orEmpty())
            put("large_cover_url", JsonNull)
            put("state", JsonNull)
            put("author", JsonNull)
            put("source", item.sourceName.orEmpty())
            put("tags", JsonArray(emptyList()))
        }

    private fun mangaBackup(manga: Manga): JsonObject = buildJsonObject {
        put("id", manga.id)
        put("title", manga.title)
        put("alt_title", manga.altTitles.joinToString(", ").takeIf { it.isNotBlank() }?.let(::JsonPrimitive) ?: JsonNull)
        put("url", manga.url)
        put("public_url", manga.publicUrl)
        put("rating", manga.rating)
        put("nsfw", manga.isNsfw)
        put("content_rating", manga.contentRating?.name?.let(::JsonPrimitive) ?: JsonNull)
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
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$source:$key".toByteArray(Charsets.UTF_8))
        var value = 0L
        repeat(Long.SIZE_BYTES) { index ->
            value = (value shl 8) or (digest[index].toLong() and 0xffL)
        }
        return (value and Long.MAX_VALUE).coerceAtLeast(1L)
    }

    private fun emptyVaultSnapshot(): JsonObject {
        val now = System.currentTimeMillis()
        return buildJsonObject {
            put("schema_version", 1)
            putJsonObject("index") {
                put("app_id", "io.github.landwarderer.kon")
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

    private fun decodeSnapshot(bytes: ByteArray): JsonObject {
        val document = json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as? JsonObject
            ?: throw IllegalArgumentException("Phone vault snapshot must be a JSON object.")
        val version = document.longValue("schema_version") ?: 1L
        require(version == 1L) { "This phone vault uses an unsupported snapshot schema ($version)." }
        val defaults = emptyVaultSnapshot().toMutableMap()
        defaults.putAll(document)
        return JsonObject(defaults)
    }

    private fun remoteId(desktopId: String): Long {
        val sourceAndId = desktopId.removePrefix("remote:")
        val idPart = sourceAndId.substringAfterLast(':')
        return idPart.toLongOrNull() ?: stableLongId(desktopId)
    }

    private fun stableLongId(value: String): Long {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        var result = 0L
        repeat(Long.SIZE_BYTES) { index ->
            result = (result shl 8) or (digest[index].toLong() and 0xffL)
        }
        return (result and Long.MAX_VALUE).coerceAtLeast(1L)
    }

    private fun JsonObject.withArrays(vararg arrays: Pair<String, JsonArray>): JsonObject {
        val updated = toMutableMap()
        arrays.forEach { (key, value) -> updated[key] = value }
        return JsonObject(updated)
    }

    private fun JsonObject.withoutTags(): JsonObject =
        JsonObject(toMutableMap().also { it["tags"] = JsonArray(emptyList()) })

    private fun JsonObject.categorySyncId(): String =
        stringValue("category_sync_id") ?: longValue("category_id")?.toString().orEmpty()

    private fun JsonElement?.asArray(): JsonArray? = this as? JsonArray

    private fun JsonElement?.asObject(): JsonObject? = this as? JsonObject

    private fun JsonObject.stringValue(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

    private fun JsonObject.longValue(key: String): Long? = this[key]?.jsonPrimitive?.contentOrNull?.toLongOrNull()

    private fun JsonElement?.longValue(key: String): Long? = (this as? JsonObject)?.longValue(key)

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

    private companion object {
        const val DEFAULT_CATEGORY_SYNC_ID = "desktop-default"
        const val MAX_CONFLICT_RETRIES = 3
        const val MAX_GRANULAR_PULL_PAGES = 100
        const val MAX_GRANULAR_BATCH_BYTES = 1_500_000
        const val MAX_DECRYPT_ATTEMPTS = 3
    }
}
