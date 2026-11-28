package io.github.faithinthelord.courts.portal

import io.github.faithinthelord.courts.club.ClubRef
import io.github.faithinthelord.courts.club.ClubSearchHit
import io.github.faithinthelord.courts.club.MemberClub
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class HttpCourtReservePortal(
    private val client: HttpClient = defaultClient(),
) : CourtReservePortal {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun signInNetwork(email: String, password: String): PortalResult<SignedInNetwork> {
        val host = NetworkSession.DEFAULT_PORTAL_HOST
        if (!isAllowedHost(host)) {
            return PortalResult.Failure(PortalError.Message("That host isn't CourtReserve."))
        }
        return runCatching {
            val response = client.post("https://$host/Online/Account/Login") {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Accept, "application/json")
                setBody(
                    NetworkLoginBody(
                        UserNameOrEmail = email.trim(),
                        Password = password,
                        SpGuideId = "",
                        IsApiCall = true,
                        GenerateSsoToken = false,
                    ),
                )
            }
            val body = response.bodyAsText()
            val cookies = mergeCookies(response, emptyMap())
            if (!response.status.isSuccess()) {
                return@runCatching PortalResult.Failure(PortalError.Http(response.status.value))
            }
            val parsed = runCatching { json.decodeFromString<NetworkLoginResponse>(body) }.getOrNull()
            val valid = parsed?.isValid == true || parsed?.IsValid == true
            if (!valid) {
                return@runCatching PortalResult.Failure(PortalError.Unauthorized)
            }
            val network = NetworkSession(
                email = email.trim(),
                cookieHeader = cookieHeader(cookies),
                host = host,
            )
            val clubs = when (val listed = listMyClubs(network)) {
                is PortalResult.Success -> listed.value
                is PortalResult.Failure -> emptyList()
            }
            PortalResult.Success(SignedInNetwork(network = network, clubs = clubs))
        }.getOrElse {
            PortalResult.Failure(PortalError.Network)
        }
    }

    override suspend fun listMyClubs(network: NetworkSession): PortalResult<List<MemberClub>> {
        if (!isAllowedHost(network.host)) {
            return PortalResult.Failure(PortalError.Message("Invalid host."))
        }
        return runCatching {
            val pages = listOf(
                "${network.baseUrl}/players/my-clubs",
                "${network.baseUrl}/players",
                "https://courtreserve.com/players/my-clubs",
            )
            for (url in pages) {
                val response = client.get(url) {
                    header(HttpHeaders.Cookie, network.cookieHeader)
                    header(HttpHeaders.Accept, "text/html")
                }
                if (!response.status.isSuccess()) continue
                val clubs = ClubResolver.parseLandingClubs(response.bodyAsText())
                if (clubs.isNotEmpty()) {
                    return@runCatching PortalResult.Success(clubs.sortedByDescending { it.isPrimary })
                }
            }
            PortalResult.Success(emptyList())
        }.getOrElse {
            PortalResult.Failure(PortalError.Network)
        }
    }

    override suspend fun searchClubs(query: String): PortalResult<List<ClubSearchHit>> {
        val q = query.trim()
        if (q.length < 2) {
            return PortalResult.Failure(PortalError.Message("Type at least 2 letters to search."))
        }
        return runCatching {
            val response = client.get("${NetworkSession.BACKEND_BASE}/api/player-network/search") {
                header(HttpHeaders.Accept, "application/json")
                parameter("q", q)
            }
            if (!response.status.isSuccess()) {
                return@runCatching PortalResult.Failure(PortalError.Http(response.status.value))
            }
            val parsed = json.decodeFromString<PlayerSearchResponse>(response.bodyAsText())
            val hits = (parsed.Data?.Clubs ?: emptyList()).map {
                ClubSearchHit(
                    orgId = it.OrganizationId,
                    name = it.Name.trim(),
                    shortName = it.ShortName,
                    city = it.City,
                    state = it.State,
                    sports = it.Sports,
                    slug = it.Slug,
                )
            }
            PortalResult.Success(hits)
        }.getOrElse {
            PortalResult.Failure(PortalError.Network)
        }
    }

    override suspend fun selectClub(
        network: NetworkSession,
        orgId: Int,
        displayName: String,
        timeZone: String,
    ): PortalResult<Session> {
        if (!isAllowedHost(network.host)) {
            return PortalResult.Failure(PortalError.Message("Invalid host."))
        }
        if (runCatching { ZoneId.of(timeZone) }.isFailure) {
            return PortalResult.Failure(PortalError.Message("Enter a valid time zone (e.g. America/Chicago)."))
        }
        return runCatching {
            val response = client.get("${network.baseUrl}/Online/Portal/PortalNavigation/$orgId") {
                header(HttpHeaders.Cookie, network.cookieHeader)
                header(HttpHeaders.Accept, "application/json")
                header("X-Requested-By", "ReactApp")
            }
            if (!response.status.isSuccess()) {
                return@runCatching PortalResult.Failure(PortalError.Http(response.status.value))
            }
            val cookies = mergeCookies(response, parseCookieHeader(network.cookieHeader))
            when (
                val resolved = ClubResolver.resolveFromNavigation(
                    navigationJson = response.bodyAsText(),
                    host = network.host,
                    timeZone = timeZone,
                    fallbackDisplayName = displayName,
                )
            ) {
                is ClubResolveResult.MissingScheduler ->
                    PortalResult.Failure(PortalError.Message(resolved.message))
                is ClubResolveResult.Resolved -> PortalResult.Success(
                    Session(
                        club = resolved.club,
                        email = network.email,
                        cookieHeader = cookieHeader(cookies),
                        networkHost = network.host,
                        jwtToken = resolved.jwtToken,
                        requestData = resolved.requestData,
                    ),
                )
            }
        }.getOrElse {
            PortalResult.Failure(PortalError.Network)
        }
    }

    override suspend fun joinClub(network: NetworkSession, orgId: Int): PortalResult<Unit> {
        if (!isAllowedHost(network.host)) {
            return PortalResult.Failure(PortalError.Message("Invalid host."))
        }
        return runCatching {
            val paths = listOf(
                "/Online/MyProfile/JoinClub/$orgId",
                "/Online/Portal/CreateAccountAndRequestAccessToOrg/$orgId",
            )
            var lastStatus = 0
            for (path in paths) {
                val response = client.get("${network.baseUrl}$path") {
                    header(HttpHeaders.Cookie, network.cookieHeader)
                    header(HttpHeaders.Accept, "text/html,application/json")
                }
                lastStatus = response.status.value
                if (response.status.isSuccess() || response.status == HttpStatusCode.Found) {
                    return@runCatching PortalResult.Success(Unit)
                }
            }
            PortalResult.Failure(
                PortalError.Message(
                    "Couldn't join that club automatically (HTTP $lastStatus). " +
                        "Finish join on courtreserve.com/players, then refresh My Clubs.",
                ),
            )
        }.getOrElse {
            PortalResult.Failure(PortalError.Network)
        }
    }

    override suspend fun signIn(club: ClubRef, email: String, password: String): PortalResult<Session> {
        if (!isAllowedHost(club.host)) {
            return PortalResult.Failure(PortalError.Message("That host isn't CourtReserve."))
        }
        return runCatching {
            val loginPath = "/Online/Account/Login/${club.orgId}"
            val loginPage = client.get(club.baseUrl + loginPath)
            if (!loginPage.status.isSuccess()) {
                return@runCatching PortalResult.Failure(PortalError.Http(loginPage.status.value))
            }
            val pageBody = loginPage.bodyAsText()
            val token = parseVerificationToken(pageBody)
            var cookies = mergeCookies(loginPage, emptyMap())

            val response = client.submitForm(
                url = club.baseUrl + loginPath,
                formParameters = parameters {
                    token?.let { append("__RequestVerificationToken", it) }
                    append("Email", email.trim())
                    append("Password", password)
                    append("RememberMe", "false")
                },
            ) {
                header(HttpHeaders.Cookie, cookieHeader(cookies))
            }
            cookies = mergeCookies(response, cookies)
            val body = response.bodyAsText()

            if (response.status == HttpStatusCode.Unauthorized || looksLikeLoginFailure(body)) {
                return@runCatching PortalResult.Failure(PortalError.Unauthorized)
            }
            if (!response.status.isSuccess()) {
                return@runCatching PortalResult.Failure(PortalError.Http(response.status.value))
            }
            PortalResult.Success(
                Session(
                    club = club,
                    email = email.trim(),
                    cookieHeader = cookieHeader(cookies),
                    networkHost = club.host,
                ),
            )
        }.getOrElse {
            PortalResult.Failure(PortalError.Network)
        }
    }

    override suspend fun listOpenSlots(session: Session, date: LocalDate): PortalResult<List<OpenSlot>> =
        authorized(session) {
            client.get("${session.club.baseUrl}/Online/Reservations/ReadConsolidated/${session.club.orgId}") {
                header(HttpHeaders.Cookie, session.cookieHeader)
                parameter("jsonData", buildConsolidatedJson(session.club, date))
            }
        }.mapBody { body ->
            filterOpenSlots(json.decodeFromString<ConsolidatedResponse>(body).data)
        }

    override suspend fun book(session: Session, slot: OpenSlot, courtId: Int): PortalResult<Reservation> =
        authorized(session) {
            val zone = ZoneId.of(session.club.timeZone)
            val token = fetchVerificationToken(session)
            client.get("${session.club.baseUrl}/Online/ReservationsApi/CreateReservation/${session.club.orgId}") {
                header(HttpHeaders.Cookie, session.cookieHeader)
                parameter("isApiCall", true)
                token?.let { parameter("__RequestVerificationToken", it) }
                parameter("start", formatIsoLocal(slot.start, zone))
                parameter("end", formatIsoLocal(slot.end, zone))
                parameter("courtType", slot.courtTypeId)
                parameter("courtId", courtId)
                parameter("customSchedulerId", session.club.schedulerId)
                parameter("isConsolidated", true)
            }
        }.mapBody { body ->
            json.decodeFromString<CreateReservationResponse>(body)
                .toReservation(slot, courtId)
                ?: error("booking response missing id")
        }

    override suspend fun cancel(session: Session, reservationId: String): PortalResult<Unit> =
        authorized(session) {
            val token = fetchVerificationToken(session)
            client.get("${session.club.baseUrl}/Online/ReservationsApi/CancelReservation/${session.club.orgId}") {
                header(HttpHeaders.Cookie, session.cookieHeader)
                parameter("isApiCall", true)
                token?.let { parameter("__RequestVerificationToken", it) }
                parameter("reservationId", reservationId)
            }
        }.mapBody { }

    override suspend fun listMyReservations(session: Session): PortalResult<List<Reservation>> =
        authorized(session) {
            client.get("${session.club.baseUrl}/Online/ReservationsApi/GetMyReservations/${session.club.orgId}") {
                header(HttpHeaders.Cookie, session.cookieHeader)
                parameter("isApiCall", true)
            }
        }.mapBody { body ->
            json.decodeFromString<MyReservationsResponse>(body).data.mapNotNull { it.toReservation() }
        }

    fun close() {
        client.close()
    }

    private suspend fun authorized(
        session: Session,
        request: suspend () -> HttpResponse,
    ): PortalResult<String> {
        if (!isAllowedHost(session.club.host)) {
            return PortalResult.Failure(PortalError.Message("Invalid host."))
        }
        return runCatching {
            classifyResponse(request())
        }.getOrElse {
            PortalResult.Failure(PortalError.Network)
        }
    }

    companion object {
        fun isAllowedHost(host: String): Boolean {
            val normalized = host.lowercase(Locale.ROOT)
            return normalized == "courtreserve.com" || normalized.endsWith(".courtreserve.com")
        }

        fun defaultClient(): HttpClient = HttpClient(OkHttp) {
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true })
            }
            expectSuccess = false
            engine {
                config {
                    followRedirects(false)
                    followSslRedirects(false)
                }
            }
        }

        fun buildConsolidatedJson(club: ClubRef, date: LocalDate): String {
            val payload = ConsolidatedRequest(
                orgId = club.orgId,
                timeZone = club.timeZone,
                costTypeId = club.costTypeId,
                customSchedulerId = club.schedulerId,
                reservationMinInterval = 30,
                kendoDate = KendoDate(date.year, date.monthValue, date.dayOfMonth),
                shortDto = true,
            )
            return Json { ignoreUnknownKeys = true }.encodeToString(payload)
        }

        private val TOKEN_NAME_FIRST = Regex(
            """name=["']__RequestVerificationToken["'][^>]*value=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE,
        )
        private val TOKEN_VALUE_FIRST = Regex(
            """value=["']([^"']+)["'][^>]*name=["']__RequestVerificationToken["']""",
            RegexOption.IGNORE_CASE,
        )

        fun parseVerificationToken(html: String): String? =
            TOKEN_NAME_FIRST.find(html)?.groupValues?.get(1)
                ?: TOKEN_VALUE_FIRST.find(html)?.groupValues?.get(1)

        fun parseSetCookieHeader(header: String): Map<String, String> {
            val parts = header.substringBefore(';').trim()
            val eq = parts.indexOf('=')
            if (eq <= 0) return emptyMap()
            return mapOf(parts.substring(0, eq) to parts.substring(eq + 1))
        }

        fun mergeCookies(response: HttpResponse, existing: Map<String, String>): Map<String, String> {
            val merged = existing.toMutableMap()
            response.headers.getAll(HttpHeaders.SetCookie)?.forEach { line ->
                merged.putAll(parseSetCookieHeader(line))
            }
            return merged
        }

        fun cookieHeader(cookies: Map<String, String>): String =
            cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }

        fun parseCookieHeader(header: String): Map<String, String> {
            if (header.isBlank()) return emptyMap()
            return header.split(';')
                .map { it.trim() }
                .filter { it.contains('=') }
                .associate {
                    val eq = it.indexOf('=')
                    it.substring(0, eq) to it.substring(eq + 1)
                }
        }

        fun looksLikeLoginFailure(body: String): Boolean =
            body.contains("username or password is incorrect", ignoreCase = true) ||
                body.contains("invalid login", ignoreCase = true)

        suspend fun classifyResponse(response: HttpResponse): PortalResult<String> = when {
            response.status == HttpStatusCode.Unauthorized -> PortalResult.Failure(PortalError.Unauthorized)
            !response.status.isSuccess() -> PortalResult.Failure(PortalError.Http(response.status.value))
            else -> PortalResult.Success(response.bodyAsText())
        }

        fun formatIsoLocal(instant: Instant, zone: ZoneId): String =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss").withZone(zone).format(instant)
    }

    private suspend fun fetchVerificationToken(session: Session): String? {
        val response = client.get(
            "${session.club.baseUrl}/Online/Reservations/Bookings/${session.club.orgId}",
        ) {
            header(HttpHeaders.Cookie, session.cookieHeader)
            parameter("sId", session.club.schedulerId)
        }
        if (!response.status.isSuccess()) return null
        return parseVerificationToken(response.bodyAsText())
    }
}

