package com.fcg.core.work

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Schedules queue pumping through WorkManager's persistent job store. Immediate kicks and delayed
 * wakeup/retry slots use separate unique work names so a new kick never cancels an in-flight pump.
 */
class BackupWorkScheduler(
    context: Context,
    private val workManager: WorkManager = WorkManager.getInstance(context.applicationContext),
) {
    fun requestImmediatePump(maxTransfers: Int = QueuePumpWorker.DEFAULT_MAX_TRANSFERS) {
        val request = OneTimeWorkRequestBuilder<QueuePumpWorker>()
            .setInputData(QueuePumpWorker.inputData(maxTransfers))
            .addTag(TAG_QUEUE_PUMP)
            .build()
        workManager.enqueueUniqueWork(UNIQUE_IMMEDIATE_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    fun scheduleWakeup(delayMillis: Long) {
        val request = OneTimeWorkRequestBuilder<QueuePumpWorker>()
            .setInputData(QueuePumpWorker.inputData())
            .setInitialDelay(delayMillis.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
            .addTag(TAG_QUEUE_WAKEUP)
            .build()
        workManager.enqueueUniqueWork(UNIQUE_WAKEUP_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    fun cancelWakeup() {
        workManager.cancelUniqueWork(UNIQUE_WAKEUP_WORK)
    }

    companion object {
        const val UNIQUE_IMMEDIATE_WORK = "fcg-queue-pump-immediate"
        const val UNIQUE_WAKEUP_WORK = "fcg-queue-pump-wakeup"
        const val TAG_QUEUE_PUMP = "fcg_queue_pump"
        const val TAG_QUEUE_WAKEUP = "fcg_queue_wakeup"
    }
}
