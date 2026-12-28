package com.nyoike.myday.access

import android.app.Activity
import android.app.KeyguardManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.AuthenticationRequest
import androidx.biometric.AuthenticationRequest.Biometric
import androidx.biometric.AuthenticationResult
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.registerForAuthenticationResult
import com.nyoike.myday.R

/**
 * Adapts AndroidX authentication and the pre-Android 11 credential Activity to one
 * fail-closed contract. Register the launchers once before onStart, in the same order
 * on recreation. Android owns all enrolled identities, comparison, lockout and secrets.
 *
 * @property activity Owner of the system prompt and its Activity Result registry.
 * @param initial Challenge awaiting a result after configuration change.
 * @property deliver Main-thread callback to the retained lock controller.
 */
internal class AndroidAuthenticator(
    private val activity: ComponentActivity,
    initial: Challenge,
    private val deliver: (Challenge, Verification) -> Unit,
) : DeviceAuthenticator {
    /** AndroidX rebinds a running system dialog on rotation. A negative button never counts as success. */
    private val prompt = activity.registerForAuthenticationResult { result ->
        val outcome = when (result) {
            is AuthenticationResult.Success -> Verification.Verified
            is AuthenticationResult.CustomFallbackSelected -> Verification.UseCredential
            is AuthenticationResult.Error -> Verification.Rejected
        }
        deliver(current, outcome)
    }

    /** A legacy credential Activity is external. Its result must match an outstanding credential request. */
    private val legacy = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        deliver(Challenge.Credential, if (it.resultCode == Activity.RESULT_OK) Verification.Verified else Verification.Rejected)
    }

    /** Reattach the correct callback kind when a credential-only system prompt survives recreation. */
    private var current = initial

    /**
     * On API 30+ Android handles Class 3 and screen-lock fallback in one prompt.
     * On API 26–29 a separate credential confirmation avoids accepting a weaker biometric.
     * Missing hardware, enrollment or a locked sensor must never bypass verification.
     */
    override fun launch(challenge: Challenge) {
        current = challenge
        try {
            val keyguard = activity.getSystemService(KeyguardManager::class.java)
            if (keyguard == null || !keyguard.isDeviceSecure) {
                deliver(challenge, if (keyguard == null) Verification.Unavailable else Verification.Setup)
                return
            }
            val title = activity.getString(R.string.unlock_title)
            val subtitle = activity.getString(R.string.unlock_subtitle)
            if (challenge == Challenge.Credential) {
                if (Build.VERSION.SDK_INT >= 30) {
                    prompt.launch(AuthenticationRequest.credentialRequest(title) { setSubtitle(subtitle) })
                } else {
                    @Suppress("DEPRECATION")
                    val intent = keyguard.createConfirmDeviceCredentialIntent(title, subtitle)
                    if (intent != null) legacy.launch(intent) else deliver(challenge, Verification.Unavailable)
                }
                return
            }
            val fallback = if (Build.VERSION.SDK_INT >= 30) {
                Biometric.Fallback.DeviceCredential
            } else {
                val available = BiometricManager.from(activity).canAuthenticate(BIOMETRIC_STRONG)
                if (available != BiometricManager.BIOMETRIC_SUCCESS && available != BiometricManager.BIOMETRIC_STATUS_UNKNOWN) {
                    deliver(challenge, Verification.UseCredential)
                    return
                }
                Biometric.Fallback.CustomOption(activity.getString(R.string.use_screen_lock))
            }
            prompt.launch(AuthenticationRequest.biometricRequest(title, fallback) {
                setMinStrength(Biometric.Strength.Class3())
                setSubtitle(subtitle)
                setIsConfirmationRequired(true)
            })
        } catch (_: RuntimeException) {
            // Some device builds advertise a credential provider that cannot actually be started.
            deliver(challenge, Verification.Unavailable)
        }
    }
}
