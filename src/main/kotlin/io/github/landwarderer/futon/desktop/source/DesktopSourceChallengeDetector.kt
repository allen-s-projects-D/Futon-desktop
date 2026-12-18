package io.github.landwarderer.futon.desktop.source

/** Detects browser-verification pages without attempting to bypass them. */
object DesktopSourceChallengeDetector {
    private val markers = listOf(
        "cf-chl-",
        "__cf_chl",
        "challenge-platform",
        "just a moment...",
        "attention required! | cloudflare",
        "verify you are human",
        "checking your browser before accessing",
        "unusual traffic",
        "complete the security check",
        "captcha-container",
        "g-recaptcha",
        "h-captcha",
    )

    fun message(sourceName: String, statusCode: Int, responseBody: String): String? {
        val sample = responseBody.take(256 * 1024).lowercase()
        val markerFound = markers.any(sample::contains)
        if (!markerFound && statusCode !in setOf(401, 403, 429)) return null
        val statusReason = when (statusCode) {
            401 -> "The site requires an authenticated browser session."
            403 -> "The site denied the desktop request."
            429 -> "The site rate-limited the desktop request."
            else -> "The site returned a browser verification page."
        }
        return "$sourceName: $statusReason Open the source in your browser, complete any verification manually, then import its cookies under Sources → Authentication. The desktop app does not solve CAPTCHA or bypass anti-bot checks."
    }
}
