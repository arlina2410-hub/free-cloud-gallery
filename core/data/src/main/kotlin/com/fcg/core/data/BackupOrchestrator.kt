package com.fcg.core.data

import androidx.room.withTransaction
import com.fcg.core.database.FcgDatabase
import com.fcg.core.database.RestoreRecordEntity
import com.fcg.core.database.toEntity
import com.fcg.core.database.toModel
import com.fcg.core.model.ArchiveMarker
import com.fcg.core.model.ArchiveMarkerCodec
import com.fcg.core.model.CompletionEvidence
import com.fcg.core.model.DeviceConditions
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.HashState
import com.fcg.core.model.IntegrityVerifier
import com.fcg.core.model.LocalContentAccess
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.NetworkPolicyEvaluator
import com.fcg.core.model.NoPreviewThumbnailGenerator
import com.fcg.core.model.PreflightOutcome
import com.fcg.core.model.PreviewThumbnail
import com.fcg.core.model.PreviewThumbnailGenerator
import com.fcg.core.model.RemoteBackupRecord
import com.fcg.core.model.RemoteBackupStatus
import com.fcg.core.model.RemoteFileMetadata
import com.fcg.core.model.RestorePreflight
import com.fcg.core.model.RestorePreflightInput
import com.fcg.core.model.RestoreWriteRequest
import com.fcg.core.model.RestoreWriteResult
import com.fcg.core.model.RetryPolicyConfig
import com.fcg.core.model.RetryStateMachine
import com.fcg.core.model.TimeProvider
import com.fcg.core.model.TransitionResult
import com.fcg.core.model.UploadPreflight
import com.fcg.core.model.WorkItem
import com.fcg.core.model.WorkOperation
import com.fcg.core.model.WorkState
import com.fcg.core.model.WorkStateMachine
import com.fcg.core.security.Redactor
import com.fcg.core.security.SafeLogger
import com.fcg.core.telegramapi.AuthFlowState
import com.fcg.core.telegramapi.ContentStreamProvider
import com.fcg.core.telegramapi.GatewayError
import com.fcg.core.telegramapi.GatewayResult
import com.fcg.core.telegramapi.RemoteAvailabilityStatus
import com.fcg.core.telegramapi.RemoteUploadRequest
import com.fcg.core.telegramapi.TelegramGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

class LeaseLostException : IllegalStateException("Worker no longer owns the work lease")

private class LocalStreamUnavailableException : Exception("Local original stream is unavailable")

/**
 * Executes queued upload, restore, remote verification, explicit remote deletion and availability
 * reconciliation work against the provider-neutral [TelegramGateway] boundary.
 *
 * Guarantees enforced here:
 * - work is lease-owned; expired leases are recovered to QUEUED without false confirmation;
 * - network/charging constraints and authorization are re-evaluated at run time;
 * - original bytes are streamed without compression/transcoding; SHA-256 and size are verified;
 * - upload confirmation and remote-reference persistence commit in one database transaction;
 * - ambiguous uploads reconcile via the stable client token instead of duplicating remote copies;
 * - restore bytes are staged, verified, then published; a retry adopts an exact-byte matching
 *   published file left by process death rather than creating a duplicate; failures never mark
 *   restore COMPLETED;
 * - remote verification, deletion and reconciliation mutate remote records only with the matching
 *   operation-specific evidence, and deletion/reconciliation never delete local media.
 */
