package com.fcg.core.model

enum class WorkQueueSupport {
    SUPPORTED,
    UNSUPPORTED_DEFERRED,
}

enum class WorkOperation {
    UPLOAD,
    RESTORE,
    VERIFY_REMOTE,
    DELETE_REMOTE,
    RECONCILE;

    val queueSupport: WorkQueueSupport
        get() = when (this) {
            UPLOAD,
            RESTORE,
            VERIFY_REMOTE,
            DELETE_REMOTE,
            RECONCILE,
            -> WorkQueueSupport.SUPPORTED
        }

    val isQueueExecutable: Boolean
        get() = queueSupport == WorkQueueSupport.SUPPORTED
}

enum class WorkProvenance {
    MANUAL,
    AUTOMATIC_RULE,
    RESTORE,
    RECONCILE,
    VERIFY,
    DELETE,
}

/**
 * Persisted queue states corresponding to the truthful states required by PRD FR-065.
 * Upload work becomes CONFIRMED only from VERIFYING with remote-confirmation evidence.
 * Restore, remote verification, explicit remote deletion and reconciliation work become
 * COMPLETED only from VERIFYING with operation-specific completion evidence.
 */
enum class WorkState {
    QUEUED,
    WAITING_CONSTRAINTS,
    PREPARING,
    UPLOADING,
    DOWNLOADING,
    VERIFYING,
    CONFIRMED,
    COMPLETED,
    RETRY_WAIT,
    FAILED,
    PAUSED,
    CANCELLED,
    LOCAL_MISSING,
    AUTH_REQUIRED,
}

data class CompletionEvidence(
    val remoteAccepted: Boolean = false,
    val remoteReferencePersisted: Boolean = false,
    val localRestorePersisted: Boolean = false,
    val integrityMismatch: Boolean = false,
    val remoteAvailabilityChecked: Boolean = false,
    val remoteDeletionConfirmed: Boolean = false,
    val reconciliationCompleted: Boolean = false,
)

data class WorkItem(
    val id: WorkItemId,
    val operation: WorkOperation,
    val provenance: WorkProvenance,
    val localMediaId: LocalMediaId? = null,
    val remoteBackupId: RemoteBackupId? = null,
    val newRemoteBackupId: RemoteBackupId? = null,
    val destinationId: DestinationId? = null,
    val state: WorkState = WorkState.QUEUED,
    val attemptCount: Int = 0,
    val lastErrorCategory: ErrorCategory? = null,
    val redactedErrorDetail: String? = null,
    val nextAttemptAtMillis: Long? = null,
    val progressBytes: Long = 0L,
    val totalBytes: Long? = null,
    val networkPolicy: NetworkPolicy = NetworkPolicy.WIFI_ONLY,
    val chargingOnly: Boolean = false,
    val idempotencyKey: String,
    val clientToken: String = idempotencyKey,
    val leaseOwner: String? = null,
    val leaseExpiresAtMillis: Long? = null,
    val createdAtMillis: Long,
    val updatedAtMillis: Long = createdAtMillis,
    val confirmedAtMillis: Long? = null,
    val completedAtMillis: Long? = null,
    val restoreTargetLocationRef: String? = null,
    val explicitDuplicateRequested: Boolean = false,
) {
    init {
        require(idempotencyKey.isNotBlank()) { "idempotencyKey must not be blank" }
        require(clientToken.isNotBlank()) { "clientToken must not be blank" }
        require(attemptCount >= 0) { "attemptCount must not be negative" }
        require(progressBytes >= 0) { "progressBytes must not be negative" }
        require(totalBytes == null || totalBytes >= 0) { "totalBytes must not be negative" }
        require(leaseOwner == null || leaseExpiresAtMillis != null) {
            "A lease owner requires a lease expiry"
        }
        require(state != WorkState.CONFIRMED || operation == WorkOperation.UPLOAD) {
            "CONFIRMED is only valid for upload work"
        }
        require(state != WorkState.COMPLETED || operation != WorkOperation.UPLOAD) {
            "COMPLETED is not valid for upload work; confirmed uploads use CONFIRMED"
        }
        when (operation) {
            WorkOperation.UPLOAD -> {
                require(localMediaId != null) { "Upload work requires a local media id" }
                require(destinationId != null) { "Upload work requires a destination id" }
                require(newRemoteBackupId != null) { "Upload work requires a target backup id" }
            }
            WorkOperation.RESTORE -> {
                require(remoteBackupId != null) { "Restore work requires a remote backup id" }
                require(destinationId != null) { "Restore work requires a destination id" }
                require(!restoreTargetLocationRef.isNullOrBlank()) {
                    "Restore work requires a target location reference"
                }
            }
            WorkOperation.VERIFY_REMOTE,
            WorkOperation.DELETE_REMOTE,
            -> {
                require(remoteBackupId != null) {
                    "${operation.name} work requires a remote backup id"
                }
                require(destinationId != null) {
                    "${operation.name} work requires a destination id"
                }
            }
            WorkOperation.RECONCILE -> {
                require(destinationId != null) { "RECONCILE work requires a destination id" }
            }
        }
    }

    val isActiveState: Boolean
        get() = state == WorkState.PREPARING ||
            state == WorkState.UPLOADING ||
            state == WorkState.DOWNLOADING ||
            state == WorkState.VERIFYING

    val isTerminal: Boolean
        get() = state == WorkState.CONFIRMED ||
            state == WorkState.COMPLETED ||
            state == WorkState.CANCELLED

    fun hasActiveLease(nowMillis: Long): Boolean =
        leaseOwner != null && (leaseExpiresAtMillis ?: 0L) > nowMillis
}

