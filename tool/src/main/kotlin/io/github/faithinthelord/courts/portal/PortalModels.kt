package io.github.faithinthelord.courts.portal

import io.github.faithinthelord.courts.club.ClubRef
import io.github.faithinthelord.courts.club.MemberClub
import kotlinx.serialization.Serializable
import java.time.Instant

/** One CourtReserve network login (all clubs). Host is typically app.courtreserve.com. */
@Serializable
data class NetworkSession(
    val email: String,
    val cookieHeader: String,
    val host: String = DEFAULT_PORTAL_HOST,
) {
    val baseUrl: String get() = "https://$host"

    companion object {
        const val DEFAULT_PORTAL_HOST = "app.courtreserve.com"
        const val BACKEND_HOST = "backend.courtreserve.com"
        const val BACKEND_BASE = "https://backend.courtreserve.com"
    }
}

/** Active booking session scoped to one club after selection. */
@Serializable
data class Session(
    val club: ClubRef,
    val email: String,
    val cookieHeader: String,
    val networkHost: String = NetworkSession.DEFAULT_PORTAL_HOST,
    val jwtToken: String? = null,
    val requestData: String? = null,
)

data class Reservation(
    val id: String,
    val title: String,
    val court: String?,
    val location: String?,
    val start: Instant,
    val end: Instant,
    val cancellable: Boolean,
)

data class OpenSlot(
    val start: Instant,
    val end: Instant,
    val courtType: String,
    val courtTypeId: Int,
    val availableCourtIds: List<Int>,
)

sealed interface PortalError {
    data object Network : PortalError
    data object Unauthorized : PortalError
    data class Http(val code: Int) : PortalError
    data class Message(val text: String) : PortalError
}

sealed interface PortalResult<out T> {
    data class Success<T>(val value: T) : PortalResult<T>
    data class Failure(val error: PortalError) : PortalResult<Nothing>
}

fun <T> PortalResult<T>.getOrNull(): T? = when (this) {
    is PortalResult.Success -> value
    is PortalResult.Failure -> null
}

fun PortalError.userMessage(): String = when (this) {
    PortalError.Network -> "Couldn't reach CourtReserve. Check your connection."
    PortalError.Unauthorized -> "Sign-in failed. Check email and password."
    is PortalError.Http -> "CourtReserve returned an error (HTTP $code)."
    is PortalError.Message -> text
}

data class SignedInNetwork(
    val network: NetworkSession,
    val clubs: List<MemberClub>,
)
