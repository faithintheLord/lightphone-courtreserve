package io.github.faithinthelord.courts.feed

import io.github.faithinthelord.courts.portal.Reservation

fun Booking.toReservation(): Reservation? {
    if (cancelled) return null
    val timed = time as? BookingTime.Timed ?: return null
    return Reservation(
        id = uid,
        title = title,
        court = court,
        location = location,
        start = timed.start,
        end = timed.end,
        cancellable = true,
    )
}

fun List<Booking>.toReservations(): List<Reservation> = mapNotNull { it.toReservation() }