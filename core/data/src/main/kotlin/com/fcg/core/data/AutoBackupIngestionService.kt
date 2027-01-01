package com.fcg.core.data

import com.fcg.core.model.BackupPolicyEngine
import com.fcg.core.model.TimeProvider

/**
 * Outcome of one automatic-backup ingestion pass. Counts are truthful enqueue outcomes; an
 * enqueued item is not yet backed up until the queue confirms it remotely.
 */
data class AutoBackupIngestionOutcome(
    val evaluationRun: Boolean = false,
    val enqueued: Int = 0,
    val alreadyQueued: Int = 0,
    val alreadyBackedUp: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    val enqueuedWorkItemIds: List<String> = emptyList(),
    val enabledRuleCount: Int = 0,
)

/**
 * A4 automatic-backup ingestion service.
 *
 * Automatic backup is driven only by enabled rules that recorded explicit user confirmation. New
 * media is eligible only when it appears after a previous catalogue discovery; the first discovery
 * of an existing library is treated as existing media and therefore requires the rule's explicit
 * `includeExistingMedia` opt-in. Calling [ingestExistingOptIn] after enabling such a rule processes
 * the current catalogue through the same policy. Duplicate prevention remains in
 * [BackupQueueRepository]/[BackupCoordinator].
 */
class AutoBackupIngestionService(
    private val localMediaRepository: LocalMediaRepository,
    private val backupRuleRepository: BackupRuleRepository,
    private val destinationRepository: DestinationRepository,
    private val backupCoordinator: BackupCoordinator,
    @Suppress("unused") private val timeProvider: TimeProvider,
) {
    /**
     * Evaluates every catalogue item against the confirmed enabled rules.
     *
     * @param previousSourceIdentities source identities already in the catalogue before the latest
     * discovery scan.
     * @param hadPriorDiscovery true when FCG had already completed at least one discovery scan for
     * this source before the latest scan. When false, items are treated as existing library media,
     * never silently as a new-media backlog.
     * @param newlyDiscoveredOverride optional explicit override for tests/controlled callers.
     */
    suspend fun ingestScan(
        previousSourceIdentities: Set<String>,
        hadPriorDiscovery: Boolean,
        newlyDiscoveredOverride: ((String) -> Boolean)? = null,
    ): AutoBackupIngestionOutcome {
        val rules = backupRuleRepository.getRules().filter { it.enabled && it.confirmedAtMillis != null }
        if (rules.isEmpty()) {
            return AutoBackupIngestionOutcome(evaluationRun = false, enabledRuleCount = 0)
        }
        val destination = destinationRepository.getActive()
        if (destination == null || !destination.canAcceptNewWork) {
            return AutoBackupIngestionOutcome(evaluationRun = false, enabledRuleCount = rules.size)
        }
        val items = localMediaRepository.getAll()
        var enqueued = 0
        var alreadyQueued = 0
        var already = 0
        var skipped = 0
        var failed = 0
        val workIds = ArrayList<String>()
        for (item in items) {
            val isNewly = newlyDiscoveredOverride?.invoke(item.sourceIdentity)
                ?: (hadPriorDiscovery && item.sourceIdentity !in previousSourceIdentities)
            val decision = BackupPolicyEngine.evaluateAutomatic(item, rules, isNewly)
            if (!decision.eligible) {
                skipped++
                continue
            }
            when (val queued = backupCoordinator.queueAutomaticUpload(item.id, destination.id, isNewly)) {
                is UploadEnqueueResult.Enqueued -> {
                    if (queued.created) {
                        enqueued++
                        workIds += queued.work.id.value
                    } else {
                        // Existing non-terminal work for the same original/destination already
                        // prevents a duplicate remote copy; report it truthfully, not as new work.
                        alreadyQueued++
                    }
                }
                is UploadEnqueueResult.AlreadyBackedUp -> already++
                is UploadEnqueueResult.Rejected -> {
                    // A null category is a policy skip; a categorized rejection is a real failure.
                    if (queued.category == null) skipped++ else failed++
                }
            }
        }
        return AutoBackupIngestionOutcome(
            evaluationRun = true,
            enqueued = enqueued,
            alreadyQueued = alreadyQueued,
            alreadyBackedUp = already,
            skipped = skipped,
            failed = failed,
            enqueuedWorkItemIds = workIds,
            enabledRuleCount = rules.size,
        )
    }

    /**
     * Processes existing media only for rules where the user explicitly opted into
     * `includeExistingMedia`; items are not classified as newly discovered.
     */
    suspend fun ingestExistingOptIn(): AutoBackupIngestionOutcome =
        ingestScan(
            previousSourceIdentities = emptySet(),
            hadPriorDiscovery = true,
            newlyDiscoveredOverride = { false },
        )
}
