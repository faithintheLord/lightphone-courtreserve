package io.github.faithinthelord.courts.portal

import io.github.faithinthelord.courts.club.ClubRef
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HttpCourtReservePortalTest {
    private val club = ClubRef(
        host = "app.courtreserve.com",
        orgId = 13233,
        schedulerId = 16984,
        costTypeId = 141205,
        timeZone = "America/Los_Angeles",
        displayName = "Test Club",
    )

    @Test
    fun signInStoresCookies() {
        runBlocking {
        val engine = MockEngine { request ->
            when {
                request.url.encodedPath.endsWith("/Login/13233") && request.method.value == "GET" ->
                    respond(
                        content = """<input name="__RequestVerificationToken" type="hidden" value="tok" />""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "text/html"),
                    )
                request.url.encodedPath.endsWith("/Login/13233") ->
                    respond(
                        content = "ok",
                        status = HttpStatusCode.OK,
                        headers = headersOf(
                            HttpHeaders.ContentType to listOf("text/html"),
                            HttpHeaders.SetCookie to listOf("auth=abc; Path=/"),
                        ),
                    )
                else -> error("unexpected ${request.url}")
            }
        }
        val portal = HttpCourtReservePortal(client = testClient(engine))
        val result = portal.signIn(club, "me@example.com", "secret")
        val session = assertIs<PortalResult.Success<Session>>(result).value
        assertEquals("me@example.com", session.email)
        assertTrue(session.cookieHeader.contains("auth=abc"))
        }
    }

    @Test
    fun signInMapsBadPassword() {
        runBlocking {
        val engine = MockEngine { request ->
            if (request.method.value == "GET") {
                respond("<html></html>", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html"))
            } else {
                respond(
                    "The username or password is incorrect",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "text/html"),
                )
            }
        }
        val portal = HttpCourtReservePortal(client = testClient(engine))
        val result = portal.signIn(club, "me@example.com", "wrong")
        assertIs<PortalResult.Failure>(result)
        assertIs<PortalError.Unauthorized>((result as PortalResult.Failure).error)
        }
    }

    @Test
    fun listsOpenSlots() {
        runBlocking {
        val engine = MockEngine {
            respond(
                content = """
                    {"Data":[{"Start":"/Date(1000)/","End":"/Date(2000)/","CourtType":"Pickleball",
                    "CourtTypeId":9,"AvailableCourtIds":[11],"AvailableCourts":1,"IsClosed":false,"IsInPast":false}]}
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val portal = HttpCourtReservePortal(client = testClient(engine))
        val session = Session(club, "me@example.com", "auth=abc")
        val result = portal.listOpenSlots(session, LocalDate.of(2026, 11, 28))
        val slots = assertIs<PortalResult.Success<List<OpenSlot>>>(result).value
        assertEquals(1, slots.size)
        assertEquals(listOf(11), slots[0].availableCourtIds)
        }
    }

    @Test
    fun parseVerificationTokenValueBeforeName() {
        val html = """<input type="hidden" value="tok-b" name="__RequestVerificationToken" />"""
        assertEquals("tok-b", HttpCourtReservePortal.parseVerificationToken(html))
    }

    @Test
    fun formatIsoLocalUsesClubZone() {
        val instant = Instant.parse("2026-11-28T20:00:00Z")
        val formatted = HttpCourtReservePortal.formatIsoLocal(instant, ZoneId.of("America/Los_Angeles"))
        assertEquals("2026-11-28T12:00:00", formatted)
    }

    @Test
    fun booksAndCancels() {
        runBlocking {
        val engine = MockEngine { request ->
            when {
                request.url.encodedPath.contains("/Bookings/") ->
                    respond(
                        """<input value="tok" name="__RequestVerificationToken" />""",
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "text/html"),
                    )
                request.url.encodedPath.contains("CreateReservation") ->
                    respond(
                        """{"ReservationId":"99","CourtName":"Court #11","Title":"Pickleball","CanCancel":true}""",
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                request.url.encodedPath.contains("CancelReservation") ->
                    respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                else -> error(request.url.encodedPath)
            }
        }
        val portal = HttpCourtReservePortal(client = testClient(engine))
        val session = Session(club, "me@example.com", "auth=abc")
        val slot = OpenSlot(
            start = Instant.ofEpochMilli(1000),
            end = Instant.ofEpochMilli(2000),
            courtType = "Pickleball",
            courtTypeId = 9,
            availableCourtIds = listOf(11),
        )
        val booked = assertIs<PortalResult.Success<Reservation>>(portal.book(session, slot, 11)).value
        assertEquals("99", booked.id)
        assertIs<PortalResult.Success<Unit>>(portal.cancel(session, "99"))
        }
    }

    private fun testClient(engine: MockEngine) = HttpClient(engine) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true })
        }
        expectSuccess = false
    }
}
