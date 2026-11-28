package io.github.faithinthelord.courts.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.faithinthelord.courts.club.ClubRef
import io.github.faithinthelord.courts.club.MemberClub
import io.github.faithinthelord.courts.portal.NetworkSession
import io.github.faithinthelord.courts.portal.Reservation
import io.github.faithinthelord.courts.portal.Session
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object CourtsPreferences {
    val CLUB_JSON = stringPreferencesKey("club_json")
    val SESSION_EMAIL = stringPreferencesKey("session_email")
    /** Legacy plaintext cookie; migrated to [COOKIE_CIPHER] on read. */
    val COOKIE_HEADER = stringPreferencesKey("cookie_header")
    val COOKIE_CIPHER = stringPreferencesKey("cookie_cipher")
    val NETWORK_COOKIE_CIPHER = stringPreferencesKey("network_cookie_cipher")
    val NETWORK_HOST = stringPreferencesKey("network_host")
    val MEMBER_CLUBS_JSON = stringPreferencesKey("member_clubs_json")
    val RESERVATIONS_JSON = stringPreferencesKey("reservations_json")
    val FETCHED_AT = longPreferencesKey("fetched_at")
    val FEED_URL = stringPreferencesKey("feed_url")
    val TIME_ZONE = stringPreferencesKey("time_zone")
}

@Serializable
private data class StoredReservation(
    val id: String,
    val title: String,
    val court: String? = null,
    val location: String? = null,
    val startEpochMillis: Long,
    val endEpochMillis: Long,
    val cancellable: Boolean,
)

