package com.fcg.core.data

import androidx.room.InvalidationTracker
import androidx.room.withTransaction
import com.fcg.core.database.ArchiveScanDao
import com.fcg.core.database.ArchiveScanEntity
import com.fcg.core.database.ArchiveScanRecord
import com.fcg.core.database.BackupRuleDao
import com.fcg.core.database.BackupRuleFolderEntity
import com.fcg.core.database.FcgDatabase
import com.fcg.core.database.LocalMediaEntity
import com.fcg.core.database.LocalMediaDao
import com.fcg.core.database.QueueStateEntity
import com.fcg.core.database.RestoreRecordDao
import com.fcg.core.database.toEntity
import com.fcg.core.database.toFolderEntities
import com.fcg.core.database.toModel
import com.fcg.core.model.BackupDestination
import com.fcg.core.model.BackupEligibilityDecision
import com.fcg.core.model.BackupPolicyEngine
import com.fcg.core.model.BackupRule
import com.fcg.core.model.BackupRuleId
import com.fcg.core.model.CopyRelationshipPolicy
import com.fcg.core.model.DestinationAvailability
import com.fcg.core.model.DestinationId
import com.fcg.core.model.DestinationSelectionPolicy
import com.fcg.core.model.DestinationSelectionValidation
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.HashState
import com.fcg.core.model.IdempotencyKeys
import com.fcg.core.model.LeaseRecovery
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalBackupRelation
import com.fcg.core.model.LocalFolderSummary
import com.fcg.core.model.LocalMediaEntry
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.LocalMediaPage
import com.fcg.core.model.LocalMediaPageWithRelations
import com.fcg.core.model.LocalMediaQuery
import com.fcg.core.model.LocalMediaSort
import com.fcg.core.model.LocalMediaVisibility
import com.fcg.core.model.LocalSourceKind
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.MediaDiscoveryResult
import com.fcg.core.model.MediaPermissionState
import com.fcg.core.model.NetworkPolicy
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.RemoteBackupRecord
import com.fcg.core.model.RemoteBackupStatus
import com.fcg.core.model.RetryPolicyConfig
import com.fcg.core.model.SourceFingerprint
import com.fcg.core.model.StableIds
import com.fcg.core.model.TimeProvider
import com.fcg.core.model.TransitionResult
import com.fcg.core.model.WorkItem
import com.fcg.core.model.WorkItemId
import com.fcg.core.model.WorkOperation
import com.fcg.core.model.WorkProvenance
import com.fcg.core.model.WorkQueueSupport
import com.fcg.core.model.WorkState
import com.fcg.core.model.WorkStateMachine
import com.fcg.core.telegramapi.GatewayResult
import com.fcg.core.telegramapi.TelegramGateway
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import java.util.Locale

