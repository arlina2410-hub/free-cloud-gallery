package com.fcg.app.platform

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fcg.core.security.AuthAttemptResult
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BiometricAuthMappingTest {
    @Test
    fun userCancellationAndTimeoutMapToCancelledOnly() {
        val cancelledCodes = listOf(
            BiometricAuthMapping.ERROR_CANCELED,
            BiometricAuthMapping.ERROR_USER_CANCELED,
            BiometricAuthMapping.ERROR_NEGATIVE_BUTTON,
            BiometricAuthMapping.ERROR_TIMEOUT,
        )
        for (code in cancelledCodes) {
            assertThat(BiometricAuthMapping.mapErrorCode(code)).isEqualTo(AuthAttemptResult.Cancelled)
        }
    }

    @Test
    fun lockoutCodesMapToFailedAndNeverSuccess() {
        assertThat(BiometricAuthMapping.mapErrorCode(BiometricAuthMapping.ERROR_LOCKOUT))
            .isEqualTo(AuthAttemptResult.Failed)
        assertThat(BiometricAuthMapping.mapErrorCode(BiometricAuthMapping.ERROR_LOCKOUT_PERMANENT))
            .isEqualTo(AuthAttemptResult.Failed)
    }

    @Test
    fun allOtherPlatformErrorsFailClosedAsUnavailable() {
        val unavailableCodes = listOf(
            BiometricAuthMapping.ERROR_HW_UNAVAILABLE,
            BiometricAuthMapping.ERROR_UNABLE_TO_PROCESS,
            BiometricAuthMapping.ERROR_NO_SPACE,
            BiometricAuthMapping.ERROR_VENDOR,
            BiometricAuthMapping.ERROR_NO_BIOMETRICS,
            BiometricAuthMapping.ERROR_HW_NOT_PRESENT,
            BiometricAuthMapping.ERROR_NOT_ACTIVE,
            BiometricAuthMapping.ERROR_SECURITY_UPDATE_REQUIRED,
            0,
            -1,
            99,
        )
        for (code in unavailableCodes) {
            assertThat(BiometricAuthMapping.mapErrorCode(code)).isEqualTo(AuthAttemptResult.Unavailable)
        }
        val allMapped = (unavailableCodes + listOf(
            BiometricAuthMapping.ERROR_CANCELED,
            BiometricAuthMapping.ERROR_USER_CANCELED,
            BiometricAuthMapping.ERROR_NEGATIVE_BUTTON,
            BiometricAuthMapping.ERROR_TIMEOUT,
            BiometricAuthMapping.ERROR_LOCKOUT,
            BiometricAuthMapping.ERROR_LOCKOUT_PERMANENT,
        )).map { BiometricAuthMapping.mapErrorCode(it) }
        // No error code path ever produces Success.
        assertThat(allMapped).doesNotContain(AuthAttemptResult.Success)
    }

    @Test
    fun providerWithoutHostActivityFailsClosedAsUnavailable() = runBlocking {
        val provider = BiometricPromptLocalAuthProvider { null }
        assertThat(provider.authenticate()).isEqualTo(AuthAttemptResult.Unavailable)
    }
}
