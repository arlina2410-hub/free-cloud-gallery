package com.fcg.core.database

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.fcg.core.model.BackupDestination
import com.fcg.core.model.BackupRule
import com.fcg.core.model.BackupRuleId
import com.fcg.core.model.DestinationAvailability
import com.fcg.core.model.DestinationCapabilities
import com.fcg.core.model.DestinationId
import com.fcg.core.model.DestinationKind
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.HashState
import com.fcg.core.model.IntegrityEvidence
import com.fcg.core.model.IntegrityLevel
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.LocalSourceKind
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.MediaPermissionState
import com.fcg.core.model.NetworkPolicy
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.RemoteBackupRecord
import com.fcg.core.model.RemoteBackupStatus
import com.fcg.core.model.RemoteReference
import com.fcg.core.model.WorkItem
import com.fcg.core.model.WorkItemId
import com.fcg.core.model.WorkOperation
import com.fcg.core.model.WorkProvenance
import com.fcg.core.model.WorkState
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DatabaseTest {
    private lateinit var database: FcgDatabase
    private val now = 1_700_000_000_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, FcgDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun local(id: String = "local-1", identity: String = "mediastore:1") = LocalMediaItem(
        id = LocalMediaId(id),
        sourceKind = LocalSourceKind.MEDIASTORE,
        sourceIdentity = identity,
        contentUri = "content://media/external/images/media/1",
        accessState = LocalAccessState.ACCESSIBLE,
        permissionState = MediaPermissionState.FULL,
        displayName = "photo.jpg",
        mimeType = "image/jpeg",
        sizeBytes = 100,
        lastIndexedAtMillis = now,
    )

    private fun destination(id: String = "dest-1") = BackupDestination(
        id = DestinationId(id),
        provider = "fake-test-double",
        accountRef = "fake-account-1",
        kind = DestinationKind.PRIVATE_CHANNEL,
        remotePeerId = "peer-1",
        displayName = "Test destination",
        capabilities = DestinationCapabilities(
            canUploadOriginal = true,
            canDownloadOriginal = true,
            canEnumerateHistory = true,
            canDelete = true,
            canVerifyRemoteSize = true,
            maxUploadBytes = 100_000,
            maxDownloadBytes = 100_000,
        ),
        membershipConfirmed = true,
        canPost = true,
        canReadHistory = true,
        availability = DestinationAvailability.AVAILABLE,
        lastVerifiedAtMillis = now,
        activeForNewWork = true,
    )

    private fun backup(id: String = "backup-1", localId: String? = "local-1", messageId: String = "msg-1") =
        RemoteBackupRecord(
            id = RemoteBackupId(id),
            localMediaId = localId?.let(::LocalMediaId),
            destinationId = DestinationId("dest-1"),
            remoteReference = RemoteReference(
                destinationId = DestinationId("dest-1"),
                remotePeerId = "peer-1",
                remoteMessageId = messageId,
            ),
            originalDisplayName = "photo.jpg",
            originalMimeType = "image/jpeg",
            originalSizeBytes = 100,
            uploadedAtMillis = now,
            integrity = IntegrityEvidence(IntegrityLevel.SIZE_VERIFIED, null, now),
            status = RemoteBackupStatus.CONFIRMED,
            confirmedAtMillis = now,
        )

    private fun work(
        id: String = "work-1",
        key: String = "key-1",
        state: WorkState = WorkState.QUEUED,
        nextAttemptAt: Long? = null,
    ) = WorkItem(
        id = WorkItemId(id),
        operation = WorkOperation.UPLOAD,
        provenance = WorkProvenance.MANUAL,
        localMediaId = LocalMediaId("local-1"),
        newRemoteBackupId = RemoteBackupId("backup-$id"),
        destinationId = DestinationId("dest-1"),
        state = state,
        idempotencyKey = key,
        clientToken = key,
        nextAttemptAtMillis = nextAttemptAt,
        networkPolicy = NetworkPolicy.WIFI_ONLY,
        createdAtMillis = now,
        updatedAtMillis = now,
    )

    @Test
    fun localMediaRoundTripsAndEnforcesSourceIdentityUniqueness() = runTest {
        val dao = database.localMediaDao()
        dao.insert(local().toEntity())
        val loaded = dao.getById("local-1")!!.toModel()
        assertThat(loaded).isEqualTo(local())
        assertThat(dao.getBySourceIdentity(LocalSourceKind.MEDIASTORE, "mediastore:1")?.id).isEqualTo("local-1")

        val duplicateResult = runCatching { dao.insert(local(id = "local-2", identity = "mediastore:1").toEntity()) }
        assertThat(duplicateResult.isFailure).isTrue()

        assertThat(dao.setHidden("local-1", true)).isEqualTo(1)
        assertThat(dao.getById("local-1")!!.hidden).isTrue()
        dao.updateHash("local-1", "a".repeat(64), HashState.COMPUTED, 101)
        val updated = dao.getById("local-1")!!.toModel()
        assertThat(updated.sha256).isEqualTo("a".repeat(64))
        assertThat(updated.sizeBytes).isEqualTo(101)
        assertThat(dao.deleteById("local-1")).isEqualTo(1)
        assertThat(dao.getById("local-1")).isNull()
    }

    @Test
    fun destinationRoundTripsAndOnlyOneCanBeActiveForNewWork() = runTest {
        val dao = database.destinationDao()
        dao.upsert(destination("dest-1").toEntity())
        dao.upsert(destination("dest-2").toEntity())
        assertThat(dao.getAll()).hasSize(2)
        dao.deactivateAllExcept("dest-2")
        val all = dao.getAll().map { it.toModel() }.associateBy { it.id.value }
        assertThat(all["dest-1"]!!.activeForNewWork).isFalse()
        assertThat(all["dest-2"]!!.activeForNewWork).isTrue()
        assertThat(all["dest-2"]!!.capabilities).isEqualTo(destination().capabilities)
    }

    @Test
    fun remoteBackupRoundTripsFiltersConfirmedAndEnforcesRemoteIdentityUniqueness() = runTest {
        val dao = database.remoteBackupDao()
        dao.insert(backup().toEntity())
        assertThat(dao.getById("backup-1")!!.toModel()).isEqualTo(backup())
        assertThat(runCatching { dao.insert(backup(id = "backup-2").toEntity()) }.isFailure).isTrue()

        dao.insert(backup(id = "backup-3", localId = null, messageId = "msg-3").toEntity())
        dao.insert(
            backup(id = "backup-4", messageId = "msg-4").toEntity().copy(status = RemoteBackupStatus.DELETED_REMOTE),
        )
        assertThat(dao.getConfirmed()).hasSize(2)
        assertThat(dao.getConfirmedCloudOnly().map { it.id }).containsExactly("backup-3")
        assertThat(dao.getByLocalMediaId("local-1").map { it.id }).containsExactly("backup-1", "backup-4")
        assertThat(dao.setStatus("backup-1", RemoteBackupStatus.REMOTE_UNAVAILABLE, now + 5)).isEqualTo(1)
        assertThat(dao.getConfirmed().map { it.id }).containsExactly("backup-3")
        assertThat(dao.getByRemoteIdentity("dest-1", "peer-1", "msg-1")?.status)
            .isEqualTo(RemoteBackupStatus.REMOTE_UNAVAILABLE)
        assertThat(dao.reassignLocalMedia("local-1", null)).isEqualTo(2)
        assertThat(dao.getByLocalMediaId("local-1")).isEmpty()
        assertThat(dao.getById("backup-1")!!.localMediaId).isNull()
    }

    @Test
    fun backupRuleRoundTripsFoldersAndCategories() = runTest {
        val rule = BackupRule(
            id = BackupRuleId("rule-1"),
            name = "Camera",
            folderIds = setOf("folder-a", "folder-b"),
            categories = setOf(MediaCategory.PHOTO, MediaCategory.VIDEO),
            excludedFolderIds = setOf("folder-c"),
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = true,
            enabled = true,
            confirmedAtMillis = now,
            createdAtMillis = now,
        )
        database.withTransaction {
            database.backupRuleDao().upsert(rule.toEntity())
            database.backupRuleDao().deleteFoldersForRule("rule-1")
            database.backupRuleDao().replaceFolders(rule.toFolderEntities())
        }
        val folders = database.backupRuleDao().getFoldersForRule("rule-1")
        val loaded = database.backupRuleDao().getById("rule-1")!!.toModel(
            folderIds = folders.filter { !it.excluded }.map { it.folderId }.toSet(),
            excludedFolderIds = folders.filter { it.excluded }.map { it.folderId }.toSet(),
        )
        assertThat(loaded).isEqualTo(rule)
        database.withTransaction {
            database.backupRuleDao().deleteFoldersForRule("rule-1")
            database.backupRuleDao().disableRule("rule-1", now + 1)
        }
        assertThat(database.backupRuleDao().getFoldersForRule("rule-1")).isEmpty()
        assertThat(database.backupRuleDao().getById("rule-1")!!.enabled).isFalse()
    }

    @Test
    fun workItemIdempotencyUniqueAndLeaseSemantics() = runTest {
        val dao = database.workDao()
        assertThat(dao.insertIgnore(work(state = WorkState.UPLOADING).toEntity())).isNotEqualTo(-1L)
        assertThat(dao.insertIgnore(work(id = "work-2", key = "key-1").toEntity())).isEqualTo(-1L)
        assertThat(dao.getByIdempotencyKey("key-1")?.id).isEqualTo("work-1")
        assertThat(dao.countByState(WorkState.UPLOADING)).isEqualTo(1)

        // Lease acquisition prevents a second worker from claiming active work.
        assertThat(dao.acquireLease("work-1", "worker-a", now, now + 10_000)).isEqualTo(1)
        assertThat(dao.acquireLease("work-1", "worker-b", now + 100, now + 20_000)).isEqualTo(0)
        assertThat(dao.getById("work-1")!!.leaseOwner).isEqualTo("worker-a")
        assertThat(dao.updateProgress("work-1", "worker-b", 50, now + 100)).isEqualTo(0)
        assertThat(dao.updateProgress("work-1", "worker-a", 50, now + 100)).isEqualTo(1)
        assertThat(dao.getById("work-1")!!.progressBytes).isEqualTo(50)

        // An expired lease can be recovered and re-acquired.
        assertThat(dao.getExpiredActiveLeases(now + 9_999)).isEmpty()
        val expired = dao.getExpiredActiveLeases(now + 10_000)
        assertThat(expired.single().id).isEqualTo("work-1")
        assertThat(dao.acquireLease("work-1", "worker-b", now + 10_000, now + 30_000)).isEqualTo(1)
        assertThat(dao.getById("work-1")!!.leaseOwner).isEqualTo("worker-b")

        // Terminal and paused states cannot be leased.
        dao.insertIgnore(work(id = "done", key = "key-done", state = WorkState.CONFIRMED).toEntity())
        assertThat(dao.acquireLease("done", "worker-a", now, now + 1_000)).isEqualTo(0)
    }

    @Test
    fun dueSelectionRespectsStateRetryDelayAndUnleasedOrExpiredLease() = runTest {
        val dao = database.workDao()
        dao.insertIgnore(work(id = "ready", key = "k-ready").toEntity())
        dao.insertIgnore(
            work(id = "future", key = "k-future", state = WorkState.RETRY_WAIT, nextAttemptAt = now + 5_000).toEntity(),
        )
        dao.insertIgnore(work(id = "paused", key = "k-paused", state = WorkState.PAUSED).toEntity())
        dao.insertIgnore(work(id = "confirmed", key = "k-confirmed", state = WorkState.CONFIRMED).toEntity())

        val dueStates = listOf(
            WorkState.QUEUED,
            WorkState.WAITING_CONSTRAINTS,
            WorkState.RETRY_WAIT,
            WorkState.PREPARING,
            WorkState.UPLOADING,
        )
        val dueNow = dao.selectDue(dueStates, now, 10).map { it.id }
        assertThat(dueNow).containsExactly("ready")
        val dueLater = dao.selectDue(dueStates, now + 5_000, 10).map { it.id }
        assertThat(dueLater).containsExactly("ready", "future")

        // Leased work is hidden from other workers until the lease expires.
        dao.acquireLease("ready", "worker-a", now, now + 2_000)
        assertThat(dao.selectDue(dueStates, now, 10)).isEmpty()
        assertThat(dao.selectDue(dueStates, now + 2_000, 10).map { it.id }).containsExactly("ready")
    }

    @Test
    fun confirmationTransactionIsAtomicWithRemoteReferencePersistence() = runTest {
        val workDao = database.workDao()
        val backupDao = database.remoteBackupDao()
        val localDao = database.localMediaDao()
        localDao.insert(local().toEntity())
        workDao.insertIgnore(work(state = WorkState.VERIFYING).toEntity().copy(
            leaseOwner = "worker-a",
            leaseExpiresAtMillis = now + 60_000,
        ))

        // Simulated persistence failure after remote reference insert must roll back both changes.
        val failed = runCatching {
            database.withTransaction {
                backupDao.insert(backup().toEntity())
                workDao.update(
                    work(state = WorkState.CONFIRMED).toEntity().copy(
                        confirmedAtMillis = now,
                        leaseOwner = "worker-a",
                        leaseExpiresAtMillis = now + 60_000,
                    ),
                )
                throw IllegalStateException("simulated transaction failure")
            }
        }
        assertThat(failed.isFailure).isTrue()
        assertThat(backupDao.getById("backup-1")).isNull()
        assertThat(workDao.getById("work-1")!!.state).isEqualTo(WorkState.VERIFYING)

        database.withTransaction {
            backupDao.insert(backup().toEntity())
            workDao.update(
                work(state = WorkState.CONFIRMED).toEntity().copy(
                    confirmedAtMillis = now,
                    leaseOwner = "worker-a",
                    leaseExpiresAtMillis = now + 60_000,
                ),
            )
        }
        assertThat(backupDao.getById("backup-1")!!.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(workDao.getById("work-1")!!.state).isEqualTo(WorkState.CONFIRMED)
    }

    @Test
    fun restoreRecordsArchiveScansSourceStatesAndQueueStatePersist() = runTest {
        database.restoreRecordDao().insert(
            RestoreRecordEntity(
                id = "rr-1",
                workItemId = "work-1",
                remoteBackupId = "backup-1",
                destinationId = "dest-1",
                targetLocationRef = "mediastore:images",
                localMediaId = "local-restored",
                targetIdentity = "mediastore:99",
                restoredAtMillis = now,
            ),
        )
        assertThat(
            database.restoreRecordDao().getLatestForTarget("backup-1", "mediastore:images")?.localMediaId,
        ).isEqualTo("local-restored")
        assertThat(database.restoreRecordDao().getByWorkItem("work-1")).hasSize(1)

        val scan = ArchiveScanEntity(
            id = "as-1",
            destinationId = "dest-1",
            state = ArchiveScanState.IN_PROGRESS,
            startedAtMillis = now,
            completedAtMillis = null,
            nextPageToken = "50",
            pagesScanned = 1,
            itemsSeen = 50,
            itemsReconstructed = 3,
            lastErrorCategory = ErrorCategory.TRANSIENT_SERVICE,
            redactedDetail = "safe detail",
            updatedAtMillis = now,
        )
        database.archiveScanDao().upsert(scan)
        val scanLoaded = database.archiveScanDao().getById("as-1")!!.toModel()
        assertThat(scanLoaded.nextPageToken).isEqualTo("50")
        assertThat(scanLoaded.state).isEqualTo(ArchiveScanState.IN_PROGRESS)
        assertThat(scanLoaded.itemsReconstructed).isEqualTo(3)

        val sourceState = LocalSourceState(
            sourceKind = LocalSourceKind.MEDIASTORE,
            permissionState = MediaPermissionState.PARTIAL,
            availableCategories = setOf(MediaCategory.PHOTO),
            lastScanAtMillis = now,
        )
        database.localSourceStateDao().upsert(sourceState.toEntity())
        assertThat(database.localSourceStateDao().get(LocalSourceKind.MEDIASTORE)!!.toModel()).isEqualTo(sourceState)

        assertionQueueState()
    }

    private suspend fun assertionQueueState() {
        assertThat(database.queueStateDao().get()).isNull()
        database.queueStateDao().upsert(QueueStateEntity(paused = true, updatedAtMillis = now))
        assertThat(database.queueStateDao().get()!!.paused).isTrue()
    }
}
