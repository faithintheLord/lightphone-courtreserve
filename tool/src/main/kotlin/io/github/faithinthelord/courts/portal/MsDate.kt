package io.github.faithinthelord.courts.portal

import java.time.Instant
import java.time.ZoneOffset

private val MS_DATE = Regex("""/Date\((-?\d+)([+-]\d{4})?\)/""")

fun parseMsDate(raw: String?): Instant? {
    if (raw.isNullOrBlank()) return null
    val match = MS_DATE.find(raw.trim()) ?: return null
    val millis = match.groupValues[1].toLongOrNull() ?: return null
    return Instant.ofEpochMilli(millis)
}

fun formatMsDate(instant: Instant): String = "/Date(${instant.toEpochMilli()})/"

fun Instant.atUtcLocalDate() = atZone(ZoneOffset.UTC).toLocalDate()