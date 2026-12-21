package com.fcg.core.media

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.MediaPermissionSnapshot
import com.fcg.core.model.MediaPermissionState
import com.fcg.core.model.TimeProvider

/**
 * Raw permission observations for one SDK level. Kept separate from Android framework calls so the
 * mapping across Android 10-15 permission models can be verified without a physical device.
 */
data class PermissionSignals(
    val sdkInt: Int,
    val readImagesGranted: Boolean = false,
    val readVideoGranted: Boolean = false,
    val readExternalStorageGranted: Boolean = false,
    val selectedVisualUserGranted: Boolean = false,
)

data class MediaPermissionProfile(
    val state: MediaPermissionState,
    val availableCategories: Set<MediaCategory>,
)

/**
 * Maps Android permission state truthfully:
 * - API <= 32: READ_EXTERNAL_STORAGE grants FULL access to all media categories.
 * - API 33: separate READ_MEDIA_IMAGES / READ_MEDIA_VIDEO; granting only one is PARTIAL.
 * - API 34+: adds READ_MEDIA_VISUAL_USER_SELECTED; selected-only access is PARTIAL and never
 *   promoted to FULL.
 */
object MediaPermissionMapper {
    fun map(signals: PermissionSignals): MediaPermissionProfile {
        if (signals.sdkInt <= 32) {
            return if (signals.readExternalStorageGranted) {
                MediaPermissionProfile(
                    state = MediaPermissionState.FULL,
                    availableCategories = setOf(MediaCategory.PHOTO, MediaCategory.VIDEO, MediaCategory.FILE),
                )
            } else {
                MediaPermissionProfile(MediaPermissionState.DENIED, emptySet())
            }
        }
        val perType = buildSet {
            if (signals.readImagesGranted) add(MediaCategory.PHOTO)
            if (signals.readVideoGranted) add(MediaCategory.VIDEO)
        }
        if (signals.sdkInt == 33) {
            return when {
                perType.isEmpty() -> MediaPermissionProfile(MediaPermissionState.DENIED, emptySet())
                perType.size == 2 -> MediaPermissionProfile(MediaPermissionState.FULL, perType)
                else -> MediaPermissionProfile(MediaPermissionState.PARTIAL, perType)
            }
        }
        return when {
            perType.size == 2 -> MediaPermissionProfile(MediaPermissionState.FULL, perType)
            signals.selectedVisualUserGranted -> {
                val categories = if (perType.isEmpty()) {
                    setOf(MediaCategory.PHOTO, MediaCategory.VIDEO)
                } else {
                    perType + setOf(MediaCategory.PHOTO, MediaCategory.VIDEO)
                }
                MediaPermissionProfile(MediaPermissionState.PARTIAL, categories)
            }
            perType.isNotEmpty() -> MediaPermissionProfile(MediaPermissionState.PARTIAL, perType)
            else -> MediaPermissionProfile(MediaPermissionState.DENIED, emptySet())
        }
    }
}

fun interface MediaPermissionInspector {
    fun inspect(nowMillis: Long): MediaPermissionSnapshot
}

// Permission constants are inlined strings; each is only queried after checking the SDK level.
@SuppressLint("InlinedApi")
class AndroidMediaPermissionInspector(
    private val context: Context,
    private val sdkProvider: () -> Int = { Build.VERSION.SDK_INT },
) : MediaPermissionInspector {
    override fun inspect(nowMillis: Long): MediaPermissionSnapshot {
        val sdk = sdkProvider()
        val signals = when {
            sdk >= 34 -> PermissionSignals(
                sdkInt = sdk,
                readImagesGranted = isGranted(Manifest.permission.READ_MEDIA_IMAGES),
                readVideoGranted = isGranted(Manifest.permission.READ_MEDIA_VIDEO),
                readExternalStorageGranted = false,
                selectedVisualUserGranted = isGranted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED),
            )
            sdk >= 33 -> PermissionSignals(
                sdkInt = sdk,
                readImagesGranted = isGranted(Manifest.permission.READ_MEDIA_IMAGES),
                readVideoGranted = isGranted(Manifest.permission.READ_MEDIA_VIDEO),
            )
            else -> PermissionSignals(
                sdkInt = sdk,
                readExternalStorageGranted = isGranted(Manifest.permission.READ_EXTERNAL_STORAGE),
            )
        }
        val profile = MediaPermissionMapper.map(signals)
        return MediaPermissionSnapshot(
            state = profile.state,
            availableCategories = profile.availableCategories,
            observedAtMillis = nowMillis,
        )
    }

    private fun isGranted(permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}