class BackupOrchestrator(
    private val database: FcgDatabase,
    private val gateway: TelegramGateway,
    private val contentAccess: LocalContentAccess,
    private val deviceConditions: DeviceConditions,
    private val timeProvider: TimeProvider,
    private val queueRepository: BackupQueueRepository,
    internal val workerId: String = "fcg-worker-${UUID.randomUUID()}",
    private val retryPolicyConfig: RetryPolicyConfig = RetryPolicyConfig(),
    private val leaseDurationMillis: Long = 10 * 60 * 1000L,
    private val logger: SafeLogger? = null,
    private val previewThumbnailGenerator: PreviewThumbnailGenerator = NoPreviewThumbnailGenerator,
) {
    private val workDao = database.workDao()
    private val backupDao = database.remoteBackupDao()
    private val localDao = database.localMediaDao()
    private val destinationDao = database.destinationDao()
    private val restoreDao = database.restoreRecordDao()
    private val archiveReconciliation = ArchiveReconstructionService(database, gateway, timeProvider)

    data class PumpResult(
        val recoveredLeases: Int,
        val attemptedTransfers: Int,
    )

    suspend fun pump(maxTransfers: Int = 4): PumpResult {
        val recovered = queueRepository.recoverExpiredLeases(timeProvider.nowMillis())
        if (queueRepository.isPaused()) return PumpResult(recovered, 0)
        val now = timeProvider.nowMillis()
        val scanLimit = maxOf(maxTransfers * 4, 32).coerceAtMost(200)
        val candidates = workDao.selectDue(BackupQueueRepository.DUE_STATES, now, scanLimit).map { it.toModel() }
        var attempted = 0
        for (candidate in candidates) {
            if (attempted >= maxTransfers) break
            if (queueRepository.isPaused()) break
            val claimNow = timeProvider.nowMillis()
            val claimed = workDao.acquireLease(
                id = candidate.id.value,
                owner = workerId,
                now = claimNow,
                expiresAt = claimNow + leaseDurationMillis,
            )
            if (claimed == 0) continue
            val leased = workDao.getById(candidate.id.value)?.toModel() ?: continue
            var startedTransfer = false
            try {
                startedTransfer = when (leased.operation) {
                    WorkOperation.UPLOAD -> processUpload(leased)
                    WorkOperation.RESTORE -> processRestore(leased)
                    WorkOperation.VERIFY_REMOTE -> processVerifyRemote(leased)
                    WorkOperation.DELETE_REMOTE -> processDeleteRemote(leased)
                    WorkOperation.RECONCILE -> processReconcile(leased)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: LeaseLostException) {
                // Another path changed the item (e.g. cancellation); leave persisted state intact.
            } catch (e: Throwable) {
                logger?.error("Work item failed unexpectedly", e)
                try {
                    failOwned(
                        item = leased,
                        category = ErrorCategory.UNKNOWN_REDACTED,
                        detail = "${e::class.java.simpleName}: ${e.message.orEmpty()}",
                    )
                } catch (e2: CancellationException) {
                    throw e2
                } catch (_: Throwable) {
                    // The lease will expire and recovery will requeue it without confirmation.
                }
            }
            if (startedTransfer) attempted++
        }
        return PumpResult(recovered, attempted)
    }

    /**
     * Returns the leased item if constraints and authorization allow proceeding; otherwise records
     * WAITING_CONSTRAINTS or AUTH_REQUIRED and returns null without consuming a transfer attempt.
     */
    private suspend fun preconditionsMet(leased: WorkItem): WorkItem? {
        val evaluation = NetworkPolicyEvaluator.evaluate(
            policy = leased.networkPolicy,
            networkState = deviceConditions.networkState(),
            chargingOnly = leased.chargingOnly,
            isCharging = deviceConditions.isCharging(),
        )
        if (!evaluation.allowed) {
            val category = evaluation.category ?: ErrorCategory.NETWORK_UNAVAILABLE
            val detail = evaluation.detail ?: category.userMessage
            if (leased.state == WorkState.WAITING_CONSTRAINTS) {
                releaseWaitingOwned(leased, category, detail)
            } else {
                transitionOwned(leased, WorkState.WAITING_CONSTRAINTS, errorCategory = category, detail = detail)
            }
            return null
        }
        val authResult = gateway.authStatus()
        if (authResult is GatewayResult.Failure) {
            stopForAuth(leased, ErrorCategory.AUTH_REQUIRED, authResult.error.safeDetail ?: "Authorization status unavailable")
            return null
        }
        val auth = (authResult as GatewayResult.Success).value
        when (auth.state) {
            AuthFlowState.CONNECTED -> return leased
            AuthFlowState.SESSION_EXPIRED -> {
                stopForAuth(leased, ErrorCategory.SESSION_EXPIRED, auth.safeDetail ?: "Telegram session expired")
                return null
            }
            AuthFlowState.SESSION_REVOKED -> {
                stopForAuth(leased, ErrorCategory.SESSION_REVOKED, auth.safeDetail ?: "Telegram session revoked")
                return null
            }
            AuthFlowState.UNAVAILABLE -> {
                stopForAuth(leased, ErrorCategory.AUTH_REQUIRED, auth.safeDetail ?: "Telegram integration is not configured")
                return null
            }
            else -> {
                stopForAuth(leased, ErrorCategory.AUTH_REQUIRED, auth.safeDetail ?: "Telegram authorization is required")
                return null
            }
        }
    }

    private suspend fun stopForAuth(item: WorkItem, category: ErrorCategory, detail: String) {
        if (item.state == WorkState.AUTH_REQUIRED) {
            releaseWaitingOwned(item, category, detail)
        } else {
            transitionOwned(item, WorkState.AUTH_REQUIRED, errorCategory = category, detail = detail)
        }
    }

    private suspend fun processUpload(leased: WorkItem): Boolean {
        var item = preconditionsMet(leased) ?: return false
        val local = item.localMediaId?.let { localDao.getById(it.value)?.toModel() }
        val destination = item.destinationId?.let { destinationDao.getById(it.value)?.toModel() }
        val destinationId = item.destinationId
        val backupId = item.newRemoteBackupId
        if (local == null || destination == null || destinationId == null || backupId == null) {
            val result = failOwned(
                item,
                if (local == null) ErrorCategory.LOCAL_SOURCE_MISSING else ErrorCategory.DESTINATION_UNAVAILABLE,
                detail = "Queued upload is missing local media or destination",
            )
            return result != null
        }
        item = transitionOwned(item, WorkState.PREPARING) { current ->
            current.copy(attemptCount = current.attemptCount + 1, progressBytes = 0, totalBytes = local.sizeBytes)
        }
        when (val preflight = UploadPreflight.evaluate(local, destination)) {
            PreflightOutcome.Ready -> Unit
            is PreflightOutcome.Blocked -> {
                failOwned(item, preflight.category, detail = preflight.detail)
                return true
            }
            is PreflightOutcome.Wait -> {
                failOwned(item, preflight.category, detail = preflight.detail)
                return true
            }
        }
        val descriptor = contentAccess.descriptor(local)
        if (descriptor == null) {
            failOwned(item, ErrorCategory.LOCAL_SOURCE_MISSING, detail = "Local original is no longer available")
            return true
        }
        if (local.sizeBytes != null && descriptor.sizeBytes != local.sizeBytes) {
            failOwned(item, ErrorCategory.LOCAL_SOURCE_CHANGED, detail = "Original size differs from the catalogue")
            return true
        }
        val hash = withContext(Dispatchers.IO) {
            val stream = contentAccess.openStream(local)
                ?: return@withContext null
            stream.use { hashInputStream(it) }
        }
        if (hash == null) {
            failOwned(item, ErrorCategory.LOCAL_SOURCE_MISSING, detail = "Local original could not be opened")
            return true
        }
        if (hash.bytesRead != descriptor.sizeBytes ||
            (local.sizeBytes != null && hash.bytesRead != local.sizeBytes)
        ) {
            failOwned(item, ErrorCategory.LOCAL_SOURCE_CHANGED, detail = "Original changed while it was being read")
            return true
        }
        if (local.sha256 != null && !local.sha256.equals(hash.sha256, ignoreCase = true)) {
            failOwned(item, ErrorCategory.LOCAL_SOURCE_CHANGED, detail = "Original content differs from the catalogue")
            return true
        }
        localDao.updateHash(local.id.value, hash.sha256, HashState.COMPUTED, hash.bytesRead)
        val updatedLocal = local.copy(sha256 = hash.sha256, hashState = HashState.COMPUTED, sizeBytes = hash.bytesRead)

        val marker = try {
            ArchiveMarkerCodec.encode(
                ArchiveMarker(
                    backupId = backupId,
                    originalDisplayName = updatedLocal.displayName,
                    originalSizeBytes = hash.bytesRead,
                    originalSha256 = hash.sha256,
                    originalMimeType = updatedLocal.mimeType,
                    originalCaptureDateMillis = updatedLocal.captureDateMillis,
                ),
            )
        } catch (e: IllegalArgumentException) {
            failOwned(item, ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE, detail = "Original filename cannot be represented safely")
            return true
        }

        item = transitionOwned(item, WorkState.UPLOADING) { current ->
            current.copy(totalBytes = hash.bytesRead, progressBytes = 0)
        }
        val reconcile = gateway.findByClientToken(destinationId, destination.remotePeerId, item.clientToken)
        var receipt = when (reconcile) {
            is GatewayResult.Failure -> {
                failOwned(item, reconcile.error.category, reconcile.error.retryAfterSeconds, reconcile.error.safeDetail)
                return true
            }
            is GatewayResult.Success -> reconcile.value
        }
        if (receipt == null) {
            val preview = generatePreviewThumbnail(updatedLocal)
            val request = RemoteUploadRequest(
                destinationId = destinationId,
                destinationPeerId = destination.remotePeerId,
                clientToken = item.clientToken,
                marker = marker,
                originalDisplayName = updatedLocal.displayName,
                mimeType = updatedLocal.mimeType,
                sizeBytes = hash.bytesRead,
                sha256 = hash.sha256,
                content = ContentStreamProvider {
                    contentAccess.openStream(updatedLocal) ?: throw LocalStreamUnavailableException()
                },
                thumbnail = preview,
            )
            when (val upload = gateway.uploadOriginal(request)) {
                is GatewayResult.Failure -> {
                    failOwned(item, upload.error.category, upload.error.retryAfterSeconds, upload.error.safeDetail)
                    return true
                }
                is GatewayResult.Success -> receipt = upload.value
            }
        }
        val resolvedReceipt = receipt ?: run {
            failOwned(item, ErrorCategory.UNKNOWN_REDACTED, detail = "Gateway returned no upload receipt")
            return true
        }
        val reference = resolvedReceipt.reference
        if (reference.destinationId != destinationId || reference.remotePeerId != destination.remotePeerId) {
            failOwned(item, ErrorCategory.INTEGRITY_MISMATCH, detail = "Remote reference does not match the requested destination")
            return true
        }
        item = transitionOwned(item, WorkState.VERIFYING) { current ->
            current.copy(progressBytes = hash.bytesRead, totalBytes = hash.bytesRead)
        }
        val integrity = IntegrityVerifier.evaluateRemoteUpload(
            localSizeBytes = hash.bytesRead,
            localSha256 = hash.sha256,
            remote = resolvedReceipt.remoteMetadata ?: RemoteFileMetadata(),
            capabilities = destination.capabilities,
            nowMillis = timeProvider.nowMillis(),
        )
        val integrityEvidence = integrity.evidence
        if (integrity.mismatch || integrityEvidence == null) {
            failOwned(
                item,
                ErrorCategory.INTEGRITY_MISMATCH,
                detail = integrity.detail ?: "Remote content could not be verified",
            )
            return true
        }
        val confirmNow = timeProvider.nowMillis()
        val record = RemoteBackupRecord(
            id = backupId,
            localMediaId = updatedLocal.id,
            destinationId = destinationId,
            remoteReference = reference,
            sourceIdentity = updatedLocal.sourceIdentity,
            originalDisplayName = updatedLocal.displayName,
            originalMimeType = updatedLocal.mimeType,
            originalSizeBytes = hash.bytesRead,
            originalCaptureDateMillis = updatedLocal.captureDateMillis,
            uploadedAtMillis = confirmNow,
            originalSha256 = hash.sha256,
            integrity = integrityEvidence,
            status = RemoteBackupStatus.CONFIRMED,
            confirmedAtMillis = confirmNow,
            lastVerifiedAtMillis = confirmNow,
            sourceSizeBytes = hash.bytesRead,
            sourceDateModifiedMillis = updatedLocal.dateModifiedMillis,
        )
        database.withTransaction {
            val current = workDao.getById(item.id.value)?.toModel() ?: throw LeaseLostException()
            if (!isLeaseOwnedByWorker(current, confirmNow) || current.state != WorkState.VERIFYING) {
                throw LeaseLostException()
            }
            val existingByReference = backupDao.getByRemoteIdentity(
                destinationId.value,
                reference.remotePeerId,
                reference.remoteMessageId,
            )
            if (existingByReference != null && existingByReference.id != backupId.value) {
                throw IllegalStateException("Remote reference is already associated with another backup record")
            }
            if (existingByReference == null) {
                backupDao.insert(record.toEntity())
            } else {
                backupDao.update(record.toEntity())
            }
            val transition = WorkStateMachine.transition(
                item = current,
                target = WorkState.CONFIRMED,
                nowMillis = confirmNow,
                completion = CompletionEvidence(remoteAccepted = true, remoteReferencePersisted = true),
            )
            when (transition) {
                is TransitionResult.Accepted -> workDao.update(transition.item.toEntity())
                is TransitionResult.Rejected -> throw IllegalStateException(transition.reason)
            }
        }
        return true
    }

    /**
     * Generates an optional bounded preview for image originals. The generator only reads the
     * original; any failure or non-image content simply skips the preview and never blocks or
     * alters the original upload.
     */
    private suspend fun generatePreviewThumbnail(item: LocalMediaItem): PreviewThumbnail? {
        return try {
            previewThumbnailGenerator.generate(item.mimeType) {
                contentAccess.openStream(item)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun processRestore(leased: WorkItem): Boolean {
        var item = preconditionsMet(leased) ?: return false
        val remoteId = item.remoteBackupId
        val destinationId = item.destinationId
        val targetRef = item.restoreTargetLocationRef
        if (remoteId == null || destinationId == null || targetRef.isNullOrBlank()) {
            failOwned(item, ErrorCategory.REMOTE_UNAVAILABLE, detail = "Queued restore is missing required metadata")
            return true
        }
        item = transitionOwned(item, WorkState.PREPARING) { current ->
            current.copy(attemptCount = current.attemptCount + 1, progressBytes = 0)
        }
        val remote = backupDao.getById(remoteId.value)?.toModel()
        if (remote == null) {
            failOwned(item, ErrorCategory.REMOTE_UNAVAILABLE, detail = "Remote backup record was not found")
            return true
        }
        val destination = destinationDao.getById(destinationId.value)?.toModel()
        if (destination == null) {
            failOwned(item, ErrorCategory.DESTINATION_UNAVAILABLE, detail = "Restore destination was not found")
            return true
        }
        val existingRestore = restoreDao.getLatestForTarget(remoteId.value, targetRef) != null
        val storageBytes = contentAccess.availableStorageBytes()
        val preflight = RestorePreflight.evaluate(
            RestorePreflightInput(
                remote = remote,
                destination = destination,
                availableStorageBytes = storageBytes,
                existingLocalCopyForSameTarget = existingRestore,
                explicitDuplicateRequested = item.explicitDuplicateRequested,
            ),
        )
        when (preflight) {
            PreflightOutcome.Ready -> Unit
            is PreflightOutcome.Blocked -> {
                failOwned(item, preflight.category, detail = preflight.detail)
                return true
            }
            is PreflightOutcome.Wait -> {
                failOwned(item, preflight.category, detail = preflight.detail)
                return true
            }
        }
        item = transitionOwned(item, WorkState.DOWNLOADING) { current ->
            current.copy(totalBytes = remote.originalSizeBytes, progressBytes = 0)
        }
        val staging = try {
            contentAccess.createTransferStagingFile()
        } catch (e: Exception) {
            failOwned(item, ErrorCategory.STORAGE_LOW, detail = "Could not create staging file")
            return true
        }
        var stagingStreamClosed = false
        try {
            val download = gateway.downloadOriginal(remote.remoteReference, staging.outputStream)
            try {
                staging.outputStream.close()
                stagingStreamClosed = true
            } catch (_: Exception) {
                // Verified below from the staged file on disk; a close failure prevents publish.
                failOwned(item, ErrorCategory.STORAGE_LOW, detail = "Could not finalize staged download")
                return true
            }
            when (download) {
                is GatewayResult.Failure -> {
                    failOwned(item, download.error.category, download.error.retryAfterSeconds, download.error.safeDetail)
                    return true
                }
                is GatewayResult.Success -> Unit
            }
            val receipt = (download as GatewayResult.Success).value
            val staged = withContext(Dispatchers.IO) {
                staging.openInput().use { hashInputStream(it) }
            }
            val receiptHashMatches = receipt.sha256 == null ||
                receipt.sha256.equals(staged.sha256, ignoreCase = true)
            val valid = receipt.bytesWritten == staged.bytesRead &&
                IntegrityVerifier.verifyRestoredContent(
                    expectedSizeBytes = remote.originalSizeBytes,
                    expectedSha256 = remote.originalSha256,
                    actualSizeBytes = staged.bytesRead,
                    actualSha256 = staged.sha256,
                ) &&
                receiptHashMatches
            if (!valid) {
                failOwned(item, ErrorCategory.INTEGRITY_MISMATCH, detail = "Downloaded content failed verification")
                return true
            }
            item = transitionOwned(item, WorkState.VERIFYING) { current ->
                current.copy(progressBytes = staged.bytesRead)
            }
            val writeNow = timeProvider.nowMillis()
            val writeResult: RestoreWriteResult = try {
                staging.openInput().use { input ->
                    contentAccess.writeRestoredFile(
                        RestoreWriteRequest(
                            remoteBackupId = remoteId,
                            targetLocationRef = targetRef,
                            originalDisplayName = remote.originalDisplayName,
                            mimeType = remote.originalMimeType,
                            expectedSizeBytes = remote.originalSizeBytes,
                            expectedSha256 = remote.originalSha256 ?: staged.sha256,
                            explicitDuplicateRequested = item.explicitDuplicateRequested,
                            nowMillis = writeNow,
                            content = input,
                            reuseVerifiedExistingFile = true,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failOwned(item, ErrorCategory.UNKNOWN_REDACTED, detail = "Restore write failed: ${e.message.orEmpty()}")
                return true
            }
            when (writeResult) {
                is RestoreWriteResult.Conflict -> {
                    failOwned(item, ErrorCategory.LOCAL_DESTINATION_CONFLICT, detail = "A different local file already exists at the restore target")
                }
                is RestoreWriteResult.Failed -> {
                    failOwned(item, writeResult.category, detail = writeResult.detail)
                }
                is RestoreWriteResult.Written -> {
                    val restoredLocal = writeResult.localItem.copy(
                        accessState = com.fcg.core.model.LocalAccessState.ACCESSIBLE,
                        permissionState = com.fcg.core.model.MediaPermissionState.FULL,
                        sizeBytes = staged.bytesRead,
                        sha256 = staged.sha256,
                        hashState = HashState.COMPUTED,
                        lastIndexedAtMillis = writeNow,
                    )
                    val completeNow = timeProvider.nowMillis()
                    database.withTransaction {
                        val current = workDao.getById(item.id.value)?.toModel() ?: throw LeaseLostException()
                        if (!isLeaseOwnedByWorker(current, completeNow) || current.state != WorkState.VERIFYING) {
                            throw LeaseLostException()
                        }
                        val existingLocal = localDao.getById(restoredLocal.id.value)?.toModel()
                        val mergedLocal = restoredLocal.copy(
                            // Hiding is a local visibility choice; restore/adoption must not reveal a
                            // previously hidden catalogue item or overwrite its hidden state.
                            hidden = existingLocal?.hidden ?: restoredLocal.hidden,
                        )
                        if (existingLocal == null) {
                            localDao.insert(mergedLocal.toEntity())
                        } else {
                            localDao.update(mergedLocal.toEntity())
                        }
                        val restoreRecord = RestoreRecordEntity(
                            id = "rr_${current.id.value}",
                            workItemId = current.id.value,
                            remoteBackupId = remote.id.value,
                            destinationId = destinationId.value,
                            targetLocationRef = targetRef,
                            localMediaId = mergedLocal.id.value,
                            targetIdentity = writeResult.targetIdentity,
                            restoredAtMillis = writeNow,
                        )
                        if (restoreDao.insertIgnore(restoreRecord) == -1L) {
                            restoreDao.update(restoreRecord)
                        }
                        backupDao.linkLocalMediaIfUnlinked(remote.id.value, restoredLocal.id.value)
                        val transition = WorkStateMachine.transition(
                            item = current,
                            target = WorkState.COMPLETED,
                            nowMillis = completeNow,
                            completion = CompletionEvidence(localRestorePersisted = true),
                        )
                        when (transition) {
                            is TransitionResult.Accepted -> workDao.update(transition.item.toEntity())
                            is TransitionResult.Rejected -> throw IllegalStateException(transition.reason)
                        }
                    }
                }
            }
            return true
        } finally {
            if (!stagingStreamClosed) {
                try {
                    staging.outputStream.close()
                } catch (_: Exception) {
                    // Best-effort close before deleting the unpublished staging file.
                }
            }
            staging.delete()
        }
    }

    private suspend fun processVerifyRemote(leased: WorkItem): Boolean {
        var item = preconditionsMet(leased) ?: return false
        val remoteId = item.remoteBackupId
        val destinationId = item.destinationId
        if (remoteId == null || destinationId == null) {
            failOwned(item, ErrorCategory.REMOTE_UNAVAILABLE, detail = "Queued remote verification is missing metadata")
            return true
        }
        item = transitionOwned(item, WorkState.PREPARING) { current ->
            current.copy(attemptCount = current.attemptCount + 1, progressBytes = 0)
        }
        if (destinationDao.getById(destinationId.value) == null) {
            failOwned(item, ErrorCategory.DESTINATION_UNAVAILABLE, detail = "Verification destination was not found")
            return true
        }
        val remote = backupDao.getById(remoteId.value)?.toModel()
        if (remote == null) {
            failOwned(item, ErrorCategory.REMOTE_UNAVAILABLE, detail = "Remote backup record was not found")
            return true
        }
        if (remote.destinationId != destinationId) {
            failOwned(item, ErrorCategory.DESTINATION_UNAVAILABLE, detail = "Remote backup destination does not match")
            return true
        }
        if (remote.status == RemoteBackupStatus.DELETED_REMOTE) {
            failOwned(item, ErrorCategory.REMOTE_UNAVAILABLE, detail = "Remote backup was already deleted")
            return true
        }
        item = transitionOwned(item, WorkState.VERIFYING)
        val availability = when (val result = gateway.checkRemoteAvailability(remote.remoteReference)) {
            is GatewayResult.Failure -> {
                failOwned(item, result.error.category, result.error.retryAfterSeconds, result.error.safeDetail)
                return true
            }
            is GatewayResult.Success -> result.value
        }
        val now = timeProvider.nowMillis()
        database.withTransaction {
            val current = workDao.getById(item.id.value)?.toModel() ?: throw LeaseLostException()
            if (!isLeaseOwnedByWorker(current, now) || current.state != WorkState.VERIFYING) {
                throw LeaseLostException()
            }
            val currentRemote = backupDao.getById(remoteId.value)?.toModel()
                ?: throw IllegalStateException("Remote backup record disappeared during verification")
            if (currentRemote.destinationId != destinationId) {
                throw IllegalStateException("Remote backup destination changed during verification")
            }
            val updatedRemote = when (availability) {
                RemoteAvailabilityStatus.AVAILABLE -> when (currentRemote.status) {
                    RemoteBackupStatus.CONFIRMED,
                    RemoteBackupStatus.REMOTE_UNAVAILABLE,
                    -> currentRemote.markRemoteVerified(now)
                    RemoteBackupStatus.DELETED_REMOTE -> currentRemote
                }
                RemoteAvailabilityStatus.MISSING,
                RemoteAvailabilityStatus.ACCESS_DENIED,
                -> if (currentRemote.status == RemoteBackupStatus.CONFIRMED) {
                    currentRemote.markRemoteUnavailable(now)
                } else {
                    currentRemote
                }
                RemoteAvailabilityStatus.UNKNOWN -> currentRemote
            }
            if (updatedRemote != currentRemote) {
                backupDao.update(updatedRemote.toEntity())
            }
            val transition = WorkStateMachine.transition(
                item = current,
                target = WorkState.COMPLETED,
                nowMillis = now,
                completion = CompletionEvidence(remoteAvailabilityChecked = true),
            )
            when (transition) {
                is TransitionResult.Accepted -> workDao.update(transition.item.toEntity())
                is TransitionResult.Rejected -> throw IllegalStateException(transition.reason)
            }
        }
        return true
    }

    private suspend fun processDeleteRemote(leased: WorkItem): Boolean {
        var item = preconditionsMet(leased) ?: return false
        val remoteId = item.remoteBackupId
        val destinationId = item.destinationId
        if (remoteId == null || destinationId == null) {
            failOwned(item, ErrorCategory.REMOTE_UNAVAILABLE, detail = "Queued remote deletion is missing metadata")
            return true
        }
        item = transitionOwned(item, WorkState.PREPARING) { current ->
            current.copy(attemptCount = current.attemptCount + 1, progressBytes = 0)
        }
        val destination = destinationDao.getById(destinationId.value)?.toModel()
        if (destination == null) {
            failOwned(item, ErrorCategory.DESTINATION_UNAVAILABLE, detail = "Remote deletion destination was not found")
            return true
        }
        if (!destination.capabilities.canDelete) {
            failOwned(
                item,
                ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                detail = "Destination does not support remote deletion",
            )
            return true
        }
        val remote = backupDao.getById(remoteId.value)?.toModel()
        if (remote == null) {
            failOwned(item, ErrorCategory.REMOTE_UNAVAILABLE, detail = "Remote backup record was not found")
            return true
        }
        if (remote.destinationId != destinationId) {
            failOwned(item, ErrorCategory.DESTINATION_UNAVAILABLE, detail = "Remote backup destination does not match")
            return true
        }
        item = transitionOwned(item, WorkState.VERIFYING)
        if (remote.status != RemoteBackupStatus.DELETED_REMOTE) {
            val failure = when (val deletion = gateway.deleteRemote(remote.remoteReference)) {
                is GatewayResult.Success -> null
                is GatewayResult.Failure -> deletion.error
            }
            if (failure != null) {
                var confirmedMissing = false
                var reportedFailure: GatewayError = failure
                if (failure.category == ErrorCategory.REMOTE_UNAVAILABLE) {
                    when (val availability = gateway.checkRemoteAvailability(remote.remoteReference)) {
                        is GatewayResult.Success -> {
                            if (availability.value == RemoteAvailabilityStatus.MISSING) {
                                confirmedMissing = true
                            }
                        }
                        is GatewayResult.Failure -> reportedFailure = availability.error
                    }
                }
                if (!confirmedMissing) {
                    failOwned(
                        item,
                        reportedFailure.category,
                        reportedFailure.retryAfterSeconds,
                        reportedFailure.safeDetail,
                    )
                    return true
                }
            }
        }
        val now = timeProvider.nowMillis()
        database.withTransaction {
            val current = workDao.getById(item.id.value)?.toModel() ?: throw LeaseLostException()
            if (!isLeaseOwnedByWorker(current, now) || current.state != WorkState.VERIFYING) {
                throw LeaseLostException()
            }
            val currentRemote = backupDao.getById(remoteId.value)?.toModel()
                ?: throw IllegalStateException("Remote backup record disappeared during deletion")
            if (currentRemote.destinationId != destinationId) {
                throw IllegalStateException("Remote backup destination changed during deletion")
            }
            if (currentRemote.status != RemoteBackupStatus.DELETED_REMOTE) {
                backupDao.update(currentRemote.markDeletedRemote(now).toEntity())
            }
            val transition = WorkStateMachine.transition(
                item = current,
                target = WorkState.COMPLETED,
                nowMillis = now,
                completion = CompletionEvidence(remoteDeletionConfirmed = true),
            )
            when (transition) {
                is TransitionResult.Accepted -> workDao.update(transition.item.toEntity())
                is TransitionResult.Rejected -> throw IllegalStateException(transition.reason)
            }
        }
        return true
    }

    private suspend fun processReconcile(leased: WorkItem): Boolean {
        var item = preconditionsMet(leased) ?: return false
        val destinationId = item.destinationId
        if (destinationId == null) {
            failOwned(item, ErrorCategory.DESTINATION_UNAVAILABLE, detail = "Queued reconciliation is missing destination metadata")
            return true
        }
        item = transitionOwned(item, WorkState.PREPARING) { current ->
            current.copy(attemptCount = current.attemptCount + 1, progressBytes = 0)
        }
        if (destinationDao.getById(destinationId.value) == null) {
            failOwned(item, ErrorCategory.DESTINATION_UNAVAILABLE, detail = "Reconciliation destination was not found")
            return true
        }
        item = transitionOwned(item, WorkState.VERIFYING)
        val check = archiveReconciliation.checkRemoteAvailability(destinationId)
        check.error?.let { error ->
            failOwned(item, error.category, error.retryAfterSeconds, error.safeDetail)
            return true
        }
        val now = timeProvider.nowMillis()
        database.withTransaction {
            val current = workDao.getById(item.id.value)?.toModel() ?: throw LeaseLostException()
            if (!isLeaseOwnedByWorker(current, now) || current.state != WorkState.VERIFYING) {
                throw LeaseLostException()
            }
            archiveReconciliation.applyRemoteAvailability(destinationId, check, now)
            val transition = WorkStateMachine.transition(
                item = current,
                target = WorkState.COMPLETED,
                nowMillis = now,
                completion = CompletionEvidence(reconciliationCompleted = true),
            )
            when (transition) {
                is TransitionResult.Accepted -> workDao.update(transition.item.toEntity())
                is TransitionResult.Rejected -> throw IllegalStateException(transition.reason)
            }
        }
        return true
    }

    private fun isLeaseOwnedByWorker(item: WorkItem, nowMillis: Long): Boolean =
        item.leaseOwner == workerId && item.hasActiveLease(nowMillis)

    private suspend fun transitionOwned(
        item: WorkItem,
        target: WorkState,
        errorCategory: ErrorCategory? = null,
        detail: String? = null,
        completion: CompletionEvidence? = null,
        mutate: (WorkItem) -> WorkItem = { it },
    ): WorkItem = database.withTransaction {
        val now = timeProvider.nowMillis()
        val current = workDao.getById(item.id.value)?.toModel() ?: throw LeaseLostException()
        if (!isLeaseOwnedByWorker(current, now) || current.state != item.state) {
            throw LeaseLostException()
        }
        val result = WorkStateMachine.transition(
            item = current,
            target = target,
            nowMillis = now,
            errorCategory = errorCategory,
            redactedDetail = detail?.let { Redactor.redact(it) },
            completion = completion,
        )
        when (result) {
            is TransitionResult.Accepted -> {
                val updated = mutate(result.item)
                workDao.update(updated.toEntity())
                updated
            }
            is TransitionResult.Rejected -> throw IllegalStateException(result.reason)
        }
    }

    private suspend fun releaseWaitingOwned(item: WorkItem, category: ErrorCategory, detail: String) {
        database.withTransaction {
            val now = timeProvider.nowMillis()
            val current = workDao.getById(item.id.value)?.toModel() ?: throw LeaseLostException()
            if (!isLeaseOwnedByWorker(current, now) || current.state != item.state) {
                throw LeaseLostException()
            }
            val updated = current.copy(
                leaseOwner = null,
                leaseExpiresAtMillis = null,
                lastErrorCategory = category,
                redactedErrorDetail = Redactor.redact(detail),
                updatedAtMillis = now,
            )
            workDao.update(updated.toEntity())
        }
    }

    private suspend fun failOwned(
        item: WorkItem,
        category: ErrorCategory,
        retryAfterSeconds: Long? = null,
        detail: String? = null,
    ): WorkItem? {
        return database.withTransaction {
            val now = timeProvider.nowMillis()
            val current = workDao.getById(item.id.value)?.toModel() ?: return@withTransaction null
            if (!isLeaseOwnedByWorker(current, now)) return@withTransaction null
            val result = RetryStateMachine.applyFailure(
                item = current,
                category = category,
                nowMillis = now,
                config = retryPolicyConfig,
                serviceRetryAfterSeconds = retryAfterSeconds,
                redactedDetail = detail?.let { Redactor.redact(it) },
            )
            when (result) {
                is TransitionResult.Accepted -> {
                    workDao.update(result.item.toEntity())
                    result.item
                }
                is TransitionResult.Rejected -> {
                    logger?.warn("Failure transition rejected: ${result.reason}")
                    null
                }
            }
        }
    }
}
