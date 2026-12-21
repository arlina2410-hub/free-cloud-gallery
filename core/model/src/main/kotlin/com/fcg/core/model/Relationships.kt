package com.fcg.core.model

/** Relationship of a local item to its remote backup history. */
enum class LocalBackupRelation {
    /** No confirmed remote backup is associated with this local item. */
    NOT_BACKED_UP,
    /** A confirmed remote backup exists and the local source still matches the recorded source. */
    BACKED_UP,
    /** A confirmed remote backup exists, but the local content appears to have changed since the backup. */
    LOCAL_CHANGED,
    /** The only associated remote backup(s) are currently unavailable/deleted on the remote side. */
    REMOTE_UNAVAILABLE,
}

/**
 * Encodes copy-separation invariants:
 * - hiding changes visibility only;
 * - local deletion never deletes or degrades the remote record;
 * - remote deletion never deletes the local file;
 * - changed local content never silently asserts that the remote copy was updated.
 */
object CopyRelationshipPolicy {
    fun hide(local: LocalMediaItem): LocalMediaItem = local.copy(hidden = true)

    fun unhide(local: LocalMediaItem): LocalMediaItem = local.copy(hidden = false)

    /**
     * Detects an observed difference between the current local source metadata and the source
     * metadata recorded when the remote copy was confirmed. Compares SHA-256 when both sides have
     * it, otherwise size/date-modified when available. Absent metadata never invents a change.
     */
    fun localChangedSinceBackup(local: LocalMediaItem, backup: RemoteBackupRecord): Boolean {
        if (backup.localMediaId != null && backup.localMediaId != local.id) return false
        if (backup.confirmedAtMillis == null) return false
        val localSha = local.sha256
        val remoteSha = backup.originalSha256
        if (!localSha.isNullOrBlank() && !remoteSha.isNullOrBlank()) {
            return !localSha.equals(remoteSha, ignoreCase = true)
        }
        val expectedSize = backup.sourceSizeBytes ?: backup.originalSizeBytes
        if (local.sizeBytes != null && local.sizeBytes != expectedSize) return true
        val recordedModified = backup.sourceDateModifiedMillis
        if (local.dateModifiedMillis != null && recordedModified != null &&
            local.dateModifiedMillis != recordedModified
        ) {
            return true
        }
        return false
    }

    /** A local record removed from FCG's catalogue detaches remote copies without deleting them. */
    fun detachRemoteCopiesOnLocalDeletion(
        localMediaId: LocalMediaId,
        backups: List<RemoteBackupRecord>,
    ): List<RemoteBackupRecord> = backups.map { backup ->
        if (backup.localMediaId == localMediaId) backup.detachFromLocal() else backup
    }

    /** Explicit remote deletion leaves local records untouched and marks only the remote copy. */
    fun markRemoteDeleted(
        backupId: RemoteBackupId,
        backups: List<RemoteBackupRecord>,
        nowMillis: Long,
    ): List<RemoteBackupRecord> = backups.map { backup ->
        if (backup.id == backupId) backup.markDeletedRemote(nowMillis) else backup
    }

    fun relationFor(
        local: LocalMediaItem,
        backups: List<RemoteBackupRecord>,
    ): LocalBackupRelation {
        val associated = backups.filter { it.localMediaId == local.id }
        val confirmed = associated.filter { it.status == RemoteBackupStatus.CONFIRMED }
        if (confirmed.isEmpty()) {
            return if (associated.any {
                    it.status == RemoteBackupStatus.REMOTE_UNAVAILABLE ||
                        it.status == RemoteBackupStatus.DELETED_REMOTE
                }
            ) {
                LocalBackupRelation.REMOTE_UNAVAILABLE
            } else {
                LocalBackupRelation.NOT_BACKED_UP
            }
        }
        return if (confirmed.any { localChangedSinceBackup(local, it) }) {
            LocalBackupRelation.LOCAL_CHANGED
        } else {
            LocalBackupRelation.BACKED_UP
        }
    }

    /** Cloud-only records: confirmed remote copies that currently have no local catalogue association. */
    fun cloudOnly(backups: Iterable<RemoteBackupRecord>): List<RemoteBackupRecord> =
        backups.filter { it.status == RemoteBackupStatus.CONFIRMED && it.localMediaId == null }
}
