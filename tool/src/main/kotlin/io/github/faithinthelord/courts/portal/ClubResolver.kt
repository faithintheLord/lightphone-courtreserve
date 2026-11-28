package io.github.faithinthelord.courts.portal

import io.github.faithinthelord.courts.club.ClubRef
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.util.Locale

/**
 * Builds a [ClubRef] from PortalNavigation JSON.
 * Prefers court-booking `Bookings/{orgId}?sId=` links over instructor-only schedulers.
 */
object ClubResolver {
    private val json = Json { ignoreUnknownKeys = true }
    private val BOOKINGS_SID = Regex(
        """/Online/Reservations/Bookings/(\d+)\?[^"'\\\s]*sId=(\d+)""",
        RegexOption.IGNORE_CASE,
    )

    fun resolveFromNavigation(
        navigationJson: String,
        host: String,
        timeZone: String,
        fallbackDisplayName: String = "",
    ): ClubResolveResult {
        val root = runCatching { json.parseToJsonElement(navigationJson).jsonObject }
            .getOrElse { return ClubResolveResult.MissingScheduler("Couldn't read club details.") }
        val data = root["data"]?.jsonObject
            ?: root["Data"]?.jsonObject
            ?: return ClubResolveResult.MissingScheduler("Couldn't read club details.")
        if (root.boolean("isValid") == false || root.boolean("IsValid") == false) {
            return ClubResolveResult.MissingScheduler("Couldn't read club details.")
        }

        val orgId = data.int("OrgIdNum")
            ?: data.int("orgIdNum")
            ?: return ClubResolveResult.MissingScheduler("Club ID missing from CourtReserve.")
        val orgName = data.string("OrgName") ?: data.string("orgName") ?: fallbackDisplayName.ifBlank { "Club $orgId" }
        val costTypeId = data["Member"]?.jsonObject?.int("CostTypeId")
            ?: data["Member"]?.jsonObject?.int("costTypeId")
            ?: data.int("CostTypeId")

        val navItems = mutableListOf<NavLink>()
        collectNav(data["Navigation"], navItems)
        collectNav(data["MobileFooterNavigation"], navItems)
        collectNav(data["MobilePlusNavigation"], navItems)
        data["MobilePlusReservationsFallback"]?.let { collectNav(it, navItems) }

        val bookingLinks = navItems.mapNotNull { link ->
            val match = BOOKINGS_SID.find(link.url) ?: return@mapNotNull null
            val sid = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
            BookingCandidate(schedulerId = sid, key = link.key, label = link.label)
        }
        if (bookingLinks.isEmpty()) {
            return ClubResolveResult.MissingScheduler(
                "No court scheduler found for $orgName. Paste the club booking link (advanced).",
            )
        }

        val preferred = bookingLinks.firstOrNull { it.looksLikeCourtBooking() } ?: bookingLinks.first()
        return ClubResolveResult.Resolved(
            ClubRef(
                host = host.lowercase(Locale.ROOT),
                orgId = orgId,
                schedulerId = preferred.schedulerId,
                costTypeId = costTypeId,
                timeZone = timeZone,
                displayName = orgName,
            ),
            jwtToken = data.string("JwtToken") ?: data.string("jwtToken"),
            requestData = data.string("RequestData") ?: data.string("requestData"),
            backendUrl = data.string("BackendUrl") ?: data.string("backendUrl"),
        )
    }

    fun parseLandingClubs(html: String): List<io.github.faithinthelord.courts.club.MemberClub> {
        val config = extractPublicLandingConfig(html) ?: return emptyList()
        val clubsEl = config["clubs"] ?: return emptyList()
        val array = clubsEl.jsonArray
        return array.mapNotNull { el ->
            val obj = el.jsonObject
            val id = obj.int("id") ?: obj.int("Id") ?: return@mapNotNull null
            val name = obj.string("name") ?: obj.string("Name") ?: return@mapNotNull null
            io.github.faithinthelord.courts.club.MemberClub(
                orgId = id,
                name = name,
                location = obj.string("location") ?: obj.string("Location"),
                isPrimary = obj.boolean("isPrimary") == true || obj.boolean("IsPrimary") == true,
            )
        }
    }

