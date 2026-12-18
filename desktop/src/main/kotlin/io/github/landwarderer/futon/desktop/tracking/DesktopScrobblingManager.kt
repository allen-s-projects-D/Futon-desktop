package io.github.landwarderer.futon.desktop.tracking

import io.github.landwarderer.futon.desktop.security.DesktopSecretStore
import io.github.landwarderer.futon.desktop.security.LinuxSecretService
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URI
import java.text.Normalizer
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

enum class DesktopTrackingService(val label: String, val supportsOAuth: Boolean) {
    ANILIST("AniList", true),
    MYANIMELIST("MyAnimeList", true),
    KITSU("Kitsu", false),
    SHIKIMORI("Shikimori", true),
}

enum class DesktopTrackingStatus(
    val label: String,
    val aniList: String?,
    val myAnimeList: String?,
    val kitsu: String?,
    val shikimori: String?,
    val supportedServices: Set<DesktopTrackingService>,
) {
    READING("Reading", "CURRENT", "reading", "current", "watching", DesktopTrackingService.entries.toSet()),
    RE_READING(
        "Re-reading",
        "REPEATING",
        null,
        null,
        "rewatching",
        setOf(DesktopTrackingService.ANILIST, DesktopTrackingService.SHIKIMORI),
    ),
    COMPLETED("Completed", "COMPLETED", "completed", "completed", "completed", DesktopTrackingService.entries.toSet()),
    ON_HOLD("On hold", "PAUSED", "on_hold", "on_hold", "on_hold", DesktopTrackingService.entries.toSet()),
    DROPPED("Dropped", "DROPPED", "dropped", "dropped", "dropped", DesktopTrackingService.entries.toSet()),
    PLANNED("Planned", "PLANNING", "plan_to_read", "planned", "planned", DesktopTrackingService.entries.toSet()),
}

@Serializable
data class DesktopTrackingUser(
    val id: String,
    val name: String,
    val avatarUrl: String? = null,
)

data class DesktopTrackingManga(
    val id: String,
    val title: String,
    val url: String,
    val coverUrl: String? = null,
)

data class DesktopTrackingLinkedEntry(
    val service: DesktopTrackingService,
    val sourceKey: String,
    val externalMangaId: String,
    val entryId: String,
    val title: String,
    val url: String,
    val coverUrl: String? = null,
)

data class DesktopTrackingMetadata(
    val service: DesktopTrackingService,
    val externalMangaId: String,
    val title: String,
    val url: String,
    val coverUrl: String? = null,
    val synopsis: String? = null,
    val providerStatus: String? = null,
    val score: String? = null,
    val progress: String? = null,
    val chapters: String? = null,
    val volumes: String? = null,
    val volumeProgress: String? = null,
    val communityRating: String? = null,
    val communityRatingLabel: String = "Community rating",
    val rank: String? = null,
    val rankLabel: String = "Provider rank",
    val popularity: String? = null,
    val popularityLabel: String = "Popularity",
    val genres: List<String> = emptyList(),
    val scoreScale: String? = null,
    val availabilityNotes: List<String> = emptyList(),
    val supplementalMetadataSource: String? = null,
)

internal data class DesktopAniListSupplementalMetadata(
    val synopsis: String? = null,
    val chapters: String? = null,
    val volumes: String? = null,
    val communityRating: String? = null,
    val rank: String? = null,
    val popularity: String? = null,
    val genres: List<String> = emptyList(),
    val coverUrl: String? = null,
)

internal fun normalizeTrackingTitle(value: String): String =
    Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .lowercase(Locale.ROOT)
        .replace("&", " and ")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()
        .replace(Regex("\\s+"), " ")

