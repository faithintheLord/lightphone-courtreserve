package io.github.faithinthelord.courts.schedule

import io.github.faithinthelord.courts.portal.Reservation
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

data class DayGroup(
    val label: String,
    val reservations: List<Reservation>,
)

fun groupReservationsByDay(
    reservations: List<Reservation>,
    zone: ZoneId,
    today: LocalDate = LocalDate.now(zone),
): List<DayGroup> {
    val sorted = reservations.sortedBy { it.start }
    val byDay = linkedMapOf<LocalDate, MutableList<Reservation>>()
    for (reservation in sorted) {
        val day = reservation.start.atZone(zone).toLocalDate()
        byDay.getOrPut(day) { mutableListOf() }.add(reservation)
    }
    return byDay.map { (date, items) ->
        DayGroup(label = dayLabel(date, today), reservations = items)
    }
}

fun dayLabel(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "TODAY"
    today.plusDays(1) -> "TOMORROW"
    else -> DATE_LABEL.format(date)
}

private val DATE_LABEL = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

fun formatTimeRange(start: Instant, end: Instant, zone: ZoneId): String {
    val formatter = DateTimeFormatter.ofPattern("h:mm a").withZone(zone)
    return "${formatter.format(start)} - ${formatter.format(end)}"
}