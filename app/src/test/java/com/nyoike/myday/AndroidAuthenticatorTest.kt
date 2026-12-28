package com.nyoike.myday

import android.app.KeyguardManager
import androidx.activity.ComponentActivity
import com.nyoike.myday.access.AndroidAuthenticator
import com.nyoike.myday.access.Challenge
import com.nyoike.myday.access.Verification
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Verify the production AndroidX registration and the no-credential path independently of the UI fake. */
@RunWith(RobolectricTestRunner::class)
class AndroidAuthenticatorTest {
    /**
     * A launch on a device without a secure screen lock must require setup for both routes.
     * The production authenticator registers before the Activity starts on both ends of the SDK range.
     */
    @Test
    @Config(sdk = [26, 36])
    fun noSecureLockNeverVerifies() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).create()
        val host = controller.get()
        val outcomes = mutableListOf<Pair<Challenge, Verification>>()
        val authenticator = AndroidAuthenticator(host, Challenge.Biometric) { challenge, outcome ->
            outcomes += challenge to outcome
        }
        controller.start().resume()
        try {
            shadowOf(host.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(false)
            Challenge.entries.forEach(authenticator::launch)
            assertEquals(Challenge.entries.map { it to Verification.Setup }, outcomes)
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