    fun extractPublicLandingConfig(html: String): JsonObject? {
        val marker = "__PUBLIC_LANDING_CONFIG__"
        val idx = html.indexOf(marker)
        if (idx < 0) return null
        // Prefer the assignment that includes clubs: ...})(window.__PUBLIC_LANDING_CONFIG__=...||{});
        val assign = Regex("""__PUBLIC_LANDING_CONFIG__\s*=\s*window\.__PUBLIC_LANDING_CONFIG__\s*\|\|\s*\{""")
            .find(html)
        val start = if (assign != null) {
            html.indexOf('{', assign.range.first)
        } else {
            val eq = html.indexOf('=', idx)
            html.indexOf('{', eq)
        }
        if (start < 0) return null
        val slice = html.substring(start)
        val end = findMatchingBrace(slice) ?: return null
        val raw = slice.substring(0, end + 1)
        // The IIFE passes a config object with unquoted-ish JS; clubs is usually `clubs:[]` or populated.
        // Reconstruct by evaluating the function body pattern: (function(c){c.apiBaseUrl=...;c.clubs=...;})(...)
        val iife = Regex(
            """\(function\(c\)\{(.*?)\}\)\(window\.__PUBLIC_LANDING_CONFIG__\s*=\s*window\.__PUBLIC_LANDING_CONFIG__\s*\|\|\s*\{\}\)""",
            setOf(RegexOption.DOT_MATCHES_ALL),
        ).find(html)
        if (iife != null) {
            return parseIifeAssignments(iife.groupValues[1])
        }
        return runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
    }

    private fun parseIifeAssignments(body: String): JsonObject? {
        val clubsMatch = Regex("""c\.clubs\s*=\s*(\[[\s\S]*?\]);""").find(body) ?: return null
        val clubsJson = clubsMatch.groupValues[1]
        val clubs = runCatching { json.parseToJsonElement(clubsJson) }.getOrNull() ?: return null
        return JsonObject(mapOf("clubs" to clubs))
    }

    private fun findMatchingBrace(s: String): Int? {
        var depth = 0
        var inString: Char? = null
        var escape = false
        for (i in s.indices) {
            val c = s[i]
            if (inString != null) {
                when {
                    escape -> escape = false
                    c == '\\' -> escape = true
                    c == inString -> inString = null
                }
                continue
            }
            when (c) {
                '"', '\'' -> inString = c
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }

    private fun collectNav(element: JsonElement?, out: MutableList<NavLink>) {
        when (element) {
            null -> Unit
            is JsonObject -> {
                val url = element.string("Url") ?: element.string("url")
                if (url != null) {
                    out += NavLink(
                        key = element.string("Key") ?: element.string("key").orEmpty(),
                        label = element.string("Label") ?: element.string("label").orEmpty(),
                        url = url,
                    )
                }
                collectNav(element["Children"] ?: element["children"], out)
            }
            else -> runCatching {
                element.jsonArray.forEach { collectNav(it, out) }
            }
        }
    }

    private data class NavLink(val key: String, val label: String, val url: String)
    private data class BookingCandidate(val schedulerId: Int, val key: String, val label: String) {
        fun looksLikeCourtBooking(): Boolean {
            val k = key.lowercase(Locale.ROOT)
            val l = label.lowercase(Locale.ROOT)
            if (k.startsWith("instructor_") || l.contains("lesson") || l.contains("private")) return false
            return k.contains("reservation") || k.contains("book") || l.contains("court") || l.contains("reserve")
        }
    }
}

sealed interface ClubResolveResult {
    data class Resolved(
        val club: ClubRef,
        val jwtToken: String? = null,
        val requestData: String? = null,
        val backendUrl: String? = null,
    ) : ClubResolveResult

    data class MissingScheduler(val message: String) : ClubResolveResult
}

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.int(key: String): Int? {
    val p = this[key] as? JsonPrimitive ?: return null
    return p.contentOrNull?.toIntOrNull() ?: p.content.toIntOrNull()
}

private fun JsonObject.boolean(key: String): Boolean? {
    val p = this[key] as? JsonPrimitive ?: return null
    return when {
        p.contentOrNull == "true" || p.content == "true" -> true
        p.contentOrNull == "false" || p.content == "false" -> false
        else -> null
    }
}
