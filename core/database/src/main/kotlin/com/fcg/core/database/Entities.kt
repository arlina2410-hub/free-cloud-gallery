package com.fcg.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.fcg.core.model.DestinationAvailability
import com.fcg.core.model.DestinationKind
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.HashState
import com.fcg.core.model.IntegrityLevel
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalSourceKind
import com.fcg.core.model.MediaPermissionState
import com.fcg.core.model.NetworkPolicy
import com.fcg.core.model.RemoteBackupStatus
import com.fcg.core.model.WorkOperation
import com.fcg.core.model.WorkProvenance
import com.fcg.core.model.WorkState

@Entity(
    tableName = "local_media",
    indices = [Index(value = ["sourceKind", "sourceIdentity"], unique = true)],
)
data class LocalMediaEntity(
    @PrimaryKey val id: String,
    val sourceKind: LocalSourceKind,
    val sourceIdentity: String,
    val contentUri: String?,
    val accessState: LocalAccessState,
    val permissionState: MediaPermissionState,
    val displayName: String,
    val mimeType: String?,
    val sizeBytes: Long?,
    val captureDateMillis: Long?,
    val dateModifiedMillis: Long?,
    val width: Int?,
    val height: Int?,
    val durationMs: Long?,
    val sha256: String?,
    val hashState: HashState,
    val hidden: Boolean,
    val folderId: String?,
    val folderName: String?,
    val lastIndexedAtMillis: Long,
)

@Entity(tableName = "local_source_states")
data class LocalSourceStateEntity(
    @PrimaryKey val sourceKind: LocalSourceKind,
    val permissionState: MediaPermissionState,
    val availableCategoriesCsv: String,
    val lastScanAtMillis: Long,
)

@Entity(tableName = "destinations")
data class DestinationEntity(
    @PrimaryKey val id: String,
    val provider: String,
    val accountRef: String,
    val kind: DestinationKind,
    val remotePeerId: String,
    val displayName: String,
    val canUploadOriginal: Boolean,
    val canDownloadOriginal: Boolean,
    val canEnumerateHistory: Boolean,
    val canDelete: Boolean,
    val canVerifyRemoteSize: Boolean,
    val canVerifyRemoteSha256: Boolean,
    val maxUploadBytes: Long?,
    val maxDownloadBytes: Long?,
    val membershipConfirmed: Boolean,
    val canPost: Boolean,
    val canReadHistory: Boolean,
    val availability: DestinationAvailability,
    val lastVerifiedAtMillis: Long?,
    val activeForNewWork: Boolean,
)

@Entity(
    tableName = "remote_backups",
    indices = [
        Index(value = ["destinationId", "remotePeerId", "remoteMessageId"], unique = true),
        Index(value = ["localMediaId"]),
        Index(value = ["status"]),
    ],
)
data class RemoteBackupEntity(
    @PrimaryKey val id: String,
    val localMediaId: String?,
    val destinationId: String,
    val remotePeerId: String,
    val remoteMessageId: String,
    val remoteFileReference: String?,
    val remoteFileSizeBytes: Long?,
    val sourceIdentity: String?,
    val originalDisplayName: String,
    val originalMimeType: String?,
    val originalSizeBytes: Long,
    val originalCaptureDateMillis: Long?,
    val uploadedAtMillis: Long,
    val originalSha256: String?,
    val integrityLevel: IntegrityLevel,
    val integrityDetail: String?,
    val integrityVerifiedAtMillis: Long,
    val status: RemoteBackupStatus,
    val confirmedAtMillis: Long?,
    val lastVerifiedAtMillis: Long?,
    val sourceSizeBytes: Long?,
    val sourceDateModifiedMillis: Long?,
    val versionGroupId: String?,
    val previousVersionId: String?,
)

@Entity(tableName = "backup_rules")
data class BackupRuleEntity(
    @PrimaryKey val id: String,
    val name: String,
    val categoriesCsv: String,
    val networkPolicy: NetworkPolicy,
    val chargingOnly: Boolean,
    val includeExistingMedia: Boolean,
    val includeHidden: Boolean,
    val enabled: Boolean,
    val confirmedAtMillis: Long?,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
)

@Entity(
    tableName = "backup_rule_folders",
    primaryKeys = ["ruleId", "folderId", "excluded"],
    indices = [Index(value = ["ruleId"])],
)
data class BackupRuleFolderEntity(
    val ruleId: String,
    val folderId: String,
    val excluded: Boolean,
)

@Entity(
    tableName = "work_items",
    indices = [
        Index(value = ["idempotencyKey"], unique = true),
        Index(value = ["state"]),
        Index(value = ["localMediaId"]),
        Index(value = ["remoteBackupId"]),
        Index(value = ["nextAttemptAtMillis"]),
        Index(value = ["leaseExpiresAtMillis"]),
    ],
)
data class WorkItemEntity(
    @PrimaryKey val id: String,
    val operation: WorkOperation,
    val provenance: WorkProvenance,
    val localMediaId: String?,
    val remoteBackupId: String?,
    val newRemoteBackupId: String?,
    val destinationId: String?,
    val state: WorkState,
    val attemptCount: Int,
    val lastErrorCategory: ErrorCategory?,
    val redactedErrorDetail: String?,
    val nextAttemptAtMillis: Long?,
    val progressBytes: Long,
    val totalBytes: Long?,
    val networkPolicy: NetworkPolicy,
    val chargingOnly: Boolean,
    val idempotencyKey: String,
    val clientToken: String,
    val leaseOwner: String?,
    val leaseExpiresAtMillis: Long?,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val confirmedAtMillis: Long?,
    val completedAtMillis: Long?,
    val restoreTargetLocationRef: String?,
    val explicitDuplicateRequested: Boolean,
)

@Entity(
    tableName = "restore_records",
    indices = [
        Index(value = ["remoteBackupId", "targetLocationRef"]),
        Index(value = ["workItemId"]),
    ],
)
data class RestoreRecordEntity(
    @PrimaryKey val id: String,
    val workItemId: String,
    val remoteBackupId: String,
    val destinationId: String,
    val targetLocationRef: String,
    val localMediaId: String,
    val targetIdentity: String,
    val restoredAtMillis: Long,
)

@Entity(
    tableName = "archive_scans",
    indices = [Index(value = ["destinationId"])],
)
data class ArchiveScanEntity(
    @PrimaryKey val id: String,
    val destinationId: String,
    val state: ArchiveScanState,
    val startedAtMillis: Long,
    val completedAtMillis: Long?,
    val nextPageToken: String?,
    val pagesScanned: Int,
    val itemsSeen: Int,
    val itemsReconstructed: Int,
    val lastErrorCategory: ErrorCategory?,
    val redactedDetail: String?,
    val updatedAtMillis: Long,
)

enum class ArchiveScanState {
    IN_PROGRESS,
    COMPLETED,
    FAILED,
    CANCELLED,
}

@Entity(tableName = "queue_state")
data class QueueStateEntity(
    @PrimaryKey val key: Int = SINGLETON_KEY,
    val paused: Boolean,
    val updatedAtMillis: Long,
) {
    companion object {
        const val SINGLETON_KEY = 0
    }
}
