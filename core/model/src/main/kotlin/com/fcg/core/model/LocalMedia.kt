package com.fcg.core.model

enum class MediaCategory {
    PHOTO,
    VIDEO,
    FILE,
}

enum class LocalSourceKind {
    MEDIASTORE,
    SAF,
    PICKER,
    OTHER,
}

/**
 * Truthful representation of Android media access.
 * Partial access is never coerced to FULL or DENIED.
 */
enum class MediaPermissionState {
    FULL,
    PARTIAL,
    DENIED,
    UNKNOWN,
}

enum class LocalAccessState {
    ACCESSIBLE,
    STALE,
    INACCESSIBLE,
    MISSING,
}

enum class HashState {
    NOT_COMPUTED,
    COMPUTED,
    FAILED,
}

/**
 * Local media as discovered from the device. A local item may exist with no remote backup,
 * and a local item may disappear while its remote backup remains (cloud-only).
 */
data class LocalMediaItem(
    val id: LocalMediaId,
    val sourceKind: LocalSourceKind,
    val sourceIdentity: String,
    val contentUri: String? = null,
    val accessState: LocalAccessState = LocalAccessState.ACCESSIBLE,
    val permissionState: MediaPermissionState = MediaPermissionState.UNKNOWN,
    val displayName: String,
    val mimeType: String? = null,
    val sizeBytes: Long? = null,
    val captureDateMillis: Long? = null,
    val dateModifiedMillis: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val durationMs: Long? = null,
    val sha256: String? = null,
    val hashState: HashState = HashState.NOT_COMPUTED,
    val hidden: Boolean = false,
    val folderId: String? = null,
    val folderName: String? = null,
    val lastIndexedAtMillis: Long,
) {
    init {
        require(sourceIdentity.isNotBlank()) { "sourceIdentity must not be blank" }
        require(displayName.isNotBlank()) { "displayName must not be blank" }
        require(sizeBytes == null || sizeBytes >= 0) { "sizeBytes must not be negative" }
        require(durationMs == null || durationMs >= 0) { "durationMs must not be negative" }
        require(width == null || width >= 0) { "width must not be negative" }
        require(height == null || height >= 0) { "height must not be negative" }
        require(sha256 == null || sha256.length == 64) { "sha256 must be a 64-char hex string" }
    }

    val category: MediaCategory
        get() = when {
            mimeType?.startsWith("image/", ignoreCase = true) == true -> MediaCategory.PHOTO
            mimeType?.startsWith("video/", ignoreCase = true) == true -> MediaCategory.VIDEO
            else -> MediaCategory.FILE
        }

    /** A local item is usable as a backup source only when accessible and not already known missing. */
    val isAvailableAsSource: Boolean
        get() = accessState == LocalAccessState.ACCESSIBLE && !displayName.isBlank()
}
