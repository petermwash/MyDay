package com.nyoike.myday

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the real Day activity, both ViewModels and the modal window through semantics.
 * The same checks run with Robolectric on the host and AndroidJUnitRunner on a device.
 */
@RunWith(AndroidJUnit4::class)
class PlannerInteractionTest {
    /** Starts a new file before the launcher so tests never see or modify personal data. */
    @get:Rule(order = 0)
    val storage = PlannerFileRule()

    /** Launches an empty planner per test and advances Compose's motion clock between assertions. */
    @get:Rule(order = 1)
    val screen = createAndroidComposeRule<MainActivity>()

    /**
     * Set the title through the field's text semantics without focusing the keyboard.
     * Task and track selection still use real taps, so the target must stay stationary
     * between the device measuring its bounds and dispatching the touch.
     */
    private fun startDraft(title: String) {
        screen.onNodeWithContentDescription("Add plan").performClick()
        val field = screen.onNodeWithTag("title")
        field.performTextReplacement(title)
        field.assertTextContains(title)
    }

    /** Tap the visible radio button and verify the mode before checking its dependent controls. */
    private fun chooseTask() {
        screen.onNodeWithText("Task").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
        screen.onNodeWithTag("ribbon").assertDoesNotExist()
    }

    /** Confirms a real save, preserving the editor exit animation in the test path. */
    private fun submit() {
        screen.onNodeWithTag("save").performClick()
        screen.waitUntil(10_000) { screen.onAllNodesWithTag("title").fetchSemanticsNodes().isEmpty() }
        screen.onNodeWithTag("title").assertDoesNotExist()
    }

    /**
     * Opens the carousel, pins tomorrow and creates an activity from its empty agenda.
     * The arc, details and calendar must see one immutable item, including after editing
     * its title without changing the size of the list.
     */
    @Test
    fun carouselActivityAppearsAcrossAllSurfaces() {
        val date = LocalDate.now().plusDays(1)
        screen.onNodeWithText("Calendar ↑").performClick()
        screen.onNodeWithTag("carousel").assertIsDisplayed()
        screen.onNodeWithContentDescription(date.toString()).performClick()
        screen.onNodeWithText(date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM"))).assertIsDisplayed()
        startDraft("Sketch")
        screen.onNodeWithContentDescription("Rest").performClick()
        submit()
        screen.onNodeWithContentDescription("Rest, Sketch", useUnmergedTree = true).assertExists()
        screen.onNodeWithContentDescription(date.toString()).assertIsSelected()
        screen.onNodeWithContentDescription("Day details,", substring = true).performClick()
        screen.onNodeWithText("Sketch").assertIsDisplayed()
        screen.onNodeWithContentDescription("Edit Sketch").performClick()
        screen.onNodeWithTag("title").performTextReplacement("New sketch")
        submit()
        screen.onNodeWithContentDescription("Rest, Sketch", useUnmergedTree = true).assertDoesNotExist()
        screen.onNodeWithContentDescription("Rest, New sketch", useUnmergedTree = true).assertExists()
        screen.onNodeWithText("Calendar ↑").performClick()
        screen.onNodeWithText("New sketch").assertIsDisplayed()
        screen.onNodeWithContentDescription("Complete New sketch").performClick()
        screen.waitUntil(10_000) {
            screen.onAllNodesWithText("1 of 1 complete").fetchSemanticsNodes().isNotEmpty()
        }
        screen.onNodeWithText("1 of 1 complete").assertIsDisplayed()
        screen.onNodeWithText("Done").performClick()
        screen.onNodeWithText("Today").performClick()
        screen.onNodeWithContentDescription("Day details,", substring = true).performClick()
        screen.onNodeWithText("No plans yet").assertIsDisplayed()
    }

    /**
     * The task mode omits duration controls, survives recreation and creates one anytime
     * record. Opening the calendar after another recreation must still show that record.
     */
    @Test
    fun anytimeTaskAndDraftSurviveActivityRecreation() {
        screen.onNodeWithContentDescription("Day details,", substring = true).performClick()
        startDraft("Order supplies")
        chooseTask()
        screen.activityRule.scenario.recreate()
        screen.onNodeWithText("Task").assertIsSelected()
        screen.onNodeWithTag("ribbon").assertDoesNotExist()
        screen.onNodeWithTag("title").assertTextContains("Order supplies")
        submit()
        screen.onNodeWithText("Anytime").assertIsDisplayed()
        screen.activityRule.scenario.recreate()
        screen.onNodeWithText("Calendar ↑").performClick()
        screen.onNodeWithText("Order supplies").assertIsDisplayed()
        screen.onNodeWithText("Anytime").assertIsDisplayed()
    }

    /** Blank submissions stay open. A rejected discard keeps the text and a confirmed one saves nothing. */
    @Test
    fun validationAndDiscardRespectTheDraft() {
        screen.onNodeWithContentDescription("Add plan").performClick()
        screen.onNodeWithTag("save").performClick()
        screen.onNodeWithText("Enter a title.").assertIsDisplayed()
        screen.onNodeWithTag("title").performTextInput("Unfinished")
        screen.onNodeWithText("Cancel").performClick()
        screen.onNodeWithText("Keep editing").performClick()
        screen.onNodeWithTag("title").assertTextContains("Unfinished")
        screen.onNodeWithText("Cancel").performClick()
        screen.onNodeWithText("Discard").performClick()
        screen.onNodeWithTag("title").assertDoesNotExist()
        screen.onNodeWithContentDescription("Day details,", substring = true).performClick()
        screen.onNodeWithText("No plans yet").assertIsDisplayed()
    }

    /**
     * Check accessibility progress and a real swipe on the same quarter-hour block.
     * Enter the title afterwards so keyboard insets cannot move the ribbon mid-gesture.
     */
    @Test
    fun movingTheRibbonAcrossMidnightKeepsTheDuration() {
        screen.onNodeWithContentDescription("Add plan").performClick()
        val ribbon = screen.onNodeWithTag("ribbon")
        ribbon.performScrollTo()
        ribbon.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(95f) }
        screen.onNodeWithText("Next day").assertIsOn()
        screen.onNodeWithText("Duration  ·  1 h 30 min").assertExists()
        ribbon.performScrollTo().assertIsDisplayed().performTouchInput { swipeUp() }
        screen.onNodeWithText("Next day").assertIsOff()
        screen.onNodeWithText("Duration  ·  1 h 30 min").assertExists()
        screen.onNodeWithTag("title").performScrollTo().performTextInput("Late work")
        submit()
        screen.onNodeWithContentDescription("Focus, Late work", useUnmergedTree = true).assertExists()
    }