sealed interface TransitionResult {
    data class Accepted(val item: WorkItem) : TransitionResult
    data class Rejected(val reason: String) : TransitionResult
}

object WorkStateMachine {
    private val allowedTransitions: Map<WorkState, Set<WorkState>> = mapOf(
        WorkState.QUEUED to setOf(
            WorkState.WAITING_CONSTRAINTS,
            WorkState.PREPARING,
            WorkState.RETRY_WAIT,
            WorkState.FAILED,
            WorkState.PAUSED,
            WorkState.CANCELLED,
            WorkState.LOCAL_MISSING,
            WorkState.AUTH_REQUIRED,
        ),
        WorkState.WAITING_CONSTRAINTS to setOf(
            WorkState.QUEUED,
            WorkState.PREPARING,
            WorkState.RETRY_WAIT,
            WorkState.FAILED,
            WorkState.PAUSED,
            WorkState.CANCELLED,
            WorkState.LOCAL_MISSING,
            WorkState.AUTH_REQUIRED,
        ),
        WorkState.PREPARING to setOf(
            WorkState.QUEUED,
            WorkState.UPLOADING,
            WorkState.DOWNLOADING,
            WorkState.VERIFYING,
            WorkState.RETRY_WAIT,
            WorkState.WAITING_CONSTRAINTS,
            WorkState.FAILED,
            WorkState.PAUSED,
            WorkState.CANCELLED,
            WorkState.LOCAL_MISSING,
            WorkState.AUTH_REQUIRED,
        ),
        WorkState.UPLOADING to setOf(
            WorkState.QUEUED,
            WorkState.VERIFYING,
            WorkState.WAITING_CONSTRAINTS,
            WorkState.RETRY_WAIT,
            WorkState.FAILED,
            WorkState.PAUSED,
            WorkState.CANCELLED,
            WorkState.AUTH_REQUIRED,
        ),
        WorkState.DOWNLOADING to setOf(
            WorkState.QUEUED,
            WorkState.VERIFYING,
            WorkState.WAITING_CONSTRAINTS,
            WorkState.RETRY_WAIT,
            WorkState.FAILED,
            WorkState.PAUSED,
            WorkState.CANCELLED,
            WorkState.AUTH_REQUIRED,
        ),
        WorkState.VERIFYING to setOf(
            WorkState.QUEUED,
            WorkState.CONFIRMED,
            WorkState.COMPLETED,
            WorkState.RETRY_WAIT,
            WorkState.FAILED,
            WorkState.CANCELLED,
            WorkState.AUTH_REQUIRED,
        ),
        WorkState.RETRY_WAIT to setOf(
            WorkState.QUEUED,
            WorkState.WAITING_CONSTRAINTS,
            WorkState.PREPARING,
            WorkState.PAUSED,
            WorkState.CANCELLED,
            WorkState.FAILED,
            WorkState.AUTH_REQUIRED,
            WorkState.LOCAL_MISSING,
        ),
        WorkState.FAILED to setOf(WorkState.QUEUED, WorkState.CANCELLED),
        WorkState.PAUSED to setOf(WorkState.QUEUED, WorkState.CANCELLED),
        WorkState.AUTH_REQUIRED to setOf(WorkState.QUEUED, WorkState.PAUSED, WorkState.CANCELLED),
        WorkState.LOCAL_MISSING to setOf(WorkState.QUEUED, WorkState.CANCELLED),
        WorkState.CONFIRMED to emptySet(),
        WorkState.COMPLETED to emptySet(),
        WorkState.CANCELLED to emptySet(),
    )

