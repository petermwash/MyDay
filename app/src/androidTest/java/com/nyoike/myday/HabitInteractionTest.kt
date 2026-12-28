package com.nyoike.myday

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies real Day and Habits navigation with a fresh database and the production ViewModels. */
@RunWith(AndroidJUnit4::class)
class HabitInteractionTest {
    /** Replaces both production repositories before the first launch. */
    @get:Rule(order = 0)
    val storage = PlannerFileRule()

    /** Owns Compose synchronization while the test closes and recreates the Activity and pool. */
    @get:Rule(order = 1)
    val screen = createEmptyComposeRule()

    /** Waits for a specific committed state instead of assuming Compose idleness implies Room idleness. */
    private fun awaitText(label: String) {
        screen.waitUntil(15_000) { screen.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        screen.waitForIdle()
    }

    /** Opens Day's shortcut even while the first Room subscription is still starting. */
    private fun openTracker() {
        screen.onNodeWithText("Habits").performClick()
        awaitText("+ Habit")
    }

    /** Scrolls an action into the visible part of the agenda or sheet before activating it. */
    private fun act(label: String) {
        screen.onNodeWithContentDescription(label).performScrollTo().performClick()
    }

    /** Creates [name] with the appropriate default minimum or zero maximum and awaits its first card. */
    private fun create(name: String, limit: Boolean = false) {
        screen.onNodeWithText("+ Habit").performClick()
        screen.onNodeWithTag("habit-name").performTextInput(name)
        if (limit) screen.onNodeWithText("Break or reduce").performClick()
        screen.onNodeWithTag("save-habit").performClick()
        awaitText("Unlogged")
        screen.waitUntil(10_000) { screen.onAllNodesWithTag("habit-name").fetchSemanticsNodes().isEmpty() }
    }

    /** A confirmed zero is revised by a later occurrence in Day, survives restart, and can be corrected. */
    @Test
    fun breakGoalFromDaySurvivesRestartAndCorrection() {
        ActivityScenario.launch(MainActivity::class.java).use {
            openTracker()
            create("Soda", limit = true)
            act("Stayed within limit for Soda")
            awaitText("1 of 1 goals met")
            screen.onNodeWithText("‹ Day").performClick()
            screen.onNodeWithContentDescription("Day details,", substring = true).performClick()
            act("Log one for Soda")
            awaitText("Missed")
        }
        storage.reopen()
        ActivityScenario.launch(MainActivity::class.java).use {
            screen.onNodeWithText("Calendar ↑").performClick()
            awaitText("Missed")
            act("Adjust Soda")
            screen.onNodeWithTag("habit-count").performTextReplacement("0")
            screen.onNodeWithText("Save total").performClick()
            awaitText("In progress")
            act("Stayed within limit for Soda")
            awaitText("Met  ·  1 in a row")
            act("History for Soda")
            awaitText("Current  1")
            screen.onNodeWithText("Best  1").assertExists()
            screen.onNodeWithText("‹ Habits").performClick()
            awaitText("1 of 1 goals met")
        }
    }

    /** Check-in on the shared Day agenda, excuse and restore it, then inspect another date on both surfaces. */
    @Test
    fun sharedDateAndBuildCheckInAcrossDestinations() {
        val today = LocalDate.now()
        val next = today.plusDays(1)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openTracker()
            create("Read")
            screen.onNodeWithText("‹ Day").performClick()
            screen.onNodeWithText("Calendar ↑").performClick()
            act("Done for Read")
            awaitText("Met  ·  1 in a row")
            openTracker()
            act("Adjust Read")
            screen.onNodeWithText("Excuse this day").performClick()
            awaitText("Excused")
            screen.onNodeWithText("Remove excuse").performScrollTo().performClick()
            awaitText("1 of 1 goals met")
            act("History for Read")
            scenario.recreate()
            awaitText("Current  1")
            if (next.month != today.month) act("Next month")
            act("History $next")
            awaitText("Upcoming")
            screen.onNodeWithContentDescription("Done for Read").assertDoesNotExist()
            screen.onNodeWithText("‹ Habits").performClick()
            screen.onNodeWithText("‹ Day").performClick()
            screen.onNodeWithContentDescription(next.toString()).assertIsSelected()
            screen.onNodeWithText("Upcoming").assertExists()
        }
    }

    /** A missing past check-in breaks the run. Correcting it from history updates Day immediately. */
    @Test
    fun backfillYesterdayAndClearFromDay() {
        val today = LocalDate.now()
        val yesterday = today.minusDays(1)
        ActivityScenario.launch(MainActivity::class.java).use {
            screen.onNodeWithText("Calendar ↑").performClick()
            screen.onNodeWithContentDescription(yesterday.toString()).performClick()
            screen.onNodeWithContentDescription(yesterday.toString()).assertIsSelected()
            openTracker()
            create("Walk")
            screen.onNodeWithText("Today").performClick()
            act("Done for Walk")
            awaitText("1 of 1 goals met")
            act("History for Walk")
            awaitText("Current  1")
            if (yesterday.month != today.month) act("Previous month")
            act("History $yesterday")
            act("Done for Walk")
            awaitText("Current  2")
            screen.onNodeWithText("‹ Habits").performClick()
            screen.onNodeWithText("‹ Day").performClick()
            screen.onNodeWithContentDescription("Day details,", substring = true).performClick()
            awaitText("Met  ·  2 in a row")
            act("Adjust Walk")
            screen.onNodeWithText("Clear check-in").performClick()
            // Yesterday is unknown again. Today's independently confirmed run is still shown.
            awaitText("Unlogged  ·  1 in a row")
            act("History for Walk")
            awaitText("Current  1")
            screen.onNodeWithText("Best  1").assertExists()
        }
    }

    /** Editing the latest definition is reversible. Archived cards retain accessible history. */
    @Test
    fun archiveAndRestoreThroughScheduleEditor() {
        ActivityScenario.launch(MainActivity::class.java).use {
            openTracker()
            create("Stretch")
            act("History for Stretch")
            screen.onNodeWithText("Edit habit").performClick()
            screen.onNodeWithText("Archived").performScrollTo().performClick()
            screen.onNodeWithTag("save-habit").performClick()
            screen.waitUntil(10_000) { screen.onAllNodesWithTag("habit-name").fetchSemanticsNodes().isEmpty() }
            awaitText("Archived")
            screen.onNodeWithText("‹ Habits").performClick()
            screen.onNodeWithText("Archived (1)").performClick()
            act("History for Stretch")
            screen.onNodeWithText("Edit habit").performClick()
            screen.onNodeWithText("Active").performScrollTo().performClick()
            screen.onNodeWithTag("save-habit").performClick()
            awaitText("Unlogged")
            act("Done for Stretch")
            awaitText("Current  1")
        }
    }
}
