package io.github.landwarderer.futon.desktop.download

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopBackgroundServiceStatusTest {
    @Test
    fun parsesSystemdShowPropertiesAndRetainsValuesContainingEquals() {
        val properties = parseSystemdShowProperties(
            """
            ActiveState=active
            NextElapseUSecRealtime=Fri 2026-12-18 12:35:00 CST
            Result=success
            Description=Futon download worker = background task
            """.trimIndent(),
        )

        assertEquals("active", properties["ActiveState"])
        assertEquals("Fri 2026-12-18 12:35:00 CST", properties["NextElapseUSecRealtime"])
        assertEquals("success", properties["Result"])
        assertEquals("Futon download worker = background task", properties["Description"])
    }

    @Test
    fun ignoresMalformedAndEmptySystemdLines() {
        val properties = parseSystemdShowProperties(
            """
            ActiveState=inactive

            malformed
            =missing-key
            Result=
            """.trimIndent(),
        )

        assertEquals(mapOf("ActiveState" to "inactive", "Result" to ""), properties)
        assertNull(properties["malformed"])
    }
}
