package io.github.faithinthelord.courts.feed

import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class IcsParserTest {
    @Test
    fun parsesTimedEventWithoutSeconds() {
        val ics = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:abc2
            SUMMARY:Singles
            DTSTART:20261128T1500
            DTEND:20261128T1600
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val parsed = assertIs<ParsedFeed.Calendar>(parseFeed(ics, ZoneOffset.UTC))
        assertEquals(1, parsed.bookings.size)
        assertEquals("Singles", parsed.bookings[0].title)
    }

    @Test
    fun parsesTimedEvent() {
        val ics = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            UID:abc
            SUMMARY:Doubles
            DESCRIPTION:Court #10
            LOCATION:Vaughan
            DTSTART:20261128T150000Z
            DTEND:20261128T160000Z
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val parsed = assertIs<ParsedFeed.Calendar>(parseFeed(ics, ZoneOffset.UTC))
        assertEquals(1, parsed.bookings.size)
        assertEquals("Doubles", parsed.bookings[0].title)
        assertEquals("Court #10", parsed.bookings[0].court)
    }
}
