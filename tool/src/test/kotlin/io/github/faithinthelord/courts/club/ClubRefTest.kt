package io.github.faithinthelord.courts.club

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class ClubRefTest {
    @Test
    fun parsesBookingUrl() {
        val result = parseClubBookingUrl(
            "https://app.courtreserve.com/Online/Reservations/Bookings/13233?sId=16984",
            displayName = "Pickleball Club",
            timeZone = "America/Los_Angeles",
        )
        val club = assertIs<ClubUrlResult.Valid>(result).club
        assertEquals("app.courtreserve.com", club.host)
        assertEquals(13233, club.orgId)
        assertEquals(16984, club.schedulerId)
        assertEquals("America/Los_Angeles", club.timeZone)
        assertEquals("Pickleball Club", club.displayName)
        assertNull(club.costTypeId)
    }

    @Test
    fun rejectsMissingScheduler() {
        val result = parseClubBookingUrl(
            "https://app.courtreserve.com/Online/Reservations/Bookings/13233",
        )
        assertIs<ClubUrlResult.Invalid>(result)
    }

    @Test
    fun rejectsNonCourtReserveHost() {
        val result = parseClubBookingUrl(
            "https://example.com/Online/Reservations/Bookings/1?sId=2",
        )
        assertIs<ClubUrlResult.Invalid>(result)
    }
}
