package com.nyoike.myday

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.activity.ComponentActivity
import androidx.core.view.drawToBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.nyoike.myday.day.*
import com.nyoike.myday.day.model.*
import com.nyoike.myday.habits.*
import com.nyoike.myday.habits.model.*
import com.nyoike.myday.business.*
import com.nyoike.myday.business.model.*
import com.nyoike.myday.ui.theme.MyDayTheme
import java.io.File
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Native Android rendering checks for deterministic planner states. No personal data
 * is read. PNGs are written under the local test build for comparing theme and layout
 * changes without starting a device or introducing fixtures into the release APK.
 */
@RunWith(RobolectricTestRunner::class)
class DayRenderingTest {
    /** Owns the Compose clock, advancing any springs before requesting a settled frame. */
    @get:Rule
    val screen = createAndroidComposeRule<ComponentActivity>()

    /** Provides the same local instant and leap-day selection in every rendering. */
    private val now = LocalDateTime.of(2028, 2, 29, 10, 9, 34)

    /** Three distinct bands include an interval crossing noon and an untimed task. */
    private val entries = listOf(
        PlanItem("walk", now.toLocalDate(), "Walk", activity = ActivitySlot(
            LocalTime.of(6, 0), LocalTime.of(7, 30), false, Track.Rest)),
        PlanItem("design", now.toLocalDate(), "Design", "Sketch the morning layout", ActivitySlot(
            LocalTime.of(8, 0), LocalTime.of(10, 0), false, Track.Focus)),
        PlanItem("call", now.toLocalDate(), "Review", activity = ActivitySlot(
            LocalTime.of(10, 30), LocalTime.of(12, 15), false, Track.Collaboration)),
        PlanItem("task", now.toLocalDate(), "Make a shopping list"),
    )

