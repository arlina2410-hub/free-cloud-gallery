package com.fcg.core.data

import com.fcg.core.database.FcgDatabase
import com.fcg.core.database.toEntity
import com.fcg.core.model.BackupRule
import com.fcg.core.model.BackupRuleId
import com.fcg.core.model.DestinationId
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.IntegrityEvidence
import com.fcg.core.model.IntegrityLevel
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.LocalSourceKind
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.RemoteBackupRecord
import com.fcg.core.model.RemoteBackupStatus
import com.fcg.core.model.WorkOperation
import com.fcg.core.model.WorkProvenance
import com.fcg.core.telegramapi.ContentStreamProvider
import com.fcg.core.telegramapi.GatewayResult
import com.fcg.core.telegramapi.InMemoryTelegramGateway
import com.fcg.core.telegramapi.RemoteUploadRequest
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AutoBackupIngestionServiceTest {
    private val databases = mutableListOf<FcgDatabase>()

    @After
    fun tearDown() {
        databases.forEach { it.close() }
        databases.clear()
    }

    private inner class Fixture {
        val clock = MutableClock()
        val content = FakeLocalContentAccess()
        val destination = testDestination(active = false)
        val gateway = InMemoryTelegramGateway(
            destinations = listOf(destination),
            timeProvider = clock,
            initiallyConnected = true,
        )
        val db = openDatabase().also { databases += it }
        val localRepo = LocalMediaRepository(db, clock)
        val destinationRepo = DestinationRepository(db, gateway, clock)
        val ruleRepo = BackupRuleRepository(db, clock)
        val remoteRepo = RemoteBackupRepository(db, clock)
        val queueRepo = BackupQueueRepository(db, clock)
        val coordinator = BackupCoordinator(content, queueRepo, localRepo, destinationRepo, ruleRepo, clock)
        val ingestion = AutoBackupIngestionService(localRepo, ruleRepo, destinationRepo, coordinator, clock)

        suspend fun activateDestination(): com.fcg.core.model.BackupDestination {
            assertThat(destinationRepo.refreshFromGateway()).isInstanceOf(GatewayResult.Success::class.java)
            val validation = destinationRepo.selectActiveDestination(destination.id)
            assertThat(validation.selectable).isTrue()
            return destinationRepo.getById(destination.id)!!
        }

        suspend fun seed(entries: List<Pair<LocalMediaItem, ByteArray>>) {
            localRepo.applyDiscovery(
                sourceKind = LocalSourceKind.MEDIASTORE,
                result = discoveryOf(entries.map { it.first }),
                fullScan = true,
                nowMillis = clock.now,
            )
            entries.forEach { (item, bytes) -> content.add(item, bytes) }
        }

        suspend fun saveRule(
            id: String = "rule-1",
            enabled: Boolean = true,
            userConfirmed: Boolean = enabled,
            categories: Set<MediaCategory> = setOf(MediaCategory.PHOTO),
            folderIds: Set<String> = emptySet(),
            excludedFolderIds: Set<String> = emptySet(),
            includeExistingMedia: Boolean = false,
            includeHidden: Boolean = false,
        ): BackupRule {
            val input = BackupRule(
                id = BackupRuleId(id),
                name = "Test rule $id",
                folderIds = folderIds,
                categories = categories,
                excludedFolderIds = excludedFolderIds,
                includeExistingMedia = includeExistingMedia,
                includeHidden = includeHidden,
                enabled = enabled,
                confirmedAtMillis = if (enabled) clock.now else null,
                createdAtMillis = clock.now,
            )
            return ruleRepo.saveRule(input, userConfirmedEnable = userConfirmed)
        }

        fun item(
            id: String,
            name: String = "$id.jpg",
            mime: String = "image/jpeg",
            bytes: ByteArray,
            folderId: String? = "folder-camera",
            hidden: Boolean = false,
        ): LocalMediaItem = testLocalItem(
            id = id,
            name = name,
            mime = mime,
            size = bytes.size.toLong(),
            now = clock.now,
            folderId = folderId,
        ).copy(hidden = hidden)
    }

    @Test
    fun disabledOrUnconfirmedRulesNeverTriggerEvaluation() = runTest {
        val f = Fixture()
        val bytes = "photo".toByteArray()
        val photo = f.item("existing", bytes = bytes)
        f.seed(listOf(photo to bytes))
        f.activateDestination()
        f.saveRule(enabled = false, userConfirmed = false)

        val outcome = f.ingestion.ingestScan(previousSourceIdentities = emptySet(), hadPriorDiscovery = true)
        assertThat(outcome.evaluationRun).isFalse()
        assertThat(outcome.enabledRuleCount).isEqualTo(0)
        assertThat(outcome.enqueued).isEqualTo(0)
        assertThat(f.queueRepo.getAll()).isEmpty()

        val saved = f.saveRule()
        assertThat(saved.enabled).isTrue()
        assertThat(saved.confirmedAtMillis).isNotNull()
        assertThat(runCatching { f.saveRule(id = "unconfirmed", userConfirmed = false) }.isFailure).isTrue()
    }

    @Test
    fun requiresAnActiveUsableDestinationAndDoesNothingWhenMissing() = runTest {
        val f = Fixture()
        val bytes = "new photo".toByteArray()
        val photo = f.item("new", bytes = bytes)
        f.seed(listOf(photo to bytes))
        f.saveRule()

        // Destination is not yet refreshed or selected locally.
        val missing = f.ingestion.ingestScan(emptySet(), hadPriorDiscovery = true)
        assertThat(missing.evaluationRun).isFalse()
        assertThat(missing.enabledRuleCount).isEqualTo(1)
        assertThat(f.queueRepo.getAll()).isEmpty()

        // Refreshed but not selected/verified for new work still cannot be used.
        assertThat(f.destinationRepo.refreshFromGateway()).isInstanceOf(GatewayResult.Success::class.java)
        assertThat(f.destinationRepo.getActive()).isNull()
        val inactive = f.ingestion.ingestScan(emptySet(), hadPriorDiscovery = true)
        assertThat(inactive.evaluationRun).isFalse()
        assertThat(f.queueRepo.getAll()).isEmpty()

        f.activateDestination()
        val active = f.ingestion.ingestScan(emptySet(), hadPriorDiscovery = true)
        assertThat(active.evaluationRun).isTrue()
        assertThat(active.enqueued).isEqualTo(1)
        assertThat(f.queueRepo.getAll()).hasSize(1)
    }

    @Test
    fun newItemEnqueuesOnceAndExistingItemNeedsOptIn() = runTest {
        val f = Fixture()
        val existingBytes = "existing photo".toByteArray()
        val newBytes = "new photo".toByteArray()
        val existing = f.item("existing", bytes = existingBytes)
        val new = f.item("new", bytes = newBytes)
        f.seed(listOf(existing to existingBytes, new to newBytes))
        f.activateDestination()
        f.saveRule()

        val outcome = f.ingestion.ingestScan(
            previousSourceIdentities = setOf(existing.sourceIdentity),
            hadPriorDiscovery = true,
        )
        assertThat(outcome.evaluationRun).isTrue()
        assertThat(outcome.enqueued).isEqualTo(1)
        assertThat(outcome.skipped).isEqualTo(1)
        assertThat(outcome.alreadyQueued).isEqualTo(0)
        val work = f.queueRepo.getAll().single()
        assertThat(work.operation).isEqualTo(WorkOperation.UPLOAD)
        assertThat(work.provenance).isEqualTo(WorkProvenance.AUTOMATIC_RULE)
        assertThat(work.localMediaId).isEqualTo(new.id)
        assertThat(work.networkPolicy).isEqualTo(com.fcg.core.model.NetworkPolicy.WIFI_ONLY)
        assertThat(outcome.enqueuedWorkItemIds).containsExactly(work.id.value)

        // Re-running must not create a second work item or claim new work was queued.
        val duplicate = f.ingestion.ingestScan(
            previousSourceIdentities = setOf(existing.sourceIdentity),
            hadPriorDiscovery = true,
        )
        assertThat(duplicate.enqueued).isEqualTo(0)
        assertThat(duplicate.alreadyQueued).isEqualTo(1)
        assertThat(duplicate.skipped).isEqualTo(1)
        assertThat(duplicate.enqueuedWorkItemIds).isEmpty()
        assertThat(f.queueRepo.getAll()).hasSize(1)
    }

    @Test
    fun firstDiscoveryTreatsLibraryAsExistingUntilRuleOptsIn() = runTest {
        val f = Fixture()
        val bytesA = "photo a".toByteArray()
        val bytesB = "photo b".toByteArray()
        val a = f.item("a", bytes = bytesA)
        val b = f.item("b", bytes = bytesB)
        f.seed(listOf(a to bytesA, b to bytesB))
        f.activateDestination()
        f.saveRule(includeExistingMedia = false)

        val initial = f.ingestion.ingestScan(previousSourceIdentities = emptySet(), hadPriorDiscovery = false)
        assertThat(initial.evaluationRun).isTrue()
        assertThat(initial.enqueued).isEqualTo(0)
        assertThat(initial.skipped).isEqualTo(2)
        assertThat(f.queueRepo.getAll()).isEmpty()

        f.saveRule(includeExistingMedia = true)
        val optIn = f.ingestion.ingestExistingOptIn()
        assertThat(optIn.evaluationRun).isTrue()
        assertThat(optIn.enqueued).isEqualTo(2)
        assertThat(f.queueRepo.getAll()).hasSize(2)
    }

    @Test
    fun existingOptInOnlyProcessesRulesThatExplicitlyOptIn() = runTest {
        val f = Fixture()
        val photoBytes = "photo".toByteArray()
        val videoBytes = "video".toByteArray()
        val photo = f.item("photo", bytes = photoBytes)
        val video = f.item("video", name = "video.mp4", mime = "video/mp4", bytes = videoBytes)
        f.seed(listOf(photo to photoBytes, video to videoBytes))
        f.activateDestination()
        f.saveRule(
            id = "videos-only",
            categories = setOf(MediaCategory.VIDEO),
            includeExistingMedia = true,
        )

        val outcome = f.ingestion.ingestExistingOptIn()
        assertThat(outcome.enqueued).isEqualTo(1)
        assertThat(outcome.skipped).isEqualTo(1)
        val work = f.queueRepo.getAll().single()
        assertThat(work.localMediaId).isEqualTo(video.id)
    }

    @Test
    fun skipsHiddenAndExcludedFoldersAndCountsCategorizedRejectionsAsFailures() = runTest {
        val f = Fixture()
        val goodBytes = "good photo".toByteArray()
        val hiddenBytes = "hidden photo".toByteArray()
        val excludedBytes = "excluded photo".toByteArray()
        val missingBytes = "missing file photo".toByteArray()
        val videoBytes = "video".toByteArray()
        val good = f.item("good", bytes = goodBytes)
        val hidden = f.item("hidden", bytes = hiddenBytes, hidden = true)
        val excluded = f.item("excluded", bytes = excludedBytes, folderId = "folder-excluded")
        val missing = f.item("missing", bytes = missingBytes)
        val video = f.item("video", name = "video.mp4", mime = "video/mp4", bytes = videoBytes)
        f.seed(
            listOf(
                good to goodBytes,
                hidden to hiddenBytes,
                excluded to excludedBytes,
                missing to missingBytes,
                video to videoBytes,
            ),
        )
        f.content.markMissing(missing.id.value)
        f.activateDestination()
        f.saveRule(excludedFolderIds = setOf("folder-excluded"))
        val previous = setOf(hidden.sourceIdentity, excluded.sourceIdentity, video.sourceIdentity)

        val outcome = f.ingestion.ingestScan(previous, hadPriorDiscovery = true)
        assertThat(outcome.evaluationRun).isTrue()
        assertThat(outcome.enqueued).isEqualTo(1)
        assertThat(outcome.failed).isEqualTo(1)
        // hidden, excluded folder and video category are policy skips; the missing file is a failure.
        assertThat(outcome.skipped).isEqualTo(3)
        val work = f.queueRepo.getAll().single()
        assertThat(work.localMediaId).isEqualTo(good.id)
    }

    @Test
    fun alreadyConfirmedOriginalIsReportedAsBackedUpNotRequeued() = runTest {
        val f = Fixture()
        val bytes = "already uploaded photo".toByteArray()
        val photo = f.item("already", bytes = bytes)
        f.seed(listOf(photo to bytes))
        val active = f.activateDestination()
        f.saveRule()
        val sha = sha256(bytes)

        val upload = f.gateway.uploadOriginal(
            RemoteUploadRequest(
                destinationId = active.id,
                destinationPeerId = active.remotePeerId,
                clientToken = "seed-confirmed",
                marker = "marker-seed",
                originalDisplayName = photo.displayName,
                mimeType = photo.mimeType,
                sizeBytes = bytes.size.toLong(),
                sha256 = sha,
                content = ContentStreamProvider { ByteArrayInputStream(bytes) },
            ),
        )
        val reference = (upload as GatewayResult.Success).value.reference
        val record = RemoteBackupRecord(
            id = RemoteBackupId("rb-existing"),
            localMediaId = photo.id,
            destinationId = active.id,
            remoteReference = reference,
            sourceIdentity = photo.sourceIdentity,
            originalDisplayName = photo.displayName,
            originalMimeType = photo.mimeType,
            originalSizeBytes = bytes.size.toLong(),
            uploadedAtMillis = f.clock.now,
            originalSha256 = sha,
            integrity = IntegrityEvidence(IntegrityLevel.SHA256_VERIFIED, null, f.clock.now),
            status = RemoteBackupStatus.CONFIRMED,
            confirmedAtMillis = f.clock.now,
        )
        f.db.remoteBackupDao().insert(record.toEntity())

        val outcome = f.ingestion.ingestScan(previousSourceIdentities = emptySet(), hadPriorDiscovery = true)
        assertThat(outcome.evaluationRun).isTrue()
        assertThat(outcome.enqueued).isEqualTo(0)
        assertThat(outcome.alreadyBackedUp).isEqualTo(1)
        assertThat(f.queueRepo.getAll()).isEmpty()
    }

    @Test
    fun overlappingRulesStillEnqueueOneWorkItemPerOriginal() = runTest {
        val f = Fixture()
        val bytes = "photo".toByteArray()
        val photo = f.item("p", bytes = bytes)
        f.seed(listOf(photo to bytes))
        f.activateDestination()
        f.saveRule(id = "rule-a", categories = setOf(MediaCategory.PHOTO))
        f.saveRule(id = "rule-b", categories = setOf(MediaCategory.PHOTO, MediaCategory.VIDEO))

        val outcome = f.ingestion.ingestScan(emptySet(), hadPriorDiscovery = true)
        assertThat(outcome.evaluationRun).isTrue()
        assertThat(outcome.enabledRuleCount).isEqualTo(2)
        assertThat(outcome.enqueued).isEqualTo(1)
        assertThat(outcome.enqueuedWorkItemIds).hasSize(1)
        assertThat(f.queueRepo.getAll()).hasSize(1)
    }
}
