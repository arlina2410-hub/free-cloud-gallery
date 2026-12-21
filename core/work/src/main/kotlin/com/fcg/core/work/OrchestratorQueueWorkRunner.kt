package com.fcg.core.work

import com.fcg.core.data.BackupOrchestrator
import com.fcg.core.data.BackupQueueRepository
import com.fcg.core.model.TimeProvider
import com.fcg.core.model.WorkState

/**
 * Runs a bounded orchestrator pump and computes the next useful wakeup time from persisted queue
 * state. Constraint-blocked work wakes on a slow fallback interval; app lifecycle/network/charging
 * signals are expected to kick the scheduler immediately when conditions change.
 */
class OrchestratorQueueWorkRunner(
    private val orchestrator: BackupOrchestrator,
    private val queueRepository: BackupQueueRepository,
    private val timeProvider: TimeProvider,
    private val constraintsFallbackDelayMillis: Long = DEFAULT_CONSTRAINTS_FALLBACK_MS,
) : QueueWorkRunner {
    override suspend fun run(maxTransfers: Int): PumpOutcome {
        val pump = orchestrator.pump(maxTransfers)
        if (queueRepository.isPaused()) {
            return PumpOutcome(pump.recoveredLeases, pump.attemptedTransfers, nextWakeupDelayMillis = null)
        }
        val now = timeProvider.nowMillis()
        val items = queueRepository.getAll()
        val waitingForConstraints = items.any { it.state == WorkState.WAITING_CONSTRAINTS }
        var earliestDue: Long? = null
        for (item in items) {
            val candidate = when (item.state) {
                WorkState.QUEUED -> item.nextAttemptAtMillis ?: now
                WorkState.RETRY_WAIT -> item.nextAttemptAtMillis ?: now
                WorkState.PREPARING,
                WorkState.UPLOADING,
                WorkState.DOWNLOADING,
                WorkState.VERIFYING,
                -> item.leaseExpiresAtMillis ?: now
                else -> null
            }
            if (candidate != null && (earliestDue == null || candidate < earliestDue)) {
                earliestDue = candidate
            }
        }
        val dueDelay = earliestDue?.let { (it - now).coerceAtLeast(0L) }
        val nextDelay = when {
            dueDelay != null && waitingForConstraints ->
                minOf(dueDelay, constraintsFallbackDelayMillis.coerceAtLeast(0L))
            dueDelay != null -> dueDelay
            waitingForConstraints -> constraintsFallbackDelayMillis.coerceAtLeast(0L)
            else -> null
        }
        return PumpOutcome(
            recoveredLeases = pump.recoveredLeases,
            attemptedTransfers = pump.attemptedTransfers,
            nextWakeupDelayMillis = nextDelay,
        )
    }

    companion object {
        const val DEFAULT_CONSTRAINTS_FALLBACK_MS = 15 * 60 * 1000L
    }
}
