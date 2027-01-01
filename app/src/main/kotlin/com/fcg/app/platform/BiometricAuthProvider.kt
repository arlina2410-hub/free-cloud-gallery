package com.fcg.app.platform

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import com.fcg.core.security.AuthAttemptResult
import com.fcg.core.security.LocalAuthProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Pure mapping from Android platform BiometricPrompt outcomes to FCG's fail-closed auth result.
 * Kept separately testable so no weak/negative result can ever be treated as success.
 */
object BiometricAuthMapping {
    // android.hardware.biometrics.BiometricPrompt constants (stable platform values).
    const val ERROR_HW_UNAVAILABLE = 1
    const val ERROR_UNABLE_TO_PROCESS = 2
    const val ERROR_TIMEOUT = 3
    const val ERROR_NO_SPACE = 4
    const val ERROR_CANCELED = 5
    const val ERROR_LOCKOUT = 7
    const val ERROR_VENDOR = 8
    const val ERROR_LOCKOUT_PERMANENT = 9
    const val ERROR_USER_CANCELED = 10
    const val ERROR_NO_BIOMETRICS = 11
    const val ERROR_HW_NOT_PRESENT = 12
    const val ERROR_NEGATIVE_BUTTON = 13
    const val ERROR_NOT_ACTIVE = 14
    const val ERROR_SECURITY_UPDATE_REQUIRED = 15

    fun mapErrorCode(errorCode: Int): AuthAttemptResult = when (errorCode) {
        ERROR_CANCELED,
        ERROR_USER_CANCELED,
        ERROR_NEGATIVE_BUTTON,
        ERROR_TIMEOUT,
        -> AuthAttemptResult.Cancelled

        ERROR_LOCKOUT,
        ERROR_LOCKOUT_PERMANENT,
        -> AuthAttemptResult.Failed

        else -> AuthAttemptResult.Unavailable
    }
}

/**
 * Platform local authentication using strong biometrics or the device credential (PIN/pattern/
 * password) on API 29+. No weak biometric class, app-level PIN fallback or custom credential store
 * is used. If the host Activity or a secure lock screen is unavailable, it fails closed with
 * [AuthAttemptResult.Unavailable].
 */
class BiometricPromptLocalAuthProvider(
    private val activityProvider: () -> Activity?,
) : LocalAuthProvider {
    override suspend fun authenticate(): AuthAttemptResult = withContext(Dispatchers.Main.immediate) {
        val activity = activityProvider() ?: return@withContext AuthAttemptResult.Unavailable
        if (activity.isFinishing || activity.isDestroyed) return@withContext AuthAttemptResult.Unavailable
        val keyguard = activity.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (keyguard == null || !keyguard.isDeviceSecure) {
            return@withContext AuthAttemptResult.Unavailable
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            !BiometricCapabilityApi30.canAuthenticate(activity)
        ) {
            return@withContext AuthAttemptResult.Unavailable
        }
        suspendCancellableCoroutine<AuthAttemptResult> { continuation ->
            val cancellation = CancellationSignal()
            val prompt = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    BiometricCapabilityApi30.buildPrompt(activity)
                } else {
                    @Suppress("DEPRECATION")
                    BiometricPrompt.Builder(activity)
                        .setTitle("Unlock Backup Gallery")
                        .setSubtitle("Use your device screen lock to view confirmed backups")
                        .setDeviceCredentialAllowed(true)
                        .build()
                }
            } catch (_: Exception) {
                if (continuation.isActive) continuation.resume(AuthAttemptResult.Unavailable)
                return@suspendCancellableCoroutine
            }
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    if (continuation.isActive) continuation.resume(AuthAttemptResult.Success)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    if (continuation.isActive) {
                        continuation.resume(BiometricAuthMapping.mapErrorCode(errorCode))
                    }
                }

                override fun onAuthenticationFailed() {
                    // A single non-matching attempt: BiometricPrompt keeps the prompt open.
                    // Never resume success; the OS/user controls retry or cancel.
                }
            }
            continuation.invokeOnCancellation {
                runCatching { cancellation.cancel() }
            }
            try {
                prompt.authenticate(cancellation, activity.mainExecutor, callback)
            } catch (_: Exception) {
                if (continuation.isActive) continuation.resume(AuthAttemptResult.Unavailable)
            }
        }
    }
}

/** API 30+ authenticator policy isolated so older devices never resolve these references. */
private object BiometricCapabilityApi30 {
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    fun canAuthenticate(activity: Activity): Boolean {
        val manager = activity.getSystemService(Context.BIOMETRIC_SERVICE) as? BiometricManager
            ?: return false
        return manager.canAuthenticate(allowedAuthenticators()) == BiometricManager.BIOMETRIC_SUCCESS
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    fun buildPrompt(activity: Activity): BiometricPrompt =
        BiometricPrompt.Builder(activity)
            .setTitle("Unlock Backup Gallery")
            .setSubtitle("Use your device screen lock to view confirmed backups")
            .setAllowedAuthenticators(allowedAuthenticators())
            .build()

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun allowedAuthenticators(): Int =
        BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
}