    /**
     * Direct date and minute input remain available without a swipe. Neither picker may
     * dismiss the enclosing editor or silently switch a task back to a timed activity.
     */
    @Test
    fun directPickersAndTaskDeadline() {
        startDraft("Check delivery")
        chooseTask()
        screen.onNodeWithTag("plan-date").performClick()
        screen.onNodeWithText("Set date").performClick()
        screen.onNodeWithText("Due time").performClick()
        screen.onNodeWithTag("Due").performClick()
        screen.onNodeWithText("Set time").performClick()
        submit()
        screen.onNodeWithText("Due ", substring = true).assertIsDisplayed()
        screen.onNodeWithText("Anytime").assertDoesNotExist()
    }

    /** Back restores the dial from both panels, without changing the date chosen by a swipe. */
    @Test
    fun swipeDayAndClosePanelsWithBack() {
        val next = LocalDate.now().plusDays(1)
        screen.onNodeWithContentDescription("Day details,", substring = true).performTouchInput { swipeLeft() }
        screen.onNodeWithContentDescription(next.toString()).assertIsSelected()
        screen.onNodeWithText("Calendar ↑").performClick()
        screen.onNodeWithText("Done").assertIsDisplayed()
        screen.runOnIdle { screen.activity.onBackPressedDispatcher.onBackPressed() }
        screen.onNodeWithContentDescription("Day details,", substring = true).performClick()
        screen.onNodeWithText("No plans yet").assertIsDisplayed()
        screen.runOnIdle { screen.activity.onBackPressedDispatcher.onBackPressed() }
        screen.onNodeWithContentDescription(next.toString()).assertIsSelected()
        screen.onNodeWithText("No plans yet").assertDoesNotExist()
    }
}
