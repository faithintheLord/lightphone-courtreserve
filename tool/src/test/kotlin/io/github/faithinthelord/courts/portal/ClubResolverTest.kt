package io.github.faithinthelord.courts.portal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ClubResolverTest {
    @Test
    fun prefersCourtBookingOverInstructor() {
        val json = """
            {
              "isValid": true,
              "data": {
                "OrgIdNum": 8060,
                "OrgName": "23|Kitchens",
                "Member": { "CostTypeId": 99 },
                "Navigation": [
                  {
                    "Key": "instructor_34047",
                    "Label": "Book a Private Lesson",
                    "Url": "/Online/Reservations/Bookings/8060?sId=34047",
                    "Children": []
                  },
                  {
                    "Key": "reservations_book",
                    "Label": "Reserve a Court",
                    "Url": "/Online/Reservations/Bookings/8060?sId=15570",
                    "Children": []
                  }
                ]
              }
            }
        """.trimIndent()
        val result = ClubResolver.resolveFromNavigation(
            navigationJson = json,
            host = "app.courtreserve.com",
            timeZone = "America/Los_Angeles",
        )
        val resolved = assertIs<ClubResolveResult.Resolved>(result)
        assertEquals(8060, resolved.club.orgId)
        assertEquals(15570, resolved.club.schedulerId)
        assertEquals(99, resolved.club.costTypeId)
        assertEquals("23|Kitchens", resolved.club.displayName)
    }

    @Test
    fun missingSchedulerSurfacesMessage() {
        val json = """
            {"isValid":true,"data":{"OrgIdNum":13606,"OrgName":"Indy",
             "Navigation":[{"Key":"reservations_book","Label":"Reserve a Court",
             "Url":"/Online/Reservations/Index/13606","Children":[]}]}}
        """.trimIndent()
        val result = ClubResolver.resolveFromNavigation(json, "app.courtreserve.com", "America/Chicago")
        val missing = assertIs<ClubResolveResult.MissingScheduler>(result)
        assertTrue(missing.message.contains("scheduler", ignoreCase = true))
    }

    @Test
    fun parsesLandingClubsFromIife() {
        val html = """
            <html><script>
            (function(c){c.apiBaseUrl='https://backend.courtreserve.com/';c.clubs=[{"id":"13233","name":"Sunnyvale","location":"CA","isPrimary":true}];})(window.__PUBLIC_LANDING_CONFIG__=window.__PUBLIC_LANDING_CONFIG__||{});
            </script></html>
        """.trimIndent()
        val clubs = ClubResolver.parseLandingClubs(html)
        assertEquals(1, clubs.size)
        assertEquals(13233, clubs[0].orgId)
        assertEquals("Sunnyvale", clubs[0].name)
        assertTrue(clubs[0].isPrimary)
    }
}
