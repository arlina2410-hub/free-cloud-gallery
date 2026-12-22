package com.fcg.app.platform

import android.Manifest
import android.annotation.SuppressLint
import android.os.Build
import com.fcg.core.model.MediaPermissionSnapshot
import com.fcg.core.model.MediaPermissionState

/**
 * Truthful UI classification of the platform media permission state. Permanent denial is inferred
 * only after a request has been made and the platform reports no rationale; the UI still offers the
 * Settings route in that state.
 */
enum class PermissionUiStatus {
    FULL,
    PARTIAL,
    DENIED_INITIAL,
    DENIED_REQUESTABLE,
    DENIED_PERMANENT,
    UNKNOWN,
}

object MediaPermissionRequests {
    @SuppressLint("InlinedApi")
    fun permissionsForSdk(sdkInt: Int): List<String> = when {
        sdkInt >= 34 -> listOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        sdkInt >= 33 -> listOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
        )
        else -> listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    fun evaluate(
        snapshot: MediaPermissionSnapshot,
        sdkInt: Int,
        requestedBefore: Boolean,
        shouldShowRationale: (String) -> Boolean,
    ): PermissionUiStatus = when (snapshot.state) {
        MediaPermissionState.FULL -> PermissionUiStatus.FULL
        MediaPermissionState.PARTIAL -> PermissionUiStatus.PARTIAL
        MediaPermissionState.DENIED, MediaPermissionState.UNKNOWN -> {
            val permissions = permissionsForSdk(sdkInt)
            val anyRationale = permissions.any { permission ->
                try {
                    shouldShowRationale(permission)
                } catch (_: Exception) {
                    false
                }
            }
            when {
                anyRationale -> PermissionUiStatus.DENIED_REQUESTABLE
                requestedBefore -> PermissionUiStatus.DENIED_PERMANENT
                else -> PermissionUiStatus.DENIED_INITIAL
            }
        }
    }

    fun evaluateWithoutRationale(
        snapshot: MediaPermissionSnapshot,
        requestedBefore: Boolean,
    ): PermissionUiStatus = when (snapshot.state) {
        MediaPermissionState.FULL -> PermissionUiStatus.FULL
        MediaPermissionState.PARTIAL -> PermissionUiStatus.PARTIAL
        MediaPermissionState.DENIED ->
            if (requestedBefore) PermissionUiStatus.DENIED_REQUESTABLE else PermissionUiStatus.DENIED_INITIAL
        MediaPermissionState.UNKNOWN -> PermissionUiStatus.UNKNOWN
    }

    /**
     * Resolves reduced-motion behavior from the in-app preference and the system animator scale.
     * A scale of 0 disables non-essential transitions.
     */
    fun shouldReduceMotion(mode: ReducedMotionMode, systemAnimatorScale: Float): Boolean = when (mode) {
        ReducedMotionMode.REDUCED -> true
        ReducedMotionMode.FULL -> false
        ReducedMotionMode.SYSTEM -> systemAnimatorScale == 0f
    }
}
