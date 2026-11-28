package io.github.faithinthelord.courts.feed

import java.time.Instant
import java.time.LocalDate

data class Booking(
    val uid: String,
    val title: String,
    val court: String?,
    val location: String?,
    val time: BookingTime,
    val cancelled: Boolean,
)

sealed interface BookingTime {
    data class Timed(val start: Instant, val end: Instant) : BookingTime

    /** Both dates are inclusive. */
    data class AllDay(val firstDate: LocalDate, val lastDate: LocalDate) : BookingTime
}
