package io.github.faithinthelord.courts.portal

import kotlin.test.Test
import kotlin.test.assertEquals

class SlotFilterTest {
    @Test
    fun keepsOnlyBookableSlots() {
        val open = ConsolidatedSlotDto(
            Start = "/Date(1000)/",
            End = "/Date(2000)/",
            courtType = "Pickleball",
            courtTypeId = 9,
            availableCourtIds = listOf(1, 2),
            availableCourts = 2,
            isClosed = false,
            isInPast = false,
        )
        val closed = open.copy(isClosed = true)
        val past = open.copy(isInPast = true)
        val empty = open.copy(availableCourts = 0, availableCourtIds = emptyList())
        val slots = filterOpenSlots(listOf(open, closed, past, empty))
        assertEquals(1, slots.size)
        assertEquals(listOf(1, 2), slots[0].availableCourtIds)
        assertEquals("Pickleball", slots[0].courtType)
    }
}