internal fun parseAniListSupplementalMetadata(
    requestedTitle: String,
    media: JsonObject,
): DesktopAniListSupplementalMetadata? {
    val titles = media["title"]?.jsonObject
        ?.values
        ?.mapNotNull { it.jsonPrimitive.contentOrNull }
        .orEmpty()
    val normalizedTitle = normalizeTrackingTitle(requestedTitle)
    if (normalizedTitle.isBlank() || titles.none { normalizeTrackingTitle(it) == normalizedTitle }) return null

    val ranking = media["rankings"]?.jsonArray
        ?.firstOrNull { it.jsonObject["type"]?.jsonPrimitive?.contentOrNull == "RATED" }
        ?.jsonObject
    return DesktopAniListSupplementalMetadata(
        synopsis = media["description"]?.jsonPrimitive?.contentOrNull,
        chapters = media["chapters"]?.jsonPrimitive?.contentOrNull,
        volumes = media["volumes"]?.jsonPrimitive?.contentOrNull,
        communityRating = media["averageScore"]?.jsonPrimitive?.contentOrNull
            ?: media["meanScore"]?.jsonPrimitive?.contentOrNull,
        rank = ranking?.get("rank")?.jsonPrimitive?.contentOrNull,
        popularity = media["popularity"]?.jsonPrimitive?.contentOrNull,
        genres = media["genres"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
        coverUrl = media["coverImage"]?.jsonObject?.get("large")?.jsonPrimitive?.contentOrNull,
    )
}

internal fun mergeAniListSupplementalMetadata(
    metadata: DesktopTrackingMetadata,
    supplemental: DesktopAniListSupplementalMetadata,
): DesktopTrackingMetadata {
    val fillCommunityRating = metadata.communityRating.isNullOrBlank() && !supplemental.communityRating.isNullOrBlank()
    val fillRank = metadata.rank.isNullOrBlank() && !supplemental.rank.isNullOrBlank()
    val fillPopularity = metadata.popularity.isNullOrBlank() && !supplemental.popularity.isNullOrBlank()
    val merged = metadata.copy(
        synopsis = metadata.synopsis?.takeIf { it.isNotBlank() } ?: supplemental.synopsis,
        chapters = metadata.chapters?.takeIf { it.isNotBlank() } ?: supplemental.chapters,
        volumes = metadata.volumes?.takeIf { it.isNotBlank() } ?: supplemental.volumes,
        communityRating = metadata.communityRating?.takeIf { it.isNotBlank() } ?: supplemental.communityRating,
        communityRatingLabel = if (fillCommunityRating) "AniList average score (/100)" else metadata.communityRatingLabel,
        rank = metadata.rank?.takeIf { it.isNotBlank() } ?: supplemental.rank,
        rankLabel = if (fillRank) "AniList rated rank" else metadata.rankLabel,
        popularity = metadata.popularity?.takeIf { it.isNotBlank() } ?: supplemental.popularity,
        popularityLabel = if (fillPopularity) "AniList users with title on list" else metadata.popularityLabel,
        genres = metadata.genres.ifEmpty { supplemental.genres },
        coverUrl = metadata.coverUrl?.takeIf { it.isNotBlank() } ?: supplemental.coverUrl,
        supplementalMetadataSource = "AniList (exact-title match)",
    )
    return merged.copy(availabilityNotes = desktopTrackingMetadataAvailabilityNotes(merged))
}

internal data class DesktopTrackingMetadataMetricLabels(
    val communityRating: String,
    val rank: String,
    val popularity: String,
)

internal fun trackingMetadataMetricLabels(service: DesktopTrackingService): DesktopTrackingMetadataMetricLabels =
    when (service) {
        DesktopTrackingService.ANILIST -> DesktopTrackingMetadataMetricLabels(
            communityRating = "Average score (/100)",
            rank = "Rated rank",
            popularity = "Users with title on list",
        )
        DesktopTrackingService.MYANIMELIST -> DesktopTrackingMetadataMetricLabels(
            communityRating = "Mean score (/10)",
            rank = "MyAnimeList rank",
            popularity = "Popularity rank",
        )
        DesktopTrackingService.KITSU -> DesktopTrackingMetadataMetricLabels(
            communityRating = "Average rating (1–100)",
            rank = "Rating rank",
            popularity = "Popularity rank",
        )
        DesktopTrackingService.SHIKIMORI -> DesktopTrackingMetadataMetricLabels(
            communityRating = "Community score (/10)",
            rank = "Ranked position",
            popularity = "Popularity position",
        )
    }

internal fun shikimoriMetadataRank(response: JsonObject): String? =
    response["ranked"]?.jsonPrimitive?.contentOrNull
        ?: response["rank"]?.jsonPrimitive?.contentOrNull

internal fun desktopTrackingMetadataAvailabilityNotes(metadata: DesktopTrackingMetadata): List<String> = buildList {
    if (metadata.synopsis.isNullOrBlank()) add("Synopsis")
    if (metadata.chapters.isNullOrBlank()) add("Total chapter count")
    if (metadata.volumes.isNullOrBlank()) add("Total volume count")
    if (metadata.communityRating.isNullOrBlank()) add(metadata.communityRatingLabel)
    if (metadata.rank.isNullOrBlank()) add(metadata.rankLabel)
    if (metadata.popularity.isNullOrBlank()) add(metadata.popularityLabel)
    if (metadata.genres.isEmpty()) add("Genres")
    if (metadata.volumeProgress.isNullOrBlank()) {
        when (metadata.service) {
            DesktopTrackingService.KITSU ->
                add("Kitsu's manga library-entry API does not return volume progress.")
            DesktopTrackingService.SHIKIMORI ->
                add("Shikimori did not return volume progress for this entry.")
            else -> Unit
        }
    }
}

internal fun trackingScoreScale(service: DesktopTrackingService): String = when (service) {
    DesktopTrackingService.ANILIST -> "AniList account scale"
    DesktopTrackingService.MYANIMELIST -> "out of 10"
    DesktopTrackingService.KITSU -> "out of 20"
    DesktopTrackingService.SHIKIMORI -> "out of 10"
}

@Serializable
private data class DesktopTrackingCredentials(
    val clientId: String = "",
    val clientSecret: String = "",
    val redirectUri: String = "",
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAtMillis: Long = 0L,
    val user: DesktopTrackingUser? = null,
)

@Serializable
private data class DesktopTrackingLink(
    val sourceKey: String,
    val service: DesktopTrackingService,
    val externalMangaId: String,
    val entryId: String,
    val title: String,
    val externalUrl: String = "",
    val coverUrl: String? = null,
)

private data class PendingOAuth(
    val service: DesktopTrackingService,
    val clientId: String,
    val clientSecret: String,
    val redirectUri: String,
    val state: String,
    val codeVerifier: String?,
)

private fun defaultTrackingDataDirectory(): Path {
    val xdg = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
    return (xdg?.let(Path::of) ?: Path.of(System.getProperty("user.home"), ".local", "share"))
        .resolve("futon")
}

/**
 * Desktop implementations of Futon's AniList, MyAnimeList, Kitsu, and Shikimori tracking APIs.
 * Access tokens and client secrets are stored only in Linux Secret Service. Local link metadata
 * contains IDs/title labels, not credentials.
 */
class DesktopScrobblingManager(
    private val httpClient: OkHttpClient = OkHttpClient(),
    private val secretStore: DesktopSecretStore = LinuxSecretService(),
    private val dataDirectory: Path = defaultTrackingDataDirectory(),
) {
    private val credentials = ConcurrentHashMap<DesktopTrackingService, DesktopTrackingCredentials>()
    private val pendingOAuth = ConcurrentHashMap<DesktopTrackingService, PendingOAuth>()
    private val persistedServices = ConcurrentHashMap.newKeySet<DesktopTrackingService>()
    private val linksFile = dataDirectory.resolve("tracking-links.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val links = mutableListOf<DesktopTrackingLink>()
    private val mutableState = MutableStateFlow<Map<DesktopTrackingService, DesktopTrackingUser?>>(emptyMap())

    val state: StateFlow<Map<DesktopTrackingService, DesktopTrackingUser?>> = mutableState

    init {
        DesktopTrackingService.entries.forEach { service ->
            secretStore.get(secretKey(service))?.let { raw ->
                runCatching { json.decodeFromString<DesktopTrackingCredentials>(raw) }
                    .onSuccess {
                        credentials[service] = it
                        persistedServices += service
                    }
            }
        }
        mutableState.value = DesktopTrackingService.entries.associateWith { credentials[it]?.user }
        loadLinks()
    }

    fun isConnected(service: DesktopTrackingService): Boolean =
        !credentials[service]?.accessToken.isNullOrBlank()

    fun usesKeyring(): Boolean = secretStore.isAvailable()

    fun createAuthorizationUrl(
        service: DesktopTrackingService,
        clientId: String,
        clientSecret: String,
        redirectUri: String,
    ): String {
        require(service.supportsOAuth) { "Kitsu uses its account login flow instead of this OAuth flow." }
        require(clientId.isNotBlank()) { "Enter the provider OAuth client ID." }
        require(redirectUri.startsWith("http://") || redirectUri.startsWith("https://") || redirectUri.startsWith("futon://")) {
            "Redirect URI must use HTTP(S) or the Futon application scheme."
        }
        val state = randomToken(24)
        val verifier = if (service == DesktopTrackingService.MYANIMELIST) randomToken(48) else null
        pendingOAuth[service] = PendingOAuth(service, clientId, clientSecret, redirectUri, state, verifier)
        val params = linkedMapOf(
            "client_id" to clientId,
            "redirect_uri" to redirectUri,
            "response_type" to "code",
            "state" to state,
        )
        return when (service) {
            DesktopTrackingService.ANILIST -> {
                "https://anilist.co/api/v2/oauth/authorize?" + encodeParams(params)
            }
            DesktopTrackingService.MYANIMELIST -> {
                params["code_challenge"] = verifier.orEmpty()
                params["code_challenge_method"] = "plain"
                "https://myanimelist.net/v1/oauth2/authorize?" + encodeParams(params)
            }
            DesktopTrackingService.SHIKIMORI -> {
                params["scope"] = ""
                "https://shikimori.one/oauth/authorize?" + encodeParams(params)
            }
            DesktopTrackingService.KITSU -> error("Kitsu does not use this OAuth flow.")
        }
    }

    suspend fun completeOAuth(service: DesktopTrackingService, callbackUrl: String): DesktopTrackingUser {
        val pending = pendingOAuth.remove(service)
            ?: throw IllegalStateException("Create an authorization URL before completing sign-in.")
        val params = parseCallback(callbackUrl)
        params["error"]?.let { throw IllegalStateException("Provider authorization failed: " + it) }
        require(params["state"] == pending.state) { "OAuth state did not match. Start the sign-in flow again." }
        val code = params["code"]?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("The callback URL does not contain an authorization code.")
        val token = when (service) {
            DesktopTrackingService.ANILIST -> exchangeForm(
                "https://anilist.co/api/v2/oauth/token",
                linkedMapOf(
                    "grant_type" to "authorization_code",
                    "client_id" to pending.clientId,
                    "client_secret" to pending.clientSecret,
                    "redirect_uri" to pending.redirectUri,
                    "code" to code,
                ),
            )
            DesktopTrackingService.MYANIMELIST -> exchangeForm(
                "https://myanimelist.net/v1/oauth2/token",
                linkedMapOf(
                    "client_id" to pending.clientId,
                    "grant_type" to "authorization_code",
                    "code" to code,
                    "redirect_uri" to pending.redirectUri,
                    "code_verifier" to pending.codeVerifier.orEmpty(),
                ),
            )
            DesktopTrackingService.SHIKIMORI -> exchangeForm(
                "https://shikimori.one/oauth/token",
                linkedMapOf(
                    "grant_type" to "authorization_code",
                    "client_id" to pending.clientId,
                    "client_secret" to pending.clientSecret,
                    "redirect_uri" to pending.redirectUri,
                    "code" to code,
                ),
            )
            DesktopTrackingService.KITSU -> error("Kitsu uses its account login flow.")
        }
        val access = token["access_token"] ?: throw IOException("Provider token response did not include access_token.")
        val updated = DesktopTrackingCredentials(
            clientId = pending.clientId,
            clientSecret = pending.clientSecret,
            redirectUri = pending.redirectUri,
            accessToken = access,
            refreshToken = token["refresh_token"].orEmpty(),
            expiresAtMillis = tokenExpiry(token),
        )
        credentials[service] = updated
        val user = loadUser(service)
        saveCredentials(service, updated.copy(user = user))
        publishState()
        return user
    }

    suspend fun connectKitsu(username: String, password: CharArray): DesktopTrackingUser {
        require(username.isNotBlank() && password.isNotEmpty()) { "Enter your Kitsu username and password." }
        val body = FormBody.Builder()
            .add("grant_type", "password")
            .add("username", username)
            .add("password", String(password))
            .build()
        val token = postForm("https://kitsu.app/api/oauth/token", body)
        val access = token["access_token"] ?: throw IOException("Kitsu did not return an access token.")
        val updated = DesktopTrackingCredentials(
            accessToken = access,
            refreshToken = token["refresh_token"].orEmpty(),
            expiresAtMillis = tokenExpiry(token),
        )
        credentials[DesktopTrackingService.KITSU] = updated
        val user = loadUser(DesktopTrackingService.KITSU)
        saveCredentials(DesktopTrackingService.KITSU, updated.copy(user = user))
        publishState()
        return user
    }

    suspend fun search(service: DesktopTrackingService, query: String): List<DesktopTrackingManga> {
        require(query.isNotBlank()) { "Enter a title to search." }
        val token = ensureAccessToken(service)
        return when (service) {
            DesktopTrackingService.ANILIST -> {
                val payload = buildJsonObject {
                    put("query", "query (\$search: String!) { Page(page: 1, perPage: 20) { media(type: MANGA, search: \$search) { id title { userPreferred } coverImage { large } siteUrl } } }")
                    put("variables", buildJsonObject { put("search", query) })
                }
                val response = postJson("https://graphql.anilist.co", payload, null)
                val items = response["data"]!!.jsonObject["Page"]!!.jsonObject["media"]!!.jsonArray
                items.map { item ->
                    val value = item.jsonObject
                    DesktopTrackingManga(
                        id = value["id"]!!.jsonPrimitive.content,
                        title = value["title"]!!.jsonObject["userPreferred"]!!.jsonPrimitive.content,
                        url = value["siteUrl"]!!.jsonPrimitive.content,
                        coverUrl = value["coverImage"]?.jsonObject?.get("large")?.jsonPrimitive?.contentOrNull,
                    )
                }
            }
            DesktopTrackingService.MYANIMELIST -> {
                val url = "https://api.myanimelist.net/v2/manga?q=" + encode(query) + "&limit=20&fields=my_list_status"
                val response = getJson(url, token)
                response["data"]?.jsonArray.orEmpty().map { item ->
                    val node = item.jsonObject["node"]!!.jsonObject
                    val id = node["id"]!!.jsonPrimitive.content
                    DesktopTrackingManga(
                        id = id,
                        title = node["title"]!!.jsonPrimitive.content,
                        url = "https://myanimelist.net/manga/" + id,
                        coverUrl = node["main_picture"]?.jsonObject?.get("large")?.jsonPrimitive?.contentOrNull,
                    )
                }
            }
            DesktopTrackingService.KITSU -> {
                val url = "https://kitsu.app/api/edge/manga?page[limit]=20&filter[text]=" + encode(query)
                val response = getJson(url, token, KITSU_MEDIA_TYPE)
                response["data"]?.jsonArray.orEmpty().map { item ->
                    val value = item.jsonObject
                    val attrs = value["attributes"]!!.jsonObject
                    val id = value["id"]!!.jsonPrimitive.content
                    val slug = attrs["slug"]?.jsonPrimitive?.contentOrNull ?: id
                    DesktopTrackingManga(
                        id = id,
                        title = attrs["canonicalTitle"]?.jsonPrimitive?.contentOrNull ?: slug,
                        url = "https://kitsu.app/manga/" + slug,
                        coverUrl = attrs["posterImage"]?.jsonObject?.get("small")?.jsonPrimitive?.contentOrNull,
                    )
                }
            }
            DesktopTrackingService.SHIKIMORI -> {
                val url = "https://shikimori.one/api/mangas?limit=20&search=" + encode(query)
                val response = getJsonArray(url, token)
                response.map { item ->
                    val value = item.jsonObject
                    val id = value["id"]!!.jsonPrimitive.content
                    val slug = value["url"]!!.jsonPrimitive.content
                    DesktopTrackingManga(
                        id = id,
                        title = value["name"]!!.jsonPrimitive.content,
                        url = if (slug.startsWith("http")) slug else "https://shikimori.one" + slug,
                        coverUrl = value["image"]?.jsonObject?.get("preview")?.jsonPrimitive?.contentOrNull?.let {
                            if (it.startsWith("http")) it else "https://shikimori.one" + it
                        },
                    )
                }
            }
        }
    }

    suspend fun link(service: DesktopTrackingService, sourceKey: String, manga: DesktopTrackingManga): String {
        val token = ensureAccessToken(service)
        val credentials = requireCredentials(service)
        val entryId = when (service) {
            DesktopTrackingService.ANILIST -> {
                val payload = buildJsonObject {
                    put("query", "mutation (\$mediaId: Int!) { SaveMediaListEntry(mediaId: \$mediaId, status: CURRENT, progress: 0) { id } }")
                    put("variables", buildJsonObject { put("mediaId", manga.id.toInt()) })
                }
                postJson("https://graphql.anilist.co", payload, token)["data"]!!.jsonObject["SaveMediaListEntry"]!!.jsonObject["id"]!!.jsonPrimitive.content
            }
            DesktopTrackingService.MYANIMELIST -> {
                val body = FormBody.Builder().add("status", "reading").add("score", "0").build()
                putForm("https://api.myanimelist.net/v2/manga/" + manga.id + "/my_list_status", body, token)
                manga.id
            }
            DesktopTrackingService.KITSU -> {
                val userId = credentials.user?.id ?: throw IllegalStateException("Kitsu account metadata is unavailable. Reconnect.")
                val payload = buildJsonObject {
                    put("data", buildJsonObject {
                        put("type", "libraryEntries")
                        put("attributes", buildJsonObject {
                            put("status", "planned")
                            put("progress", 0)
                        })
                        put("relationships", buildJsonObject {
                            put("manga", buildJsonObject {
                                put("data", buildJsonObject { put("type", "manga"); put("id", manga.id) })
                            })
                            put("user", buildJsonObject {
                                put("data", buildJsonObject { put("type", "users"); put("id", userId) })
                            })
                        })
                    })
                }
                postJson(
                    "https://kitsu.app/api/edge/library-entries?include=manga",
                    payload,
                    token,
                    contentType = KITSU_MEDIA_TYPE,
                    accept = KITSU_MEDIA_TYPE,
                )["data"]!!.jsonObject["id"]!!.jsonPrimitive.content
            }
            DesktopTrackingService.SHIKIMORI -> {
                val userId = credentials.user?.id ?: throw IllegalStateException("Shikimori account metadata is unavailable. Reconnect.")
                val payload = buildJsonObject {
                    put("user_rate", buildJsonObject {
                        put("target_id", manga.id.toLong())
                        put("target_type", "Manga")
                        put("user_id", userId.toLong())
                    })
                }
                postJson("https://shikimori.one/api/v2/user_rates", payload, token)["id"]!!.jsonPrimitive.content
            }
        }
        synchronized(links) {
            links.removeAll { it.sourceKey == sourceKey && it.service == service }
            links += DesktopTrackingLink(
                sourceKey = sourceKey,
                service = service,
                externalMangaId = manga.id,
                entryId = entryId,
                title = manga.title,
                externalUrl = manga.url,
                coverUrl = manga.coverUrl,
            )
            saveLinks()
        }
        return entryId
    }

    /**
     * Updates a linked provider entry. Scores use a common 0–10 scale and are converted to the
     * provider's own scale. Blank score/comment values leave those fields unchanged.
     */
    suspend fun updateEntry(
        service: DesktopTrackingService,
        sourceKey: String,
        status: DesktopTrackingStatus,
        score: Int?,
        comment: String?,
    ) {
        require(service in status.supportedServices) {
            status.label + " is not supported by " + service.label + "."
        }
        require(score == null || score in 0..10) { "Tracking score must be between 0 and 10." }
        val normalizedComment = comment?.trim()?.takeIf { it.isNotEmpty() }
        require(normalizedComment == null || normalizedComment.length <= MAX_COMMENT_CHARS) {
            "Tracking comment is too long."
        }
        val entry = synchronized(links) {
            links.firstOrNull { it.sourceKey == sourceKey && it.service == service }
        } ?: throw IllegalStateException("Link this manga to " + service.label + " before editing its tracking entry.")
        val token = ensureAccessToken(service)
        when (service) {
            DesktopTrackingService.ANILIST -> {
                val payload = buildJsonObject {
                    put("query", "mutation (\$id: Int!, \$status: MediaListStatus, \$scoreRaw: Int, \$notes: String) { SaveMediaListEntry(id: \$id, status: \$status, scoreRaw: \$scoreRaw, notes: \$notes) { id status scoreRaw notes } }")
                    put("variables", buildJsonObject {
                        put("id", entry.entryId.toInt())
                        put("status", status.aniList ?: error("Unsupported AniList status."))
                        score?.let { put("scoreRaw", it * 10) }
                        normalizedComment?.let { put("notes", it) }
                    })
                }
                postJson("https://graphql.anilist.co", payload, token)
            }
            DesktopTrackingService.MYANIMELIST -> {
                val body = FormBody.Builder()
                    .add("status", status.myAnimeList ?: error("Unsupported MyAnimeList status."))
                    .apply {
                        score?.let { add("score", it.toString()) }
                        normalizedComment?.let { add("comments", it) }
                    }
                    .build()
                putForm(
                    "https://api.myanimelist.net/v2/manga/" + entry.externalMangaId + "/my_list_status",
                    body,
                    token,
                )
            }
            DesktopTrackingService.KITSU -> {
                val payload = buildJsonObject {
                    put("data", buildJsonObject {
                        put("type", "libraryEntries")
                        put("id", entry.entryId)
                        put("attributes", buildJsonObject {
                            put("status", status.kitsu ?: error("Unsupported Kitsu status."))
                            score?.let { put("ratingTwenty", (it * 2).coerceIn(2, 20)) }
                            normalizedComment?.let { put("notes", it) }
                        })
                    })
                }
                patchJson(
                    "https://kitsu.app/api/edge/library-entries/" + entry.entryId,
                    payload,
                    token,
                    contentType = KITSU_MEDIA_TYPE,
                    accept = KITSU_MEDIA_TYPE,
                )
            }
            DesktopTrackingService.SHIKIMORI -> {
                val payload = buildJsonObject {
                    put("user_rate", buildJsonObject {
                        put("status", status.shikimori ?: error("Unsupported Shikimori status."))
                        score?.let { put("score", it) }
                        normalizedComment?.let { put("text", it) }
                    })
                }
                patchJson(
                    "https://shikimori.one/api/v2/user_rates/" + entry.entryId,
                    payload,
                    token,
                )
            }
        }
    }

    suspend fun updateProgress(sourceKey: String, chapterNumber: Int) {
        if (chapterNumber <= 0) return
        val linked = synchronized(links) { links.filter { it.sourceKey == sourceKey } }
        for (entry in linked) {
            val token = try {
                ensureAccessToken(entry.service)
            } catch (_: Exception) {
                continue
            }
            when (entry.service) {
                DesktopTrackingService.ANILIST -> {
                    val payload = buildJsonObject {
                        put("query", "mutation (\$entryId: Int!, \$progress: Int!) { SaveMediaListEntry(id: \$entryId, progress: \$progress) { id } }")
                        put("variables", buildJsonObject {
                            put("entryId", entry.entryId.toInt())
                            put("progress", chapterNumber)
                        })
                    }
                    postJson("https://graphql.anilist.co", payload, token)
                }
                DesktopTrackingService.MYANIMELIST -> {
                    val body = FormBody.Builder().add("num_chapters_read", chapterNumber.toString()).build()
                    putForm("https://api.myanimelist.net/v2/manga/" + entry.externalMangaId + "/my_list_status", body, token)
                }
                DesktopTrackingService.KITSU -> {
                    val payload = buildJsonObject {
                        put("data", buildJsonObject {
                            put("type", "libraryEntries")
                            put("id", entry.entryId)
                            put("attributes", buildJsonObject { put("progress", chapterNumber) })
                        })
                    }
                    patchJson(
                        "https://kitsu.app/api/edge/library-entries/" + entry.entryId,
                        payload,
                        token,
                        contentType = KITSU_MEDIA_TYPE,
                        accept = KITSU_MEDIA_TYPE,
                    )
                }
                DesktopTrackingService.SHIKIMORI -> {
                    val payload = buildJsonObject {
                        put("user_rate", buildJsonObject { put("chapters", chapterNumber) })
                    }
                    putJson("https://shikimori.one/api/v2/user_rates/" + entry.entryId, payload, token)
                }
            }
        }
    }

    fun supportedStatuses(service: DesktopTrackingService): List<DesktopTrackingStatus> =
        DesktopTrackingStatus.entries.filter { service in it.supportedServices }

    fun linkedTitle(service: DesktopTrackingService, sourceKey: String): String? =
        synchronized(links) { links.firstOrNull { it.service == service && it.sourceKey == sourceKey }?.title }

    fun linkedEntries(
        service: DesktopTrackingService? = null,
        sourceKey: String? = null,
    ): List<DesktopTrackingLinkedEntry> = synchronized(links) {
        links.filter { (service == null || it.service == service) && (sourceKey == null || it.sourceKey == sourceKey) }
            .map {
                DesktopTrackingLinkedEntry(
                    service = it.service,
                    sourceKey = it.sourceKey,
                    externalMangaId = it.externalMangaId,
                    entryId = it.entryId,
                    title = it.title,
                    url = it.externalUrl,
                    coverUrl = it.coverUrl,
                )
            }
    }

    /** Removes only Futon's local association. The user's provider list entry is left untouched. */
    fun unlink(service: DesktopTrackingService, sourceKey: String): Boolean {
        val changed = synchronized(links) {
            val removed = links.removeAll { it.service == service && it.sourceKey == sourceKey }
            if (removed) saveLinks()
            removed
        }
        return changed
    }

    suspend fun loadMetadata(service: DesktopTrackingService, sourceKey: String): DesktopTrackingMetadata {
        val link = synchronized(links) {
            links.firstOrNull { it.service == service && it.sourceKey == sourceKey }
        } ?: throw IllegalStateException("This local manga is not linked to " + service.label + ".")
        val token = ensureAccessToken(service)
        val metadata = when (service) {
            DesktopTrackingService.ANILIST -> {
                val payload = buildJsonObject {
                    put(
                        "query",
                        "query (\$entryId: Int!) { MediaList(id: \$entryId) { status score progress progressVolumes media { " +
                            "id title { userPreferred } siteUrl description coverImage { large } averageScore meanScore " +
                            "popularity chapters volumes genres rankings { rank type context } } } }",
                    )
                    put("variables", buildJsonObject { put("entryId", link.entryId.toInt()) })
                }
                val response = postJson("https://graphql.anilist.co", payload, token)
                val listEntry = response["data"]!!.jsonObject["MediaList"]!!.jsonObject
                val media = listEntry["media"]!!.jsonObject
                DesktopTrackingMetadata(
                    service = service,
                    externalMangaId = link.externalMangaId,
                    title = media["title"]?.jsonObject?.get("userPreferred")?.jsonPrimitive?.contentOrNull ?: link.title,
                    url = media["siteUrl"]?.jsonPrimitive?.contentOrNull ?: link.externalUrl,
                    coverUrl = media["coverImage"]?.jsonObject?.get("large")?.jsonPrimitive?.contentOrNull ?: link.coverUrl,
                    synopsis = media["description"]?.jsonPrimitive?.contentOrNull,
                    providerStatus = listEntry["status"]?.jsonPrimitive?.contentOrNull,
                    score = listEntry["score"]?.jsonPrimitive?.contentOrNull,
                    progress = listEntry["progress"]?.jsonPrimitive?.contentOrNull,
                    chapters = media["chapters"]?.jsonPrimitive?.contentOrNull,
                    volumes = media["volumes"]?.jsonPrimitive?.contentOrNull,
                    volumeProgress = listEntry["progressVolumes"]?.jsonPrimitive?.contentOrNull,
                    communityRating = media["averageScore"]?.jsonPrimitive?.contentOrNull
                        ?: media["meanScore"]?.jsonPrimitive?.contentOrNull,
                    rank = media["rankings"]?.jsonArray
                        ?.firstOrNull { it.jsonObject["type"]?.jsonPrimitive?.contentOrNull == "RATED" }
                        ?.jsonObject?.get("rank")?.jsonPrimitive?.contentOrNull,
                    popularity = media["popularity"]?.jsonPrimitive?.contentOrNull,
                    genres = media["genres"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
                    scoreScale = trackingScoreScale(service),
                )
            }
            DesktopTrackingService.MYANIMELIST -> {
                val response = getJson(
                    "https://api.myanimelist.net/v2/manga/" + link.externalMangaId +
                        "?fields=id,title,main_picture,synopsis,mean,rank,popularity,num_chapters,num_volumes,genres,my_list_status",
                    token,
                )
                val listEntry = response["my_list_status"]?.jsonObject
                val picture = response["main_picture"]?.jsonObject
                DesktopTrackingMetadata(
                    service = service,
                    externalMangaId = link.externalMangaId,
                    title = response["title"]?.jsonPrimitive?.contentOrNull ?: link.title,
                    url = link.externalUrl.ifBlank { "https://myanimelist.net/manga/" + link.externalMangaId },
                    coverUrl = picture?.get("large")?.jsonPrimitive?.contentOrNull
                        ?: picture?.get("medium")?.jsonPrimitive?.contentOrNull ?: link.coverUrl,
                    synopsis = response["synopsis"]?.jsonPrimitive?.contentOrNull,
                    providerStatus = listEntry?.get("status")?.jsonPrimitive?.contentOrNull,
                    score = listEntry?.get("score")?.jsonPrimitive?.contentOrNull,
                    progress = listEntry?.get("num_chapters_read")?.jsonPrimitive?.contentOrNull,
                    chapters = response["num_chapters"]?.jsonPrimitive?.contentOrNull,
                    volumes = response["num_volumes"]?.jsonPrimitive?.contentOrNull,
                    volumeProgress = listEntry?.get("num_volumes_read")?.jsonPrimitive?.contentOrNull,
                    communityRating = response["mean"]?.jsonPrimitive?.contentOrNull,
                    rank = response["rank"]?.jsonPrimitive?.contentOrNull,
                    popularity = response["popularity"]?.jsonPrimitive?.contentOrNull,
                    genres = response["genres"]?.jsonArray?.mapNotNull { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull }.orEmpty(),
                    scoreScale = trackingScoreScale(service),
                )
            }
            DesktopTrackingService.KITSU -> {
                val response = getJson(
                    "https://kitsu.app/api/edge/library-entries/" + link.entryId + "?include=manga.categories",
                    token,
                    KITSU_MEDIA_TYPE,
                )
                val entryAttrs = response["data"]?.jsonObject?.get("attributes")?.jsonObject
                val manga = response["included"]?.jsonArray?.map { it.jsonObject }
                    ?.firstOrNull { it["type"]?.jsonPrimitive?.contentOrNull == "manga" }
                val attrs = manga?.get("attributes")?.jsonObject
                val posters = attrs?.get("posterImage")?.jsonObject
                val included = response["included"]?.jsonArray.orEmpty()
                val categories = included.asSequence()
                    .filter { it.jsonObject["type"]?.jsonPrimitive?.contentOrNull == "categories" }
                    .mapNotNull {
                        it.jsonObject["attributes"]?.jsonObject?.let { categoryAttrs ->
                            categoryAttrs["title"]?.jsonPrimitive?.contentOrNull
                                ?: categoryAttrs["slug"]?.jsonPrimitive?.contentOrNull
                        }
                    }
                    .distinct()
                    .toList()
                DesktopTrackingMetadata(
                    service = service,
                    externalMangaId = link.externalMangaId,
                    title = attrs?.get("canonicalTitle")?.jsonPrimitive?.contentOrNull ?: link.title,
                    url = link.externalUrl.ifBlank { "https://kitsu.app/manga/" + (attrs?.get("slug")?.jsonPrimitive?.contentOrNull ?: link.externalMangaId) },
                    coverUrl = posters?.get("large")?.jsonPrimitive?.contentOrNull
                        ?: posters?.get("small")?.jsonPrimitive?.contentOrNull ?: link.coverUrl,
                    synopsis = attrs?.get("synopsis")?.jsonPrimitive?.contentOrNull,
                    providerStatus = entryAttrs?.get("status")?.jsonPrimitive?.contentOrNull,
                    score = entryAttrs?.get("ratingTwenty")?.jsonPrimitive?.contentOrNull,
                    progress = entryAttrs?.get("progress")?.jsonPrimitive?.contentOrNull,
                    chapters = attrs?.get("chapterCount")?.jsonPrimitive?.contentOrNull,
                    volumes = attrs?.get("volumeCount")?.jsonPrimitive?.contentOrNull,
                    communityRating = attrs?.get("averageRating")?.jsonPrimitive?.contentOrNull,
                    rank = attrs?.get("ratingRank")?.jsonPrimitive?.contentOrNull,
                    popularity = attrs?.get("popularityRank")?.jsonPrimitive?.contentOrNull,
                    genres = categories,
                    scoreScale = trackingScoreScale(service),
                )
            }
            DesktopTrackingService.SHIKIMORI -> {
                val response = getJson("https://shikimori.one/api/v2/mangas/" + link.externalMangaId, token)
                val userRate = getJson("https://shikimori.one/api/v2/user_rates/" + link.entryId, token)
                val picture = response["image"]?.jsonObject
                val urlPart = response["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                DesktopTrackingMetadata(
                    service = service,
                    externalMangaId = link.externalMangaId,
                    title = response["name"]?.jsonPrimitive?.contentOrNull
                        ?: response["russian"]?.jsonPrimitive?.contentOrNull ?: link.title,
                    url = if (urlPart.startsWith("http")) urlPart else "https://shikimori.one" + urlPart,
                    coverUrl = picture?.get("original")?.jsonPrimitive?.contentOrNull
                        ?: picture?.get("preview")?.jsonPrimitive?.contentOrNull ?: link.coverUrl,
                    synopsis = response["description"]?.jsonPrimitive?.contentOrNull,
                    providerStatus = userRate["status"]?.jsonPrimitive?.contentOrNull,
                    score = userRate["score"]?.jsonPrimitive?.contentOrNull,
                    progress = userRate["chapters"]?.jsonPrimitive?.contentOrNull,
                    chapters = response["chapters"]?.jsonPrimitive?.contentOrNull,
                    volumes = response["volumes"]?.jsonPrimitive?.contentOrNull,
                    volumeProgress = userRate["volumes"]?.jsonPrimitive?.contentOrNull,
                    communityRating = response["score"]?.jsonPrimitive?.contentOrNull,
                    rank = shikimoriMetadataRank(response),
                    popularity = response["popularity"]?.jsonPrimitive?.contentOrNull,
                    genres = response["genres"]?.jsonArray?.mapNotNull {
                        it.jsonObject["russian"]?.jsonPrimitive?.contentOrNull
                            ?: it.jsonObject["name"]?.jsonPrimitive?.contentOrNull
                    }.orEmpty(),
                    scoreScale = trackingScoreScale(service),
                )
            }
        }
        val labels = trackingMetadataMetricLabels(service)
        val labelledMetadata = metadata.copy(
            communityRatingLabel = labels.communityRating,
            rankLabel = labels.rank,
            popularityLabel = labels.popularity,
        )
        val withProviderLabels = labelledMetadata.copy(
            availabilityNotes = desktopTrackingMetadataAvailabilityNotes(labelledMetadata),
        )
        val normalizedMetadata = if (service == DesktopTrackingService.ANILIST) {
            withProviderLabels
        } else {
            supplementFromAniList(link.title, withProviderLabels)
        }
        synchronized(links) {
            val index = links.indexOfFirst { it.service == service && it.sourceKey == sourceKey }
            if (index >= 0) {
                links[index] = links[index].copy(
                    title = normalizedMetadata.title,
                    externalUrl = normalizedMetadata.url,
                    coverUrl = normalizedMetadata.coverUrl,
                )
                saveLinks()
            }
        }
        return normalizedMetadata
    }

    fun disconnect(service: DesktopTrackingService) {
        credentials.remove(service)
        pendingOAuth.remove(service)
        persistedServices -= service
        secretStore.delete(secretKey(service))
        publishState()
    }

    fun connectionMessage(service: DesktopTrackingService? = null): String {
        val persisted = service?.let { it in persistedServices } ?: persistedServices.isNotEmpty()
        return if (persisted) {
            "Credentials are stored in the Linux Secret Service."
        } else {
            "No saved keyring credential is available. Credentials will remain in memory until Futon closes."
        }
    }

    private suspend fun loadUser(service: DesktopTrackingService): DesktopTrackingUser {
        val token = ensureAccessToken(service)
        return when (service) {
            DesktopTrackingService.ANILIST -> {
                val payload = buildJsonObject {
                    put("query", "query { Viewer { id name avatar { medium } } }")
                }
                val value = postJson("https://graphql.anilist.co", payload, token)["data"]!!.jsonObject["Viewer"]!!.jsonObject
                DesktopTrackingUser(
                    value["id"]!!.jsonPrimitive.content,
                    value["name"]!!.jsonPrimitive.content,
                    value["avatar"]?.jsonObject?.get("medium")?.jsonPrimitive?.contentOrNull,
                )
            }
            DesktopTrackingService.MYANIMELIST -> {
                val value = getJson("https://api.myanimelist.net/v2/users/@me", token)
                DesktopTrackingUser(value["id"]!!.jsonPrimitive.content, value["name"]!!.jsonPrimitive.content, value["picture"]?.jsonPrimitive?.contentOrNull)
            }
            DesktopTrackingService.KITSU -> {
                val value = getJson(
                    "https://kitsu.app/api/edge/users?filter[self]=true",
                    token,
                    KITSU_MEDIA_TYPE,
                )["data"]!!.jsonArray.first().jsonObject
                val attrs = value["attributes"]!!.jsonObject
                DesktopTrackingUser(
                    value["id"]!!.jsonPrimitive.content,
                    attrs["name"]!!.jsonPrimitive.content,
                    attrs["avatar"]?.jsonObject?.get("small")?.jsonPrimitive?.contentOrNull,
                )
            }
            DesktopTrackingService.SHIKIMORI -> {
                val value = getJson("https://shikimori.one/api/users/whoami", token)
                DesktopTrackingUser(
                    value["id"]!!.jsonPrimitive.content,
                    value["nickname"]!!.jsonPrimitive.content,
                    value["avatar"]?.jsonPrimitive?.contentOrNull,
                )
            }
        }
    }

    private suspend fun exchangeForm(url: String, values: Map<String, String>): Map<String, String> {
        val body = FormBody.Builder().apply { values.forEach { (key, value) -> add(key, value) } }.build()
        return postForm(url, body, null)
    }

    private suspend fun postForm(url: String, body: okhttp3.RequestBody, token: String? = null): Map<String, String> =
        requestJson(url, token) { builder -> builder.post(body) }

    private suspend fun putForm(url: String, body: okhttp3.RequestBody, token: String): JsonObject =
        requestJsonObject(url, token) { builder -> builder.put(body) }

    private suspend fun postJson(
        url: String,
        payload: JsonObject,
        token: String?,
        contentType: String = JSON_MEDIA_TYPE,
        accept: String = JSON_MEDIA_TYPE,
    ): JsonObject {
        val body = json.encodeToString(JsonObject.serializer(), payload)
            .toRequestBody(contentType.toMediaType())
        return requestJsonObject(url, token, accept) { builder -> builder.post(body) }
    }

    private suspend fun patchJson(
        url: String,
        payload: JsonObject,
        token: String,
        contentType: String = JSON_MEDIA_TYPE,
        accept: String = JSON_MEDIA_TYPE,
    ): JsonObject {
        val body = json.encodeToString(JsonObject.serializer(), payload)
            .toRequestBody(contentType.toMediaType())
        return requestJsonObject(url, token, accept) { builder -> builder.patch(body) }
    }

    private suspend fun putJson(
        url: String,
        payload: JsonObject,
        token: String,
        contentType: String = JSON_MEDIA_TYPE,
        accept: String = JSON_MEDIA_TYPE,
    ): JsonObject {
        val body = json.encodeToString(JsonObject.serializer(), payload)
            .toRequestBody(contentType.toMediaType())
        return requestJsonObject(url, token, accept) { builder -> builder.put(body) }
    }

    private suspend fun requestJson(
        url: String,
        token: String?,
        build: (Request.Builder) -> Request.Builder,
    ): Map<String, String> = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url).header("Accept", "application/json")
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer " + token)
        val request = build(builder).build()
        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("HTTP " + response.code + " from tracking provider: " + body.take(400))
            val value = json.parseToJsonElement(body).jsonObject
            value.mapNotNull { (key, item) -> item.jsonPrimitive.contentOrNull?.let { key to it } }.toMap()
        }
    }

    private suspend fun requestJsonObject(
        url: String,
        token: String?,
        accept: String = JSON_MEDIA_TYPE,
        build: (Request.Builder) -> Request.Builder,
    ): JsonObject = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url).header("Accept", accept)
            .header("User-Agent", "Futon Desktop")
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer " + token)
        val request = build(builder).build()
        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("HTTP " + response.code + " from tracking provider: " + body.take(400))
            json.parseToJsonElement(body).jsonObject
        }
    }

    private suspend fun getJson(
        url: String,
        token: String,
        accept: String = JSON_MEDIA_TYPE,
    ): JsonObject = requestJsonObject(url, token, accept) { it.get() }

    private suspend fun getJsonArray(url: String, token: String): List<kotlinx.serialization.json.JsonElement> =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).header("Authorization", "Bearer " + token)
                .header("User-Agent", "Futon Desktop").get().build()
            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IOException("HTTP " + response.code + " from tracking provider: " + body.take(400))
                json.parseToJsonElement(body).jsonArray.toList()
            }
        }

    private fun requireCredentials(service: DesktopTrackingService): DesktopTrackingCredentials =
        credentials[service]?.takeIf { it.accessToken.isNotBlank() }
            ?: throw IllegalStateException("Connect " + service.label + " before using tracking.")

    private suspend fun ensureAccessToken(service: DesktopTrackingService): String {
        val current = requireCredentials(service)
        if (current.expiresAtMillis <= 0L ||
            current.expiresAtMillis - TOKEN_REFRESH_SKEW_MS > System.currentTimeMillis()
        ) {
            return current.accessToken
        }
        if (service == DesktopTrackingService.ANILIST) {
            throw IllegalStateException("Your AniList authorization expired. Reconnect AniList to continue tracking.")
        }
        require(current.refreshToken.isNotBlank()) {
            "Your " + service.label + " authorization expired. Reconnect the provider to continue tracking."
        }
        val refreshed = when (service) {
            DesktopTrackingService.ANILIST -> error("AniList does not support refresh tokens.")
            DesktopTrackingService.MYANIMELIST -> exchangeForm(
                "https://myanimelist.net/v1/oauth2/token",
                linkedMapOf(
                    "client_id" to current.clientId,
                    "grant_type" to "refresh_token",
                    "refresh_token" to current.refreshToken,
                ),
            )
            DesktopTrackingService.KITSU -> postForm(
                "https://kitsu.app/api/oauth/token",
                FormBody.Builder()
                    .add("grant_type", "refresh_token")
                    .add("refresh_token", current.refreshToken)
                    .build(),
            )
            DesktopTrackingService.SHIKIMORI -> exchangeForm(
                "https://shikimori.one/oauth/token",
                linkedMapOf(
                    "grant_type" to "refresh_token",
                    "client_id" to current.clientId,
                    "client_secret" to current.clientSecret,
                    "refresh_token" to current.refreshToken,
                ),
            )
        }
        val access = refreshed["access_token"]?.takeIf { it.isNotBlank() }
            ?: throw IOException(service.label + " did not return a refreshed access token.")
        val updated = current.copy(
            accessToken = access,
            refreshToken = refreshed["refresh_token"]?.takeIf { it.isNotBlank() } ?: current.refreshToken,
            expiresAtMillis = tokenExpiry(refreshed),
        )
        saveCredentials(service, updated)
        return updated.accessToken
    }

    private fun tokenExpiry(token: Map<String, String>): Long {
        val seconds = token["expires_in"]?.toLongOrNull() ?: return 0L
        require(seconds in 60L..(365L * 24L * 60L * 60L)) { "Provider returned an invalid token expiry." }
        return System.currentTimeMillis() + seconds * 1_000L
    }

    private fun saveCredentials(service: DesktopTrackingService, value: DesktopTrackingCredentials) {
        credentials[service] = value
        val persisted = secretStore.isAvailable() &&
            secretStore.put(secretKey(service), json.encodeToString(value))
        if (persisted) persistedServices += service else persistedServices -= service
    }

    private fun publishState() {
        mutableState.value = DesktopTrackingService.entries.associateWith { credentials[it]?.user }
    }

    private suspend fun supplementFromAniList(
        linkedTitle: String,
        metadata: DesktopTrackingMetadata,
    ): DesktopTrackingMetadata {
        val needsSupplement = metadata.synopsis.isNullOrBlank() ||
            metadata.chapters.isNullOrBlank() ||
            metadata.volumes.isNullOrBlank() ||
            metadata.communityRating.isNullOrBlank() ||
            metadata.rank.isNullOrBlank() ||
            metadata.popularity.isNullOrBlank() ||
            metadata.genres.isEmpty() ||
            metadata.coverUrl.isNullOrBlank()
        if (!needsSupplement) return metadata

        return try {
            val payload = buildJsonObject {
                put(
                    "query",
                    "query ($" + "search: String!) { Page(page: 1, perPage: 20) { media(type: MANGA, search: $" +
                        "search) { title { userPreferred english romaji native } description chapters volumes " +
                        "averageScore meanScore popularity rankings { rank type } genres coverImage { large } } } }",
                )
                put("variables", buildJsonObject { put("search", linkedTitle) })
            }
            val response = postJson("https://graphql.anilist.co", payload, null)
            val candidates = response["data"]?.jsonObject
                ?.get("Page")?.jsonObject
                ?.get("media")?.jsonArray
                .orEmpty()
            val supplemental = candidates.firstNotNullOfOrNull { candidate ->
                parseAniListSupplementalMetadata(linkedTitle, candidate.jsonObject)
            }
            if (supplemental == null) {
                metadata.copy(
                    supplementalMetadataSource = "No exact-title AniList match",
                    availabilityNotes = metadata.availabilityNotes + "No exact-title AniList supplemental match",
                )
            } else {
                mergeAniListSupplementalMetadata(metadata, supplemental)
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            metadata.copy(
                supplementalMetadataSource = "AniList lookup unavailable",
                availabilityNotes = metadata.availabilityNotes + "AniList supplemental lookup unavailable",
            )
        }
    }

    private fun loadLinks() {
        if (!Files.isRegularFile(linksFile)) return
        runCatching {
            json.decodeFromString<List<DesktopTrackingLink>>(Files.readString(linksFile))
        }.onSuccess { restored ->
            synchronized(links) {
                links.clear()
                links.addAll(restored)
            }
        }
    }

    private fun saveLinks() {
        Files.createDirectories(dataDirectory)
        restrictPermissions(dataDirectory, DIRECTORY_PERMISSIONS)
        val temporary = Files.createTempFile(dataDirectory, ".tracking-links-", ".tmp")
        try {
            Files.writeString(
                temporary,
                json.encodeToString(links.toList()),
                Charsets.UTF_8,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING,
            )
            restrictPermissions(temporary, FILE_PERMISSIONS)
            try {
                Files.move(temporary, linksFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, linksFile, StandardCopyOption.REPLACE_EXISTING)
            }
            restrictPermissions(linksFile, FILE_PERMISSIONS)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun secretKey(service: DesktopTrackingService): String =
        "tracking-" + MessageDigest.getInstance("SHA-256")
            .digest(service.name.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun parseCallback(callback: String): MutableMap<String, String> {
        val uri = URI(callback.trim())
        require(uri.rawQuery != null) { "The copied callback URL has no query string." }
        val result = linkedMapOf<String, String>()
        uri.rawQuery.split('&').forEach { parameter ->
            val parts = parameter.split('=', limit = 2)
            result[decode(parts[0])] = decode(parts.getOrElse(1) { "" })
        }
        return result
    }

    private fun encodeParams(values: Map<String, String>): String =
        values.entries.joinToString("&") { encode(it.key) + "=" + encode(it.value) }

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8)
    private fun decode(value: String): String = URLDecoder.decode(value, Charsets.UTF_8)

    private fun randomToken(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun restrictPermissions(path: Path, permissions: Set<PosixFilePermission>) {
        runCatching { Files.setPosixFilePermissions(path, permissions) }
    }

    private companion object {
        const val JSON_MEDIA_TYPE = "application/json; charset=utf-8"
        const val KITSU_MEDIA_TYPE = "application/vnd.api+json"
        const val TOKEN_REFRESH_SKEW_MS = 60_000L
        const val MAX_COMMENT_CHARS = 2_000

        val DIRECTORY_PERMISSIONS = setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
            PosixFilePermission.OWNER_EXECUTE,
        )
        val FILE_PERMISSIONS = setOf(
            PosixFilePermission.OWNER_READ,
            PosixFilePermission.OWNER_WRITE,
        )
    }
}
