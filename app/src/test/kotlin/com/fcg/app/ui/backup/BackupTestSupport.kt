package com.fcg.app.ui.backup

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.test.core.app.ApplicationProvider
import com.fcg.app.MutableClock
import com.fcg.app.openTestDatabase
import com.fcg.app.testItem
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.core.data.ArchiveReconstructionService
import com.fcg.core.data.ArchiveScanRepository
import com.fcg.core.data.AutoBackupIngestionService
import com.fcg.core.data.BackupCoordinator
import com.fcg.core.data.BackupQueueRepository
import com.fcg.core.data.BackupRuleRepository
import com.fcg.core.data.DestinationRepository
import com.fcg.core.data.LocalMediaRepository
import com.fcg.core.data.RemoteBackupRepository
import com.fcg.core.data.RemoteMediaCache
import com.fcg.core.data.RestoreHistoryRepository
import com.fcg.core.database.FcgDatabase
import com.fcg.core.database.toEntity
import com.fcg.core.model.BackupDestination
import com.fcg.core.model.DestinationAvailability
import com.fcg.core.model.DeviceConditions
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.IntegrityEvidence
import com.fcg.core.model.IntegrityLevel
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalContentAccess
import com.fcg.core.model.LocalContentDescriptor
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.LocalMediaSource
import com.fcg.core.model.LocalSourceKind
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.MediaDiscoveryResult
import com.fcg.core.model.MediaPermissionSnapshot
import com.fcg.core.model.MediaPermissionState
import com.fcg.core.model.NetworkState
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.RemoteBackupRecord
import com.fcg.core.model.RemoteBackupStatus
import com.fcg.core.model.RemoteReference
import com.fcg.core.model.RestoreWriteRequest
import com.fcg.core.model.RestoreWriteResult
import com.fcg.core.model.Sha256
import com.fcg.core.model.TransferStagingFile
import com.fcg.core.security.AuthAttemptResult
import com.fcg.core.security.AuthGateConfig
import com.fcg.core.security.BackupGalleryAuthGate
import com.fcg.core.security.LocalAuthProvider
import com.fcg.core.telegramapi.ContentStreamProvider
import com.fcg.core.telegramapi.GatewayError
import com.fcg.core.telegramapi.GatewayResult
import com.fcg.core.telegramapi.InMemoryTelegramGateway
import com.fcg.core.telegramapi.RemoteUploadRequest
import com.fcg.core.telegramapi.TelegramGateway
import com.fcg.app.platform.BackupAuthController
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import kotlinx.coroutines.runBlocking

class BackupTestContentAccess : LocalContentAccess {
    private data class LocalFile(val item: LocalMediaItem, val bytes: ByteArray, var present: Boolean = true)

    private val files = LinkedHashMap<String, LocalFile>()
    val restoredFiles = LinkedHashMap<String, ByteArray>()
    var availableStorageBytes: Long? = 1_000_000_000L
    var forceWriteConflict: Boolean = false
    var openStreamCalls: Int = 0

    fun add(item: LocalMediaItem, bytes: ByteArray) {
        files[item.id.value] = LocalFile(item, bytes)
    }

    fun markMissing(id: String) {
        files[id]?.present = false
    }

    override suspend fun descriptor(item: LocalMediaItem): LocalContentDescriptor? {
        val file = files[item.id.value] ?: return null
        if (!file.present) return null
        return LocalContentDescriptor(file.bytes.size.toLong(), item.dateModifiedMillis)
    }

    override suspend fun openStream(item: LocalMediaItem): InputStream? {
        openStreamCalls++
        val file = files[item.id.value] ?: return null
        if (!file.present) return null
        return ByteArrayInputStream(file.bytes)
    }

    override suspend fun availableStorageBytes(): Long? = availableStorageBytes

    override suspend fun createTransferStagingFile(): TransferStagingFile {
        val dir = File(System.getProperty("java.io.tmpdir"), "fcg-backup-vm-tests").apply { mkdirs() }
        val file = File.createTempFile("staging-", ".tmp", dir)
        return TransferStagingFile(
            outputStream = FileOutputStream(file),
            inputStreamFactory = { FileInputStream(file) },
            cleanup = { file.delete() },
        )
    }

