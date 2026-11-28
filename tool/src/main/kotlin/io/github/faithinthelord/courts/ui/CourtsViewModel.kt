package io.github.faithinthelord.courts.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightViewModel
import io.github.faithinthelord.courts.club.ClubUrlResult
import io.github.faithinthelord.courts.club.parseClubBookingUrl
import io.github.faithinthelord.courts.data.CourtsStore
import io.github.faithinthelord.courts.portal.CourtReservePortal
import io.github.faithinthelord.courts.portal.HttpCourtReservePortal
import io.github.faithinthelord.courts.portal.OpenSlot
import io.github.faithinthelord.courts.portal.PortalResult
import io.github.faithinthelord.courts.portal.Reservation
import io.github.faithinthelord.courts.portal.Session
import io.github.faithinthelord.courts.portal.userMessage
import io.github.faithinthelord.courts.feed.FeedUrl
import io.github.faithinthelord.courts.feed.FeedUrlResult
import io.github.faithinthelord.courts.schedule.groupReservationsByDay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

class CourtsViewModel(
    dataStore: DataStore<Preferences>,
    private val portal: CourtReservePortal = HttpCourtReservePortal(),
    private val store: CourtsStore = CourtsStore(dataStore),
    private val clock: () -> Instant = Instant::now,
) : LightViewModel<Unit>() {

    private val _uiState = MutableStateFlow(CourtsScreenState())
    val uiState: StateFlow<CourtsScreenState> = _uiState.asStateFlow()

    private var session: Session? = null
    private var homeBeforeNav: CourtsUi.Home? = null
    private var slotsJob: Job? = null
    private var slotsRequestId = 0

    init {
        viewModelScope.launch { boot() }
    }

    private fun update(transform: (CourtsScreenState) -> CourtsScreenState) {
        _uiState.update(transform)
    }

    private fun setUi(ui: CourtsUi, error: String? = null) {
        update { it.copy(ui = ui, errorModal = error) }
    }

    private fun showError(message: String) {
        update { it.copy(errorModal = message) }
    }

    fun dismissError() {
        update { it.copy(errorModal = null) }
    }

    private suspend fun boot() {
        setUi(CourtsUi.Loading)
        val existing = store.readSession()
        if (existing == null) {
            setUi(CourtsUi.Setup(SetupDraft()))
            return
        }
        session = existing
        showHome(existing, store.readReservations(), offline = true)
        refreshReservations(existing, quiet = true)
    }

    fun updateSetupDraft(transform: (SetupDraft) -> SetupDraft) {
        val current = _uiState.value.ui as? CourtsUi.Setup ?: return
        setUi(current.copy(draft = transform(current.draft)))
    }

    fun signIn(password: String) {
        val setup = _uiState.value.ui as? CourtsUi.Setup ?: return
        val draft = setup.draft
        val parsed = parseClubBookingUrl(draft.clubUrl, timeZone = draft.timeZone)
        if (parsed is ClubUrlResult.Invalid) {
            showError(parsed.message)
            return
        }
        val club = (parsed as ClubUrlResult.Valid).club
        if (draft.email.isBlank()) {
            showError("Enter the email you use for CourtReserve.")
            return
        }
        if (password.isBlank()) {
            showError("Enter your CourtReserve password.")
            return
        }
        if (runCatching { ZoneId.of(draft.timeZone) }.isFailure) {
            showError("Enter a valid time zone (e.g. America/Chicago).")
            return
        }
        setUi(setup.copy(busy = true))
        viewModelScope.launch {
            when (val result = withContext(Dispatchers.IO) { portal.signIn(club, draft.email, password) }) {
                is PortalResult.Failure -> setUi(setup.copy(busy = false), result.error.userMessage())
                is PortalResult.Success -> {
                    session = result.value
                    store.saveSession(result.value)
                    showHome(result.value, emptyList(), offline = false)
                    refreshReservations(result.value, quiet = false)
                }
            }
        }
    }

    fun refresh() {
        val current = session ?: return
        val home = _uiState.value.ui as? CourtsUi.Home ?: return
        setUi(home.copy(refreshing = true))
        viewModelScope.launch { refreshReservations(current, quiet = false) }
    }

    private suspend fun refreshReservations(current: Session, quiet: Boolean) {
        when (val result = withContext(Dispatchers.IO) { portal.listMyReservations(current) }) {
            is PortalResult.Success -> {
                val upcoming = upcomingReservations(result.value)
                store.saveReservations(upcoming)
                showHome(current, upcoming, offline = false)
            }
            is PortalResult.Failure -> {
                val cached = store.readReservations()
                showHome(current, cached, offline = true)
                if (!quiet) showError(result.error.userMessage())
            }
        }
    }

    private fun upcomingReservations(reservations: List<Reservation>): List<Reservation> {
        val now = clock()
        return reservations.filter { it.end.isAfter(now) }
    }

    private suspend fun showHome(current: Session, reservations: List<Reservation>, offline: Boolean) {
        val zone = ZoneId.of(current.club.timeZone)
        val groups = groupReservationsByDay(upcomingReservations(reservations), zone)
        val age = if (offline) ageMinutes() else null
        val home = CourtsUi.Home(session = current, groups = groups, offlineAgeMinutes = age, refreshing = false)
        homeBeforeNav = home
        setUi(home)
    }

    private suspend fun ageMinutes(): Long? {
        val fetched = store.fetchedAtMillis() ?: return null
        val age = clock().toEpochMilli() - fetched
        return TimeUnit.MILLISECONDS.toMinutes(age).coerceAtLeast(0)
    }

    fun openBook() {
        val home = _uiState.value.ui as? CourtsUi.Home ?: return
        homeBeforeNav = home
        val zone = ZoneId.of(home.session.club.timeZone)
        val today = LocalDate.now(zone)
        setUi(CourtsUi.Book(home.session, BookStep.PickDate(selected = today, today = today)))
    }

    fun selectBookDate(date: LocalDate) {
        val current = session ?: return
        val requestId = ++slotsRequestId
        slotsJob?.cancel()
        setUi(CourtsUi.Book(current, BookStep.PickSlot(date = date, slots = emptyList(), loading = true)))
        slotsJob = viewModelScope.launch {
            when (val result = withContext(Dispatchers.IO) { portal.listOpenSlots(current, date) }) {
                is PortalResult.Success -> {
                    if (requestId != slotsRequestId) return@launch
                    setUi(CourtsUi.Book(current, BookStep.PickSlot(date, result.value, loading = false)))
                }
                is PortalResult.Failure -> {
                    if (requestId != slotsRequestId) return@launch
                    val zone = ZoneId.of(current.club.timeZone)
                    setUi(
                        CourtsUi.Book(current, BookStep.PickDate(selected = date, today = LocalDate.now(zone))),
                        result.error.userMessage(),
                    )
                }
            }
        }
    }

    fun selectSlot(slot: OpenSlot) {
        val current = session ?: return
        setUi(CourtsUi.Book(current, BookStep.PickCourt(slot)))
    }

    fun selectCourt(slot: OpenSlot, courtId: Int) {
        val current = session ?: return
        setUi(CourtsUi.Book(current, BookStep.Confirm(slot, courtId)))
    }

    fun confirmBook() {
        if (_uiState.value.actionInFlight) return
        val book = _uiState.value.ui as? CourtsUi.Book ?: return
        val confirm = book.step as? BookStep.Confirm ?: return
        val current = book.session
        update { it.copy(actionInFlight = true) }
        viewModelScope.launch {
            try {
                when (
                    val result = withContext(Dispatchers.IO) {
                        portal.book(current, confirm.slot, confirm.courtId)
                    }
                ) {
                    is PortalResult.Success -> {
                        val updated = store.readReservations() + result.value
                        store.saveReservations(updated.distinctBy { it.id }.sortedBy { it.start })
                        showHome(current, store.readReservations(), offline = false)
                    }
                    is PortalResult.Failure -> showError(result.error.userMessage())
                }
            } finally {
                update { it.copy(actionInFlight = false) }
            }
        }
    }

    fun openDetail(reservation: Reservation) {
        val home = _uiState.value.ui as? CourtsUi.Home ?: return
        homeBeforeNav = home
        setUi(CourtsUi.Detail(home.session, reservation))
    }

    fun cancelReservation() {
        if (_uiState.value.actionInFlight) return
        val detail = _uiState.value.ui as? CourtsUi.Detail ?: return
        if (!detail.reservation.cancellable) {
            showError("This booking can't be cancelled here.")
            return
        }
        val current = detail.session
        update { it.copy(actionInFlight = true) }
        viewModelScope.launch {
            try {
                when (
                    val result = withContext(Dispatchers.IO) {
                        portal.cancel(current, detail.reservation.id)
                    }
                ) {
                    is PortalResult.Success -> {
                        val remaining = store.readReservations().filterNot { it.id == detail.reservation.id }
                        store.saveReservations(remaining)
                        showHome(current, remaining, offline = false)
                    }
                    is PortalResult.Failure -> showError(result.error.userMessage())
                }
            } finally {
                update { it.copy(actionInFlight = false) }
            }
        }
    }

    fun updateFeedUrl(url: String) {
        if (url.isBlank()) {
            viewModelScope.launch {
                store.saveFeedUrl(null)
                val current = session
                setUi(
                    CourtsUi.Settings(
                        session = current,
                        feedUrl = "",
                        offlineAgeMinutes = ageMinutes(),
                    ),
                )
            }
            return
        }
        when (val parsed = FeedUrl.parse(url)) {
            is FeedUrlResult.Valid -> viewModelScope.launch {
                val normalized = parsed.url.value
                store.saveFeedUrl(normalized)
                val current = session
                setUi(
                    CourtsUi.Settings(
                        session = current,
                        feedUrl = normalized,
                        offlineAgeMinutes = ageMinutes(),
                    ),
                )
            }
            is FeedUrlResult.Invalid -> showError(parsed.problem.message)
        }
    }

    fun openSettings() {
        val current = session
        viewModelScope.launch {
            setUi(
                CourtsUi.Settings(
                    session = current,
                    feedUrl = store.readFeedUrl().orEmpty(),
                    offlineAgeMinutes = ageMinutes(),
                ),
            )
        }
    }

    fun signOut() {
        viewModelScope.launch {
            store.signOut()
            session = null
            setUi(CourtsUi.Setup(SetupDraft()))
        }
    }

    fun goBack() {
        when (val ui = _uiState.value.ui) {
            is CourtsUi.Book -> when (val step = ui.step) {
                is BookStep.PickDate -> restoreHome()
                is BookStep.PickSlot -> {
                    val zone = ZoneId.of(ui.session.club.timeZone)
                    setUi(
                        CourtsUi.Book(
                            ui.session,
                            BookStep.PickDate(selected = step.date, today = LocalDate.now(zone)),
                        ),
                    )
                }
                is BookStep.PickCourt -> {
                    val zone = ZoneId.of(ui.session.club.timeZone)
                    selectBookDate(step.slot.start.atZone(zone).toLocalDate())
                }
                is BookStep.Confirm -> setUi(CourtsUi.Book(ui.session, BookStep.PickCourt(step.slot)))
            }
            is CourtsUi.Detail, is CourtsUi.Settings -> restoreHome()
            else -> Unit
        }
    }

    private fun restoreHome() {
        homeBeforeNav?.let { setUi(it) } ?: session?.let { current ->
            viewModelScope.launch { showHome(current, store.readReservations(), offline = true) }
        }
    }
}
