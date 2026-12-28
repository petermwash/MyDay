package com.nyoike.myday

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies the installed APK, visible Day surface and restoration of selection across
 * activity recreation. Tests drive semantic buttons instead of device-specific pixels.
 */
@RunWith(AndroidJUnit4::class)
class LauncherTest {
    /** Starts a new file before the launcher so tests never see or modify personal data. */
    @get:Rule(order = 0)
    val storage = PlannerFileRule()

    /** Starts the registered Android launcher and waits for the initial composition. */
    @get:Rule(order = 1)
    val screen = createAndroidComposeRule<MainActivity>()

    /** Prevents changes to the application ID or launcher from silently breaking installation. */
    @Test
    fun launcherResolvesToMyDay() {
        val activity = screen.activity
        assertEquals("com.nyoike.myday", activity.packageName)
        assertEquals(
            activity.componentName,
            activity.packageManager.getLaunchIntentForPackage(activity.packageName)?.component,
        )
    }

    /** The clock and week dock remain usable after toggling the half-day and rotating. */
    @Test
    fun daySurvivesRecreation() {
        val before = if (java.time.LocalTime.now().hour < 12) "AM" else "PM"
        val after = if (before == "AM") "PM" else "AM"
        screen.onNodeWithText(before).performClick()
        screen.activityRule.scenario.recreate()
        screen.onNodeWithText(after).assertIsDisplayed()
        screen.onNodeWithText("Calendar ↑").performClick()
        screen.onNodeWithText("Done").assertIsDisplayed().performClick()
        screen.onNodeWithContentDescription("Day details,", substring = true).assertIsDisplayed()
    }

    /** The theme action always announces the opposite appearance after a change. */
    @Test
    fun themeActionReverses() {
        val night = screen.activity.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val action = if (night) "Use light theme" else "Use dark theme"
        val reverse = if (night) "Use dark theme" else "Use light theme"
        screen.onNodeWithContentDescription(action).performClick()
        screen.onNodeWithContentDescription(reverse).assertIsDisplayed()
    }
}
