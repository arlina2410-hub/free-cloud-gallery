package com.fcg.core.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException

data class PumpOutcome(
    val recoveredLeases: Int,
    val attemptedTransfers: Int,
    val nextWakeupDelayMillis: Long?,
)

/**
 * Abstraction between the WorkManager entry point and the domain orchestration layer. It performs
 * one bounded pump and reports whether another wakeup is needed.
 */
fun interface QueueWorkRunner {
    suspend fun run(maxTransfers: Int): PumpOutcome
}

/**
 * WorkManager entry point for the persistent backup/restore queue. Operational failures are already
 * recorded truthfully on queue items by the orchestrator; this worker only retries on unexpected
 * infrastructure exceptions and never logs sensitive input.
 */
class QueuePumpWorker(
    appContext: Context,
    params: WorkerParameters,
    private val runner: QueueWorkRunner,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val maxTransfers = inputData.getInt(KEY_MAX_TRANSFERS, DEFAULT_MAX_TRANSFERS)
            .coerceIn(1, MAX_TRANSFERS_LIMIT)
        return try {
            val outcome = runner.run(maxTransfers)
            val scheduler = BackupWorkScheduler(applicationContext)
            val nextDelay = outcome.nextWakeupDelayMillis
            if (nextDelay != null) {
                scheduler.scheduleWakeup(nextDelay)
            } else {
                scheduler.cancelWakeup()
            }
            Result.success(
                workDataOf(
                    KEY_RECOVERED_LEASES to outcome.recoveredLeases,
                    KEY_ATTEMPTED_TRANSFERS to outcome.attemptedTransfers,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (runAttemptCount < MAX_INFRASTRUCTURE_RETRIES) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val KEY_MAX_TRANSFERS = "max_transfers"
        const val DEFAULT_MAX_TRANSFERS = 4
        const val MAX_TRANSFERS_LIMIT = 32
        const val KEY_RECOVERED_LEASES = "recovered_leases"
        const val KEY_ATTEMPTED_TRANSFERS = "attempted_transfers"
        const val MAX_INFRASTRUCTURE_RETRIES = 3

        fun inputData(maxTransfers: Int = DEFAULT_MAX_TRANSFERS): Data =
            workDataOf(KEY_MAX_TRANSFERS to maxTransfers.coerceIn(1, MAX_TRANSFERS_LIMIT))
    }
}

class QueuePumpWorkerFactory(private val runner: QueueWorkRunner) : WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): ListenableWorker? {
        if (workerClassName != QueuePumpWorker::class.java.name) return null
        return QueuePumpWorker(appContext, workerParameters, runner)
    }
}
