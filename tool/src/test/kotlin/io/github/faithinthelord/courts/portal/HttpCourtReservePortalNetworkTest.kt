package io.github.faithinthelord.courts.portal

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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HttpCourtReservePortalNetworkTest {
    @Test
    fun networkSignInThenSelectClub() {
        runBlocking {
            val engine = MockEngine { request ->
                when {
                    request.url.encodedPath.endsWith("/Online/Account/Login") ->
                        respond(
                            """{"isValid":true,"redirectUrl":"/players/my-clubs"}""",
                            HttpStatusCode.OK,
                            headersOf(
                                HttpHeaders.ContentType to listOf("application/json"),
                                HttpHeaders.SetCookie to listOf("auth=net; Path=/"),
                            ),
                        )
                    request.url.encodedPath.contains("/players") ->
                        respond(
                            """
                            <html><script>
                            (function(c){c.clubs=[{"id":"8060","name":"23|Kitchens","location":"Lacey, WA","isPrimary":true}];})(window.__PUBLIC_LANDING_CONFIG__=window.__PUBLIC_LANDING_CONFIG__||{});
                            </script></html>
                            """.trimIndent(),
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "text/html"),
                        )
                    request.url.encodedPath.contains("/PortalNavigation/8060") ->
                        respond(
                            """
                            {"isValid":true,"data":{"OrgIdNum":8060,"OrgName":"23|Kitchens","JwtToken":"tok",
                             "RequestData":"rd","Navigation":[
                             {"Key":"reservations_book","Label":"Reserve a Court",
                              "Url":"/Online/Reservations/Bookings/8060?sId=15570","Children":[]}]}}
                            """.trimIndent(),
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    else -> error("unexpected ${request.url}")
                }
            }
            val portal = HttpCourtReservePortal(client = testClient(engine))
            val signed = assertIs<PortalResult.Success<SignedInNetwork>>(
                portal.signInNetwork("me@example.com", "secret"),
            ).value
            assertTrue(signed.network.cookieHeader.contains("auth=net"))
            assertEquals(1, signed.clubs.size)
            assertEquals(8060, signed.clubs[0].orgId)

            val session = assertIs<PortalResult.Success<Session>>(
                portal.selectClub(signed.network, 8060, "23|Kitchens", "America/Los_Angeles"),
            ).value
            assertEquals(15570, session.club.schedulerId)
            assertEquals("tok", session.jwtToken)
        }
    }

    @Test
    fun searchClubsMapsHits() {
        runBlocking {
            val engine = MockEngine {
                respond(
                    """
                    {"Data":{"Clubs":[{"OrganizationId":7687,"Slug":"ppc","Name":"Pickle Pro",
                     "ShortName":"PPC","City":"Madison","State":"WI","Sports":"Pickleball"}]},
                     "IsValid":true}
                    """.trimIndent(),
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
            val portal = HttpCourtReservePortal(client = testClient(engine))
            val hits = assertIs<PortalResult.Success<*>>(portal.searchClubs("pickle")).value
            @Suppress("UNCHECKED_CAST")
            val list = hits as List<io.github.faithinthelord.courts.club.ClubSearchHit>
            assertEquals(1, list.size)
            assertEquals(7687, list[0].orgId)
            assertEquals("Madison, WI", list[0].locationLabel())
        }
    }

    @Test
    fun networkSignInMapsBadPassword() {
        runBlocking {
            val engine = MockEngine {
                respond(
                    """{"isValid":false,"Message":"The username or password is incorrect"}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
            val portal = HttpCourtReservePortal(client = testClient(engine))
            val result = portal.signInNetwork("me@example.com", "wrong")
            assertIs<PortalResult.Failure>(result)
            assertIs<PortalError.Unauthorized>((result as PortalResult.Failure).error)
        }
    }

    private fun testClient(engine: MockEngine) = HttpClient(engine) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true })
        }
        expectSuccess = false
    }
}
