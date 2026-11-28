package io.github.faithinthelord.courts.portal

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MsDateTest {
    @Test
    fun parsesMicrosoftDate() {
        assertEquals(Instant.ofEpochMilli(1793808000000), parseMsDate("/Date(1793808000000)/"))
    }

    @Test
    fun formatsMicrosoftDate() {
        assertEquals("/Date(1000)/", formatMsDate(Instant.ofEpochMilli(1000)))
    }

    @Test
    fun rejectsGarbage() {
        assertNull(parseMsDate("2026-01-01"))
        assertNull(parseMsDate(null))
    }
}
