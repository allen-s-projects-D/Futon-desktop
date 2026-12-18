package io.github.landwarderer.futon.desktop.novel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DesktopWuxiaworldClientTest {
    @Test
    fun grpcFrameContainsCompressionFlagLengthAndPayload() {
        val frame = DesktopWuxiaworldClientTestAccess.frame(byteArrayOf(1, 2, 3))
        assertEquals(listOf<Byte>(0, 0, 0, 0, 3, 1, 2, 3), frame.toList())
    }

    @Test
    fun decoderRejectsTruncatedGrpcFrames() {
        assertFailsWith<IllegalArgumentException> {
            DesktopWuxiaworldClientTestAccess.parseFrames(byteArrayOf(0, 0, 0, 0, 5, 1, 2))
        }
    }
}
