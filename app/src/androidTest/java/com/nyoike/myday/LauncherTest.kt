package com.nyoike.myday

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Verifies that the debug APK contains the expected launcher and draws real Compose content.
 * This catches packaging and startup regressions that a host-side unit test cannot detect.
 */
class LauncherTest {
    /** Starts the actual launcher for each test and waits for Compose to finish drawing. */
    @get:Rule
    val screen = createAndroidComposeRule<MainActivity>()

    /** Checks the installed application ID and resolved launcher against the manifest contract. */
    @Test
    fun launcherResolvesToMyDay() {
        val activity = screen.activity
        assertEquals("com.nyoike.myday", activity.packageName)
        assertEquals(
            activity.componentName,
            activity.packageManager.getLaunchIntentForPackage(activity.packageName)?.component,
        )
    }

    /** The baseline screen must render again after the activity is destroyed and recreated. */
    @Test
    fun starterSurvivesRecreation() {
        screen.onNodeWithText("Hello Android!").assertIsDisplayed()
        screen.activityRule.scenario.recreate()
        screen.onNodeWithText("Hello Android!").assertIsDisplayed()
    }
}
