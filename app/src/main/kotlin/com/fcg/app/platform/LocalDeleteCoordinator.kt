package com.fcg.app.platform

import android.content.IntentSender
import com.fcg.core.data.LocalMediaRepository
import com.fcg.core.media.LocalDeleteService
import com.fcg.core.media.LocalDeleteStep
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem

/**
 * Coordinates the owner-approved A1 local delete flow. The catalogue entry is removed (which only
 * detaches remote backup records) strictly after the platform reports the local file deleted.
 * This class has no gateway/remote dependency; it can never invoke remote deletion.
 */
class LocalDeleteCoordinator(
    private val repository: LocalMediaRepository,
    private val deleteService: LocalDeleteService,
) {
    sealed interface Outcome {
        data class Finished(
            val deleted: Set<LocalMediaId>,
            val cancelled: Set<LocalMediaId>,
            val failed: Map<LocalMediaId, ErrorCategory>,
        ) : Outcome

        data class ConfirmationRequired(
            val operationId: String,
            val intentSender: IntentSender,
            val pendingCount: Int,
            val deletedSoFar: Int,
            val failedSoFar: Int,
        ) : Outcome

        data object NoPendingOperation : Outcome
    }

    private data class Pending(
        val operationId: String,
        val pending: List<LocalMediaItem>,
        val deletedSoFar: Set<LocalMediaId>,
        val failedSoFar: Map<LocalMediaId, ErrorCategory>,
    )

    private var pending: Pending? = null
    private var counter: Long = 0L

    suspend fun delete(items: List<LocalMediaItem>): Outcome {
        val step = deleteService.requestDelete(items)
        return handleStep(step)
    }

    suspend fun completeConfirmation(operationId: String, confirmed: Boolean): Outcome {
        val current = pending?.takeIf { it.operationId == operationId } ?: return Outcome.NoPendingOperation
        if (!confirmed) {
            pending = null
            return Outcome.Finished(
                deleted = current.deletedSoFar,
                cancelled = current.pending.mapTo(LinkedHashSet()) { it.id },
                failed = current.failedSoFar,
            )
        }
        val step = deleteService.completeAfterConfirmation(
            pending = current.pending,
            confirmed = true,
            deletedSoFar = current.deletedSoFar,
            failedSoFar = current.failedSoFar,
        )
        return handleStep(step)
    }

    /** Called when the OS confirmation result arrives but no pending operation is retained. */
    fun hasPendingOperation(): Boolean = pending != null

    private suspend fun handleStep(step: LocalDeleteStep): Outcome = when (step) {
        is LocalDeleteStep.Done -> {
            pending = null
            for (id in step.deleted) repository.removeLocalCatalogueEntry(id)
            Outcome.Finished(deleted = step.deleted, cancelled = step.cancelled, failed = step.failed)
        }
        is LocalDeleteStep.NeedsConfirmation -> {
            // Only items the platform already deleted are detached; pending items stay untouched.
            for (id in step.deletedSoFar) repository.removeLocalCatalogueEntry(id)
            val operationId = "delete-${++counter}"
            pending = Pending(
                operationId = operationId,
                pending = step.pending,
                deletedSoFar = step.deletedSoFar,
                failedSoFar = step.failedSoFar,
            )
            Outcome.ConfirmationRequired(
                operationId = operationId,
                intentSender = step.intentSender,
                pendingCount = step.pending.size,
                deletedSoFar = step.deletedSoFar.size,
                failedSoFar = step.failedSoFar.size,
            )
        }
    }
}
