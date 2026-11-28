package io.github.faithinthelord.courts.portal

import io.github.faithinthelord.courts.club.ClubRef
import kotlinx.serialization.Serializable
import java.time.Instant

@Serializable
data class Session(
    val club: ClubRef,
    val email: String,
    val cookieHeader: String,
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