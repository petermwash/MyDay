package com.nyoike.myday

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end restart check. No Activity, ViewModel, Room connection or repository instance
 * crosses the restart. Only the file and the date chosen by the test survive between launches.
 */
@RunWith(AndroidJUnit4::class)
class PlannerRestartTest {
    /** Supplies one isolated on-disk file shared only by this scenario's launches. */
    @get:Rule(order = 0)
    val storage = PlannerFileRule()

    /** Keeps the Compose test environment alive while individual Activity owners are destroyed. */
    @get:Rule(order = 1)
    val screen = createEmptyComposeRule()

    /** The selected date is always pinned again after a fresh launch. */
    private val tomorrow = LocalDate.now().plusDays(1).toString()

    /** Selects tomorrow in the carousel without depending on a particular day of the week. */
    private fun selectTomorrow() {
        screen.onNodeWithText("Calendar ↑").performClick()
        screen.onNodeWithContentDescription(tomorrow).performClick()
        screen.waitForIdle()
    }

    /** Waits for the asynchronous transaction and then for the retained exit animation. */
    private fun commit() {
        screen.onNodeWithTag("save").performClick()
        screen.waitUntil(10_000) { screen.onAllNodesWithTag("title").fetchSemanticsNodes().isEmpty() }
    }

    /** Waits for a real database emission, since Compose idleness alone does not await SQLite. */
    private fun awaitText(text: String) {
        screen.waitUntil(10_000) { screen.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText(text).assertExists()
    }

    /**
     * Creates both record types on tomorrow's date, completes the task, relaunches and
     * edits the activity. The third launch confirms the edited title and check mark came
     * from disk. A primed calendar or retained in-memory schedule cannot satisfy this test.
     */
    @Test
    fun tomorrowsClockCalendarAndAgendaSurviveTwoReopens() {
        ActivityScenario.launch(MainActivity::class.java).use {
            selectTomorrow()
            screen.onNodeWithContentDescription("Add plan").performClick()
            screen.onNodeWithTag("title").performTextInput("Collect order")
            commit()
            screen.onNodeWithContentDescription(tomorrow).assertIsSelected()
            screen.onNodeWithContentDescription("Add plan").performClick()
            // Select the mode before the keyboard resizes the sheet and verify the saved item is a task.
            screen.onNodeWithText("Task").performClick().assertIsSelected()
            screen.onNodeWithTag("title").performTextInput("Send receipt")
            commit()
            awaitText("Send receipt")
            awaitText("Anytime")
            screen.onNodeWithContentDescription("Complete Send receipt").performClick()
            awaitText("1 of 2 complete")
        }
        storage.reopen()
        ActivityScenario.launch(MainActivity::class.java).use {
            selectTomorrow()
            awaitText("1 of 2 complete")
            screen.onNodeWithContentDescription("Complete Send receipt").assertIsOn()
            screen.onNodeWithContentDescription("Edit Collect order").performClick()
            screen.onNodeWithTag("title").performTextReplacement("Collect parcel")
            commit()
            screen.onNodeWithContentDescription("Focus, Collect parcel", useUnmergedTree = true).assertExists()
            screen.onNodeWithContentDescription("Focus, Collect order", useUnmergedTree = true).assertDoesNotExist()
        }
        storage.reopen()
        ActivityScenario.launch(MainActivity::class.java).use {
            selectTomorrow()
            awaitText("Collect parcel")
            screen.onNodeWithText("Collect order").assertDoesNotExist()
            screen.onNodeWithContentDescription("Complete Send receipt").assertIsOn()
            screen.onNodeWithText("Done").performClick()
            screen.onNodeWithContentDescription("Day details,", substring = true).performClick()
            awaitText("1 of 2 complete")
        }
    }
}
