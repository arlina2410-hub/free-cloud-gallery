package com.fcg.core.model

enum class RemoteBackupStatus {
    CONFIRMED,
    REMOTE_UNAVAILABLE,
    DELETED_REMOTE,
}

enum class IntegrityLevel {
    /** Only remote acceptance + reference persistence was confirmed; no content check was possible. */
    REMOTE_ACCEPTED,
    /** Remote-reported byte size matched the local original size. */
    SIZE_VERIFIED,
    /** Remote-reported SHA-256 matched the locally computed original SHA-256. */
    SHA256_VERIFIED,
}

data class IntegrityEvidence(
    val level: IntegrityLevel,
    val detail: String? = null,
    val verifiedAtMillis: Long,
)

/**
 * Retrievable remote identity for one backup copy. It is non-secret and distinct from account
 * credentials/session material.
 */
data class RemoteReference(
    val destinationId: DestinationId,
    val remotePeerId: String,
    val remoteMessageId: String,
    val remoteFileReference: String? = null,
    val remoteFileSizeBytes: Long? = null,
) {
    init {
        require(remotePeerId.isNotBlank()) { "remotePeerId must not be blank" }
        require(remoteMessageId.isNotBlank()) { "remoteMessageId must not be blank" }
        require(remoteFileSizeBytes == null || remoteFileSizeBytes >= 0) {
            "remoteFileSizeBytes must not be negative"
        }
    }
}

/**
 * A remote backup copy. It may outlive its local origin: localMediaId becomes null when the local
 * record is removed, while the remote record remains part of the Backup Gallery.
 */
data class RemoteBackupRecord(
    val id: RemoteBackupId,
    val localMediaId: LocalMediaId? = null,
    val destinationId: DestinationId,
    val remoteReference: RemoteReference,
    val sourceIdentity: String? = null,
    val originalDisplayName: String,
    val originalMimeType: String? = null,
    val originalSizeBytes: Long,
    val originalCaptureDateMillis: Long? = null,
    val uploadedAtMillis: Long,
    val originalSha256: String? = null,
    val integrity: IntegrityEvidence,
    val status: RemoteBackupStatus = RemoteBackupStatus.CONFIRMED,
    val confirmedAtMillis: Long?,
    val lastVerifiedAtMillis: Long? = null,
    val sourceSizeBytes: Long? = originalSizeBytes,
    val sourceDateModifiedMillis: Long? = null,
    val versionGroupId: String? = null,
    val previousVersionId: RemoteBackupId? = null,
) {
    init {
        require(remoteReference.destinationId == destinationId) {
            "remote reference destination must match record destination"
        }
        require(originalDisplayName.isNotBlank()) { "originalDisplayName must not be blank" }
        require(originalSizeBytes >= 0) { "originalSizeBytes must not be negative" }
        require(originalSha256 == null || originalSha256.length == 64) {
            "originalSha256 must be a 64-char hex string"
        }
        require(status != RemoteBackupStatus.CONFIRMED || confirmedAtMillis != null) {
            "A confirmed backup must have confirmedAtMillis"
        }
    }

    val isConfirmed: Boolean
        get() = status == RemoteBackupStatus.CONFIRMED

    /** Remove association with a local record without touching the remote copy. */
    fun detachFromLocal(): RemoteBackupRecord = copy(localMediaId = null)

    /**
     * DELETED_REMOTE is terminal: a remote copy confirmed deleted by the gateway must never be
     * silently revived in the Backup Gallery or overwritten with a later availability result.
     */
    fun canChangeRemoteStatus(): Boolean = status != RemoteBackupStatus.DELETED_REMOTE

    fun markRemoteUnavailable(nowMillis: Long): RemoteBackupRecord =
        if (!canChangeRemoteStatus()) {
            this
        } else {
            copy(
                status = RemoteBackupStatus.REMOTE_UNAVAILABLE,
                lastVerifiedAtMillis = nowMillis,
            )
        }

    fun markRemoteVerified(nowMillis: Long): RemoteBackupRecord =
        if (!canChangeRemoteStatus()) {
            this
        } else {
            copy(
                status = RemoteBackupStatus.CONFIRMED,
                confirmedAtMillis = confirmedAtMillis ?: nowMillis,
                lastVerifiedAtMillis = nowMillis,
            )
        }

    fun markDeletedRemote(nowMillis: Long): RemoteBackupRecord =
        if (status == RemoteBackupStatus.DELETED_REMOTE) {
            this
        } else {
            copy(
                status = RemoteBackupStatus.DELETED_REMOTE,
                lastVerifiedAtMillis = nowMillis,
            )
        }
}

/** Only confirmed remote backups are allowed in Backup Gallery queries. */
object BackupGalleryFilter {
    fun confirmedOnly(records: Iterable<RemoteBackupRecord>): List<RemoteBackupRecord> =
        records.filter { it.status == RemoteBackupStatus.CONFIRMED }
}
