package io.github.faithinthelord.courts.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightViewModel
import io.github.faithinthelord.courts.club.ClubSearchHit
import io.github.faithinthelord.courts.club.ClubUrlResult
import io.github.faithinthelord.courts.club.MemberClub
import io.github.faithinthelord.courts.club.parseClubBookingUrl
import io.github.faithinthelord.courts.data.CourtsStore
import io.github.faithinthelord.courts.feed.FeedUrl
import io.github.faithinthelord.courts.feed.FeedUrlResult
import io.github.faithinthelord.courts.portal.CourtReservePortal
import io.github.faithinthelord.courts.portal.HttpCourtReservePortal
import io.github.faithinthelord.courts.portal.NetworkSession
import io.github.faithinthelord.courts.portal.OpenSlot
import io.github.faithinthelord.courts.portal.PortalResult
import io.github.faithinthelord.courts.portal.Reservation
import io.github.faithinthelord.courts.portal.Session
import io.github.faithinthelord.courts.portal.userMessage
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

    private var network: NetworkSession? = null
    private var session: Session? = null
    private var homeBeforeNav: CourtsUi.Home? = null
    private var slotsJob: Job? = null
    private var searchJob: Job? = null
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
        val existingSession = store.readSession()
        val existingNetwork = store.readNetworkSession()
        when {
            existingSession != null -> {
                session = existingSession
                network = existingNetwork ?: NetworkSession(
                    email = existingSession.email,
                    cookieHeader = existingSession.cookieHeader,
                    host = existingSession.networkHost,
                )
                showHome(existingSession, store.readReservations(), offline = true)
                refreshReservations(existingSession, quiet = true)
            }
            existingNetwork != null -> {
                network = existingNetwork
                showClubPicker(existingNetwork, store.readMemberClubs(), store.readTimeZone())
            }
            else -> setUi(CourtsUi.Setup(SetupDraft(timeZone = store.readTimeZone())))
        }
    }

    fun updateSetupDraft(transform: (SetupDraft) -> SetupDraft) {
        val current = _uiState.value.ui as? CourtsUi.Setup ?: return
        setUi(current.copy(draft = transform(current.draft)))
    }

    fun signIn(password: String) {
        val setup = _uiState.value.ui as? CourtsUi.Setup ?: return
        val draft = setup.draft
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
        if (draft.useAdvancedUrl && draft.clubUrl.isNotBlank()) {
            signInWithBookingUrl(setup, draft, password)
            return
        }
        setUi(setup.copy(busy = true))
        viewModelScope.launch {
            store.saveTimeZone(draft.timeZone)
            when (val result = withContext(Dispatchers.IO) { portal.signInNetwork(draft.email, password) }) {
                is PortalResult.Failure -> setUi(setup.copy(busy = false), result.error.userMessage())
                is PortalResult.Success -> {
                    network = result.value.network
                    store.saveNetworkSession(result.value.network, result.value.clubs)
                    showClubPicker(result.value.network, result.value.clubs, draft.timeZone)
                }
            }
        }
    }

    private fun signInWithBookingUrl(setup: CourtsUi.Setup, draft: SetupDraft, password: String) {
        val parsed = parseClubBookingUrl(draft.clubUrl, timeZone = draft.timeZone)
        if (parsed is ClubUrlResult.Invalid) {
            showError(parsed.message)
            return
        }
        val club = (parsed as ClubUrlResult.Valid).club
        setUi(setup.copy(busy = true))
        viewModelScope.launch {
            when (val result = withContext(Dispatchers.IO) { portal.signIn(club, draft.email, password) }) {
                is PortalResult.Failure -> setUi(setup.copy(busy = false), result.error.userMessage())
                is PortalResult.Success -> {
                    session = result.value
                    network = NetworkSession(
                        email = result.value.email,
                        cookieHeader = result.value.cookieHeader,
                        host = result.value.networkHost,
                    )
                    store.saveNetworkSession(network!!, emptyList())
                    store.saveSession(result.value)
                    showHome(result.value, emptyList(), offline = false)
                    refreshReservations(result.value, quiet = false)
                }
            }
        }
    }

    private suspend fun showClubPicker(
        net: NetworkSession,
        clubs: List<MemberClub>,
        timeZone: String,
        searchQuery: String = "",
        searchResults: List<ClubSearchHit> = emptyList(),
        searching: Boolean = false,
        busy: Boolean = false,
        showAdvanced: Boolean = false,
        advancedUrl: String = "",
    ) {
        setUi(
            CourtsUi.ClubPicker(
                ClubPickerState(
                    network = net,
                    myClubs = clubs,
                    searchQuery = searchQuery,
                    searchResults = searchResults,
                    searching = searching,
                    busy = busy,
                    showAdvanced = showAdvanced,
                    advancedUrl = advancedUrl,
                    timeZone = timeZone,
                ),
            ),
        )
    }

    fun updateClubSearch(query: String) {
        val picker = _uiState.value.ui as? CourtsUi.ClubPicker ?: return
        val state = picker.state.copy(searchQuery = query)
        setUi(picker.copy(state = state))
        searchJob?.cancel()
        if (query.trim().length < 2) {
            setUi(picker.copy(state = state.copy(searchResults = emptyList(), searching = false)))
            return
        }
        setUi(picker.copy(state = state.copy(searching = true)))
        searchJob = viewModelScope.launch {
            when (val result = withContext(Dispatchers.IO) { portal.searchClubs(query) }) {
                is PortalResult.Success -> {
                    val current = _uiState.value.ui as? CourtsUi.ClubPicker ?: return@launch
                    if (current.state.searchQuery != query) return@launch
                    setUi(current.copy(state = current.state.copy(searchResults = result.value, searching = false)))
                }
                is PortalResult.Failure -> {
                    val current = _uiState.value.ui as? CourtsUi.ClubPicker ?: return@launch
                    setUi(current.copy(state = current.state.copy(searching = false)), result.error.userMessage())
                }
            }
        }
    }

    fun refreshMyClubs() {
        val picker = _uiState.value.ui as? CourtsUi.ClubPicker ?: return
        val net = network ?: picker.state.network
        setUi(picker.copy(state = picker.state.copy(busy = true)))
        viewModelScope.launch {
            when (val result = withContext(Dispatchers.IO) { portal.listMyClubs(net) }) {
                is PortalResult.Success -> {
                    store.saveMemberClubs(result.value)
                    showClubPicker(net, result.value, picker.state.timeZone, picker.state.searchQuery, picker.state.searchResults)
                }
                is PortalResult.Failure -> {
                    showClubPicker(net, picker.state.myClubs, picker.state.timeZone, picker.state.searchQuery, picker.state.searchResults)
                    showError(result.error.userMessage())
                }
            }
        }
    }

    fun selectMemberClub(club: MemberClub) {
        val picker = _uiState.value.ui as? CourtsUi.ClubPicker ?: return
        activateClub(picker.state.network, club.orgId, club.name, picker.state.timeZone)
    }

    fun selectSearchHit(hit: ClubSearchHit) {
        val picker = _uiState.value.ui as? CourtsUi.ClubPicker ?: return
        val alreadyMember = picker.state.myClubs.any { it.orgId == hit.orgId }
        if (alreadyMember) {
            activateClub(picker.state.network, hit.orgId, hit.name, picker.state.timeZone)
            return
        }
        setUi(picker.copy(state = picker.state.copy(busy = true)))
        viewModelScope.launch {
            withContext(Dispatchers.IO) { portal.joinClub(picker.state.network, hit.orgId) }
            activateClub(picker.state.network, hit.orgId, hit.name, picker.state.timeZone)
        }
    }

    fun toggleAdvancedClubUrl(show: Boolean) {
        val picker = _uiState.value.ui as? CourtsUi.ClubPicker ?: return
        setUi(picker.copy(state = picker.state.copy(showAdvanced = show)))
    }

    fun updateAdvancedClubUrl(url: String) {
        val picker = _uiState.value.ui as? CourtsUi.ClubPicker ?: return
        setUi(picker.copy(state = picker.state.copy(advancedUrl = url)))
    }

    fun submitAdvancedClubUrl() {
        val picker = _uiState.value.ui as? CourtsUi.ClubPicker ?: return
        val parsed = parseClubBookingUrl(picker.state.advancedUrl, timeZone = picker.state.timeZone)
        if (parsed is ClubUrlResult.Invalid) {
            showError(parsed.message)
            return
        }
        val club = (parsed as ClubUrlResult.Valid).club
        val net = picker.state.network
        setUi(picker.copy(state = picker.state.copy(busy = true)))
        viewModelScope.launch {
            val scoped = Session(
                club = club,
                email = net.email,
                cookieHeader = net.cookieHeader,
                networkHost = net.host,
            )
            session = scoped
            store.saveSession(scoped)
            showHome(scoped, emptyList(), offline = false)
            refreshReservations(scoped, quiet = false)
        }
    }

    private fun activateClub(net: NetworkSession, orgId: Int, displayName: String, timeZone: String) {
        val picker = _uiState.value.ui as? CourtsUi.ClubPicker
        if (picker != null) {
            setUi(picker.copy(state = picker.state.copy(busy = true)))
        }
        viewModelScope.launch {
            when (
                val result = withContext(Dispatchers.IO) {
                    portal.selectClub(net, orgId, displayName, timeZone)
                }
            ) {
                is PortalResult.Failure -> {
                    if (picker != null) {
                        setUi(picker.copy(state = picker.state.copy(busy = false)), result.error.userMessage())
                    } else {
                        showError(result.error.userMessage())
                    }
                }
                is PortalResult.Success -> {
                    session = result.value
                    network = net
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
                openSettings()
            }
            return
        }
        when (val parsed = FeedUrl.parse(url)) {
            is FeedUrlResult.Valid -> viewModelScope.launch {
                store.saveFeedUrl(parsed.url.value)
                openSettings()
            }
            is FeedUrlResult.Invalid -> showError(parsed.problem.message)
        }
    }

    fun openSettings() {
        viewModelScope.launch {
            setUi(
                CourtsUi.Settings(
                    session = session,
                    network = network,
                    feedUrl = store.readFeedUrl().orEmpty(),
                    offlineAgeMinutes = ageMinutes(),
                ),
            )
        }
    }

    fun changeClub() {
        val net = network ?: return
        viewModelScope.launch {
            store.clearActiveClub()
            session = null
            val clubs = store.readMemberClubs()
            showClubPicker(net, clubs, store.readTimeZone())
            refreshMyClubs()
        }
    }

    fun signOut() {
        viewModelScope.launch {
            store.signOut()
            session = null
            network = null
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
            is CourtsUi.ClubPicker -> Unit
            else -> Unit
        }
    }

    private fun restoreHome() {
        homeBeforeNav?.let { setUi(it) } ?: session?.let { current ->
            viewModelScope.launch { showHome(current, store.readReservations(), offline = true) }
        }
    }
}
