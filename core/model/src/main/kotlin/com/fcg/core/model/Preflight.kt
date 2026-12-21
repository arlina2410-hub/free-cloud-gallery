package com.fcg.core.model

sealed interface PreflightOutcome {
    data object Ready : PreflightOutcome
    data class Blocked(val category: ErrorCategory, val detail: String) : PreflightOutcome
    data class Wait(val category: ErrorCategory, val detail: String) : PreflightOutcome
}

/**
 * Preflight for original-file backup. No path in this object resizes, compresses, transcodes,
 * splits or truncates a file: an oversized or unsupported original remains unbacked-up with an
 * actionable reason.
 */
object UploadPreflight {
    fun evaluate(item: LocalMediaItem?, destination: BackupDestination): PreflightOutcome {
        if (item == null) {
            return PreflightOutcome.Blocked(ErrorCategory.LOCAL_SOURCE_MISSING, "Local media record was not found")
        }
        if (item.permissionState == MediaPermissionState.DENIED) {
            return PreflightOutcome.Blocked(ErrorCategory.PERMISSION_REVOKED, "Media permission is denied")
        }
        if (item.accessState != LocalAccessState.ACCESSIBLE) {
            return PreflightOutcome.Blocked(
                ErrorCategory.LOCAL_SOURCE_MISSING,
                "Local original is ${item.accessState.name.lowercase()}",
            )
        }
        if (item.displayName.isBlank()) {
            return PreflightOutcome.Blocked(ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE, "Original display name is missing")
        }
        val sizeBytes = item.sizeBytes
            ?: return PreflightOutcome.Blocked(ErrorCategory.CAPABILITY_UNKNOWN, "Original size is unknown")
        if (sizeBytes < 0) {
            return PreflightOutcome.Blocked(ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE, "Original size is invalid")
        }
        val destinationValidation = DestinationSelectionPolicy.validate(
            kind = destination.kind,
            membershipConfirmed = destination.membershipConfirmed,
            canPost = destination.canPost,
            canUploadOriginal = destination.capabilities.canUploadOriginal,
            availability = destination.availability,
        )
        if (!destinationValidation.selectable) {
            return PreflightOutcome.Blocked(
                ErrorCategory.DESTINATION_UNAVAILABLE,
                destinationValidation.reason ?: "Destination is not selectable",
            )
        }
        if (!destination.activeForNewWork) {
            return PreflightOutcome.Blocked(
                ErrorCategory.DESTINATION_UNAVAILABLE,
                "Destination is not active for new backup work",
            )
        }
        val limit = destination.capabilities.maxUploadBytes
            ?: return PreflightOutcome.Blocked(
                ErrorCategory.CAPABILITY_UNKNOWN,
                "Per-file upload limit has not been verified for this integration",
            )
        if (sizeBytes > limit) {
            return PreflightOutcome.Blocked(
                ErrorCategory.FILE_TOO_LARGE,
                "Original size $sizeBytes exceeds the verified per-file limit $limit; it will not be altered",
            )
        }
        return PreflightOutcome.Ready
    }
}

data class RestorePreflightInput(
    val remote: RemoteBackupRecord,
    val destination: BackupDestination,
    val availableStorageBytes: Long?,
    val existingLocalCopyForSameTarget: Boolean = false,
    val explicitDuplicateRequested: Boolean = false,
)

object RestorePreflight {
    fun evaluate(input: RestorePreflightInput): PreflightOutcome {
        val remote = input.remote
        if (remote.status != RemoteBackupStatus.CONFIRMED) {
            return PreflightOutcome.Blocked(
                ErrorCategory.REMOTE_UNAVAILABLE,
                "Remote backup state is ${remote.status.name}",
            )
        }
        val destination = input.destination
        val destinationValidation = DestinationSelectionPolicy.validate(
            kind = destination.kind,
            membershipConfirmed = destination.membershipConfirmed,
            canPost = destination.canPost,
            canUploadOriginal = destination.capabilities.canUploadOriginal,
            availability = destination.availability,
        )
        if (!destinationValidation.selectable || !destination.capabilities.canDownloadOriginal) {
            return PreflightOutcome.Blocked(
                ErrorCategory.DESTINATION_UNAVAILABLE,
                "Destination cannot retrieve original files",
            )
        }
        val limit = destination.capabilities.maxDownloadBytes
            ?: return PreflightOutcome.Blocked(
                ErrorCategory.CAPABILITY_UNKNOWN,
                "Per-file download limit has not been verified for this integration",
            )
        if (remote.originalSizeBytes > limit) {
            return PreflightOutcome.Blocked(
                ErrorCategory.FILE_TOO_LARGE,
                "Remote original size ${remote.originalSizeBytes} exceeds the verified download limit $limit",
            )
        }
        if (input.existingLocalCopyForSameTarget && !input.explicitDuplicateRequested) {
            return PreflightOutcome.Blocked(
                ErrorCategory.LOCAL_DESTINATION_CONFLICT,
                "This remote item was already restored to this location",
            )
        }
        val storage = input.availableStorageBytes
        if (storage != null && storage < remote.originalSizeBytes) {
            return PreflightOutcome.Blocked(
                ErrorCategory.STORAGE_LOW,
                "Available storage $storage is smaller than the restored original ${remote.originalSizeBytes}",
            )
        }
        return PreflightOutcome.Ready
    }
}
