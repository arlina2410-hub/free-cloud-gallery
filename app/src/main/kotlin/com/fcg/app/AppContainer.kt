package com.fcg.app

import android.app.Activity
import android.content.Context
import android.os.Build
import android.util.Log
import coil3.SingletonImageLoader
import com.fcg.core.data.ArchiveReconstructionService
import com.fcg.core.data.ArchiveScanRepository
import com.fcg.core.data.AutoBackupIngestionService
import com.fcg.core.data.BackupCoordinator
import com.fcg.core.data.BackupOrchestrator
import com.fcg.core.data.BackupQueueRepository
import com.fcg.core.data.BackupRuleRepository
import com.fcg.core.data.DestinationRepository
import com.fcg.core.data.LocalMediaRepository
import com.fcg.core.data.RemoteBackupRepository
import com.fcg.core.data.RemoteMediaCache
import com.fcg.core.data.RemoteThumbnailCache
import com.fcg.core.data.RemoteDeleteService
import com.fcg.core.data.RestoreHistoryRepository
import com.fcg.core.database.FcgDatabase
import com.fcg.app.platform.AndroidShareService
import com.fcg.app.platform.BackupAuthController
import com.fcg.app.platform.BiometricPromptLocalAuthProvider
import com.fcg.app.platform.LocalDeleteCoordinator
import com.fcg.app.platform.UiPreferences
import com.fcg.core.media.AndroidLocalContentAccess
import com.fcg.core.media.AndroidLocalDeleteService
import com.fcg.core.media.AndroidMediaPermissionInspector
import com.fcg.core.media.AndroidPreviewThumbnailGenerator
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
import com.fcg.core.telegramapi.AuthUnavailableReason
import com.fcg.core.telegramapi.TelegramGateway
import com.fcg.core.telegramapi.UnconfiguredTelegramGateway
import com.fcg.core.telegramtdlib.TdlibCredentials
import com.fcg.core.telegramtdlib.TdlibStorageConfig
import com.fcg.core.telegramtdlib.TdlibTelegramGateway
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

/** Classification of the Telegram application credentials supplied at build time. */
internal sealed interface TelegramBuildCredentials {
    data object Missing : TelegramBuildCredentials
    data object Invalid : TelegramBuildCredentials
    data class Valid(val credentials: TdlibCredentials) : TelegramBuildCredentials
}

internal fun parseTelegramBuildCredentials(
    apiIdRaw: String?,
    apiHashRaw: String?,
): TelegramBuildCredentials {
    val apiId = apiIdRaw?.trim().orEmpty()
    val apiHash = apiHashRaw?.trim().orEmpty()
    if (apiId.isEmpty() && apiHash.isEmpty()) return TelegramBuildCredentials.Missing
    val credentials = TdlibCredentials.from(apiId, apiHash) ?: return TelegramBuildCredentials.Invalid
    return TelegramBuildCredentials.Valid(credentials)
}

/**
 * Manual dependency container for the Phase 1 composition root. It wires tested core modules and
 * selects the live TDLib gateway only when valid build-time Telegram application credentials are
 * present. Without them the app remains fail-closed and performs no network calls. Credential
 * parameters are injectable so unit tests do not depend on whether the ambient build configured
 * repository secrets.
 */
