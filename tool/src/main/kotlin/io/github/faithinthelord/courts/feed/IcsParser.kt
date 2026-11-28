package io.github.faithinthelord.courts.feed

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

sealed interface ParsedFeed {
    data object NotACalendar : ParsedFeed
    data class Calendar(val bookings: List<Booking>) : ParsedFeed
}

/**
 * Reads the RFC 5545 subset CourtReserve feeds use. Floating times, and times whose TZID this
 * device does not know, are read in [zone].
 */
fun parseFeed(text: String, zone: ZoneId): ParsedFeed {
    val lines = text.removePrefix("\uFEFF")
        .replace(FOLD, "")
        .lines()
        .mapNotNull(::parseContentLine)
    if (lines.none { it.name == "BEGIN" && it.value.equals("VCALENDAR", ignoreCase = true) }) {
        return ParsedFeed.NotACalendar
    }

    val bookings = mutableListOf<Booking>()
    var event: MutableMap<String, ContentLine>? = null
    var nestedDepth = 0
    for (line in lines) {
        val current = event
        when {
            current == null ->
                if (line.name == "BEGIN" && line.value.equals("VEVENT", ignoreCase = true)) {
                    event = mutableMapOf()
                }
            line.name == "BEGIN" -> nestedDepth++
            line.name == "END" && nestedDepth > 0 -> nestedDepth--
            line.name == "END" -> {
                toBooking(current, zone)?.let(bookings::add)
                event = null
            }
            nestedDepth == 0 -> current.putIfAbsent(line.name, line)
        }
    }
    return ParsedFeed.Calendar(bookings)
}

private val FOLD = Regex("\r?\n[ \t]")
private val DATE = DateTimeFormatter.BASIC_ISO_DATE
private val DATE_TIME = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss")
private val DATE_TIME_NO_SECONDS = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmm")

private class ContentLine(val name: String, val params: Map<String, String>, val value: String)

private fun parseContentLine(line: String): ContentLine? {
    var inQuotes = false
    val separators = mutableListOf<Int>()
    var colon = -1
    for ((index, char) in line.withIndex()) {
        when {
            char == '"' -> inQuotes = !inQuotes
            inQuotes -> Unit
            char == ';' -> separators += index
            char == ':' -> {
                colon = index
                break
            }
        }
    }
    if (colon <= 0) return null
    val bounds = listOf(-1) + separators + colon
    val segments = bounds.zipWithNext { from, to -> line.substring(from + 1, to) }
    val params = segments.drop(1).mapNotNull { param ->
        val equals = param.indexOf('=')
        if (equals < 0) {
            null
        } else {
            param.substring(0, equals).trim().uppercase() to
                param.substring(equals + 1).trim().removeSurrounding("\"")
        }
    }.toMap()
    return ContentLine(segments.first().trim().uppercase(), params, line.substring(colon + 1))
}

private fun toBooking(properties: Map<String, ContentLine>, zone: ZoneId): Booking? {
    val uid = properties["UID"]?.text() ?: return null
    val start = properties["DTSTART"]?.let { parseDate(it, zone) } ?: return null
    val endLine = properties["DTEND"]
    val end = endLine?.let { parseDate(it, zone) ?: return null }
    val time = when (start) {
        is DateValue.Day -> {
            val lastDate = (end as? DateValue.Day)?.date?.minusDays(1) ?: start.date
            BookingTime.AllDay(start.date, maxOf(start.date, lastDate))
        }
        is DateValue.Moment -> {
            val endInstant = (end as? DateValue.Moment)?.instant ?: start.instant
            BookingTime.Timed(start.instant, maxOf(start.instant, endInstant))
        }
    }
    return Booking(
        uid = uid,
        title = properties["SUMMARY"]?.text() ?: "Booking",
        court = properties["DESCRIPTION"]?.text(),
        location = properties["LOCATION"]?.text(),
        time = time,
        cancelled = properties["STATUS"]?.value?.trim().equals("CANCELLED", ignoreCase = true),
    )
}

private fun ContentLine.text(): String? = unescape(value).trim().takeIf { it.isNotEmpty() }

private fun unescape(raw: String): String = buildString {
    var index = 0
    while (index < raw.length) {
        val char = raw[index]
        val next = raw.getOrNull(index + 1)
        if (char == '\\' && next != null) {
            append(if (next == 'n' || next == 'N') '\n' else next)
            index += 2
        } else {
            append(char)
            index++
        }
    }
}

private sealed interface DateValue {
    data class Day(val date: LocalDate) : DateValue
    data class Moment(val instant: Instant) : DateValue
}

private fun parseDate(line: ContentLine, zone: ZoneId): DateValue? {
    val value = line.value.trim()
    return try {
        when {
            line.params["VALUE"].equals("DATE", ignoreCase = true) || value.length == 8 ->
                DateValue.Day(LocalDate.parse(value, DATE))
            value.endsWith("Z") ->
                DateValue.Moment(parseDateTime(value.dropLast(1)).toInstant(ZoneOffset.UTC))
            else ->
                DateValue.Moment(parseDateTime(value).atZone(zoneFor(line, zone)).toInstant())
        }
    } catch (_: DateTimeParseException) {
        null
    }
}

private fun parseDateTime(value: String): LocalDateTime =
    runCatching { LocalDateTime.parse(value, DATE_TIME) }
        .getOrElse { LocalDateTime.parse(value, DATE_TIME_NO_SECONDS) }

private fun zoneFor(line: ContentLine, fallback: ZoneId): ZoneId {
    val tzid = line.params["TZID"] ?: return fallback
    return try {
        ZoneId.of(tzid)
    } catch (_: DateTimeException) {
        fallback
    }
}
