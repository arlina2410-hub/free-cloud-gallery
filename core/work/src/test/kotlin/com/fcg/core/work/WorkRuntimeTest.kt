package com.fcg.core.work

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import android.os.BatteryManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.fcg.core.database.FcgDatabase
import com.fcg.core.database.toEntity
import com.fcg.core.data.BackupOrchestrator
import com.fcg.core.data.BackupQueueRepository
import com.fcg.core.model.DestinationId
import com.fcg.core.model.DeviceConditions
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.LocalContentAccess
import com.fcg.core.model.LocalContentDescriptor
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.NetworkState
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.RestoreWriteRequest
import com.fcg.core.model.RestoreWriteResult
import com.fcg.core.model.TimeProvider
import com.fcg.core.model.TransferStagingFile
import com.fcg.core.model.WorkItem
import com.fcg.core.model.WorkItemId
import com.fcg.core.model.WorkOperation
import com.fcg.core.model.WorkProvenance
import com.fcg.core.model.WorkState
import com.fcg.core.telegramapi.UnconfiguredTelegramGateway
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import java.io.InputStream
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WorkRuntimeTest {
    private lateinit var context: Context
    private val databases = mutableListOf<FcgDatabase>()

    private class RecordingRunner(
        var outcome: PumpOutcome = PumpOutcome(0, 0, null),
        var failure: Exception? = null,
    ) : QueueWorkRunner {
        var lastMaxTransfers: Int? = null
        var calls: Int = 0
            private set

        override suspend fun run(maxTransfers: Int): PumpOutcome {
            calls++
            lastMaxTransfers = maxTransfers
            failure?.let { throw it }
            return outcome
        }
    }

    private fun initWorkManager(runner: QueueWorkRunner = RecordingRunner()): WorkManager {
        val config = Configuration.Builder()
            .setWorkerFactory(QueuePumpWorkerFactory(runner))
            .setExecutor(SynchronousExecutor())
            .setTaskExecutor(SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        return WorkManager.getInstance(context)
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        databases.forEach { it.close() }
        databases.clear()
    }

    @Test
    fun queuePumpWorkerRunsBoundedPumpAndSchedulesNextWakeup() = runTest {
        val workManager = initWorkManager()
        val runner = RecordingRunner(PumpOutcome(recoveredLeases = 2, attemptedTransfers = 3, nextWakeupDelayMillis = 5_000))
        val factory = QueuePumpWorkerFactory(runner)
        val worker = TestListenableWorkerBuilder<QueuePumpWorker>(context)
            .setWorkerFactory(factory)
            .setInputData(QueuePumpWorker.inputData(7))
            .build()
        val result = worker.doWork()
        assertThat(result).isInstanceOf(ListenableWorker.Result.Success::class.java)
        val success = result as ListenableWorker.Result.Success
        assertThat(success.outputData.getInt(QueuePumpWorker.KEY_RECOVERED_LEASES, -1)).isEqualTo(2)
        assertThat(success.outputData.getInt(QueuePumpWorker.KEY_ATTEMPTED_TRANSFERS, -1)).isEqualTo(3)
        assertThat(runner.calls).isEqualTo(1)
        assertThat(runner.lastMaxTransfers).isEqualTo(7)

        val wakeups = workManager.getWorkInfosForUniqueWork(BackupWorkScheduler.UNIQUE_WAKEUP_WORK)
            .get(5, TimeUnit.SECONDS)
        assertThat(wakeups).hasSize(1)
        assertThat(wakeups.single().tags).contains(BackupWorkScheduler.TAG_QUEUE_WAKEUP)
        assertThat(wakeups.single().state).isEqualTo(androidx.work.WorkInfo.State.ENQUEUED)
    }

    @Test
    fun queuePumpWorkerCancelsWakeupWhenNoFurtherWorkIsNeeded() = runTest {
        val workManager = initWorkManager()
        val runner = RecordingRunner(PumpOutcome(0, 1, nextWakeupDelayMillis = null))
        val worker = TestListenableWorkerBuilder<QueuePumpWorker>(context)
            .setWorkerFactory(QueuePumpWorkerFactory(runner))
            .build()
        val result = worker.doWork()
        assertThat(result).isInstanceOf(ListenableWorker.Result.Success::class.java)
        assertThat(runner.lastMaxTransfers).isEqualTo(QueuePumpWorker.DEFAULT_MAX_TRANSFERS)
        val wakeups = workManager.getWorkInfosForUniqueWork(BackupWorkScheduler.UNIQUE_WAKEUP_WORK)
            .get(5, TimeUnit.SECONDS)
        assertThat(wakeups).isEmpty()
    }

    @Test
    fun queuePumpWorkerRetriesInfrastructureFailureUpToLimit() = runTest {
        initWorkManager()
        val failingRunner = RecordingRunner(failure = IllegalStateException("simulated infra failure"))
        val retryWorker = TestListenableWorkerBuilder<QueuePumpWorker>(context)
            .setWorkerFactory(QueuePumpWorkerFactory(failingRunner))
            .setRunAttemptCount(1)
            .build()
        assertThat(retryWorker.doWork()).isInstanceOf(ListenableWorker.Result.Retry::class.java)

        val exhaustedWorker = TestListenableWorkerBuilder<QueuePumpWorker>(context)
            .setWorkerFactory(QueuePumpWorkerFactory(failingRunner))
            .setRunAttemptCount(QueuePumpWorker.MAX_INFRASTRUCTURE_RETRIES + 1)
            .build()
        assertThat(exhaustedWorker.doWork()).isInstanceOf(ListenableWorker.Result.Failure::class.java)
    }

    @Test
    fun schedulerEnqueuesImmediateAndDelayedUniqueWork() {
        val workManager = initWorkManager()
        val scheduler = BackupWorkScheduler(context, workManager)
        scheduler.requestImmediatePump(maxTransfers = 6)
        val immediate = workManager.getWorkInfosForUniqueWork(BackupWorkScheduler.UNIQUE_IMMEDIATE_WORK)
            .get(5, TimeUnit.SECONDS)
        assertThat(immediate).hasSize(1)
        assertThat(immediate.single().tags).contains(BackupWorkScheduler.TAG_QUEUE_PUMP)
        // The test WorkManager uses a synchronous executor, so the pump completes immediately.
        assertThat(immediate.single().state).isEqualTo(androidx.work.WorkInfo.State.SUCCEEDED)

        scheduler.requestImmediatePump(maxTransfers = 6)
        val afterSecondKick = workManager.getWorkInfosForUniqueWork(BackupWorkScheduler.UNIQUE_IMMEDIATE_WORK)
            .get(5, TimeUnit.SECONDS)
        assertThat(afterSecondKick).hasSize(2)
        assertThat(afterSecondKick.all { it.state == androidx.work.WorkInfo.State.SUCCEEDED }).isTrue()

        scheduler.scheduleWakeup(5_000)
        val wakeup = workManager.getWorkInfosForUniqueWork(BackupWorkScheduler.UNIQUE_WAKEUP_WORK)
            .get(5, TimeUnit.SECONDS)
        assertThat(wakeup).hasSize(1)
        assertThat(wakeup.single().tags).contains(BackupWorkScheduler.TAG_QUEUE_WAKEUP)
        assertThat(wakeup.single().state).isEqualTo(androidx.work.WorkInfo.State.ENQUEUED)

        scheduler.cancelWakeup()
        val cancelled = workManager.getWorkInfosForUniqueWork(BackupWorkScheduler.UNIQUE_WAKEUP_WORK)
            .get(5, TimeUnit.SECONDS)
        assertThat(cancelled.single().state).isEqualTo(androidx.work.WorkInfo.State.CANCELLED)
    }

    @Test
    fun androidDeviceConditionsReadsConnectivityAndCharging() {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val shadowCm = Shadows.shadowOf(cm)
        val conditions = AndroidDeviceConditions(context, cm)
        val battery = context.getSystemService(BatteryManager::class.java)
        val shadowBattery = Shadows.shadowOf(battery)
        shadowBattery.setIsCharging(true)
        assertThat(conditions.isCharging()).isTrue()
        shadowBattery.setIsCharging(false)
        assertThat(conditions.isCharging()).isFalse()

        val wifiInfo = ShadowNetworkInfo.newInstance(
            NetworkInfo.DetailedState.CONNECTED,
            ConnectivityManager.TYPE_WIFI,
            0,
            true,
            true,
        )
        shadowCm.setActiveNetworkInfo(wifiInfo)
        val network = cm.activeNetwork
        assertThat(network).isNotNull()
        val unmeteredCaps = ShadowNetworkCapabilities.newInstance().let { caps ->
            Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            caps
        }
        shadowCm.setNetworkCapabilities(network!!, unmeteredCaps)
        assertThat(conditions.networkState()).isEqualTo(NetworkState.UNMETERED)

        val meteredCaps = ShadowNetworkCapabilities.newInstance().let { caps ->
            Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            caps
        }
        shadowCm.setNetworkCapabilities(network, meteredCaps)
        assertThat(conditions.networkState()).isEqualTo(NetworkState.METERED)

        val noInternetCaps = ShadowNetworkCapabilities.newInstance()
        shadowCm.setNetworkCapabilities(network, noInternetCaps)
        assertThat(conditions.networkState()).isEqualTo(NetworkState.OFFLINE)

        shadowCm.setActiveNetworkInfo(null)
        assertThat(conditions.networkState()).isEqualTo(NetworkState.OFFLINE)

        val fullBattery = AndroidDeviceConditions(
            context,
            cm,
            batteryStatusProvider = { BatteryManager.BATTERY_STATUS_FULL },
        )
        assertThat(fullBattery.isCharging()).isTrue()
        val unknownBattery = AndroidDeviceConditions(
            context,
            cm,
            batteryStatusProvider = { null },
        )
        assertThat(unknownBattery.isCharging()).isFalse()
    }

    @Test
    fun orchestratorQueueRunnerReportsWaitingConstraintsAndRetryDelays() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, FcgDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        databases += db
        var now = 1_700_000_000_000L
        val clock = TimeProvider { now }
        val queueRepository = BackupQueueRepository(db, clock)
        val conditions = MutableWorkConditions(network = NetworkState.OFFLINE)
        val orchestrator = BackupOrchestrator(
            database = db,
            gateway = UnconfiguredTelegramGateway(),
            contentAccess = UnusedLocalContentAccess(),
            deviceConditions = conditions,
            timeProvider = clock,
            queueRepository = queueRepository,
        )
        val runner = OrchestratorQueueWorkRunner(
            orchestrator = orchestrator,
            queueRepository = queueRepository,
            timeProvider = clock,
            constraintsFallbackDelayMillis = 900_000,
        )
        val waitingConstraints = uploadWork("w-constraints", "key-constraints", WorkState.QUEUED, now)
        db.workDao().insertIgnore(waitingConstraints.toEntity())

        val first = runner.run(4)
        assertThat(first.attemptedTransfers).isEqualTo(0)
        assertThat(first.nextWakeupDelayMillis).isEqualTo(900_000)
        assertThat(queueRepository.getById(waitingConstraints.id)!!.state)
            .isEqualTo(WorkState.WAITING_CONSTRAINTS)
        assertThat(queueRepository.getById(waitingConstraints.id)!!.lastErrorCategory)
            .isEqualTo(ErrorCategory.NETWORK_UNAVAILABLE)

        val retryWork = uploadWork(
            id = "w-retry",
            key = "key-retry",
            state = WorkState.RETRY_WAIT,
            now = now,
        ).copy(
            operation = WorkOperation.UPLOAD,
            attemptCount = 0,
            lastErrorCategory = ErrorCategory.TRANSIENT_SERVICE,
            nextAttemptAtMillis = now + 30_000,
        )
        db.workDao().insertIgnore(retryWork.toEntity())
        val second = runner.run(4)
        assertThat(second.nextWakeupDelayMillis).isEqualTo(30_000)

        queueRepository.pauseAll(now)
        val paused = runner.run(4)
        assertThat(paused.nextWakeupDelayMillis).isNull()

        queueRepository.resumeAll(now)
        val pausedAllCheck = queueRepository.isPaused()
        assertThat(pausedAllCheck).isFalse()
    }

    @Test
    fun orchestratorQueueRunnerReturnsNoWakeupForAuthRequiredItems() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, FcgDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        databases += db
        val now = 1_700_000_000_000L
        val clock = TimeProvider { now }
        val queueRepository = BackupQueueRepository(db, clock)
        val conditions = MutableWorkConditions(network = NetworkState.UNMETERED, charging = true)
        val orchestrator = BackupOrchestrator(
            database = db,
            gateway = UnconfiguredTelegramGateway(),
            contentAccess = UnusedLocalContentAccess(),
            deviceConditions = conditions,
            timeProvider = clock,
            queueRepository = queueRepository,
        )
        val runner = OrchestratorQueueWorkRunner(orchestrator, queueRepository, clock, 900_000)
        val work = uploadWork("w-auth", "key-auth", WorkState.QUEUED, now)
        db.workDao().insertIgnore(work.toEntity())
        val outcome = runner.run(4)
        assertThat(outcome.attemptedTransfers).isEqualTo(0)
        assertThat(outcome.nextWakeupDelayMillis).isNull()
        val stored = queueRepository.getById(work.id)!!
        assertThat(stored.state).isEqualTo(WorkState.AUTH_REQUIRED)
        assertThat(stored.lastErrorCategory).isEqualTo(ErrorCategory.AUTH_REQUIRED)
    }

    private fun uploadWork(
        id: String,
        key: String,
        state: WorkState,
        now: Long,
    ): WorkItem = WorkItem(
        id = WorkItemId(id),
        operation = WorkOperation.UPLOAD,
        provenance = WorkProvenance.MANUAL,
        localMediaId = LocalMediaId("local-$id"),
        newRemoteBackupId = RemoteBackupId("backup-$id"),
        destinationId = DestinationId("dest-1"),
        state = state,
        idempotencyKey = key,
        clientToken = "token-$key",
        createdAtMillis = now,
        updatedAtMillis = now,
    )

    private class MutableWorkConditions(
        var network: NetworkState,
        var charging: Boolean = true,
    ) : DeviceConditions {
        override fun networkState(): NetworkState = network
        override fun isCharging(): Boolean = charging
    }

    private class UnusedLocalContentAccess : LocalContentAccess {
        override suspend fun descriptor(item: LocalMediaItem): LocalContentDescriptor? = null
        override suspend fun openStream(item: LocalMediaItem): InputStream? = null
        override suspend fun availableStorageBytes(): Long? = null
        override suspend fun createTransferStagingFile(): TransferStagingFile =
            throw UnsupportedOperationException("Not used in this test")
        override suspend fun writeRestoredFile(request: RestoreWriteRequest): RestoreWriteResult =
            RestoreWriteResult.Failed(ErrorCategory.UNKNOWN_REDACTED, "Not used in this test")
    }
}
