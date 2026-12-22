package com.fcg.app.platform

import android.Manifest
import com.fcg.app.snapshot
import com.fcg.core.model.MediaPermissionState
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MediaPermissionsTest {
    @Test
    fun permissionsMatchAndroidVersionWithoutBackgroundOrBroadStorageAccess() {
        assertThat(MediaPermissionRequests.permissionsForSdk(29))
            .containsExactly(Manifest.permission.READ_EXTERNAL_STORAGE)
        assertThat(MediaPermissionRequests.permissionsForSdk(32))
            .containsExactly(Manifest.permission.READ_EXTERNAL_STORAGE)
        assertThat(MediaPermissionRequests.permissionsForSdk(33))
            .containsExactly(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
            .inOrder()
        assertThat(MediaPermissionRequests.permissionsForSdk(34)).containsExactly(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        ).inOrder()
        val all = (29..36).flatMap { MediaPermissionRequests.permissionsForSdk(it) }.toSet()
        assertThat(all).doesNotContain(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        assertThat(all).doesNotContain(Manifest.permission.MANAGE_EXTERNAL_STORAGE)
        assertThat(all).doesNotContain(Manifest.permission.ACCESS_MEDIA_LOCATION)
    }

    @Test
    fun evaluateReflectsFullPartialDeniedRequestableAndPermanentStates() {
        assertThat(
            MediaPermissionRequests.evaluate(
                snapshot = snapshot(MediaPermissionState.FULL),
                sdkInt = 34,
                requestedBefore = false,
                shouldShowRationale = { false },
            ),
        ).isEqualTo(PermissionUiStatus.FULL)
        assertThat(
            MediaPermissionRequests.evaluate(
                snapshot = snapshot(MediaPermissionState.PARTIAL),
                sdkInt = 34,
                requestedBefore = true,
                shouldShowRationale = { false },
            ),
        ).isEqualTo(PermissionUiStatus.PARTIAL)
        assertThat(
            MediaPermissionRequests.evaluate(
                snapshot = snapshot(MediaPermissionState.DENIED),
                sdkInt = 34,
                requestedBefore = false,
                shouldShowRationale = { false },
            ),
        ).isEqualTo(PermissionUiStatus.DENIED_INITIAL)
        assertThat(
            MediaPermissionRequests.evaluate(
                snapshot = snapshot(MediaPermissionState.DENIED),
                sdkInt = 34,
                requestedBefore = true,
                shouldShowRationale = { it == Manifest.permission.READ_MEDIA_IMAGES },
            ),
        ).isEqualTo(PermissionUiStatus.DENIED_REQUESTABLE)
        assertThat(
            MediaPermissionRequests.evaluate(
                snapshot = snapshot(MediaPermissionState.DENIED),
                sdkInt = 34,
                requestedBefore = true,
                shouldShowRationale = { false },
            ),
        ).isEqualTo(PermissionUiStatus.DENIED_PERMANENT)
        // A throwing platform query must never falsely become "requestable".
        assertThat(
            MediaPermissionRequests.evaluate(
                snapshot = snapshot(MediaPermissionState.DENIED),
                sdkInt = 34,
                requestedBefore = true,
                shouldShowRationale = { throw SecurityException("boom") },
            ),
        ).isEqualTo(PermissionUiStatus.DENIED_PERMANENT)
    }

    @Test
    fun evaluateWithoutRationaleIsConservativeForUnknownAndDenied() {
        assertThat(MediaPermissionRequests.evaluateWithoutRationale(snapshot(MediaPermissionState.DENIED), false))
            .isEqualTo(PermissionUiStatus.DENIED_INITIAL)
        assertThat(MediaPermissionRequests.evaluateWithoutRationale(snapshot(MediaPermissionState.DENIED), true))
            .isEqualTo(PermissionUiStatus.DENIED_REQUESTABLE)
        assertThat(MediaPermissionRequests.evaluateWithoutRationale(snapshot(MediaPermissionState.UNKNOWN), true))
            .isEqualTo(PermissionUiStatus.UNKNOWN)
        assertThat(MediaPermissionRequests.evaluateWithoutRationale(snapshot(MediaPermissionState.PARTIAL), false))
            .isEqualTo(PermissionUiStatus.PARTIAL)
    }

    @Test
    fun reducedMotionPreferenceAndSystemScaleCombine() {
        assertThat(MediaPermissionRequests.shouldReduceMotion(ReducedMotionMode.REDUCED, 1f)).isTrue()
        assertThat(MediaPermissionRequests.shouldReduceMotion(ReducedMotionMode.FULL, 0f)).isFalse()
        assertThat(MediaPermissionRequests.shouldReduceMotion(ReducedMotionMode.SYSTEM, 1f)).isFalse()
        assertThat(MediaPermissionRequests.shouldReduceMotion(ReducedMotionMode.SYSTEM, 0.5f)).isFalse()
        assertThat(MediaPermissionRequests.shouldReduceMotion(ReducedMotionMode.SYSTEM, 0f)).isTrue()
    }
}
