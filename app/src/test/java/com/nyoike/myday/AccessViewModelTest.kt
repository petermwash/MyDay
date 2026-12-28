package com.nyoike.myday

import com.nyoike.myday.access.*
import org.junit.Assert.*
import org.junit.Test

/** Check lock policy independently of sensors, biometrics, device PINs and Room data. */
class AccessViewModelTest {
    /** A test-scoped controller never receives a saved state or a persistent grant. */
    private val lock = AccessViewModel()

    /** Count attempts to distinguish one foreground prompt from a cancellation loop. */
    private val prompts = mutableListOf<Challenge>()

    /** Record the system request but withhold a reply until the test supplies one. */
    private val system = DeviceAuthenticator { prompts += it }

    /** User cancellation stays private until an explicit retry. A second tap cannot overlap prompts. */
    @Test
    fun cancellationAndFreshLaunch() {
        assertFalse(lock.visible)
        lock.resume(system)
        lock.request(system)
        assertEquals(listOf(Challenge.Biometric), prompts)
        lock.result(Challenge.Biometric, Verification.Rejected, system)
        lock.pause()
        lock.resume(system)
        assertEquals(1, prompts.size)
        assertFalse(lock.visible)
        lock.request(system)
        lock.result(Challenge.Biometric, Verification.Verified, system)
        assertTrue(lock.visible)
        assertFalse(AccessViewModel().visible)
        lock.pause()
        assertFalse(lock.visible)
        lock.resume(system)
        assertEquals(3, prompts.size)
        assertFalse(lock.visible)
    }

    /** Selecting fallback is insufficient. Require Android's separate confirmation and the foreground. */
    @Test
    fun keyguardReturnsBeforeResume() {
        lock.resume(system)
        lock.result(Challenge.Biometric, Verification.UseCredential, system)
        assertEquals(listOf(Challenge.Biometric, Challenge.Credential), prompts)
        lock.pause()
        lock.stop(false)
        lock.result(Challenge.Biometric, Verification.Verified, system)
        assertEquals(Access.Credential, lock.state)
        lock.result(Challenge.Credential, Verification.Verified, system)
        assertFalse(lock.visible)
        lock.resume(system)
        assertTrue(lock.visible)
        assertEquals(2, prompts.size)
    }

    /** Leaving an active prompt invalidates a delayed success. Rotation must not duplicate an active prompt. */
    @Test
    fun rotationAndBackground() {
        lock.resume(system)
        lock.pause()
        lock.stop(true)
        lock.resume(system)
        assertEquals(1, prompts.size)
        lock.pause()
        lock.stop(false)
        lock.result(Challenge.Biometric, Verification.Verified, system)
        lock.resume(system)
        assertFalse(lock.visible)
        lock.request(system, Challenge.Credential)
        lock.result(Challenge.Credential, Verification.Rejected, system)
        assertFalse(lock.visible)
    }

    /** Security settings and unavailable hardware must never produce an implicit grant. */
    @Test
    fun setupRequiresNewVerification() {
        lock.resume(system)
        lock.result(Challenge.Biometric, Verification.Setup, system)
        assertEquals(Access.Setup, lock.state)
        lock.pause()
        lock.resume(system)
        assertEquals(2, prompts.size)
        lock.result(Challenge.Biometric, Verification.Unavailable, system)
        assertFalse(lock.visible)
        assertEquals(Access.Unavailable, lock.state)
    }
}
