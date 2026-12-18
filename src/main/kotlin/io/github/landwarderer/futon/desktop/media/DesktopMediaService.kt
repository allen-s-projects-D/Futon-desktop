package io.github.landwarderer.futon.desktop.media

import io.github.landwarderer.futon.desktop.data.DesktopLibraryItem
import org.apache.pdfbox.Loader
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.rendering.ImageType
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.awt.image.BufferedImage
import io.github.landwarderer.futon.desktop.media.DesktopImageDecoder
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.imageio.ImageIO

data class LocalMediaPage(
    val image: BufferedImage? = null,
    val text: String? = null,
)

/**
 * Reader for locally imported CBZ, PDF, and EPUB documents.
 * Archive entry count and decompressed entry sizes are bounded to reduce zip-bomb exposure.
 */
object DesktopMediaService {

    fun pageCount(item: DesktopLibraryItem): Int {
        val file = requireFile(item)
        return when (item.format?.lowercase(Locale.ROOT)) {
            "cbz" -> imageEntries(file).size
            "pdf" -> Loader.loadPDF(file).use { it.numberOfPages }
            "epub" -> epubSpine(file).size
            else -> throw UnsupportedOperationException("Unsupported local media format: ${item.format}")
        }
    }

    fun loadPage(item: DesktopLibraryItem, pageIndex: Int): LocalMediaPage {
        val file = requireFile(item)
        require(pageIndex >= 0) { "Page index cannot be negative" }
        return when (item.format?.lowercase(Locale.ROOT)) {
            "cbz" -> {
                val entryName = imageEntries(file).getOrNull(pageIndex)
                    ?: throw IndexOutOfBoundsException("CBZ page $pageIndex does not exist")
                ZipFile(file).use { archive ->
                    val entry = archive.getEntry(entryName)
                        ?: throw IllegalStateException("Archive entry disappeared: $entryName")
                    requireSafeEntry(entry)
                    val bytes = archive.getInputStream(entry).use { it.readNBytes(MAX_ARCHIVE_ENTRY_BYTES.toInt() + 1) }
                    require(bytes.size <= MAX_ARCHIVE_ENTRY_BYTES.toInt()) {
                        "CBZ image exceeds the reader image limit: $entryName"
                    }
                    val image = DesktopImageDecoder.decode(bytes)
                    LocalMediaPage(image = checkNotNull(image) { "Unsupported image in CBZ: $entryName" })
                }
            }
            "pdf" -> Loader.loadPDF(file).use { document ->
                require(pageIndex < document.numberOfPages) { "PDF page $pageIndex does not exist" }
                val renderer = PDFRenderer(document)
                LocalMediaPage(image = renderer.renderImage(pageIndex, PDF_RENDER_SCALE, ImageType.RGB))
            }
            "epub" -> LocalMediaPage(text = epubSpine(file).getOrNull(pageIndex)
                ?: throw IndexOutOfBoundsException("EPUB chapter $pageIndex does not exist"))
            else -> throw UnsupportedOperationException("Unsupported local media format: ${item.format}")
        }
    }

    fun inspect(path: Path): DesktopLibraryItem {
        val file = path.toAbsolutePath().normalize().toFile()
        require(file.isFile) { "The selected file does not exist." }
        require(file.length() <= MAX_MEDIA_FILE_BYTES) { "The selected file is larger than the desktop import limit." }
        val extension = file.extension.lowercase(Locale.ROOT)
        require(extension in DesktopLibraryStoreFormats) {
            "Unsupported file type .$extension. Futon desktop supports CBZ, PDF, and EPUB imports."
        }
        val item = DesktopLibraryItem(
            id = "local:${file.absolutePath}",
            title = file.nameWithoutExtension,
            filePath = file.absolutePath,
            format = extension,
            isFavorite = false,
        )
        val count = pageCount(item)
        require(count > 0) { "The selected document does not contain readable pages." }
        return item.copy(pageCount = count)
    }

    private fun requireFile(item: DesktopLibraryItem): File {
        val path = requireNotNull(item.filePath) { "This library entry is not a local file." }
        val file = File(path)
        require(file.isFile) { "Local file is missing: $path" }
        require(file.length() <= MAX_MEDIA_FILE_BYTES) { "The file exceeds the desktop reader limit." }
        return file
    }

    private fun imageEntries(file: File): List<String> = ZipFile(file).use { archive ->
        val entries = archive.entries().asSequence()
            .filterNot { it.isDirectory }
            .filter { isImage(it.name) }
            .onEach(::requireSafeEntry)
            .map { it.name }
            .toList()
            .sortedWith(NATURAL_ORDER)
        require(entries.size <= MAX_ARCHIVE_ENTRIES) { "CBZ contains too many image entries." }
        entries
    }

