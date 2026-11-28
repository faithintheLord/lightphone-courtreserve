package io.github.faithinthelord.courts.portal

import io.github.faithinthelord.courts.club.ClubRef
import java.time.LocalDate

interface CourtReservePortal {
    suspend fun signIn(club: ClubRef, email: String, password: String): PortalResult<Session>

    suspend fun listOpenSlots(session: Session, date: LocalDate): PortalResult<List<OpenSlot>>

    suspend fun book(session: Session, slot: OpenSlot, courtId: Int): PortalResult<Reservation>

    suspend fun cancel(session: Session, reservationId: String): PortalResult<Unit>

    suspend fun listMyReservations(session: Session): PortalResult<List<Reservation>>
}