    override suspend fun writeRestoredFile(request: RestoreWriteRequest): RestoreWriteResult {
        if (forceWriteConflict) return RestoreWriteResult.Conflict(request.originalDisplayName)
        val bytes = request.content.use { it.readBytes() }
        if (bytes.size.toLong() != request.expectedSizeBytes) {
            return RestoreWriteResult.Failed(ErrorCategory.INTEGRITY_MISMATCH, "Restored size mismatch")
        }
        val sha = Sha256.hex(bytes)
        if (request.expectedSha256 != null && !request.expectedSha256.equals(sha, ignoreCase = true)) {
            return RestoreWriteResult.Failed(ErrorCategory.INTEGRITY_MISMATCH, "Restored hash mismatch")
        }
        val displayName = request.originalDisplayName
        if (!request.explicitDuplicateRequested && displayName in restoredFiles) {
            return RestoreWriteResult.Conflict(displayName)
        }
        restoredFiles[displayName] = bytes
        return RestoreWriteResult.Written(
            localItem = testItem(
                id = "restored-${restoredFiles.size}",
                name = displayName,
                mime = request.mimeType,
                size = bytes.size.toLong(),
            ),
            targetIdentity = request.targetLocationRef,
        )
    }
}

class BackupViewModelFixture(
    initiallyConnected: Boolean = true,
    expectedCode: String? = null,
    expectedPassword: String? = null,
    private val authConfig: AuthGateConfig = AuthGateConfig(),
    maxCacheBytes: Long = 2L * 1024L * 1024L,
    private val canDelete: Boolean = true,
    initialDestinations: List<BackupDestination>? = null,
) {
    val clock = MutableClock(1_700_000_000_000L)
    var authAttempt: AuthAttemptResult = AuthAttemptResult.Success
    var authProviderCalls = 0
    val authProvider = LocalAuthProvider {
        authProviderCalls++
        authAttempt
    }
    val authGate = BackupGalleryAuthGate(
        provider = authProvider,
        timeProvider = clock,
        config = authConfig,
    )
    val authController = BackupAuthController(
        gate = authGate,
        timeProvider = clock,
        idleTimeoutMillis = authConfig.idleTimeoutMillis,
    )

    val destination: BackupDestination = backupTestDestination(canDelete = canDelete)
    val gateway = InMemoryTelegramGateway(
        destinations = initialDestinations ?: listOf(destination),
        timeProvider = clock,
        expectedCode = expectedCode,
        expectedPassword = expectedPassword,
        initiallyConnected = initiallyConnected,
    )
    val content = BackupTestContentAccess()
    val database: FcgDatabase = openTestDatabase()
    val localMediaRepository = LocalMediaRepository(database, clock)
    val destinationRepository = DestinationRepository(database, gateway, clock)
    val backupRuleRepository = BackupRuleRepository(database, clock)
    val remoteBackupRepository = RemoteBackupRepository(database, clock)
    val queueRepository = BackupQueueRepository(database, clock)
    val restoreHistoryRepository = RestoreHistoryRepository(database)
    val archiveScanRepository = ArchiveScanRepository(database)
    val archiveReconstructionService = ArchiveReconstructionService(database, gateway, clock)
    val backupCoordinator = BackupCoordinator(
        contentAccess = content,
        queueRepository = queueRepository,
        localMediaRepository = localMediaRepository,
        destinationRepository = destinationRepository,
        backupRuleRepository = backupRuleRepository,
        timeProvider = clock,
    )
    val cacheDir: File = run {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val base = File(context.cacheDir, "backup-vm-tests")
        base.mkdirs()
        File(base, "cache-${System.nanoTime()}").apply { mkdirs() }
    }
    val remoteMediaCache = RemoteMediaCache(gateway, cacheDir, clock, maxCacheBytes)
    val autoBackupIngestionService = AutoBackupIngestionService(
        localMediaRepository = localMediaRepository,
        backupRuleRepository = backupRuleRepository,
        destinationRepository = destinationRepository,
        backupCoordinator = backupCoordinator,
        timeProvider = clock,
    )
    var schedulerKicks = 0
    var thumbnailCacheClears = 0
    private val owner = object : ViewModelStoreOwner {
        override val viewModelStore: ViewModelStore = ViewModelStore()
    }

    @Suppress("UNCHECKED_CAST")
    fun createViewModel(gatewayOverride: TelegramGateway = gateway): BackupViewModel = ViewModelProvider(
        owner,
        object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T = BackupViewModel(
                gateway = gatewayOverride,
                destinationRepository = destinationRepository,
                ruleRepository = backupRuleRepository,
                remoteBackupRepository = remoteBackupRepository,
                localMediaRepository = localMediaRepository,
                queueRepository = queueRepository,
                restoreHistoryRepository = restoreHistoryRepository,
                archiveReconstructionService = archiveReconstructionService,
                archiveScanRepository = archiveScanRepository,
                autoBackupIngestionService = autoBackupIngestionService,
                remoteMediaCache = remoteMediaCache,
                backupCoordinator = backupCoordinator,
                localContentAccess = content,
                authController = authController,
                schedulerKick = { schedulerKicks++ },
                clearThumbnailCaches = { thumbnailCacheClears++ },
            ) as T
        },
    )[BackupViewModel::class.java]

    fun close() {
        try {
            // Cancel viewModelScope collectors before closing the database (and always reset the
            // rest of the fixture even if clearing a ViewModel throws).
            owner.viewModelStore.clear()
        } finally {
            try {
                database.close()
            } finally {
                cacheDir.deleteRecursively()
            }
        }
    }

    fun localItem(
        id: String,
        name: String = "$id.jpg",
        mime: String = "image/jpeg",
        bytes: ByteArray = "bytes-$id".toByteArray(),
        hidden: Boolean = false,
        folderId: String? = "folder-camera",
        folderName: String? = "Camera",
        capture: Long? = 1_699_999_000_000L,
        access: LocalAccessState = LocalAccessState.ACCESSIBLE,
    ): Pair<LocalMediaItem, ByteArray> {
        val item = testItem(
            id = id,
            name = name,
            mime = mime,
            contentUri = "content://media/external/images/media/$id",
            capture = capture,
            modified = (capture ?: clock.now) - 1_000L,
            folderId = folderId,
            folderName = folderName,
            size = bytes.size.toLong(),
            hidden = hidden,
            access = access,
        )
        return item to bytes
    }

    suspend fun seedLocal(vararg entries: Pair<LocalMediaItem, ByteArray>) {
        val items = entries.map { it.first }
        if (items.isNotEmpty()) {
            localMediaRepository.applyDiscovery(
                sourceKind = LocalSourceKind.MEDIASTORE,
                result = MediaDiscoveryResult(
                    permission = MediaPermissionSnapshot(
                        state = MediaPermissionState.FULL,
                        availableCategories = MediaCategory.entries.toSet(),
                        observedAtMillis = clock.now,
                    ),
                    items = items,
                ),
                fullScan = true,
                nowMillis = clock.now,
            )
        }
        entries.forEach { (item, bytes) ->
            content.add(item, bytes)
        }
    }

    suspend fun activateDestination(id: com.fcg.core.model.DestinationId = destination.id): BackupDestination {
        val refreshed = destinationRepository.refreshFromGateway()
        check(refreshed is GatewayResult.Success) { "gateway refresh failed: $refreshed" }
        val validation = destinationRepository.selectActiveDestination(id)
        check(validation.selectable) { "destination not selectable: ${validation.reason}" }
        return destinationRepository.getById(id)!!
    }

    suspend fun saveRule(
        id: String = "rule-1",
        name: String = "Camera photos",
        enabled: Boolean = true,
        userConfirmed: Boolean = enabled,
        includeExisting: Boolean = false,
        includeHidden: Boolean = false,
        categories: Set<MediaCategory> = setOf(MediaCategory.PHOTO),
        networkPolicy: com.fcg.core.model.NetworkPolicy = com.fcg.core.model.NetworkPolicy.WIFI_ONLY,
        chargingOnly: Boolean = false,
    ): com.fcg.core.model.BackupRule {
        val rule = sampleRule(
            id = id,
            name = name,
            enabled = enabled,
            confirmed = enabled,
            includeExisting = includeExisting,
            includeHidden = includeHidden,
            categories = categories,
            networkPolicy = networkPolicy,
            chargingOnly = chargingOnly,
            now = clock.now,
        )
        return backupRuleRepository.saveRule(rule, userConfirmedEnable = userConfirmed)
    }

    suspend fun seedRecord(
        id: String,
        localId: String? = null,
        name: String = "$id.jpg",
        mime: String? = "image/jpeg",
        size: Long = 100L,
        sha: String? = "a".repeat(64),
        status: RemoteBackupStatus = RemoteBackupStatus.CONFIRMED,
        uploadedAt: Long = clock.now - 1_000L,
        captureAt: Long? = clock.now - 2_000L,
        destinationId: com.fcg.core.model.DestinationId = destination.id,
        remoteMessageId: String = "msg-$id",
        confirmedAt: Long? = uploadedAt,
    ): RemoteBackupRecord {
        val record = backupRecord(
            id = id,
            localId = localId,
            name = name,
            mime = mime,
            size = size,
            sha = sha,
            status = status,
            uploadedAt = uploadedAt,
            captureAt = captureAt,
            destinationId = destinationId,
            remoteMessageId = remoteMessageId,
            confirmedAt = confirmedAt,
        )
        database.remoteBackupDao().insert(record.toEntity())
        return record
    }

    suspend fun uploadAndSeedRecord(
        id: String,
        localId: String? = null,
        name: String = "$id.jpg",
        mime: String? = "image/jpeg",
        bytes: ByteArray = "remote-$id".toByteArray(),
        status: RemoteBackupStatus = RemoteBackupStatus.CONFIRMED,
        uploadedAt: Long = clock.now - 1_000L,
    ): RemoteBackupRecord {
        val upload = gateway.uploadOriginal(
            RemoteUploadRequest(
                destinationId = destination.id,
                destinationPeerId = destination.remotePeerId,
                clientToken = "seed-$id",
                marker = "marker-$id",
                originalDisplayName = name,
                mimeType = mime,
                sizeBytes = bytes.size.toLong(),
                sha256 = Sha256.hex(bytes),
                content = ContentStreamProvider { ByteArrayInputStream(bytes) },
            ),
        )
        val reference = (upload as GatewayResult.Success).value.reference
        val record = RemoteBackupRecord(
            id = RemoteBackupId(id),
            localMediaId = localId?.let { com.fcg.core.model.LocalMediaId(it) },
            destinationId = destination.id,
            remoteReference = reference,
            originalDisplayName = name,
            originalMimeType = mime,
            originalSizeBytes = bytes.size.toLong(),
            originalCaptureDateMillis = clock.now - 2_000L,
            uploadedAtMillis = uploadedAt,
            originalSha256 = Sha256.hex(bytes),
            integrity = IntegrityEvidence(IntegrityLevel.SHA256_VERIFIED, null, uploadedAt),
            status = status,
            confirmedAtMillis = if (status == RemoteBackupStatus.CONFIRMED) uploadedAt else null,
        )
        database.remoteBackupDao().insert(record.toEntity())
        return record
    }

}

