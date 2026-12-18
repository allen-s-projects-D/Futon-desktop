package io.github.landwarderer.futon.desktop.novel

import java.io.IOException
import okhttp3.OkHttpClient
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DesktopWuxiaworldClientTest {
    private val client = DesktopWuxiaworldClient(
        OkHttpClient(),
        DesktopNovelCatalog.sources.first { it.id == "wuxiaworld" },
    )

    @Test
    fun grpcWebFrameContainsFlagLengthAndPayload() {
        val payload = byteArrayOf(1, 2, 3)
        assertContentEquals(byteArrayOf(0, 0, 0, 0, 3, 1, 2, 3), client.encodeGrpcWebFrameForTest(payload))
    }

    @Test
    fun grpcWebDecoderReturnsDataFramesAndIgnoresTrailers() {
        val data = client.encodeGrpcWebFrameForTest(byteArrayOf(5, 6, 7))
        val trailerPayload = "grpc-status: 0".toByteArray()
        val trailer = byteArrayOf(0x80.toByte(), 0, 0, 0, trailerPayload.size.toByte()) + trailerPayload
        assertEquals(
            listOf(listOf<Byte>(5, 6, 7)),
            client.decodeGrpcWebFramesForTest(data + trailer).map { it.toList() },
        )
    }

    @Test
    fun grpcWebDecoderRejectsTruncatedFramesAndInvalidLengths() {
        assertFailsWith<IOException> {
            client.decodeGrpcWebFramesForTest(byteArrayOf(0, 0, 0, 0, 5, 1, 2))
        }
        assertFailsWith<IOException> {
            client.decodeGrpcWebFramesForTest(byteArrayOf(0, 0, 0, 0, 0x7f, 0xff.toByte(), 0xff.toByte(), 0xff.toByte()))
        }
    }
}
