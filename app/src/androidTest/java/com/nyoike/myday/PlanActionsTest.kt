package com.nyoike.myday

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises card actions against a disposable Room file in the actual Compose launcher. */
@RunWith(AndroidJUnit4::class)
class PlanActionsTest {
    /** Install the isolated file before the Activity obtains its two ViewModels. */
    @get:Rule(order = 0)
    val storage = PlannerFileRule()

    /** Drives both the main Compose root and the menu and dialog windows. */
    @get:Rule(order = 1)
    val screen = createAndroidComposeRule<MainActivity>()

    /** Waits for observable database work and animations without any fixed sleep. */
    private fun awaitText(label: String) {
        screen.waitUntil(10_000) { screen.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    /** Adds one anytime task to today's agenda and waits for its committed card. */
    private fun createTask() {
        screen.onNodeWithContentDescription("Add plan").performClick()
        screen.onNodeWithText("Task").performClick()
        screen.onNodeWithTag("title").performTextInput("Invoice")
        screen.onNodeWithTag("save").performClick()
        awaitText("Anytime")
        // The committed agenda may already be visible behind the editor's reverse slide.
        screen.waitUntil(10_000) { screen.onAllNodesWithTag("title").fetchSemanticsNodes().isEmpty() }
        screen.waitForIdle()
    }

    /**
     * Activate the menu using its accessible action. Wait for the popup's separate
     * window to publish its nodes before tapping the requested item on the device.
     */
    private fun action(label: String) {
        screen.onNodeWithContentDescription("More actions for Invoice").performScrollTo()
            .assertIsDisplayed().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        awaitText(label)
        screen.onNodeWithText(label).assertIsDisplayed().performClick()
    }

    /** Cancellation keeps the card. Confirmation removes the record and undo restores its identity. */
    @Test
    fun confirmDeleteAndRestoreAfterRotation() {
        createTask()
        action("Delete")
        screen.onNodeWithText("Cancel").performClick()
        action("Delete")
        screen.onNodeWithText("Delete task?").assertIsDisplayed()
        screen.onNodeWithText("Delete").performClick()
        awaitText("No plans yet")
        screen.activityRule.scenario.recreate()
        screen.onNodeWithText("Undo").performClick()
        awaitText("Invoice")
        screen.onNodeWithContentDescription("Complete Invoice").assertIsOff()
        screen.onNodeWithText("Undo").assertDoesNotExist()
    }

    /** Duplicate through the calendar, edit the new title and verify independent completion. */
    @Test
    fun duplicateCompletedPlanInCalendar() {
        createTask()
        screen.onNodeWithContentDescription("Complete Invoice").performClick()
        awaitText("1 of 1 complete")
        screen.onNodeWithText("Undo").performClick()
        awaitText("0 of 1 complete")
        screen.onNodeWithContentDescription("Complete Invoice").performClick()
        awaitText("1 of 1 complete")
        screen.onNodeWithText("Calendar ↑").performScrollTo().performClick()
        action("Duplicate")
        screen.onNodeWithText("Duplicate plan").assertExists()
        screen.onNodeWithTag("title").performTextReplacement("Second invoice")
        screen.onNodeWithText("Add copy").performClick()
        awaitText("1 of 2 complete")
        screen.onNodeWithContentDescription("Complete Second invoice").assertIsOff()
        screen.onNodeWithContentDescription("Complete Invoice").assertIsOn()
    }

    /** A move changes the selected date. Undo restores both the row and the selected date. */
    @Test
    fun rescheduleUnfinishedTaskAndUndo() {
        val today = LocalDate.now()
        createTask()
        action("Reschedule")
        screen.onNodeWithText("Reschedule plan").assertIsNotEnabled()
        screen.onNodeWithText("Tomorrow").performClick()
        screen.onNodeWithText("Reschedule plan").performClick()
        awaitText("Plan rescheduled")
        screen.onNodeWithContentDescription(today.plusDays(1).toString()).assertIsSelected()
        screen.onNodeWithText("Undo").performClick()
        screen.waitUntil(10_000) { screen.onAllNodesWithText("Undo").fetchSemanticsNodes().isEmpty() }
        screen.onNodeWithContentDescription(today.toString()).assertIsSelected()
        awaitText("Invoice")
        screen.onNodeWithText("Calendar ↑").performScrollTo().performClick()
        screen.onNodeWithContentDescription(today.plusDays(1).toString()).performClick()
        awaitText("No plans yet")
    }
}
