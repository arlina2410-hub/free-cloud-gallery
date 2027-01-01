package com.fcg.app.platform

import android.app.PendingIntent
import android.content.Intent
import android.content.IntentSender
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.fcg.app.TestRepository
import com.fcg.app.testItem
import com.fcg.core.database.RemoteBackupEntity
import com.fcg.core.database.toEntity
import com.fcg.core.media.LocalDeleteService
import com.fcg.core.media.LocalDeleteStep
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.IntegrityLevel
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.RemoteBackupStatus
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalDeleteCoordinatorTest {
    private lateinit var repo: TestRepository
    private lateinit var service: ScriptedDeleteService
    private lateinit var coordinator: LocalDeleteCoordinator
    private lateinit var intentSender: IntentSender

    private class ScriptedDeleteService : LocalDeleteService {
        var onRequest: suspend (List<LocalMediaItem>) -> LocalDeleteStep = { LocalDeleteStep.Done() }
        var onComplete: suspend (
            pending: List<LocalMediaItem>,
            confirmed: Boolean,
            deletedSoFar: Set<LocalMediaId>,
            failedSoFar: Map<LocalMediaId, ErrorCategory>,
        ) -> LocalDeleteStep = { _, _, _, _ -> LocalDeleteStep.Done() }
        var requestCalls = 0
        var completeCalls = 0

        override suspend fun requestDelete(items: List<LocalMediaItem>): LocalDeleteStep {
            requestCalls++
            return onRequest(items)
        }

        override suspend fun completeAfterConfirmation(
            pending: List<LocalMediaItem>,
            confirmed: Boolean,
            deletedSoFar: Set<LocalMediaId>,
            failedSoFar: Map<LocalMediaId, ErrorCategory>,
        ): LocalDeleteStep {
            completeCalls++
            return onComplete(pending, confirmed, deletedSoFar, failedSoFar)
        }
    }

    @Before
    fun setUp() = runBlocking {
        repo = TestRepository()
        service = ScriptedDeleteService()
        coordinator = LocalDeleteCoordinator(repo.repository, service)
        intentSender = PendingIntent.getActivity(
            ApplicationProvider.getApplicationContext(),
            0,
            Intent("com.fcg.app.TEST_DELETE"),
            PendingIntent.FLAG_IMMUTABLE,
        ).intentSender
    }

    @After
    fun tearDown() = runBlocking {
        repo.database.close()
    }

    private suspend fun seed(item: LocalMediaItem) {
        repo.database.localMediaDao().insert(item.toEntity())
    }

    private suspend fun seedBackup(backupId: String, item: LocalMediaItem) {
        repo.database.remoteBackupDao().insert(
            RemoteBackupEntity(
                id = backupId,
                localMediaId = item.id.value,
                destinationId = "dst_test",
                remotePeerId = "peer-1",
                remoteMessageId = "msg-$backupId",
                remoteFileReference = null,
                remoteFileSizeBytes = null,
                sourceIdentity = item.sourceIdentity,
                originalDisplayName = item.displayName,
                originalMimeType = item.mimeType,
                originalSizeBytes = item.sizeBytes ?: 0L,
                originalCaptureDateMillis = item.captureDateMillis,
                uploadedAtMillis = 1_700_000_000_000L,
                originalSha256 = null,
                integrityLevel = IntegrityLevel.REMOTE_ACCEPTED,
                integrityDetail = null,
                integrityVerifiedAtMillis = 1_700_000_000_000L,
                status = RemoteBackupStatus.CONFIRMED,
                confirmedAtMillis = 1_700_000_000_000L,
                lastVerifiedAtMillis = null,
                sourceSizeBytes = item.sizeBytes,
                sourceDateModifiedMillis = item.dateModifiedMillis,
                versionGroupId = null,
                previousVersionId = null,
            ),
        )
    }

    @Test
    fun removedCatalogueEntriesDetachButNeverDeleteRemoteBackupRows() = runBlocking {
        val a = testItem("lm_a", "a.jpg")
        val b = testItem("lm_b", "b.jpg")
        seed(a)
        seed(b)
        seedBackup("rb_a", a)

        service.onRequest = {
            LocalDeleteStep.Done(deleted = setOf(a.id))
        }
        val outcome = coordinator.delete(listOf(a, b)) as LocalDeleteCoordinator.Outcome.Finished
        assertThat(outcome.deleted).containsExactly(a.id)
        assertThat(repo.repository.getById(a.id)).isNull()
        assertThat(repo.repository.getById(b.id)).isNotNull()

        val backups = repo.database.remoteBackupDao().getAll()
        assertThat(backups).hasSize(1)
        assertThat(backups.single().localMediaId).isNull()
        assertThat(backups.single().status).isEqualTo(RemoteBackupStatus.CONFIRMED)
    }

    @Test
    fun confirmationFlowRemovesAlreadyDeletedItemsImmediatelyAndPendingItemsOnlyAfterApproval() = runBlocking {
        val a = testItem("lm_a", "a.jpg")
        val b = testItem("lm_b", "b.jpg")
        seed(a)
        seed(b)
        seedBackup("rb_a", a)
        seedBackup("rb_b", b)

        service.onRequest = {
            LocalDeleteStep.NeedsConfirmation(
                intentSender = intentSender,
                pending = listOf(b),
                deletedSoFar = setOf(a.id),
                failedSoFar = emptyMap(),
            )
        }
        val first = coordinator.delete(listOf(a, b)) as LocalDeleteCoordinator.Outcome.ConfirmationRequired
        assertThat(first.pendingCount).isEqualTo(1)
        assertThat(first.deletedSoFar).isEqualTo(1)
        assertThat(repo.repository.getById(a.id)).isNull()
        assertThat(repo.repository.getById(b.id)).isNotNull()
        assertThat(repo.database.remoteBackupDao().getByLocalMediaId(a.id.value)).isEmpty()
        assertThat(repo.database.remoteBackupDao().getAll().first { it.id == "rb_a" }.localMediaId).isNull()

        // Wrong operation ID must not complete anything.
        assertThat(coordinator.completeConfirmation("other", true))
            .isEqualTo(LocalDeleteCoordinator.Outcome.NoPendingOperation)
        assertThat(service.completeCalls).isEqualTo(0)
        assertThat(repo.repository.getById(b.id)).isNotNull()

        service.onComplete = { pending, confirmed, deletedSoFar, failedSoFar ->
            assertThat(confirmed).isTrue()
            assertThat(pending.map { it.id }).containsExactly(b.id)
            assertThat(deletedSoFar).containsExactly(a.id)
            assertThat(failedSoFar).isEmpty()
            LocalDeleteStep.Done(deleted = setOf(b.id))
        }
        val second = coordinator.completeConfirmation(first.operationId, true)
        assertThat(second).isInstanceOf(LocalDeleteCoordinator.Outcome.Finished::class.java)
        second as LocalDeleteCoordinator.Outcome.Finished
        assertThat(second.deleted).containsExactly(b.id)
        assertThat(repo.repository.getById(b.id)).isNull()
        assertThat(repo.database.remoteBackupDao().getAll()).hasSize(2)
        assertThat(repo.database.remoteBackupDao().getByLocalMediaId(b.id.value)).isEmpty()
    }

    @Test
    fun cancellingOsConfirmationKeepsPendingItemInCatalogueAndLeavesCatalogueUntouched() = runBlocking {
        val a = testItem("lm_a", "a.jpg")
        val b = testItem("lm_b", "b.jpg")
        seed(a)
        seed(b)
        service.onRequest = {
            LocalDeleteStep.NeedsConfirmation(intentSender = intentSender, pending = listOf(a, b))
        }
        val pending = coordinator.delete(listOf(a, b)) as LocalDeleteCoordinator.Outcome.ConfirmationRequired
        assertThat(repo.repository.getById(a.id)).isNotNull()
        assertThat(repo.repository.getById(b.id)).isNotNull()

        val cancelled = coordinator.completeConfirmation(pending.operationId, false)
        assertThat(cancelled).isInstanceOf(LocalDeleteCoordinator.Outcome.Finished::class.java)
        cancelled as LocalDeleteCoordinator.Outcome.Finished
        assertThat(cancelled.cancelled).containsExactly(a.id, b.id)
        assertThat(cancelled.deleted).isEmpty()
        assertThat(service.completeCalls).isEqualTo(0)
        assertThat(repo.repository.getById(a.id)).isNotNull()
        assertThat(repo.repository.getById(b.id)).isNotNull()
        assertThat(coordinator.hasPendingOperation()).isFalse()
    }

    @Test
    fun failedItemsAreNeverRemovedFromTheCatalogue() = runBlocking {
        val a = testItem("lm_a", "a.jpg")
        seed(a)
        service.onRequest = {
            LocalDeleteStep.Done(failed = mapOf(a.id to ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE))
        }
        val outcome = coordinator.delete(listOf(a)) as LocalDeleteCoordinator.Outcome.Finished
        assertThat(outcome.failed.keys).containsExactly(a.id)
        assertThat(outcome.deleted).isEmpty()
        assertThat(repo.repository.getById(a.id)).isNotNull()
    }
}
