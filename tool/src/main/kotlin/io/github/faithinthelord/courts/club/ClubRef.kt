package io.github.faithinthelord.courts.club

import kotlinx.serialization.Serializable
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

@Serializable
data class ClubRef(
    val host: String,
    val orgId: Int,
    val schedulerId: Int,
    val costTypeId: Int? = null,
    val timeZone: String,
    val displayName: String,
) {
    val baseUrl: String get() = "https://$host"

    fun bookingPagePath(): String = "/Online/Reservations/Bookings/$orgId?sId=$schedulerId"
}

sealed interface ClubUrlResult {
    data class Valid(val club: ClubRef) : ClubUrlResult
    data class Invalid(val message: String) : ClubUrlResult
}

fun parseClubBookingUrl(
    raw: String,
    displayName: String = "",
    timeZone: String = java.time.ZoneId.systemDefault().id,
): ClubUrlResult {
    val text = raw.trim()
    if (text.isEmpty()) return ClubUrlResult.Invalid("Paste your club booking link.")

    val uri = try {
        URI(text)
    } catch (_: URISyntaxException) {
        return ClubUrlResult.Invalid("That doesn't look like a valid link.")
    }

    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    val host = uri.host?.lowercase(Locale.ROOT)
    if (scheme != "https" || host == null) {
        return ClubUrlResult.Invalid("The link must start with https://.")
    }
    if (host != "courtreserve.com" && !host.endsWith(".courtreserve.com")) {
        return ClubUrlResult.Invalid("That isn't a CourtReserve link.")
    }

    val path = uri.path ?: return ClubUrlResult.Invalid("Paste the full CourtReserve booking page link.")
    val orgMatch = ORG_IN_PATH.find(path)
        ?: return ClubUrlResult.Invalid("Could not find your club ID in that link.")
    val orgId = orgMatch.groupValues[1].toIntOrNull()
        ?: return ClubUrlResult.Invalid("Could not find your club ID in that link.")

    val query = uri.rawQuery.orEmpty()
    val schedulerId = queryParam(query, "sId")?.toIntOrNull()
        ?: return ClubUrlResult.Invalid("The link is missing the scheduler ID (sId=…).")
    val costTypeId = queryParam(query, "cId")?.toIntOrNull()
        ?: queryParam(query, "costTypeId")?.toIntOrNull()

    val name = displayName.trim().ifEmpty { host.removeSuffix(".courtreserve.com") }
    return ClubUrlResult.Valid(
        ClubRef(
            host = host,
            orgId = orgId,
            schedulerId = schedulerId,
            costTypeId = costTypeId,
            timeZone = timeZone,
            displayName = name,
        ),
    )
}

private val ORG_IN_PATH = Regex("""/Online/Reservations/Bookings/(\d+)""", RegexOption.IGNORE_CASE)

private fun queryParam(query: String, key: String): String? {
    if (query.isEmpty()) return null
    val prefix = "$key="
    for (part in query.split('&')) {
        if (part.startsWith(prefix, ignoreCase = true)) {
            return part.substring(prefix.length)
        }
    }
    return null
}