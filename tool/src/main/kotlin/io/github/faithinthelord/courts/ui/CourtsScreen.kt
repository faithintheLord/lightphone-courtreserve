package io.github.faithinthelord.courts.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.thelightphone.sdk.InitialScreen
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.textentry.LightTextEditResult
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightFullscreenModal
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import io.github.faithinthelord.courts.portal.OpenSlot
import io.github.faithinthelord.courts.portal.Reservation
import io.github.faithinthelord.courts.schedule.formatTimeRange
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@InitialScreen
class CourtsScreen(sealedActivity: SealedLightActivity) :
    LightScreen<Unit, CourtsViewModel>(sealedActivity) {

    override val viewModelClass: Class<CourtsViewModel> = CourtsViewModel::class.java

    override fun createViewModel(): CourtsViewModel = CourtsViewModel(lightContext.dataStore)

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val screenState by viewModel.uiState.collectAsState()

        LightTheme(colors = themeColors) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background),
            ) {
                when (val ui = screenState.ui) {
                    CourtsUi.Loading -> LoadingContent()
                    is CourtsUi.Setup -> SetupContent(
                        ui = ui,
                        onClub = { promptClubUrl(it) },
                        onEmail = { promptEmail(it) },
                        onTimeZone = { promptTimeZone(it) },
                        onPassword = { promptPassword() },
                        onSignIn = { promptPassword() },
                    )
                    is CourtsUi.Home -> HomeContent(ui, viewModel)
                    is CourtsUi.Book -> BookContent(ui, viewModel, screenState.actionInFlight)
                    is CourtsUi.Detail -> DetailContent(ui, viewModel, screenState.actionInFlight)
                    is CourtsUi.Settings -> SettingsContent(
                        ui = ui,
                        onFeed = { promptFeedUrl(it) },
                        onSignOut = viewModel::signOut,
                        onBack = viewModel::goBack,
                    )
                }
                screenState.errorModal?.let { message ->
                    LightFullscreenModal(message = message, onClose = viewModel::dismissError)
                }
            }
        }
    }

    private fun promptClubUrl(draft: SetupDraft) {
        editText(
            title = "Club booking link",
            text = draft.clubUrl,
            singleLine = true,
            submitIcon = LightIcons.ACCEPT,
        ) { result ->
            if (result is LightTextEditResult.Submitted) {
                viewModel.updateSetupDraft { it.copy(clubUrl = result.text.trim()) }
            }
        }
    }

    private fun promptTimeZone(draft: SetupDraft) {
        editText(
            title = "Club time zone",
            text = draft.timeZone,
            singleLine = true,
            submitIcon = LightIcons.ACCEPT,
        ) { result ->
            if (result is LightTextEditResult.Submitted) {
                viewModel.updateSetupDraft { it.copy(timeZone = result.text.trim()) }
            }
        }
    }

    private fun promptEmail(draft: SetupDraft) {
        editText(
            title = "Email",
            text = draft.email,
            singleLine = true,
            submitIcon = LightIcons.ACCEPT,
        ) { result ->
            if (result is LightTextEditResult.Submitted) {
                viewModel.updateSetupDraft { it.copy(email = result.text.trim()) }
            }
        }
    }

    private fun promptPassword() {
        editText(
            title = "Password",
            text = "",
            singleLine = true,
            password = true,
            submitIcon = LightIcons.ACCEPT,
        ) { result ->
            if (result is LightTextEditResult.Submitted) {
                viewModel.signIn(result.text)
            }
        }
    }

    private fun promptFeedUrl(current: String) {
        editText(
            title = "Calendar feed (optional)",
            text = current,
            singleLine = true,
            submitIcon = LightIcons.ACCEPT,
        ) { result ->
            if (result is LightTextEditResult.Submitted) {
                viewModel.updateFeedUrl(result.text.trim())
            }
        }
    }
}

@Composable
private fun LoadingContent() {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(center = LightTopBarCenter.Text("Courts"))
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            LightText(text = "Loading…", variant = LightTextVariant.Copy, align = TextAlign.Center)
        }
    }
}

@Composable
private fun SetupContent(
    ui: CourtsUi.Setup,
    onClub: (SetupDraft) -> Unit,
    onEmail: (SetupDraft) -> Unit,
    onTimeZone: (SetupDraft) -> Unit,
    onPassword: () -> Unit,
    onSignIn: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(center = LightTopBarCenter.Text("Courts"))
        Column(Modifier.weight(1f).padding(horizontal = 1f.gridUnitsAsDp())) {
            LightText(text = "Sign in with your club booking link.", variant = LightTextVariant.Paragraph)
            SetupRow("Club link", ui.draft.clubUrl.ifBlank { "Tap to paste link" }) { onClub(ui.draft) }
            SetupRow("Time zone", ui.draft.timeZone) { onTimeZone(ui.draft) }
            SetupRow("Email", ui.draft.email.ifBlank { "Tap to enter email" }) { onEmail(ui.draft) }
            SetupRow("Password", "Tap to enter password", onClick = onPassword)
            if (ui.busy) {
                LightText(text = "Signing in…", variant = LightTextVariant.Detail, modifier = Modifier.padding(top = 1f.gridUnitsAsDp()))
            }
        }
        LightBottomBar(items = listOf(LightBarButton.Text(text = "SIGN IN", onClick = onSignIn)))
    }
}