private suspend inline fun <T> PortalResult<String>.mapBody(crossinline transform: (String) -> T): PortalResult<T> =
    when (this) {
        is PortalResult.Success -> runCatching { transform(value) }
            .fold(
                onSuccess = { PortalResult.Success(it) },
                onFailure = { PortalResult.Failure(PortalError.Message("Couldn't read CourtReserve's reply.")) },
            )
        is PortalResult.Failure -> this
    }

@Serializable
private data class NetworkLoginBody(
    val UserNameOrEmail: String,
    val Password: String,
    val SpGuideId: String = "",
    val IsApiCall: Boolean = true,
    val GenerateSsoToken: Boolean = false,
)

@Serializable
private data class NetworkLoginResponse(
    val isValid: Boolean? = null,
    val IsValid: Boolean? = null,
    val redirectUrl: String? = null,
)

@Serializable
private data class PlayerSearchResponse(
    val Data: PlayerSearchData? = null,
)

@Serializable
private data class PlayerSearchData(
    val Clubs: List<PlayerSearchClub> = emptyList(),
)

@Serializable
private data class PlayerSearchClub(
    val OrganizationId: Int,
    val Slug: String? = null,
    val Name: String,
    val ShortName: String? = null,
    val City: String? = null,
    val State: String? = null,
    val Sports: String? = null,
)

