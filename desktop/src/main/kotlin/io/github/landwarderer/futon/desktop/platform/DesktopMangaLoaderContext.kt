package io.github.landwarderer.futon.desktop.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.openjdk.nashorn.api.scripting.ClassFilter
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory
import org.koitharu.kotatsu.parsers.DirectParsersAccess
import org.koitharu.kotatsu.parsers.MangaLoaderContext
import org.koitharu.kotatsu.parsers.MangaParser
import org.koitharu.kotatsu.parsers.ParsersBundle
import org.koitharu.kotatsu.parsers.bitmap.Bitmap
import org.koitharu.kotatsu.parsers.bitmap.Rect
import org.koitharu.kotatsu.parsers.config.ConfigKey
import org.koitharu.kotatsu.parsers.config.MangaSourceConfig
import org.koitharu.kotatsu.parsers.core.ParsersBundleImpl
import org.koitharu.kotatsu.parsers.model.MangaSource
import org.koitharu.kotatsu.parsers.model.ParserMangaSource
import io.github.landwarderer.futon.desktop.source.DesktopSourceSessionManager
import io.github.landwarderer.futon.desktop.source.DesktopSourceConfigStore
import org.koitharu.kotatsu.parsers.network.UserAgents
import org.koitharu.kotatsu.parsers.util.requireBody
import java.awt.Desktop
import java.awt.image.BufferedImage
import io.github.landwarderer.futon.desktop.media.DesktopImageDecoder
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

/**
 * JVM implementation of the parser host contract. It deliberately does not disable TLS verification,
 * and Java access is disabled in the JavaScript engine used by source scripts.
 */
@OptIn(DirectParsersAccess::class)
class DesktopMangaLoaderContext : MangaLoaderContext() {

    val sourceSessions = DesktopSourceSessionManager()
    val sourceConfigStore = DesktopSourceConfigStore()
    private val sourceDomains = ConcurrentHashMap<String, String>()

    override val parsers: ParsersBundle = ParsersBundleImpl

    fun newDesktopParserInstance(source: ParserMangaSource): MangaParser {
        val parser = newParserInstance(source)
        sourceDomains[source.name] = parser.domain.lowercase().trimStart('.').trimEnd('.')
        return parser
    }

    private fun sourceOwnsRequestHost(sourceName: String, requestHost: String): Boolean {
        val domain = sourceDomains[sourceName] ?: return false
        return io.github.landwarderer.futon.desktop.source.isSourceHostOrSubdomain(domain, requestHost)
    }
    override val cookieJar: CookieJar = DesktopCookieJar()

    override val httpClient: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .addNetworkInterceptor { chain ->
            val original = chain.request()
            val builder = original.newBuilder()
                .header("User-Agent", UserAgents.FIREFOX_DESKTOP)
            val source = original.tag(MangaSource::class.java)
            val requestHost = original.url.host.lowercase()
            val credentialsBelongToSource = source?.let { sourceOwnsRequestHost(it.name, requestHost) } == true
            if (source != null && credentialsBelongToSource) {
                val session = sourceSessions.load(source.name)
                session.headers.forEach { (name, value) -> builder.header(name, value) }
                val browserCookies = sourceSessions.browserCookiesFor(source.name, original.url)
                val cookieParts = listOf(
                    original.header("Cookie").orEmpty(),
                    session.cookieHeader,
                    browserCookies.joinToString("; ") { it.name + "=" + it.value },
                ).filter { it.isNotBlank() }
                if (cookieParts.isNotEmpty()) {
                    builder.header("Cookie", cookieParts.joinToString("; "))
                }
            }
            chain.proceed(builder.build())
        }
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()

    @Suppress("OVERRIDE_DEPRECATION")
    override suspend fun evaluateJs(script: String): String? = evaluateJs("", script, DEFAULT_SCRIPT_TIMEOUT_MS)