    fun canTransition(from: WorkState, to: WorkState): Boolean =
        allowedTransitions[from]?.contains(to) == true

    fun transition(
        item: WorkItem,
        target: WorkState,
        nowMillis: Long,
        errorCategory: ErrorCategory? = null,
        retryAtMillis: Long? = null,
        redactedDetail: String? = null,
        completion: CompletionEvidence? = null,
    ): TransitionResult {
        if (!canTransition(item.state, target)) {
            return TransitionResult.Rejected(
                "Transition ${item.state} -> $target is not allowed for work ${item.id.value}",
            )
        }
        if (target == WorkState.CONFIRMED) {
            if (item.operation != WorkOperation.UPLOAD) {
                return TransitionResult.Rejected("Only upload work can become CONFIRMED")
            }
            val evidence = completion
            if (evidence == null || !evidence.remoteAccepted || !evidence.remoteReferencePersisted) {
                return TransitionResult.Rejected(
                    "CONFIRMED requires remote acceptance and durable remote-reference persistence",
                )
            }
            if (evidence.integrityMismatch) {
                return TransitionResult.Rejected("CONFIRMED cannot be used when integrity mismatched")
            }
        }
        if (target == WorkState.COMPLETED) {
            val evidence = completion
            if (evidence == null) {
                return TransitionResult.Rejected("COMPLETED requires operation completion evidence")
            }
            if (evidence.integrityMismatch) {
                return TransitionResult.Rejected("COMPLETED cannot be used when integrity mismatched")
            }
            when (item.operation) {
                WorkOperation.UPLOAD -> return TransitionResult.Rejected(
                    "Upload work completes as CONFIRMED, not COMPLETED",
                )
                WorkOperation.RESTORE -> if (!evidence.localRestorePersisted) {
                    return TransitionResult.Rejected("COMPLETED for restore requires a verified persisted local restore")
                }
                WorkOperation.VERIFY_REMOTE -> if (!evidence.remoteAvailabilityChecked) {
                    return TransitionResult.Rejected(
                        "COMPLETED for remote verification requires remote availability evidence",
                    )
                }
                WorkOperation.DELETE_REMOTE -> if (!evidence.remoteDeletionConfirmed) {
                    return TransitionResult.Rejected(
                        "COMPLETED for remote deletion requires remote deletion confirmation evidence",
                    )
                }
                WorkOperation.RECONCILE -> if (!evidence.reconciliationCompleted) {
                    return TransitionResult.Rejected(
                        "COMPLETED for reconciliation requires reconciliation completion evidence",
                    )
                }
            }
        }
        if (target == WorkState.UPLOADING && item.operation != WorkOperation.UPLOAD) {
            return TransitionResult.Rejected("UPLOADING requires upload work")
        }
        if (target == WorkState.DOWNLOADING && item.operation != WorkOperation.RESTORE) {
            return TransitionResult.Rejected("DOWNLOADING requires restore work")
        }
        if (target == WorkState.FAILED && (errorCategory ?: item.lastErrorCategory) == null) {
            return TransitionResult.Rejected("FAILED requires an error category")
        }
        if (target == WorkState.RETRY_WAIT && (errorCategory ?: item.lastErrorCategory) == null) {
            return TransitionResult.Rejected("RETRY_WAIT requires an error category")
        }
        if (target == WorkState.RETRY_WAIT && retryAtMillis == null) {
            return TransitionResult.Rejected("RETRY_WAIT requires retryAtMillis")
        }

        val clearsLease = target != WorkState.PREPARING &&
            target != WorkState.UPLOADING &&
            target != WorkState.DOWNLOADING &&
            target != WorkState.VERIFYING
        val clearsError = target == WorkState.CONFIRMED ||
            target == WorkState.COMPLETED ||
            target == WorkState.QUEUED ||
            target == WorkState.PREPARING ||
            target == WorkState.UPLOADING ||
            target == WorkState.DOWNLOADING ||
            target == WorkState.PAUSED
        val updated = item.copy(
            state = target,
            lastErrorCategory = if (clearsError) null else (errorCategory ?: item.lastErrorCategory),
            redactedErrorDetail = if (clearsError) null else (redactedDetail ?: item.redactedErrorDetail),
            nextAttemptAtMillis = if (target == WorkState.RETRY_WAIT) retryAtMillis else null,
            leaseOwner = if (clearsLease) null else item.leaseOwner,
            leaseExpiresAtMillis = if (clearsLease) null else item.leaseExpiresAtMillis,
            confirmedAtMillis = if (target == WorkState.CONFIRMED) nowMillis else item.confirmedAtMillis,
            completedAtMillis = if (target == WorkState.COMPLETED) nowMillis else item.completedAtMillis,
            updatedAtMillis = nowMillis,
        )
        return TransitionResult.Accepted(updated)
    }
}

