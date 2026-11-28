package io.github.faithinthelord.courts.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.faithinthelord.courts.club.ClubRef
import io.github.faithinthelord.courts.portal.Reservation
import io.github.faithinthelord.courts.portal.Session
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object CourtsPreferences {
    val CLUB_JSON = stringPreferencesKey("club_json")
    val SESSION_EMAIL = stringPreferencesKey("session_email")
    val COOKIE_HEADER = stringPreferencesKey("cookie_header")
    val PASSWORD = stringPreferencesKey("password")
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
) {
    suspend fun readSession(): Session? {
        val prefs = dataStore.data.first()
        val clubJson = prefs[CourtsPreferences.CLUB_JSON] ?: return null
        val email = prefs[CourtsPreferences.SESSION_EMAIL] ?: return null
        val cookies = prefs[CourtsPreferences.COOKIE_HEADER] ?: return null
        val club = json.decodeFromString<ClubRef>(clubJson)
        return Session(club = club, email = email, cookieHeader = cookies)
    }

    suspend fun saveSession(session: Session, password: String?) {
        dataStore.edit { prefs ->
            prefs[CourtsPreferences.CLUB_JSON] = json.encodeToString(session.club)
            prefs[CourtsPreferences.SESSION_EMAIL] = session.email
            prefs[CourtsPreferences.COOKIE_HEADER] = session.cookieHeader
            prefs[CourtsPreferences.TIME_ZONE] = session.club.timeZone
            if (password.isNullOrBlank()) {
                prefs.remove(CourtsPreferences.PASSWORD)
            } else {
                prefs[CourtsPreferences.PASSWORD] = password
            }
        }
    }

    suspend fun readPassword(): String? = dataStore.data.first()[CourtsPreferences.PASSWORD]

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

    suspend fun saveFeedUrl(url: String?) {
        dataStore.edit { prefs ->
            if (url.isNullOrBlank()) prefs.remove(CourtsPreferences.FEED_URL) else prefs[CourtsPreferences.FEED_URL] = url.trim()
        }
    }

    suspend fun signOut() {
        dataStore.edit { prefs ->
            prefs.remove(CourtsPreferences.SESSION_EMAIL)
            prefs.remove(CourtsPreferences.COOKIE_HEADER)
            prefs.remove(CourtsPreferences.PASSWORD)
        }
    }

    suspend fun clearAll() {
        dataStore.edit { it.clear() }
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