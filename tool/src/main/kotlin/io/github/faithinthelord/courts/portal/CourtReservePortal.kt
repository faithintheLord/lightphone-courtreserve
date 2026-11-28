package io.github.faithinthelord.courts.portal

import io.github.faithinthelord.courts.club.ClubRef
import io.github.faithinthelord.courts.club.ClubSearchHit
import io.github.faithinthelord.courts.club.MemberClub
import java.time.LocalDate

interface CourtReservePortal {
    /** One CourtReserve login for the whole player network (no club URL). */
    suspend fun signInNetwork(email: String, password: String): PortalResult<SignedInNetwork>

    suspend fun listMyClubs(network: NetworkSession): PortalResult<List<MemberClub>>

    suspend fun searchClubs(query: String): PortalResult<List<ClubSearchHit>>

    /** Resolve booking params (scheduler) for an org and attach cookies for that club. */
    suspend fun selectClub(
        network: NetworkSession,
        orgId: Int,
        displayName: String = "",
        timeZone: String,
    ): PortalResult<Session>

    /** Request / join access when the member is not yet on the club. Best-effort. */
    suspend fun joinClub(network: NetworkSession, orgId: Int): PortalResult<Unit>

    /** Legacy / advanced path: club booking URL + email/password against that org. */
    suspend fun signIn(club: ClubRef, email: String, password: String): PortalResult<Session>

    suspend fun listOpenSlots(session: Session, date: LocalDate): PortalResult<List<OpenSlot>>

    suspend fun book(session: Session, slot: OpenSlot, courtId: Int): PortalResult<Reservation>

    suspend fun cancel(session: Session, reservationId: String): PortalResult<Unit>

    suspend fun listMyReservations(session: Session): PortalResult<List<Reservation>>
}
