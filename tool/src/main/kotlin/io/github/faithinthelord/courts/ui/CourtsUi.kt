package io.github.faithinthelord.courts.ui

import io.github.faithinthelord.courts.club.ClubSearchHit
import io.github.faithinthelord.courts.club.MemberClub
import io.github.faithinthelord.courts.portal.NetworkSession
import io.github.faithinthelord.courts.portal.OpenSlot
import io.github.faithinthelord.courts.portal.Reservation
import io.github.faithinthelord.courts.portal.Session
import io.github.faithinthelord.courts.schedule.DayGroup
import java.time.LocalDate
import java.time.ZoneId

data class SetupDraft(
    val email: String = "",
    val timeZone: String = ZoneId.systemDefault().id,
    /** Advanced fallback: paste club booking URL instead of search/select. */
    val clubUrl: String = "",
    val useAdvancedUrl: Boolean = false,
)

data class ClubPickerState(
    val network: NetworkSession,
    val myClubs: List<MemberClub>,
    val searchQuery: String = "",
    val searchResults: List<ClubSearchHit> = emptyList(),
    val searching: Boolean = false,
    val busy: Boolean = false,
    val showAdvanced: Boolean = false,
    val advancedUrl: String = "",
    val timeZone: String = ZoneId.systemDefault().id,
)

sealed interface BookStep {
    data class PickDate(val selected: LocalDate, val today: LocalDate) : BookStep
    data class PickSlot(val date: LocalDate, val slots: List<OpenSlot>, val loading: Boolean = false) : BookStep
    data class PickCourt(val slot: OpenSlot) : BookStep
    data class Confirm(val slot: OpenSlot, val courtId: Int) : BookStep
}

sealed interface CourtsUi {
    data object Loading : CourtsUi
    data class Setup(val draft: SetupDraft, val busy: Boolean = false) : CourtsUi
    data class ClubPicker(val state: ClubPickerState) : CourtsUi
    data class Home(
        val session: Session,
        val groups: List<DayGroup>,
        val offlineAgeMinutes: Long? = null,
        val refreshing: Boolean = false,
    ) : CourtsUi

    data class Book(val session: Session, val step: BookStep) : CourtsUi
    data class Detail(val session: Session, val reservation: Reservation) : CourtsUi
    data class Settings(
        val session: Session?,
        val network: NetworkSession?,
        val feedUrl: String,
        val offlineAgeMinutes: Long? = null,
    ) : CourtsUi
}

data class CourtsScreenState(
    val ui: CourtsUi = CourtsUi.Loading,
    val errorModal: String? = null,
    val actionInFlight: Boolean = false,
)
