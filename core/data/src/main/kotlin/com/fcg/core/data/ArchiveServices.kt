package com.fcg.core.data

import androidx.room.withTransaction
import com.fcg.core.database.ArchiveScanEntity
import com.fcg.core.database.ArchiveScanRecord
import com.fcg.core.database.ArchiveScanState
import com.fcg.core.database.FcgDatabase
import com.fcg.core.database.toEntity
import com.fcg.core.database.toModel
import com.fcg.core.model.ArchiveMarkerCodec
import com.fcg.core.model.ArchiveReconstructionPolicy
import com.fcg.core.model.ArchiveScanId
import com.fcg.core.model.DestinationId
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.RemoteBackupRecord
import com.fcg.core.model.RemoteBackupStatus
import com.fcg.core.model.StableIds
import com.fcg.core.model.TimeProvider
import com.fcg.core.security.Redactor
import com.fcg.core.telegramapi.GatewayError
import com.fcg.core.telegramapi.GatewayResult
import com.fcg.core.telegramapi.RemoteAvailabilityStatus
import com.fcg.core.telegramapi.TelegramGateway
import java.util.UUID

internal data class RemoteAvailabilityCheck(
    val records: List<RemoteBackupRecord>,
    val statuses: Map<RemoteBackupId, RemoteAvailabilityStatus>,
    val checked: Int,
    val error: GatewayError? = null,
)

internal data class RemoteAvailabilityApplication(
    val markedUnavailable: Int,
    val markedAvailableAgain: Int,
)

/**
 * Rebuilds the Backup Gallery from FCG markers stored in remote items (fresh-install recovery) and
 * reconciles remote availability without deleting local media or remote history records.
 */
