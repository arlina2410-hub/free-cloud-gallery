package com.fcg.core.database

import com.fcg.core.model.BackupDestination
import com.fcg.core.model.BackupRule
import com.fcg.core.model.BackupRuleId
import com.fcg.core.model.DestinationCapabilities
import com.fcg.core.model.DestinationId
import com.fcg.core.model.DestinationKind
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.IntegrityEvidence
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.NetworkPolicy
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.RemoteBackupRecord
import com.fcg.core.model.RemoteReference
import com.fcg.core.model.WorkItem
import com.fcg.core.model.WorkItemId

fun LocalMediaEntity.toModel(): LocalMediaItem = LocalMediaItem(
    id = LocalMediaId(id),
    sourceKind = sourceKind,
    sourceIdentity = sourceIdentity,
    contentUri = contentUri,
    accessState = accessState,
    permissionState = permissionState,
    displayName = displayName,
    mimeType = mimeType,
    sizeBytes = sizeBytes,
    captureDateMillis = captureDateMillis,
    dateModifiedMillis = dateModifiedMillis,
    width = width,
    height = height,
    durationMs = durationMs,
    sha256 = sha256,
    hashState = hashState,
    hidden = hidden,
    folderId = folderId,
    folderName = folderName,
    lastIndexedAtMillis = lastIndexedAtMillis,
)

fun LocalMediaItem.toEntity(): LocalMediaEntity = LocalMediaEntity(
    id = id.value,
    sourceKind = sourceKind,
    sourceIdentity = sourceIdentity,
    contentUri = contentUri,
    accessState = accessState,
    permissionState = permissionState,
    displayName = displayName,
    mimeType = mimeType,
    sizeBytes = sizeBytes,
    captureDateMillis = captureDateMillis,
    dateModifiedMillis = dateModifiedMillis,
    width = width,
    height = height,
    durationMs = durationMs,
    sha256 = sha256,
    hashState = hashState,
    hidden = hidden,
    folderId = folderId,
    folderName = folderName,
    lastIndexedAtMillis = lastIndexedAtMillis,
)

fun DestinationEntity.toModel(): BackupDestination = BackupDestination(
    id = DestinationId(id),
    provider = provider,
    accountRef = accountRef,
    kind = kind,
    remotePeerId = remotePeerId,
    displayName = displayName,
    capabilities = DestinationCapabilities(
        canUploadOriginal = canUploadOriginal,
        canDownloadOriginal = canDownloadOriginal,
        canEnumerateHistory = canEnumerateHistory,
        canDelete = canDelete,
        canVerifyRemoteSize = canVerifyRemoteSize,
        canVerifyRemoteSha256 = canVerifyRemoteSha256,
        maxUploadBytes = maxUploadBytes,
        maxDownloadBytes = maxDownloadBytes,
    ),
    membershipConfirmed = membershipConfirmed,
    canPost = canPost,
    canReadHistory = canReadHistory,
    availability = availability,
    lastVerifiedAtMillis = lastVerifiedAtMillis,
    activeForNewWork = activeForNewWork,
)

fun BackupDestination.toEntity(): DestinationEntity = DestinationEntity(
    id = id.value,
    provider = provider,
    accountRef = accountRef,
    kind = kind,
    remotePeerId = remotePeerId,
    displayName = displayName,
    canUploadOriginal = capabilities.canUploadOriginal,
    canDownloadOriginal = capabilities.canDownloadOriginal,
    canEnumerateHistory = capabilities.canEnumerateHistory,
    canDelete = capabilities.canDelete,
    canVerifyRemoteSize = capabilities.canVerifyRemoteSize,
    canVerifyRemoteSha256 = capabilities.canVerifyRemoteSha256,
    maxUploadBytes = capabilities.maxUploadBytes,
    maxDownloadBytes = capabilities.maxDownloadBytes,
    membershipConfirmed = membershipConfirmed,
    canPost = canPost,
    canReadHistory = canReadHistory,
    availability = availability,
    lastVerifiedAtMillis = lastVerifiedAtMillis,
    activeForNewWork = activeForNewWork,
)

