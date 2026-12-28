package com.nyoike.myday.access

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel

/**
 * Android verifies every challenge. The screen never receives biometric data or a device secret.
 * A system credential Activity may stop the caller on older devices, so its callback is distinct.
 */
internal enum class Challenge {
    /** Prefer a strong enrolled biometric and always offer a path to the device credential. */
    Biometric,
    /** Ask Android to verify its own PIN, pattern or password directly. */
    Credential,
}

/** Terminal platform outcomes. Only [Verified] can grant access. */
internal enum class Verification {
    /** Android completed a registered challenge successfully. */
    Verified,
    /** The request ended without verification, including cancellation and lockout. */
    Rejected,
    /** A legacy biometric prompt's negative button requested a separate keyguard challenge. */
    UseCredential,
    /** The device has no secure lock. Opening settings cannot itself unlock the app. */
    Setup,
    /** A system service or secure Activity could not be reached. */
    Unavailable,
}

/** Activity-bound launcher injected by the application. Implementations deliver one terminal result per request. */
internal fun interface DeviceAuthenticator {
    /** Show the requested system UI, or report a closed failure if Android cannot launch it. */
    fun launch(challenge: Challenge)
}

/** Public-facing state of the lock screen. Only [Open] permits a private composition. */
internal enum class Access {
    /** Fresh start or an expired foreground session. Automatically prompt once on resume. */
    Locked,
    /** An Android biometric or combined prompt owns verification. */
    Prompt,
    /** The user asked for the phone's screen lock, possibly in an external Activity. */
    Credential,
    /** No credential exists. Wait for the user to configure one and verify it. */
    Setup,
    /** The prompt closed. Require an explicit retry to avoid a cancellation loop. */
    Retry,
    /** The device could not complete the request. No cached access is allowed. */
    Unavailable,
    /** A successful verification for this foreground session only. */
    Open,
}

/**
 * Owns the whole-app lock independently of Day, Habits and Business. All events run on
 * the main thread. Never store a grant in a Bundle, SavedStateHandle, preferences or Room.
 * Rotation can reattach a pending system prompt. A fresh process always starts locked.
 * The Activity supplies a launcher per call so this ViewModel never retains a window.
 */
internal class AccessViewModel : ViewModel() {
    /** The only authorization decision read by the host. Initial and error states are private by default. */
    var state by mutableStateOf(Access.Locked)
        private set

    /** Android may return a keyguard result between onStart and onResume. Delay showing data until resume. */
    private var resumed by mutableStateOf(false)

    /** Require both a verified challenge and a resumed owner, including when returning from keyguard. */
    val visible: Boolean get() = state == Access.Open && resumed

    /** Keep a failed Settings launch recoverable even on devices without a security-settings Activity. */
    fun settingsUnavailable() {
        if (state == Access.Setup) state = Access.Unavailable
    }

    /** Show one prompt when opening or coming back from security settings. User cancellation is sticky. */
    fun resume(authenticator: DeviceAuthenticator) {
        resumed = true
        if (state == Access.Locked || state == Access.Setup) request(authenticator)
    }

    /** Revoke a grant before the Activity loses the foreground, including a trip to the file picker. */
    fun pause() {
        resumed = false
        if (state == Access.Open) state = Access.Locked
    }

    /**
     * Ignore a late biometric result after leaving My Day. Rotation keeps the AndroidX prompt,
     * and explicit keyguard confirmation on older phones temporarily stops this Activity.
     */
    fun stop(changingConfiguration: Boolean) {
        if (changingConfiguration) return
        if (state == Access.Prompt) state = Access.Retry
        if (state == Access.Open) state = Access.Locked
    }

    /** Mark the active challenge before launching. Synchronous failures and rapid repeat taps are safe. */
    fun request(authenticator: DeviceAuthenticator, challenge: Challenge = Challenge.Biometric) {
        if (!resumed || state == Access.Open || state == Access.Prompt || state == Access.Credential) return
        state = if (challenge == Challenge.Biometric) Access.Prompt else Access.Credential
        authenticator.launch(challenge)
    }

    /**
     * Accept only a response to the active kind of challenge. A fallback selection is a request
     * for another verification. A failed fingerprint attempt inside an ongoing prompt is handled
     * by Android and never calls this terminal callback.
     */
    fun result(source: Challenge, result: Verification, authenticator: DeviceAuthenticator) {
        val expected = if (source == Challenge.Biometric) Access.Prompt else Access.Credential
        if (state != expected) return
        state = when (result) {
            Verification.Verified -> if (resumed || source == Challenge.Credential) Access.Open else Access.Retry
            Verification.Setup -> Access.Setup
            Verification.Unavailable -> Access.Unavailable
            Verification.UseCredential, Verification.Rejected -> Access.Retry
        }
        if (result == Verification.UseCredential && source == Challenge.Biometric) {
            request(authenticator, Challenge.Credential)
        }
    }
}
