package com.nyoike.myday

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nyoike.myday.business.model.*
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Drives the real launcher and a disposable file. No personal or demonstration ledger is opened. */
@RunWith(AndroidJUnit4::class)
class BusinessInteractionTest {
    /** Supplies a fresh file and repositories before the first Activity starts. */
    @get:Rule(order = 0)
    val storage = PlannerFileRule()

    /** Maintains the Compose environment across separate Activity and connection lifetimes. */
    @get:Rule(order = 1)
    val screen = createEmptyComposeRule()

    /** Waits for observable commits including the recomputed report, independently of animation idleness. */
    private fun await(label: String) {
        screen.waitUntil(15_000) { screen.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        screen.waitForIdle()
    }

    /** Confirms the requested service and currency defaults on a genuinely empty database. */
    private fun setup() {
        screen.onNodeWithText("Business").performClick()
        await("Start ledger")
        screen.onNodeWithTag("business-currency").assertTextContains("KES")
        screen.onNodeWithTag("business-zone").assertTextContains("Africa/Nairobi")
        screen.onNodeWithText("Services only").assertIsSelected()
        screen.onNodeWithText("Start ledger").performScrollTo().performClick()
        await("No entries")
    }

    /** Opens the common service entry, fills its value and description and leaves the form open. */
    private fun enter(amount: String, description: String) {
        screen.onNodeWithText("+ Entry").performClick()
        screen.onNodeWithTag("entry-amount").performTextReplacement(amount)
        screen.onNodeWithTag("entry-note").performTextReplacement(description)
    }

    /**
     * Wait for the acknowledged save and the retained sheet's reverse exit. The
     * correction path also exercises the accessibility click action as the IME
     * reopens and the removed validation message changes the button's position.
     */
    private fun post(accessible: Boolean = false) {
        val button = screen.onNodeWithTag("post-entry").assertIsEnabled()
        if (accessible) button.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        else button.performClick()
        screen.waitUntil(15_000) { screen.onAllNodesWithTag("post-entry").fetchSemanticsNodes().isEmpty() }
        screen.waitForIdle()
    }

    /**
     * Confirms the worked example, reopens a brand-new Room connection, collects a
     * balance, and verifies that cash changed while estimated daily profit stayed fixed.
     */
    @Test
    fun serviceExpenseAndCollectionAfterRestart() {
        ActivityScenario.launch(MainActivity::class.java).use {
            setup()
            enter("5000", "Website service")
            screen.onNodeWithText("Partly received or unpaid").performScrollTo().performClick()
            screen.onNodeWithTag("entry-cash").performScrollTo().performTextReplacement("3000")
            screen.onNodeWithTag("entry-party").performScrollTo().performTextInput("Taylor")
            post()
            await("Profit")
            enter("1200", "Transport")
            screen.onNodeWithText("Expense").performClick()
            post()
            await("KES 3,800.00")
            screen.onNodeWithText("KES 1,800.00").assertExists()
            screen.onNodeWithText("KES 2,000.00").assertExists()
            screen.onNodeWithText("‹ Day").performClick()
            screen.onNodeWithText("KES", substring = true).assertDoesNotExist()
        }
        storage.reopen()
        ActivityScenario.launch(MainActivity::class.java).use {
            screen.onNodeWithText("Business").performClick()
            await("KES 3,800.00")
            screen.onNodeWithText("Debts").performClick()
            screen.onNodeWithContentDescription("Collect payment for Taylor").performScrollTo().performClick()
            screen.onNodeWithTag("entry-amount").assertTextContains("2000.00")
            screen.onNodeWithTag("entry-amount").performTextReplacement("2100")
            screen.onNodeWithTag("post-entry").performClick()
            await("Payment exceeds the outstanding balance.")
            screen.onNodeWithTag("entry-amount").performTextReplacement("2000")
            screen.onNodeWithTag("entry-amount").assertTextContains("2000")
            screen.onNodeWithText("Payment exceeds the outstanding balance.").assertDoesNotExist()
            post(accessible = true)
            await("KES 5,000.00")
            screen.onAllNodesWithText("KES 3,800.00").assertCountEquals(2)
            screen.onNodeWithText("Debts").performClick()
            await("No outstanding balances.")
        }
    }

    /** A previously selected planner date cannot move a business posting or its independent daily report. */
    @Test
    fun allocatedExpenseIndependentDateAndRotation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            screen.onNodeWithText("Calendar ↑").performClick()
            val tomorrow = java.time.LocalDate.now().plusDays(1).toString()
            screen.onNodeWithContentDescription(tomorrow).performClick()
            screen.onNodeWithContentDescription(tomorrow).assertIsSelected()
            setup()
            enter("31000", "Rent")
            screen.onNodeWithText("Expense").performClick()
            screen.onNodeWithText("Spread across days").performScrollTo().performClick()
            scenario.recreate()
            screen.onNodeWithTag("entry-note").assertTextContains("Rent")
            screen.onNodeWithText("Spread across days").assertIsSelected()
            post()
            await("Loss")
            screen.onNodeWithText("KES 31,000.00").assertExists()
            screen.onNodeWithContentDescription("Next business day").performClick()
            await("Future date · Read only")
            screen.onNodeWithText("Future date · Read only").assertIsNotEnabled()
            screen.onNodeWithText("‹ Day").performClick()
            screen.onNodeWithContentDescription(tomorrow).assertIsSelected()
        }
    }

    /** Filtering history finds a recorded sale. Voiding keeps both rows and removes its operating effects. */
    @Test
    fun searchAndVoidRetainTheOriginal() {
        ActivityScenario.launch(MainActivity::class.java).use {
            setup()
            enter("800", "Design")
            post()
            await("Profit")
            screen.onNodeWithText("History").performClick()
            screen.onNodeWithTag("journal-search").performTextReplacement("design")
            screen.onNodeWithContentDescription("Entry Design").performClick()
            screen.onNodeWithText("Void entry").performScrollTo().performClick()
            screen.onNodeWithTag("entry-note").performTextInput("Posted twice")
            post()
            await("No entries")
            screen.onNodeWithText("History").performClick()
            screen.onNodeWithTag("journal-search").performTextClearance()
            screen.onNodeWithText("Voided").assertExists()
            screen.onNodeWithText("Posted twice").assertExists()
        }
    }

    /**
     * Reopens a previous service month, reviews it from the real launcher, confirms
     * retention defaults to keeping all, and reopens it without ever choosing a file.
     * Launch before seeding so devices that suspend background test processes keep
     * the fixture in the foreground. Only the isolated application's store is used.
     */
    @Test
    fun reviewMonthlyReportAndKeepAllByDefault() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PlannerTestApplication
        val profile = SetupDraft().profile()
        val month = YearMonth.now(ZoneId.of(profile.zone)).minusMonths(1)
        val revenue = Entry("job", month.atDay(1), EntryType.Income, 500_000, "Repair")
        val fare = Entry("trip", month.atEndOfMonth(), EntryType.Expense, 120_000, "Fare", "Transport")
        ActivityScenario.launch(MainActivity::class.java).use {
            runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                kotlinx.coroutines.withTimeout(15_000) {
                    app.business.create(profile)
                    app.business.append(profile, revenue)
                    app.business.append(profile, fare)
                }
            }
            // Opening Business must itself catch up this newly populated prior month.
            screen.onNodeWithText("Business").performClick()
            await("Month")
            screen.onNodeWithText("Month").performClick()
            screen.onNodeWithContentDescription("Previous business month").performClick()
            await("Review and close")
            screen.onNodeWithTag("month-result").assertTextContains("KES 3,800.00")
            screen.onNodeWithText("Transport").performScrollTo().assertIsDisplayed()
            screen.onNodeWithText("Review and close").performScrollTo().performClick()
            screen.onNodeWithText("Close month").performClick()
            await("Keep all")
            screen.onNodeWithText("Keep all").performScrollTo().assertIsSelected()
            screen.onNodeWithText("+3 months").performScrollTo().performClick()
            screen.onNodeWithText("This month is protected by your selection.").performScrollTo().assertIsDisplayed()
            screen.onNodeWithText("Current only").performScrollTo().performClick()
            screen.onNodeWithText("Choose backup for cleanup").performScrollTo().assertIsDisplayed()
            screen.onNodeWithText("Reopen month").performScrollTo().performClick()
            screen.onNodeWithText("Confirm reopening").performClick()
            await("Month reopened")
            val saved = runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                kotlinx.coroutines.withTimeout(15_000) { requireNotNull(app.business.observe().first()) }
            }
            org.junit.Assert.assertEquals(listOf(revenue, fare), saved.entries)
            org.junit.Assert.assertFalse(saved.months.single().closed)
        }
    }

    /**
     * Navigate through semantic controls, confirm a rent charge, create a separate
     * service business and switch back after Activity recreation. Check the selected
     * business never exposes the other's cost on the daily surface.
     */
    @Test
    fun rentAndSelectionSurviveSwitchAndRecreation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            setup()
            screen.onNodeWithText("Rent & loans").performClick()
            await("Add rent")
            screen.onNodeWithText("Add rent").performScrollTo().performClick()
            screen.onNodeWithTag("cost-name").performTextReplacement("Workshop")
            screen.onNodeWithTag("cost-amount").performTextReplacement("31000")
            screen.onNodeWithTag("cost-confirm").performScrollTo().performClick()
            await("Save schedule")
            screen.onNodeWithTag("cost-confirm").performScrollTo().performClick()
            await("Schedule saved")
            screen.onNodeWithText("Dismiss").performClick()
            screen.onNodeWithTag("switch-business").performClick()
            screen.onNodeWithText("Add business").performScrollTo().performClick()
            await("Start ledger")
            screen.onNodeWithTag("business-name").performTextReplacement("Studio")
            screen.onNodeWithText("Start ledger").performScrollTo().performClick()
            await("No entries")
            scenario.recreate()
            await("Studio")
            screen.onNodeWithText("Loss").assertDoesNotExist()
            screen.onNodeWithTag("switch-business").performClick()
            screen.onNodeWithText("My business").performClick()
            await("Loss")
            screen.onNodeWithTag("switch-business").assertTextContains("My business")
        }
    }

    /** Confirm spoken labels, two-step review, draft restoration and a real two-leg settlement in the UI. */
    @Test
    fun loanEditorRetainsFieldsAndConfirmsPayment() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            setup()
            screen.onNodeWithText("Rent & loans").performClick()
            await("Add loan")
            screen.onNodeWithText("Add loan").performScrollTo().performClick()
            screen.onNodeWithTag("cost-name").performTextReplacement("Tools")
            screen.onNodeWithTag("cost-amount").performTextReplacement("10000")
            screen.onNodeWithTag("cost-rate").performScrollTo().performTextReplacement("12")
            screen.onNodeWithTag("cost-months").performScrollTo().performTextReplacement("4")
            screen.onNodeWithTag("cost-payment").performScrollTo().performTextReplacement("3000")
            scenario.recreate()
            await("Existing loan")
            screen.onNodeWithTag("cost-name").assertTextContains("Tools")
            screen.onNodeWithTag("cost-confirm").performScrollTo().performClick()
            await("First interest bill")
            screen.onNodeWithText("KES 100.00").assertExists()
            screen.onNodeWithTag("cost-confirm").performScrollTo().performClick()
            await("Schedule saved")
            screen.onNodeWithText("Dismiss").performClick()
            screen.onNodeWithContentDescription("Pay installment for Tools").performScrollTo().performClick()
            screen.onNodeWithText("Confirm payment").performClick()
            await("Payment recorded")
            screen.onNodeWithText("Dismiss").performClick()
            screen.onNodeWithText("This month’s target is met.").performScrollTo().assertIsDisplayed()
        }
    }
}