class ArchiveReconstructionService(
    private val database: FcgDatabase,
    private val gateway: TelegramGateway,
    private val timeProvider: TimeProvider,
) {
    private val scanDao = database.archiveScanDao()
    private val backupDao = database.remoteBackupDao()
    private val destinationDao = database.destinationDao()
    private val scanRepository = ArchiveScanRepository(database)

    data class ScanOutcome(
        val scan: ArchiveScanRecord,
        val error: GatewayError? = null,
    )

    data class ReconciliationOutcome(
        val checked: Int,
        val markedUnavailable: Int,
        val markedAvailableAgain: Int,
        val error: GatewayError? = null,
    )

    suspend fun scanDestination(destinationId: DestinationId): ScanOutcome {
        val now = timeProvider.nowMillis()
        val scanId = StableIds.archiveScanId("$destinationId|$now|${UUID.randomUUID()}")
        val initial = ArchiveScanRecord(
            id = scanId,
            destinationId = destinationId,
            state = ArchiveScanState.IN_PROGRESS,
            startedAtMillis = now,
            completedAtMillis = null,
            nextPageToken = null,
            pagesScanned = 0,
            itemsSeen = 0,
            itemsReconstructed = 0,
            lastErrorCategory = null,
            redactedDetail = null,
            updatedAtMillis = now,
        )
        scanRepository.save(initial)
        return runScan(initial)
    }

    /** Resumes an interrupted or failed scan from its persisted page token. */
    suspend fun resumeScan(scanId: ArchiveScanId): ScanOutcome? {
        val existing = scanRepository.getById(scanId) ?: return null
        if (existing.state == ArchiveScanState.COMPLETED) {
            return ScanOutcome(scan = existing)
        }
        val resumed = existing.copy(
            state = ArchiveScanState.IN_PROGRESS,
            lastErrorCategory = null,
            redactedDetail = null,
            updatedAtMillis = timeProvider.nowMillis(),
        )
        scanRepository.save(resumed)
        return runScan(resumed)
    }

    private suspend fun runScan(start: ArchiveScanRecord): ScanOutcome {
        if (destinationDao.getById(start.destinationId.value) == null) {
            val now = timeProvider.nowMillis()
            val current = scanDao.getById(start.id.value)?.toModel() ?: start
            val error = GatewayError(
                category = ErrorCategory.DESTINATION_UNAVAILABLE,
                safeDetail = "Archive scan destination was not found",
            )
            val failed = current.copy(
                state = ArchiveScanState.FAILED,
                lastErrorCategory = error.category,
                redactedDetail = Redactor.redact(error.safeDetail ?: error.category.userMessage),
                updatedAtMillis = now,
            )
            scanRepository.save(failed)
            return ScanOutcome(failed, error)
        }
        var pageToken: String? = start.nextPageToken
        val requestedPageTokens = HashSet<String>()
        while (true) {
            if (pageToken != null && !requestedPageTokens.add(pageToken)) {
                val now = timeProvider.nowMillis()
                val current = scanDao.getById(start.id.value)?.toModel() ?: start
                val error = GatewayError(
                    category = ErrorCategory.UNKNOWN_REDACTED,
                    safeDetail = "Archive scan returned a repeated page token",
                )
                val failed = current.copy(
                    state = ArchiveScanState.FAILED,
                    nextPageToken = pageToken,
                    lastErrorCategory = error.category,
                    redactedDetail = Redactor.redact(error.safeDetail ?: error.category.userMessage),
                    updatedAtMillis = now,
                )
                scanRepository.save(failed)
                return ScanOutcome(failed, error)
            }
            val pageResult = gateway.enumerateDestination(start.destinationId, pageToken)
            if (pageResult is GatewayResult.Failure) {
                val now = timeProvider.nowMillis()
                val current = scanDao.getById(start.id.value)?.toModel() ?: start
                val failed = current.copy(
                    state = ArchiveScanState.FAILED,
                    nextPageToken = pageToken,
                    lastErrorCategory = pageResult.error.category,
                    redactedDetail = Redactor.redact(pageResult.error.safeDetail ?: pageResult.error.category.userMessage),
                    updatedAtMillis = now,
                )
                scanRepository.save(failed)
                return ScanOutcome(failed, pageResult.error)
            }
            val page = (pageResult as GatewayResult.Success).value
            val now = timeProvider.nowMillis()
            val nextScan = database.withTransaction {
                val current = scanDao.getById(start.id.value)?.toModel() ?: start
                var seen = current.itemsSeen
                var reconstructed = current.itemsReconstructed
                for (remoteItem in page.items) {
                    seen++
                    if (!remoteItem.remoteAvailable) continue
                    if (remoteItem.reference.destinationId != start.destinationId) continue
                    val marker = ArchiveMarkerCodec.decode(remoteItem.marker) ?: continue
                    val record = ArchiveReconstructionPolicy.recordFromMarker(
                        marker = marker,
                        reference = remoteItem.reference,
                        destinationId = start.destinationId,
                        uploadedAtMillis = remoteItem.uploadedAtMillis ?: now,
                        persistedAtMillis = now,
                    ) ?: continue
                    val existingByReference = backupDao.getByRemoteIdentity(
                        start.destinationId.value,
                        remoteItem.reference.remotePeerId,
                        remoteItem.reference.remoteMessageId,
                    )
                    if (existingByReference != null) {
                        if (existingByReference.status == RemoteBackupStatus.REMOTE_UNAVAILABLE) {
                            backupDao.update(
                                existingByReference.toModel().markRemoteVerified(now).copy(
                                    lastVerifiedAtMillis = now,
                                ).toEntity(),
                            )
                        }
                        continue
                    }
                    if (backupDao.getById(marker.backupId.value) != null) continue
                    backupDao.insert(
                        record.copy(
                            confirmedAtMillis = now,
                            lastVerifiedAtMillis = now,
                        ).toEntity(),
                    )
                    reconstructed++
                }
                val completed = page.nextPageToken == null
                val updated = current.copy(
                    state = if (completed) ArchiveScanState.COMPLETED else ArchiveScanState.IN_PROGRESS,
                    nextPageToken = page.nextPageToken,
                    pagesScanned = current.pagesScanned + 1,
                    itemsSeen = seen,
                    itemsReconstructed = reconstructed,
                    completedAtMillis = if (completed) now else null,
                    lastErrorCategory = null,
                    redactedDetail = null,
                    updatedAtMillis = now,
                )
                scanDao.upsert(updated.toEntity())
                updated
            }
            if (nextScan.state == ArchiveScanState.COMPLETED) {
                return ScanOutcome(nextScan)
            }
            pageToken = nextScan.nextPageToken
        }
    }

    /**
     * Performs all gateway availability checks without mutating persisted state. A gateway failure
     * returns the actual successfully checked count and the error; callers must not apply partial
     * results.
     */
    internal suspend fun checkRemoteAvailability(destinationId: DestinationId): RemoteAvailabilityCheck {
        val records = loadReconcilableRecords(destinationId)
        if (records.isEmpty()) {
            return RemoteAvailabilityCheck(records, emptyMap(), 0)
        }
        val statuses = LinkedHashMap<RemoteBackupId, RemoteAvailabilityStatus>()
        var checked = 0
        for (record in records) {
            when (val result = gateway.checkRemoteAvailability(record.remoteReference)) {
                is GatewayResult.Failure -> {
                    return RemoteAvailabilityCheck(
                        records = records,
                        statuses = statuses,
                        checked = checked,
                        error = result.error,
                    )
                }
                is GatewayResult.Success -> {
                    statuses[record.id] = result.value
                    checked++
                }
            }
        }
        return RemoteAvailabilityCheck(records, statuses, checked)
    }

    /**
     * Applies a completed availability check. Callers must run this inside the transaction that
     * also persists their work-item completion so partial results never commit.
     */
    internal suspend fun applyRemoteAvailability(
        destinationId: DestinationId,
        check: RemoteAvailabilityCheck,
        nowMillis: Long,
    ): RemoteAvailabilityApplication {
        require(check.error == null) { "Cannot apply an incomplete availability check" }
        var unavailable = 0
        var availableAgain = 0
        for (record in check.records) {
            if (record.destinationId != destinationId) continue
            val current = backupDao.getById(record.id.value)?.toModel() ?: continue
            if (current.destinationId != destinationId) continue
            when (check.statuses[record.id]) {
                RemoteAvailabilityStatus.AVAILABLE -> {
                    if (current.status == RemoteBackupStatus.REMOTE_UNAVAILABLE) {
                        backupDao.update(current.markRemoteVerified(nowMillis).toEntity())
                        availableAgain++
                    } else if (current.status == RemoteBackupStatus.CONFIRMED) {
                        backupDao.update(current.markRemoteVerified(nowMillis).toEntity())
                    }
                }
                RemoteAvailabilityStatus.MISSING,
                RemoteAvailabilityStatus.ACCESS_DENIED,
                -> {
                    if (current.status == RemoteBackupStatus.CONFIRMED) {
                        backupDao.update(current.markRemoteUnavailable(nowMillis).toEntity())
                        unavailable++
                    }
                }
                RemoteAvailabilityStatus.UNKNOWN,
                null,
                -> Unit
            }
        }
        return RemoteAvailabilityApplication(
            markedUnavailable = unavailable,
            markedAvailableAgain = availableAgain,
        )
    }

    private suspend fun loadReconcilableRecords(destinationId: DestinationId) =
        backupDao.getAll().map { it.toModel() }
            .filter { it.destinationId == destinationId && it.status != RemoteBackupStatus.DELETED_REMOTE }

    /**
     * Checks remote availability for all non-deleted records of a destination. Any gateway failure
     * aborts before mutating records so partial/uncertain results never mark content unavailable.
     * External deletion marks records REMOTE_UNAVAILABLE while preserving local files and records.
     */
    suspend fun reconcileRemoteAvailability(destinationId: DestinationId): ReconciliationOutcome {
        if (destinationDao.getById(destinationId.value) == null) {
            return ReconciliationOutcome(
                checked = 0,
                markedUnavailable = 0,
                markedAvailableAgain = 0,
                error = GatewayError(
                    category = ErrorCategory.DESTINATION_UNAVAILABLE,
                    safeDetail = "Reconciliation destination was not found",
                ),
            )
        }
        val check = checkRemoteAvailability(destinationId)
        if (check.error != null) {
            return ReconciliationOutcome(
                checked = check.checked,
                markedUnavailable = 0,
                markedAvailableAgain = 0,
                error = check.error,
            )
        }
        val now = timeProvider.nowMillis()
        val applied = database.withTransaction {
            applyRemoteAvailability(destinationId, check, now)
        }
        return ReconciliationOutcome(
            checked = check.checked,
            markedUnavailable = applied.markedUnavailable,
            markedAvailableAgain = applied.markedAvailableAgain,
        )
    }
}

