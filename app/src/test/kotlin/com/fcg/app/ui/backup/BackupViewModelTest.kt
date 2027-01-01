package com.fcg.app.ui.backup

import com.fcg.core.data.CacheEntryState
import com.fcg.core.database.ArchiveScanRecord
import com.fcg.core.database.ArchiveScanState
import com.fcg.core.database.RestoreRecordEntity
import com.fcg.core.database.toEntity
import com.fcg.core.model.ArchiveScanId
import com.fcg.core.model.DestinationId
import com.fcg.core.model.DestinationKind
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.NetworkPolicy
import com.fcg.core.model.PreflightOutcome
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.RemoteBackupStatus
import com.fcg.core.model.WorkItemId
import com.fcg.core.model.WorkOperation
import com.fcg.core.model.WorkState
import com.fcg.core.security.AuthAttemptResult
import com.fcg.core.security.GateState
import com.fcg.core.telegramapi.AuthFlowState
import com.fcg.core.telegramapi.AuthStatus
import com.fcg.core.telegramapi.AuthUnavailableReason
import com.fcg.core.telegramapi.GatewayError
import com.fcg.core.telegramapi.GatewayResult
import com.fcg.core.telegramapi.TelegramGateway
import com.fcg.core.telegramapi.UnconfiguredTelegramGateway
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupViewModelTest {
    private val fixtures = mutableListOf<BackupViewModelFixture>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        try {
            fixtures.forEach { fixture -> try { fixture.close() } catch (_: Exception) { } }
            fixtures.clear()
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun fixture(
        initiallyConnected: Boolean = true,
        expectedCode: String? = null,
        expectedPassword: String? = null,
        canDelete: Boolean = true,
    ): BackupViewModelFixture = BackupViewModelFixture(
        initiallyConnected = initiallyConnected,
        expectedCode = expectedCode,
        expectedPassword = expectedPassword,
        canDelete = canDelete,
    ).also { fixtures += it }

    private fun awaitState(
        vm: BackupViewModel,
        timeoutMs: Long = 10_000L,
        condition: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) {
                throw AssertionError("Timed out waiting for state. Current state: ${vm.state.value}")
            }
            Thread.sleep(10)
        }
    }

    private fun unlock(vm: BackupViewModel) {
        vm.unlockBackupGallery()
        awaitState(vm) { vm.state.value.gate.gateState == GateState.UNLOCKED }
    }

    private fun awaitLockedMessage(vm: BackupViewModel, previousId: Long?) {
        awaitState(vm) {
            val message = vm.state.value.message
            message != null && message.id != previousId &&
                message.text.contains("Backup Gallery is locked")
        }
    }

    @Test
    fun authFlowMapsStatesAndNeverPersistsSensitiveInput() {
        val f = fixture(initiallyConnected = false, expectedCode = "123456", expectedPassword = "synthetic-password")
        val vm = f.createViewModel()

        assertThat(vm.state.value.auth.state).isEqualTo(AuthFlowState.DISCONNECTED)
        assertThat(vm.state.value.gate.gateState).isEqualTo(GateState.LOCKED)
        // Connection/auth commands are part of the protected Backup surface.
        vm.beginAuthorization()
        awaitState(vm) { vm.state.value.message?.text?.contains("Backup Gallery is locked") == true }
        assertThat(vm.state.value.auth.state).isEqualTo(AuthFlowState.DISCONNECTED)
        assertThat(f.gateway.logoutCallCount).isEqualTo(0)

        unlock(vm)
        vm.submitPhoneNumber("   ")
        awaitState(vm) { vm.state.value.auth.error == "Enter a phone number to continue." }

        vm.beginAuthorization()
        awaitState(vm) { vm.state.value.auth.state == AuthFlowState.WAITING_PHONE_NUMBER }
        val syntheticPhone = "+15550109999"
        vm.submitPhoneNumber(syntheticPhone)
        awaitState(vm) { vm.state.value.auth.state == AuthFlowState.WAITING_CODE }
        assertThat(vm.state.value.toString()).doesNotContain(syntheticPhone)

        vm.submitVerificationCode("   ")
        awaitState(vm) { vm.state.value.auth.error == "Enter the verification code." }
        vm.submitVerificationCode("000000")
        awaitState(vm) { vm.state.value.auth.error != null && !vm.state.value.auth.submitting }
        assertThat(vm.state.value.toString()).doesNotContain("000000")

        vm.submitVerificationCode("123456")
        awaitState(vm) { vm.state.value.auth.state == AuthFlowState.WAITING_PASSWORD }
        assertThat(vm.state.value.toString()).doesNotContain("123456")

        vm.submitPassword("wrong-password")
        awaitState(vm) { vm.state.value.auth.error != null && !vm.state.value.auth.submitting }
        assertThat(vm.state.value.toString()).doesNotContain("wrong-password")

        vm.submitPassword("synthetic-password")
        awaitState(vm) { vm.state.value.auth.isConnected }
        assertThat(vm.state.value.auth.accountRef).isEqualTo("fake-account-1")
        assertThat(vm.state.value.toString()).doesNotContain("synthetic-password")

        vm.logout()
        awaitState(vm) {
            vm.state.value.auth.state == AuthFlowState.DISCONNECTED &&
                vm.state.value.gate.gateState == GateState.LOCKED &&
                vm.state.value.message != null
        }
        assertThat(vm.state.value.message!!.text).contains("Remote backups were not deleted")
        assertThat(f.gateway.logoutCallCount).isEqualTo(1)
        assertThat(f.thumbnailCacheClears).isEqualTo(1)

        // A locked Connection callback must not start a new authorization.
        vm.beginAuthorization()
        awaitState(vm) { vm.state.value.message?.text?.contains("Backup Gallery is locked") == true }
        assertThat(vm.state.value.auth.state).isEqualTo(AuthFlowState.DISCONNECTED)

        unlock(vm)
        vm.beginAuthorization()
        awaitState(vm) { vm.state.value.auth.state == AuthFlowState.WAITING_PHONE_NUMBER }
        vm.cancelAuthorization()
        awaitState(vm) { vm.state.value.auth.state == AuthFlowState.CANCELLED }
        assertThat(vm.state.value.auth.isConnected).isFalse()
    }

    @Test
    fun emailAuthFlowTransitionsAndNeverPersistsEmailOrCode() {
        val f = fixture(initiallyConnected = false)
        val emailGateway = com.fcg.core.telegramapi.InMemoryTelegramGateway(
            destinations = listOf(f.destination),
            timeProvider = f.clock,
            requireEmailVerification = true,
            expectedEmailCode = "654321",
            expectedCode = "123456",
            initiallyConnected = false,
        )
        val vm = f.createViewModel(emailGateway)
        unlock(vm)
        vm.beginAuthorization()
        awaitState(vm) { vm.state.value.auth.state == AuthFlowState.WAITING_PHONE_NUMBER }
        vm.submitPhoneNumber("+15550109999")
        awaitState(vm) { vm.state.value.auth.state == AuthFlowState.WAITING_EMAIL_ADDRESS }

        vm.submitEmailAddress("   ")
        awaitState(vm) { vm.state.value.auth.error == "Enter an email address to continue." }
        vm.submitEmailAddress("user@example.com")
        awaitState(vm) { vm.state.value.auth.state == AuthFlowState.WAITING_EMAIL_CODE }
        assertThat(vm.state.value.toString()).doesNotContain("user@example.com")

        vm.submitEmailCode("   ")
        awaitState(vm) { vm.state.value.auth.error == "Enter the email verification code." }
        vm.submitEmailCode("000000")
        awaitState(vm) { vm.state.value.auth.error != null && !vm.state.value.auth.submitting }
        assertThat(vm.state.value.toString()).doesNotContain("000000")

        vm.submitEmailCode("654321")
        awaitState(vm) { vm.state.value.auth.state == AuthFlowState.WAITING_CODE }
        assertThat(vm.state.value.toString()).doesNotContain("654321")

        vm.submitVerificationCode("123456")
        awaitState(vm) { vm.state.value.auth.isConnected }
    }

    @Test
    fun authCommandCrossingLockIsCancelledAndNeverPublishesConnectedStatus() = runBlocking {
        val f = fixture(
            initiallyConnected = false,
            expectedCode = "123456",
            expectedPassword = "synthetic-password",
        )
        f.gateway.beginAuthorization()
        f.gateway.submitPhoneNumber("+15550109999")
        f.gateway.submitVerificationCode("123456")
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val gatedGateway = object : TelegramGateway by f.gateway {
            override suspend fun submitPassword(password: String): GatewayResult<AuthStatus> {
                val result = f.gateway.submitPassword(password)
                entered.complete(Unit)
                release.await()
                return result
            }
        }
        val vm = f.createViewModel(gatedGateway)
        unlock(vm)
        vm.submitPassword("synthetic-password")
        entered.await()
        assertThat(vm.state.value.auth.submitting).isTrue()

        vm.lockBackupGallery()
        assertThat(vm.state.value.gate.gateState).isEqualTo(GateState.LOCKED)
        // The gateway already accepted the command, but the locked UI must not publish its result
        // or retain transient auth busy state.
        assertThat((f.gateway.authStatus() as GatewayResult.Success).value.state)
            .isEqualTo(AuthFlowState.CONNECTED)
        assertThat(vm.state.value.auth.isConnected).isFalse()
        assertThat(vm.state.value.auth.accountRef).isNull()
        assertThat(vm.state.value.auth.submitting).isFalse()
        release.complete(Unit)
        Unit
    }

    @Test
    fun destinationsRefreshAndSelectRequiresVerifiedEligibleDestination() {
        val f = fixture()
        f.gateway.registerDestination(backupTestDestination(id = "dst_disabled", canPost = false))
        val vm = f.createViewModel()
        unlock(vm)
        awaitState(vm) { vm.state.value.auth.isConnected }

        vm.refreshDestinations()
        awaitState(vm) {
            !vm.state.value.destinationsRefreshing &&
                vm.state.value.destinations.map { it.id.value }.containsAll(listOf("dst_test", "dst_disabled")) &&
                vm.state.value.message?.text?.contains("Destinations refreshed") == true
        }
        assertThat(vm.state.value.activeDestination).isNull()
        assertThat(vm.state.value.message!!.text).contains("Destinations refreshed")

        vm.selectDestination(DestinationId("dst_disabled"))
        awaitState(vm) { vm.state.value.message?.text?.startsWith("Destination not selected") == true }
        assertThat(vm.state.value.selectingDestinationId).isNull()
        assertThat(vm.state.value.activeDestination).isNull()

        vm.selectDestination(f.destination.id)
        awaitState(vm) {
            vm.state.value.activeDestination?.id == f.destination.id &&
                vm.state.value.message?.text?.contains("Destination selected") == true
        }
        assertThat(vm.state.value.message!!.text).contains("Destination selected")
        assertThat(vm.state.value.selectingDestinationId).isNull()
        assertThat(vm.state.value.destinationsError).isNull()
    }

    @Test
    fun savedMessagesDestinationRefreshSelectAndManualPreflightQueue() = runBlocking {
        val saved = backupTestDestination(id = "dst_saved", active = false).copy(
            kind = DestinationKind.SAVED_MESSAGES,
            displayName = "Saved Messages",
            remotePeerId = "42",
        )
        val f = BackupViewModelFixture(initialDestinations = listOf(saved)).also { fixtures += it }
        val vm = f.createViewModel()
        unlock(vm)
        awaitState(vm) { vm.state.value.auth.isConnected }

        vm.refreshDestinations()
        awaitState(vm) {
            !vm.state.value.destinationsRefreshing &&
                vm.state.value.destinations.map { it.id } == listOf(saved.id) &&
                vm.state.value.message?.text?.contains("Destinations refreshed") == true
        }
        val published = vm.state.value.destinations.single()
        assertThat(published.kind).isEqualTo(DestinationKind.SAVED_MESSAGES)
        assertThat(published.displayName).isEqualTo("Saved Messages")
        assertThat(published.activeForNewWork).isFalse()
        assertThat(vm.state.value.activeDestination).isNull()
        assertThat(vm.state.value.destinationsError).isNull()

        vm.selectDestination(saved.id)
        awaitState(vm) {
            vm.state.value.activeDestination?.id == saved.id &&
                vm.state.value.message?.text?.contains("Destination selected") == true
        }
        val active = vm.state.value.activeDestination!!
        assertThat(active.kind).isEqualTo(DestinationKind.SAVED_MESSAGES)
        assertThat(active.activeForNewWork).isTrue()
        assertThat(active.canAcceptNewWork).isTrue()

        val bytes = "saved messages original".toByteArray()
        val photo = f.localItem("saved-1", name = "Saved.jpg", bytes = bytes)
        f.seedLocal(photo)
        vm.prepareManualBackup(setOf(photo.first.id))
        awaitState(vm) { vm.state.value.manualBackup != null }
        val plan = vm.state.value.manualBackup!!
        assertThat(plan.destinationProblem).isNull()
        assertThat(plan.destination?.id).isEqualTo(saved.id)
        assertThat(plan.items.single().preflight).isEqualTo(PreflightOutcome.Ready)

        vm.confirmManualBackup()
        awaitState(vm) { vm.state.value.manualBackup?.finished == true }
        val finished = vm.state.value.manualBackup!!
        assertThat(finished.queueing).isFalse()
        assertThat(finished.queuedCount).isEqualTo(1)
        assertThat(finished.items.single().result).isEqualTo("Queued for backup")
        val work = f.queueRepository.getAll().single()
        assertThat(work.operation).isEqualTo(WorkOperation.UPLOAD)
        assertThat(work.destinationId).isEqualTo(saved.id)
    }

    @Test
    fun rulesSaveEnableDisableConfirmDeleteAndExistingOptInIngestion() = runBlocking {
        val f = fixture()
        val bytes = "existing photo".toByteArray()
        val photo = f.localItem("p1", name = "Holiday.jpg", bytes = bytes)
        f.seedLocal(photo)
        f.activateDestination()
        val vm = f.createViewModel()
        unlock(vm)

        val rule = sampleRule(id = "rule-1", name = "Camera photos", includeExisting = true)
        vm.saveRule(rule, userConfirmedEnable = false)
        awaitState(vm) { vm.state.value.message?.text?.contains("Confirm enabling") == true }
        assertThat(f.backupRuleRepository.getRules()).isEmpty()

        vm.saveRule(rule, userConfirmedEnable = true)
        awaitState(vm) { vm.state.value.message?.text?.startsWith("Automatic backup: ") == true }
        assertThat(vm.state.value.message!!.text).contains("queued 1")
        assertThat(vm.state.value.rules.map { it.id.value }).containsExactly("rule-1")
        awaitState(vm) { vm.state.value.workItems.size == 1 }
        assertThat(vm.state.value.workItems.single().title).isEqualTo("Holiday.jpg")
        assertThat(f.schedulerKicks).isEqualTo(1)

        vm.runExistingMediaOptIn()
        awaitState(vm) { vm.state.value.message?.text?.contains("1 already queued") == true }
        assertThat(vm.state.value.workItems).hasSize(1)

        vm.setRuleEnabled(rule.id, enabled = false, userConfirmed = false)
        awaitState(vm) { vm.state.value.message?.text == "Rule disabled." }
        assertThat(f.backupRuleRepository.getRule(rule.id)!!.enabled).isFalse()
        assertThat(f.backupRuleRepository.getRule(rule.id)!!.confirmedAtMillis).isNull()

        vm.setRuleEnabled(rule.id, enabled = true, userConfirmed = false)
        awaitState(vm) { vm.state.value.message?.text?.contains("explicit confirmation") == true }
        assertThat(f.backupRuleRepository.getRule(rule.id)!!.enabled).isFalse()

        vm.setRuleEnabled(rule.id, enabled = true, userConfirmed = true)
        awaitState(vm) { vm.state.value.message?.text?.startsWith("Automatic backup: ") == true }
        assertThat(f.backupRuleRepository.getRule(rule.id)!!.enabled).isTrue()

        vm.deleteRule(rule.id)
        awaitState(vm) { vm.state.value.message?.text == "Rule deleted." }
        assertThat(f.backupRuleRepository.getRules()).isEmpty()

        vm.deleteRule(rule.id)
        awaitState(vm) { vm.state.value.message?.text == "The backup rule was not found." }
    }

    @Test
    fun manualBackupPreflightQueuePolicyAndMissingDestination() = runBlocking {
        val f = fixture()
        val bytes = "manual photo".toByteArray()
        val photo = f.localItem("m1", name = "Manual.jpg", bytes = bytes)
        f.seedLocal(photo)
        val vm = f.createViewModel()
        unlock(vm)

        vm.prepareManualBackup(emptySet())
        awaitState(vm) { vm.state.value.message?.text == "Select local items to back up." }

        vm.prepareManualBackup(setOf(photo.first.id))
        awaitState(vm) { vm.state.value.manualBackup != null }
        val noDestination = vm.state.value.manualBackup!!
        assertThat(noDestination.destination).isNull()
        assertThat(noDestination.hasReadyItems).isFalse()
        assertThat(noDestination.items.single().preflight).isInstanceOf(PreflightOutcome.Blocked::class.java)
        assertThat(noDestination.destinationProblem).contains("No active backup destination")

        vm.confirmManualBackup()
        awaitState(vm) { vm.state.value.message?.text?.contains("No active backup destination") == true }
        assertThat(f.queueRepository.getAll()).isEmpty()
        vm.dismissManualBackup()
        assertThat(vm.state.value.manualBackup).isNull()

        f.activateDestination()
        awaitState(vm) { vm.state.value.activeDestination != null }
        vm.prepareManualBackup(setOf(photo.first.id))
        awaitState(vm) { vm.state.value.manualBackup?.hasReadyItems == true }
        val readyPlan = vm.state.value.manualBackup!!
        assertThat(readyPlan.items.single().preflight).isEqualTo(PreflightOutcome.Ready)

        vm.updateManualBackupPolicy(NetworkPolicy.WIFI_AND_MOBILE, chargingOnly = true)
        awaitState(vm) {
            val plan = vm.state.value.manualBackup
            plan != null && plan.networkPolicy == NetworkPolicy.WIFI_AND_MOBILE && plan.chargingOnly
        }
        vm.confirmManualBackup()
        awaitState(vm) { vm.state.value.manualBackup?.finished == true }
        val finished = vm.state.value.manualBackup!!
        assertThat(finished.queueing).isFalse()
        assertThat(finished.queuedCount).isEqualTo(1)
        assertThat(finished.items.single().result).isEqualTo("Queued for backup")
        assertThat(finished.summary).contains("Originals are uploaded unchanged")
        assertThat(f.schedulerKicks).isEqualTo(1)
        val work = f.queueRepository.getAll().single()
        assertThat(work.operation).isEqualTo(WorkOperation.UPLOAD)
        assertThat(work.networkPolicy).isEqualTo(NetworkPolicy.WIFI_AND_MOBILE)
        assertThat(work.chargingOnly).isTrue()

        vm.confirmManualBackup()
        Thread.sleep(50)
        assertThat(f.queueRepository.getAll()).hasSize(1)

        vm.dismissManualBackup()
        assertThat(vm.state.value.manualBackup).isNull()

        val missing = f.localItem("missing-local", name = "Missing.jpg", bytes = bytes)
        f.seedLocal(missing)
        f.content.markMissing("missing-local")
        vm.prepareManualBackup(setOf(photo.first.id, LocalMediaId("missing-local")))
        awaitState(vm) { vm.state.value.manualBackup != null && !vm.state.value.manualBackup!!.finished }
        vm.confirmManualBackup()
        awaitState(vm) { vm.state.value.manualBackup?.finished == true }
        val second = vm.state.value.manualBackup!!
        assertThat(second.items).hasSize(2)
        assertThat(second.items.any { it.result?.startsWith("Not queued:") == true }).isTrue()
    }

    @Test
    fun queueControlsPauseResumeCancelRetryAndMapping() = runBlocking {
        val f = fixture()
        val bytes = "queue photo".toByteArray()
        val photo = f.localItem("q1", name = "Queue.jpg", bytes = bytes)
        f.seedLocal(photo)
        f.activateDestination()
        f.saveRule()
        val workId = run {
            val outcome = f.autoBackupIngestionService.ingestScan(emptySet(), hadPriorDiscovery = true)
            assertThat(outcome.enqueued).isEqualTo(1)
            outcome.enqueuedWorkItemIds.single()
        }
        val vm = f.createViewModel()
        unlock(vm)
        awaitState(vm) { vm.state.value.workItems.size == 1 }
        assertThat(vm.state.value.workItems.single().title).isEqualTo("Queue.jpg")
        assertThat(vm.state.value.queuePaused).isFalse()

        vm.pauseQueue()
        awaitState(vm) {
            vm.state.value.queuePaused &&
                !vm.state.value.queueBusy &&
                vm.state.value.message?.text?.contains("Queue paused") == true
        }
        assertThat(vm.state.value.message!!.text).contains("Queue paused")
        assertThat(f.queueRepository.getById(WorkItemId(workId))!!.state).isEqualTo(WorkState.PAUSED)
        awaitState(vm) { vm.state.value.workItems.singleOrNull()?.stateLabel == "Paused" }

        vm.resumeQueue()
        awaitState(vm) {
            !vm.state.value.queuePaused &&
                !vm.state.value.queueBusy &&
                vm.state.value.message?.text?.contains("Queue resumed") == true
        }
        assertThat(vm.state.value.message!!.text).contains("Queue resumed")
        assertThat(f.queueRepository.getById(WorkItemId(workId))!!.state).isEqualTo(WorkState.QUEUED)
        assertThat(f.schedulerKicks).isEqualTo(1)
        awaitState(vm) { vm.state.value.workItems.singleOrNull()?.stateLabel == "Queued" }

        f.database.workDao().update(
            f.queueRepository.getById(WorkItemId(workId))!!.copy(
                state = WorkState.FAILED,
                lastErrorCategory = ErrorCategory.NETWORK_UNAVAILABLE,
                redactedErrorDetail = "Offline",
                updatedAtMillis = f.clock.now,
            ).toEntity(),
        )
        awaitState(vm) { vm.state.value.workItems.single().canRetry }
        assertThat(vm.state.value.workItems.single().errorMessage).contains("Offline")

        vm.retryWork(WorkItemId(workId))
        awaitState(vm) { vm.state.value.message?.text == "Item returned to the queue for retry." }
        assertThat(f.queueRepository.getById(WorkItemId(workId))!!.state).isEqualTo(WorkState.QUEUED)
        assertThat(f.schedulerKicks).isEqualTo(2)

        vm.cancelWork(WorkItemId(workId))
        awaitState(vm) { vm.state.value.message?.text?.startsWith("Work item cancelled") == true }
        assertThat(f.queueRepository.getById(WorkItemId(workId))!!.state).isEqualTo(WorkState.CANCELLED)
        assertThat(f.schedulerKicks).isEqualTo(3)
        awaitState(vm) { vm.state.value.workItems.single().stateLabel == "Cancelled" }

        vm.retryWork(WorkItemId(workId))
        awaitState(vm) { vm.state.value.message?.text?.startsWith("Retry not allowed") == true }
        vm.cancelWork(WorkItemId("missing"))
        awaitState(vm) { vm.state.value.message?.text == "The work item was not found." }
    }

    @Test
    fun protectedGalleryLockedByDefaultAndClearsOnLockAndBackground() = runBlocking {
        val f = fixture()
        f.activateDestination()
        f.seedRecord(id = "rb-1", name = "Cloud.jpg")
        val vm = f.createViewModel()

        assertThat(vm.state.value.destinations).isEmpty()
        assertThat(vm.state.value.gate.gateState).isEqualTo(GateState.LOCKED)
        assertThat(vm.state.value.confirmedBackups).isEmpty()

        vm.refreshBackupGallery()
        awaitState(vm) { vm.state.value.message?.text?.contains("Backup Gallery is locked") == true }
        vm.setBackupSearch("cloud")
        vm.setBackupCategory(BackupCategoryFilter.PHOTOS)
        vm.setBackupDateFilter(BackupDateFilter.LAST_7_DAYS)
        vm.setBackupSort(BackupSort.NAME_ASC)
        vm.openBackupDetails(RemoteBackupId("rb-1"))
        vm.setBackupSelectionMode(true)
        vm.toggleBackupSelected(RemoteBackupId("rb-1"))
        vm.prepareRestorePlan(listOf(RemoteBackupId("rb-1")))
        vm.openRemoteViewer(RemoteBackupId("rb-1"))
        assertThat(vm.state.value.backupQuery).isEqualTo(BackupGalleryQuery())
        assertThat(vm.state.value.backupDetailsId).isNull()
        assertThat(vm.state.value.selectedBackupIds).isEmpty()
        assertThat(vm.state.value.restorePlan).isNull()
        assertThat(vm.state.value.remoteViewer).isNull()

        unlock(vm)
        awaitState(vm) {
            vm.state.value.confirmedBackups.size == 1 && vm.state.value.destinations.isNotEmpty()
        }
        assertThat(vm.state.value.confirmedBackups.single().record.originalDisplayName).isEqualTo("Cloud.jpg")

        vm.openBackupDetails(RemoteBackupId("rb-1"))
        vm.toggleBackupSelected(RemoteBackupId("rb-1"))
        vm.prepareRestorePlan(listOf(RemoteBackupId("rb-1")))
        awaitState(vm) { vm.state.value.restorePlan != null }
        assertThat(vm.state.value.detailsBackup?.record?.id?.value).isEqualTo("rb-1")
        assertThat(vm.state.value.selectedBackups).hasSize(1)

        vm.lockBackupGallery()
        assertThat(vm.state.value.gate.gateState).isEqualTo(GateState.LOCKED)
        assertThat(vm.state.value.confirmedBackups).isEmpty()
        assertThat(vm.state.value.backupDetailsId).isNull()
        assertThat(vm.state.value.backupSelectionMode).isFalse()
        assertThat(vm.state.value.selectedBackupIds).isEmpty()
        assertThat(vm.state.value.restorePlan).isNull()
        assertThat(vm.state.value.restoreOutcomes).isEmpty()
        assertThat(vm.state.value.recovery).isEqualTo(RecoveryUiState())
        assertThat(vm.state.value.cacheStates).isEmpty()
        assertThat(vm.state.value.cacheUsage.entryCount).isEqualTo(0)
        assertThat(vm.state.value.backupQuery).isEqualTo(BackupGalleryQuery())
        assertThat(vm.state.value.destinations).isEmpty()
        assertThat(vm.state.value.rules).isEmpty()
        assertThat(vm.state.value.folders).isEmpty()
        assertThat(vm.state.value.workItems).isEmpty()
        assertThat(vm.state.value.manualBackup).isNull()
        assertThat(vm.state.value.message).isNull()

        // Collectors must not repopulate protected state while locked.
        f.seedRecord(id = "rb-late", name = "Late.jpg")
        f.activateDestination()
        f.seedLocal(f.localItem("late-local", name = "Late.jpg"))
        f.saveRule(id = "late-rule", name = "Late rule")
        val lateOutcome = f.autoBackupIngestionService.ingestScan(emptySet(), hadPriorDiscovery = true)
        assertThat(lateOutcome.enqueued).isEqualTo(1)
        Thread.sleep(150)
        assertThat(vm.state.value.confirmedBackups).isEmpty()
        assertThat(vm.state.value.destinations).isEmpty()
        assertThat(vm.state.value.rules).isEmpty()
        assertThat(vm.state.value.workItems).isEmpty()
        assertThat(vm.state.value.folders).isEmpty()

        unlock(vm)
        awaitState(vm) {
            vm.state.value.gate.gateState == GateState.UNLOCKED &&
                vm.state.value.confirmedBackups.size == 2 &&
                vm.state.value.destinations.isNotEmpty()
        }
        f.authController.onAppBackgrounded()
        awaitState(vm) {
            vm.state.value.gate.gateState == GateState.LOCKED && vm.state.value.confirmedBackups.isEmpty()
        }
        assertThat(vm.state.value.destinations).isEmpty()
    }

    @Test
    fun galleryFiltersDetailsAndSelectionRespectConfirmedOnly() = runBlocking {
        val f = fixture()
        f.activateDestination()
        f.seedRecord(id = "photo-a", name = "Alpha.jpg", mime = "image/jpeg", uploadedAt = f.clock.now - 1_000)
        f.seedRecord(id = "video-b", name = "Beta.mp4", mime = "video/mp4", uploadedAt = f.clock.now - 2_000)
        f.seedRecord(id = "unavailable", name = "Gone.jpg", status = RemoteBackupStatus.REMOTE_UNAVAILABLE)
        f.seedRecord(id = "deleted", name = "Deleted.jpg", status = RemoteBackupStatus.DELETED_REMOTE)
        val vm = f.createViewModel()
        unlock(vm)
        awaitState(vm) { vm.state.value.confirmedBackups.size == 2 }
        assertThat(vm.state.value.confirmedBackups.map { it.record.id.value })
            .containsExactly("photo-a", "video-b")

        vm.openBackupDetails(RemoteBackupId("unavailable"))
        assertThat(vm.state.value.backupDetailsId).isNull()
        vm.openBackupDetails(RemoteBackupId("photo-a"))
        assertThat(vm.state.value.detailsBackup?.record?.id?.value).isEqualTo("photo-a")
        vm.closeBackupDetails()
        assertThat(vm.state.value.backupDetailsId).isNull()

        vm.setBackupSearch("alpha")
        vm.setBackupCategory(BackupCategoryFilter.PHOTOS)
        vm.setBackupDateFilter(BackupDateFilter.LAST_7_DAYS)
        vm.setBackupSort(BackupSort.LARGEST_FIRST)
        assertThat(vm.state.value.backupQuery).isEqualTo(
            BackupGalleryQuery(
                search = "alpha",
                category = BackupCategoryFilter.PHOTOS,
                dateFilter = BackupDateFilter.LAST_7_DAYS,
                sort = BackupSort.LARGEST_FIRST,
            ),
        )
        assertThat(vm.state.value.backupQuery.hasActiveFilters).isTrue()
        vm.clearBackupFilters()
        assertThat(vm.state.value.backupQuery).isEqualTo(BackupGalleryQuery(sort = BackupSort.LARGEST_FIRST))

        vm.setBackupSelectionMode(true)
        vm.toggleBackupSelected(RemoteBackupId("photo-a"))
        vm.toggleBackupSelected(RemoteBackupId("unavailable"))
        assertThat(vm.state.value.selectedBackupIds).containsExactly(RemoteBackupId("photo-a"))
        vm.toggleBackupSelected(RemoteBackupId("photo-a"))
        assertThat(vm.state.value.selectedBackupIds).isEmpty()
        assertThat(vm.state.value.backupSelectionMode).isFalse()
        vm.setBackupSelectionMode(true)
        vm.toggleBackupSelected(RemoteBackupId("video-b"))
        vm.clearBackupSelection()
        assertThat(vm.state.value.backupSelectionMode).isFalse()
        assertThat(vm.state.value.selectedBackupIds).isEmpty()
    }

    @Test
    fun remoteViewerExplicitFetchCacheEvictionAndClearSeparation() = runBlocking {
        val f = fixture()
        f.activateDestination()
        val bytes = "remote viewer original".toByteArray()
        val record = f.uploadAndSeedRecord(id = "rv-1", name = "Viewer.jpg", bytes = bytes)
        val local = f.localItem("local-1", name = "LocalKeep.jpg", bytes = bytes)
        f.seedLocal(local)
        val vm = f.createViewModel()
        unlock(vm)
        awaitState(vm) { vm.state.value.confirmedBackups.size == 1 }

        vm.openRemoteViewer(record.id)
        awaitState(vm) { vm.state.value.remoteViewer?.backupId == record.id }
        val opened = vm.state.value.remoteViewer!!
        assertThat(opened.explicitFetchRequested).isFalse()
        assertThat(f.gateway.downloadCallCount).isEqualTo(0)
        assertThat(vm.state.value.cacheStates[record.id]).isNull()

        vm.requestRemoteViewerFetch()
        awaitState(vm) { vm.state.value.cacheStates[record.id] is CacheEntryState.Cached }
        assertThat(vm.state.value.remoteViewer!!.explicitFetchRequested).isTrue()
        assertThat(f.gateway.downloadCallCount).isEqualTo(1)
        assertThat(vm.state.value.cacheUsage.entryCount).isEqualTo(1)
        assertThat(vm.state.value.cacheUsage.totalBytes).isEqualTo(bytes.size.toLong())
        assertThat((vm.state.value.cacheStates[record.id] as CacheEntryState.Cached).file.readBytes())
            .isEqualTo(bytes)

        vm.closeRemoteViewer()
        assertThat(vm.state.value.remoteViewer).isNull()
        assertThat(vm.state.value.cacheUsage.entryCount).isEqualTo(1)

        vm.openRemoteViewer(record.id)
        vm.requestRemoteViewerFetch()
        awaitState(vm) { vm.state.value.remoteViewer?.backupId == record.id }
        Thread.sleep(100)
        assertThat(f.gateway.downloadCallCount).isEqualTo(1)

        vm.evictCachedBackup(record.id)
        awaitState(vm) {
            vm.state.value.cacheUsage.entryCount == 0 &&
                vm.state.value.message?.text?.contains("Remote backups and restored files are unchanged") == true
        }
        assertThat(vm.state.value.message!!.text).contains("Remote backups and restored files are unchanged")
        assertThat(vm.state.value.cacheStates[record.id]).isEqualTo(CacheEntryState.NotCached)
        assertThat(f.gateway.storedItemCount()).isEqualTo(1)
        assertThat(f.gateway.deleteCallCount).isEqualTo(0)
        assertThat(f.localMediaRepository.getById(LocalMediaId("local-1"))).isNotNull()

        f.gateway.failNextDownload(GatewayError(ErrorCategory.NETWORK_UNAVAILABLE, safeDetail = "Offline"))
        vm.requestRemoteViewerFetch()
        awaitState(vm) { vm.state.value.cacheStates[record.id] is CacheEntryState.Failed }
        assertThat(vm.state.value.cacheStates[record.id]).isInstanceOf(CacheEntryState.Failed::class.java)
        awaitState(vm) { vm.state.value.message?.text?.contains("Remote item could not be downloaded") == true }
        assertThat(f.gateway.deleteCallCount).isEqualTo(0)

        vm.clearRemoteCache()
        awaitState(vm) { vm.state.value.message?.text?.startsWith("Cleared ") == true }
        assertThat(vm.state.value.message!!.text).contains("restored files are unchanged")
        assertThat(f.gateway.storedItemCount()).isEqualTo(1)
        assertThat(f.localMediaRepository.getById(LocalMediaId("local-1"))).isNotNull()

        vm.openRemoteViewer(record.id)
        vm.closeRemoteViewer()
        vm.lockBackupGallery()
        assertThat(vm.state.value.remoteViewer).isNull()
        assertThat(vm.state.value.cacheStates).isEmpty()
    }

    @Test
    fun restorePlanTargetsDuplicateNoncePreflightAndQueueing() = runBlocking {
        val f = fixture()
        f.activateDestination()
        val photo = f.uploadAndSeedRecord(id = "photo-1", name = "Restore.jpg", mime = "image/jpeg", bytes = "photo".toByteArray())
        val file = f.uploadAndSeedRecord(id = "file-1", name = "Doc.pdf", mime = "application/pdf", bytes = "pdf".toByteArray())
        val unavailable = f.seedRecord(id = "gone-1", name = "Gone.jpg", status = RemoteBackupStatus.REMOTE_UNAVAILABLE)
        val vm = f.createViewModel()
        unlock(vm)
        awaitState(vm) { vm.state.value.confirmedBackups.size == 2 }

        vm.prepareRestorePlan(listOf(photo.id, unavailable.id, photo.id))
        awaitState(vm) { vm.state.value.restorePlan != null }
        val photoPlan = vm.state.value.restorePlan!!
        assertThat(photoPlan.records.map { it.id }).containsExactly(photo.id)
        assertThat(photoPlan.targetOption).isEqualTo(RestoreTargetOption.GALLERY_LOCATION)
        assertThat(photoPlan.targetLocationRef(photo)).isEqualTo("mediastore:images:Pictures/FCG")
        assertThat(photoPlan.preflightByBackup[photo.id]).isEqualTo(PreflightOutcome.Ready)
        assertThat(photoPlan.duplicateRiskIds).isEmpty()

        vm.updateRestoreNetworkPolicy(NetworkPolicy.WIFI_AND_MOBILE, chargingOnly = true)
        awaitState(vm) {
            val plan = vm.state.value.restorePlan
            plan != null && plan.networkPolicy == NetworkPolicy.WIFI_AND_MOBILE && plan.chargingOnly
        }
        vm.updateRestoreTargetOption(RestoreTargetOption.DOWNLOADS)
        awaitState(vm) { vm.state.value.restorePlan?.targetOption == RestoreTargetOption.DOWNLOADS }
        assertThat(vm.state.value.restorePlan!!.targetLocationRef(photo))
            .isEqualTo("mediastore:downloads:Download/FCG")

        vm.confirmRestorePlan()
        awaitState(vm) {
            vm.state.value.restoreOutcomes[photo.id] == "Queued for restore" &&
                vm.state.value.restorePlan?.enqueuing == false
        }
        assertThat(f.schedulerKicks).isEqualTo(1)
        val queuedWork = f.queueRepository.getAll().single()
        assertThat(queuedWork.operation).isEqualTo(WorkOperation.RESTORE)
        assertThat(queuedWork.restoreTargetLocationRef).isEqualTo("mediastore:downloads:Download/FCG")
        assertThat(queuedWork.networkPolicy).isEqualTo(NetworkPolicy.WIFI_AND_MOBILE)
        assertThat(queuedWork.chargingOnly).isTrue()
        vm.confirmRestorePlan()
        Thread.sleep(50)
        assertThat(f.queueRepository.getAll()).hasSize(1)

        vm.dismissRestorePlan()
        assertThat(vm.state.value.restorePlan).isNull()
        assertThat(vm.state.value.restoreOutcomes).isEmpty()

        vm.prepareRestorePlan(listOf(photo.id, file.id))
        awaitState(vm) { vm.state.value.restorePlan?.records?.size == 2 }
        val mixed = vm.state.value.restorePlan!!
        assertThat(mixed.targetOption).isEqualTo(RestoreTargetOption.DOWNLOADS)
        vm.updateRestoreTargetOption(RestoreTargetOption.GALLERY_LOCATION)
        awaitState(vm) { vm.state.value.message?.text?.contains("restore only to Downloads") == true }
        assertThat(vm.state.value.restorePlan!!.targetOption).isEqualTo(RestoreTargetOption.DOWNLOADS)
        vm.dismissRestorePlan()

        f.database.restoreRecordDao().insert(
            RestoreRecordEntity(
                id = "restore-history-1",
                workItemId = "previous-work",
                remoteBackupId = file.id.value,
                destinationId = f.destination.id.value,
                targetLocationRef = "mediastore:downloads:Download/FCG",
                localMediaId = "restored-local",
                targetIdentity = "content://media/external/downloads/1",
                restoredAtMillis = f.clock.now - 100,
            ),
        )
        vm.prepareRestorePlan(listOf(file.id))
        awaitState(vm) { vm.state.value.restorePlan?.duplicateRiskIds?.contains(file.id) == true }
        val duplicatePlan = vm.state.value.restorePlan!!
        assertThat(duplicatePlan.preflightByBackup[file.id])
            .isInstanceOf(PreflightOutcome.Blocked::class.java)
        assertThat((duplicatePlan.preflightByBackup[file.id] as PreflightOutcome.Blocked).category)
            .isEqualTo(ErrorCategory.LOCAL_DESTINATION_CONFLICT)

        vm.setRestoreExplicitDuplicate(true)
        awaitState(vm) { vm.state.value.restorePlan?.preflightByBackup?.get(file.id) == PreflightOutcome.Ready }
        vm.confirmRestorePlan()
        awaitState(vm) {
            vm.state.value.restoreOutcomes[file.id] == "Queued for restore" &&
                vm.state.value.restorePlan?.enqueuing == false
        }
        val explicitWork = f.queueRepository.getAll()
            .filter { it.operation == WorkOperation.RESTORE && it.remoteBackupId == file.id }
        assertThat(explicitWork).hasSize(1)
        assertThat(explicitWork.single().explicitDuplicateRequested).isTrue()
        vm.dismissRestorePlan()

        f.content.availableStorageBytes = 4L
        vm.prepareRestorePlan(listOf(photo.id))
        awaitState(vm) {
            (vm.state.value.restorePlan?.preflightByBackup?.get(photo.id) as? PreflightOutcome.Blocked)?.category ==
                ErrorCategory.STORAGE_LOW
        }
        vm.confirmRestorePlan()
        awaitState(vm) { vm.state.value.restoreOutcomes[photo.id]?.startsWith("Not queued:") == true }
        assertThat(f.queueRepository.getAll().count { it.operation == WorkOperation.RESTORE }).isEqualTo(2)
    }

    @Test
    fun recoveryScanResumeVerifyReconcileAndDeleteRemoteSeparation() = runBlocking {
        val f = fixture()
        f.activateDestination()
        val first = f.uploadAndSeedRecord(id = "rec-1", name = "One.jpg", bytes = "one".toByteArray())
        val second = f.uploadAndSeedRecord(id = "rec-2", name = "Two.jpg", bytes = "two".toByteArray())
        f.remoteBackupRepository.markRemoteUnavailable(second.id)
        val vm = f.createViewModel()
        unlock(vm)
        awaitState(vm) { vm.state.value.confirmedBackups.size == 1 && vm.state.value.destinations.isNotEmpty() }
        awaitState(vm) { vm.state.value.recovery.unavailable.map { it.id } == listOf(second.id) }

        vm.startArchiveScan()
        awaitState(vm) {
            vm.state.value.recovery.scanRecords.isNotEmpty() && !vm.state.value.recovery.busy &&
                vm.state.value.message?.text?.contains("Archive scan completed") == true
        }
        val scan = vm.state.value.recovery.latestScan!!
        assertThat(scan.state).isEqualTo(ArchiveScanState.COMPLETED)
        assertThat(scan.itemsSeen).isEqualTo(2)
        assertThat(scan.itemsReconstructed).isEqualTo(0)
        assertThat(vm.state.value.message!!.text).contains("Archive scan completed")

        val resumable = ArchiveScanRecord(
            id = ArchiveScanId("scan-resume"),
            destinationId = f.destination.id,
            state = ArchiveScanState.IN_PROGRESS,
            startedAtMillis = f.clock.now - 10_000,
            completedAtMillis = null,
            nextPageToken = null,
            pagesScanned = 0,
            itemsSeen = 0,
            itemsReconstructed = 0,
            lastErrorCategory = null,
            redactedDetail = null,
            updatedAtMillis = f.clock.now - 10_000,
        )
        f.archiveScanRepository.save(resumable)
        vm.resumeArchiveScan(resumable.id)
        awaitState(vm) {
            vm.state.value.recovery.scanRecords.any { it.id == resumable.id && it.state == ArchiveScanState.COMPLETED } &&
                vm.state.value.message?.text?.contains("Archive scan resumed and completed") == true
        }
        assertThat(vm.state.value.message!!.text).contains("Archive scan resumed and completed")

        vm.resumeArchiveScan(ArchiveScanId("missing-scan"))
        awaitState(vm) { vm.state.value.recovery.error == "Saved scan was not found." }
        assertThat(vm.state.value.recovery.busy).isFalse()

        vm.reconcileAvailability()
        awaitState(vm) {
            vm.state.value.workItems.any { it.item.operation == WorkOperation.RECONCILE } &&
                vm.state.value.message?.text?.contains("availability check queued") == true
        }
        assertThat(vm.state.value.message!!.text).contains("availability check queued")

        vm.verifyRemote(first.id)
        awaitState(vm) {
            vm.state.value.workItems.any { it.item.operation == WorkOperation.VERIFY_REMOTE } &&
                vm.state.value.message?.text?.contains("Remote verification queued") == true
        }
        assertThat(vm.state.value.message!!.text).contains("Remote verification queued")

        vm.verifyRemote(RemoteBackupId("no-such-backup"))
        awaitState(vm) { vm.state.value.message?.text == "The remote backup was not found." }

        vm.deleteRemoteCopy(first.id)
        awaitState(vm) {
            vm.state.value.workItems.any { it.item.operation == WorkOperation.DELETE_REMOTE } &&
                vm.state.value.message?.text?.contains("Your local copy is not touched") == true
        }
        assertThat(vm.state.value.message!!.text).contains("Your local copy is not touched")
        assertThat(f.gateway.deleteCallCount).isEqualTo(0)
        assertThat(f.gateway.storedItemCount()).isEqualTo(2)
        assertThat(f.localMediaRepository.getAll()).isEmpty()

        f.remoteBackupRepository.markDeletedRemote(first.id)
        vm.loadRecovery()
        awaitState(vm) { vm.state.value.recovery.deletedRemote.any { it.id == first.id } }
        vm.deleteRemoteCopy(first.id)
        awaitState(vm) { vm.state.value.message?.text == "This remote copy was already deleted." }
        assertThat(f.gateway.deleteCallCount).isEqualTo(0)

        val g = fixture(canDelete = false)
        g.activateDestination()
        val noDelete = g.uploadAndSeedRecord(id = "nod-1", name = "NoDelete.jpg", bytes = "x".toByteArray())
        val vm2 = g.createViewModel()
        unlock(vm2)
        awaitState(vm2) { vm2.state.value.confirmedBackups.size == 1 }
        vm2.deleteRemoteCopy(noDelete.id)
        awaitState(vm2) { vm2.state.value.message?.text?.contains("Remote deletion is not supported") == true }
        assertThat(vm2.state.value.message!!.text).contains("Nothing was deleted")
        assertThat(g.gateway.deleteCallCount).isEqualTo(0)
        assertThat(g.queueRepository.getAll()).isEmpty()
    }

    @Test
    fun unlockFailureProviderUnavailableAndIdleTimeoutKeepGalleryClosed() = runBlocking {
        val f = fixture()
        f.activateDestination()
        f.seedRecord(id = "secret-1", name = "Private.jpg")
        f.authAttempt = AuthAttemptResult.Cancelled
        val vm = f.createViewModel()
        assertThat(vm.state.value.destinations).isEmpty()

        vm.unlockBackupGallery()
        awaitState(vm) { vm.state.value.gate.message == "Authentication cancelled." }
        assertThat(vm.state.value.gate.gateState).isEqualTo(GateState.LOCKED)
        assertThat(vm.state.value.confirmedBackups).isEmpty()
        assertThat(vm.state.value.gate.isUnlocked).isFalse()

        f.authAttempt = AuthAttemptResult.Unavailable
        vm.unlockBackupGallery()
        awaitState(vm) { vm.state.value.gate.gateState == GateState.PROVIDER_UNAVAILABLE }
        assertThat(vm.state.value.gate.message).contains("Device screen lock")
        assertThat(vm.state.value.confirmedBackups).isEmpty()

        f.authAttempt = AuthAttemptResult.Failed
        vm.unlockBackupGallery()
        awaitState(vm) { vm.state.value.gate.message == "Authentication failed. Try again." }
        assertThat(vm.state.value.confirmedBackups).isEmpty()

        f.authAttempt = AuthAttemptResult.Success
        unlock(vm)
        awaitState(vm) {
            vm.state.value.gate.gateState == GateState.UNLOCKED &&
                vm.state.value.confirmedBackups.size == 1 &&
                vm.state.value.destinations.isNotEmpty()
        }

        f.clock.now += 120_001L
        vm.refreshLocalAuthState()
        awaitState(vm) {
            vm.state.value.gate.gateState == GateState.LOCKED && vm.state.value.confirmedBackups.isEmpty()
        }
        assertThat(vm.state.value.gate.isUnlocked).isFalse()
        assertThat(vm.state.value.confirmedBackups).isEmpty()
        assertThat(vm.state.value.destinations).isEmpty()
    }

    @Test
    fun lockedStateChangingMethodsRejectWithoutRepositoryOrGatewayMutation() = runBlocking {
        val f = fixture()
        f.activateDestination()
        f.seedLocal(f.localItem("locked-local", name = "Locked.jpg"))
        f.saveRule(id = "locked-rule", name = "Locked rule")
        val record = f.uploadAndSeedRecord(
            id = "locked-rb",
            name = "LockedRemote.jpg",
            bytes = "locked remote".toByteArray(),
        )
        val vm = f.createViewModel()

        val queueBefore = f.queueRepository.getAll().map { it.id to it.state }
        val rulesBefore = f.backupRuleRepository.getRules().map { it.id to it.enabled }
        val destinationsBefore = f.destinationRepository.getAll().map { it.id to it.activeForNewWork }
        val recordsBefore = f.remoteBackupRepository.getAll().map { it.id to it.status }
        val authBefore = f.gateway.authStatus()
        assertThat(vm.state.value.gate.gateState).isEqualTo(GateState.LOCKED)

        fun denied(action: () -> Unit) {
            val previousId = vm.state.value.message?.id
            action()
            awaitLockedMessage(vm, previousId)
        }

        denied { vm.prepareManualBackup(emptySet()) }
        denied { vm.updateManualBackupPolicy(NetworkPolicy.WIFI_ONLY, chargingOnly = false) }
        denied { vm.confirmManualBackup() }
        denied { vm.dismissManualBackup() }
        denied { vm.refreshQueueState() }
        denied { vm.pauseQueue() }
        denied { vm.resumeQueue() }
        denied { vm.retryWork(WorkItemId("missing")) }
        denied { vm.cancelWork(WorkItemId("missing")) }
        denied { vm.prepareRestorePlan(listOf(record.id)) }
        denied { vm.updateRestoreTargetOption(RestoreTargetOption.DOWNLOADS) }
        denied { vm.updateRestoreNetworkPolicy(NetworkPolicy.WIFI_ONLY, chargingOnly = false) }
        denied { vm.setRestoreExplicitDuplicate(true) }
        denied { vm.confirmRestorePlan() }
        denied { vm.dismissRestorePlan() }
        denied { vm.clearRemoteCache() }
        denied { vm.refreshDestinations() }
        denied { vm.selectDestination(f.destination.id) }
        denied { vm.refreshRules() }
        denied { vm.saveRule(sampleRule(id = "denied", name = "Denied"), userConfirmedEnable = false) }
        denied { vm.setRuleEnabled(sampleRule(id = "missing-rule").id, enabled = true, userConfirmed = true) }
        denied { vm.deleteRule(sampleRule(id = "missing-rule").id) }
        denied { vm.runExistingMediaOptIn() }
        denied { vm.refreshBackupGallery() }
        denied { vm.openRemoteViewer(record.id) }
        denied { vm.evictCachedBackup(record.id) }
        denied { vm.loadRecovery() }
        denied { vm.startArchiveScan() }
        denied { vm.resumeArchiveScan(ArchiveScanId("missing-scan")) }
        denied { vm.verifyRemote(record.id) }
        denied { vm.reconcileAvailability() }
        denied { vm.deleteRemoteCopy(record.id) }
        denied { vm.beginAuthorization() }
        denied { vm.submitPhoneNumber("+15550109999") }
        denied { vm.submitEmailAddress("user@example.com") }
        denied { vm.submitEmailCode("654321") }
        denied { vm.submitVerificationCode("123456") }
        denied { vm.submitPassword("synthetic-password") }
        denied { vm.cancelAuthorization() }
        denied { vm.logout() }

        assertThat(f.queueRepository.getAll().map { it.id to it.state }).isEqualTo(queueBefore)
        assertThat(f.backupRuleRepository.getRules().map { it.id to it.enabled }).isEqualTo(rulesBefore)
        assertThat(f.destinationRepository.getAll().map { it.id to it.activeForNewWork })
            .isEqualTo(destinationsBefore)
        assertThat(f.remoteBackupRepository.getAll().map { it.id to it.status }).isEqualTo(recordsBefore)
        assertThat(f.gateway.authStatus()).isEqualTo(authBefore)
        assertThat(f.gateway.logoutCallCount).isEqualTo(0)
        assertThat(f.authProviderCalls).isEqualTo(0)
        assertThat(f.thumbnailCacheClears).isEqualTo(0)
        assertThat(vm.state.value.confirmedBackups).isEmpty()
        assertThat(vm.state.value.restorePlan).isNull()
        assertThat(vm.state.value.manualBackup).isNull()
        assertThat(vm.state.value.workItems).isEmpty()
        assertThat(vm.state.value.destinations).isEmpty()
        assertThat(vm.state.value.rules).isEmpty()
        assertThat(f.gateway.storedItemCount()).isEqualTo(1)
    }

    @Test
    fun manualBackupRequiresUnlockAndSheetStateIsClearedOnLock() = runBlocking {
        val f = fixture()
        f.activateDestination()
        val photo = f.localItem("manual-lock", name = "ManualLock.jpg")
        f.seedLocal(photo)
        val vm = f.createViewModel()

        val blockedId = vm.state.value.message?.id
        vm.prepareManualBackup(setOf(photo.first.id))
        awaitLockedMessage(vm, blockedId)
        assertThat(vm.state.value.manualBackup).isNull()
        assertThat(f.queueRepository.getAll()).isEmpty()

        unlock(vm)
        awaitState(vm) { vm.state.value.destinations.isNotEmpty() }
        vm.prepareManualBackup(setOf(photo.first.id))
        awaitState(vm) { vm.state.value.manualBackup?.hasReadyItems == true }

        vm.lockBackupGallery()
        assertThat(vm.state.value.gate.gateState).isEqualTo(GateState.LOCKED)
        assertThat(vm.state.value.manualBackup).isNull()

        val confirmId = vm.state.value.message?.id
        vm.confirmManualBackup()
        awaitLockedMessage(vm, confirmId)
        Thread.sleep(100)
        assertThat(f.queueRepository.getAll()).isEmpty()
        assertThat(vm.state.value.manualBackup).isNull()
    }

    @Test
    fun restorePlanAndConfirmAbortAcrossLockBoundary() = runBlocking {
        val f = fixture()
        f.activateDestination()
        val first = f.uploadAndSeedRecord(id = "race-a", name = "RaceA.jpg", bytes = "a".toByteArray())
        val second = f.uploadAndSeedRecord(id = "race-b", name = "RaceB.jpg", bytes = "b".toByteArray())
        val vm = f.createViewModel()
        unlock(vm)
        awaitState(vm) { vm.state.value.confirmedBackups.size == 2 && vm.state.value.destinations.isNotEmpty() }

        vm.prepareRestorePlan(listOf(first.id, second.id))
        awaitState(vm) {
            val plan = vm.state.value.restorePlan
            plan != null && plan.records.size == 2 && plan.preflightByBackup.values.all { it == PreflightOutcome.Ready }
        }
        vm.lockBackupGallery()
        assertThat(vm.state.value.restorePlan).isNull()
        assertThat(vm.state.value.restoreOutcomes).isEmpty()

        val blockedId = vm.state.value.message?.id
        vm.confirmRestorePlan()
        awaitLockedMessage(vm, blockedId)
        Thread.sleep(150)
        assertThat(f.queueRepository.getAll()).isEmpty()

        // Unlock, prepare again, then lock while confirm is pending. No further step may run and
        // no stale captured plan or outcome may survive the lock boundary.
        unlock(vm)
        awaitState(vm) { vm.state.value.confirmedBackups.size == 2 }
        vm.prepareRestorePlan(listOf(first.id, second.id))
        awaitState(vm) {
            val plan = vm.state.value.restorePlan
            plan != null && plan.preflightByBackup.values.all { it == PreflightOutcome.Ready }
        }
        vm.confirmRestorePlan()
        vm.lockBackupGallery()
        Thread.sleep(250)
        val restoreCountAfterLock = f.queueRepository.getAll().count { it.operation == WorkOperation.RESTORE }
        assertThat(vm.state.value.gate.gateState).isEqualTo(GateState.LOCKED)
        assertThat(vm.state.value.restorePlan).isNull()
        assertThat(vm.state.value.restoreOutcomes).isEmpty()
        assertThat(vm.state.value.message?.text?.contains("Queued") ?: false).isFalse()
        // At most the in-flight item may have committed before the lock; the second step must not run.
        assertThat(restoreCountAfterLock).isAtMost(1)
        Thread.sleep(150)
        assertThat(f.queueRepository.getAll().count { it.operation == WorkOperation.RESTORE })
            .isEqualTo(restoreCountAfterLock)
    }

    @Test
    fun cacheClearRequiresAuthorizationAndLockClearsOnlyUiCacheState() = runBlocking {
        val f = fixture()
        f.activateDestination()
        val record = f.uploadAndSeedRecord(id = "cache-auth", name = "CacheAuth.jpg", bytes = "cached".toByteArray())
        val vm = f.createViewModel()
        unlock(vm)
        awaitState(vm) { vm.state.value.confirmedBackups.size == 1 && vm.state.value.destinations.isNotEmpty() }
        vm.openRemoteViewer(record.id)
        awaitState(vm) { vm.state.value.remoteViewer != null }
        vm.requestRemoteViewerFetch()
        awaitState(vm) { vm.state.value.cacheStates[record.id] is CacheEntryState.Cached }
        assertThat(f.remoteMediaCache.usage().entryCount).isEqualTo(1)

        vm.lockBackupGallery()
        assertThat(vm.state.value.cacheStates).isEmpty()
        assertThat(vm.state.value.cacheUsage.entryCount).isEqualTo(0)
        // Locking clears protected UI state; the app-private cache entry is not deleted by lock itself.
        assertThat(f.remoteMediaCache.usage().entryCount).isEqualTo(1)

        val blockedId = vm.state.value.message?.id
        vm.clearRemoteCache()
        awaitLockedMessage(vm, blockedId)
        assertThat(f.remoteMediaCache.usage().entryCount).isEqualTo(1)

        unlock(vm)
        awaitState(vm) { vm.state.value.cacheStates[record.id] is CacheEntryState.Cached }
        vm.clearRemoteCache()
        awaitState(vm) { vm.state.value.message?.text?.startsWith("Cleared ") == true }
        assertThat(f.remoteMediaCache.usage().entryCount).isEqualTo(0)
        assertThat(f.remoteMediaCache.state.value[record.id]).isEqualTo(CacheEntryState.NotCached)
        assertThat(vm.state.value.cacheUsage.entryCount).isEqualTo(0)
        assertThat(f.gateway.storedItemCount()).isEqualTo(1)
    }

    @Test
    fun logoutLocksClearsProtectedStateAndCachesAndRemovesStaleSessionUi() = runBlocking {
        val f = fixture()
        f.activateDestination()
        val photo = f.localItem("logout-local", name = "Logout.jpg")
        f.seedLocal(photo)
        f.saveRule(id = "logout-rule", name = "Logout rule")
        val record = f.uploadAndSeedRecord(id = "logout-rb", name = "LogoutRemote.jpg", bytes = "remote".toByteArray())
        val outcome = f.autoBackupIngestionService.ingestScan(emptySet(), hadPriorDiscovery = true)
        assertThat(outcome.enqueued).isEqualTo(1)
        val vm = f.createViewModel()
        unlock(vm)
        awaitState(vm) {
            vm.state.value.confirmedBackups.size == 1 &&
                vm.state.value.destinations.isNotEmpty() &&
                vm.state.value.rules.isNotEmpty() &&
                vm.state.value.workItems.isNotEmpty()
        }
        vm.prepareRestorePlan(listOf(record.id))
        awaitState(vm) { vm.state.value.restorePlan != null }
        vm.prepareManualBackup(setOf(photo.first.id))
        awaitState(vm) { vm.state.value.manualBackup?.hasReadyItems == true }
        vm.openRemoteViewer(record.id)
        awaitState(vm) { vm.state.value.remoteViewer != null }
        vm.requestRemoteViewerFetch()
        awaitState(vm) { vm.state.value.cacheStates[record.id] is CacheEntryState.Cached }
        assertThat(f.remoteMediaCache.usage().entryCount).isEqualTo(1)

        vm.logout()
        awaitState(vm) {
            vm.state.value.gate.gateState == GateState.LOCKED &&
                vm.state.value.auth.state == AuthFlowState.DISCONNECTED &&
                vm.state.value.message?.text?.contains("Disconnected locally") == true
        }
        assertThat(vm.state.value.auth.accountRef).isNull()
        assertThat(vm.state.value.auth.isConnected).isFalse()
        assertThat(vm.state.value.destinations).isEmpty()
        assertThat(vm.state.value.rules).isEmpty()
        assertThat(vm.state.value.folders).isEmpty()
        assertThat(vm.state.value.workItems).isEmpty()
        assertThat(vm.state.value.confirmedBackups).isEmpty()
        assertThat(vm.state.value.cacheStates).isEmpty()
        assertThat(vm.state.value.cacheUsage.entryCount).isEqualTo(0)
        assertThat(vm.state.value.remoteViewer).isNull()
        assertThat(vm.state.value.restorePlan).isNull()
        assertThat(vm.state.value.manualBackup).isNull()
        assertThat(vm.state.value.recovery).isEqualTo(RecoveryUiState())
        assertThat(vm.state.value.message!!.text).contains("Remote backups were not deleted")
        assertThat(f.gateway.logoutCallCount).isEqualTo(1)
        assertThat(f.thumbnailCacheClears).isEqualTo(1)
        assertThat(f.remoteMediaCache.usage().entryCount).isEqualTo(0)
        assertThat(f.remoteMediaCache.state.value[record.id]).isEqualTo(CacheEntryState.NotCached)
        assertThat(f.cacheDir.walkTopDown().filter { it.isFile }.toList()).isEmpty()

        // A locked collector must not expose newly loaded data from a different session/account.
        f.seedRecord(id = "logout-late", name = "LateRemote.jpg")
        Thread.sleep(150)
        assertThat(vm.state.value.confirmedBackups).isEmpty()
        assertThat(vm.state.value.destinations).isEmpty()
        assertThat(vm.state.value.rules).isEmpty()
    }

    @Test
    fun unconfiguredGatewayReasonPropagatesToAuthUiStateAndIsScrubbedOnLock() = runBlocking {
        val f = fixture(initiallyConnected = false)
        val detail = "This build was compiled without Telegram API credentials (FCG_TELEGRAM_API_ID and FCG_TELEGRAM_API_HASH). Telegram backup is unavailable and no network request was made."
        val vm = f.createViewModel(
            UnconfiguredTelegramGateway(
                unavailableDetail = detail,
                unavailableReason = AuthUnavailableReason.NOT_CONFIGURED,
            ),
        )
        unlock(vm)
        vm.refreshAuthStatus()
        awaitState(vm) { vm.state.value.auth.state == AuthFlowState.UNAVAILABLE }
        val auth = vm.state.value.auth
        assertThat(auth.unavailableReason).isEqualTo(AuthUnavailableReason.NOT_CONFIGURED)
        assertThat(auth.safeDetail).isEqualTo(detail)
        assertThat(auth.error).isNull()
        assertThat(auth.refreshing).isFalse()
        assertThat(auth.submitting).isFalse()

        vm.lockBackupGallery()
        awaitState(vm) {
            vm.state.value.gate.gateState == GateState.LOCKED &&
                vm.state.value.auth.state == AuthFlowState.DISCONNECTED
        }
        assertThat(vm.state.value.auth.unavailableReason).isNull()
        assertThat(vm.state.value.auth.safeDetail).isNull()
    }

    @Test
    fun logoutGatewayFailureStillLocksClearsCachesAndReportsLocalOnly() = runBlocking {
        val f = fixture()
        f.activateDestination()
        val record = f.uploadAndSeedRecord(id = "logout-fail", name = "LogoutFail.jpg", bytes = "remote".toByteArray())
        val vm = f.createViewModel()
        unlock(vm)
        awaitState(vm) { vm.state.value.confirmedBackups.size == 1 }
        vm.openRemoteViewer(record.id)
        awaitState(vm) { vm.state.value.remoteViewer != null }
        vm.requestRemoteViewerFetch()
        awaitState(vm) { vm.state.value.cacheStates[record.id] is CacheEntryState.Cached }

        f.gateway.failNextLogout = GatewayError(ErrorCategory.NETWORK_UNAVAILABLE, safeDetail = "Offline")
        vm.logout()
        awaitState(vm) {
            vm.state.value.gate.gateState == GateState.LOCKED &&
                vm.state.value.auth.state == AuthFlowState.DISCONNECTED &&
                vm.state.value.message?.text?.contains("could not be confirmed") == true
        }
        assertThat(vm.state.value.auth.accountRef).isNull()
        assertThat(vm.state.value.message!!.text).contains("Remote backups were not deleted")
        assertThat(vm.state.value.message!!.text).doesNotContain("remote logout succeeded")
        assertThat(vm.state.value.confirmedBackups).isEmpty()
        assertThat(vm.state.value.destinations).isEmpty()
        assertThat(vm.state.value.cacheStates).isEmpty()
        assertThat(f.gateway.logoutCallCount).isEqualTo(1)
        assertThat(f.thumbnailCacheClears).isEqualTo(1)
        assertThat(f.remoteMediaCache.usage().entryCount).isEqualTo(0)
        assertThat(f.remoteMediaCache.state.value[record.id]).isEqualTo(CacheEntryState.NotCached)
        assertThat((f.gateway.authStatus() as GatewayResult.Success).value.state)
            .isEqualTo(AuthFlowState.DISCONNECTED)
    }

    @Test
    fun logoutUnconfirmedSuccessAndLockedLogoutNeverClaimSuccessOrClearCaches() = runBlocking {
        val f = fixture()
        f.activateDestination()
        val record = f.uploadAndSeedRecord(id = "logout-unconfirmed", name = "Unconfirmed.jpg", bytes = "r".toByteArray())
        val vm = f.createViewModel()
        unlock(vm)
        awaitState(vm) { vm.state.value.confirmedBackups.size == 1 }
        vm.openRemoteViewer(record.id)
        awaitState(vm) { vm.state.value.remoteViewer != null }
        vm.requestRemoteViewerFetch()
        awaitState(vm) { vm.state.value.cacheStates[record.id] is CacheEntryState.Cached }

        vm.lockBackupGallery()
        // A locked logout callback must not clear the remote cache or call the gateway.
        val blockedId = vm.state.value.message?.id
        vm.logout()
        awaitLockedMessage(vm, blockedId)
        assertThat(f.gateway.logoutCallCount).isEqualTo(0)
        assertThat(f.thumbnailCacheClears).isEqualTo(0)
        assertThat(f.remoteMediaCache.usage().entryCount).isEqualTo(1)

        unlock(vm)
        awaitState(vm) { vm.state.value.cacheStates[record.id] is CacheEntryState.Cached }
        f.gateway.logoutCouldNotBeConfirmed = true
        vm.logout()
        awaitState(vm) {
            vm.state.value.gate.gateState == GateState.LOCKED &&
                vm.state.value.message?.text?.contains("could not be confirmed") == true
        }
        assertThat(vm.state.value.message!!.text).contains("Remote backups were not deleted")
        assertThat(f.gateway.logoutCallCount).isEqualTo(1)
        assertThat(f.thumbnailCacheClears).isEqualTo(1)
        assertThat(f.remoteMediaCache.usage().entryCount).isEqualTo(0)
        assertThat(f.remoteMediaCache.state.value[record.id]).isEqualTo(CacheEntryState.NotCached)
    }
}
