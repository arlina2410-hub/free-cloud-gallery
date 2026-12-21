package com.fcg.core.model

enum class DestinationKind {
    SAVED_MESSAGES,
    PRIVATE_CHANNEL,
}

enum class DestinationAvailability {
    AVAILABLE,
    UNAVAILABLE,
    AUTH_REQUIRED,
    PERMISSION_DENIED,
    UNKNOWN,
}

/**
 * Capabilities are supplied by an approved integration adapter. Absent limits are unknown, not unlimited.
 */
data class DestinationCapabilities(
    val canUploadOriginal: Boolean = false,
    val canDownloadOriginal: Boolean = false,
    val canEnumerateHistory: Boolean = false,
    val canDelete: Boolean = false,
    val canVerifyRemoteSize: Boolean = false,
    val canVerifyRemoteSha256: Boolean = false,
    val maxUploadBytes: Long? = null,
    val maxDownloadBytes: Long? = null,
) {
    init {
        require(maxUploadBytes == null || maxUploadBytes > 0) { "maxUploadBytes must be positive when present" }
        require(maxDownloadBytes == null || maxDownloadBytes > 0) { "maxDownloadBytes must be positive when present" }
    }
}

/**
 * Non-secret destination identity. Credentials/sessions are never part of this model.
 */
data class BackupDestination(
    val id: DestinationId,
    val provider: String,
    val accountRef: String,
    val kind: DestinationKind,
    val remotePeerId: String,
    val displayName: String,
    val capabilities: DestinationCapabilities = DestinationCapabilities(),
    val membershipConfirmed: Boolean = false,
    val canPost: Boolean = false,
    val canReadHistory: Boolean = false,
    val availability: DestinationAvailability = DestinationAvailability.UNKNOWN,
    val lastVerifiedAtMillis: Long? = null,
    val activeForNewWork: Boolean = false,
) {
    init {
        require(provider.isNotBlank()) { "provider must not be blank" }
        require(accountRef.isNotBlank()) { "accountRef must not be blank" }
        require(remotePeerId.isNotBlank()) { "remotePeerId must not be blank" }
        require(displayName.isNotBlank()) { "displayName must not be blank" }
    }

    val canAcceptNewWork: Boolean
        get() = activeForNewWork &&
            availability == DestinationAvailability.AVAILABLE &&
            membershipConfirmed &&
            canPost &&
            capabilities.canUploadOriginal
}

data class DestinationSelectionValidation(
    val selectable: Boolean,
    val reason: String? = null,
) {
    companion object {
        fun allowed() = DestinationSelectionValidation(selectable = true)
        fun denied(reason: String) = DestinationSelectionValidation(selectable = false, reason = reason)
    }
}

/**
 * Validates that a destination is a user-owned supported destination with verified posting rights.
 * It refuses public/third-party substitutions: the model only supports Saved Messages and private channels,
 * and requires explicit verification of membership/posting rights.
 */
object DestinationSelectionPolicy {
    fun validate(
        kind: DestinationKind,
        membershipConfirmed: Boolean,
        canPost: Boolean,
        canUploadOriginal: Boolean,
        availability: DestinationAvailability,
    ): DestinationSelectionValidation = when {
        kind != DestinationKind.SAVED_MESSAGES && kind != DestinationKind.PRIVATE_CHANNEL ->
            DestinationSelectionValidation.denied("Unsupported destination kind")
        !membershipConfirmed ->
            DestinationSelectionValidation.denied("Destination membership/ownership has not been verified")
        !canPost ->
            DestinationSelectionValidation.denied("Posting permission is not available for this destination")
        !canUploadOriginal ->
            DestinationSelectionValidation.denied("Destination cannot accept original-file uploads")
        availability != DestinationAvailability.AVAILABLE ->
            DestinationSelectionValidation.denied("Destination is not available")
        else -> DestinationSelectionValidation.allowed()
    }

    /**
     * Download-only restore validation. Restoring an existing backup needs verified ownership,
     * availability and original-file retrieval — not posting/upload capability on the destination.
     */
    fun validateForRestore(
        kind: DestinationKind,
        membershipConfirmed: Boolean,
        canDownloadOriginal: Boolean,
        availability: DestinationAvailability,
    ): DestinationSelectionValidation = when {
        kind != DestinationKind.SAVED_MESSAGES && kind != DestinationKind.PRIVATE_CHANNEL ->
            DestinationSelectionValidation.denied("Unsupported destination kind")
        !membershipConfirmed ->
            DestinationSelectionValidation.denied("Destination membership/ownership has not been verified")
        !canDownloadOriginal ->
            DestinationSelectionValidation.denied("Destination cannot retrieve original files")
        availability != DestinationAvailability.AVAILABLE ->
            DestinationSelectionValidation.denied("Destination is not available")
        else -> DestinationSelectionValidation.allowed()
    }
}
