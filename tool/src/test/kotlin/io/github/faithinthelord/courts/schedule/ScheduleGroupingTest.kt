package io.github.faithinthelord.courts.schedule

import io.github.faithinthelord.courts.portal.Reservation
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

class ScheduleGroupingTest {
    private val zone = ZoneId.of("America/New_York")

    @Test
    fun labelsTodayAndTomorrow() {
        val today = LocalDate.of(2026, 11, 27)
        val startToday = today.atTime(9, 0).atZone(zone).toInstant()
        val startTomorrow = today.plusDays(1).atTime(10, 0).atZone(zone).toInstant()
        val groups = groupReservationsByDay(
            listOf(
                reservation("1", startTomorrow, startTomorrow.plusSeconds(3600)),
                reservation("2", startToday, startToday.plusSeconds(3600)),
            ),
            zone,
            today,
        )
        assertEquals(listOf("TODAY", "TOMORROW"), groups.map { it.label })
        assertEquals("2", groups[0].reservations[0].id)
    }

    private fun reservation(id: String, start: Instant, end: Instant) = Reservation(
        id = id,
        title = "Doubles",
        court = "Court #1",
        location = "Club",
        start = start,
        end = end,
        cancellable = true,
    )
}