fun RemoteBackupEntity.toModel(): RemoteBackupRecord = RemoteBackupRecord(
    id = RemoteBackupId(id),
    localMediaId = localMediaId?.let(::LocalMediaId),
    destinationId = DestinationId(destinationId),
    remoteReference = RemoteReference(
        destinationId = DestinationId(destinationId),
        remotePeerId = remotePeerId,
        remoteMessageId = remoteMessageId,
        remoteFileReference = remoteFileReference,
        remoteFileSizeBytes = remoteFileSizeBytes,
    ),
    sourceIdentity = sourceIdentity,
    originalDisplayName = originalDisplayName,
    originalMimeType = originalMimeType,
    originalSizeBytes = originalSizeBytes,
    originalCaptureDateMillis = originalCaptureDateMillis,
    uploadedAtMillis = uploadedAtMillis,
    originalSha256 = originalSha256,
    integrity = IntegrityEvidence(
        level = integrityLevel,
        detail = integrityDetail,
        verifiedAtMillis = integrityVerifiedAtMillis,
    ),
    status = status,
    confirmedAtMillis = confirmedAtMillis,
    lastVerifiedAtMillis = lastVerifiedAtMillis,
    sourceSizeBytes = sourceSizeBytes,
    sourceDateModifiedMillis = sourceDateModifiedMillis,
    versionGroupId = versionGroupId,
    previousVersionId = previousVersionId?.let(::RemoteBackupId),
)

fun RemoteBackupRecord.toEntity(): RemoteBackupEntity = RemoteBackupEntity(
    id = id.value,
    localMediaId = localMediaId?.value,
    destinationId = destinationId.value,
    remotePeerId = remoteReference.remotePeerId,
    remoteMessageId = remoteReference.remoteMessageId,
    remoteFileReference = remoteReference.remoteFileReference,
    remoteFileSizeBytes = remoteReference.remoteFileSizeBytes,
    sourceIdentity = sourceIdentity,
    originalDisplayName = originalDisplayName,
    originalMimeType = originalMimeType,
    originalSizeBytes = originalSizeBytes,
    originalCaptureDateMillis = originalCaptureDateMillis,
    uploadedAtMillis = uploadedAtMillis,
    originalSha256 = originalSha256,
    integrityLevel = integrity.level,
    integrityDetail = integrity.detail,
    integrityVerifiedAtMillis = integrity.verifiedAtMillis,
    status = status,
    confirmedAtMillis = confirmedAtMillis,
    lastVerifiedAtMillis = lastVerifiedAtMillis,
    sourceSizeBytes = sourceSizeBytes,
    sourceDateModifiedMillis = sourceDateModifiedMillis,
    versionGroupId = versionGroupId,
    previousVersionId = previousVersionId?.value,
)

fun BackupRuleEntity.toModel(
    folderIds: Set<String>,
    excludedFolderIds: Set<String>,
): BackupRule = BackupRule(
    id = BackupRuleId(id),
    name = name,
    folderIds = folderIds,
    categories = categoriesCsv.split(',')
        .mapNotNull { token -> token.trim().takeIf { it.isNotEmpty() }?.let { runCatching { MediaCategory.valueOf(it) }.getOrNull() } }
        .toSet(),
    excludedFolderIds = excludedFolderIds,
    networkPolicy = networkPolicy,
    chargingOnly = chargingOnly,
    includeExistingMedia = includeExistingMedia,
    includeHidden = includeHidden,
    enabled = enabled,
    confirmedAtMillis = confirmedAtMillis,
    createdAtMillis = createdAtMillis,
    updatedAtMillis = updatedAtMillis,
)

fun BackupRule.toEntity(): BackupRuleEntity = BackupRuleEntity(
    id = id.value,
    name = name,
    categoriesCsv = categories.map { it.name }.sorted().joinToString(","),
    networkPolicy = networkPolicy,
    chargingOnly = chargingOnly,
    includeExistingMedia = includeExistingMedia,
    includeHidden = includeHidden,
    enabled = enabled,
    confirmedAtMillis = confirmedAtMillis,
    createdAtMillis = createdAtMillis,
    updatedAtMillis = updatedAtMillis,
)

fun BackupRule.toFolderEntities(): List<BackupRuleFolderEntity> {
    val included = folderIds.map { BackupRuleFolderEntity(id.value, it, excluded = false) }
    val excluded = excludedFolderIds.map { BackupRuleFolderEntity(id.value, it, excluded = true) }
    return included + excluded
}

fun WorkItemEntity.toModel(): WorkItem = WorkItem(
    id = WorkItemId(id),
    operation = operation,
    provenance = provenance,
    localMediaId = localMediaId?.let(::LocalMediaId),
    remoteBackupId = remoteBackupId?.let(::RemoteBackupId),
    newRemoteBackupId = newRemoteBackupId?.let(::RemoteBackupId),
    destinationId = destinationId?.let(::DestinationId),
    state = state,
    attemptCount = attemptCount,
    lastErrorCategory = lastErrorCategory,
    redactedErrorDetail = redactedErrorDetail,
    nextAttemptAtMillis = nextAttemptAtMillis,
    progressBytes = progressBytes,
    totalBytes = totalBytes,
    networkPolicy = networkPolicy,
    chargingOnly = chargingOnly,
    idempotencyKey = idempotencyKey,
    clientToken = clientToken,
    leaseOwner = leaseOwner,
    leaseExpiresAtMillis = leaseExpiresAtMillis,
    createdAtMillis = createdAtMillis,
    updatedAtMillis = updatedAtMillis,
    confirmedAtMillis = confirmedAtMillis,
    completedAtMillis = completedAtMillis,
    restoreTargetLocationRef = restoreTargetLocationRef,
    explicitDuplicateRequested = explicitDuplicateRequested,
)

