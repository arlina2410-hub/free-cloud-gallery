package com.fcg.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class WorkStateMachineTest {
    private val now = 1_000_000L

    private fun uploadWork(state: WorkState = WorkState.QUEUED, attempts: Int = 1) = WorkItem(
        id = WorkItemId("work-1"),
        operation = WorkOperation.UPLOAD,
        provenance = WorkProvenance.MANUAL,
        localMediaId = LocalMediaId("local-1"),
        newRemoteBackupId = RemoteBackupId("backup-1"),
        destinationId = DestinationId("dest-1"),
        state = state,
        attemptCount = attempts,
        idempotencyKey = "upload-key",
        createdAtMillis = now,
        updatedAtMillis = now,
    )

    private fun restoreWork(state: WorkState = WorkState.QUEUED) = WorkItem(
        id = WorkItemId("restore-1"),
        operation = WorkOperation.RESTORE,
        provenance = WorkProvenance.RESTORE,
        remoteBackupId = RemoteBackupId("backup-1"),
        destinationId = DestinationId("dest-1"),
        state = state,
        idempotencyKey = "restore-key",
        createdAtMillis = now,
        updatedAtMillis = now,
        restoreTargetLocationRef = "mediastore:images",
    )

    private fun remoteWork(
        operation: WorkOperation,
        state: WorkState = WorkState.QUEUED,
    ): WorkItem {
        require(operation in setOf(WorkOperation.VERIFY_REMOTE, WorkOperation.DELETE_REMOTE, WorkOperation.RECONCILE))
        val provenance = when (operation) {
            WorkOperation.VERIFY_REMOTE -> WorkProvenance.VERIFY
            WorkOperation.DELETE_REMOTE -> WorkProvenance.DELETE
            WorkOperation.RECONCILE -> WorkProvenance.RECONCILE
            else -> error("Unexpected operation")
        }
        return WorkItem(
            id = WorkItemId("work-${operation.name.lowercase()}"),
            operation = operation,
            provenance = provenance,
            remoteBackupId = if (operation == WorkOperation.RECONCILE) null else RemoteBackupId("backup-1"),
            destinationId = DestinationId("dest-1"),
            state = state,
            idempotencyKey = "key-${operation.name.lowercase()}",
            createdAtMillis = now,
            updatedAtMillis = now,
        )
    }

    @Test
    fun uploadHappyPathReachesConfirmedOnlyFromVerifyingWithEvidence() {
        var item = uploadWork()
        item = accept(WorkStateMachine.transition(item, WorkState.PREPARING, now))!!
        item = accept(WorkStateMachine.transition(item, WorkState.UPLOADING, now))!!
        item = accept(WorkStateMachine.transition(item, WorkState.VERIFYING, now))!!
        val accepted = WorkStateMachine.transition(
            item,
            WorkState.CONFIRMED,
            now + 10,
            completion = CompletionEvidence(remoteAccepted = true, remoteReferencePersisted = true),
        )
        val confirmed = accept(accepted)!!
        assertThat(confirmed.state).isEqualTo(WorkState.CONFIRMED)
        assertThat(confirmed.confirmedAtMillis).isEqualTo(now + 10)
    }

    @Test
    fun confirmedIsRejectedWithoutRemoteAcceptanceOrPersistedReference() {
        val verifying = uploadWork(WorkState.VERIFYING)
        val missingAcceptance = WorkStateMachine.transition(
            verifying,
            WorkState.CONFIRMED,
            now,
            completion = CompletionEvidence(remoteAccepted = false, remoteReferencePersisted = true),
        )
        assertThat(missingAcceptance).isInstanceOf(TransitionResult.Rejected::class.java)
        val missingPersistence = WorkStateMachine.transition(
            verifying,
            WorkState.CONFIRMED,
            now,
            completion = CompletionEvidence(remoteAccepted = true, remoteReferencePersisted = false),
        )
        assertThat(missingPersistence).isInstanceOf(TransitionResult.Rejected::class.java)
        val mismatch = WorkStateMachine.transition(
            verifying,
            WorkState.CONFIRMED,
            now,
            completion = CompletionEvidence(
                remoteAccepted = true,
                remoteReferencePersisted = true,
                integrityMismatch = true,
            ),
        )
        assertThat(mismatch).isInstanceOf(TransitionResult.Rejected::class.java)
    }

    @Test
    fun cannotConfirmFromUploadingDirectly() {
        val uploading = uploadWork(WorkState.UPLOADING)
        val result = WorkStateMachine.transition(
            uploading,
            WorkState.CONFIRMED,
            now,
            completion = CompletionEvidence(remoteAccepted = true, remoteReferencePersisted = true),
        )
        assertThat(result).isInstanceOf(TransitionResult.Rejected::class.java)
    }

    @Test
    fun restoreCompletesOnlyWithLocalPersistEvidence() {
        var item = restoreWork()
        item = accept(WorkStateMachine.transition(item, WorkState.PREPARING, now))!!
        item = accept(WorkStateMachine.transition(item, WorkState.DOWNLOADING, now))!!
        item = accept(WorkStateMachine.transition(item, WorkState.VERIFYING, now))!!
        val rejected = WorkStateMachine.transition(item, WorkState.COMPLETED, now)
        assertThat(rejected).isInstanceOf(TransitionResult.Rejected::class.java)
        val completed = accept(
            WorkStateMachine.transition(
                item,
                WorkState.COMPLETED,
                now,
                completion = CompletionEvidence(localRestorePersisted = true),
            ),
        )!!
        assertThat(completed.state).isEqualTo(WorkState.COMPLETED)
        assertThat(completed.completedAtMillis).isEqualTo(now)
    }

    @Test
    fun uploadWorkCannotBecomeCompletedAndRestoreCannotBecomeConfirmed() {
        val uploadVerifying = uploadWork(WorkState.VERIFYING)
        assertThat(
            WorkStateMachine.transition(
                uploadVerifying,
                WorkState.COMPLETED,
                now,
                completion = CompletionEvidence(localRestorePersisted = true),
            ),
        ).isInstanceOf(TransitionResult.Rejected::class.java)
        val restoreVerifying = restoreWork(WorkState.VERIFYING)
        assertThat(
            WorkStateMachine.transition(
                restoreVerifying,
                WorkState.CONFIRMED,
                now,
                completion = CompletionEvidence(remoteAccepted = true, remoteReferencePersisted = true),
            ),
        ).isInstanceOf(TransitionResult.Rejected::class.java)
    }

    @Test
    fun illegalTransitionsAreRejected() {
        assertThat(WorkStateMachine.canTransition(WorkState.QUEUED, WorkState.UPLOADING)).isFalse()
        assertThat(WorkStateMachine.canTransition(WorkState.CONFIRMED, WorkState.QUEUED)).isFalse()
        assertThat(WorkStateMachine.canTransition(WorkState.CANCELLED, WorkState.QUEUED)).isFalse()
        val queued = uploadWork()
        assertThat(WorkStateMachine.transition(queued, WorkState.CONFIRMED, now))
            .isInstanceOf(TransitionResult.Rejected::class.java)
    }

    @Test
    fun retryWaitRequiresCategoryAndDelayAndClearsLease() {
        val uploading = uploadWork(WorkState.UPLOADING).copy(
            leaseOwner = "worker-a",
            leaseExpiresAtMillis = now + 60_000,
        )
        val missingCategory = WorkStateMachine.transition(
            uploading,
            WorkState.RETRY_WAIT,
            now,
            retryAtMillis = now + 30_000,
        )
        assertThat(missingCategory).isInstanceOf(TransitionResult.Rejected::class.java)
        val missingDelay = WorkStateMachine.transition(
            uploading,
            WorkState.RETRY_WAIT,
            now,
            errorCategory = ErrorCategory.TRANSIENT_SERVICE,
        )
        assertThat(missingDelay).isInstanceOf(TransitionResult.Rejected::class.java)
        val waiting = accept(
            WorkStateMachine.transition(
                uploading,
                WorkState.RETRY_WAIT,
                now,
                errorCategory = ErrorCategory.TRANSIENT_SERVICE,
                retryAtMillis = now + 30_000,
                redactedDetail = "temporary failure",
            ),
        )!!
        assertThat(waiting.nextAttemptAtMillis).isEqualTo(now + 30_000)
        assertThat(waiting.leaseOwner).isNull()
        assertThat(waiting.leaseExpiresAtMillis).isNull()
        assertThat(waiting.lastErrorCategory).isEqualTo(ErrorCategory.TRANSIENT_SERVICE)
    }

    @Test
    fun retryPolicyBacksOffExponentiallyAndCaps() {
        val config = RetryPolicyConfig(maxAttempts = 4, baseDelayMillis = 10_000, maxDelayMillis = 25_000)
        assertThat(RetryPolicy.decide(ErrorCategory.TRANSIENT_SERVICE, 1, now, config))
            .isEqualTo(RetryDecision.RetryAt(now + 10_000))
        assertThat(RetryPolicy.decide(ErrorCategory.TRANSIENT_SERVICE, 2, now, config))
            .isEqualTo(RetryDecision.RetryAt(now + 20_000))
        assertThat(RetryPolicy.decide(ErrorCategory.TRANSIENT_SERVICE, 3, now, config))
            .isEqualTo(RetryDecision.RetryAt(now + 25_000))
        assertThat(RetryPolicy.decide(ErrorCategory.TRANSIENT_SERVICE, 4, now, config))
            .isEqualTo(RetryDecision.PermanentFailure(ErrorCategory.TRANSIENT_SERVICE, exhausted = true))
    }

    @Test
    fun rateLimitWaitOverridesRegularBackoff() {
        val decision = RetryPolicy.decide(
            category = ErrorCategory.REMOTE_RATE_LIMIT,
            attemptCountAfterFailure = 1,
            nowMillis = now,
            serviceRetryAfterSeconds = 120,
        )
        assertThat(decision).isEqualTo(RetryDecision.RetryAt(now + 120_000))
    }

    @Test
    fun networkPolicyBlockedWaitsForConstraintsInsteadOfFailing() {
        val decision = RetryPolicy.decide(ErrorCategory.NETWORK_POLICY_BLOCKED, 3, now)
        assertThat(decision).isEqualTo(RetryDecision.WaitForConstraints(ErrorCategory.NETWORK_POLICY_BLOCKED))
        val charging = RetryPolicy.decide(ErrorCategory.CHARGING_REQUIRED, 3, now)
        assertThat(charging).isEqualTo(RetryDecision.WaitForConstraints(ErrorCategory.CHARGING_REQUIRED))
    }

    @Test
    fun retryStateMachineRoutesUserActionCategories() {
        val uploading = uploadWork(WorkState.UPLOADING)
        val auth = accept(
            RetryStateMachine.applyFailure(uploading, ErrorCategory.SESSION_EXPIRED, now),
        )!!
        assertThat(auth.state).isEqualTo(WorkState.AUTH_REQUIRED)
        val missing = accept(
            RetryStateMachine.applyFailure(
                uploadWork(WorkState.PREPARING),
                ErrorCategory.LOCAL_SOURCE_MISSING,
                now,
            ),
        )!!
        assertThat(missing.state).isEqualTo(WorkState.LOCAL_MISSING)
        val blocked = accept(
            RetryStateMachine.applyFailure(uploading, ErrorCategory.NETWORK_POLICY_BLOCKED, now),
        )!!
        assertThat(blocked.state).isEqualTo(WorkState.WAITING_CONSTRAINTS)
        val transient = accept(
            RetryStateMachine.applyFailure(uploading, ErrorCategory.TRANSIENT_SERVICE, now),
        )!!
        assertThat(transient.state).isEqualTo(WorkState.RETRY_WAIT)
        assertThat(transient.nextAttemptAtMillis).isNotNull()
    }

    @Test
    fun queueSupportClassifiesAllImplementedQueueOperationsAsSupported() {
        val operations = WorkOperation.entries
        assertThat(operations).hasSize(5)
        for (operation in operations) {
            assertThat(operation.queueSupport).isEqualTo(WorkQueueSupport.SUPPORTED)
            assertThat(operation.isQueueExecutable).isTrue()
        }
    }

    @Test
    fun remoteVerificationCompletesOnlyFromVerifyingWithAvailabilityEvidence() {
        var item = remoteWork(WorkOperation.VERIFY_REMOTE)
        item = accept(WorkStateMachine.transition(item, WorkState.PREPARING, now))!!
        item = accept(WorkStateMachine.transition(item, WorkState.VERIFYING, now))!!

        assertThat(WorkStateMachine.transition(item, WorkState.COMPLETED, now))
            .isInstanceOf(TransitionResult.Rejected::class.java)
        assertThat(
            WorkStateMachine.transition(
                item,
                WorkState.COMPLETED,
                now,
                completion = CompletionEvidence(remoteDeletionConfirmed = true),
            ),
        ).isInstanceOf(TransitionResult.Rejected::class.java)
        assertThat(
            WorkStateMachine.transition(
                item,
                WorkState.COMPLETED,
                now,
                completion = CompletionEvidence(
                    remoteAvailabilityChecked = true,
                    integrityMismatch = true,
                ),
            ),
        ).isInstanceOf(TransitionResult.Rejected::class.java)
        val completed = accept(
            WorkStateMachine.transition(
                item,
                WorkState.COMPLETED,
                now,
                completion = CompletionEvidence(remoteAvailabilityChecked = true),
            ),
        )!!
        assertThat(completed.state).isEqualTo(WorkState.COMPLETED)
        assertThat(completed.completedAtMillis).isEqualTo(now)
        assertThat(completed.leaseOwner).isNull()
    }

    @Test
    fun remoteDeletionCompletesOnlyFromVerifyingWithDeletionEvidence() {
        var item = remoteWork(WorkOperation.DELETE_REMOTE, WorkState.QUEUED)
        item = accept(WorkStateMachine.transition(item, WorkState.PREPARING, now))!!
        item = accept(WorkStateMachine.transition(item, WorkState.VERIFYING, now))!!

        assertThat(WorkStateMachine.transition(item, WorkState.COMPLETED, now))
            .isInstanceOf(TransitionResult.Rejected::class.java)
        assertThat(
            WorkStateMachine.transition(
                item,
                WorkState.COMPLETED,
                now,
                completion = CompletionEvidence(remoteAvailabilityChecked = true),
            ),
        ).isInstanceOf(TransitionResult.Rejected::class.java)
        assertThat(
            WorkStateMachine.transition(
                item,
                WorkState.COMPLETED,
                now,
                completion = CompletionEvidence(remoteDeletionConfirmed = true, integrityMismatch = true),
            ),
        ).isInstanceOf(TransitionResult.Rejected::class.java)
        val completed = accept(
            WorkStateMachine.transition(
                item,
                WorkState.COMPLETED,
                now,
                completion = CompletionEvidence(remoteDeletionConfirmed = true),
            ),
        )!!
        assertThat(completed.state).isEqualTo(WorkState.COMPLETED)
        assertThat(completed.completedAtMillis).isEqualTo(now)
    }

    @Test
    fun reconciliationCompletesOnlyFromVerifyingWithReconciliationEvidence() {
        var item = remoteWork(WorkOperation.RECONCILE)
        item = accept(WorkStateMachine.transition(item, WorkState.PREPARING, now))!!
        item = accept(WorkStateMachine.transition(item, WorkState.VERIFYING, now))!!

        assertThat(WorkStateMachine.transition(item, WorkState.COMPLETED, now))
            .isInstanceOf(TransitionResult.Rejected::class.java)
        assertThat(
            WorkStateMachine.transition(
                item,
                WorkState.COMPLETED,
                now,
                completion = CompletionEvidence(remoteAvailabilityChecked = true),
            ),
        ).isInstanceOf(TransitionResult.Rejected::class.java)
        val completed = accept(
            WorkStateMachine.transition(
                item,
                WorkState.COMPLETED,
                now,
                completion = CompletionEvidence(reconciliationCompleted = true),
            ),
        )!!
        assertThat(completed.state).isEqualTo(WorkState.COMPLETED)
        assertThat(completed.completedAtMillis).isEqualTo(now)
    }

    @Test
    fun remoteOperationsCannotCompleteBeforeVerifyingOrBeConfirmed() {
        for (operation in listOf(
            WorkOperation.VERIFY_REMOTE,
            WorkOperation.DELETE_REMOTE,
            WorkOperation.RECONCILE,
        )) {
            val evidence = when (operation) {
                WorkOperation.VERIFY_REMOTE -> CompletionEvidence(remoteAvailabilityChecked = true)
                WorkOperation.DELETE_REMOTE -> CompletionEvidence(remoteDeletionConfirmed = true)
                else -> CompletionEvidence(reconciliationCompleted = true)
            }
            assertThat(
                WorkStateMachine.transition(
                    remoteWork(operation, WorkState.PREPARING),
                    WorkState.COMPLETED,
                    now,
                    completion = evidence,
                ),
            ).isInstanceOf(TransitionResult.Rejected::class.java)
            assertThat(
                WorkStateMachine.transition(
                    remoteWork(operation, WorkState.VERIFYING),
                    WorkState.CONFIRMED,
                    now,
                    completion = CompletionEvidence(remoteAccepted = true, remoteReferencePersisted = true),
                ),
            ).isInstanceOf(TransitionResult.Rejected::class.java)
        }
    }

    @Test
    fun remoteOperationWorkItemsRequireTheirOperationMetadata() {
        fun item(
            operation: WorkOperation,
            remoteBackupId: RemoteBackupId? = RemoteBackupId("backup-1"),
            destinationId: DestinationId? = DestinationId("dest-1"),
        ) = WorkItem(
            id = WorkItemId("work-validation"),
            operation = operation,
            provenance = WorkProvenance.VERIFY,
            remoteBackupId = remoteBackupId,
            destinationId = destinationId,
            idempotencyKey = "validation-key",
            createdAtMillis = now,
            updatedAtMillis = now,
        )

        for (operation in listOf(WorkOperation.VERIFY_REMOTE, WorkOperation.DELETE_REMOTE)) {
            assertThat(runCatching { item(operation, remoteBackupId = null) }.isFailure).isTrue()
            assertThat(runCatching { item(operation, destinationId = null) }.isFailure).isTrue()
            assertThat(runCatching { item(operation) }.isFailure).isFalse()
        }
        assertThat(runCatching { item(WorkOperation.RECONCILE, destinationId = null) }.isFailure).isTrue()
        assertThat(runCatching { item(WorkOperation.RECONCILE, remoteBackupId = null) }.isFailure).isFalse()
        assertThat(runCatching { remoteWork(WorkOperation.RECONCILE, WorkState.COMPLETED) }.isFailure).isFalse()
        assertThat(runCatching { remoteWork(WorkOperation.VERIFY_REMOTE, WorkState.CONFIRMED) }.isFailure).isTrue()
        assertThat(runCatching { uploadWork(WorkState.COMPLETED) }.isFailure).isTrue()
    }

    @Test
    fun prePreparingFailuresCanTransitionFromQueuedAndWaitingConstraints() {
        val queuedPermanent = accept(
            RetryStateMachine.applyFailure(
                uploadWork(WorkState.QUEUED),
                ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                now,
            ),
        )!!
        assertThat(queuedPermanent.state).isEqualTo(WorkState.FAILED)
        assertThat(queuedPermanent.lastErrorCategory).isEqualTo(ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE)
        assertThat(queuedPermanent.leaseOwner).isNull()

        val queuedTransient = accept(
            RetryStateMachine.applyFailure(
                uploadWork(WorkState.QUEUED),
                ErrorCategory.TRANSIENT_SERVICE,
                now,
            ),
        )!!
        assertThat(queuedTransient.state).isEqualTo(WorkState.RETRY_WAIT)
        assertThat(queuedTransient.nextAttemptAtMillis).isEqualTo(now + 30_000)

        val waitingPermanent = accept(
            RetryStateMachine.applyFailure(
                uploadWork(WorkState.WAITING_CONSTRAINTS),
                ErrorCategory.DESTINATION_UNAVAILABLE,
                now,
            ),
        )!!
        assertThat(waitingPermanent.state).isEqualTo(WorkState.FAILED)

        val waitingTransient = accept(
            RetryStateMachine.applyFailure(
                uploadWork(WorkState.WAITING_CONSTRAINTS),
                ErrorCategory.TRANSIENT_SERVICE,
                now,
            ),
        )!!
        assertThat(waitingTransient.state).isEqualTo(WorkState.RETRY_WAIT)
        assertThat(waitingTransient.leaseOwner).isNull()
    }

    @Test
    fun leaseExpiryDetection() {
        val item = uploadWork(WorkState.UPLOADING).copy(
            leaseOwner = "worker",
            leaseExpiresAtMillis = now + 10,
        )
        assertThat(item.hasActiveLease(now)).isTrue()
        assertThat(item.hasActiveLease(now + 10)).isFalse()
        assertThat(uploadWork().hasActiveLease(now)).isFalse()
    }

    private fun accept(result: TransitionResult): WorkItem? =
        (result as? TransitionResult.Accepted)?.item
}