    /**
     * Captures the real Compose tree after layout, rejecting blank images. The file name
     * [name] is a fixed test label. A failed write fails the test instead of yielding
     * an invalid artifact for review.
     */
    private fun capture(name: String) {
        // Draw synchronously into the native bitmap. A simulated window has no physical
        // display compositor to respond to the frame-commit callback used by PixelCopy.
        val bitmap = screen.runOnIdle { screen.activity.window.decorView.drawToBitmap() }
        val base = bitmap.getPixel(0, 0)
        assertTrue("Blank render for $name", (0 until bitmap.height step 5).any { y ->
            (0 until bitmap.width step 5).any { x -> bitmap.getPixel(x, y) != base }
        })
        val directory = File("build/reports/day").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    /**
     * Renders both themes and taps the eight-to-ten arc at nine o'clock. The full details
     * confirm that a physical pointer and the accessible card identify the same record.
     */
    @Test
    fun clockTracksAndDetails() {
        val state = mutableStateOf(DayUiState(items = entries))
        val dark = mutableStateOf(false)
        val time = mutableStateOf(now)
        screen.setContent {
            MyDayTheme(dark.value) {
                DayScreen(state.value, dark.value, time,
                    show = { state.value = state.value.copy(surface = it) },
                    chooseDate = {}, today = {}, setDark = { dark.value = it },
                    setMorning = { state.value = state.value.copy(morning = it) },
                    openEditor = { _, _, _ -> },
                    select = { id, _ -> state.value = state.value.copy(selectedId = id, surface = DaySurface.Details) },
                    toggle = {},
                )
            }
        }
        capture("clock-light")
        screen.onNodeWithContentDescription("Use dark theme").performClick()
        capture("clock-dark")
        screen.onNodeWithTag("schedule", useUnmergedTree = true).performTouchInput {
            click(androidx.compose.ui.geometry.Offset(width * 0.128f, height / 2f))
        }
        screen.onNodeWithText("Sketch the morning layout").assertExists()
        capture("details-dark")
        screen.onNodeWithText("Calendar ↑").performClick()
        screen.onNodeWithText("Make a shopping list").assertExists()
        capture("calendar-dark")
    }

    /** Verifies the exposed groups and actionable footer on the full-size light activity form. */
    @Test
    fun activityControlsAreVisible() {
        val draft = entries.first().toDraft()
        screen.setContent {
            MyDayTheme(false) {
                EditorSheet(EditorState(draft), emptyList(), false, remember { List(4) { Animatable(1f) } },
                    {}, {}, {}, Modifier.fillMaxWidth())
            }
        }
        screen.onNodeWithTag("ribbon").assertIsDisplayed()
        screen.onNodeWithTag("save").assertIsDisplayed()
        capture("editor-light")
    }

    /** With doubled text, a narrow phone must still allow scrolling to the last editable control. */
    @Test
    @Config(qualifiers = "w320dp-h740dp-normal-mdpi", fontScale = 2f)
    fun largeTextTaskEditorCanScroll() {
        val draft = entries.last().toDraft().copy(hasDue = true)
        screen.setContent {
            MyDayTheme(true) {
                EditorSheet(EditorState(draft), emptyList(), true, remember { List(4) { Animatable(1f) } },
                    {}, {}, {}, Modifier.fillMaxWidth())
            }
        }
        screen.onNodeWithTag("Due").performScrollTo().assertIsDisplayed()
        screen.onNodeWithTag("save").assertIsDisplayed()
        capture("task-large-text")
    }

    /**
     * The editor keeps a valid draft on a failed write. The retry control must remain
     * reachable at double text size and become unavailable while the request is pending.
     */
    @Test
    @Config(qualifiers = "w320dp-h740dp-normal-mdpi", fontScale = 2f)
    fun failedSaveExposesOneAccessibleRetry() {
        val draft = entries.last().toDraft()
        val state = mutableStateOf(EditorState(draft, saveFailed = true))
        screen.setContent {
            MyDayTheme(true) {
                EditorSheet(state.value, emptyList(), true, remember { List(4) { Animatable(1f) } },
                    {}, {}, { state.value = state.value.copy(saving = true, saveFailed = false) },
                    Modifier.fillMaxWidth())
            }
        }
        screen.onNodeWithText("Couldn’t save", substring = true).assertIsDisplayed()
        screen.onNodeWithTag("title").assertTextContains(draft.title)
        capture("retry-large-text")
        screen.onNodeWithText("Retry save").assertIsDisplayed().performClick()
        screen.onNodeWithTag("save").assertIsNotEnabled()
    }

    /**
     * Interrupts the flip, then completes a second change. The last destination wins and
     * only the crossing interval remains on the PM side. The frozen local time is unchanged.
     */
    @Test
    fun interruptedFlipUsesTheLastDestination() {
        val state = mutableStateOf(DayUiState(items = entries))
        val time = mutableStateOf(now)
        var reversals = 0
        screen.setContent {
            // Drive the second command from the same frame clock as the flip. Waiting for
            // fourteen frames interrupts the turn after its 150 ms lead-in on the test clock.
            LaunchedEffect(state.value.morning) {
                if (state.value.morning == false && reversals == 0) {
                    repeat(14) { withFrameNanos { } }
                    reversals++
                    state.value = state.value.copy(morning = true)
                }
            }
            MyDayTheme(false) {
                DayScreen(state.value, false, time, {}, {}, {}, {},
                    setMorning = { state.value = state.value.copy(morning = it) },
                    openEditor = { _, _, _ -> }, select = { _, _ -> }, toggle = {})
            }
        }
        screen.onNodeWithText("AM").performClick()
        screen.runOnIdle { assertTrue(reversals == 1 && state.value.morning == true) }
        screen.onNodeWithContentDescription("Rest, Walk", substring = true, useUnmergedTree = true).assertExists()
        screen.onNodeWithText("AM").performClick()
        screen.onNodeWithText("PM").assertIsDisplayed()
        screen.onNodeWithTag("live-hands", useUnmergedTree = true).assertDoesNotExist()
        capture("opposite-pm")
        screen.onNodeWithContentDescription("Rest, Walk", substring = true, useUnmergedTree = true).assertDoesNotExist()
        screen.onNodeWithContentDescription("Collaboration, Review", useUnmergedTree = true).assertExists()
        screen.onNodeWithContentDescription("Day details, 10:09", substring = true).assertIsDisplayed()
        screen.runOnIdle { time.value = now.withHour(12) }
        screen.onNodeWithTag("live-hands", useUnmergedTree = true).assertExists()
        screen.onNodeWithText("PM").performClick()
        screen.onNodeWithTag("live-hands", useUnmergedTree = true).assertDoesNotExist()
        screen.runOnIdle { time.value = now.plusDays(1).withHour(0) }
        screen.onNodeWithTag("live-hands", useUnmergedTree = true).assertExists()
    }

    /** On a tablet, the inset clock and the selected row must occupy separate horizontal regions. */
    @Test
    @Config(qualifiers = "w900dp-h720dp-normal-land-mdpi")
    fun wideDetailsKeepTheSelectedRowBesideTheClock() {
        val state = DayUiState(items = entries, selectedId = "design", surface = DaySurface.Details)
        val time = mutableStateOf(now)
        screen.setContent {
            MyDayTheme(false) {
                DayScreen(state, false, time, {}, {}, {}, {}, {}, { _, _, _ -> }, { _, _ -> }, {})
            }
        }
        val clock = screen.onNodeWithContentDescription("Close details,", substring = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val title = screen.onNodeWithText("Design").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(clock.right < title.left)
        capture("wide-details")
    }

    /** The compact schedule editor keeps source identity visible and disables a no-op move. */
    @Test
    fun focusedMoveOffersDatesAndIndependentTimes() {
        val source = entries[1]
        val state = mutableStateOf(EditorState(source.toDraft(), mode = EditorMode.Reschedule, original = source))
        screen.setContent {
            MyDayTheme(false) {
                EditorSheet(state.value, emptyList(), false, remember { List(4) { Animatable(1f) } },
                    { transform -> state.value = state.value.copy(draft = transform(state.value.draft)) },
                    {}, {}, Modifier.fillMaxWidth())
            }
        }
        screen.onNodeWithTag("save").assertIsNotEnabled()
        screen.onNodeWithText("+7 days").performClick()
        screen.onNodeWithTag("save").assertIsEnabled()
        screen.onNodeWithTag("Start").assertExists()
        screen.onNodeWithTag("End").assertExists()
        screen.onNodeWithTag("title").assertDoesNotExist()
        capture("reschedule-light")
    }

    /** The dark editor offers both occurrences for a deadline and resolves the warning on selection. */
    @Test
    fun repeatedDeadlineShowsAccessibleChoices() {
        val input = entries.last().toDraft().copy(
            date = java.time.LocalDate.of(2026, 11, 1), start = LocalTime.of(1, 20),
            hasDue = true, zoneId = "America/New_York",
        )
        val draft = mutableStateOf(input)
        screen.setContent {
            MyDayTheme(true) {
                EditorSheet(EditorState(input, draft.value), emptyList(), true,
                    remember { List(4) { Animatable(1f) } },
                    { transform -> draft.value = transform(draft.value) }, {}, {}, Modifier.fillMaxWidth())
            }
        }
        screen.onNodeWithText("Choose which", substring = true).assertExists()
        screen.onNodeWithText("Due · second · UTC-05:00").performScrollTo().performClick()
        screen.onNodeWithText("Choose which", substring = true).assertDoesNotExist()
        screen.onNodeWithText("Due · second · UTC-05:00").assertIsSelected()
        capture("repeated-time-dark")
    }

    /** Enlarged text and a long title must leave Undo and the card's menu reachable together. */
    @Test
    @Config(qualifiers = "w320dp-h740dp-normal-mdpi", fontScale = 2f)
    fun agendaActionsRemainReachableAtDoubleTextSize() {
        val item = entries.last()
        val notice = DayNotice("Plan completed", PlanChange(item.copy(done = true), item))
        screen.setContent {
            MyDayTheme(true) {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    AgendaPanel(DayUiState(items = listOf(item.copy(done = true))), item.date,
                        "Day’s flow", true, { _, _ -> }, {}, {}, Modifier.weight(1f).fillMaxWidth())
                    DayNoticeBar(notice, false) { _, _ -> }
                }
            }
        }
        screen.onNodeWithContentDescription("More actions for ${item.title}").performScrollTo().assertIsDisplayed()
        screen.onNodeWithText("Undo").assertIsDisplayed()
        capture("undo-large-text")
    }

    /** Inert commands let deterministic snapshots exercise production views without application data. */
    private val habitActions = HabitActions({ _, _ -> }, { _, _ -> }, { _, _ -> }, {})

    /** Renders the shared check-in card on the list, its history, the dial and the calendar. */
    @Test
    fun habitDestinationsShareProgress() {
        val today = now.toLocalDate()
        val rule = HabitRule(today.minusDays(18), "Morning walk", target = 20, unit = "minutes")
        val walk = Habit("walk", listOf(rule), (0L..18L).filter { it != 9L }.associate {
            today.minusDays(it) to when (it) {
                0L -> CheckIn(12)
                12L -> CheckIn(5)
                15L -> CheckIn(null, excused = true)
                else -> CheckIn(20)
            }
        })
        val limit = Habit("soda", listOf(rule.copy(name = "Sugary drinks", goal = Goal.Break,
            target = 0, unit = "cups")), mapOf(today to CheckIn(0, true)))
        val habits = listOf(walk, limit)
        val state = mutableStateOf(HabitsState(today, habits, habits.associate { it.id to it.streaks(today) },
            open = true))
        val dark = mutableStateOf(false)
        val time = mutableStateOf(now)
        val surface = mutableStateOf(DaySurface.Clock)
        screen.setContent {
            MyDayTheme(dark.value) {
                val snapshot = state.value
                if (snapshot.open) {
                    HabitsScreen(snapshot, today, dark.value, habitActions, {}, {}, { dark.value = it })
                } else {
                    DayScreen(DayUiState(surface = surface.value), dark.value, time, { surface.value = it },
                        {}, {}, {}, {}, { _, _, _ -> }, { _, _ -> }, {},
                        habitShortcut = { HabitShortcut(snapshot, today, dark.value) {} },
                        dailyHabits = { DailyHabits(snapshot, it, dark.value, habitActions) })
                }
            }
        }
        screen.onNodeWithText("1 of 2 goals met").assertIsDisplayed()
        capture("habits-light")
        screen.onNodeWithContentDescription("Use dark theme").performClick()
        capture("habits-dark")
        screen.runOnIdle { state.value = state.value.copy(detail = walk.id) }
        screen.onNodeWithText("Current  8").assertIsDisplayed()
        capture("habit-history")
        screen.runOnIdle { state.value = state.value.copy(open = false) }
        screen.onNodeWithText("Habits").assertIsDisplayed()
        capture("habit-dial")
        screen.onNodeWithText("Calendar ↑").performClick()
        screen.onNodeWithText("Morning walk").assertIsDisplayed()
        capture("habit-day")
    }

    /** The zero limit, optional unit and weekday controls share the plan editor's four stages. */
    @Test
    fun habitSheetShowsTargetAndDates() {
        val draft = HabitDraft("h", now.toLocalDate(), "Sugary drinks", Goal.Break, "0", "cups")
        screen.setContent {
            MyDayTheme(false) {
                HabitSheet(HabitEditorState(draft), remember { List(4) { Animatable(1f) } }, {}, {}, {},
                    Modifier.fillMaxWidth())
            }
        }
        screen.onNodeWithTag("save-habit").assertIsDisplayed()
        screen.onNodeWithTag("habit-target").assertTextContains("0")
        capture("habit-editor")
    }

    /** A doubled font on a narrow device must keep the separate limit and occurrence actions reachable. */
    @Test
    @Config(qualifiers = "w320dp-h740dp-normal-mdpi", fontScale = 2f)
    fun breakControlsWrapAtLargeText() {
        val date = now.toLocalDate()
        val habit = Habit("limit", listOf(HabitRule(date, "Sugary drinks", Goal.Break, 0)), emptyMap())
        screen.setContent {
            MyDayTheme(true) {
                HabitsScreen(HabitsState(date, listOf(habit), open = true), date, true, habitActions, {}, {}, {})
            }
        }
        screen.onNodeWithContentDescription("Stayed within limit for Sugary drinks").performScrollTo().assertIsDisplayed()
        screen.onNodeWithContentDescription("Log one for Sugary drinks").performScrollTo().assertIsDisplayed()
        screen.onNodeWithContentDescription("Adjust Sugary drinks").performScrollTo().assertIsDisplayed()
        capture("habit-large")
    }

    /** Fixed service example with an unpaid client, one cash expense and a due date. */
    private fun businessState(): BusinessState {
        val date = now.toLocalDate()
        val book = Ledger(SetupDraft(id = "b").profile(), listOf(
            Entry("service", date, EntryType.Income, 500_000, "Website maintenance", cash = 300_000,
                party = "Kipepeo Studio", due = date.plusDays(5)),
            Entry("cost", date, EntryType.Expense, 120_000, "Travel and supplies"),
        ))
        return BusinessState(open = true, today = date, ledger = book, report = book.report(date))
    }

    /** Captures the actual production shortcut and both appearances, then drills into a real receivable. */
    @Test
    fun businessDashboardAndDebts() {
        val original = businessState()
        val state = mutableStateOf(original)
        val open = mutableStateOf(false)
        val dark = mutableStateOf(false)
        val time = mutableStateOf(now)
        screen.setContent {
            MyDayTheme(dark.value) {
                if (!open.value) {
                    DayScreen(DayUiState(), false, time, {}, {}, {}, {}, {}, { _, _, _ -> }, { _, _ -> }, {},
                        habitShortcut = { HabitShortcut(HabitsState(original.today), original.today, false) {} },
                        businessShortcut = { BusinessShortcut { open.value = true } })
                } else BusinessScreen(state.value, dark.value, BusinessActions(page = { page, filter ->
                    state.value = state.value.copy(page = page, filter = filter)
                })) { dark.value = it }
            }
        }
        screen.onNodeWithText("Business").assertIsDisplayed()
        screen.onNodeWithText("KES", substring = true).assertDoesNotExist()
        capture("business-shortcut")
        screen.onNodeWithText("Business").performClick()
        screen.onNodeWithText("KES 3,800.00").assertIsDisplayed()
        screen.onNodeWithText("KES 1,800.00").assertIsDisplayed()
        capture("business-light")
        screen.onNodeWithContentDescription("Use dark theme").performClick()
        capture("business-dark")
        screen.onNodeWithText("Owed to me").performScrollTo().performClick()
        screen.onNodeWithText("Collect payment").performScrollTo().assertIsDisplayed()
        capture("business-debts")
    }

    /** Shows an allocated bill using the same staged fields as a real service business. */
    @Test
    fun monthExpenseEditor() {
        val date = now.toLocalDate()
        val draft = BusinessDraft("rent", date, EntryType.Expense, "29000", "Office rent", "Rent").spread(true)
        screen.setContent {
            MyDayTheme(false) {
                EntrySheet(SetupDraft(id = "b").profile(), BusinessEditorState(draft),
                    remember { List(4) { Animatable(1f) } }, false, {}, {}, {}, Modifier.fillMaxWidth())
            }
        }
        screen.onNodeWithText("29 days · KES 1,000.00 per day").performScrollTo().assertIsDisplayed()
        screen.onNodeWithTag("post-entry").assertIsDisplayed()
        capture("business-rent")
    }

    /** Large text must leave the journal scrollable with a reachable, independent submit action. */
    @Test
    @Config(qualifiers = "w320dp-h740dp-normal-mdpi", fontScale = 2f)
    fun businessLargeText() {
        val state = businessState()
        screen.setContent { MyDayTheme(true) { BusinessScreen(state, true, BusinessActions()) {} } }
        screen.onNodeWithText("KES 3,800.00").performScrollTo().assertIsDisplayed()
        screen.onNodeWithText("+ Entry").assertIsDisplayed()
        capture("business-large")
        screen.onNodeWithText("Owed to me").performScrollTo().assertIsDisplayed()
    }

    /** The prior and selected months have comparable recorded days and a real cost allocation. */
    private fun monthState(): BusinessState {
        val today = now.toLocalDate()
        val period = java.time.YearMonth.from(today)
        val earlier = period.minusMonths(1).atDay(1)
        val book = Ledger(SetupDraft(id = "monthly").profile(), listOf(
            Entry("old", earlier, EntryType.Income, 4_200_000, "Design"),
            Entry("service", period.atDay(2), EntryType.Income, 1_450_000, "Consulting", cash = 450_000,
                party = "Client", due = period.atDay(12)),
            Entry("early", period.atDay(8), EntryType.Income, 1_100_000, "Support"),
            Entry("mid", period.atDay(11), EntryType.Income, 1_200_000, "Setup"),
            Entry("followup", period.atDay(25), EntryType.Income, 680_000, "Consulting"),
            Entry("last", period.atDay(27), EntryType.Income, 570_000, "Maintenance"),
            Entry("cost", period.atDay(1), EntryType.Expense, 580_000, "Office", "Rent",
                coversFrom = period.atDay(1), coversTo = today),
            Entry("service2", period.atDay(17), EntryType.Income, 1_250_000, "Coaching"),
            Entry("travel", period.atDay(20), EntryType.Expense, 170_000, "Bus fare", "Transport"),
        ))
        return BusinessState(open = true, today = today, ledger = book, report = book.report(today),
            page = BusinessPage.Month, month = book.monthView(period, today))
    }

    /** Captures the result in both themes and checks the scroll path into cost and overdue information. */
    @Test
    fun monthDashboardAndCostBreakdown() {
        val dark = mutableStateOf(false)
        val state = monthState()
        screen.setContent { MyDayTheme(dark.value) {
            BusinessScreen(state, dark.value, BusinessActions()) { dark.value = it }
        } }
        screen.onNodeWithTag("month-result").assertTextContains("KES 55,000.00")
        capture("month-light")
        screen.onNodeWithContentDescription("Use dark theme").performClick()
        capture("month-dark")
        screen.onNodeWithText("Cost breakdown").performScrollTo().assertIsDisplayed()
        screen.onNodeWithText("Transport").performScrollTo().assertIsDisplayed()
        capture("month-costs")
        screen.onNodeWithText("Overdue to me · KES 10,000.00").performScrollTo().assertIsDisplayed()
    }

    /** At twice the default text scale the report and file controls still have a reachable scroll path. */
    @Test
    @Config(qualifiers = "w320dp-h740dp-normal-mdpi", fontScale = 2f)
    fun monthlyLargeText() {
        val state = monthState()
        screen.setContent { MyDayTheme(true) { BusinessScreen(state, true, BusinessActions()) {} } }
        screen.onNodeWithTag("month-result").performScrollTo().assertIsDisplayed()
        capture("month-large")
        screen.onNodeWithText("Save text report").performScrollTo().assertIsDisplayed()
        screen.onNodeWithText("Review and close").assertDoesNotExist()
    }

    /** Deterministic loan card containing both interest and the full payment on a leap date. */
    private fun commitmentState(): BusinessState {
        val period = java.time.YearMonth.from(now)
        val profile = SetupDraft(name = "Studio").profile()
        val terms = CostDraft(true, period, label = "Equipment", amount = "10000",
            rate = "12", months = "4", payment = "3000").plan(profile)
        val empty = Ledger(profile, plans = listOf(terms))
        val ledger = empty.copy(entries = empty.missingBills(now.toLocalDate()))
        return BusinessState(open = true, today = now.toLocalDate(), ledger = ledger, profiles = listOf(profile),
            page = BusinessPage.Costs, targets = ledger.installments(period), report = ledger.report(now.toLocalDate()))
    }

    /** Check primary controls for a usable hit area and inspect the card in both original palettes. */
    @Test
    fun scheduledPaymentHasNamedActionsAndFullSizeTargets() {
        val state = commitmentState()
        val dark = mutableStateOf(false)
        screen.setContent { MyDayTheme(dark.value) {
            BusinessScreen(state, dark.value, BusinessActions()) { dark.value = it }
        } }
        screen.onNodeWithTag("switch-business").assertHasClickAction().assertHeightIsAtLeast(48.dp)
        screen.onNodeWithText("Add rent").assertHasClickAction().assertHeightIsAtLeast(48.dp)
        screen.onNodeWithText("Add loan").assertHasClickAction().assertHeightIsAtLeast(48.dp)
        capture("commitments")
        screen.onNodeWithContentDescription("Use dark theme").performClick()
        val payment = "Pay installment for Equipment"
        screen.onNodeWithTag("business-scroll").performScrollToNode(hasContentDescription(payment))
        screen.onNodeWithContentDescription(payment).assertHasClickAction().assertHeightIsAtLeast(48.dp)
        capture("commitments-dark")
        screen.onNodeWithContentDescription(payment).performClick()
        screen.onNodeWithText("Confirm payment").assertHasClickAction()
        screen.onNodeWithText("Cancel").performClick()
    }

    /** Verify scroll reachability at the narrowest tested width and twice the normal font scale. */
    @Test
    @Config(qualifiers = "w320dp-h740dp-normal-mdpi", fontScale = 2f)
    fun accessibleCommitmentControls() {
        val state = commitmentState()
        screen.setContent { MyDayTheme(false) { BusinessScreen(state, false, BusinessActions()) {} } }
        screen.onNodeWithTag("business-scroll").performScrollToNode(hasText("Add loan"))
        screen.onNodeWithText("Add loan").performScrollTo().assertIsDisplayed()
        screen.onNodeWithTag("business-scroll").performScrollToNode(hasContentDescription("Pay installment for Equipment"))
        screen.onNodeWithContentDescription("Pay installment for Equipment").performScrollTo().assertIsDisplayed()
        capture("commitments-large")
    }

    /** Require at least 4.5 to 1 contrast for ordinary readable text on both primary and secondary surfaces. */
    @Test
    fun materialTextContrast() {
        val night = mutableStateOf(false)
        val checked = mutableSetOf<Boolean>()
        screen.setContent {
            MyDayTheme(night.value) {
                val colors = MaterialTheme.colorScheme
                val dark = night.value
                SideEffect {
                    for ((text, background) in listOf(colors.onSurface to colors.surface,
                        colors.onSurfaceVariant to colors.surface, colors.onBackground to colors.background,
                        colors.onSurfaceVariant to colors.background, colors.primary to colors.surface,
                        colors.primary to colors.background, colors.onPrimary to colors.primary,
                        colors.error to colors.surface)) {
                        val a = text.luminance()
                        val b = background.luminance()
                        val ratio = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
                        assertTrue("Contrast $ratio for $text over $background", ratio >= 4.5f)
                    }
                    checked += dark
                }
            }
        }
        screen.runOnIdle { night.value = true }
        screen.runOnIdle { assertTrue(checked.size == 2) }
    }
}
