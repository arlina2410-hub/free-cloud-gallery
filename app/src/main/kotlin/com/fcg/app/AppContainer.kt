package com.fcg.app

import android.content.Context
import android.util.Log
import com.fcg.core.data.ArchiveReconstructionService
import com.fcg.core.data.BackupCoordinator
import com.fcg.core.data.BackupOrchestrator
import com.fcg.core.data.BackupQueueRepository
import com.fcg.core.data.BackupRuleRepository
import com.fcg.core.data.DestinationRepository
import com.fcg.core.data.LocalMediaRepository
import com.fcg.core.data.RemoteBackupRepository
import com.fcg.core.data.RemoteDeleteService
import com.fcg.core.data.RestoreHistoryRepository
import com.fcg.core.database.FcgDatabase
import com.fcg.core.media.AndroidLocalContentAccess
import com.fcg.core.media.AndroidMediaPermissionInspector
import com.fcg.core.media.MediaStoreLocalMediaSource
import com.fcg.core.model.DeviceConditions
import com.fcg.core.model.LocalContentAccess
import com.fcg.core.model.LocalMediaSource
import com.fcg.core.model.TimeProvider
import com.fcg.core.security.AesGcmSecretStore
import com.fcg.core.security.BackupGalleryAuthGate
import com.fcg.core.security.LocalAuthProvider
import com.fcg.core.security.LogLevel
import com.fcg.core.security.LogSink
import com.fcg.core.security.SafeLogger
import com.fcg.core.telegramapi.TelegramGateway
import com.fcg.core.telegramapi.UnconfiguredTelegramGateway
import com.fcg.core.work.AndroidDeviceConditions
import com.fcg.core.work.BackupWorkScheduler
import com.fcg.core.work.OrchestratorQueueWorkRunner
import com.fcg.core.work.QueueWorkRunner
import java.io.File

private object AndroidLogSink : LogSink {
    override fun write(level: LogLevel, tag: String, message: String) {
        when (level) {
            LogLevel.INFO -> Log.i(tag, message)
            LogLevel.WARN -> Log.w(tag, message)
            LogLevel.ERROR -> Log.e(tag, message)
        }
    }
}

/**
 * Manual dependency container for the Phase 1 composition root. It wires tested core modules and
 * keeps all live Telegram behavior behind the unconfigured, fail-closed gateway until OD-01/OD-02
 * are resolved by the owner.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val timeProvider: TimeProvider = TimeProvider { System.currentTimeMillis() }

    val database: FcgDatabase = FcgDatabase.builder(appContext).build()

    /** Production-safe placeholder: no network calls, credentials or Telegram assumptions. */
    val gateway: TelegramGateway = UnconfiguredTelegramGateway()

    val mediaPermissionInspector = AndroidMediaPermissionInspector(appContext)

    val mediaStoreSource: LocalMediaSource = MediaStoreLocalMediaSource(
        context = appContext,
        permissionInspector = mediaPermissionInspector,
        timeProvider = timeProvider,
    )

    val localContentAccess: LocalContentAccess = AndroidLocalContentAccess(appContext).also {
        it.cleanupOrphanedStagingFiles()
    }

    val deviceConditions: DeviceConditions = AndroidDeviceConditions(appContext)

    val localMediaRepository = LocalMediaRepository(database, timeProvider)
    val destinationRepository = DestinationRepository(database, gateway, timeProvider)
    val backupRuleRepository = BackupRuleRepository(database, timeProvider)
    val remoteBackupRepository = RemoteBackupRepository(database, timeProvider)
    val backupQueueRepository = BackupQueueRepository(database, timeProvider)
    val restoreHistoryRepository = RestoreHistoryRepository(database)

    val logger = SafeLogger(AndroidLogSink, baseTag = "FCG")

    val backupCoordinator = BackupCoordinator(
        contentAccess = localContentAccess,
        queueRepository = backupQueueRepository,
        localMediaRepository = localMediaRepository,
        destinationRepository = destinationRepository,
        backupRuleRepository = backupRuleRepository,
        timeProvider = timeProvider,
    )

    val backupOrchestrator = BackupOrchestrator(
        database = database,
        gateway = gateway,
        contentAccess = localContentAccess,
        deviceConditions = deviceConditions,
        timeProvider = timeProvider,
        queueRepository = backupQueueRepository,
        logger = logger,
    )

    val queueWorkRunner: QueueWorkRunner = OrchestratorQueueWorkRunner(
        orchestrator = backupOrchestrator,
        queueRepository = backupQueueRepository,
        timeProvider = timeProvider,
    )

    val archiveReconstructionService = ArchiveReconstructionService(database, gateway, timeProvider)
    val remoteDeleteService = RemoteDeleteService(database, gateway, timeProvider)

    val localAuthProvider: LocalAuthProvider = FailClosedLocalAuthProvider()

    val backupGalleryAuthGate = BackupGalleryAuthGate(
        provider = localAuthProvider,
        timeProvider = timeProvider,
    )

    val keyProvider = AndroidKeystoreKeyProvider()

    val secretStore: AesGcmSecretStore by lazy {
        AesGcmSecretStore(
            keyProvider = keyProvider,
            backend = FileEncryptedBlobBackend(File(appContext.filesDir, "secure")),
        )
    }

    /**
     * Lazy because WorkManager initialization reads FcgApplication.workManagerConfiguration, which
     * depends on this container; creating the scheduler eagerly would re-enter WorkManager setup.
     */
    val backupWorkScheduler: BackupWorkScheduler by lazy {
        BackupWorkScheduler(appContext)
    }
}
