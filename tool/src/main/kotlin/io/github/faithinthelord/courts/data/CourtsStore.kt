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
    /** Legacy plaintext cookie; migrated to [COOKIE_CIPHER] on read. */
    val COOKIE_HEADER = stringPreferencesKey("cookie_header")
    val COOKIE_CIPHER = stringPreferencesKey("cookie_cipher")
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
    suspend fun readSession(): Session? {
        val prefs = dataStore.data.first()
        val clubJson = prefs[CourtsPreferences.CLUB_JSON] ?: return null
        val email = prefs[CourtsPreferences.SESSION_EMAIL] ?: return null
        val cookie = readCookieHeader(prefs) ?: return null
        val club = json.decodeFromString<ClubRef>(clubJson)
        return Session(club = club, email = email, cookieHeader = cookie)
    }

    suspend fun saveSession(session: Session) {
        dataStore.edit { prefs ->
            prefs[CourtsPreferences.CLUB_JSON] = json.encodeToString(session.club)
            prefs[CourtsPreferences.SESSION_EMAIL] = session.email
            prefs[CourtsPreferences.COOKIE_CIPHER] = cipher.encrypt(session.cookieHeader)
            prefs.remove(CourtsPreferences.COOKIE_HEADER)
            prefs[CourtsPreferences.TIME_ZONE] = session.club.timeZone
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