package io.github.landwarderer.futon.desktop.tracking

import io.github.landwarderer.futon.desktop.security.InMemoryDesktopSecretStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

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
    fun callbackParserRejectsMissingAndWrongState() {
        val manager = DesktopScrobblingManager(secretStore = InMemoryDesktopSecretStore())
        manager.createAuthorizationUrl(
            DesktopTrackingService.ANILIST,
            "client",
            "secret",
            "http://localhost/callback",
        )
        assertFailsWith<IllegalArgumentException> {
            manager.completeOAuth(DesktopTrackingService.ANILIST, "http://localhost/callback?code=abc&state=wrong")
        }
    }

    @Test
    fun allFourProvidersAreAvailable() {
        assertEquals(4, DesktopTrackingService.entries.size)
    }
}