@Composable
private fun SetupRow(label: String, value: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lightClickable(onClick = onClick)
            .padding(vertical = 0.75f.gridUnitsAsDp()),
    ) {
        LightText(text = label, variant = LightTextVariant.Detail)
        LightText(text = value, variant = LightTextVariant.Heading)
    }
}

@Composable
private fun HomeContent(ui: CourtsUi.Home, viewModel: CourtsViewModel) {
    val zone = ZoneId.of(ui.session.club.timeZone)
    Column(modifier = Modifier.fillMaxSize()) {
        LightTopBar(center = LightTopBarCenter.Text(ui.session.club.displayName))
        if (ui.offlineAgeMinutes != null) {
            LightText(
                text = "Last updated ${ui.offlineAgeMinutes} min ago.",
                variant = LightTextVariant.Detail,
                modifier = Modifier.padding(horizontal = 1f.gridUnitsAsDp()),
            )
        }
        LightScrollView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(start = 1f.gridUnitsAsDp()),
        ) {
            if (ui.groups.isEmpty()) {
                LightText(
                    text = if (ui.refreshing) "Refreshing…" else "No upcoming bookings.",
                    variant = LightTextVariant.Copy,
                    modifier = Modifier.padding(bottom = 1f.gridUnitsAsDp()),
                )
            } else {
                ui.groups.forEach { group ->
                    LightText(text = group.label, variant = LightTextVariant.Heading, modifier = Modifier.padding(bottom = 0.5f.gridUnitsAsDp()))
                    group.reservations.forEach { reservation ->
                        ReservationRow(reservation, zone) { viewModel.openDetail(reservation) }
                    }
                }
            }
        }
        LightBottomBar(
            items = listOf(
                settingsButton { viewModel.openSettings() },
                LightBarButton.Text(text = "BOOK", onClick = viewModel::openBook),
                LightBarButton.Text(text = "REFRESH", onClick = viewModel::refresh),
            ),
        )
    }
}

@Composable
private fun ReservationRow(reservation: Reservation, zone: ZoneId, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lightClickable(onClick = onClick)
            .padding(bottom = 1f.gridUnitsAsDp()),
    ) {
        LightText(text = reservation.title, variant = LightTextVariant.Copy)
        LightText(text = formatTimeRange(reservation.start, reservation.end, zone), variant = LightTextVariant.Detail)
        reservation.court?.let { LightText(text = it, variant = LightTextVariant.Detail) }
    }
}

@Composable
private fun BookContent(ui: CourtsUi.Book, viewModel: CourtsViewModel, actionInFlight: Boolean) {
    val zone = ZoneId.of(ui.session.club.timeZone)
    when (val step = ui.step) {
        is BookStep.PickDate -> BookPickDate(step, viewModel::selectBookDate, viewModel::goBack)
        is BookStep.PickSlot -> BookPickSlot(step, zone, viewModel::selectSlot, viewModel::goBack)
        is BookStep.PickCourt -> BookPickCourt(step.slot, viewModel::selectCourt, viewModel::goBack)
        is BookStep.Confirm -> BookConfirm(step, zone, actionInFlight, viewModel::confirmBook, viewModel::goBack)
    }
}

@Composable
private fun BookPickDate(step: BookStep.PickDate, onPick: (LocalDate) -> Unit, onBack: () -> Unit) {
    val dates = (0 until 7).map { step.today.plusDays(it.toLong()) }
    val selected = step.selected
    val label = DateTimeFormatter.ofPattern("EEE MMM d")
    Column(Modifier.fillMaxSize()) {
        LightTopBar(leftButton = backButton(onBack), center = LightTopBarCenter.Text("Pick day"))
        LightScrollView(Modifier.weight(1f).padding(start = 1f.gridUnitsAsDp())) {
            dates.forEach { date ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .lightClickable { onPick(date) }
                        .padding(bottom = 1f.gridUnitsAsDp()),
                ) {
                    val variant = if (date == selected) LightTextVariant.Heading else LightTextVariant.Copy
                    LightText(text = label.format(date), variant = variant)
                }
            }
        }
    }
}