fun backupTestDestination(
    id: String = "dst_test",
    active: Boolean = true,
    canDelete: Boolean = true,
    canPost: Boolean = true,
    maxUpload: Long = 10_000_000,
    maxDownload: Long = 10_000_000,
    availability: DestinationAvailability = DestinationAvailability.AVAILABLE,
): BackupDestination = com.fcg.core.model.BackupDestination(
    id = com.fcg.core.model.DestinationId(id),
    provider = "fake-test-double",
    accountRef = "fake-account-1",
    kind = com.fcg.core.model.DestinationKind.PRIVATE_CHANNEL,
    remotePeerId = "peer-1",
    displayName = "Synthetic test destination",
    capabilities = com.fcg.core.model.DestinationCapabilities(
        canUploadOriginal = true,
        canDownloadOriginal = true,
        canEnumerateHistory = true,
        canDelete = canDelete,
        canVerifyRemoteSize = true,
        canVerifyRemoteSha256 = true,
        maxUploadBytes = maxUpload,
        maxDownloadBytes = maxDownload,
    ),
    membershipConfirmed = true,
    canPost = canPost,
    canReadHistory = true,
    availability = availability,
    lastVerifiedAtMillis = 1_700_000_000_000L,
    activeForNewWork = active,
)

fun backupRecord(
    id: String,
    destinationId: com.fcg.core.model.DestinationId,
    localId: String? = null,
    name: String = "$id.jpg",
    mime: String? = "image/jpeg",
    size: Long = 100L,
    sha: String? = "a".repeat(64),
    status: RemoteBackupStatus = RemoteBackupStatus.CONFIRMED,
    uploadedAt: Long = 1_700_000_000_000L,
    captureAt: Long? = uploadedAt - 1_000L,
    remoteMessageId: String = "msg-$id",
    confirmedAt: Long? = uploadedAt,
): RemoteBackupRecord = RemoteBackupRecord(
    id = RemoteBackupId(id),
    localMediaId = localId?.let { com.fcg.core.model.LocalMediaId(it) },
    destinationId = destinationId,
    remoteReference = RemoteReference(
        destinationId = destinationId,
        remotePeerId = "peer-1",
        remoteMessageId = remoteMessageId,
        remoteFileReference = "file-$id",
        remoteFileSizeBytes = size,
    ),
    originalDisplayName = name,
    originalMimeType = mime,
    originalSizeBytes = size,
    originalCaptureDateMillis = captureAt,
    uploadedAtMillis = uploadedAt,
    originalSha256 = sha,
    integrity = IntegrityEvidence(IntegrityLevel.SHA256_VERIFIED, null, uploadedAt),
    status = status,
    confirmedAtMillis = if (status == RemoteBackupStatus.CONFIRMED) {
        confirmedAt ?: uploadedAt
    } else {
        confirmedAt
    },
    lastVerifiedAtMillis = uploadedAt,
)

class FakeDeviceConditions(
    var networkState: NetworkState = NetworkState.UNMETERED,
    var charging: Boolean = true,
) : DeviceConditions {
    override fun networkState(): NetworkState = networkState
    override fun isCharging(): Boolean = charging
}

suspend fun awaitCondition(
    timeoutMs: Long = 10_000L,
    description: () -> String = { "" },
    condition: () -> Boolean,
) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (!condition()) {
        if (System.currentTimeMillis() > deadline) {
            throw AssertionError("Timed out waiting for condition. ${description()}")
        }
        Thread.sleep(10)
    }
}

fun closeQuietly(fixture: BackupViewModelFixture) = runBlocking {
    runCatching { fixture.close() }
}
