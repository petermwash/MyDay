package com.nyoike.myday

import android.view.WindowManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nyoike.myday.access.*
import org.junit.*
import org.junit.runner.RunWith

/** Exercise the production privacy boundary with deterministic challenges on an isolated app instance. */
@RunWith(AndroidJUnit4::class)
class AppLockTest {
    /** Keep the test independent of any data, enrollment or screen lock on the device. */
    @get:Rule(order = 0)
    val storage = PlannerFileRule()

    /** Register the Compose test root before launching the Activity manually. */
    @get:Rule(order = 1)
    val screen = createEmptyComposeRule()

    /** Only the instrumentation and Robolectric applications support an injectable response. */
    private val app: PlannerTestApplication
        get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PlannerTestApplication

    /** Clear any test-specific challenge even if an assertion interrupts an interaction. */
    @After
    fun resetChallenge() {
        app.challengeHandler = null
    }

    /** A cancelled prompt exposes no private controls. Credential success opens Day until the next pause. */
    @Test
    fun cancellationFallbackAndRelock() {
        app.challengeHandler = { challenge, reply ->
            reply(challenge, if (challenge == Challenge.Credential) Verification.Verified else Verification.Rejected)
        }
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            activity.onActivity {
                Assert.assertTrue(it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            }
            screen.onNodeWithTag("privacy-screen").assertExists()
            screen.onNodeWithText("Business").assertDoesNotExist()
            screen.onNodeWithText("Use screen lock").performScrollTo().performClick()
            screen.onNodeWithContentDescription("Add plan").performClick()
            screen.onNodeWithTag("title").performTextReplacement("Private draft")
            activity.moveToState(Lifecycle.State.CREATED)
            activity.moveToState(Lifecycle.State.RESUMED)
            screen.onNodeWithTag("privacy-screen").assertExists()
            screen.onNodeWithTag("title").assertDoesNotExist()
            screen.onNodeWithText("Private draft").assertDoesNotExist()
            screen.onNodeWithText("Use screen lock").performScrollTo().performClick()
            screen.onNodeWithTag("title").assertTextContains("Private draft")
        }
    }

    /** Even after recreation, a phone without a secure screen lock offers setup and no access to personal data. */
    @Test
    fun noCredentialRequiresSettings() {
        app.challengeHandler = { challenge, reply -> reply(challenge, Verification.Setup) }
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            activity.recreate()
            screen.onNodeWithText("Open security settings").performScrollTo().assertHasClickAction()
            screen.onNodeWithText("Use screen lock").assertDoesNotExist()
            screen.onNodeWithContentDescription("Add plan").assertDoesNotExist()
        }
    }
}
