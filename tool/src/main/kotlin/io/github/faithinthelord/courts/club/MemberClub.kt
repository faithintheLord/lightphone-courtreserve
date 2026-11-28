package io.github.faithinthelord.courts.club

import kotlinx.serialization.Serializable

/** A club on the member's CourtReserve network account (My Clubs). */
@Serializable
data class MemberClub(
    val orgId: Int,
    val name: String,
    val location: String? = null,
    val isPrimary: Boolean = false,
)

/** Public player-network search hit (courtreserve.com/players). */
@Serializable
data class ClubSearchHit(
    val orgId: Int,
    val name: String,
    val shortName: String? = null,
    val city: String? = null,
    val state: String? = null,
    val sports: String? = null,
    val slug: String? = null,
) {
    fun locationLabel(): String? {
        val parts = listOfNotNull(city?.takeIf { it.isNotBlank() }, state?.takeIf { it.isNotBlank() })
        return parts.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }
}