object LeaseRecovery {
    /**
     * Recovers an active item whose worker lease expired (e.g. process death or crash) by returning
     * it to QUEUED without any confirmation. Only active leased states with an expired lease qualify;
     * ambiguous remote outcomes are reconciled through idempotency tokens when retried.
     */
    fun recoverIfExpired(item: WorkItem, nowMillis: Long): TransitionResult {
        if (!item.isActiveState) {
            return TransitionResult.Rejected("Only active work can be recovered from an expired lease")
        }
        if (item.leaseOwner == null || item.leaseExpiresAtMillis == null) {
            return TransitionResult.Rejected("Work has no lease to recover")
        }
        if (item.leaseExpiresAtMillis > nowMillis) {
            return TransitionResult.Rejected("Work lease has not expired yet")
        }
        return WorkStateMachine.transition(item, WorkState.QUEUED, nowMillis)
    }
}

object RetryStateMachine {
    /**
     * Applies [RetryPolicy] to a failed active work item and returns either a RETRY_WAIT or FAILED item.
     * Callers must persist the returned item; nothing here marks work successful.
     */
    fun applyFailure(
        item: WorkItem,
        category: ErrorCategory,
        nowMillis: Long,
        config: RetryPolicyConfig = RetryPolicyConfig(),
        serviceRetryAfterSeconds: Long? = null,
        redactedDetail: String? = null,
    ): TransitionResult {
        val decision = RetryPolicy.decide(
            category = category,
            attemptCountAfterFailure = item.attemptCount.coerceAtLeast(1),
            nowMillis = nowMillis,
            config = config,
            serviceRetryAfterSeconds = serviceRetryAfterSeconds,
        )
        return when (decision) {
            is RetryDecision.RetryAt -> WorkStateMachine.transition(
                item = item,
                target = WorkState.RETRY_WAIT,
                nowMillis = nowMillis,
                errorCategory = category,
                retryAtMillis = decision.epochMillis,
                redactedDetail = redactedDetail,
            )
            is RetryDecision.WaitForConstraints -> if (WorkStateMachine.canTransition(item.state, WorkState.WAITING_CONSTRAINTS)) {
                WorkStateMachine.transition(
                    item = item,
                    target = WorkState.WAITING_CONSTRAINTS,
                    nowMillis = nowMillis,
                    errorCategory = category,
                    redactedDetail = redactedDetail,
                )
            } else {
                WorkStateMachine.transition(
                    item = item,
                    target = WorkState.FAILED,
                    nowMillis = nowMillis,
                    errorCategory = category,
                    redactedDetail = redactedDetail,
                )
            }
            is RetryDecision.RequiresUserAction -> {
                val target = when (category) {
                    ErrorCategory.AUTH_REQUIRED,
                    ErrorCategory.SESSION_EXPIRED,
                    ErrorCategory.SESSION_REVOKED,
                    -> WorkState.AUTH_REQUIRED
                    ErrorCategory.LOCAL_SOURCE_MISSING -> WorkState.LOCAL_MISSING
                    else -> WorkState.FAILED
                }
                WorkStateMachine.transition(
                    item = item,
                    target = target,
                    nowMillis = nowMillis,
                    errorCategory = category,
                    redactedDetail = redactedDetail,
                )
            }
            is RetryDecision.PermanentFailure -> WorkStateMachine.transition(
                item = item,
                target = WorkState.FAILED,
                nowMillis = nowMillis,
                errorCategory = category,
                redactedDetail = redactedDetail,
            )
        }
    }
}

