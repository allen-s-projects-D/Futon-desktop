package io.github.landwarderer.futon.desktop.tracking

import io.github.landwarderer.futon.desktop.security.InMemoryDesktopSecretStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class DesktopScrobblingManagerTest {
    @Test
    fun oauthUrlIncludesStateAndMalUsesPkceVerifier() {
        val manager = DesktopScrobblingManager(secretStore = InMemoryDesktopSecretStore())
        val aniList = manager.createAuthorizationUrl(
            DesktopTrackingService.ANILIST,
            "client",
            "secret",
            "http://localhost/callback",
        )
        assertTrue(aniList.contains("state="))
        val mal = manager.createAuthorizationUrl(
            DesktopTrackingService.MYANIMELIST,
            "mal-client",
            "",
            "http://localhost/callback",
        )
        assertTrue(mal.contains("code_challenge="))
        assertTrue(mal.contains("code_challenge_method=plain"))
    }

    @Test
    fun callbackParserRejectsMissingAndWrongState() = runBlocking {
        val manager = DesktopScrobblingManager(secretStore = InMemoryDesktopSecretStore())
        manager.createAuthorizationUrl(
            DesktopTrackingService.ANILIST,
            "client",
            "secret",
            "http://localhost/callback",
        )
        val failure = runCatching {
            manager.completeOAuth(DesktopTrackingService.ANILIST, "http://localhost/callback?code=abc&state=wrong")
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }

    @Test
    fun trackingStatesMapToProviderSpecificValues() {
        assertEquals("CURRENT", DesktopTrackingStatus.READING.aniList)
        assertEquals("reading", DesktopTrackingStatus.READING.myAnimeList)
        assertEquals("current", DesktopTrackingStatus.READING.kitsu)
        assertEquals("watching", DesktopTrackingStatus.READING.shikimori)

        assertEquals("PAUSED", DesktopTrackingStatus.ON_HOLD.aniList)
        assertEquals("on_hold", DesktopTrackingStatus.ON_HOLD.myAnimeList)
        assertEquals("on_hold", DesktopTrackingStatus.ON_HOLD.kitsu)
        assertEquals("on_hold", DesktopTrackingStatus.ON_HOLD.shikimori)

        assertEquals("PLANNING", DesktopTrackingStatus.PLANNED.aniList)
        assertEquals("plan_to_read", DesktopTrackingStatus.PLANNED.myAnimeList)
        assertEquals("planned", DesktopTrackingStatus.PLANNED.kitsu)
        assertEquals("planned", DesktopTrackingStatus.PLANNED.shikimori)
    }

    @Test
    fun rereadingIsOnlyAvailableWhereAndroidSupportsIt() {
        assertTrue(DesktopTrackingStatus.RE_READING.supportedServices.contains(DesktopTrackingService.ANILIST))
        assertTrue(DesktopTrackingStatus.RE_READING.supportedServices.contains(DesktopTrackingService.SHIKIMORI))
        assertTrue(!DesktopTrackingStatus.RE_READING.supportedServices.contains(DesktopTrackingService.MYANIMELIST))
        assertTrue(!DesktopTrackingStatus.RE_READING.supportedServices.contains(DesktopTrackingService.KITSU))
        assertEquals("REPEATING", DesktopTrackingStatus.RE_READING.aniList)
        assertEquals("rewatching", DesktopTrackingStatus.RE_READING.shikimori)
    }

    @Test
    fun providerScoresExplainTheirNativeScales() {
        assertEquals("AniList account scale", trackingScoreScale(DesktopTrackingService.ANILIST))
        assertEquals("out of 10", trackingScoreScale(DesktopTrackingService.MYANIMELIST))
        assertEquals("out of 20", trackingScoreScale(DesktopTrackingService.KITSU))
        assertEquals("out of 10", trackingScoreScale(DesktopTrackingService.SHIKIMORI))
    }

    @Test
    fun metadataAvailabilityExplainsFieldsNotReturnedByProvider() {
        val kitsu = DesktopTrackingMetadata(
            service = DesktopTrackingService.KITSU,
            externalMangaId = "1",
            title = "Example",
            url = "https://kitsu.app/manga/example",
        )
        val notes = desktopTrackingMetadataAvailabilityNotes(kitsu)
        assertTrue(notes.any { it.contains("volume progress") })
        assertTrue(notes.any { it == "Synopsis" })
    }

    @Test
    fun shikimoriReadsRankedFromTheCurrentMangaSchema() {
        val currentPayload = Json.parseToJsonElement("""{"ranked": 12, "rank": 99}""").jsonObject
        val legacyPayload = Json.parseToJsonElement("""{"rank": 8}""").jsonObject

        assertEquals("12", shikimoriMetadataRank(currentPayload))
        assertEquals("8", shikimoriMetadataRank(legacyPayload))
    }

    @Test
    fun providerMetadataLabelsPreserveNativeMetricMeaningAndScale() {
        assertEquals(
            "Average score (/100)",
            trackingMetadataMetricLabels(DesktopTrackingService.ANILIST).communityRating,
        )
        assertEquals(
            "Mean score (/10)",
            trackingMetadataMetricLabels(DesktopTrackingService.MYANIMELIST).communityRating,
        )
        assertEquals(
            "Average rating (1–100)",
            trackingMetadataMetricLabels(DesktopTrackingService.KITSU).communityRating,
        )
        assertEquals(
            "Community score (/10)",
            trackingMetadataMetricLabels(DesktopTrackingService.SHIKIMORI).communityRating,
        )
        assertEquals(
            "Users with title on list",
            trackingMetadataMetricLabels(DesktopTrackingService.ANILIST).popularity,
        )
        assertEquals(
            "Popularity position",
            trackingMetadataMetricLabels(DesktopTrackingService.SHIKIMORI).popularity,
        )
    }

    @Test
    fun supplementalAniListLookupRequiresAnExactNormalizedTitleMatch() {
        val media = Json.parseToJsonElement(
            """{
                "title": {
                    "english": "Mushoku Tensei: Jobless Reincarnation",
                    "romaji": "Mushoku Tensei",
                    "native": "無職転生"
                },
                "description": "A synopsis",
                "chapters": 100,
                "volumes": 26,
                "averageScore": 84,
                "popularity": 12000,
                "rankings": [{"rank": 9, "type": "RATED"}],
                "genres": ["Adventure", "Fantasy"]
            }""",
        ).jsonObject

        val matched = parseAniListSupplementalMetadata("MUSHOKU TENSEI — JOBLESS REINCARNATION", media)
        assertNotNull(matched)
        assertEquals("100", matched.chapters)
        assertEquals("84", matched.communityRating)
        assertNull(parseAniListSupplementalMetadata("Mushoku Tensei II", media))
    }

    @Test
    fun supplementalMetadataFillsOnlyMissingFieldsAndPreservesLinkedProgress() {
        val primary = DesktopTrackingMetadata(
            service = DesktopTrackingService.SHIKIMORI,
            externalMangaId = "shiki-1",
            title = "Example",
            url = "https://shikimori.one/mangas/1",
            providerStatus = "reading",
            score = "8",
            progress = "12",
            volumeProgress = "2",
            chapters = null,
            communityRating = null,
        )
        val supplemental = DesktopAniListSupplementalMetadata(
            synopsis = "Supplemental synopsis",
            chapters = "50",
            volumes = "10",
            communityRating = "82",
            rank = "7",
            popularity = "3000",
            genres = listOf("Drama"),
        )

        val merged = mergeAniListSupplementalMetadata(primary, supplemental)

        assertEquals("reading", merged.providerStatus)
        assertEquals("8", merged.score)
        assertEquals("12", merged.progress)
        assertEquals("2", merged.volumeProgress)
        assertEquals("50", merged.chapters)
        assertEquals("82", merged.communityRating)
        assertEquals("7", merged.rank)
        assertEquals(listOf("Drama"), merged.genres)
        assertEquals("AniList (exact-title match)", merged.supplementalMetadataSource)
        assertTrue(merged.communityRatingLabel.startsWith("AniList"))
    }

    @Test
    fun allFourProvidersAreAvailable() {
        assertEquals(4, DesktopTrackingService.entries.size)
    }
}
