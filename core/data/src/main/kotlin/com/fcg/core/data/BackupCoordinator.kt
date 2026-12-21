package com.fcg.core.data

import com.fcg.core.model.BackupPolicyEngine
import com.fcg.core.model.DestinationId
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.HashState
import com.fcg.core.model.LocalContentAccess
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.MediaPermissionState
import com.fcg.core.model.NetworkPolicy
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.SourceFingerprint
import com.fcg.core.model.TimeProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * High-level queue entry points that hash the original with bounded memory, enforce explicit
 * selection / rule policies and hand validated fingerprints to [BackupQueueRepository].
 */
class BackupCoordinator(
    private val contentAccess: LocalContentAccess,
    private val queueRepository: BackupQueueRepository,
    private val localMediaRepository: LocalMediaRepository,
    private val destinationRepository: DestinationRepository,
    private val backupRuleRepository: BackupRuleRepository,
    @Suppress("unused") private val timeProvider: TimeProvider,
) {
    suspend fun queueManualUpload(
        localMediaId: LocalMediaId,
        destinationId: DestinationId,
        networkPolicy: NetworkPolicy,
        chargingOnly: Boolean,
        explicitNewVersionNonce: String? = null,
    ): UploadEnqueueResult {
        val item = localMediaRepository.getById(localMediaId)
            ?: return UploadEnqueueResult.Rejected(ErrorCategory.LOCAL_SOURCE_MISSING, "Local media was not found")
        val destination = destinationRepository.getById(destinationId)
            ?: return UploadEnqueueResult.Rejected(ErrorCategory.DESTINATION_UNAVAILABLE, "Destination was not found")
        val policy = BackupPolicyEngine.evaluateManual(item, explicitlySelected = true)
        if (!policy.eligible) {
            return UploadEnqueueResult.Rejected(category = null, detail = policy.reason ?: "Item not eligible")
        }
        if (!destination.canAcceptNewWork) {
            return UploadEnqueueResult.Rejected(
                ErrorCategory.DESTINATION_UNAVAILABLE,
                "Destination is not active and verified for new backups",
            )
        }
        return when (val hashed = hashForUpload(item)) {
            is HashOutcome.Failed -> UploadEnqueueResult.Rejected(hashed.category, hashed.detail)
            is HashOutcome.Hashed -> queueRepository.enqueueManualUpload(
                item = hashed.item,
                destination = destination,
                fingerprint = hashed.fingerprint,
                networkPolicy = networkPolicy,
                chargingOnly = chargingOnly,
                explicitNewVersionNonce = explicitNewVersionNonce,
            )
        }
    }

    suspend fun queueAutomaticUpload(
        localMediaId: LocalMediaId,
        destinationId: DestinationId,
        isNewlyDiscovered: Boolean,
    ): UploadEnqueueResult {
        val item = localMediaRepository.getById(localMediaId)
            ?: return UploadEnqueueResult.Rejected(ErrorCategory.LOCAL_SOURCE_MISSING, "Local media was not found")
        val destination = destinationRepository.getById(destinationId)
            ?: return UploadEnqueueResult.Rejected(ErrorCategory.DESTINATION_UNAVAILABLE, "Destination was not found")
        if (!destination.canAcceptNewWork) {
            return UploadEnqueueResult.Rejected(
                ErrorCategory.DESTINATION_UNAVAILABLE,
                "Destination is not active and verified for new backups",
            )
        }
        val eligibility = backupRuleRepository.evaluateAutomatic(item, isNewlyDiscovered)
        if (!eligibility.eligible) {
            return UploadEnqueueResult.Rejected(category = null, detail = eligibility.reason ?: "Not eligible")
        }
        return when (val hashed = hashForUpload(item)) {
            is HashOutcome.Failed -> UploadEnqueueResult.Rejected(hashed.category, hashed.detail)
            is HashOutcome.Hashed -> queueRepository.enqueueAutomaticUpload(
                item = hashed.item,
                destination = destination,
                fingerprint = hashed.fingerprint,
                isNewlyDiscovered = isNewlyDiscovered,
            )
        }
    }

    suspend fun queueRestore(
        remoteBackupId: RemoteBackupId,
        targetLocationRef: String,
        networkPolicy: NetworkPolicy,
        chargingOnly: Boolean,
        explicitDuplicateRequested: Boolean = false,
        explicitDuplicateNonce: String? = null,
    ): RestoreEnqueueResult = queueRepository.enqueueRestore(
        remoteBackupId = remoteBackupId,
        targetLocationRef = targetLocationRef,
        networkPolicy = networkPolicy,
        chargingOnly = chargingOnly,
        explicitDuplicateRequested = explicitDuplicateRequested,
        explicitDuplicateNonce = explicitDuplicateNonce,
    )

    suspend fun queueVerifyRemote(
        remoteBackupId: RemoteBackupId,
        destinationId: DestinationId,
        networkPolicy: NetworkPolicy,
        chargingOnly: Boolean,
        requestNonce: String? = null,
    ): VerifyRemoteEnqueueResult = queueRepository.enqueueVerifyRemote(
        remoteBackupId = remoteBackupId,
        destinationId = destinationId,
        networkPolicy = networkPolicy,
        chargingOnly = chargingOnly,
        requestNonce = requestNonce,
    )

    suspend fun queueDeleteRemote(
        remoteBackupId: RemoteBackupId,
        networkPolicy: NetworkPolicy,
        chargingOnly: Boolean,
    ): DeleteRemoteEnqueueResult = queueRepository.enqueueDeleteRemote(
        remoteBackupId = remoteBackupId,
        networkPolicy = networkPolicy,
        chargingOnly = chargingOnly,
    )

    suspend fun queueReconcile(
        destinationId: DestinationId,
        networkPolicy: NetworkPolicy,
        chargingOnly: Boolean,
        requestNonce: String? = null,
    ): ReconcileEnqueueResult = queueRepository.enqueueReconcile(
        destinationId = destinationId,
        networkPolicy = networkPolicy,
        chargingOnly = chargingOnly,
        requestNonce = requestNonce,
    )

    private sealed interface HashOutcome {
        data class Hashed(val item: LocalMediaItem, val fingerprint: SourceFingerprint) : HashOutcome
        data class Failed(val category: ErrorCategory, val detail: String) : HashOutcome
    }

    private suspend fun hashForUpload(item: LocalMediaItem): HashOutcome {
        if (item.permissionState == MediaPermissionState.DENIED) {
            return HashOutcome.Failed(ErrorCategory.PERMISSION_REVOKED, "Media permission is denied")
        }
        if (!item.isAvailableAsSource) {
            return HashOutcome.Failed(ErrorCategory.LOCAL_SOURCE_MISSING, "Local original is not accessible")
        }
        val descriptor = contentAccess.descriptor(item)
            ?: return HashOutcome.Failed(ErrorCategory.LOCAL_SOURCE_MISSING, "Local original is missing")
        val hash = withContext(Dispatchers.IO) {
            val stream = contentAccess.openStream(item)
                ?: return@withContext null
            stream.use { hashInputStream(it) }
        } ?: return HashOutcome.Failed(ErrorCategory.LOCAL_SOURCE_MISSING, "Local original cannot be opened")
        if (hash.bytesRead != descriptor.sizeBytes) {
            return HashOutcome.Failed(ErrorCategory.LOCAL_SOURCE_CHANGED, "Original changed while it was being read")
        }
        if (item.sizeBytes != null && item.sizeBytes != hash.bytesRead) {
            return HashOutcome.Failed(ErrorCategory.LOCAL_SOURCE_CHANGED, "Original size differs from the catalogue")
        }
        if (item.sha256 != null && !item.sha256.equals(hash.sha256, ignoreCase = true)) {
            return HashOutcome.Failed(ErrorCategory.LOCAL_SOURCE_CHANGED, "Original content differs from the catalogue")
        }
        localMediaRepository.recordContentHash(item.id, hash.sha256, hash.bytesRead)
        val updatedItem = item.copy(
            sizeBytes = hash.bytesRead,
            sha256 = hash.sha256,
            hashState = HashState.COMPUTED,
        )
        return HashOutcome.Hashed(
            item = updatedItem,
            fingerprint = SourceFingerprint(item.sourceIdentity, hash.sha256, hash.bytesRead),
        )
    }
}
