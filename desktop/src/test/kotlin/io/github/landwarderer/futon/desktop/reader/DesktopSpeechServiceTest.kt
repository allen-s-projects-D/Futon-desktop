package io.github.landwarderer.futon.desktop.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DesktopSpeechServiceTest {
    @Test
    fun normalizationRemovesControlCharactersAndKeepsNewlines() {
        assertEquals("first\nsecond", DesktopSpeechService.normalizeText("first\u0000\nsecond"))
    }

    @Test
    fun emptySpeechIsRejected() {
        assertFailsWith<IllegalArgumentException> { DesktopSpeechService.normalizeText(" \u0000 ") }
    }

    @Test
    fun excessiveTextIsRejected() {
        assertFailsWith<IllegalArgumentException> {
            DesktopSpeechService.normalizeText("x".repeat(DesktopSpeechService.MAX_SPEECH_CHARS + 1))
        }
    }
}