class AppContainer(
    context: Context,
    private val activityProvider: () -> Activity? = { null },
    telegramApiId: String = BuildConfig.TELEGRAM_API_ID,
    telegramApiHash: String = BuildConfig.TELEGRAM_API_HASH,
) {
    private val appContext = context.applicationContext

    val timeProvider: TimeProvider = TimeProvider { System.currentTimeMillis() }

    val database: FcgDatabase = FcgDatabase.builder(appContext).build()

    val keyProvider = AndroidKeystoreKeyProvider()

    val secretStore: AesGcmSecretStore by lazy {
        AesGcmSecretStore(
            keyProvider = keyProvider,
            backend = FileEncryptedBlobBackend(File(appContext.filesDir, "secure")),
        )
    }

    /**
     * Live Telegram gateway when the private build supplied valid application credentials;
     * otherwise the unconfigured fail-closed gateway with an honest build-time reason. The API
     * hash is an application identifier, not a user secret; the user's session and TDLib database
     * key are protected separately.
     */
    val logger = SafeLogger(AndroidLogSink, baseTag = "FCG")

    val gateway: TelegramGateway = createTelegramGateway(telegramApiId, telegramApiHash)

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

    val backupCoordinator = BackupCoordinator(
        contentAccess = localContentAccess,
        queueRepository = backupQueueRepository,
        localMediaRepository = localMediaRepository,
        destinationRepository = destinationRepository,
        backupRuleRepository = backupRuleRepository,
        timeProvider = timeProvider,
    )

    val previewThumbnailGenerator = AndroidPreviewThumbnailGenerator()

    val backupOrchestrator = BackupOrchestrator(
        database = database,
        gateway = gateway,
        contentAccess = localContentAccess,
        deviceConditions = deviceConditions,
        timeProvider = timeProvider,
        queueRepository = backupQueueRepository,
        logger = logger,
        previewThumbnailGenerator = previewThumbnailGenerator,
    )

    val queueWorkRunner: QueueWorkRunner = OrchestratorQueueWorkRunner(
        orchestrator = backupOrchestrator,
        queueRepository = backupQueueRepository,
        timeProvider = timeProvider,
    )

    val archiveReconstructionService = ArchiveReconstructionService(database, gateway, timeProvider)
    val archiveScanRepository = ArchiveScanRepository(database)
    val remoteDeleteService = RemoteDeleteService(database, gateway, timeProvider)

    /**
     * Bounded app-private on-demand cache for confirmed remote originals (A3/OD-17 defaults).
     * Clearing or evicting this cache never deletes remote backups, local catalogue rows or
     * MediaStore-restored files.
     */
    val remoteMediaCache = RemoteMediaCache(
        gateway = gateway,
        directory = File(appContext.cacheDir, "remote-media-cache"),
        timeProvider = timeProvider,
    )

    /**
     * Bounded app-private cache for small Telegram preview thumbnails. It is derived only from
     * provider thumbnails/minithumbnails and never from full originals. Orphaned/corrupt entries
     * are cleaned on startup; clearing evicts only cached preview files.
     */
    val remoteThumbnailCache = RemoteThumbnailCache(
        gateway = gateway,
        directory = File(appContext.cacheDir, "remote-thumbnail-cache"),
        timeProvider = timeProvider,
    ).also { it.cleanup() }

    val autoBackupIngestionService = AutoBackupIngestionService(
        localMediaRepository = localMediaRepository,
        backupRuleRepository = backupRuleRepository,
        destinationRepository = destinationRepository,
        backupCoordinator = backupCoordinator,
        timeProvider = timeProvider,
    )

    /** Platform strong-biometric/device-credential provider; fails closed without a host Activity. */
    val localAuthProvider: LocalAuthProvider = BiometricPromptLocalAuthProvider(activityProvider)

    val backupGalleryAuthGate = BackupGalleryAuthGate(
        provider = localAuthProvider,
        timeProvider = timeProvider,
    )

    val backupAuthController = BackupAuthController(
        gate = backupGalleryAuthGate,
        timeProvider = timeProvider,
    )

    val uiPreferences = UiPreferences(appContext)

    /**
     * Clears only FCG's bounded Coil thumbnail/image caches (memory and disk). Used on logout as
     * part of the fail-closed protected-state lifecycle; never touches local media or remote data.
     */
    fun clearThumbnailCaches() {
        try {
            remoteThumbnailCache.clear()
        } catch (_: Exception) {
            // Continue clearing the image loader caches even if cache file deletion fails.
        }
        val loader = SingletonImageLoader.get(appContext)
        loader.memoryCache?.clear()
        loader.diskCache?.clear()
    }

    val localDeleteService = AndroidLocalDeleteService(appContext)

    val localDeleteCoordinator = LocalDeleteCoordinator(
        repository = localMediaRepository,
        deleteService = localDeleteService,
    )

    val shareService = AndroidShareService(appContext)

    /**
     * Lazy because WorkManager initialization reads FcgApplication.workManagerConfiguration, which
     * depends on this container; creating the scheduler eagerly would re-enter WorkManager setup.
     */
    val backupWorkScheduler: BackupWorkScheduler by lazy {
        BackupWorkScheduler(appContext)
    }

    private fun createTelegramGateway(
        apiIdRaw: String?,
        apiHashRaw: String?,
    ): TelegramGateway {
        val credentials = when (val parsed = parseTelegramBuildCredentials(apiIdRaw, apiHashRaw)) {
            TelegramBuildCredentials.Missing -> return UnconfiguredTelegramGateway(
                unavailableDetail = MISSING_TELEGRAM_CREDENTIALS_DETAIL,
                unavailableReason = AuthUnavailableReason.NOT_CONFIGURED,
            )
            TelegramBuildCredentials.Invalid -> return UnconfiguredTelegramGateway(
                unavailableDetail = INVALID_TELEGRAM_CREDENTIALS_DETAIL,
                unavailableReason = AuthUnavailableReason.INVALID_CONFIGURATION,
            )
            is TelegramBuildCredentials.Valid -> parsed.credentials
        }
        val root = File(appContext.filesDir, "telegram-tdlib")
        val storage = TdlibStorageConfig(
            databaseDirectory = File(root, "database"),
            filesDirectory = File(root, "files"),
            stagingDirectory = File(appContext.cacheDir, "telegram-upload-staging"),
            systemVersion = "Android ${Build.VERSION.RELEASE}",
        )
        return TdlibTelegramGateway(credentials, storage, secretStore, logger)
    }

    private companion object {
        const val MISSING_TELEGRAM_CREDENTIALS_DETAIL =
            "This build was compiled without Telegram API credentials " +
                "(FCG_TELEGRAM_API_ID and FCG_TELEGRAM_API_HASH). " +
                "Telegram backup is unavailable and no network request was made."
        const val INVALID_TELEGRAM_CREDENTIALS_DETAIL =
            "This build contains invalid Telegram API credentials " +
                "(FCG_TELEGRAM_API_ID and FCG_TELEGRAM_API_HASH). " +
                "Telegram backup is unavailable and no network request was made."
    }
}