    private fun epubSpine(file: File): List<String> = ZipFile(file).use { archive ->
        val container = archive.getEntry("META-INF/container.xml")
            ?: throw IllegalArgumentException("EPUB is missing META-INF/container.xml")
        val containerDocument = archive.getInputStream(container).bufferedReader().use { reader ->
            Jsoup.parse(reader.readText(), "", Parser.xmlParser())
        }
        val packagePath = containerDocument.selectFirst("rootfile")?.attr("full-path")
            ?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("EPUB package document was not found")
        val normalizedPackagePath = normalizeZipPath(packagePath)
        val packageEntry = archive.getEntry(normalizedPackagePath)
            ?: throw IllegalArgumentException("EPUB package document is missing: $normalizedPackagePath")
        val packageDocument = archive.getInputStream(packageEntry).bufferedReader().use { reader ->
            Jsoup.parse(reader.readText(), "", Parser.xmlParser())
        }
        val manifest = packageDocument.select("manifest > item")
            .associate { element -> element.attr("id") to element.attr("href") }
        val packageDirectory = normalizedPackagePath.substringBeforeLast('/', "")
        val chapterPaths = packageDocument.select("spine > itemref")
            .mapNotNull { itemRef -> manifest[itemRef.attr("idref")] }
            .map { href ->
                val decoded = java.net.URLDecoder.decode(href, StandardCharsets.UTF_8)
                normalizeZipPath(listOf(packageDirectory, decoded).filter { it.isNotBlank() }.joinToString("/"))
            }
            .distinct()
        require(chapterPaths.size <= MAX_ARCHIVE_ENTRIES) { "EPUB contains too many chapters." }
        chapterPaths.map { chapterPath ->
            val entry = archive.getEntry(chapterPath)
                ?: throw IllegalArgumentException("EPUB chapter is missing: $chapterPath")
            requireSafeEntry(entry)
            archive.getInputStream(entry).bufferedReader().use { reader ->
                val html = Jsoup.parse(reader.readText())
                html.select("script, style, nav, noscript").remove()
                html.body().text().take(MAX_EPUB_CHAPTER_CHARS)
            }
        }
    }

    private fun normalizeZipPath(path: String): String {
        val segments = path.replace('\\', '/').split('/')
        val normalized = ArrayDeque<String>()
        for (segment in segments) {
            when (segment) {
                "", "." -> Unit
                ".." -> {
                    require(normalized.isNotEmpty()) { "EPUB contains an unsafe path." }
                    normalized.removeLast()
                }
                else -> normalized.addLast(segment)
            }
        }
        return normalized.joinToString("/")
    }

    private fun requireSafeEntry(entry: ZipEntry) {
        require(entry.size >= 0L && entry.size <= MAX_ARCHIVE_ENTRY_BYTES) {
            "Archive entry is larger than the permitted size: ${entry.name}"
        }
    }

    private fun isImage(path: String): Boolean {
        val extension = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return extension in setOf(
            "jpg", "jpeg", "png", "gif", "bmp", "webp", "tif", "tiff",
            "avif", "heic", "heif", "jxl", "tga", "psd", "ico",
            "pcx", "pict", "pct", "icns", "iff", "ilbm", "lbm",
            "pnm", "pbm", "pgm", "ppm", "hdr", "sgi", "rgb", "rgba", "bw", "xwd",
        )
    }

    private val NATURAL_ORDER = Comparator<String> { left, right ->
        compareNatural(left.lowercase(Locale.ROOT), right.lowercase(Locale.ROOT))
    }

    private fun compareNatural(left: String, right: String): Int {
        var a = 0
        var b = 0
        while (a < left.length && b < right.length) {
            val ca = left[a]
            val cb = right[b]
            if (ca.isDigit() && cb.isDigit()) {
                val startA = a
                val startB = b
                while (a < left.length && left[a].isDigit()) a++
                while (b < right.length && right[b].isDigit()) b++
                val numberA = left.substring(startA, a).trimStart('0').ifEmpty { "0" }
                val numberB = right.substring(startB, b).trimStart('0').ifEmpty { "0" }
                val lengthComparison = numberA.length.compareTo(numberB.length)
                if (lengthComparison != 0) return lengthComparison
                val numberComparison = numberA.compareTo(numberB)
                if (numberComparison != 0) return numberComparison
            } else {
                if (ca != cb) return ca.compareTo(cb)
                a++
                b++
            }
        }
        return (left.length - a).compareTo(right.length - b)
    }

    private const val PDF_RENDER_SCALE = 1.25f
    private const val MAX_MEDIA_FILE_BYTES = 512L * 1024L * 1024L
    private const val MAX_ARCHIVE_ENTRY_BYTES = 48L * 1024L * 1024L
    private const val MAX_ARCHIVE_ENTRIES = 20_000
    private const val MAX_EPUB_CHAPTER_CHARS = 500_000
    private val DesktopLibraryStoreFormats = setOf("cbz", "pdf", "epub")
}