@Serializable
private data class ConsolidatedRequest(
    val orgId: Int,
    val timeZone: String,
    val costTypeId: Int? = null,
    val customSchedulerId: Int,
    val reservationMinInterval: Int,
    val kendoDate: KendoDate,
    val shortDto: Boolean,
)

@Serializable
private data class KendoDate(val year: Int, val month: Int, val day: Int)

@Serializable
private data class ConsolidatedResponse(
    @kotlinx.serialization.SerialName("Data") val data: List<ConsolidatedSlotDto> = emptyList(),
)

@Serializable
private data class CreateReservationResponse(
    val ReservationId: String? = null,
    val Id: String? = null,
    val CourtName: String? = null,
    val Court: String? = null,
    val Title: String? = null,
    val ReservationTypeName: String? = null,
    val Location: String? = null,
    val Start: String? = null,
    val End: String? = null,
    val CanCancel: Boolean? = null,
) {
    fun toReservation(slot: OpenSlot, courtId: Int): Reservation? {
        val id = ReservationId ?: Id ?: return null
        return Reservation(
            id = id,
            title = Title ?: ReservationTypeName ?: slot.courtType,
            court = CourtName ?: Court ?: "Court #$courtId",
            location = Location,
            start = parseMsDate(Start) ?: slot.start,
            end = parseMsDate(End) ?: slot.end,
            cancellable = CanCancel == true,
        )
    }
}

@Serializable
private data class MyReservationsResponse(
    @kotlinx.serialization.SerialName("Data") val data: List<MyReservationDto> = emptyList(),
)

@Serializable
private data class MyReservationDto(
    val ReservationId: String? = null,
    val Id: String? = null,
    val Title: String? = null,
    val ReservationTypeName: String? = null,
    val CourtName: String? = null,
    val Court: String? = null,
    val Location: String? = null,
    val Start: String? = null,
    val End: String? = null,
    val CanCancel: Boolean? = null,
    val IsCancelled: Boolean? = null,
) {
    fun toReservation(): Reservation? {
        if (IsCancelled == true) return null
        val id = ReservationId ?: Id ?: return null
        val start = parseMsDate(Start) ?: return null
        val end = parseMsDate(End) ?: return null
        return Reservation(
            id = id,
            title = Title ?: ReservationTypeName ?: "Booking",
            court = CourtName ?: Court,
            location = Location,
            start = start,
            end = end,
            cancellable = CanCancel == true,
        )
    }
}
