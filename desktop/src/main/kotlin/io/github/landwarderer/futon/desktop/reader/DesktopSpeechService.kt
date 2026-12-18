package io.github.landwarderer.futon.desktop.reader

import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Linux desktop text-to-speech adapter using an installed eSpeak-compatible command.
 * No text is passed through a shell command or written to a temporary file; it is sent on stdin.
 */
class DesktopSpeechService : AutoCloseable {
    @Volatile
    private var process: Process? = null

    fun availableEngine(): String? = listOf("espeak-ng", "espeak").firstOrNull { executable ->
        runCatching {
            val check = ProcessBuilder("sh", "-c", "command -v " + executable + " >/dev/null 2>&1").start()
            check.waitFor(2, TimeUnit.SECONDS) && check.exitValue() == 0
        }.getOrDefault(false)
    }

    @Synchronized
    fun speak(text: String, wordsPerMinute: Int = DEFAULT_SPEED) {
        val normalized = normalizeText(text)
        require(wordsPerMinute in MIN_SPEED..MAX_SPEED) { "Speech speed is outside the supported range." }
        val engine = availableEngine()
            ?: throw IllegalStateException("Install espeak-ng or espeak to enable text-to-speech.")
        stop()
        val started = ProcessBuilder(engine, "-s", wordsPerMinute.toString())
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        process = started
        try {
            started.outputStream.bufferedWriter(StandardCharsets.UTF_8).use { writer ->
                writer.write(normalized)
                writer.flush()
            }
        } catch (error: IOException) {
            started.destroyForcibly()
            process = null
            throw IllegalStateException("Unable to send text to the speech engine.", error)
        }
        Thread({
            runCatching { started.waitFor() }
            synchronized(this) {
                if (process === started) process = null
            }
        }, "futon-speech-monitor").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun stop() {
        val active = process ?: return
        active.destroy()
        if (!active.waitFor(500, TimeUnit.MILLISECONDS)) active.destroyForcibly()
        process = null
    }

    override fun close() = stop()

    companion object {
        const val MAX_SPEECH_CHARS = 500_000
        const val DEFAULT_SPEED = 175
        const val MIN_SPEED = 100
        const val MAX_SPEED = 350

        fun normalizeText(value: String): String {
            val normalized = value.filter { character ->
                character == '\n' || character == '\t' || character >= ' '
            }.trim()
            require(normalized.isNotEmpty()) { "There is no readable text to speak." }
            require(normalized.length <= MAX_SPEECH_CHARS) {
                "The selected text is too large for one speech session."
            }
            return normalized
        }
    }
}