class CourtsStore(
    private val dataStore: DataStore<Preferences>,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val cipher: SessionCipher = AndroidSessionCipher(),
) {
    suspend fun readNetworkSession(): NetworkSession? {
        val prefs = dataStore.data.first()
        val email = prefs[CourtsPreferences.SESSION_EMAIL] ?: return null
        val cookie = prefs[CourtsPreferences.NETWORK_COOKIE_CIPHER]?.let { cipher.decrypt(it) }
            ?: readCookieHeader(prefs)
            ?: return null
        val host = prefs[CourtsPreferences.NETWORK_HOST] ?: NetworkSession.DEFAULT_PORTAL_HOST
        return NetworkSession(email = email, cookieHeader = cookie, host = host)
    }

    suspend fun saveNetworkSession(network: NetworkSession, clubs: List<MemberClub> = emptyList()) {
        dataStore.edit { prefs ->
            prefs[CourtsPreferences.SESSION_EMAIL] = network.email
            prefs[CourtsPreferences.NETWORK_COOKIE_CIPHER] = cipher.encrypt(network.cookieHeader)
            prefs[CourtsPreferences.NETWORK_HOST] = network.host
            prefs[CourtsPreferences.MEMBER_CLUBS_JSON] = json.encodeToString(clubs)
            prefs.remove(CourtsPreferences.COOKIE_HEADER)
        }
    }

    suspend fun readMemberClubs(): List<MemberClub> {
        val prefs = dataStore.data.first()
        val raw = prefs[CourtsPreferences.MEMBER_CLUBS_JSON] ?: return emptyList()
        return runCatching { json.decodeFromString<List<MemberClub>>(raw) }.getOrDefault(emptyList())
    }

    suspend fun saveMemberClubs(clubs: List<MemberClub>) {
        dataStore.edit { prefs ->
            prefs[CourtsPreferences.MEMBER_CLUBS_JSON] = json.encodeToString(clubs)
        }
    }

    suspend fun readSession(): Session? {
        val prefs = dataStore.data.first()
        val clubJson = prefs[CourtsPreferences.CLUB_JSON] ?: return null
        val email = prefs[CourtsPreferences.SESSION_EMAIL] ?: return null
        val cookie = readCookieHeader(prefs) ?: return null
        val club = json.decodeFromString<ClubRef>(clubJson)
        val networkHost = prefs[CourtsPreferences.NETWORK_HOST] ?: club.host
        return Session(club = club, email = email, cookieHeader = cookie, networkHost = networkHost)
    }

    suspend fun saveSession(session: Session) {
        dataStore.edit { prefs ->
            prefs[CourtsPreferences.CLUB_JSON] = json.encodeToString(session.club)
            prefs[CourtsPreferences.SESSION_EMAIL] = session.email
            prefs[CourtsPreferences.COOKIE_CIPHER] = cipher.encrypt(session.cookieHeader)
            prefs.remove(CourtsPreferences.COOKIE_HEADER)
            prefs[CourtsPreferences.TIME_ZONE] = session.club.timeZone
            prefs[CourtsPreferences.NETWORK_HOST] = session.networkHost
        }
    }

    suspend fun clearActiveClub() {
        dataStore.edit { prefs ->
            prefs.remove(CourtsPreferences.CLUB_JSON)
            prefs.remove(CourtsPreferences.COOKIE_CIPHER)
            prefs.remove(CourtsPreferences.COOKIE_HEADER)
            prefs.remove(CourtsPreferences.RESERVATIONS_JSON)
            prefs.remove(CourtsPreferences.FETCHED_AT)
        }
    }

    suspend fun readReservations(): List<Reservation> {
        val prefs = dataStore.data.first()
        val raw = prefs[CourtsPreferences.RESERVATIONS_JSON] ?: return emptyList()
        return json.decodeFromString<List<StoredReservation>>(raw).map { it.toReservation() }
    }

    suspend fun saveReservations(reservations: List<Reservation>, fetchedAtMillis: Long = System.currentTimeMillis()) {
        val stored = reservations.map { it.toStored() }
        dataStore.edit { prefs ->
            prefs[CourtsPreferences.RESERVATIONS_JSON] = json.encodeToString(stored)
            prefs[CourtsPreferences.FETCHED_AT] = fetchedAtMillis
        }
    }

    suspend fun fetchedAtMillis(): Long? = dataStore.data.first()[CourtsPreferences.FETCHED_AT]

    suspend fun readFeedUrl(): String? = dataStore.data.first()[CourtsPreferences.FEED_URL]

    suspend fun readTimeZone(): String =
        dataStore.data.first()[CourtsPreferences.TIME_ZONE] ?: java.time.ZoneId.systemDefault().id

    suspend fun saveTimeZone(timeZone: String) {
        dataStore.edit { prefs ->
            prefs[CourtsPreferences.TIME_ZONE] = timeZone.trim()
        }
    }

    suspend fun saveFeedUrl(url: String?) {
        dataStore.edit { prefs ->
            if (url.isNullOrBlank()) {
                prefs.remove(CourtsPreferences.FEED_URL)
            } else {
                prefs[CourtsPreferences.FEED_URL] = url.trim()
            }
        }
    }

    suspend fun signOut() {
        dataStore.edit { prefs ->
            prefs.remove(CourtsPreferences.SESSION_EMAIL)
            prefs.remove(CourtsPreferences.COOKIE_HEADER)
            prefs.remove(CourtsPreferences.COOKIE_CIPHER)
            prefs.remove(CourtsPreferences.NETWORK_COOKIE_CIPHER)
            prefs.remove(CourtsPreferences.NETWORK_HOST)
            prefs.remove(CourtsPreferences.MEMBER_CLUBS_JSON)
            prefs.remove(CourtsPreferences.CLUB_JSON)
            prefs.remove(CourtsPreferences.RESERVATIONS_JSON)
            prefs.remove(CourtsPreferences.FETCHED_AT)
            prefs.remove(CourtsPreferences.FEED_URL)
            prefs.remove(CourtsPreferences.TIME_ZONE)
        }
    }

    suspend fun clearAll() {
        dataStore.edit { it.clear() }
    }

    private suspend fun readCookieHeader(prefs: Preferences): String? {
        prefs[CourtsPreferences.COOKIE_CIPHER]?.let { encoded ->
            cipher.decrypt(encoded)?.let { return it }
        }
        val legacy = prefs[CourtsPreferences.COOKIE_HEADER] ?: return null
        dataStore.edit { editPrefs ->
            editPrefs[CourtsPreferences.COOKIE_CIPHER] = cipher.encrypt(legacy)
            editPrefs.remove(CourtsPreferences.COOKIE_HEADER)
        }
        return legacy
    }
}

private fun StoredReservation.toReservation(): Reservation = Reservation(
    id = id,
    title = title,
    court = court,
    location = location,
    start = java.time.Instant.ofEpochMilli(startEpochMillis),
    end = java.time.Instant.ofEpochMilli(endEpochMillis),
    cancellable = cancellable,
)

private fun Reservation.toStored(): StoredReservation = StoredReservation(
    id = id,
    title = title,
    court = court,
    location = location,
    startEpochMillis = start.toEpochMilli(),
    endEpochMillis = end.toEpochMilli(),
    cancellable = cancellable,
)