class LocalMediaRepository(
    private val database: FcgDatabase,
    private val timeProvider: TimeProvider,
) {
    private val dao: LocalMediaDao = database.localMediaDao()

    data class SyncSummary(
        val added: Int,
        val updated: Int,
        val markedMissing: Int,
        val failures: Int,
    )

    /**
     * Applies a discovery snapshot. Unseen items are marked missing only for a full scan with FULL
     * permission; partial or denied permission snapshots never falsely claim other media vanished.
     * User hidden state and previously computed hashes for unchanged content are preserved.
     */
    suspend fun applyDiscovery(
        sourceKind: LocalSourceKind,
        result: MediaDiscoveryResult,
        fullScan: Boolean,
        nowMillis: Long = timeProvider.nowMillis(),
    ): SyncSummary = database.withTransaction {
        val now = nowMillis
        val sourceStateDao = database.localSourceStateDao()
        val seenIds = HashSet<String>()
        var added = 0
        var updated = 0
        var markedMissing = 0
        for (item in result.items) {
            val existing = dao.getBySourceIdentity(sourceKind, item.sourceIdentity)
            seenIds += existing?.id ?: item.id.value
            if (existing == null) {
                dao.insert(
                    item.copy(
                        sourceKind = sourceKind,
                        permissionState = result.permission.state,
                        lastIndexedAtMillis = now,
                    ).toEntity(),
                )
                added++
            } else {
                val contentChanged = (existing.sizeBytes != null && item.sizeBytes != null &&
                    existing.sizeBytes != item.sizeBytes) ||
                    (existing.dateModifiedMillis != null && item.dateModifiedMillis != null &&
                        existing.dateModifiedMillis != item.dateModifiedMillis)
                val mergedHashState: HashState
                val mergedSha: String?
                if (contentChanged) {
                    mergedSha = item.sha256
                    mergedHashState = if (item.sha256 != null) HashState.COMPUTED else HashState.NOT_COMPUTED
                } else if (item.sha256 != null) {
                    mergedSha = item.sha256
                    mergedHashState = item.hashState
                } else {
                    mergedSha = existing.sha256
                    mergedHashState = existing.hashState
                }
                val merged = item.copy(
                    id = LocalMediaId(existing.id),
                    sourceKind = sourceKind,
                    permissionState = result.permission.state,
                    hidden = existing.hidden,
                    sha256 = mergedSha,
                    hashState = mergedHashState,
                    lastIndexedAtMillis = now,
                )
                dao.update(merged.toEntity())
                updated++
            }
        }
        val existingForSource = dao.getBySourceKind(sourceKind)
        for (row in existingForSource) {
            if (row.id in seenIds) continue
            var next = row
            if (row.permissionState != result.permission.state) {
                next = next.copy(permissionState = result.permission.state)
            }
            if (fullScan && result.permission.state == MediaPermissionState.FULL &&
                row.accessState != LocalAccessState.MISSING
            ) {
                next = next.copy(accessState = LocalAccessState.MISSING, lastIndexedAtMillis = now)
                markedMissing++
            }
            if (next != row) dao.update(next)
        }
        sourceStateDao.upsert(
            com.fcg.core.database.LocalSourceState(
                sourceKind = sourceKind,
                permissionState = result.permission.state,
                availableCategories = result.permission.availableCategories,
                lastScanAtMillis = now,
            ).toEntity(),
        )
        SyncSummary(added = added, updated = updated, markedMissing = markedMissing, failures = result.failures.size)
    }

    suspend fun getById(id: LocalMediaId): LocalMediaItem? = dao.getById(id.value)?.toModel()

    suspend fun getAll(): List<LocalMediaItem> = dao.getAll().map { it.toModel() }

    fun observeAll(): Flow<List<LocalMediaItem>> =
        dao.observeAll().map { rows -> rows.map { it.toModel() } }

    suspend fun setHidden(id: LocalMediaId, hidden: Boolean): LocalMediaItem? {
        val existing = getById(id) ?: return null
        val updated = if (hidden) CopyRelationshipPolicy.hide(existing) else CopyRelationshipPolicy.unhide(existing)
        dao.update(updated.toEntity())
        return updated
    }

    /** Persists the SHA-256/size computed from the original stream without altering the original. */
    suspend fun recordContentHash(id: LocalMediaId, sha256: String, sizeBytes: Long) {
        require(sha256.length == 64) { "sha256 must be 64 hex chars" }
        require(sizeBytes >= 0) { "sizeBytes must not be negative" }
        dao.updateHash(id.value, sha256.lowercase(), HashState.COMPUTED, sizeBytes)
    }

    suspend fun sourceState(kind: LocalSourceKind): com.fcg.core.database.LocalSourceState? =
        database.localSourceStateDao().get(kind)?.toModel()

    /**
     * Removes the local catalogue entry (and optionally represents a local deletion) while detaching
     * associated remote copies without deleting them. Remote references remain in the Backup Gallery
     * as cloud-only records. This method never calls Telegram or deletes remote content.
     */
    suspend fun removeLocalCatalogueEntry(id: LocalMediaId, nowMillis: Long = timeProvider.nowMillis()): Boolean =
        database.withTransaction {
            val existing = dao.getById(id.value) ?: return@withTransaction false
            database.remoteBackupDao().reassignLocalMedia(existing.id, null)
            dao.deleteById(existing.id) > 0
        }

    suspend fun relationFor(local: LocalMediaItem): LocalBackupRelation {
        val backups = database.remoteBackupDao().getByLocalMediaId(local.id.value).map { it.toModel() }
        return CopyRelationshipPolicy.relationFor(local, backups)
    }

    // ---------------------------------------------------------------------------------------------
    // Additive read-only gallery queries (P2.1 A2). No schema or persisted-state changes.
    // ---------------------------------------------------------------------------------------------

    private data class PageFilters(
        val visibility: Int,
        val category: String?,
        val folderMode: Int,
        val folderId: String?,
        val unknownDateOnly: Int,
        val dateFrom: Long?,
        val dateTo: Long?,
        val searchPattern: String?,
    )

    /** Emits whenever local_media or remote_backups changes, then once immediately. */
    fun observeCatalogueChanges(): Flow<Unit> = callbackFlow {
        val observer = object : InvalidationTracker.Observer(TABLE_LOCAL_MEDIA, TABLE_REMOTE_BACKUPS) {
            override fun onInvalidated(tables: Set<String>) {
                trySend(Unit)
            }
        }
        database.invalidationTracker.addObserver(observer)
        trySend(Unit)
        awaitClose { database.invalidationTracker.removeObserver(observer) }
    }.conflate()

    suspend fun queryPage(query: LocalMediaQuery): LocalMediaPage = database.withTransaction {
        queryPageInternal(query)
    }

    suspend fun queryPageWithRelations(query: LocalMediaQuery): LocalMediaPageWithRelations =
        database.withTransaction {
            val page = queryPageInternal(query)
            val relations = relationsForItems(page.items)
            LocalMediaPageWithRelations(
                entries = page.items.map { item ->
                    LocalMediaEntry(
                        item = item,
                        relation = relations[item.id] ?: LocalBackupRelation.NOT_BACKED_UP,
                    )
                },
                totalCount = page.totalCount,
                offset = page.offset,
                limit = page.limit,
            )
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observePage(query: LocalMediaQuery): Flow<LocalMediaPage> =
        observeCatalogueChanges().mapLatest { queryPage(query) }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observePageWithRelations(query: LocalMediaQuery): Flow<LocalMediaPageWithRelations> =
        observeCatalogueChanges().mapLatest { queryPageWithRelations(query) }

    suspend fun folderSummaries(category: MediaCategory? = null): List<LocalFolderSummary> =
        dao.folderAggregates(category?.name).map { row ->
            LocalFolderSummary(
                folderId = row.folderId?.takeIf { it.isNotBlank() },
                folderName = row.folderName?.trim()?.takeIf { it.isNotEmpty() },
                totalCount = row.totalCount.toInt(),
                photoCount = row.photoCount.toInt(),
                videoCount = row.videoCount.toInt(),
                fileCount = row.fileCount.toInt(),
                latestDateMillis = row.latestDateMillis?.takeIf { it > 0 },
            )
        }.sortedWith(
            compareBy<LocalFolderSummary> { if (it.folderId == null) 1 else 0 }
                .thenBy { (it.folderName ?: "").lowercase(Locale.ROOT) }
                .thenBy { it.folderId ?: "" },
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeFolderSummaries(category: MediaCategory? = null): Flow<List<LocalFolderSummary>> =
        observeCatalogueChanges().mapLatest { folderSummaries(category) }

    suspend fun relationsFor(ids: Collection<LocalMediaId>): Map<LocalMediaId, LocalBackupRelation> {
        if (ids.isEmpty()) return emptyMap()
        val items = ids.distinct().mapNotNull { id -> dao.getById(id.value)?.toModel() }
        return relationsForItems(items)
    }

    private suspend fun queryPageInternal(query: LocalMediaQuery): LocalMediaPage {
        val filters = filtersFor(query)
        val sort = when (query.sort) {
            LocalMediaSort.NEWEST_FIRST -> 0
            LocalMediaSort.OLDEST_FIRST -> 1
            LocalMediaSort.NAME_ASC -> 2
            LocalMediaSort.NAME_DESC -> 3
        }
        val rows = dao.queryPage(
            visibility = filters.visibility,
            category = filters.category,
            folderMode = filters.folderMode,
            folderId = filters.folderId,
            unknownDateOnly = filters.unknownDateOnly,
            dateFrom = filters.dateFrom,
            dateTo = filters.dateTo,
            searchPattern = filters.searchPattern,
            sort = sort,
            limit = query.limit,
            offset = query.offset,
        )
        val total = dao.countMatching(
            visibility = filters.visibility,
            category = filters.category,
            folderMode = filters.folderMode,
            folderId = filters.folderId,
            unknownDateOnly = filters.unknownDateOnly,
            dateFrom = filters.dateFrom,
            dateTo = filters.dateTo,
            searchPattern = filters.searchPattern,
        )
        return LocalMediaPage(
            items = rows.map { it.toModel() },
            totalCount = total,
            offset = query.offset,
            limit = query.limit,
        )
    }

    private fun filtersFor(query: LocalMediaQuery): PageFilters {
        val unknownDate = query.unknownDateOnly
        return PageFilters(
            visibility = when (query.visibility) {
                LocalMediaVisibility.VISIBLE -> 0
                LocalMediaVisibility.HIDDEN -> 1
                LocalMediaVisibility.ALL -> 2
            },
            category = query.category?.name,
            folderMode = when {
                query.unknownFolderOnly -> 2
                query.folderId != null -> 1
                else -> 0
            },
            folderId = query.folderId,
            unknownDateOnly = if (unknownDate) 1 else 0,
            dateFrom = if (unknownDate) null else query.dateFromMillis,
            dateTo = if (unknownDate) null else query.dateToMillis,
            searchPattern = likePattern(query.search),
        )
    }

    private fun likePattern(search: String?): String? {
        val trimmed = search?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val escaped = buildString(trimmed.length + 8) {
            for (ch in trimmed) {
                if (ch == '!' || ch == '%' || ch == '_') append('!')
                append(ch)
            }
        }
        return "%$escaped%"
    }

    private suspend fun relationsForItems(
        items: List<LocalMediaItem>,
    ): Map<LocalMediaId, LocalBackupRelation> {
        if (items.isEmpty()) return emptyMap()
        val backupsByLocalId = database.remoteBackupDao()
            .getByLocalMediaIds(items.map { it.id.value })
            .map { it.toModel() }
            .groupBy { it.localMediaId }
        return items.associate { item ->
            val associated = backupsByLocalId[item.id].orEmpty()
            item.id to CopyRelationshipPolicy.relationFor(item, associated)
        }
    }

    private companion object {
        const val TABLE_LOCAL_MEDIA = "local_media"
        const val TABLE_REMOTE_BACKUPS = "remote_backups"
    }
}

class DestinationRepository(
    private val database: FcgDatabase,
    private val gateway: TelegramGateway,
    private val timeProvider: TimeProvider,
) {
    private val dao = database.destinationDao()

    /**
     * Refreshes non-secret destination metadata from the gateway. New destinations are not
     * automatically activated for uploads; the user must explicitly select a verified destination.
     */
    suspend fun refreshFromGateway(): GatewayResult<List<BackupDestination>> {
        val result = gateway.listDestinations()
        if (result is GatewayResult.Failure) return result
        val remote = (result as GatewayResult.Success).value
        val remoteIds = remote.map { it.id.value }.toSet()
        database.withTransaction {
            val existingRows = dao.getAll().associateBy { it.id }
            for (destination in remote) {
                val existing = existingRows[destination.id.value]
                val normalized = destination.copy(activeForNewWork = existing?.activeForNewWork ?: false)
                dao.upsert(normalized.toEntity())
            }
            for ((id, row) in existingRows) {
                if (id !in remoteIds) {
                    dao.upsert(
                        row.copy(
                            activeForNewWork = false,
                            availability = DestinationAvailability.UNAVAILABLE,
                        ),
                    )
                }
            }
        }
        return GatewayResult.Success(getAll())
    }

    /**
     * Verifies with the adapter, validates destination safety rules and only then makes the
     * destination active for new backup work.
     */
    suspend fun selectActiveDestination(destinationId: DestinationId): DestinationSelectionValidation {
        val verifiedResult = gateway.verifyDestination(destinationId)
        if (verifiedResult is GatewayResult.Failure) {
            val error = verifiedResult.error
            return DestinationSelectionValidation.denied(error.safeDetail ?: error.category.userMessage)
        }
        val verified = (verifiedResult as GatewayResult.Success).value
        if (verified.id != destinationId) {
            return DestinationSelectionValidation.denied(
                "Gateway verified a different destination identity than requested",
            )
        }
        val validation = DestinationSelectionPolicy.validate(
            kind = verified.kind,
            membershipConfirmed = verified.membershipConfirmed,
            canPost = verified.canPost,
            canUploadOriginal = verified.capabilities.canUploadOriginal,
            availability = verified.availability,
        )
        if (!validation.selectable) return validation
        val active = verified.copy(activeForNewWork = true)
        database.withTransaction {
            dao.upsert(active.toEntity())
            dao.deactivateAllExcept(active.id.value)
        }
        return DestinationSelectionValidation.allowed()
    }

    suspend fun getById(id: DestinationId): BackupDestination? = dao.getById(id.value)?.toModel()

    suspend fun getAll(): List<BackupDestination> = dao.getAll().map { it.toModel() }

    fun observeAll(): Flow<List<BackupDestination>> =
        dao.observeAll().map { rows -> rows.map { it.toModel() } }

    suspend fun getActive(): BackupDestination? = getAll().firstOrNull { it.activeForNewWork }
}

class BackupRuleRepository(
    private val database: FcgDatabase,
    private val timeProvider: TimeProvider,
) {
    private val dao = database.backupRuleDao()

    /**
     * Saves a rule. Enabling a rule for the first time (or enabling a disabled rule) requires
     * [userConfirmedEnable] = true; repository code sets the confirmation timestamp only from this
     * deliberate user action.
     */
    suspend fun saveRule(
        rule: BackupRule,
        userConfirmedEnable: Boolean = false,
        nowMillis: Long = timeProvider.nowMillis(),
    ): BackupRule {
        val existing = dao.getById(rule.id.value)?.let { loadRuleEntity(it) }
        val confirmedAt = if (rule.enabled) {
            if (existing?.enabled == true && existing.confirmedAtMillis != null && !userConfirmedEnable) {
                existing.confirmedAtMillis
            } else {
                require(userConfirmedEnable) {
                    "Enabling an automatic backup rule requires explicit user confirmation"
                }
                nowMillis
            }
        } else {
            null
        }
        val normalized = rule.copy(
            enabled = rule.enabled,
            confirmedAtMillis = confirmedAt,
            createdAtMillis = existing?.createdAtMillis ?: rule.createdAtMillis,
            updatedAtMillis = nowMillis,
        )
        database.withTransaction {
            dao.upsert(normalized.toEntity())
            dao.deleteFoldersForRule(normalized.id.value)
            dao.replaceFolders(normalized.toFolderEntities())
        }
        return normalized
    }

    suspend fun setEnabled(
        ruleId: BackupRuleId,
        enabled: Boolean,
        userConfirmed: Boolean,
        nowMillis: Long = timeProvider.nowMillis(),
    ): BackupRule? {
        val entity = dao.getById(ruleId.value) ?: return null
        val existing = loadRuleEntity(entity)
        if (enabled && !existing.enabled) {
            require(userConfirmed) { "Enabling an automatic backup rule requires explicit user confirmation" }
        }
        val updated = existing.copy(
            enabled = enabled,
            confirmedAtMillis = if (enabled) (existing.confirmedAtMillis ?: nowMillis) else null,
            updatedAtMillis = nowMillis,
        )
        dao.upsert(updated.toEntity())
        return updated
    }

    suspend fun deleteRule(ruleId: BackupRuleId): Boolean {
        return database.withTransaction {
            dao.deleteFoldersForRule(ruleId.value)
            dao.deleteRule(ruleId.value) > 0
        }
    }

    suspend fun getRule(ruleId: BackupRuleId): BackupRule? =
        dao.getById(ruleId.value)?.let { loadRuleEntity(it) }

    suspend fun getRules(): List<BackupRule> = dao.getAll().map { loadRuleEntity(it) }

    suspend fun evaluateManual(item: LocalMediaItem, explicitlySelected: Boolean): BackupEligibilityDecision =
        BackupPolicyEngine.evaluateManual(item, explicitlySelected)

    suspend fun evaluateAutomatic(item: LocalMediaItem, isNewlyDiscovered: Boolean): BackupEligibilityDecision =
        BackupPolicyEngine.evaluateAutomatic(item, getRules(), isNewlyDiscovered)

    private suspend fun loadRuleEntity(entity: com.fcg.core.database.BackupRuleEntity): BackupRule {
        val folders = dao.getFoldersForRule(entity.id)
        return entity.toModel(
            folderIds = folders.filter { !it.excluded }.map { it.folderId }.toSet(),
            excludedFolderIds = folders.filter { it.excluded }.map { it.folderId }.toSet(),
        )
    }
}

class RemoteBackupRepository(
    private val database: FcgDatabase,
    private val timeProvider: TimeProvider,
) {
    private val dao = database.remoteBackupDao()

    suspend fun getById(id: RemoteBackupId): RemoteBackupRecord? = dao.getById(id.value)?.toModel()

    suspend fun getConfirmed(): List<RemoteBackupRecord> = dao.getConfirmed().map { it.toModel() }

    fun observeConfirmed(): Flow<List<RemoteBackupRecord>> =
        dao.observeConfirmed().map { rows -> rows.map { it.toModel() } }

    suspend fun getCloudOnly(): List<RemoteBackupRecord> = dao.getConfirmedCloudOnly().map { it.toModel() }

    suspend fun getByLocalMedia(localId: LocalMediaId): List<RemoteBackupRecord> =
        dao.getByLocalMediaId(localId.value).map { it.toModel() }

    suspend fun findByRemoteIdentity(
        destinationId: DestinationId,
        remotePeerId: String,
        remoteMessageId: String,
    ): RemoteBackupRecord? =
        dao.getByRemoteIdentity(destinationId.value, remotePeerId, remoteMessageId)?.toModel()

    suspend fun getAll(): List<RemoteBackupRecord> = dao.getAll().map { it.toModel() }

    suspend fun markRemoteUnavailable(backupId: RemoteBackupId, nowMillis: Long = timeProvider.nowMillis()): RemoteBackupRecord? {
        val existing = dao.getById(backupId.value) ?: return null
        val current = existing.toModel()
        val updated = current.markRemoteUnavailable(nowMillis)
        if (updated != current) dao.update(updated.toEntity())
        return updated
    }

    suspend fun markRemoteVerified(backupId: RemoteBackupId, nowMillis: Long = timeProvider.nowMillis()): RemoteBackupRecord? {
        val existing = dao.getById(backupId.value) ?: return null
        val current = existing.toModel()
        val updated = current.markRemoteVerified(nowMillis)
        if (updated != current) dao.update(updated.toEntity())
        return updated
    }

    suspend fun markDeletedRemote(backupId: RemoteBackupId, nowMillis: Long = timeProvider.nowMillis()): RemoteBackupRecord? {
        val existing = dao.getById(backupId.value) ?: return null
        val current = existing.toModel()
        val updated = current.markDeletedRemote(nowMillis)
        if (updated != current) dao.update(updated.toEntity())
        return updated
    }
}

sealed interface UploadEnqueueResult {
    data class Enqueued(val work: WorkItem, val created: Boolean) : UploadEnqueueResult
    data class AlreadyBackedUp(val backup: RemoteBackupRecord) : UploadEnqueueResult
    data class Rejected(val category: ErrorCategory?, val detail: String) : UploadEnqueueResult
}

sealed interface RestoreEnqueueResult {
    data class Enqueued(val work: WorkItem, val created: Boolean) : RestoreEnqueueResult
    data class Rejected(val category: ErrorCategory?, val detail: String) : RestoreEnqueueResult
}

sealed interface VerifyRemoteEnqueueResult {
    data class Enqueued(val work: WorkItem, val created: Boolean) : VerifyRemoteEnqueueResult
    data class Rejected(val category: ErrorCategory?, val detail: String) : VerifyRemoteEnqueueResult
}

sealed interface DeleteRemoteEnqueueResult {
    data class Enqueued(val work: WorkItem, val created: Boolean) : DeleteRemoteEnqueueResult
    data class Rejected(val category: ErrorCategory?, val detail: String) : DeleteRemoteEnqueueResult
}

sealed interface ReconcileEnqueueResult {
    data class Enqueued(val work: WorkItem, val created: Boolean) : ReconcileEnqueueResult
    data class Rejected(val category: ErrorCategory?, val detail: String) : ReconcileEnqueueResult
}

sealed interface WorkControlResult {
    data class Updated(val item: WorkItem) : WorkControlResult
    data object NotFound : WorkControlResult
    data class NotAllowed(val reason: String) : WorkControlResult
}

class BackupQueueRepository(
    private val database: FcgDatabase,
    private val timeProvider: TimeProvider,
    private val retryPolicyConfig: RetryPolicyConfig = RetryPolicyConfig(),
) {
    private val workDao = database.workDao()
    private val queueStateDao = database.queueStateDao()
    private val backupDao = database.remoteBackupDao()
    private val destinationDao = database.destinationDao()

    suspend fun enqueueManualUpload(
        item: LocalMediaItem,
        destination: BackupDestination,
        fingerprint: SourceFingerprint,
        networkPolicy: NetworkPolicy,
        chargingOnly: Boolean,
        explicitNewVersionNonce: String? = null,
    ): UploadEnqueueResult = enqueueUploadInternal(
        item = item,
        destination = destination,
        fingerprint = fingerprint,
        provenance = WorkProvenance.MANUAL,
        networkPolicy = networkPolicy,
        chargingOnly = chargingOnly,
        explicitNewVersionNonce = explicitNewVersionNonce,
        enforceManualSelection = true,
    )

    suspend fun enqueueAutomaticUpload(
        item: LocalMediaItem,
        destination: BackupDestination,
        fingerprint: SourceFingerprint,
        isNewlyDiscovered: Boolean,
    ): UploadEnqueueResult {
        val rules = database.backupRuleDao().let { dao ->
            val folders = dao.getAllFolders().groupBy { it.ruleId }
            dao.getAll().map { entity ->
                val ruleFolders = folders[entity.id].orEmpty()
                entity.toModel(
                    folderIds = ruleFolders.filter { !it.excluded }.map { it.folderId }.toSet(),
                    excludedFolderIds = ruleFolders.filter { it.excluded }.map { it.folderId }.toSet(),
                )
            }
        }
        val decision = BackupPolicyEngine.evaluateAutomatic(item, rules, isNewlyDiscovered)
        if (!decision.eligible) {
            return UploadEnqueueResult.Rejected(category = null, detail = decision.reason ?: "Not eligible")
        }
        val matchedRule = rules.firstOrNull { it.id == decision.matchedRuleId }
            ?: return UploadEnqueueResult.Rejected(category = null, detail = "Matched rule is unavailable")
        return enqueueUploadInternal(
            item = item,
            destination = destination,
            fingerprint = fingerprint,
            provenance = WorkProvenance.AUTOMATIC_RULE,
            networkPolicy = matchedRule.networkPolicy,
            chargingOnly = matchedRule.chargingOnly,
            explicitNewVersionNonce = null,
            enforceManualSelection = false,
        )
    }

    private suspend fun enqueueUploadInternal(
        item: LocalMediaItem,
        destination: BackupDestination,
        fingerprint: SourceFingerprint,
        provenance: WorkProvenance,
        networkPolicy: NetworkPolicy,
        chargingOnly: Boolean,
        explicitNewVersionNonce: String?,
        enforceManualSelection: Boolean,
    ): UploadEnqueueResult {
        if (enforceManualSelection) {
            val policy = BackupPolicyEngine.evaluateManual(item, explicitlySelected = true)
            if (!policy.eligible) {
                return UploadEnqueueResult.Rejected(category = null, detail = policy.reason ?: "Item not eligible")
            }
        }
        if (item.permissionState == MediaPermissionState.DENIED) {
            return UploadEnqueueResult.Rejected(ErrorCategory.PERMISSION_REVOKED, "Media permission is denied")
        }
        if (!item.isAvailableAsSource) {
            return UploadEnqueueResult.Rejected(ErrorCategory.LOCAL_SOURCE_MISSING, "Local original is not accessible")
        }
        if (fingerprint.sourceIdentity != item.sourceIdentity) {
            return UploadEnqueueResult.Rejected(ErrorCategory.LOCAL_SOURCE_CHANGED, "Source identity changed")
        }
        val fingerprintSha = fingerprint.sha256
        if (fingerprintSha == null || fingerprintSha.length != 64) {
            return UploadEnqueueResult.Rejected(ErrorCategory.LOCAL_SOURCE_CHANGED, "Content hash is unavailable")
        }
        if (item.sizeBytes != null && item.sizeBytes != fingerprint.sizeBytes) {
            return UploadEnqueueResult.Rejected(ErrorCategory.LOCAL_SOURCE_CHANGED, "Original size changed")
        }
        val idempotencyKey = IdempotencyKeys.upload(destination.id, fingerprint, explicitNewVersionNonce)
        return database.withTransaction {
            val persistedDestination = destinationDao.getById(destination.id.value)?.toModel()
                ?: return@withTransaction UploadEnqueueResult.Rejected(
                    ErrorCategory.DESTINATION_UNAVAILABLE,
                    "Destination was not found in the local store",
                )
            if (!matchesPersistedDestinationSelection(destination, persistedDestination)) {
                return@withTransaction UploadEnqueueResult.Rejected(
                    ErrorCategory.DESTINATION_UNAVAILABLE,
                    "Destination details changed; refresh and select the destination again",
                )
            }
            if (!persistedDestination.canAcceptNewWork) {
                return@withTransaction UploadEnqueueResult.Rejected(
                    ErrorCategory.DESTINATION_UNAVAILABLE,
                    "Destination is not active and verified for new backups",
                )
            }
            if (explicitNewVersionNonce.isNullOrBlank()) {
                val match = backupDao.getConfirmed().map { it.toModel() }.firstOrNull { backup ->
                    backup.destinationId == persistedDestination.id &&
                        backup.status == RemoteBackupStatus.CONFIRMED &&
                        backup.originalSha256?.equals(fingerprintSha, ignoreCase = true) == true &&
                        backup.originalSizeBytes == fingerprint.sizeBytes &&
                        (backup.sourceIdentity == null || backup.sourceIdentity == item.sourceIdentity)
                }
                if (match != null) {
                    return@withTransaction UploadEnqueueResult.AlreadyBackedUp(match)
                }
            }
            val resolved = resolveOrCreateWorkInTransaction(
                baseKey = idempotencyKey,
                classify = { existing ->
                    when (existing.state) {
                        WorkState.CANCELLED -> ExistingWorkDisposition.REISSUE
                        WorkState.CONFIRMED -> {
                            val backup = existing.newRemoteBackupId
                                ?.let { backupDao.getById(it.value)?.toModel() }
                            if (backup != null &&
                                backup.status == RemoteBackupStatus.CONFIRMED &&
                                backup.destinationId == persistedDestination.id
                            ) {
                                ExistingWorkDisposition.REUSE
                            } else {
                                ExistingWorkDisposition.REISSUE
                            }
                        }
                        WorkState.FAILED,
                        WorkState.LOCAL_MISSING,
                        WorkState.AUTH_REQUIRED,
                        -> ExistingWorkDisposition.REVIVE
                        else -> ExistingWorkDisposition.REUSE
                    }
                },
                createCandidate = { resolvedKey, reissuedFrom ->
                    val now = timeProvider.nowMillis()
                    WorkItem(
                        id = StableIds.workItemId(resolvedKey),
                        operation = WorkOperation.UPLOAD,
                        provenance = provenance,
                        localMediaId = item.id,
                        newRemoteBackupId = StableIds.remoteBackupId("upload|$resolvedKey"),
                        destinationId = persistedDestination.id,
                        state = WorkState.QUEUED,
                        attemptCount = 0,
                        totalBytes = fingerprint.sizeBytes,
                        networkPolicy = networkPolicy,
                        chargingOnly = chargingOnly,
                        idempotencyKey = resolvedKey,
                        // A cancelled attempt with no confirmed record must keep its client token so
                        // an already-created remote copy is reconciled. A replacement for an
                        // unavailable/deleted backup starts a fresh token to avoid reference collision.
                        clientToken = if (reissuedFrom?.state == WorkState.CANCELLED) {
                            reissuedFrom.clientToken
                        } else {
                            "fcg-upload-" + StableIds.sha256Hex(resolvedKey)
                        },
                        createdAtMillis = now,
                        updatedAtMillis = now,
                    )
                },
            )
            UploadEnqueueResult.Enqueued(resolved.first, created = resolved.second)
        }
    }

    suspend fun enqueueRestore(
        remoteBackupId: RemoteBackupId,
        targetLocationRef: String,
        networkPolicy: NetworkPolicy,
        chargingOnly: Boolean,
        explicitDuplicateRequested: Boolean = false,
        explicitDuplicateNonce: String? = null,
    ): RestoreEnqueueResult {
        if (targetLocationRef.isBlank()) {
            return RestoreEnqueueResult.Rejected(ErrorCategory.LOCAL_DESTINATION_CONFLICT, "Restore target is required")
        }
        if (explicitDuplicateRequested && explicitDuplicateNonce.isNullOrBlank()) {
            return RestoreEnqueueResult.Rejected(
                ErrorCategory.LOCAL_DESTINATION_CONFLICT,
                "An explicit duplicate restore requires a unique request nonce",
            )
        }
        val backup = backupDao.getById(remoteBackupId.value)?.toModel()
            ?: return RestoreEnqueueResult.Rejected(ErrorCategory.REMOTE_UNAVAILABLE, "Remote backup was not found")
        if (backup.status != RemoteBackupStatus.CONFIRMED) {
            return RestoreEnqueueResult.Rejected(
                ErrorCategory.REMOTE_UNAVAILABLE,
                "Only confirmed remote backups can be restored",
            )
        }
        val key = IdempotencyKeys.restore(
            remoteBackupId = remoteBackupId,
            targetLocationRef = targetLocationRef,
            explicitDuplicateNonce = if (explicitDuplicateRequested) explicitDuplicateNonce else null,
        )
        val resolved = resolveOrCreateWork(
            baseKey = key,
            classify = ::defaultExistingWorkDisposition,
            createCandidate = { resolvedKey, _ ->
                val now = timeProvider.nowMillis()
                WorkItem(
                    id = WorkItemId(StableIds.restoreJobId(resolvedKey).value),
                    operation = WorkOperation.RESTORE,
                    provenance = WorkProvenance.RESTORE,
                    remoteBackupId = remoteBackupId,
                    destinationId = backup.destinationId,
                    state = WorkState.QUEUED,
                    attemptCount = 0,
                    totalBytes = backup.originalSizeBytes,
                    networkPolicy = networkPolicy,
                    chargingOnly = chargingOnly,
                    idempotencyKey = resolvedKey,
                    clientToken = "fcg-restore-" + StableIds.sha256Hex(resolvedKey),
                    createdAtMillis = now,
                    updatedAtMillis = now,
                    restoreTargetLocationRef = targetLocationRef,
                    explicitDuplicateRequested = explicitDuplicateRequested,
                )
            },
        )
        return RestoreEnqueueResult.Enqueued(resolved.first, created = resolved.second)
    }

    /**
     * Enqueues a remote-availability verification of a confirmed or unavailable remote backup.
     * The stable key prevents implicit duplicate verification work; [requestNonce] allows a
     * deliberate follow-up verification after an earlier check already completed. Verification
     * never creates, modifies or deletes local media.
     */
    suspend fun enqueueVerifyRemote(
        remoteBackupId: RemoteBackupId,
        destinationId: DestinationId,
        networkPolicy: NetworkPolicy,
        chargingOnly: Boolean,
        requestNonce: String? = null,
    ): VerifyRemoteEnqueueResult {
        val backup = backupDao.getById(remoteBackupId.value)?.toModel()
            ?: return VerifyRemoteEnqueueResult.Rejected(ErrorCategory.REMOTE_UNAVAILABLE, "Remote backup was not found")
        if (backup.destinationId != destinationId) {
            return VerifyRemoteEnqueueResult.Rejected(
                ErrorCategory.DESTINATION_UNAVAILABLE,
                "Destination does not match the remote backup",
            )
        }
        if (backup.status == RemoteBackupStatus.DELETED_REMOTE) {
            return VerifyRemoteEnqueueResult.Rejected(
                ErrorCategory.REMOTE_UNAVAILABLE,
                "Remote backup was already deleted",
            )
        }
        destinationDao.getById(destinationId.value)
            ?: return VerifyRemoteEnqueueResult.Rejected(ErrorCategory.DESTINATION_UNAVAILABLE, "Destination was not found")
        val key = IdempotencyKeys.verifyRemote(remoteBackupId, destinationId, requestNonce)
        val resolved = resolveOrCreateWork(
            baseKey = key,
            classify = ::defaultExistingWorkDisposition,
            createCandidate = { resolvedKey, _ ->
                val now = timeProvider.nowMillis()
                WorkItem(
                    id = WorkItemId(StableIds.workItemId(resolvedKey).value),
                    operation = WorkOperation.VERIFY_REMOTE,
                    provenance = WorkProvenance.VERIFY,
                    remoteBackupId = remoteBackupId,
                    destinationId = destinationId,
                    state = WorkState.QUEUED,
                    attemptCount = 0,
                    networkPolicy = networkPolicy,
                    chargingOnly = chargingOnly,
                    idempotencyKey = resolvedKey,
                    clientToken = "fcg-verify-remote-" + StableIds.sha256Hex(resolvedKey),
                    createdAtMillis = now,
                    updatedAtMillis = now,
                )
            },
        )
        return VerifyRemoteEnqueueResult.Enqueued(resolved.first, resolved.second)
    }

    /**
     * Enqueues explicit remote deletion for a backup whose destination advertises delete support.
     * No local media record or file is deleted or altered by this work kind.
     */
    suspend fun enqueueDeleteRemote(
        remoteBackupId: RemoteBackupId,
        networkPolicy: NetworkPolicy,
        chargingOnly: Boolean,
    ): DeleteRemoteEnqueueResult {
        val backup = backupDao.getById(remoteBackupId.value)?.toModel()
            ?: return DeleteRemoteEnqueueResult.Rejected(ErrorCategory.REMOTE_UNAVAILABLE, "Remote backup was not found")
        val destinationId = backup.destinationId
        val destination = destinationDao.getById(destinationId.value)?.toModel()
            ?: return DeleteRemoteEnqueueResult.Rejected(ErrorCategory.DESTINATION_UNAVAILABLE, "Destination was not found")
        if (backup.status == RemoteBackupStatus.DELETED_REMOTE) {
            return DeleteRemoteEnqueueResult.Rejected(
                ErrorCategory.REMOTE_UNAVAILABLE,
                "Remote backup was already deleted",
            )
        }
        if (!destination.capabilities.canDelete) {
            return DeleteRemoteEnqueueResult.Rejected(
                ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                "Destination does not support remote deletion",
            )
        }
        val key = IdempotencyKeys.deleteRemote(remoteBackupId, destinationId)
        val resolved = resolveOrCreateWork(
            baseKey = key,
            classify = { existing ->
                when (existing.state) {
                    WorkState.CANCELLED -> ExistingWorkDisposition.REISSUE
                    WorkState.FAILED,
                    WorkState.LOCAL_MISSING,
                    WorkState.AUTH_REQUIRED,
                    -> ExistingWorkDisposition.REVIVE
                    WorkState.COMPLETED -> {
                        val current = backupDao.getById(remoteBackupId.value)?.toModel()
                        if (current?.status == RemoteBackupStatus.DELETED_REMOTE) {
                            ExistingWorkDisposition.REUSE
                        } else {
                            ExistingWorkDisposition.REISSUE
                        }
                    }
                    else -> ExistingWorkDisposition.REUSE
                }
            },
            createCandidate = { resolvedKey, _ ->
                val now = timeProvider.nowMillis()
                WorkItem(
                    id = WorkItemId(StableIds.workItemId(resolvedKey).value),
                    operation = WorkOperation.DELETE_REMOTE,
                    provenance = WorkProvenance.DELETE,
                    remoteBackupId = remoteBackupId,
                    destinationId = destinationId,
                    state = WorkState.QUEUED,
                    attemptCount = 0,
                    networkPolicy = networkPolicy,
                    chargingOnly = chargingOnly,
                    idempotencyKey = resolvedKey,
                    clientToken = "fcg-delete-remote-" + StableIds.sha256Hex(resolvedKey),
                    createdAtMillis = now,
                    updatedAtMillis = now,
                )
            },
        )
        return DeleteRemoteEnqueueResult.Enqueued(resolved.first, resolved.second)
    }

    /**
     * Enqueues an availability reconciliation pass for one destination. [requestNonce] allows an
     * explicit new pass after the default reconciliation work item has completed. Reconciliation
     * only updates remote status records and never deletes local or remote media.
     */
    suspend fun enqueueReconcile(
        destinationId: DestinationId,
        networkPolicy: NetworkPolicy,
        chargingOnly: Boolean,
        requestNonce: String? = null,
    ): ReconcileEnqueueResult {
        destinationDao.getById(destinationId.value)
            ?: return ReconcileEnqueueResult.Rejected(ErrorCategory.DESTINATION_UNAVAILABLE, "Destination was not found")
        val key = IdempotencyKeys.reconcile(destinationId, requestNonce)
        val resolved = resolveOrCreateWork(
            baseKey = key,
            classify = ::defaultExistingWorkDisposition,
            createCandidate = { resolvedKey, _ ->
                val now = timeProvider.nowMillis()
                WorkItem(
                    id = WorkItemId(StableIds.workItemId(resolvedKey).value),
                    operation = WorkOperation.RECONCILE,
                    provenance = WorkProvenance.RECONCILE,
                    destinationId = destinationId,
                    state = WorkState.QUEUED,
                    attemptCount = 0,
                    networkPolicy = networkPolicy,
                    chargingOnly = chargingOnly,
                    idempotencyKey = resolvedKey,
                    clientToken = "fcg-reconcile-" + StableIds.sha256Hex(resolvedKey),
                    createdAtMillis = now,
                    updatedAtMillis = now,
                )
            },
        )
        return ReconcileEnqueueResult.Enqueued(resolved.first, resolved.second)
    }

    private enum class ExistingWorkDisposition {
        /** Same logical request is already represented; return it without duplicating work. */
        REUSE,
        /** Unsuccessful/needs-action work can be retried in place, preserving tokens/attempt history. */
        REVIVE,
        /** A cancelled or stale successful request is immutable; create the next deterministic generation. */
        REISSUE,
    }

    private fun defaultExistingWorkDisposition(existing: WorkItem): ExistingWorkDisposition =
        when (existing.state) {
            WorkState.CANCELLED -> ExistingWorkDisposition.REISSUE
            WorkState.FAILED,
            WorkState.LOCAL_MISSING,
            WorkState.AUTH_REQUIRED,
            -> ExistingWorkDisposition.REVIVE
            else -> ExistingWorkDisposition.REUSE
        }

    private fun matchesPersistedDestinationSelection(
        selected: BackupDestination,
        persisted: BackupDestination,
    ): Boolean = selected.id == persisted.id &&
        selected.provider == persisted.provider &&
        selected.accountRef == persisted.accountRef &&
        selected.kind == persisted.kind &&
        selected.remotePeerId == persisted.remotePeerId

    private fun reissuedIdempotencyKey(baseKey: String, previousWorkId: WorkItemId): String =
        "$baseKey|reissue|${StableIds.sha256Hex(previousWorkId.value)}"

    private suspend fun resolveOrCreateWork(
        baseKey: String,
        classify: suspend (WorkItem) -> ExistingWorkDisposition,
        createCandidate: (idempotencyKey: String, reissuedFrom: WorkItem?) -> WorkItem,
    ): Pair<WorkItem, Boolean> = database.withTransaction {
        resolveOrCreateWorkInTransaction(baseKey, classify, createCandidate)
    }

    private suspend fun resolveOrCreateWorkInTransaction(
        baseKey: String,
        classify: suspend (WorkItem) -> ExistingWorkDisposition,
        createCandidate: (idempotencyKey: String, reissuedFrom: WorkItem?) -> WorkItem,
    ): Pair<WorkItem, Boolean> {
        var key = baseKey
        var existing = workDao.getByIdempotencyKey(key)?.toModel()
        var reissuedFrom: WorkItem? = null
        var generations = 0
        while (existing != null) {
            check(generations++ < 64) { "Work reissue chain exceeded the supported bound" }
            when (classify(existing)) {
                ExistingWorkDisposition.REUSE -> return existing to false
                ExistingWorkDisposition.REVIVE -> {
                    val now = timeProvider.nowMillis()
                    val revived = when (
                        val result = WorkStateMachine.transition(existing, WorkState.QUEUED, now)
                    ) {
                        is TransitionResult.Accepted -> result.item.copy(
                            attemptCount = 0,
                            progressBytes = 0L,
                        )
                        is TransitionResult.Rejected -> error(result.reason)
                    }
                    workDao.update(revived.toEntity())
                    return revived to false
                }
                ExistingWorkDisposition.REISSUE -> {
                    reissuedFrom = existing
                    key = reissuedIdempotencyKey(baseKey, existing.id)
                    existing = workDao.getByIdempotencyKey(key)?.toModel()
                }
            }
        }
        val candidate = createCandidate(key, reissuedFrom)
        val inserted = workDao.insertIgnore(candidate.toEntity())
        if (inserted == -1L) {
            val raced = workDao.getByIdempotencyKey(key)?.toModel()
                ?: error("Work item insert was ignored without an existing row")
            return raced to false
        }
        return candidate to true
    }

    /**
     * Explicit queue support classification. All five [WorkOperation] values have enqueue APIs
     * and pump handlers in this implementation, so every operation reports
     * [WorkQueueSupport.SUPPORTED]. Unknown future categories must add an explicit handler and
     * truthful completion evidence rather than being silently accepted as executable work.
     */
    fun operationSupport(operation: WorkOperation): WorkQueueSupport = operation.queueSupport

    suspend fun getById(id: WorkItemId): WorkItem? = workDao.getById(id.value)?.toModel()

    suspend fun getByIdempotencyKey(key: String): WorkItem? = workDao.getByIdempotencyKey(key)?.toModel()

    suspend fun getAll(): List<WorkItem> = workDao.getAll().map { it.toModel() }

    fun observeAll(): Flow<List<WorkItem>> =
        workDao.observeAll().map { rows -> rows.map { it.toModel() } }

    suspend fun isPaused(): Boolean = queueStateDao.get()?.paused ?: false

    suspend fun pauseAll(nowMillis: Long = timeProvider.nowMillis()): Int = database.withTransaction {
        queueStateDao.upsert(QueueStateEntity(paused = true, updatedAtMillis = nowMillis))
        var paused = 0
        val pausable = setOf(WorkState.QUEUED, WorkState.WAITING_CONSTRAINTS, WorkState.RETRY_WAIT, WorkState.AUTH_REQUIRED)
        for (entity in workDao.getAll()) {
            val item = entity.toModel()
            if (item.state !in pausable) continue
            when (val result = WorkStateMachine.transition(item, WorkState.PAUSED, nowMillis)) {
                is TransitionResult.Accepted -> {
                    workDao.update(result.item.toEntity())
                    paused++
                }
                is TransitionResult.Rejected -> Unit
            }
        }
        paused
    }

    suspend fun resumeAll(nowMillis: Long = timeProvider.nowMillis()): Int = database.withTransaction {
        queueStateDao.upsert(QueueStateEntity(paused = false, updatedAtMillis = nowMillis))
        var resumed = 0
        for (entity in workDao.getAll()) {
            val item = entity.toModel()
            if (item.state != WorkState.PAUSED) continue
            when (val result = WorkStateMachine.transition(item, WorkState.QUEUED, nowMillis)) {
                is TransitionResult.Accepted -> {
                    workDao.update(result.item.toEntity())
                    resumed++
                }
                is TransitionResult.Rejected -> Unit
            }
        }
        resumed
    }

    suspend fun cancel(id: WorkItemId, nowMillis: Long = timeProvider.nowMillis()): WorkControlResult =
        database.withTransaction {
            val entity = workDao.getById(id.value) ?: return@withTransaction WorkControlResult.NotFound
            val item = entity.toModel()
            if (item.state == WorkState.CANCELLED) return@withTransaction WorkControlResult.Updated(item)
            when (val result = WorkStateMachine.transition(item, WorkState.CANCELLED, nowMillis)) {
                is TransitionResult.Accepted -> {
                    workDao.update(result.item.toEntity())
                    WorkControlResult.Updated(result.item)
                }
                is TransitionResult.Rejected -> WorkControlResult.NotAllowed(result.reason)
            }
        }

    suspend fun retry(id: WorkItemId, nowMillis: Long = timeProvider.nowMillis()): WorkControlResult =
        database.withTransaction {
            val entity = workDao.getById(id.value) ?: return@withTransaction WorkControlResult.NotFound
            val item = entity.toModel()
            val retryable = setOf(
                WorkState.FAILED,
                WorkState.LOCAL_MISSING,
                WorkState.AUTH_REQUIRED,
                WorkState.RETRY_WAIT,
            )
            if (item.state !in retryable) {
                return@withTransaction WorkControlResult.NotAllowed(
                    "Work in state ${item.state} cannot be manually retried",
                )
            }
            when (val result = WorkStateMachine.transition(item, WorkState.QUEUED, nowMillis)) {
                is TransitionResult.Accepted -> {
                    val reset = result.item.copy(attemptCount = 0, progressBytes = 0L)
                    workDao.update(reset.toEntity())
                    WorkControlResult.Updated(reset)
                }
                is TransitionResult.Rejected -> WorkControlResult.NotAllowed(result.reason)
            }
        }

    /**
     * Returns expired active leases to QUEUED without confirming anything. Ambiguous remote work
     * is reconciled later via its stable upload client token. Returns number recovered.
     */
    suspend fun recoverExpiredLeases(nowMillis: Long = timeProvider.nowMillis()): Int = database.withTransaction {
        var recovered = 0
        for (entity in workDao.getExpiredActiveLeases(nowMillis)) {
            val item = entity.toModel()
            when (val result = LeaseRecovery.recoverIfExpired(item, nowMillis)) {
                is TransitionResult.Accepted -> {
                    workDao.update(result.item.toEntity())
                    recovered++
                }
                is TransitionResult.Rejected -> Unit
            }
        }
        recovered
    }

    suspend fun nextDueItem(nowMillis: Long = timeProvider.nowMillis()): WorkItem? =
        workDao.selectDue(DUE_STATES, nowMillis, 1).firstOrNull()?.toModel()

    suspend fun earliestScheduledWakeupMillis(nowMillis: Long = timeProvider.nowMillis()): Long? {
        if (isPaused()) return null
        val candidates = workDao.getAll().map { it.toModel() }.filter { item ->
            item.state in DUE_STATES && (item.leaseOwner == null ||
                (item.leaseExpiresAtMillis ?: Long.MAX_VALUE) <= nowMillis)
        }
        if (candidates.isEmpty()) return null
        if (candidates.any { (it.nextAttemptAtMillis ?: 0L) <= nowMillis }) return nowMillis
        return candidates.mapNotNull { it.nextAttemptAtMillis }.minOrNull()
    }

    suspend fun countDue(nowMillis: Long = timeProvider.nowMillis()): Int =
        if (isPaused()) 0 else workDao.selectDue(DUE_STATES, nowMillis, 1_000).size

    @Suppress("unused")
    private val retryConfig = retryPolicyConfig

    companion object {
        val DUE_STATES = listOf(
            WorkState.QUEUED,
            WorkState.WAITING_CONSTRAINTS,
            WorkState.RETRY_WAIT,
            WorkState.PREPARING,
            WorkState.UPLOADING,
            WorkState.DOWNLOADING,
            WorkState.VERIFYING,
        )
    }
}

class RestoreHistoryRepository(private val database: FcgDatabase) {
    private val dao: RestoreRecordDao = database.restoreRecordDao()
    suspend fun hasCompletedRestore(remoteBackupId: RemoteBackupId, targetLocationRef: String): Boolean =
        dao.getLatestForTarget(remoteBackupId.value, targetLocationRef) != null

    suspend fun getByWorkItem(workItemId: WorkItemId) = dao.getByWorkItem(workItemId.value).map { it.toModel() }
}

class ArchiveScanRepository(private val database: FcgDatabase) {
    private val dao: ArchiveScanDao = database.archiveScanDao()
    suspend fun getById(id: com.fcg.core.model.ArchiveScanId): ArchiveScanRecord? = dao.getById(id.value)?.toModel()
    suspend fun getByDestination(destinationId: DestinationId): List<ArchiveScanRecord> =
        dao.getByDestination(destinationId.value).map { it.toModel() }
    suspend fun save(record: ArchiveScanRecord) = dao.upsert(record.toEntity())
    suspend fun getAll(): List<ArchiveScanRecord> = dao.getAll().map { it.toModel() }
}
