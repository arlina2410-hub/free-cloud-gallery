package com.fcg.core.data

import com.fcg.core.database.ArchiveScanState
import com.fcg.core.database.FcgDatabase
import com.fcg.core.database.RestoreRecordEntity
import com.fcg.core.database.toEntity
import com.fcg.core.database.toModel
import com.fcg.core.model.ArchiveMarker
import com.fcg.core.model.ArchiveMarkerCodec
import com.fcg.core.model.BackupRule
import com.fcg.core.model.BackupRuleId
import com.fcg.core.model.DestinationId
import com.fcg.core.model.DestinationKind
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.IntegrityLevel
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalBackupRelation
import com.fcg.core.model.LocalSourceKind
import com.fcg.core.model.MediaPermissionState
import com.fcg.core.model.NetworkPolicy
import com.fcg.core.model.NetworkState
import com.fcg.core.model.NoPreviewThumbnailGenerator
import com.fcg.core.model.PreviewThumbnail
import com.fcg.core.model.PreviewThumbnailGenerator
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.RemoteBackupStatus
import com.fcg.core.model.RemoteReference
import com.fcg.core.model.RestoreWriteRequest
import com.fcg.core.model.RestoreWriteResult
import com.fcg.core.model.SourceFingerprint
import com.fcg.core.model.TimeProvider
import com.fcg.core.model.WorkItem
import com.fcg.core.model.WorkItemId
import com.fcg.core.model.WorkOperation
import com.fcg.core.model.WorkProvenance
import com.fcg.core.model.WorkQueueSupport
import com.fcg.core.model.WorkState
import com.fcg.core.telegramapi.ArchivePage
import com.fcg.core.telegramapi.ArchiveRemoteItem
import com.fcg.core.telegramapi.AuthFlowState
import com.fcg.core.telegramapi.GatewayError
import com.fcg.core.telegramapi.GatewayResult
import com.fcg.core.telegramapi.InMemoryTelegramGateway
import com.fcg.core.telegramapi.RemoteAvailabilityStatus
import java.io.ByteArrayInputStream
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.google.common.truth.Truth.assertThat

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CoreDataIntegrationTest {
    private val databases = mutableListOf<FcgDatabase>()

    @After
    fun tearDown() {
        databases.forEach { it.close() }
        databases.clear()
    }

    private inner class Fixture(
        pageSize: Int = 50,
        registerDestination: Boolean = true,
        maxUploadBytes: Long = 10_000_000,
        previewThumbnailGenerator: PreviewThumbnailGenerator = NoPreviewThumbnailGenerator,
    ) {
        val clock = MutableClock()
        val conditions = MutableDeviceConditions()
        val content = FakeLocalContentAccess()
        val destination = testDestination(maxUpload = maxUploadBytes, active = false)
        val gateway = InMemoryTelegramGateway(
            destinations = if (registerDestination) listOf(destination) else emptyList(),
            timeProvider = clock,
            pageSize = pageSize,
            initiallyConnected = registerDestination,
        )
        val db: FcgDatabase = openDatabase().also { databases += it }
        val localRepo = LocalMediaRepository(db, clock)
        val destinationRepo = DestinationRepository(db, gateway, clock)
        val ruleRepo = BackupRuleRepository(db, clock)
        val remoteRepo = RemoteBackupRepository(db, clock)
        val queueRepo = BackupQueueRepository(db, clock)
        val restoreHistory = RestoreHistoryRepository(db)
        val archiveRepo = ArchiveScanRepository(db)
        val coordinator = BackupCoordinator(content, queueRepo, localRepo, destinationRepo, ruleRepo, clock)
        val orchestrator = BackupOrchestrator(
            db,
            gateway,
            content,
            conditions,
            clock,
            queueRepo,
            previewThumbnailGenerator = previewThumbnailGenerator,
        )
        val archiveService = ArchiveReconstructionService(db, gateway, clock)
        val remoteDeleteService = RemoteDeleteService(db, gateway, clock)

        suspend fun setupDestination(): com.fcg.core.model.BackupDestination {
            val refreshed = destinationRepo.refreshFromGateway()
            assertThat(refreshed).isInstanceOf(GatewayResult.Success::class.java)
            val validation = destinationRepo.selectActiveDestination(destination.id)
            assertThat(validation.selectable).isTrue()
            return destinationRepo.getById(destination.id)!!
        }

        suspend fun seedLocal(vararg entries: Pair<com.fcg.core.model.LocalMediaItem, ByteArray>) {
            localRepo.applyDiscovery(
                sourceKind = LocalSourceKind.MEDIASTORE,
                result = discoveryOf(entries.map { it.first }),
                fullScan = true,
                nowMillis = clock.now,
            )
            entries.forEach { (item, bytes) -> content.add(item, bytes) }
        }

        suspend fun uploadConfirmed(
            item: com.fcg.core.model.LocalMediaItem,
            bytes: ByteArray,
        ): com.fcg.core.model.RemoteBackupRecord {
            val dest = destinationRepo.getActive() ?: setupDestination()
            val queued = coordinator.queueManualUpload(
                localMediaId = item.id,
                destinationId = dest.id,
                networkPolicy = NetworkPolicy.WIFI_ONLY,
                chargingOnly = false,
            )
            assertThat(queued).isInstanceOf(UploadEnqueueResult.Enqueued::class.java)
            orchestrator.pump()
            val record = remoteRepo.getAll().firstOrNull { it.localMediaId == item.id }
            assertThat(record).isNotNull()
            assertThat(record!!.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
            assertThat(gateway.storedBytesFor(record.remoteReference)).isEqualTo(bytes)
            return record
        }
    }

    @Test
    fun manualUploadConfirmsOnlyAfterRemoteReferencePersisted() = runTest {
        val f = Fixture()
        val bytes = "hello original bytes for FCG".toByteArray()
        val local = testLocalItem(id = "local-1", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        val dest = f.setupDestination()
        assertThat(dest.activeForNewWork).isTrue()
        assertThat(dest.canAcceptNewWork).isTrue()

        val queued = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = dest.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = true,
        )
        val enqueued = queued as UploadEnqueueResult.Enqueued
        assertThat(enqueued.created).isTrue()
        assertThat(enqueued.work.state).isEqualTo(WorkState.QUEUED)
        assertThat(f.remoteRepo.getConfirmed()).isEmpty()

        val pump = f.orchestrator.pump()
        assertThat(pump.attemptedTransfers).isEqualTo(1)
        val finished = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(finished.state).isEqualTo(WorkState.CONFIRMED)
        assertThat(finished.confirmedAtMillis).isNotNull()
        assertThat(finished.leaseOwner).isNull()

        val backup = f.remoteRepo.getConfirmed().single()
        assertThat(backup.localMediaId).isEqualTo(local.id)
        assertThat(backup.originalDisplayName).isEqualTo(local.displayName)
        assertThat(backup.originalSha256).isEqualTo(sha256(bytes))
        assertThat(backup.originalSizeBytes).isEqualTo(bytes.size.toLong())
        assertThat(backup.integrity.level).isEqualTo(IntegrityLevel.SHA256_VERIFIED)
        assertThat(backup.destinationId).isEqualTo(dest.id)
        assertThat(backup.remoteReference.remotePeerId).isEqualTo(dest.remotePeerId)
        assertThat(f.gateway.uploadCallCount).isEqualTo(1)
        assertThat(f.gateway.storedUploadCount).isEqualTo(1)
        assertThat(f.gateway.storedBytesFor(backup.remoteReference)).isEqualTo(bytes)

        val page = (f.gateway.enumerateDestination(dest.id) as GatewayResult.Success).value
        val marker = ArchiveMarkerCodec.decode(page.items.single().marker)!!
        assertThat(marker.backupId).isEqualTo(backup.id)
        assertThat(marker.originalSha256).isEqualTo(sha256(bytes))
        assertThat(marker.originalDisplayName).isEqualTo(local.displayName)

        val storedLocal = f.localRepo.getById(local.id)!!
        assertThat(storedLocal.sha256).isEqualTo(sha256(bytes))
        assertThat(f.localRepo.relationFor(storedLocal)).isEqualTo(LocalBackupRelation.BACKED_UP)

        val duplicate = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = dest.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = true,
        )
        assertThat(duplicate).isInstanceOf(UploadEnqueueResult.AlreadyBackedUp::class.java)
        assertThat((duplicate as UploadEnqueueResult.AlreadyBackedUp).backup.id).isEqualTo(backup.id)
    }

    @Test
    fun networkAndChargingConstraintsDelayUploadWithoutConsumingTransfer() = runTest {
        val f = Fixture()
        val bytes = "constraint payload".toByteArray()
        val local = testLocalItem(id = "local-c", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        val dest = f.setupDestination()

        f.conditions.networkState = NetworkState.METERED
        f.conditions.charging = false
        val enqueued = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = dest.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = true,
        ) as UploadEnqueueResult.Enqueued
        val firstPump = f.orchestrator.pump()
        assertThat(firstPump.attemptedTransfers).isEqualTo(0)
        assertThat(f.gateway.uploadCallCount).isEqualTo(0)
        assertThat(f.remoteRepo.getAll()).isEmpty()
        val blockedNetwork = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(blockedNetwork.state).isEqualTo(WorkState.WAITING_CONSTRAINTS)
        assertThat(blockedNetwork.lastErrorCategory).isEqualTo(ErrorCategory.NETWORK_POLICY_BLOCKED)

        f.conditions.networkState = NetworkState.UNMETERED
        f.orchestrator.pump()
        assertThat(f.gateway.uploadCallCount).isEqualTo(0)
        val blockedCharging = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(blockedCharging.state).isEqualTo(WorkState.WAITING_CONSTRAINTS)
        assertThat(blockedCharging.lastErrorCategory).isEqualTo(ErrorCategory.CHARGING_REQUIRED)

        f.conditions.charging = true
        val finalPump = f.orchestrator.pump()
        assertThat(finalPump.attemptedTransfers).isEqualTo(1)
        assertThat(f.queueRepo.getById(enqueued.work.id)!!.state).isEqualTo(WorkState.CONFIRMED)
        assertThat(f.gateway.uploadCallCount).isEqualTo(1)
        assertThat(f.remoteRepo.getConfirmed()).hasSize(1)
    }

    @Test
    fun authorizationGateBlocksUploadAndResumesAfterReconnectAndExplicitRetry() = runTest {
        val f = Fixture()
        val bytes = "auth gated payload".toByteArray()
        val local = testLocalItem(id = "local-a", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        val dest = f.setupDestination()
        assertThat((f.gateway.logout() as GatewayResult.Success).value.state).isEqualTo(AuthFlowState.DISCONNECTED)

        val enqueued = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = dest.id,
            networkPolicy = NetworkPolicy.WIFI_AND_MOBILE,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued

        f.orchestrator.pump()
        val waiting = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(waiting.state).isEqualTo(WorkState.AUTH_REQUIRED)
        assertThat(waiting.lastErrorCategory).isEqualTo(ErrorCategory.AUTH_REQUIRED)
        assertThat(f.gateway.uploadCallCount).isEqualTo(0)
        assertThat(f.remoteRepo.getAll()).isEmpty()

        assertThat(f.gateway.beginAuthorization()).isInstanceOf(GatewayResult.Success::class.java)
        assertThat(f.gateway.submitPhoneNumber("+10000000000")).isInstanceOf(GatewayResult.Success::class.java)
        val codeResult = f.gateway.submitVerificationCode("00000")
        assertThat((codeResult as GatewayResult.Success).value.state).isEqualTo(AuthFlowState.CONNECTED)

        val retried = f.queueRepo.retry(enqueued.work.id)
        assertThat(retried).isInstanceOf(WorkControlResult.Updated::class.java)
        assertThat((retried as WorkControlResult.Updated).item.state).isEqualTo(WorkState.QUEUED)
        f.orchestrator.pump()
        assertThat(f.queueRepo.getById(enqueued.work.id)!!.state).isEqualTo(WorkState.CONFIRMED)
        assertThat(f.remoteRepo.getConfirmed()).hasSize(1)
        assertThat(f.gateway.storedBytesFor(f.remoteRepo.getConfirmed().single().remoteReference)).isEqualTo(bytes)
    }

    @Test
    fun lostUploadResponseReconcilesByClientTokenWithoutDuplicateRemoteCopy() = runTest {
        val f = Fixture()
        val bytes = "lost response original bytes".toByteArray()
        val local = testLocalItem(id = "local-l", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        val dest = f.setupDestination()

        val enqueued = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = dest.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued
        f.gateway.loseNextUploadResponse = true
        f.orchestrator.pump()

        val retry = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(retry.state).isEqualTo(WorkState.RETRY_WAIT)
        assertThat(retry.lastErrorCategory).isEqualTo(ErrorCategory.TRANSIENT_SERVICE)
        assertThat(retry.nextAttemptAtMillis).isNotNull()
        assertThat(f.gateway.storedUploadCount).isEqualTo(1)
        assertThat(f.remoteRepo.getAll()).isEmpty()

        f.clock.now += 60_000
        f.orchestrator.pump()
        assertThat(f.queueRepo.getById(enqueued.work.id)!!.state).isEqualTo(WorkState.CONFIRMED)
        assertThat(f.gateway.storedUploadCount).isEqualTo(1)
        assertThat(f.gateway.uploadCallCount).isEqualTo(1)
        val backup = f.remoteRepo.getConfirmed().single()
        assertThat(f.gateway.storedBytesFor(backup.remoteReference)).isEqualTo(bytes)
    }

    @Test
    fun transientUploadFailureRetriesAndThenConfirms() = runTest {
        val f = Fixture()
        val bytes = "transient failure payload".toByteArray()
        val local = testLocalItem(id = "local-t", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        val dest = f.setupDestination()
        val enqueued = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = dest.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued

        f.gateway.failNextUpload(GatewayError(ErrorCategory.TRANSIENT_SERVICE, safeDetail = "simulated temporary outage"))
        f.orchestrator.pump()
        val failed = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(failed.state).isEqualTo(WorkState.RETRY_WAIT)
        assertThat(failed.nextAttemptAtMillis).isEqualTo(f.clock.now + 30_000)
        assertThat(f.remoteRepo.getAll()).isEmpty()
        assertThat(f.gateway.uploadCallCount).isEqualTo(1)

        f.clock.now += 30_000
        f.orchestrator.pump()
        assertThat(f.queueRepo.getById(enqueued.work.id)!!.state).isEqualTo(WorkState.CONFIRMED)
        assertThat(f.gateway.uploadCallCount).isEqualTo(2)
        assertThat(f.gateway.storedUploadCount).isEqualTo(1)
        assertThat(f.remoteRepo.getConfirmed()).hasSize(1)
    }

    @Test
    fun integrityMismatchNeverConfirmsAndExplicitRetryReconcilesStoredRemoteCopy() = runTest {
        val f = Fixture()
        val bytes = "integrity protected payload".toByteArray()
        val local = testLocalItem(id = "local-i", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        val dest = f.setupDestination()
        val enqueued = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = dest.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued

        f.gateway.tamperNextUploadReceiptSha = true
        f.orchestrator.pump()
        val failed = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(failed.state).isEqualTo(WorkState.FAILED)
        assertThat(failed.lastErrorCategory).isEqualTo(ErrorCategory.INTEGRITY_MISMATCH)
        assertThat(f.remoteRepo.getAll()).isEmpty()
        assertThat(f.gateway.storedUploadCount).isEqualTo(1)

        val retried = f.queueRepo.retry(enqueued.work.id)
        assertThat(retried).isInstanceOf(WorkControlResult.Updated::class.java)
        f.orchestrator.pump()
        assertThat(f.queueRepo.getById(enqueued.work.id)!!.state).isEqualTo(WorkState.CONFIRMED)
        assertThat(f.gateway.storedUploadCount).isEqualTo(1)
        assertThat(f.remoteRepo.getConfirmed()).hasSize(1)
    }

    @Test
    fun restoreStagesVerifiesPublishesAndLinksCloudOnlyBackup() = runTest {
        val f = Fixture()
        val bytes = "restore me exactly".toByteArray()
        val local = testLocalItem(id = "local-r", name = "holiday.jpg", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        val dest = f.setupDestination()
        val backup = f.uploadConfirmed(local, bytes)

        assertThat(f.localRepo.removeLocalCatalogueEntry(local.id)).isTrue()
        assertThat(f.localRepo.getById(local.id)).isNull()
        val cloudOnly = f.remoteRepo.getCloudOnly()
        assertThat(cloudOnly.map { it.id }).containsExactly(backup.id)
        assertThat(f.gateway.storedItemCount()).isEqualTo(1)

        val enqueued = f.coordinator.queueRestore(
            remoteBackupId = backup.id,
            targetLocationRef = "mediastore:images:Download/FCG",
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as RestoreEnqueueResult.Enqueued
        assertThat(enqueued.work.operation).isEqualTo(com.fcg.core.model.WorkOperation.RESTORE)
        assertThat(enqueued.work.restoreTargetLocationRef).isEqualTo("mediastore:images:Download/FCG")

        val pump = f.orchestrator.pump()
        assertThat(pump.attemptedTransfers).isEqualTo(1)
        val completed = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(completed.state).isEqualTo(WorkState.COMPLETED)
        assertThat(completed.completedAtMillis).isNotNull()
        assertThat(f.restoreHistory.hasCompletedRestore(backup.id, "mediastore:images:Download/FCG")).isTrue()

        val restoredRecord = f.remoteRepo.getById(backup.id)!!
        assertThat(restoredRecord.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        val restoredLocalId = restoredRecord.localMediaId
        assertThat(restoredLocalId).isNotNull()
        assertThat(restoredLocalId).isNotEqualTo(local.id)
        val restoredLocal = f.localRepo.getById(restoredLocalId!!)!!
        assertThat(restoredLocal.displayName).isEqualTo("holiday.jpg")
        assertThat(restoredLocal.sha256).isEqualTo(sha256(bytes))
        assertThat(restoredLocal.sizeBytes).isEqualTo(bytes.size.toLong())
        assertThat(f.content.restoredFiles.values.single()).isEqualTo(bytes)
        assertThat(f.gateway.storedBytesFor(backup.remoteReference)).isEqualTo(bytes)
        assertThat(f.gateway.downloadCallCount).isEqualTo(1)
        assertThat(f.content.stagingCreated).isEqualTo(1)
        assertThat(f.content.stagingDeleted).isEqualTo(1)
        assertThat(f.content.stagingCloseCount).isEqualTo(1)
        assertThat(f.localRepo.relationFor(restoredLocal)).isEqualTo(LocalBackupRelation.BACKED_UP)

        val duplicateQueue = f.coordinator.queueRestore(
            remoteBackupId = backup.id,
            targetLocationRef = "mediastore:images:Download/FCG",
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as RestoreEnqueueResult.Enqueued
        assertThat(duplicateQueue.created).isFalse()
        assertThat(duplicateQueue.work.id).isEqualTo(enqueued.work.id)
        assertThat(duplicateQueue.work.state).isEqualTo(WorkState.COMPLETED)
    }

    @Test
    fun corruptedDownloadFailsWithoutPublishingOrCompleting() = runTest {
        val f = Fixture()
        val bytes = "remote bytes intact".toByteArray()
        val local = testLocalItem(id = "local-d", name = "clip.mp4", mime = "video/mp4", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val backup = f.uploadConfirmed(local, bytes)

        f.gateway.corruptNextDownloadBytes = true
        val enqueued = f.coordinator.queueRestore(
            remoteBackupId = backup.id,
            targetLocationRef = "mediastore:video:FCG",
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as RestoreEnqueueResult.Enqueued
        f.orchestrator.pump()

        val failed = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(failed.state).isEqualTo(WorkState.FAILED)
        assertThat(failed.lastErrorCategory).isEqualTo(ErrorCategory.INTEGRITY_MISMATCH)
        assertThat(f.restoreHistory.hasCompletedRestore(backup.id, "mediastore:video:FCG")).isFalse()
        assertThat(f.content.restoredFiles).isEmpty()
        assertThat(f.content.stagingCreated).isEqualTo(1)
        assertThat(f.content.stagingDeleted).isEqualTo(1)
        assertThat(f.localRepo.getAll()).hasSize(1)
        assertThat(f.localRepo.getById(local.id)).isNotNull()
        assertThat(f.remoteRepo.getById(backup.id)!!.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(f.remoteRepo.getById(backup.id)!!.localMediaId).isEqualTo(local.id)
    }

    @Test
    fun explicitRemoteDeleteReconcilesUnavailableAndPreservesLocalMedia() = runTest {
        val f = Fixture()
        val bytesA = "remote delete candidate".toByteArray()
        val bytesB = "external deletion candidate".toByteArray()
        val localA = testLocalItem(id = "local-x", name = "one.jpg", size = bytesA.size.toLong(), now = f.clock.now)
        val localB = testLocalItem(id = "local-y", name = "two.jpg", size = bytesB.size.toLong(), now = f.clock.now)
        f.seedLocal(localA to bytesA, localB to bytesB)
        f.setupDestination()
        val backupA = f.uploadConfirmed(localA, bytesA)
        val backupB = f.uploadConfirmed(localB, bytesB)
        assertThat(f.gateway.storedItemCount()).isEqualTo(2)

        val deleted = f.remoteDeleteService.deleteRemoteExplicitly(backupA.id)
        assertThat(deleted).isInstanceOf(RemoteDeleteService.DeleteResult.Deleted::class.java)
        val afterDeleteA = (deleted as RemoteDeleteService.DeleteResult.Deleted).record
        assertThat(afterDeleteA.status).isEqualTo(RemoteBackupStatus.DELETED_REMOTE)
        assertThat(f.remoteRepo.getById(backupA.id)!!.status).isEqualTo(RemoteBackupStatus.DELETED_REMOTE)
        assertThat(f.localRepo.getById(localA.id)).isNotNull()
        assertThat(f.content.files[localA.id.value]!!.present).isTrue()
        assertThat(f.gateway.deleteCallCount).isEqualTo(1)

        val deletedAgain = f.remoteDeleteService.deleteRemoteExplicitly(backupA.id)
        assertThat(deletedAgain).isInstanceOf(RemoteDeleteService.DeleteResult.AlreadyDeleted::class.java)
        assertThat(f.gateway.deleteCallCount).isEqualTo(1)

        // Simulate deletion outside FCG (e.g. another Telegram client), then reconcile.
        val externalDelete = f.gateway.deleteRemote(backupB.remoteReference)
        assertThat(externalDelete).isInstanceOf(GatewayResult.Success::class.java)
        val reconcile = f.archiveService.reconcileRemoteAvailability(backupB.destinationId)
        assertThat(reconcile.error).isNull()
        assertThat(reconcile.checked).isEqualTo(1)
        assertThat(reconcile.markedUnavailable).isEqualTo(1)
        assertThat(f.remoteRepo.getById(backupB.id)!!.status).isEqualTo(RemoteBackupStatus.REMOTE_UNAVAILABLE)
        assertThat(f.localRepo.getById(localB.id)).isNotNull()
        assertThat(f.content.files[localB.id.value]!!.present).isTrue()

        f.gateway.setAvailability(backupB.remoteReference, com.fcg.core.telegramapi.RemoteAvailabilityStatus.AVAILABLE)
        val recovered = f.archiveService.reconcileRemoteAvailability(backupB.destinationId)
        assertThat(recovered.markedAvailableAgain).isEqualTo(1)
        assertThat(f.remoteRepo.getById(backupB.id)!!.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
    }

    @Test
    fun archiveScanResumesAcrossPagesAfterFailureAndReconstructsCloudOnlyGallery() = runTest {
        val f = Fixture(pageSize = 2)
        val entries = (1..3).map { index ->
            val bytes = "archive item number $index".toByteArray()
            testLocalItem(
                id = "local-arc-$index",
                name = "archive-$index.jpg",
                size = bytes.size.toLong(),
                now = f.clock.now,
            ) to bytes
        }
        f.seedLocal(*entries.toTypedArray())
        f.setupDestination()
        entries.forEach { (item, bytes) -> f.uploadConfirmed(item, bytes) }
        assertThat(f.gateway.storedItemCount()).isEqualTo(3)

        val freshDb = openDatabase().also { databases += it }
        val freshDestinations = DestinationRepository(freshDb, f.gateway, f.clock)
        assertThat(freshDestinations.refreshFromGateway())
            .isInstanceOf(GatewayResult.Success::class.java)
        assertThat(freshDestinations.selectActiveDestination(f.destination.id).selectable).isTrue()
        val freshArchives = ArchiveReconstructionService(freshDb, f.gateway, f.clock)
        val freshBackups = RemoteBackupRepository(freshDb, f.clock)
        val freshScans = ArchiveScanRepository(freshDb)

        f.gateway.failEnumerateOnCallNumber = 2
        val first = freshArchives.scanDestination(f.destination.id)
        assertThat(first.error).isNotNull()
        assertThat(first.scan.state).isEqualTo(com.fcg.core.database.ArchiveScanState.FAILED)
        assertThat(first.scan.nextPageToken).isEqualTo("2")
        assertThat(first.scan.pagesScanned).isEqualTo(1)
        assertThat(first.scan.itemsSeen).isEqualTo(2)
        assertThat(first.scan.itemsReconstructed).isEqualTo(2)
        assertThat(freshBackups.getConfirmed()).hasSize(2)

        val resumed = freshArchives.resumeScan(first.scan.id)!!
        assertThat(resumed.error).isNull()
        assertThat(resumed.scan.state).isEqualTo(com.fcg.core.database.ArchiveScanState.COMPLETED)
        assertThat(resumed.scan.pagesScanned).isEqualTo(2)
        assertThat(resumed.scan.itemsSeen).isEqualTo(3)
        assertThat(resumed.scan.itemsReconstructed).isEqualTo(3)
        assertThat(resumed.scan.nextPageToken).isNull()
        assertThat(freshScans.getById(first.scan.id)!!.state)
            .isEqualTo(com.fcg.core.database.ArchiveScanState.COMPLETED)

        val reconstructed = freshBackups.getConfirmed()
        assertThat(reconstructed).hasSize(3)
        assertThat(reconstructed.all { it.localMediaId == null }).isTrue()
        assertThat(reconstructed.all { it.integrity.level == IntegrityLevel.REMOTE_ACCEPTED }).isTrue()
        assertThat(reconstructed.map { it.originalDisplayName }.toSet())
            .containsExactly("archive-1.jpg", "archive-2.jpg", "archive-3.jpg")

        val secondScan = freshArchives.scanDestination(f.destination.id)
        assertThat(secondScan.error).isNull()
        assertThat(secondScan.scan.itemsSeen).isEqualTo(3)
        assertThat(secondScan.scan.itemsReconstructed).isEqualTo(0)
        assertThat(freshBackups.getConfirmed()).hasSize(3)
    }

    @Test
    fun localDiscoveryPreservesHiddenStateAndPartialPermissionNeverMarksMissing() = runTest {
        val f = Fixture(registerDestination = false)
        val bytesA = "a content".toByteArray()
        val bytesB = "bb content".toByteArray()
        val a = testLocalItem(id = "local-pa", name = "a.jpg", size = bytesA.size.toLong(), now = f.clock.now)
        val b = testLocalItem(id = "local-pb", name = "b.jpg", size = bytesB.size.toLong(), now = f.clock.now)
        f.seedLocal(a to bytesA, b to bytesB)
        assertThat(f.localRepo.getAll()).hasSize(2)

        assertThat(f.localRepo.setHidden(a.id, true)!!.hidden).isTrue()
        val partial = f.localRepo.applyDiscovery(
            sourceKind = LocalSourceKind.MEDIASTORE,
            result = discoveryOf(listOf(b), permission = MediaPermissionState.PARTIAL, now = f.clock.now),
            fullScan = false,
            nowMillis = f.clock.now,
        )
        assertThat(partial.markedMissing).isEqualTo(0)
        val aPartial = f.localRepo.getById(a.id)!!
        assertThat(aPartial.hidden).isTrue()
        assertThat(aPartial.accessState).isEqualTo(LocalAccessState.ACCESSIBLE)
        assertThat(f.localRepo.getById(b.id)!!.permissionState).isEqualTo(MediaPermissionState.PARTIAL)

        val full = f.localRepo.applyDiscovery(
            sourceKind = LocalSourceKind.MEDIASTORE,
            result = discoveryOf(listOf(b), permission = MediaPermissionState.FULL, now = f.clock.now),
            fullScan = true,
            nowMillis = f.clock.now,
        )
        assertThat(full.markedMissing).isEqualTo(1)
        val aFull = f.localRepo.getById(a.id)!!
        assertThat(aFull.hidden).isTrue()
        assertThat(aFull.accessState).isEqualTo(LocalAccessState.MISSING)
        assertThat(f.localRepo.getById(b.id)!!.hidden).isFalse()
        assertThat(f.localRepo.sourceState(LocalSourceKind.MEDIASTORE)!!.permissionState)
            .isEqualTo(MediaPermissionState.FULL)

        val hiddenB = f.localRepo.setHidden(b.id, true)!!
        assertThat(hiddenB.hidden).isTrue()
        assertThat(f.localRepo.setHidden(b.id, false)!!.hidden).isFalse()
    }

    @Test
    fun localDiscoveryMarksPersistedRowSeenWhenIncomingIdDiffers() = runTest {
        val f = Fixture(registerDestination = false)
        val bytes = "same media".toByteArray()
        val original = testLocalItem(id = "local-canonical", name = "same.jpg", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(original to bytes)
        assertThat(f.localRepo.setHidden(original.id, true)!!.hidden).isTrue()

        val incoming = testLocalItem(id = "local-changed", name = "same.jpg", size = bytes.size.toLong(), now = f.clock.now)
            .copy(
                sourceKind = original.sourceKind,
                sourceIdentity = original.sourceIdentity,
                accessState = LocalAccessState.ACCESSIBLE,
            )
        val summary = f.localRepo.applyDiscovery(
            sourceKind = LocalSourceKind.MEDIASTORE,
            result = discoveryOf(listOf(incoming), permission = MediaPermissionState.FULL, now = f.clock.now + 1_000),
            fullScan = true,
            nowMillis = f.clock.now + 1_000,
        )
        assertThat(summary.added).isEqualTo(0)
        assertThat(summary.updated).isEqualTo(1)
        assertThat(summary.markedMissing).isEqualTo(0)

        val all = f.localRepo.getAll()
        assertThat(all).hasSize(1)
        val persisted = all.single()
        assertThat(persisted.id.value).isEqualTo("local-canonical")
        assertThat(persisted.sourceIdentity).isEqualTo(original.sourceIdentity)
        assertThat(persisted.hidden).isTrue()
        assertThat(persisted.accessState).isEqualTo(LocalAccessState.ACCESSIBLE)
        assertThat(persisted.permissionState).isEqualTo(MediaPermissionState.FULL)
        assertThat(persisted.lastIndexedAtMillis).isEqualTo(f.clock.now + 1_000)
        assertThat(f.localRepo.getById(com.fcg.core.model.LocalMediaId("local-changed"))).isNull()
    }

    @Test
    fun automaticBackupRulesRequireExplicitConfirmationAndRespectExclusions() = runTest {
        val f = Fixture()
        val visibleBytes = "automatic rule photo".toByteArray()
        val hiddenBytes = "hidden manual photo".toByteArray()
        val visible = testLocalItem(id = "local-rule-1", name = "rule1.jpg", size = visibleBytes.size.toLong(), now = f.clock.now)
        val hidden = testLocalItem(id = "local-rule-2", name = "rule2.jpg", size = hiddenBytes.size.toLong(), now = f.clock.now)
            .copy(hidden = true)
        f.seedLocal(visible to visibleBytes, hidden to hiddenBytes)
        val dest = f.setupDestination()

        val ruleId = BackupRuleId("rule-1")
        val unconfirmedModel = runCatching {
            BackupRule(
                id = ruleId,
                name = "Camera auto backup",
                categories = setOf(com.fcg.core.model.MediaCategory.PHOTO),
                createdAtMillis = f.clock.now,
                enabled = true,
            )
        }
        assertThat(unconfirmedModel.isFailure).isTrue()

        val preConfirmedInput = BackupRule(
            id = ruleId,
            name = "Camera auto backup",
            categories = setOf(com.fcg.core.model.MediaCategory.PHOTO),
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            createdAtMillis = f.clock.now,
            enabled = true,
            confirmedAtMillis = f.clock.now - 1_000,
        )
        val unconfirmedSave = runCatching {
            f.ruleRepo.saveRule(preConfirmedInput, userConfirmedEnable = false, nowMillis = f.clock.now)
        }
        assertThat(unconfirmedSave.isFailure).isTrue()
        assertThat(f.ruleRepo.getRules()).isEmpty()

        val saved = f.ruleRepo.saveRule(
            preConfirmedInput,
            userConfirmedEnable = true,
            nowMillis = f.clock.now,
        )
        assertThat(saved.confirmedAtMillis).isEqualTo(f.clock.now)
        assertThat(saved.enabled).isTrue()

        val autoHidden = f.coordinator.queueAutomaticUpload(hidden.id, dest.id, isNewlyDiscovered = true)
        assertThat(autoHidden).isInstanceOf(UploadEnqueueResult.Rejected::class.java)
        assertThat((autoHidden as UploadEnqueueResult.Rejected).detail).contains("Hidden")

        val autoVisible = f.coordinator.queueAutomaticUpload(visible.id, dest.id, isNewlyDiscovered = true)
        assertThat(autoVisible).isInstanceOf(UploadEnqueueResult.Enqueued::class.java)
        assertThat((autoVisible as UploadEnqueueResult.Enqueued).work.provenance)
            .isEqualTo(com.fcg.core.model.WorkProvenance.AUTOMATIC_RULE)

        val manualHidden = f.coordinator.queueManualUpload(
            localMediaId = hidden.id,
            destinationId = dest.id,
            networkPolicy = NetworkPolicy.WIFI_AND_MOBILE,
            chargingOnly = false,
        )
        assertThat(manualHidden).isInstanceOf(UploadEnqueueResult.Enqueued::class.java)

        f.orchestrator.pump()
        assertThat(f.remoteRepo.getConfirmed()).hasSize(2)
        assertThat(f.queueRepo.getById(autoVisible.work.id)!!.state)
            .isEqualTo(WorkState.CONFIRMED)
        assertThat(f.queueRepo.getById((manualHidden as UploadEnqueueResult.Enqueued).work.id)!!.state)
            .isEqualTo(WorkState.CONFIRMED)
    }

    @Test
    fun oversizedOriginalFailsPreflightWithoutAlterationOrUpload() = runTest {
        val f = Fixture(maxUploadBytes = 8)
        val bytes = "this payload is definitely larger than eight bytes".toByteArray()
        val local = testLocalItem(id = "local-big", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        val dest = f.setupDestination()
        val enqueued = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = dest.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued

        f.orchestrator.pump()
        val failed = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(failed.state).isEqualTo(WorkState.FAILED)
        assertThat(failed.lastErrorCategory).isEqualTo(ErrorCategory.FILE_TOO_LARGE)
        assertThat(f.gateway.uploadCallCount).isEqualTo(0)
        assertThat(f.gateway.storedItemCount()).isEqualTo(0)
        assertThat(f.remoteRepo.getAll()).isEmpty()
        assertThat(f.content.files[local.id.value]!!.bytes).isEqualTo(bytes)
        assertThat(f.localRepo.getById(local.id)!!.sizeBytes).isEqualTo(bytes.size.toLong())
    }

    @Test
    fun expiredActiveLeaseRecoversToQueuedWithoutConfirmation() = runTest {
        val f = Fixture()
        val bytes = "lease recovery payload".toByteArray()
        val local = testLocalItem(id = "local-lease", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        val dest = f.setupDestination()
        val enqueued = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = dest.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued

        val dao = f.db.workDao()
        val original = dao.getById(enqueued.work.id.value)!!
        dao.update(
            original.copy(
                state = WorkState.UPLOADING,
                leaseOwner = "crashed-worker",
                leaseExpiresAtMillis = f.clock.now + 1_000,
                attemptCount = 1,
            ),
        )
        f.clock.now += 2_000
        val recovered = f.queueRepo.recoverExpiredLeases(f.clock.now)
        assertThat(recovered).isEqualTo(1)
        val afterRecovery = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(afterRecovery.state).isEqualTo(WorkState.QUEUED)
        assertThat(afterRecovery.leaseOwner).isNull()
        assertThat(f.remoteRepo.getAll()).isEmpty()

        f.orchestrator.pump()
        assertThat(f.queueRepo.getById(enqueued.work.id)!!.state).isEqualTo(WorkState.CONFIRMED)
        assertThat(f.gateway.uploadCallCount).isEqualTo(1)
        assertThat(f.remoteRepo.getConfirmed()).hasSize(1)
    }

    @Test
    fun destinationRefreshRequiresExplicitVerifiedSelection() = runTest {
        val f = Fixture()
        val refreshed = f.destinationRepo.refreshFromGateway()
        assertThat(refreshed).isInstanceOf(GatewayResult.Success::class.java)
        val before = f.destinationRepo.getById(f.destination.id)!!
        assertThat(before.activeForNewWork).isFalse()
        assertThat(before.availability).isEqualTo(com.fcg.core.model.DestinationAvailability.AVAILABLE)

        val allowed = f.destinationRepo.selectActiveDestination(f.destination.id)
        assertThat(allowed.selectable).isTrue()
        assertThat(f.destinationRepo.getById(f.destination.id)!!.activeForNewWork).isTrue()

        val unpostable = testDestination(id = "dst_unpostable", peerId = "channel-2", active = false)
            .copy(canPost = false)
        f.gateway.registerDestination(unpostable)
        f.destinationRepo.refreshFromGateway()
        assertThat(f.destinationRepo.getById(f.destination.id)!!.activeForNewWork).isTrue()
        assertThat(f.destinationRepo.getById(unpostable.id)!!.activeForNewWork).isFalse()

        val denied = f.destinationRepo.selectActiveDestination(unpostable.id)
        assertThat(denied.selectable).isFalse()
        assertThat(denied.reason).contains("Posting")
        assertThat(f.destinationRepo.getById(unpostable.id)!!.activeForNewWork).isFalse()
        assertThat(f.destinationRepo.getActive()!!.id).isEqualTo(f.destination.id)
    }

    @Test
    fun savedMessagesDestinationPersistsRefreshSelectionAndAllowsUploadProcessing() = runTest {
        val f = Fixture()
        val saved = f.destination.copy(
            kind = DestinationKind.SAVED_MESSAGES,
            displayName = "Saved Messages",
            remotePeerId = "42",
            activeForNewWork = false,
        )
        f.gateway.registerDestination(saved)

        val refreshed = f.destinationRepo.refreshFromGateway()
        assertThat(refreshed).isInstanceOf(GatewayResult.Success::class.java)
        val reopenedRepo = DestinationRepository(f.db, f.gateway, f.clock)
        val persisted = reopenedRepo.getById(saved.id)!!
        assertThat(persisted.kind).isEqualTo(DestinationKind.SAVED_MESSAGES)
        assertThat(persisted.displayName).isEqualTo("Saved Messages")
        assertThat(persisted.activeForNewWork).isFalse()
        assertThat(reopenedRepo.getActive()).isNull()

        val bytes = "saved destination payload".toByteArray()
        val local = testLocalItem(
            id = "local-saved-destination",
            name = "Saved.jpg",
            size = bytes.size.toLong(),
            now = f.clock.now,
        )
        f.seedLocal(local to bytes)
        val blocked = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = saved.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        )
        assertThat(blocked).isInstanceOf(UploadEnqueueResult.Rejected::class.java)

        val selection = reopenedRepo.selectActiveDestination(saved.id)
        assertThat(selection.selectable).isTrue()
        val active = f.destinationRepo.getActive()!!
        assertThat(active.id).isEqualTo(saved.id)
        assertThat(active.kind).isEqualTo(DestinationKind.SAVED_MESSAGES)
        assertThat(active.activeForNewWork).isTrue()
        assertThat(active.canAcceptNewWork).isTrue()

        val queued = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = active.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        )
        assertThat(queued).isInstanceOf(UploadEnqueueResult.Enqueued::class.java)
        f.orchestrator.pump()
        val record = f.remoteRepo.getConfirmed().single()
        assertThat(record.destinationId).isEqualTo(saved.id)
        assertThat(record.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(f.gateway.storedBytesFor(record.remoteReference)).isEqualTo(bytes)
    }

    @Test
    fun queuePauseAndCancelControlWorkWithoutRemoteSideEffects() = runTest {
        val f = Fixture()
        val bytes = "paused payload".toByteArray()
        val local = testLocalItem(id = "local-pause", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        val dest = f.setupDestination()
        f.conditions.networkState = NetworkState.OFFLINE
        val first = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = dest.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued

        val paused = f.queueRepo.pauseAll(f.clock.now)
        assertThat(paused).isEqualTo(1)
        assertThat(f.queueRepo.isPaused()).isTrue()
        assertThat(f.queueRepo.getById(first.work.id)!!.state).isEqualTo(WorkState.PAUSED)
        assertThat(f.orchestrator.pump().attemptedTransfers).isEqualTo(0)

        val resumed = f.queueRepo.resumeAll(f.clock.now)
        assertThat(resumed).isEqualTo(1)
        assertThat(f.queueRepo.isPaused()).isFalse()
        assertThat(f.queueRepo.getById(first.work.id)!!.state).isEqualTo(WorkState.QUEUED)

        val cancelled = f.queueRepo.cancel(first.work.id, f.clock.now)
        assertThat(cancelled).isInstanceOf(WorkControlResult.Updated::class.java)
        assertThat(f.queueRepo.getById(first.work.id)!!.state).isEqualTo(WorkState.CANCELLED)
        f.orchestrator.pump()
        assertThat(f.gateway.uploadCallCount).isEqualTo(0)
        assertThat(f.remoteRepo.getAll()).isEmpty()
    }

    @Test
    fun queueSupportClassifiesAllImplementedOperationsAsSupported() = runTest {
        val f = Fixture(registerDestination = false)
        for (operation in WorkOperation.entries) {
            assertThat(f.queueRepo.operationSupport(operation)).isEqualTo(WorkQueueSupport.SUPPORTED)
            assertThat(operation.queueSupport).isEqualTo(WorkQueueSupport.SUPPORTED)
            assertThat(operation.isQueueExecutable).isTrue()
        }
    }

    @Test
    fun verifyRemoteQueueOperationUpdatesStatusWithEvidenceAndPreservesLocalMedia() = runTest {
        val f = Fixture()
        val bytesA = "verify remote available bytes".toByteArray()
        val bytesB = "verify remote missing bytes".toByteArray()
        val localA = testLocalItem(id = "local-v1", name = "v1.jpg", size = bytesA.size.toLong(), now = f.clock.now)
        val localB = testLocalItem(id = "local-v2", name = "v2.jpg", size = bytesB.size.toLong(), now = f.clock.now)
        f.seedLocal(localA to bytesA, localB to bytesB)
        f.setupDestination()
        val backupA = f.uploadConfirmed(localA, bytesA)
        val backupB = f.uploadConfirmed(localB, bytesB)
        val localBefore = f.localRepo.getAll().associateBy { it.id }
        val localBytesBefore = f.content.files.mapValues { it.value.bytes.toList() }

        assertThat(f.gateway.deleteRemote(backupB.remoteReference)).isInstanceOf(GatewayResult.Success::class.java)

        val enqueued = f.coordinator.queueVerifyRemote(
            remoteBackupId = backupB.id,
            destinationId = backupB.destinationId,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as VerifyRemoteEnqueueResult.Enqueued
        assertThat(enqueued.created).isTrue()
        assertThat(enqueued.work.operation).isEqualTo(WorkOperation.VERIFY_REMOTE)
        assertThat(enqueued.work.remoteBackupId).isEqualTo(backupB.id)
        assertThat(enqueued.work.destinationId).isEqualTo(backupB.destinationId)

        val duplicate = f.coordinator.queueVerifyRemote(
            remoteBackupId = backupB.id,
            destinationId = backupB.destinationId,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as VerifyRemoteEnqueueResult.Enqueued
        assertThat(duplicate.created).isFalse()
        assertThat(duplicate.work.id).isEqualTo(enqueued.work.id)

        f.orchestrator.pump()
        val finished = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(finished.state).isEqualTo(WorkState.COMPLETED)
        assertThat(finished.completedAtMillis).isNotNull()
        assertThat(finished.leaseOwner).isNull()
        assertThat(finished.leaseExpiresAtMillis).isNull()
        assertThat(f.remoteRepo.getById(backupB.id)!!.status)
            .isEqualTo(RemoteBackupStatus.REMOTE_UNAVAILABLE)
        assertThat(f.remoteRepo.getById(backupA.id)!!.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(f.localRepo.getAll().associateBy { it.id }).isEqualTo(localBefore)
        assertThat(f.content.files.mapValues { it.value.bytes.toList() }).isEqualTo(localBytesBefore)

        val completedDuplicate = f.coordinator.queueVerifyRemote(
            remoteBackupId = backupB.id,
            destinationId = backupB.destinationId,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as VerifyRemoteEnqueueResult.Enqueued
        assertThat(completedDuplicate.created).isFalse()
        assertThat(completedDuplicate.work.id).isEqualTo(enqueued.work.id)
        assertThat(completedDuplicate.work.state).isEqualTo(WorkState.COMPLETED)

        f.gateway.setAvailability(backupB.remoteReference, RemoteAvailabilityStatus.AVAILABLE)
        val freshPass = f.coordinator.queueVerifyRemote(
            remoteBackupId = backupB.id,
            destinationId = backupB.destinationId,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
            requestNonce = "second-pass",
        ) as VerifyRemoteEnqueueResult.Enqueued
        assertThat(freshPass.created).isTrue()
        assertThat(freshPass.work.id).isNotEqualTo(enqueued.work.id)
        f.orchestrator.pump()
        assertThat(f.queueRepo.getById(freshPass.work.id)!!.state).isEqualTo(WorkState.COMPLETED)
        assertThat(f.remoteRepo.getById(backupB.id)!!.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(f.localRepo.getAll().associateBy { it.id }).isEqualTo(localBefore)
    }

    @Test
    fun verifyRemoteFailureAndLeaseLossNeverMutateOrComplete() = runTest {
        val f = Fixture()
        val bytes = "verify remote failure guard".toByteArray()
        val local = testLocalItem(id = "local-v-fail", name = "vfail.jpg", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val backup = f.uploadConfirmed(local, bytes)
        val enqueued = f.coordinator.queueVerifyRemote(
            remoteBackupId = backup.id,
            destinationId = backup.destinationId,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as VerifyRemoteEnqueueResult.Enqueued

        val failingGateway = HookedTelegramGateway(f.gateway)
        failingGateway.checkAvailabilityAction = {
            GatewayResult.Failure(
                GatewayError(ErrorCategory.TRANSIENT_SERVICE, safeDetail = "simulated availability outage"),
            )
        }
        BackupOrchestrator(f.db, failingGateway, f.content, f.conditions, f.clock, f.queueRepo).pump()
        val failed = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(failed.state).isEqualTo(WorkState.RETRY_WAIT)
        assertThat(failed.lastErrorCategory).isEqualTo(ErrorCategory.TRANSIENT_SERVICE)
        assertThat(failed.completedAtMillis).isNull()
        assertThat(failed.leaseOwner).isNull()
        assertThat(f.remoteRepo.getById(backup.id)!!.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(f.localRepo.getById(local.id)).isNotNull()

        assertThat(f.queueRepo.retry(enqueued.work.id, f.clock.now))
            .isInstanceOf(WorkControlResult.Updated::class.java)
        val leaseLosingGateway = HookedTelegramGateway(f.gateway)
        leaseLosingGateway.checkAvailabilityAction = {
            val dao = f.db.workDao()
            val current = dao.getById(enqueued.work.id.value)!!
            dao.update(current.copy(leaseOwner = "foreign-worker"))
            GatewayResult.Success(RemoteAvailabilityStatus.MISSING)
        }
        BackupOrchestrator(f.db, leaseLosingGateway, f.content, f.conditions, f.clock, f.queueRepo).pump()
        val stored = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(stored.state).isEqualTo(WorkState.VERIFYING)
        assertThat(stored.leaseOwner).isEqualTo("foreign-worker")
        assertThat(stored.completedAtMillis).isNull()
        assertThat(f.remoteRepo.getById(backup.id)!!.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(f.content.files[local.id.value]!!.bytes.toList()).isEqualTo(bytes.toList())
    }

    @Test
    fun deleteRemoteQueueOperationDeletesOnlyRemoteCopyAndPreservesLocalMedia() = runTest {
        val f = Fixture()
        val bytes = "delete remote queue bytes".toByteArray()
        val local = testLocalItem(id = "local-del-q", name = "del.jpg", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val backup = f.uploadConfirmed(local, bytes)
        val localBefore = f.localRepo.getById(local.id)!!

        val enqueued = f.coordinator.queueDeleteRemote(
            remoteBackupId = backup.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as DeleteRemoteEnqueueResult.Enqueued
        assertThat(enqueued.created).isTrue()
        assertThat(enqueued.work.operation).isEqualTo(WorkOperation.DELETE_REMOTE)
        val duplicate = f.coordinator.queueDeleteRemote(
            remoteBackupId = backup.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as DeleteRemoteEnqueueResult.Enqueued
        assertThat(duplicate.created).isFalse()
        assertThat(duplicate.work.id).isEqualTo(enqueued.work.id)

        f.orchestrator.pump()
        val finished = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(finished.state).isEqualTo(WorkState.COMPLETED)
        assertThat(finished.completedAtMillis).isNotNull()
        assertThat(finished.leaseOwner).isNull()
        assertThat(f.gateway.storedItemCount()).isEqualTo(0)
        assertThat(f.gateway.storedBytesFor(backup.remoteReference)).isNull()
        assertThat(f.gateway.deleteCallCount).isEqualTo(1)
        assertThat(f.remoteRepo.getById(backup.id)!!.status).isEqualTo(RemoteBackupStatus.DELETED_REMOTE)
        assertThat(f.localRepo.getById(local.id)).isEqualTo(localBefore)
        assertThat(f.content.files[local.id.value]!!.present).isTrue()
        assertThat(f.content.files[local.id.value]!!.bytes.toList()).isEqualTo(bytes.toList())
        assertThat(f.localRepo.relationFor(localBefore)).isEqualTo(LocalBackupRelation.REMOTE_UNAVAILABLE)

        val again = f.coordinator.queueDeleteRemote(
            remoteBackupId = backup.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        )
        assertThat(again).isInstanceOf(DeleteRemoteEnqueueResult.Rejected::class.java)
        assertThat((again as DeleteRemoteEnqueueResult.Rejected).category)
            .isEqualTo(ErrorCategory.REMOTE_UNAVAILABLE)
    }

    @Test
    fun deleteRemoteFailureRetriesWithoutFalseDeletionAndLeaseLossRecoversConfirmedMissing() = runTest {
        val f = Fixture()
        val bytes = "delete remote recovery bytes".toByteArray()
        val local = testLocalItem(id = "local-del-r", name = "del-r.jpg", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val backup = f.uploadConfirmed(local, bytes)
        val enqueued = f.coordinator.queueDeleteRemote(
            remoteBackupId = backup.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as DeleteRemoteEnqueueResult.Enqueued

        val failingGateway = HookedTelegramGateway(f.gateway)
        failingGateway.deleteRemoteAction = {
            GatewayResult.Failure(
                GatewayError(ErrorCategory.TRANSIENT_SERVICE, safeDetail = "simulated delete outage"),
            )
        }
        BackupOrchestrator(f.db, failingGateway, f.content, f.conditions, f.clock, f.queueRepo).pump()
        val failed = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(failed.state).isEqualTo(WorkState.RETRY_WAIT)
        assertThat(failed.lastErrorCategory).isEqualTo(ErrorCategory.TRANSIENT_SERVICE)
        assertThat(failed.completedAtMillis).isNull()
        assertThat(failed.leaseOwner).isNull()
        assertThat(f.gateway.storedItemCount()).isEqualTo(1)
        assertThat(f.remoteRepo.getById(backup.id)!!.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(f.localRepo.getById(local.id)).isNotNull()

        assertThat(f.queueRepo.retry(enqueued.work.id, f.clock.now))
            .isInstanceOf(WorkControlResult.Updated::class.java)

        // Simulate process death after the gateway delete succeeded but before the DB transaction.
        val leaseLosingGateway = HookedTelegramGateway(f.gateway)
        leaseLosingGateway.afterDeleteRemote = {
            val dao = f.db.workDao()
            val current = dao.getById(enqueued.work.id.value)!!
            dao.update(current.copy(leaseOwner = "foreign-worker"))
        }
        BackupOrchestrator(f.db, leaseLosingGateway, f.content, f.conditions, f.clock, f.queueRepo).pump()
        val afterLeaseLoss = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(afterLeaseLoss.state).isEqualTo(WorkState.VERIFYING)
        assertThat(afterLeaseLoss.leaseOwner).isEqualTo("foreign-worker")
        assertThat(afterLeaseLoss.completedAtMillis).isNull()
        assertThat(f.gateway.storedItemCount()).isEqualTo(0)
        assertThat(f.remoteRepo.getById(backup.id)!!.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(f.localRepo.getById(local.id)).isNotNull()

        f.clock.now += 11 * 60 * 1000L
        assertThat(f.queueRepo.recoverExpiredLeases(f.clock.now)).isEqualTo(1)
        assertThat(f.queueRepo.getById(enqueued.work.id)!!.state).isEqualTo(WorkState.QUEUED)
        f.orchestrator.pump()
        val recovered = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(recovered.state).isEqualTo(WorkState.COMPLETED)
        assertThat(recovered.completedAtMillis).isNotNull()
        assertThat(recovered.leaseOwner).isNull()
        assertThat(f.remoteRepo.getById(backup.id)!!.status).isEqualTo(RemoteBackupStatus.DELETED_REMOTE)
        assertThat(f.localRepo.getById(local.id)).isNotNull()
        assertThat(f.content.files[local.id.value]!!.bytes.toList()).isEqualTo(bytes.toList())
    }

    @Test
    fun reconcileQueueOperationUpdatesAvailabilityWithoutDeletingLocalMedia() = runTest {
        val f = Fixture()
        val bytesA = "reconcile queue missing bytes".toByteArray()
        val bytesB = "reconcile queue restored bytes".toByteArray()
        val localA = testLocalItem(id = "local-rec-a", name = "ra.jpg", size = bytesA.size.toLong(), now = f.clock.now)
        val localB = testLocalItem(id = "local-rec-b", name = "rb.jpg", size = bytesB.size.toLong(), now = f.clock.now)
        f.seedLocal(localA to bytesA, localB to bytesB)
        f.setupDestination()
        val backupA = f.uploadConfirmed(localA, bytesA)
        val backupB = f.uploadConfirmed(localB, bytesB)
        assertThat(f.gateway.deleteRemote(backupA.remoteReference)).isInstanceOf(GatewayResult.Success::class.java)
        f.remoteRepo.markRemoteUnavailable(backupB.id, f.clock.now - 1_000)
        val localBefore = f.localRepo.getAll().associateBy { it.id }

        val enqueued = f.coordinator.queueReconcile(
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as ReconcileEnqueueResult.Enqueued
        assertThat(enqueued.created).isTrue()
        assertThat(enqueued.work.operation).isEqualTo(WorkOperation.RECONCILE)
        assertThat(enqueued.work.destinationId).isEqualTo(f.destination.id)
        val duplicate = f.coordinator.queueReconcile(
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as ReconcileEnqueueResult.Enqueued
        assertThat(duplicate.created).isFalse()
        assertThat(duplicate.work.id).isEqualTo(enqueued.work.id)

        f.orchestrator.pump()
        val finished = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(finished.state).isEqualTo(WorkState.COMPLETED)
        assertThat(finished.completedAtMillis).isNotNull()
        assertThat(finished.leaseOwner).isNull()
        assertThat(f.remoteRepo.getById(backupA.id)!!.status)
            .isEqualTo(RemoteBackupStatus.REMOTE_UNAVAILABLE)
        assertThat(f.remoteRepo.getById(backupB.id)!!.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(f.localRepo.getAll().associateBy { it.id }).isEqualTo(localBefore)
        assertThat(f.content.files[localA.id.value]!!.bytes.toList()).isEqualTo(bytesA.toList())
        assertThat(f.content.files[localB.id.value]!!.bytes.toList()).isEqualTo(bytesB.toList())

        val freshPass = f.coordinator.queueReconcile(
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
            requestNonce = "refresh-later",
        ) as ReconcileEnqueueResult.Enqueued
        assertThat(freshPass.created).isTrue()
        assertThat(freshPass.work.id).isNotEqualTo(enqueued.work.id)
        f.orchestrator.pump()
        assertThat(f.queueRepo.getById(freshPass.work.id)!!.state).isEqualTo(WorkState.COMPLETED)
        assertThat(f.localRepo.getAll().associateBy { it.id }).isEqualTo(localBefore)
    }

    @Test
    fun reconcileFailureAndLeaseLossApplyNoPartialRemoteMutations() = runTest {
        val f = Fixture()
        val bytesA = "reconcile atomic missing".toByteArray()
        val bytesB = "reconcile atomic available".toByteArray()
        val localA = testLocalItem(id = "local-rec-f1", name = "rf1.jpg", size = bytesA.size.toLong(), now = f.clock.now)
        val localB = testLocalItem(id = "local-rec-f2", name = "rf2.jpg", size = bytesB.size.toLong(), now = f.clock.now)
        f.seedLocal(localA to bytesA, localB to bytesB)
        f.setupDestination()
        val backupA = f.uploadConfirmed(localA, bytesA)
        val backupB = f.uploadConfirmed(localB, bytesB)
        assertThat(f.gateway.deleteRemote(backupA.remoteReference)).isInstanceOf(GatewayResult.Success::class.java)
        val enqueued = f.coordinator.queueReconcile(
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as ReconcileEnqueueResult.Enqueued

        val failingGateway = HookedTelegramGateway(f.gateway)
        var checks = 0
        failingGateway.checkAvailabilityAction = { reference ->
            checks++
            if (checks == 2) {
                GatewayResult.Failure(
                    GatewayError(ErrorCategory.TRANSIENT_SERVICE, safeDetail = "simulated reconcile outage"),
                )
            } else {
                f.gateway.checkRemoteAvailability(reference)
            }
        }
        BackupOrchestrator(f.db, failingGateway, f.content, f.conditions, f.clock, f.queueRepo).pump()
        val failed = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(failed.state).isEqualTo(WorkState.RETRY_WAIT)
        assertThat(failed.lastErrorCategory).isEqualTo(ErrorCategory.TRANSIENT_SERVICE)
        assertThat(failed.completedAtMillis).isNull()
        assertThat(failed.leaseOwner).isNull()
        assertThat(f.remoteRepo.getAll().map { it.status })
            .containsExactly(RemoteBackupStatus.CONFIRMED, RemoteBackupStatus.CONFIRMED)
        assertThat(f.localRepo.getAll()).hasSize(2)

        assertThat(f.queueRepo.retry(enqueued.work.id, f.clock.now))
            .isInstanceOf(WorkControlResult.Updated::class.java)
        val leaseLosingGateway = HookedTelegramGateway(f.gateway)
        var mutatedLease = false
        leaseLosingGateway.checkAvailabilityAction = { reference ->
            if (!mutatedLease) {
                mutatedLease = true
                val dao = f.db.workDao()
                val current = dao.getById(enqueued.work.id.value)!!
                dao.update(current.copy(leaseOwner = "foreign-worker"))
            }
            f.gateway.checkRemoteAvailability(reference)
        }
        BackupOrchestrator(f.db, leaseLosingGateway, f.content, f.conditions, f.clock, f.queueRepo).pump()
        val stored = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(stored.state).isEqualTo(WorkState.VERIFYING)
        assertThat(stored.leaseOwner).isEqualTo("foreign-worker")
        assertThat(stored.completedAtMillis).isNull()
        assertThat(f.remoteRepo.getById(backupA.id)!!.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(f.remoteRepo.getById(backupB.id)!!.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(f.localRepo.getAll()).hasSize(2)
    }

    @Test
    fun remoteQueueEnqueueValidatesRecordsDestinationAndCapabilities() = runTest {
        val f = Fixture()
        val bytes = "remote enqueue validation bytes".toByteArray()
        val local = testLocalItem(id = "local-enq-val", name = "enq.jpg", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val backup = f.uploadConfirmed(local, bytes)

        val unknownBackup = RemoteBackupId("missing-backup")
        val missingBackupVerify = f.coordinator.queueVerifyRemote(
            remoteBackupId = unknownBackup,
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        )
        assertThat((missingBackupVerify as VerifyRemoteEnqueueResult.Rejected).category)
            .isEqualTo(ErrorCategory.REMOTE_UNAVAILABLE)

        val wrongDestinationVerify = f.coordinator.queueVerifyRemote(
            remoteBackupId = backup.id,
            destinationId = DestinationId("dst_other"),
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        )
        assertThat((wrongDestinationVerify as VerifyRemoteEnqueueResult.Rejected).category)
            .isEqualTo(ErrorCategory.DESTINATION_UNAVAILABLE)

        val missingDestinationReconcile = f.coordinator.queueReconcile(
            destinationId = DestinationId("dst_missing"),
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        )
        assertThat((missingDestinationReconcile as ReconcileEnqueueResult.Rejected).category)
            .isEqualTo(ErrorCategory.DESTINATION_UNAVAILABLE)

        val noDelete = f.destination.copy(
            capabilities = f.destination.capabilities.copy(canDelete = false),
        )
        f.db.destinationDao().upsert(noDelete.toEntity())
        val workCountBefore = f.queueRepo.getAll().size
        val noDeleteResult = f.coordinator.queueDeleteRemote(
            remoteBackupId = backup.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        )
        assertThat((noDeleteResult as DeleteRemoteEnqueueResult.Rejected).category)
            .isEqualTo(ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE)
        assertThat(f.queueRepo.getAll()).hasSize(workCountBefore)

        val deleted = f.remoteRepo.markDeletedRemote(backup.id, f.clock.now)!!
        assertThat(deleted.status).isEqualTo(RemoteBackupStatus.DELETED_REMOTE)
        val verifyDeleted = f.coordinator.queueVerifyRemote(
            remoteBackupId = backup.id,
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        )
        assertThat((verifyDeleted as VerifyRemoteEnqueueResult.Rejected).category)
            .isEqualTo(ErrorCategory.REMOTE_UNAVAILABLE)
        val deleteDeleted = f.coordinator.queueDeleteRemote(
            remoteBackupId = backup.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        )
        assertThat((deleteDeleted as DeleteRemoteEnqueueResult.Rejected).category)
            .isEqualTo(ErrorCategory.REMOTE_UNAVAILABLE)
        val missingDelete = f.coordinator.queueDeleteRemote(
            remoteBackupId = unknownBackup,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        )
        assertThat((missingDelete as DeleteRemoteEnqueueResult.Rejected).category)
            .isEqualTo(ErrorCategory.REMOTE_UNAVAILABLE)
    }

    @Test
    fun restoreRetryAdoptsPublishedFileWithoutDuplicateOrByteChange() = runTest {
        val f = Fixture()
        val bytes = "restore crash gap bytes".toByteArray()
        val local = testLocalItem(id = "local-crash-r", name = "crash.jpg", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val backup = f.uploadConfirmed(local, bytes)
        f.localRepo.removeLocalCatalogueEntry(local.id)
        val target = "mediastore:images:Download/FCG"

        val priorPublish = f.content.writeRestoredFile(
            RestoreWriteRequest(
                remoteBackupId = backup.id,
                targetLocationRef = target,
                originalDisplayName = backup.originalDisplayName,
                mimeType = backup.originalMimeType,
                expectedSizeBytes = backup.originalSizeBytes,
                expectedSha256 = backup.originalSha256 ?: sha256(bytes),
                explicitDuplicateRequested = false,
                nowMillis = f.clock.now - 5_000,
                content = ByteArrayInputStream(bytes),
            ),
        ) as RestoreWriteResult.Written
        assertThat(f.content.restoredFiles).hasSize(1)
        assertThat(f.content.publishedRestores).hasSize(1)
        assertThat(f.localRepo.getAll()).isEmpty()
        assertThat(f.restoreHistory.hasCompletedRestore(backup.id, target)).isFalse()

        val enqueued = f.coordinator.queueRestore(
            remoteBackupId = backup.id,
            targetLocationRef = target,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as RestoreEnqueueResult.Enqueued
        f.orchestrator.pump()

        val completed = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(completed.state).isEqualTo(WorkState.COMPLETED)
        assertThat(completed.completedAtMillis).isNotNull()
        assertThat(f.restoreHistory.hasCompletedRestore(backup.id, target)).isTrue()
        assertThat(f.content.restoredFiles).hasSize(1)
        assertThat(f.content.publishedRestores).hasSize(1)
        assertThat(f.content.files[priorPublish.localItem.id.value]!!.bytes.toList())
            .isEqualTo(bytes.toList())
        assertThat(f.localRepo.getAll()).hasSize(1)
        val restoredRecord = f.remoteRepo.getById(backup.id)!!
        assertThat(restoredRecord.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(restoredRecord.localMediaId).isEqualTo(priorPublish.localItem.id)
        val restoredLocal = f.localRepo.getById(priorPublish.localItem.id)!!
        assertThat(restoredLocal.displayName).isEqualTo("crash.jpg")
        assertThat(restoredLocal.sha256).isEqualTo(sha256(bytes))
        assertThat(restoredLocal.sizeBytes).isEqualTo(bytes.size.toLong())
        assertThat(f.content.stagingCreated).isEqualTo(1)
        assertThat(f.content.stagingDeleted).isEqualTo(1)
    }

    @Test
    fun restoreRetryDoesNotAdoptDifferentPublishedBytes() = runTest {
        val f = Fixture()
        val bytes = "restore expected bytes".toByteArray()
        val otherBytes = "different existing user bytes".toByteArray()
        val local = testLocalItem(id = "local-conflict-r", name = "conflict.jpg", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val backup = f.uploadConfirmed(local, bytes)
        f.localRepo.removeLocalCatalogueEntry(local.id)
        val target = "mediastore:images:Download/FCG"

        val existing = f.content.writeRestoredFile(
            RestoreWriteRequest(
                remoteBackupId = RemoteBackupId("other-rb"),
                targetLocationRef = target,
                originalDisplayName = backup.originalDisplayName,
                mimeType = backup.originalMimeType,
                expectedSizeBytes = otherBytes.size.toLong(),
                expectedSha256 = sha256(otherBytes),
                explicitDuplicateRequested = false,
                nowMillis = f.clock.now - 5_000,
                content = ByteArrayInputStream(otherBytes),
            ),
        ) as RestoreWriteResult.Written

        val enqueued = f.coordinator.queueRestore(
            remoteBackupId = backup.id,
            targetLocationRef = target,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as RestoreEnqueueResult.Enqueued
        f.orchestrator.pump()

        val failed = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(failed.state).isEqualTo(WorkState.FAILED)
        assertThat(failed.lastErrorCategory).isEqualTo(ErrorCategory.LOCAL_DESTINATION_CONFLICT)
        assertThat(failed.completedAtMillis).isNull()
        assertThat(f.restoreHistory.hasCompletedRestore(backup.id, target)).isFalse()
        assertThat(f.remoteRepo.getById(backup.id)!!.localMediaId).isNull()
        assertThat(f.localRepo.getAll()).isEmpty()
        assertThat(f.content.restoredFiles).hasSize(1)
        assertThat(f.content.files[existing.localItem.id.value]!!.bytes.toList())
            .isEqualTo(otherBytes.toList())
    }

    @Test
    fun expiredLeaseCannotRecordFailureOrOverwriteForeignOwner() = runTest {
        val f = Fixture()
        val bytes = "lease failure guard".toByteArray()
        val local = testLocalItem(id = "local-lease-fail", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val enqueued = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued

        val hooked = HookedTelegramGateway(f.gateway)
        hooked.beforeFindByClientToken = {
            val dao = f.db.workDao()
            val current = dao.getById(enqueued.work.id.value)!!
            dao.update(current.copy(leaseExpiresAtMillis = f.clock.now))
        }
        f.gateway.failNextUpload(GatewayError(ErrorCategory.TRANSIENT_SERVICE, safeDetail = "simulated outage"))
        val orchestrator = BackupOrchestrator(f.db, hooked, f.content, f.conditions, f.clock, f.queueRepo)
        orchestrator.pump()

        val stored = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(stored.state).isEqualTo(WorkState.UPLOADING)
        assertThat(stored.lastErrorCategory).isNull()
        assertThat(stored.leaseOwner).isNotNull()
        assertThat(stored.leaseExpiresAtMillis).isEqualTo(f.clock.now)
        assertThat(f.remoteRepo.getAll()).isEmpty()

        assertThat(f.queueRepo.recoverExpiredLeases(f.clock.now)).isEqualTo(1)
        assertThat(f.queueRepo.getById(enqueued.work.id)!!.state).isEqualTo(WorkState.QUEUED)
    }

    @Test
    fun foreignLeaseCannotAdvanceUploadToVerifyingOrConfirmation() = runTest {
        val f = Fixture()
        val bytes = "foreign lease guard".toByteArray()
        val local = testLocalItem(id = "local-lease-foreign", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val enqueued = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued

        val hooked = HookedTelegramGateway(f.gateway)
        hooked.beforeFindByClientToken = {
            val dao = f.db.workDao()
            val current = dao.getById(enqueued.work.id.value)!!
            dao.update(current.copy(leaseOwner = "foreign-worker"))
        }
        val orchestrator = BackupOrchestrator(f.db, hooked, f.content, f.conditions, f.clock, f.queueRepo)
        orchestrator.pump()

        val stored = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(stored.state).isEqualTo(WorkState.UPLOADING)
        assertThat(stored.leaseOwner).isEqualTo("foreign-worker")
        assertThat(f.remoteRepo.getAll()).isEmpty()
        assertThat(f.gateway.storedUploadCount).isEqualTo(1)
    }

    @Test
    fun expiredLeaseAtUploadConfirmationPreventsRemoteReferencePersistence() = runTest {
        val f = Fixture()
        val bytes = "confirmation lease guard".toByteArray()
        val local = testLocalItem(id = "local-lease-confirm", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val enqueued = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued

        // pump(1), now(2), claimNow(3), PREPARING(4), UPLOADING(5), VERIFYING(6),
        // integrity timestamp(7), confirmation timestamp(8). Lease duration is 10 minutes.
        val expiringClock = object : TimeProvider {
            private var calls = 0
            override fun nowMillis(): Long {
                calls++
                return if (calls >= 8) f.clock.now + 20 * 60 * 1000L else f.clock.now
            }
        }
        val orchestrator = BackupOrchestrator(f.db, f.gateway, f.content, f.conditions, expiringClock, f.queueRepo)
        orchestrator.pump()

        val stored = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(stored.state).isEqualTo(WorkState.VERIFYING)
        assertThat(f.remoteRepo.getAll()).isEmpty()
        assertThat(f.gateway.storedUploadCount).isEqualTo(1)
    }

    @Test
    fun foreignLeaseDuringRestorePreventsVerificationAndPublish() = runTest {
        val f = Fixture()
        val bytes = "restore lease guard".toByteArray()
        val local = testLocalItem(id = "local-restore-lease", name = "lease.jpg", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val backup = f.uploadConfirmed(local, bytes)
        f.localRepo.removeLocalCatalogueEntry(local.id)
        val enqueued = f.coordinator.queueRestore(
            remoteBackupId = backup.id,
            targetLocationRef = "mediastore:images:Download/FCG",
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as RestoreEnqueueResult.Enqueued

        val hooked = HookedTelegramGateway(f.gateway)
        hooked.afterDownloadOriginal = {
            val dao = f.db.workDao()
            val current = dao.getById(enqueued.work.id.value)!!
            dao.update(current.copy(leaseOwner = "foreign-worker"))
        }
        val orchestrator = BackupOrchestrator(f.db, hooked, f.content, f.conditions, f.clock, f.queueRepo)
        orchestrator.pump()

        val stored = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(stored.state).isEqualTo(WorkState.DOWNLOADING)
        assertThat(stored.leaseOwner).isEqualTo("foreign-worker")
        assertThat(f.content.restoredFiles).isEmpty()
        assertThat(f.restoreHistory.hasCompletedRestore(backup.id, "mediastore:images:Download/FCG")).isFalse()
        assertThat(f.content.stagingCreated).isEqualTo(1)
        assertThat(f.content.stagingDeleted).isEqualTo(1)
        assertThat(f.remoteRepo.getById(backup.id)!!.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
    }

    @Test
    fun expiredLeaseAtRestoreCompletionPreventsCompletedState() = runTest {
        val f = Fixture()
        val bytes = "restore completion lease guard".toByteArray()
        val local = testLocalItem(id = "local-restore-complete", name = "complete.jpg", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val backup = f.uploadConfirmed(local, bytes)
        f.localRepo.removeLocalCatalogueEntry(local.id)
        val enqueued = f.coordinator.queueRestore(
            remoteBackupId = backup.id,
            targetLocationRef = "mediastore:images:Download/FCG",
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as RestoreEnqueueResult.Enqueued

        // pump(1), now(2), claimNow(3), PREPARING(4), DOWNLOADING(5), VERIFYING(6),
        // writeNow(7), completeNow(8). Lease duration is 10 minutes.
        val expiringClock = object : TimeProvider {
            private var calls = 0
            override fun nowMillis(): Long {
                calls++
                return if (calls >= 8) f.clock.now + 20 * 60 * 1000L else f.clock.now
            }
        }
        val orchestrator = BackupOrchestrator(f.db, f.gateway, f.content, f.conditions, expiringClock, f.queueRepo)
        orchestrator.pump()

        val stored = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(stored.state).isEqualTo(WorkState.VERIFYING)
        assertThat(f.restoreHistory.hasCompletedRestore(backup.id, "mediastore:images:Download/FCG")).isFalse()
        assertThat(f.remoteRepo.getById(backup.id)!!.localMediaId).isNull()
        assertThat(f.content.stagingCreated).isEqualTo(1)
        assertThat(f.content.stagingDeleted).isEqualTo(1)
    }

    @Test
    fun archiveScanReconstructsOnlyAvailableItemsWithFetchableReferences() = runTest {
        val f = Fixture()
        val dest = f.setupDestination()
        val markers = listOf("rb_unavailable", "rb_valid").associateWith { id ->
            ArchiveMarkerCodec.encode(
                ArchiveMarker(
                    backupId = RemoteBackupId(id),
                    originalDisplayName = "$id.jpg",
                    originalSizeBytes = 5,
                    originalSha256 = "a".repeat(64),
                    originalMimeType = "image/jpeg",
                ),
            )
        }
        val unavailable = ArchiveRemoteItem(
            reference = RemoteReference(
                destinationId = dest.id,
                remotePeerId = dest.remotePeerId,
                remoteMessageId = "770",
                remoteFileReference = null,
                remoteFileSizeBytes = 5,
            ),
            marker = markers.getValue("rb_unavailable"),
            originalDisplayName = "unavailable.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 5,
            remoteAvailable = false,
        )
        val valid = ArchiveRemoteItem(
            reference = RemoteReference(
                destinationId = dest.id,
                remotePeerId = dest.remotePeerId,
                remoteMessageId = "771",
                remoteFileReference = "file-771",
                remoteFileSizeBytes = 5,
            ),
            marker = markers.getValue("rb_valid"),
            originalDisplayName = "valid.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 5,
            remoteAvailable = true,
        )
        val hooked = HookedTelegramGateway(f.gateway)
        hooked.enumerateAction = { _, pageToken ->
            if (pageToken == null) {
                GatewayResult.Success(ArchivePage(items = listOf(unavailable, valid), nextPageToken = null))
            } else {
                null
            }
        }
        val service = ArchiveReconstructionService(f.db, hooked, f.clock)
        val outcome = service.scanDestination(dest.id)

        assertThat(outcome.error).isNull()
        assertThat(outcome.scan.itemsSeen).isEqualTo(2)
        assertThat(outcome.scan.itemsReconstructed).isEqualTo(1)
        val confirmed = f.remoteRepo.getConfirmed().single()
        assertThat(confirmed.id).isEqualTo(RemoteBackupId("rb_valid"))
        assertThat(confirmed.remoteReference.remoteFileReference).isEqualTo("file-771")
    }

    @Test
    fun archiveScanPersistsFailureOnRepeatedPageToken() = runTest {
        val f = Fixture()
        f.setupDestination()
        val hooked = HookedTelegramGateway(f.gateway)
        var enumerateCalls = 0
        hooked.enumerateAction = { _, pageToken ->
            enumerateCalls++
            when (pageToken) {
                null -> GatewayResult.Success(ArchivePage(items = emptyList(), nextPageToken = "loop-token"))
                "loop-token" -> GatewayResult.Success(ArchivePage(items = emptyList(), nextPageToken = "loop-token"))
                else -> error("Unexpected page token: $pageToken")
            }
        }
        val service = ArchiveReconstructionService(f.db, hooked, f.clock)
        val outcome = service.scanDestination(f.destination.id)

        assertThat(outcome.error?.category).isEqualTo(ErrorCategory.UNKNOWN_REDACTED)
        assertThat(outcome.error?.safeDetail).contains("repeated page token")
        assertThat(outcome.scan.state).isEqualTo(ArchiveScanState.FAILED)
        assertThat(outcome.scan.nextPageToken).isEqualTo("loop-token")
        assertThat(outcome.scan.pagesScanned).isEqualTo(2)
        assertThat(enumerateCalls).isEqualTo(2)
        val persisted = f.archiveRepo.getById(outcome.scan.id)!!
        assertThat(persisted.state).isEqualTo(ArchiveScanState.FAILED)
        assertThat(persisted.lastErrorCategory).isEqualTo(ErrorCategory.UNKNOWN_REDACTED)
        assertThat(persisted.redactedDetail).contains("repeated page token")
    }

    @Test
    fun reconciliationReportsActuallyCheckedCountWhenGatewayFailsMidway() = runTest {
        val f = Fixture()
        val entries = (1..2).map { index ->
            val bytes = "reconcile partial $index".toByteArray()
            testLocalItem(id = "local-rec-$index", name = "rec-$index.jpg", size = bytes.size.toLong(), now = f.clock.now) to bytes
        }
        f.seedLocal(*entries.toTypedArray())
        f.setupDestination()
        entries.forEach { (item, bytes) -> f.uploadConfirmed(item, bytes) }
        assertThat(f.remoteRepo.getConfirmed()).hasSize(2)

        val hooked = HookedTelegramGateway(f.gateway)
        var checks = 0
        hooked.checkAvailabilityAction = { reference ->
            checks++
            if (checks == 2) {
                GatewayResult.Failure(GatewayError(ErrorCategory.NETWORK_UNAVAILABLE, safeDetail = "simulated failure"))
            } else {
                f.gateway.checkRemoteAvailability(reference)
            }
        }
        val service = ArchiveReconstructionService(f.db, hooked, f.clock)
        val outcome = service.reconcileRemoteAvailability(f.destination.id)

        assertThat(outcome.checked).isEqualTo(1)
        assertThat(outcome.markedUnavailable).isEqualTo(0)
        assertThat(outcome.markedAvailableAgain).isEqualTo(0)
        assertThat(outcome.error?.category).isEqualTo(ErrorCategory.NETWORK_UNAVAILABLE)
        assertThat(f.remoteRepo.getAll().map { it.status })
            .containsExactly(RemoteBackupStatus.CONFIRMED, RemoteBackupStatus.CONFIRMED)
    }

    @Test
    fun explicitRemoteDeleteHonoursDestinationCapability() = runTest {
        val f = Fixture()
        val bytes = "no delete capability".toByteArray()
        val local = testLocalItem(id = "local-no-delete", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val backup = f.uploadConfirmed(local, bytes)

        val noDelete = f.destination.copy(
            capabilities = f.destination.capabilities.copy(canDelete = false),
        )
        f.db.destinationDao().upsert(noDelete.toEntity())

        val result = f.remoteDeleteService.deleteRemoteExplicitly(backup.id)
        assertThat(result).isInstanceOf(RemoteDeleteService.DeleteResult.Failed::class.java)
        assertThat((result as RemoteDeleteService.DeleteResult.Failed).category)
            .isEqualTo(ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE)
        assertThat(f.gateway.deleteCallCount).isEqualTo(0)
        assertThat(f.remoteRepo.getById(backup.id)!!.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(f.localRepo.getById(local.id)).isNotNull()
        assertThat(f.content.files[local.id.value]!!.present).isTrue()
    }

    @Test
    fun concurrentRemoteDeleteRereadsStatusInsideTransaction() = runTest {
        val f = Fixture()
        val bytes = "concurrent delete".toByteArray()
        val local = testLocalItem(id = "local-delete-race", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val backup = f.uploadConfirmed(local, bytes)

        val hooked = HookedTelegramGateway(f.gateway)
        hooked.beforeDeleteRemote = {
            f.db.remoteBackupDao().setStatus(
                backup.id.value,
                RemoteBackupStatus.DELETED_REMOTE,
                f.clock.now,
            )
        }
        val service = RemoteDeleteService(f.db, hooked, f.clock)
        val result = service.deleteRemoteExplicitly(backup.id)

        assertThat(result).isInstanceOf(RemoteDeleteService.DeleteResult.AlreadyDeleted::class.java)
        assertThat((result as RemoteDeleteService.DeleteResult.AlreadyDeleted).record.status)
            .isEqualTo(RemoteBackupStatus.DELETED_REMOTE)
        assertThat(f.gateway.deleteCallCount).isEqualTo(1)
        assertThat(f.remoteRepo.getById(backup.id)!!.status).isEqualTo(RemoteBackupStatus.DELETED_REMOTE)
        assertThat(f.localRepo.getById(local.id)).isNotNull()
    }

    @Test
    fun restoreCompletesWithZeroLengthGatewayRead() = runTest {
        val f = Fixture()
        val bytes = "zero read restore payload".toByteArray()
        val local = testLocalItem(id = "local-zero-read", name = "zero.jpg", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val backup = f.uploadConfirmed(local, bytes)
        f.localRepo.removeLocalCatalogueEntry(local.id)
        f.gateway.injectZeroLengthReadOnNextDownload = true
        val enqueued = f.coordinator.queueRestore(
            remoteBackupId = backup.id,
            targetLocationRef = "mediastore:images:Download/FCG",
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as RestoreEnqueueResult.Enqueued

        f.orchestrator.pump()

        assertThat(f.queueRepo.getById(enqueued.work.id)!!.state).isEqualTo(WorkState.COMPLETED)
        assertThat(f.content.restoredFiles.values.single()).isEqualTo(bytes)
        assertThat(f.content.stagingDeleted).isEqualTo(1)
        assertThat(f.restoreHistory.hasCompletedRestore(backup.id, "mediastore:images:Download/FCG")).isTrue()
    }

    @Test
    fun restoreSucceedsOnDownloadOnlyDestinationWithoutUploadCapability() = runTest {
        val f = Fixture()
        val bytes = "download only restore payload".toByteArray()
        val local = testLocalItem(id = "local-download-only", name = "download-only.jpg", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val backup = f.uploadConfirmed(local, bytes)
        f.localRepo.removeLocalCatalogueEntry(local.id)

        val downloadOnly = f.destination.copy(
            canPost = false,
            capabilities = f.destination.capabilities.copy(
                canUploadOriginal = false,
                canDownloadOriginal = true,
            ),
        )
        f.gateway.registerDestination(downloadOnly)
        assertThat(f.destinationRepo.refreshFromGateway()).isInstanceOf(GatewayResult.Success::class.java)
        val refreshed = f.destinationRepo.getById(f.destination.id)!!
        assertThat(refreshed.canPost).isFalse()
        assertThat(refreshed.capabilities.canUploadOriginal).isFalse()
        assertThat(refreshed.capabilities.canDownloadOriginal).isTrue()
        assertThat(refreshed.canAcceptNewWork).isFalse()

        val enqueued = f.coordinator.queueRestore(
            remoteBackupId = backup.id,
            targetLocationRef = "mediastore:images:Download/FCG",
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as RestoreEnqueueResult.Enqueued
        f.orchestrator.pump()

        assertThat(f.queueRepo.getById(enqueued.work.id)!!.state).isEqualTo(WorkState.COMPLETED)
        assertThat(f.content.restoredFiles.values.single()).isEqualTo(bytes)
        assertThat(f.remoteRepo.getById(backup.id)!!.localMediaId).isNotNull()
    }

    @Test
    fun orchestratorsUseUniqueLeaseOwnerIds() {
        val f = Fixture(registerDestination = false)
        val first = BackupOrchestrator(f.db, f.gateway, f.content, f.conditions, f.clock, f.queueRepo)
        val second = BackupOrchestrator(f.db, f.gateway, f.content, f.conditions, f.clock, f.queueRepo)
        assertThat(first.workerId).startsWith("fcg-worker-")
        assertThat(second.workerId).startsWith("fcg-worker-")
        assertThat(first.workerId).isNotEqualTo(second.workerId)
    }

    @Test
    fun expiredLeaseCannotReleaseWaitingConstraintsOrMutateErrorState() = runTest {
        val f = Fixture()
        val bytes = "waiting lease guard".toByteArray()
        val local = testLocalItem(id = "local-lease-wait", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        f.conditions.networkState = NetworkState.METERED
        val enqueued = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued

        f.orchestrator.pump()
        val waiting = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(waiting.state).isEqualTo(WorkState.WAITING_CONSTRAINTS)
        assertThat(waiting.lastErrorCategory).isEqualTo(ErrorCategory.NETWORK_POLICY_BLOCKED)
        assertThat(waiting.leaseOwner).isNull()

        // pump(1), now(2), claimNow(3), releaseWaitingOwned(4). Lease duration is 10 minutes.
        val expiringClock = object : TimeProvider {
            private var calls = 0
            override fun nowMillis(): Long {
                calls++
                return if (calls >= 4) f.clock.now + 20 * 60 * 1000L else f.clock.now
            }
        }
        val orchestrator = BackupOrchestrator(f.db, f.gateway, f.content, f.conditions, expiringClock, f.queueRepo)
        orchestrator.pump()

        val stored = f.queueRepo.getById(enqueued.work.id)!!
        assertThat(stored.state).isEqualTo(WorkState.WAITING_CONSTRAINTS)
        assertThat(stored.lastErrorCategory).isEqualTo(ErrorCategory.NETWORK_POLICY_BLOCKED)
        assertThat(stored.leaseOwner).isNotNull()
        assertThat(stored.leaseExpiresAtMillis).isEqualTo(f.clock.now + 10 * 60 * 1000L)
    }

    @Test
    fun deletedOrUnavailableBackupsDoNotSuppressNewUploads() = runTest {
        val f = Fixture()
        val bytesA = "unavailable backup payload".toByteArray()
        val bytesB = "deleted backup payload".toByteArray()
        val localA = testLocalItem(id = "local-re-a", size = bytesA.size.toLong(), now = f.clock.now)
        val localB = testLocalItem(id = "local-re-b", size = bytesB.size.toLong(), now = f.clock.now)
        f.seedLocal(localA to bytesA, localB to bytesB)
        f.setupDestination()
        val backupA = f.uploadConfirmed(localA, bytesA)
        val backupB = f.uploadConfirmed(localB, bytesB)

        f.remoteRepo.markRemoteUnavailable(backupA.id, f.clock.now + 1)
        val deletedB = f.remoteDeleteService.deleteRemoteExplicitly(backupB.id)
        assertThat(deletedB).isInstanceOf(RemoteDeleteService.DeleteResult.Deleted::class.java)

        val reuploadA = f.coordinator.queueManualUpload(
            localMediaId = localA.id,
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        )
        assertThat(reuploadA).isInstanceOf(UploadEnqueueResult.Enqueued::class.java)
        val reuploadAEnqueued = reuploadA as UploadEnqueueResult.Enqueued
        val workA = reuploadAEnqueued.work
        assertThat(reuploadAEnqueued.created).isTrue()
        assertThat(workA.newRemoteBackupId).isNotEqualTo(backupA.id)

        val reuploadB = f.coordinator.queueManualUpload(
            localMediaId = localB.id,
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued
        assertThat(reuploadB.created).isTrue()
        assertThat(reuploadB.work.newRemoteBackupId).isNotEqualTo(backupB.id)

        f.orchestrator.pump()
        assertThat(f.queueRepo.getById(workA.id)!!.state).isEqualTo(WorkState.CONFIRMED)
        assertThat(f.queueRepo.getById(reuploadB.work.id)!!.state).isEqualTo(WorkState.CONFIRMED)
        val confirmed = f.remoteRepo.getConfirmed()
        assertThat(confirmed.map { it.id }).containsExactly(workA.newRemoteBackupId, reuploadB.work.newRemoteBackupId)
        assertThat(f.remoteRepo.getById(backupA.id)!!.status).isEqualTo(RemoteBackupStatus.REMOTE_UNAVAILABLE)
        assertThat(f.remoteRepo.getById(backupB.id)!!.status).isEqualTo(RemoteBackupStatus.DELETED_REMOTE)
    }

    @Test
    fun cancelledUploadIsReissuedAsNewWorkWithoutDuplicatingConfirmedBackup() = runTest {
        val f = Fixture()
        val bytes = "cancelled upload payload".toByteArray()
        val local = testLocalItem(id = "local-cancel-up", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val first = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued
        assertThat(f.queueRepo.cancel(first.work.id, f.clock.now))
            .isInstanceOf(WorkControlResult.Updated::class.java)

        val second = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued
        assertThat(second.created).isTrue()
        assertThat(second.work.id).isNotEqualTo(first.work.id)
        assertThat(second.work.state).isEqualTo(WorkState.QUEUED)
        assertThat(second.work.idempotencyKey).isNotEqualTo(first.work.idempotencyKey)
        assertThat(f.queueRepo.getById(first.work.id)!!.state).isEqualTo(WorkState.CANCELLED)

        f.orchestrator.pump()
        assertThat(f.queueRepo.getById(second.work.id)!!.state).isEqualTo(WorkState.CONFIRMED)
        assertThat(f.remoteRepo.getConfirmed()).hasSize(1)
        val duplicate = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        )
        assertThat(duplicate).isInstanceOf(UploadEnqueueResult.AlreadyBackedUp::class.java)
    }

    @Test
    fun failedUploadReenqueueRevivesSameRequestAndReconcilesRemoteCopy() = runTest {
        val f = Fixture()
        val bytes = "failed upload revive payload".toByteArray()
        val local = testLocalItem(id = "local-revive-up", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val first = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued
        f.gateway.tamperNextUploadReceiptSha = true
        f.orchestrator.pump()
        assertThat(f.queueRepo.getById(first.work.id)!!.state).isEqualTo(WorkState.FAILED)
        assertThat(f.remoteRepo.getAll()).isEmpty()
        assertThat(f.gateway.storedUploadCount).isEqualTo(1)

        val requeued = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued
        assertThat(requeued.created).isFalse()
        assertThat(requeued.work.id).isEqualTo(first.work.id)
        assertThat(requeued.work.clientToken).isEqualTo(first.work.clientToken)
        assertThat(requeued.work.state).isEqualTo(WorkState.QUEUED)
        assertThat(requeued.work.attemptCount).isEqualTo(0)

        f.orchestrator.pump()
        assertThat(f.queueRepo.getById(first.work.id)!!.state).isEqualTo(WorkState.CONFIRMED)
        assertThat(f.gateway.storedUploadCount).isEqualTo(1)
        assertThat(f.remoteRepo.getConfirmed()).hasSize(1)
    }

    @Test
    fun cancelledRestoreAndDeleteAreReissuedWhileLocalAndRemoteCopiesStayIndependent() = runTest {
        val f = Fixture()
        val bytesA = "restore cancel payload".toByteArray()
        val bytesB = "delete cancel payload".toByteArray()
        val localA = testLocalItem(id = "local-cancel-res", name = "res.jpg", size = bytesA.size.toLong(), now = f.clock.now)
        val localB = testLocalItem(id = "local-cancel-del", name = "del.jpg", size = bytesB.size.toLong(), now = f.clock.now)
        f.seedLocal(localA to bytesA, localB to bytesB)
        f.setupDestination()
        val backupA = f.uploadConfirmed(localA, bytesA)
        val backupB = f.uploadConfirmed(localB, bytesB)
        f.localRepo.removeLocalCatalogueEntry(localA.id)
        val target = "mediastore:images:Download/FCG"

        val restoreFirst = f.coordinator.queueRestore(
            remoteBackupId = backupA.id,
            targetLocationRef = target,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as RestoreEnqueueResult.Enqueued
        assertThat(f.queueRepo.cancel(restoreFirst.work.id, f.clock.now))
            .isInstanceOf(WorkControlResult.Updated::class.java)
        val restoreSecond = f.coordinator.queueRestore(
            remoteBackupId = backupA.id,
            targetLocationRef = target,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as RestoreEnqueueResult.Enqueued
        assertThat(restoreSecond.created).isTrue()
        assertThat(restoreSecond.work.id).isNotEqualTo(restoreFirst.work.id)
        f.orchestrator.pump()
        assertThat(f.queueRepo.getById(restoreSecond.work.id)!!.state).isEqualTo(WorkState.COMPLETED)
        assertThat(f.queueRepo.getById(restoreFirst.work.id)!!.state).isEqualTo(WorkState.CANCELLED)
        assertThat(f.content.restoredFiles).hasSize(1)

        val deleteFirst = f.coordinator.queueDeleteRemote(
            remoteBackupId = backupB.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as DeleteRemoteEnqueueResult.Enqueued
        assertThat(f.queueRepo.cancel(deleteFirst.work.id, f.clock.now))
            .isInstanceOf(WorkControlResult.Updated::class.java)
        val deleteSecond = f.coordinator.queueDeleteRemote(
            remoteBackupId = backupB.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as DeleteRemoteEnqueueResult.Enqueued
        assertThat(deleteSecond.created).isTrue()
        assertThat(deleteSecond.work.id).isNotEqualTo(deleteFirst.work.id)
        f.orchestrator.pump()
        assertThat(f.queueRepo.getById(deleteSecond.work.id)!!.state).isEqualTo(WorkState.COMPLETED)
        assertThat(f.remoteRepo.getById(backupB.id)!!.status).isEqualTo(RemoteBackupStatus.DELETED_REMOTE)
        assertThat(f.localRepo.getById(localB.id)).isNotNull()
        assertThat(f.content.files[localB.id.value]!!.present).isTrue()
    }

    @Test
    fun uploadEnqueueRejectsStaleInactiveUnknownAndMismatchedDestinations() = runTest {
        val f = Fixture()
        val bytes = "stale destination payload".toByteArray()
        val local = testLocalItem(id = "local-stale-dst", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        val active = f.setupDestination()
        val fingerprint = SourceFingerprint(local.sourceIdentity, sha256(bytes), bytes.size.toLong())

        f.db.destinationDao().upsert(active.copy(activeForNewWork = false).toEntity())
        val staleActive = active.copy(activeForNewWork = true)
        val inactiveRejected = f.queueRepo.enqueueManualUpload(
            item = local,
            destination = staleActive,
            fingerprint = fingerprint,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        )
        assertThat((inactiveRejected as UploadEnqueueResult.Rejected).category)
            .isEqualTo(ErrorCategory.DESTINATION_UNAVAILABLE)
        assertThat(f.queueRepo.getAll()).isEmpty()

        val unknownDestination = staleActive.copy(id = DestinationId("dst_unknown"), remotePeerId = "peer-unknown")
        val unknownRejected = f.queueRepo.enqueueManualUpload(
            item = local,
            destination = unknownDestination,
            fingerprint = fingerprint,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        )
        val unknownResult = unknownRejected as UploadEnqueueResult.Rejected
        assertThat(unknownResult.category).isEqualTo(ErrorCategory.DESTINATION_UNAVAILABLE)
        assertThat(f.queueRepo.getAll()).isEmpty()

        f.db.destinationDao().upsert(active.toEntity())
        val mismatchedPeer = active.copy(remotePeerId = "forged-peer")
        val mismatchRejected = f.queueRepo.enqueueManualUpload(
            item = local,
            destination = mismatchedPeer,
            fingerprint = fingerprint,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        )
        val mismatchResult = mismatchRejected as UploadEnqueueResult.Rejected
        assertThat(mismatchResult.category).isEqualTo(ErrorCategory.DESTINATION_UNAVAILABLE)
        assertThat(mismatchResult.detail).contains("changed")
        assertThat(f.queueRepo.getAll()).isEmpty()
    }

    @Test
    fun destinationSelectionRejectsMismatchedVerifiedIdentity() = runTest {
        val f = Fixture()
        val hooked = HookedTelegramGateway(f.gateway)
        hooked.verifyDestinationAction = {
            GatewayResult.Success(f.destination.copy(id = DestinationId("dst_other_identity")))
        }
        val repository = DestinationRepository(f.db, hooked, f.clock)
        val validation = repository.selectActiveDestination(f.destination.id)
        assertThat(validation.selectable).isFalse()
        assertThat(validation.reason).contains("different destination identity")
        assertThat(repository.getAll()).isEmpty()
        assertThat(repository.getActive()).isNull()
    }

    @Test
    fun archiveScanAndReconcileRejectMissingDestinationWithoutGatewayCall() = runTest {
        val f = Fixture(registerDestination = false)
        val hooked = HookedTelegramGateway(f.gateway)
        var enumerateCalls = 0
        hooked.enumerateAction = { _, _ ->
            enumerateCalls++
            GatewayResult.Success(ArchivePage(items = emptyList(), nextPageToken = null))
        }
        val service = ArchiveReconstructionService(f.db, hooked, f.clock)
        val missing = DestinationId("dst_missing_scan")

        val outcome = service.scanDestination(missing)
        assertThat(outcome.error?.category).isEqualTo(ErrorCategory.DESTINATION_UNAVAILABLE)
        assertThat(outcome.scan.state).isEqualTo(ArchiveScanState.FAILED)
        assertThat(outcome.scan.lastErrorCategory).isEqualTo(ErrorCategory.DESTINATION_UNAVAILABLE)
        assertThat(outcome.scan.pagesScanned).isEqualTo(0)
        assertThat(enumerateCalls).isEqualTo(0)

        val resumed = service.resumeScan(outcome.scan.id)!!
        assertThat(resumed.error?.category).isEqualTo(ErrorCategory.DESTINATION_UNAVAILABLE)
        assertThat(resumed.scan.state).isEqualTo(ArchiveScanState.FAILED)
        assertThat(enumerateCalls).isEqualTo(0)

        val reconciliation = service.reconcileRemoteAvailability(missing)
        assertThat(reconciliation.error?.category).isEqualTo(ErrorCategory.DESTINATION_UNAVAILABLE)
        assertThat(reconciliation.checked).isEqualTo(0)
        assertThat(reconciliation.markedUnavailable).isEqualTo(0)
        assertThat(reconciliation.markedAvailableAgain).isEqualTo(0)
    }

    @Test
    fun remoteStatusRepositoryNeverRevivesDeletedRemoteRecord() = runTest {
        val f = Fixture()
        val bytes = "deleted terminal payload".toByteArray()
        val local = testLocalItem(id = "local-term", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val backup = f.uploadConfirmed(local, bytes)
        val deleted = f.remoteRepo.markDeletedRemote(backup.id, f.clock.now + 1)!!
        assertThat(deleted.status).isEqualTo(RemoteBackupStatus.DELETED_REMOTE)
        assertThat(deleted.lastVerifiedAtMillis).isEqualTo(f.clock.now + 1)

        val afterVerify = f.remoteRepo.markRemoteVerified(backup.id, f.clock.now + 2)!!
        assertThat(afterVerify.status).isEqualTo(RemoteBackupStatus.DELETED_REMOTE)
        assertThat(afterVerify.lastVerifiedAtMillis).isEqualTo(f.clock.now + 1)
        val afterUnavailable = f.remoteRepo.markRemoteUnavailable(backup.id, f.clock.now + 3)!!
        assertThat(afterUnavailable.status).isEqualTo(RemoteBackupStatus.DELETED_REMOTE)
        assertThat(afterUnavailable.lastVerifiedAtMillis).isEqualTo(f.clock.now + 1)
        val afterDeleteAgain = f.remoteRepo.markDeletedRemote(backup.id, f.clock.now + 4)!!
        assertThat(afterDeleteAgain).isEqualTo(deleted)
        assertThat(f.remoteRepo.getConfirmed()).isEmpty()
        assertThat(f.localRepo.getById(local.id)).isNotNull()
    }

    @Test
    fun restoreAdoptionPreservesExistingHiddenCatalogueState() = runTest {
        val f = Fixture()
        val bytes = "hidden restore adoption bytes".toByteArray()
        val local = testLocalItem(id = "local-hidden-adopt", name = "hidden.jpg", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val backup = f.uploadConfirmed(local, bytes)
        f.localRepo.removeLocalCatalogueEntry(local.id)
        val target = "mediastore:images:Download/FCG"

        val priorPublish = f.content.writeRestoredFile(
            RestoreWriteRequest(
                remoteBackupId = backup.id,
                targetLocationRef = target,
                originalDisplayName = backup.originalDisplayName,
                mimeType = backup.originalMimeType,
                expectedSizeBytes = backup.originalSizeBytes,
                expectedSha256 = backup.originalSha256 ?: sha256(bytes),
                explicitDuplicateRequested = false,
                nowMillis = f.clock.now - 5_000,
                content = ByteArrayInputStream(bytes),
            ),
        ) as RestoreWriteResult.Written
        f.seedLocal(priorPublish.localItem.copy(hidden = true) to bytes)
        assertThat(f.localRepo.getById(priorPublish.localItem.id)!!.hidden).isTrue()

        val enqueued = f.coordinator.queueRestore(
            remoteBackupId = backup.id,
            targetLocationRef = target,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as RestoreEnqueueResult.Enqueued
        f.orchestrator.pump()

        assertThat(f.queueRepo.getById(enqueued.work.id)!!.state).isEqualTo(WorkState.COMPLETED)
        val adopted = f.localRepo.getById(priorPublish.localItem.id)!!
        assertThat(adopted.hidden).isTrue()
        assertThat(adopted.sha256).isEqualTo(sha256(bytes))
        assertThat(f.remoteRepo.getById(backup.id)!!.localMediaId).isEqualTo(priorPublish.localItem.id)
        assertThat(f.content.restoredFiles).hasSize(1)
    }

    @Test
    fun restoreCompletionToleratesPreExistingDeterministicRestoreRecord() = runTest {
        val f = Fixture()
        val bytes = "restore record collision bytes".toByteArray()
        val local = testLocalItem(id = "local-rec-dup", name = "dup.jpg", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val backup = f.uploadConfirmed(local, bytes)
        f.localRepo.removeLocalCatalogueEntry(local.id)
        val target = "mediastore:images:Download/FCG"
        val enqueued = f.coordinator.queueRestore(
            remoteBackupId = backup.id,
            targetLocationRef = target,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
            explicitDuplicateRequested = true,
            explicitDuplicateNonce = "retry-after-crash-record",
        ) as RestoreEnqueueResult.Enqueued
        f.db.restoreRecordDao().insert(
            RestoreRecordEntity(
                id = "rr_${enqueued.work.id.value}",
                workItemId = enqueued.work.id.value,
                remoteBackupId = backup.id.value,
                destinationId = backup.destinationId.value,
                targetLocationRef = target,
                localMediaId = "pre-existing-local",
                targetIdentity = "pre-existing-target",
                restoredAtMillis = f.clock.now - 1_000,
            ),
        )

        f.orchestrator.pump()

        assertThat(f.queueRepo.getById(enqueued.work.id)!!.state).isEqualTo(WorkState.COMPLETED)
        val records = f.restoreHistory.getByWorkItem(enqueued.work.id)
        assertThat(records).hasSize(1)
        assertThat(records.single().id).isEqualTo("rr_${enqueued.work.id.value}")
        val linkedLocalId = f.remoteRepo.getById(backup.id)!!.localMediaId
        assertThat(linkedLocalId).isNotNull()
        assertThat(records.single().localMediaId).isEqualTo(linkedLocalId)
    }

    @Test
    fun cancelledVerifyAndReconcileAreReissuedWithoutDuplicateRemoteEffects() = runTest {
        val f = Fixture()
        val bytes = "cancelled remote ops payload".toByteArray()
        val local = testLocalItem(id = "local-cancel-ro", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()
        val backup = f.uploadConfirmed(local, bytes)
        val uploadsBefore = f.gateway.storedUploadCount
        val deletesBefore = f.gateway.deleteCallCount

        val verifyFirst = f.coordinator.queueVerifyRemote(
            remoteBackupId = backup.id,
            destinationId = backup.destinationId,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as VerifyRemoteEnqueueResult.Enqueued
        assertThat(f.queueRepo.cancel(verifyFirst.work.id, f.clock.now))
            .isInstanceOf(WorkControlResult.Updated::class.java)
        val verifySecond = f.coordinator.queueVerifyRemote(
            remoteBackupId = backup.id,
            destinationId = backup.destinationId,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as VerifyRemoteEnqueueResult.Enqueued
        assertThat(verifySecond.created).isTrue()
        assertThat(verifySecond.work.id).isNotEqualTo(verifyFirst.work.id)
        assertThat(verifySecond.work.idempotencyKey).isNotEqualTo(verifyFirst.work.idempotencyKey)

        val reconcileFirst = f.coordinator.queueReconcile(
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as ReconcileEnqueueResult.Enqueued
        assertThat(f.queueRepo.cancel(reconcileFirst.work.id, f.clock.now))
            .isInstanceOf(WorkControlResult.Updated::class.java)
        val reconcileSecond = f.coordinator.queueReconcile(
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as ReconcileEnqueueResult.Enqueued
        assertThat(reconcileSecond.created).isTrue()
        assertThat(reconcileSecond.work.id).isNotEqualTo(reconcileFirst.work.id)

        assertThat(f.queueRepo.getById(verifyFirst.work.id)!!.state).isEqualTo(WorkState.CANCELLED)
        assertThat(f.queueRepo.getById(reconcileFirst.work.id)!!.state).isEqualTo(WorkState.CANCELLED)
        f.orchestrator.pump()
        assertThat(f.queueRepo.getById(verifySecond.work.id)!!.state).isEqualTo(WorkState.COMPLETED)
        assertThat(f.queueRepo.getById(reconcileSecond.work.id)!!.state).isEqualTo(WorkState.COMPLETED)
        assertThat(f.remoteRepo.getById(backup.id)!!.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(f.gateway.storedUploadCount).isEqualTo(uploadsBefore)
        assertThat(f.gateway.deleteCallCount).isEqualTo(deletesBefore)
        assertThat(f.content.files[local.id.value]!!.present).isTrue()
    }

    @Test
    fun cancelledUploadAfterRemoteSuccessReconcilesRemoteCopyWithoutDuplicating() = runTest {
        val f = Fixture()
        val bytes = "cancel during upload bytes".toByteArray()
        val local = testLocalItem(id = "local-cancel-inflight", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        f.setupDestination()

        val first = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued
        val hooked = HookedTelegramGateway(f.gateway)
        var cancelled = false
        hooked.afterUploadOriginal = {
            if (!cancelled) {
                cancelled = true
                f.queueRepo.cancel(first.work.id, f.clock.now)
            }
        }
        BackupOrchestrator(f.db, hooked, f.content, f.conditions, f.clock, f.queueRepo).pump()
        assertThat(f.queueRepo.getById(first.work.id)!!.state).isEqualTo(WorkState.CANCELLED)
        assertThat(f.gateway.storedUploadCount).isEqualTo(1)
        assertThat(f.remoteRepo.getAll()).isEmpty()

        val reissued = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = f.destination.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued
        assertThat(reissued.created).isTrue()
        assertThat(reissued.work.id).isNotEqualTo(first.work.id)
        assertThat(reissued.work.clientToken).isEqualTo(first.work.clientToken)
        f.orchestrator.pump()

        assertThat(f.queueRepo.getById(reissued.work.id)!!.state).isEqualTo(WorkState.CONFIRMED)
        assertThat(f.gateway.storedUploadCount).isEqualTo(1)
        val confirmed = f.remoteRepo.getConfirmed()
        assertThat(confirmed).hasSize(1)
        assertThat(confirmed.single().id).isEqualTo(reissued.work.newRemoteBackupId)
        assertThat(confirmed.single().originalSha256).isEqualTo(sha256(bytes))
        assertThat(f.localRepo.getById(local.id)).isNotNull()
    }

    @Test
    fun uploadSendsBoundedPreviewSeparatelyAndNeverAltersOriginalOrArchiveDiscovery() = runTest {
        val preview = PreviewThumbnail(
            bytes = "small preview jpeg".toByteArray(),
            mimeType = PreviewThumbnail.MIME_JPEG,
            width = 64,
            height = 48,
        )
        var generatorMime: String? = null
        var generatorReadBytes = -1
        val generator = PreviewThumbnailGenerator { mimeType, openOriginal ->
            generatorMime = mimeType
            generatorReadBytes = openOriginal()?.use { it.readBytes() }?.size ?: -1
            preview
        }
        val f = Fixture(previewThumbnailGenerator = generator)
        val bytes = "original full-resolution photo bytes".toByteArray()
        val local = testLocalItem(id = "local-preview", name = "photo.jpg", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        val dest = f.setupDestination()

        val enqueued = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = dest.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued
        f.orchestrator.pump()

        assertThat(f.queueRepo.getById(enqueued.work.id)!!.state).isEqualTo(WorkState.CONFIRMED)
        val backup = f.remoteRepo.getConfirmed().single()
        assertThat(generatorMime).isEqualTo("image/jpeg")
        assertThat(generatorReadBytes).isEqualTo(bytes.size)
        assertThat(f.gateway.storedBytesFor(backup.remoteReference)).isEqualTo(bytes)
        assertThat(f.gateway.storedThumbnailBytesFor(backup.remoteReference)).isEqualTo(preview.bytes)
        assertThat(f.content.files[local.id.value]!!.bytes).isEqualTo(bytes)

        val page = (f.gateway.enumerateDestination(dest.id) as GatewayResult.Success).value
        val item = page.items.single()
        assertThat(item.marker).isNotNull()
        assertThat(item.reference).isEqualTo(backup.remoteReference)
        assertThat(item.thumbnail).isNotNull()
        assertThat(item.thumbnail!!.downloadable).isTrue()
        assertThat(item.thumbnail!!.width).isEqualTo(64)
        assertThat(item.thumbnail!!.height).isEqualTo(48)
        assertThat(item.thumbnail!!.mimeType).isEqualTo(PreviewThumbnail.MIME_JPEG)
        assertThat(item.sizeBytes).isEqualTo(bytes.size.toLong())
    }

    @Test
    fun previewGenerationFailureAndNonImageContentNeverBlockOrAlterOriginalUpload() = runTest {
        var calls = 0
        val failingGenerator = PreviewThumbnailGenerator { _, openOriginal ->
            calls++
            openOriginal()?.use { it.readBytes() }
            throw IllegalStateException("decoder unavailable")
        }
        val f = Fixture(previewThumbnailGenerator = failingGenerator)
        val bytes = "original remains byte-identical".toByteArray()
        val local = testLocalItem(id = "local-no-preview", name = "photo.jpg", size = bytes.size.toLong(), now = f.clock.now)
        f.seedLocal(local to bytes)
        val dest = f.setupDestination()

        val enqueued = f.coordinator.queueManualUpload(
            localMediaId = local.id,
            destinationId = dest.id,
            networkPolicy = NetworkPolicy.WIFI_ONLY,
            chargingOnly = false,
        ) as UploadEnqueueResult.Enqueued
        f.orchestrator.pump()

        assertThat(calls).isEqualTo(1)
        assertThat(f.queueRepo.getById(enqueued.work.id)!!.state).isEqualTo(WorkState.CONFIRMED)
        val backup = f.remoteRepo.getConfirmed().single()
        assertThat(f.gateway.storedBytesFor(backup.remoteReference)).isEqualTo(bytes)
        assertThat(f.gateway.storedThumbnailBytesFor(backup.remoteReference)).isNull()
        assertThat(f.content.files[local.id.value]!!.bytes).isEqualTo(bytes)
        val page = (f.gateway.enumerateDestination(dest.id) as GatewayResult.Success).value
        assertThat(page.items.single().marker).isNotNull()
        assertThat(page.items.single().thumbnail).isNull()
    }
}
