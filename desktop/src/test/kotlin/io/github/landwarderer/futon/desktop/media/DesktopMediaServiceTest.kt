package io.github.landwarderer.futon.desktop.media

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO

class DesktopMediaServiceTest {
    @TempDir
    lateinit var temporaryDirectory: Path

    @Test
    fun cbzPagesAreSortedNaturallyAndRendered() {
        val archive = temporaryDirectory.resolve("sample.cbz")
        ZipOutputStream(java.nio.file.Files.newOutputStream(archive)).use { zip ->
            addImage(zip, "page10.png", 10)
            addImage(zip, "page2.png", 2)
            addImage(zip, "page1.png", 1)
        }

        val item = DesktopMediaService.inspect(archive)

        assertEquals(3, DesktopMediaService.pageCount(item))
        assertEquals("sample", item.title)
        assertNotNull(DesktopMediaService.loadPage(item, 0).image)
        assertNotNull(DesktopMediaService.loadPage(item, 1).image)
        assertNotNull(DesktopMediaService.loadPage(item, 2).image)
    }

    private fun addImage(zip: ZipOutputStream, name: String, marker: Int) {
        val image = BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB)
        for (x in 0 until image.width) {
            for (y in 0 until image.height) {
                image.setRGB(x, y, (marker shl 16) or (marker shl 8) or marker)
            }
        }
        val bytes = ByteArrayOutputStream()
        ImageIO.write(image, "png", bytes)
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes.toByteArray())
        zip.closeEntry()
    }
}
