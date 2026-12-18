package io.github.landwarderer.futon.desktop.source

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopSourceChallengeDetectorTest {
    @Test
    fun detectsCloudflareAndCaptchaPages() {
        val cloudflare = DesktopSourceChallengeDetector.message(
            "Example",
            200,
            "<html><title>Just a moment...</title><div id='cf-chl-widget'></div></html>",
        )
        assertNotNull(cloudflare)
        assertTrue(cloudflare.contains("complete any verification manually"))
        assertTrue(cloudflare.contains("does not solve CAPTCHA"))
        assertNotNull(DesktopSourceChallengeDetector.message("Example", 200, "<div class='g-recaptcha'></div>"))
    }

    @Test
    fun detectsAuthenticationAndRateLimitResponsesWithoutFlaggingNormalPages() {
        assertNotNull(DesktopSourceChallengeDetector.message("Example", 401, ""))
        assertNotNull(DesktopSourceChallengeDetector.message("Example", 403, ""))
        assertNotNull(DesktopSourceChallengeDetector.message("Example", 429, ""))
        assertNull(
            DesktopSourceChallengeDetector.message(
                "Example",
                200,
                "<html><body>Chapter 1. The hero opens the gate.</body></html>",
            ),
        )
    }
}