data class SourceFingerprint(
    val sourceIdentity: String,
    val sha256: String?,
    val sizeBytes: Long,
) {
    init {
        require(sourceIdentity.isNotBlank()) { "sourceIdentity must not be blank" }
        require(sizeBytes >= 0) { "sizeBytes must not be negative" }
        require(sha256 == null || sha256.length == 64) { "sha256 must be 64 hex chars" }
    }
}

object IdempotencyKeys {
    /**
     * Duplicate prevention key: destination + stable source identity + content SHA-256 + size.
     * A changed local file or a different destination creates a different key. An explicit user
     * request for a new version adds the provided nonce; no implicit duplicates are created.
     */
    fun upload(
        destinationId: DestinationId,
        fingerprint: SourceFingerprint,
        explicitNewVersionNonce: String? = null,
    ): String {
        val base = buildString {
            append("upload|")
            append(destinationId.value)
            append('|')
            append(StableIds.sha256Hex(fingerprint.sourceIdentity))
            append('|')
            append(fingerprint.sha256?.lowercase() ?: "unhashed")
            append('|')
            append(fingerprint.sizeBytes)
        }
        return if (explicitNewVersionNonce.isNullOrBlank()) {
            base
        } else {
            "explicit-new|${StableIds.sha256Hex(explicitNewVersionNonce)}|$base"
        }
    }

    fun restore(
        remoteBackupId: RemoteBackupId,
        targetLocationRef: String,
        explicitDuplicateNonce: String? = null,
    ): String {
        val base = "restore|${remoteBackupId.value}|${StableIds.sha256Hex(targetLocationRef)}"
        return if (explicitDuplicateNonce.isNullOrBlank()) {
            base
        } else {
            "explicit-copy|${StableIds.sha256Hex(explicitDuplicateNonce)}|$base"
        }
    }

    fun deleteRemote(remoteBackupId: RemoteBackupId, destinationId: DestinationId): String =
        "delete-remote|${remoteBackupId.value}|${destinationId.value}"

    fun verifyRemote(
        remoteBackupId: RemoteBackupId,
        destinationId: DestinationId,
        requestNonce: String? = null,
    ): String {
        val base = "verify-remote|${remoteBackupId.value}|${destinationId.value}"
        return if (requestNonce.isNullOrBlank()) {
            base
        } else {
            "verify-request|${StableIds.sha256Hex(requestNonce)}|$base"
        }
    }

    fun reconcile(destinationId: DestinationId, requestNonce: String? = null): String {
        val base = "reconcile|${destinationId.value}"
        return if (requestNonce.isNullOrBlank()) {
            base
        } else {
            "reconcile-request|${StableIds.sha256Hex(requestNonce)}|$base"
        }
    }
}