    override suspend fun evaluateJs(baseUrl: String, script: String, timeout: Long): String? {
        require(script.length <= MAX_SCRIPT_LENGTH) { "Source script exceeds the desktop execution limit" }
        val task = FutureTask<String?> {
            val engine = NashornScriptEngineFactory().getScriptEngine(
                arrayOf("--no-java", "--no-syntax-extensions"),
                Thread.currentThread().contextClassLoader,
                ClassFilter { false },
            )
            engine.eval(script)?.toString()?.takeUnless { it.isBlank() || it == "null" }
        }
        return withContext(Dispatchers.IO) {
            val worker = Thread(task, "futon-source-script").apply {
                isDaemon = true
                start()
            }
            try {
                task.get(timeout.coerceIn(1L, MAX_SCRIPT_TIMEOUT_MS), TimeUnit.MILLISECONDS)
            } catch (error: java.util.concurrent.TimeoutException) {
                task.cancel(true)
                worker.interrupt()
                throw IllegalStateException("Source JavaScript exceeded its execution limit", error)
            }
        }
    }

    override fun getConfig(source: MangaSource): MangaSourceConfig = sourceConfigStore.createConfig(source.name)

    override fun getDefaultUserAgent(): String = UserAgents.FIREFOX_DESKTOP

    override fun requestBrowserAction(parser: org.koitharu.kotatsu.parsers.MangaParser, url: String): Nothing {
        val browserUri = io.github.landwarderer.futon.desktop.source.sourceBrowserActionUri(parser.domain, url)
        runCatching {
            check(Desktop.isDesktopSupported()) { "A desktop browser is not available" }
            Desktop.getDesktop().browse(browserUri)
        }.getOrElse {
            throw IllegalStateException("Open this source URL in a browser to complete verification: $browserUri", it)
        }
        throw UnsupportedOperationException(
            "The source verification page was opened. Complete it in your browser, then return to Sources → Authentication and import that browser profile's cookies.",
        )
    }

    override fun redrawImageResponse(response: Response, redraw: (Bitmap) -> Bitmap): Response {
        val sourceBytes = response.requireBody().bytes()
        val source = DesktopImageDecoder.decode(sourceBytes)
        checkNotNull(source) { "The parser returned an image format unsupported by the desktop image pipeline" }
        val result = (redraw(DesktopBitmap(source)) as DesktopBitmap).image
        val output = ByteArrayOutputStream()
        check(ImageIO.write(result, "png", output)) { "Unable to encode the transformed image" }
        return response.newBuilder()
            .body(output.toByteArray().toResponseBody("image/png".toMediaType()))
            .build()
    }

    override fun createBitmap(width: Int, height: Int): Bitmap {
        require(width in 1..MAX_BITMAP_DIMENSION && height in 1..MAX_BITMAP_DIMENSION) {
            "Parser requested an unreasonable bitmap size: ${width}x$height"
        }
        return DesktopBitmap(BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB))
    }

    private class DesktopCookieJar : CookieJar {
        private val cookies = ArrayList<Cookie>()

        @Synchronized
        override fun saveFromResponse(url: okhttp3.HttpUrl, newCookies: List<Cookie>) {
            val now = System.currentTimeMillis()
            cookies.removeAll { it.expiresAt <= now }
            for (cookie in newCookies) {
                cookies.removeAll {
                    it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path
                }
                if (cookie.expiresAt > now) cookies += cookie
            }
        }

        @Synchronized
        override fun loadForRequest(url: okhttp3.HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            cookies.removeAll { it.expiresAt <= now }
            return cookies.filter { it.matches(url) }
        }
    }

    private class DesktopBitmap(
        val image: BufferedImage,
    ) : Bitmap {
        override val width: Int get() = image.width
        override val height: Int get() = image.height

        override fun drawBitmap(sourceBitmap: Bitmap, src: Rect, dst: Rect) {
            val source = (sourceBitmap as DesktopBitmap).image
            val graphics = image.createGraphics()
            try {
                graphics.drawImage(
                    source.getSubimage(src.left, src.top, src.width, src.height),
                    dst.left,
                    dst.top,
                    dst.width,
                    dst.height,
                    null,
                )
            } finally {
                graphics.dispose()
            }
        }
    }

    private companion object {
        const val DEFAULT_SCRIPT_TIMEOUT_MS = 10_000L
        const val MAX_SCRIPT_TIMEOUT_MS = 30_000L
        const val MAX_SCRIPT_LENGTH = 1_000_000
        const val MAX_BITMAP_DIMENSION = 16_384
    }
}