class RemoteDeleteService(
    private val database: FcgDatabase,
    private val gateway: TelegramGateway,
    private val timeProvider: TimeProvider,
) {
    sealed interface DeleteResult {
        data class Deleted(val record: com.fcg.core.model.RemoteBackupRecord) : DeleteResult
        data class AlreadyDeleted(val record: com.fcg.core.model.RemoteBackupRecord) : DeleteResult
        data object NotFound : DeleteResult
        data class Failed(val category: ErrorCategory, val detail: String) : DeleteResult
    }

    /**
     * Explicit remote deletion only. It never deletes or edits any local media record. The remote
     * record is marked DELETED_REMOTE only after the gateway reports success.
     */
    suspend fun deleteRemoteExplicitly(backupId: RemoteBackupId): DeleteResult {
        val dao = database.remoteBackupDao()
        val existing = dao.getById(backupId.value)?.toModel() ?: return DeleteResult.NotFound
        if (existing.status == RemoteBackupStatus.DELETED_REMOTE) {
            return DeleteResult.AlreadyDeleted(existing)
        }
        val destination = database.destinationDao().getById(existing.destinationId.value)?.toModel()
            ?: return DeleteResult.Failed(
                category = ErrorCategory.DESTINATION_UNAVAILABLE,
                detail = "Remote deletion destination was not found",
            )
        if (!destination.capabilities.canDelete) {
            return DeleteResult.Failed(
                category = ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                detail = "Destination does not support remote deletion",
            )
        }
        return when (val result = gateway.deleteRemote(existing.remoteReference)) {
            is GatewayResult.Failure -> DeleteResult.Failed(
                category = result.error.category,
                detail = Redactor.redact(result.error.safeDetail ?: result.error.category.userMessage),
            )
            is GatewayResult.Success -> database.withTransaction {
                val currentEntity = dao.getById(backupId.value)
                if (currentEntity == null) {
                    DeleteResult.NotFound
                } else {
                    val current = currentEntity.toModel()
                    if (current.status == RemoteBackupStatus.DELETED_REMOTE) {
                        DeleteResult.AlreadyDeleted(current)
                    } else {
                        val now = timeProvider.nowMillis()
                        val updated = current.markDeletedRemote(now)
                        dao.update(updated.toEntity())
                        DeleteResult.Deleted(updated)
                    }
                }
            }
        }
    }
}