@Composable
private fun BookPickSlot(step: BookStep.PickSlot, zone: ZoneId, onPick: (OpenSlot) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        LightTopBar(leftButton = backButton(onBack), center = LightTopBarCenter.Text("Open slots"))
        LightScrollView(Modifier.weight(1f).padding(start = 1f.gridUnitsAsDp())) {
            when {
                step.loading -> LightText(text = "Loading slots…", variant = LightTextVariant.Copy)
                step.slots.isEmpty() -> LightText(text = "No open slots this day.", variant = LightTextVariant.Copy)
                else -> step.slots.forEach { slot ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .lightClickable { onPick(slot) }
                            .padding(bottom = 1f.gridUnitsAsDp()),
                    ) {
                        LightText(text = slot.courtType, variant = LightTextVariant.Copy)
                        LightText(text = formatTimeRange(slot.start, slot.end, zone), variant = LightTextVariant.Detail)
                    }
                }
            }
        }
    }
}

@Composable
private fun BookPickCourt(slot: OpenSlot, onPick: (OpenSlot, Int) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        LightTopBar(leftButton = backButton(onBack), center = LightTopBarCenter.Text("Pick court"))
        LightScrollView(Modifier.weight(1f).padding(start = 1f.gridUnitsAsDp())) {
            slot.availableCourtIds.forEach { courtId ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .lightClickable { onPick(slot, courtId) }
                        .padding(bottom = 1f.gridUnitsAsDp()),
                ) {
                    LightText(text = "Court #$courtId", variant = LightTextVariant.Copy)
                }
            }
        }
    }
}

@Composable
private fun BookConfirm(
    step: BookStep.Confirm,
    zone: ZoneId,
    actionInFlight: Boolean,
    onConfirm: () -> Unit,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        LightTopBar(leftButton = backButton(onBack), center = LightTopBarCenter.Text("Confirm"))
        Column(Modifier.weight(1f).padding(horizontal = 1f.gridUnitsAsDp())) {
            LightText(text = step.slot.courtType, variant = LightTextVariant.Heading)
            LightText(text = formatTimeRange(step.slot.start, step.slot.end, zone), variant = LightTextVariant.Copy)
            LightText(text = "Court #${step.courtId}", variant = LightTextVariant.Copy)
        }
        val label = if (actionInFlight) "BOOKING…" else "BOOK"
        LightBottomBar(items = listOf(LightBarButton.Text(text = label, onClick = onConfirm)))
        if (actionInFlight) {
            LightText(text = "Working…", variant = LightTextVariant.Detail)
        }
    }
}

@Composable
private fun DetailContent(ui: CourtsUi.Detail, viewModel: CourtsViewModel, actionInFlight: Boolean) {
    val zone = ZoneId.of(ui.session.club.timeZone)
    Column(Modifier.fillMaxSize()) {
        LightTopBar(leftButton = backButton(viewModel::goBack), center = LightTopBarCenter.Text("Booking"))
        Column(Modifier.weight(1f).padding(horizontal = 1f.gridUnitsAsDp())) {
            LightText(text = ui.reservation.title, variant = LightTextVariant.Heading)
            LightText(text = formatTimeRange(ui.reservation.start, ui.reservation.end, zone), variant = LightTextVariant.Copy)
            ui.reservation.court?.let { LightText(text = it, variant = LightTextVariant.Copy) }
            ui.reservation.location?.let { LightText(text = it, variant = LightTextVariant.Detail) }
        }
        if (ui.reservation.cancellable) {
            val label = if (actionInFlight) "CANCELLING…" else "CANCEL"
            LightBottomBar(items = listOf(LightBarButton.Text(text = label, onClick = viewModel::cancelReservation)))
        }
    }
}

@Composable
private fun SettingsContent(
    ui: CourtsUi.Settings,
    onFeed: (String) -> Unit,
    onSignOut: () -> Unit,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        LightTopBar(leftButton = backButton(onBack), center = LightTopBarCenter.Text("Settings"))
        Column(Modifier.weight(1f).padding(horizontal = 1f.gridUnitsAsDp())) {
            ui.session?.let { session ->
                LightText(text = "Signed in as ${session.email}", variant = LightTextVariant.Copy)
                LightText(text = session.club.host, variant = LightTextVariant.Detail)
            }
            SetupRow("Calendar feed", ui.feedUrl.ifBlank { "Optional backup list" }) { onFeed(ui.feedUrl) }
            LightText(
                text = "Your session cookie stays on this phone, encrypted. It is never logged.",
                variant = LightTextVariant.Detail,
                modifier = Modifier.padding(top = 1f.gridUnitsAsDp()),
            )
        }
        LightBottomBar(items = listOf(LightBarButton.Text(text = "SIGN OUT", onClick = onSignOut)))
    }
}

@Composable
private fun backButton(onClick: () -> Unit) = LightBarButton.LightIcon(
    icon = LightIcons.BACK,
    onClick = onClick,
    contentDescription = "Back",
)

@Composable
private fun settingsButton(onClick: () -> Unit) = LightBarButton.LightIcon(
    icon = LightIcons.SETTINGS,
    onClick = onClick,
    contentDescription = "Settings",
)