fun WorkItem.toEntity(): WorkItemEntity = WorkItemEntity(
    id = id.value,
    operation = operation,
    provenance = provenance,
    localMediaId = localMediaId?.value,
    remoteBackupId = remoteBackupId?.value,
    newRemoteBackupId = newRemoteBackupId?.value,
    destinationId = destinationId?.value,
    state = state,
    attemptCount = attemptCount,
    lastErrorCategory = lastErrorCategory,
    redactedErrorDetail = redactedErrorDetail,
    nextAttemptAtMillis = nextAttemptAtMillis,
    progressBytes = progressBytes,
    totalBytes = totalBytes,
    networkPolicy = networkPolicy,
    chargingOnly = chargingOnly,
    idempotencyKey = idempotencyKey,
    clientToken = clientToken,
    leaseOwner = leaseOwner,
    leaseExpiresAtMillis = leaseExpiresAtMillis,
    createdAtMillis = createdAtMillis,
    updatedAtMillis = updatedAtMillis,
    confirmedAtMillis = confirmedAtMillis,
    completedAtMillis = completedAtMillis,
    restoreTargetLocationRef = restoreTargetLocationRef,
    explicitDuplicateRequested = explicitDuplicateRequested,
)

fun RestoreRecordEntity.toModel(): RestoreRecord = RestoreRecord(
    id = id,
    workItemId = workItemId,
    remoteBackupId = RemoteBackupId(remoteBackupId),
    destinationId = DestinationId(destinationId),
    targetLocationRef = targetLocationRef,
    localMediaId = LocalMediaId(localMediaId),
    targetIdentity = targetIdentity,
    restoredAtMillis = restoredAtMillis,
)

fun ArchiveScanEntity.toModel(): ArchiveScanRecord = ArchiveScanRecord(
    id = com.fcg.core.model.ArchiveScanId(id),
    destinationId = com.fcg.core.model.DestinationId(destinationId),
    state = state,
    startedAtMillis = startedAtMillis,
    completedAtMillis = completedAtMillis,
    nextPageToken = nextPageToken,
    pagesScanned = pagesScanned,
    itemsSeen = itemsSeen,
    itemsReconstructed = itemsReconstructed,
    lastErrorCategory = lastErrorCategory,
    redactedDetail = redactedDetail,
    updatedAtMillis = updatedAtMillis,
)

fun ArchiveScanRecord.toEntity(): ArchiveScanEntity = ArchiveScanEntity(
    id = id.value,
    destinationId = destinationId.value,
    state = state,
    startedAtMillis = startedAtMillis,
    completedAtMillis = completedAtMillis,
    nextPageToken = nextPageToken,
    pagesScanned = pagesScanned,
    itemsSeen = itemsSeen,
    itemsReconstructed = itemsReconstructed,
    lastErrorCategory = lastErrorCategory,
    redactedDetail = redactedDetail,
    updatedAtMillis = updatedAtMillis,
)

fun LocalSourceStateEntity.toModel(): LocalSourceState = LocalSourceState(
    sourceKind = sourceKind,
    permissionState = permissionState,
    availableCategories = availableCategoriesCsv.split(',')
        .mapNotNull { token -> token.trim().takeIf { it.isNotEmpty() }?.let { runCatching { MediaCategory.valueOf(it) }.getOrNull() } }
        .toSet(),
    lastScanAtMillis = lastScanAtMillis,
)

fun LocalSourceState.toEntity(): LocalSourceStateEntity = LocalSourceStateEntity(
    sourceKind = sourceKind,
    permissionState = permissionState,
    availableCategoriesCsv = availableCategories.map { it.name }.sorted().joinToString(","),
    lastScanAtMillis = lastScanAtMillis,
)

data class LocalSourceState(
    val sourceKind: com.fcg.core.model.LocalSourceKind,
    val permissionState: com.fcg.core.model.MediaPermissionState,
    val availableCategories: Set<MediaCategory>,
    val lastScanAtMillis: Long,
)

data class RestoreRecord(
    val id: String,
    val workItemId: String,
    val remoteBackupId: RemoteBackupId,
    val destinationId: DestinationId,
    val targetLocationRef: String,
    val localMediaId: LocalMediaId,
    val targetIdentity: String,
    val restoredAtMillis: Long,
)

data class ArchiveScanRecord(
    val id: com.fcg.core.model.ArchiveScanId,
    val destinationId: com.fcg.core.model.DestinationId,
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
