package com.nyoike.myday

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.nyoike.myday.business.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Exercise the real launcher and Room store on the minimum supported Android runtime. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class MinimumAndroidTest {
    /** Inject an empty database before any launcher controller subscribes. */
    @get:Rule(order = 0)
    val storage = PlannerFileRule()

    /** Compose drives navigation with the same Activity and theme used by the shipped app. */
    @get:Rule(order = 1)
    val screen = createAndroidComposeRule<MainActivity>()

    /** Verify first start, an offline named business and retrieval through the oldest supported Android APIs. */
    @Test
    fun minimumSdkLaunchAndLocalLedger() {
        assertEquals(26, android.os.Build.VERSION.SDK_INT)
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PlannerTestApplication
        val business = SetupDraft(name = "Studio").profile()
        runBlocking(Dispatchers.IO) {
            app.business.create(business)
            assertEquals(business, app.business.observe().first()?.business)
        }
        screen.onNodeWithText("Business").performClick()
        screen.waitUntil(15_000) { screen.onAllNodesWithTag("switch-business").fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithTag("switch-business").assertTextContains("Studio")
        screen.onNodeWithText("Rent & loans").performClick()
        screen.onNodeWithText("Add rent").assertHasClickAction()
    }
}
