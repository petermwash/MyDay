package com.nyoike.myday

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.activity.ComponentActivity
import androidx.core.view.drawToBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.nyoike.myday.day.*
import com.nyoike.myday.day.model.*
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
        screen.onNodeWithContentDescription("Rest, Walk", substring = true, useUnmergedTree = true).assertDoesNotExist()
        screen.onNodeWithContentDescription("Collaboration, Review", useUnmergedTree = true).assertExists()
        screen.onNodeWithContentDescription("Day details, 10:09", substring = true).assertIsDisplayed()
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
}
