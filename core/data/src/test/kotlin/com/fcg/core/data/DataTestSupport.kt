package com.fcg.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.fcg.core.database.FcgDatabase
import com.fcg.core.model.BackupDestination
import com.fcg.core.model.DestinationAvailability
import com.fcg.core.model.DestinationCapabilities
import com.fcg.core.model.DestinationId
import com.fcg.core.model.DestinationKind
import com.fcg.core.model.DeviceConditions
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.HashState
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalContentAccess
import com.fcg.core.model.LocalContentDescriptor
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.LocalSourceKind
import com.fcg.core.model.MediaDiscoveryResult
import com.fcg.core.model.MediaPermissionSnapshot
import com.fcg.core.model.MediaPermissionState
import com.fcg.core.model.NetworkState
import com.fcg.core.model.RestoreFileNamePolicy
import com.fcg.core.model.RestoreWriteRequest
import com.fcg.core.model.RestoreWriteResult
import com.fcg.core.model.Sha256
import com.fcg.core.model.StableIds
import com.fcg.core.model.TimeProvider
import com.fcg.core.model.TransferStagingFile
import com.fcg.core.telegramapi.ArchivePage
import com.fcg.core.telegramapi.AuthStatus
import com.fcg.core.telegramapi.DownloadReceipt
import com.fcg.core.telegramapi.GatewayResult
import com.fcg.core.telegramapi.RemoteAvailabilityStatus
import com.fcg.core.telegramapi.RemoteUploadReceipt
import com.fcg.core.telegramapi.RemoteUploadRequest
import com.fcg.core.telegramapi.TelegramGateway
import com.fcg.core.telegramapi.ThumbnailReceipt
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

class MutableClock(var now: Long = 1_700_000_000_000L) : TimeProvider {
    override fun nowMillis(): Long = now
}

class MutableDeviceConditions(
    var networkState: NetworkState = NetworkState.UNMETERED,
    var charging: Boolean = true,
) : DeviceConditions {
    override fun networkState(): NetworkState = networkState
    override fun isCharging(): Boolean = charging
}

fun testDestination(
    id: String = "dst_test",
    peerId: String = "private-channel-1",
    maxUpload: Long = 10_000_000,
    maxDownload: Long = 10_000_000,
    active: Boolean = true,
): BackupDestination = BackupDestination(
    id = DestinationId(id),
    provider = "fake-test-double",
    accountRef = "fake-account-1",
    kind = DestinationKind.PRIVATE_CHANNEL,
    remotePeerId = peerId,
    displayName = "Synthetic test destination",
    capabilities = DestinationCapabilities(
        canUploadOriginal = true,
        canDownloadOriginal = true,
        canEnumerateHistory = true,
        canDelete = true,
        canVerifyRemoteSize = true,
        canVerifyRemoteSha256 = true,
        maxUploadBytes = maxUpload,
        maxDownloadBytes = maxDownload,
    ),
    membershipConfirmed = true,
    canPost = true,
    canReadHistory = true,
    availability = DestinationAvailability.AVAILABLE,
    lastVerifiedAtMillis = 1_700_000_000_000L,
    activeForNewWork = active,
)

fun testLocalItem(
    id: String = "local-1",
    name: String = "photo.jpg",
    mime: String = "image/jpeg",
    size: Long = 100,
    now: Long = 1_700_000_000_000L,
    folderId: String? = "folder-camera",
    permission: MediaPermissionState = MediaPermissionState.FULL,
    access: LocalAccessState = LocalAccessState.ACCESSIBLE,
): LocalMediaItem = LocalMediaItem(
    id = LocalMediaId(id),
    sourceKind = LocalSourceKind.MEDIASTORE,
    sourceIdentity = "mediastore:$id",
    contentUri = "content://media/external/images/media/$id",
    accessState = access,
    permissionState = permission,
    displayName = name,
    mimeType = mime,
    sizeBytes = size,
    dateModifiedMillis = now - 5_000,
    hidden = false,
    folderId = folderId,
    folderName = "Camera",
    lastIndexedAtMillis = now,
)

fun discoveryOf(
    items: List<LocalMediaItem>,
    permission: MediaPermissionState = MediaPermissionState.FULL,
    now: Long = 1_700_000_000_000L,
): MediaDiscoveryResult = MediaDiscoveryResult(
    permission = MediaPermissionSnapshot(
        state = permission,
        availableCategories = com.fcg.core.model.MediaCategory.entries.toSet(),
        observedAtMillis = now,
    ),
    items = items,
)

class FakeLocalContentAccess : LocalContentAccess {
    data class LocalFile(
        val item: LocalMediaItem,
        val bytes: ByteArray,
        var present: Boolean = true,
    )

    data class PublishedRestore(
        val targetLocationRef: String,
        val displayName: String,
        val localItem: LocalMediaItem,
        val targetIdentity: String,
        val bytes: ByteArray,
    )

    val files = LinkedHashMap<String, LocalFile>()
    val restoredFiles = LinkedHashMap<String, ByteArray>()
    val restoredNames = LinkedHashSet<String>()
    val publishedRestores = LinkedHashMap<String, PublishedRestore>()
    var availableStorageBytes: Long? = 1_000_000_000L
    var forceWriteConflict: Boolean = false
    var stagingCreated: Int = 0
    var stagingDeleted: Int = 0
    var stagingCloseCount: Int = 0
        private set
    var openStreamCount: Int = 0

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
        openStreamCount++
        val file = files[item.id.value] ?: return null
        if (!file.present) return null
        return ByteArrayInputStream(file.bytes)
    }

    override suspend fun availableStorageBytes(): Long? = availableStorageBytes

    override suspend fun createTransferStagingFile(): TransferStagingFile {
        val dir = File(System.getProperty("java.io.tmpdir"), "fcg-data-tests")
        dir.mkdirs()
        val file = File.createTempFile("staging-", ".tmp", dir)
        stagingCreated++
        val baseOutput = FileOutputStream(file)
        val countedOutput = object : java.io.FilterOutputStream(baseOutput) {
            override fun close() {
                stagingCloseCount++
                super.close()
            }
        }
        return TransferStagingFile(
            outputStream = countedOutput,
            inputStreamFactory = { FileInputStream(file) },
            cleanup = {
                if (file.exists() && file.delete()) stagingDeleted++
            },
        )
    }

    override suspend fun writeRestoredFile(request: RestoreWriteRequest): RestoreWriteResult {
        if (forceWriteConflict) {
            return RestoreWriteResult.Conflict(existingDisplayName = request.originalDisplayName)
        }
        val bytes = request.content.use { input -> input.readBytes() }
        val sha = Sha256.hex(bytes)
        if (bytes.size.toLong() != request.expectedSizeBytes) {
            return RestoreWriteResult.Failed(ErrorCategory.INTEGRITY_MISMATCH, "Restored size mismatch")
        }
        if (request.expectedSha256 != null && !request.expectedSha256.equals(sha, ignoreCase = true)) {
            return RestoreWriteResult.Failed(ErrorCategory.INTEGRITY_MISMATCH, "Restored hash mismatch")
        }
        val targetRestores = publishedRestores.values.filter {
            it.targetLocationRef == request.targetLocationRef
        }
        if (!request.explicitDuplicateRequested) {
            val existingMatches = targetRestores.filter {
                it.displayName.equals(request.originalDisplayName, ignoreCase = true)
            }
            if (existingMatches.isNotEmpty()) {
                if (request.reuseVerifiedExistingFile) {
                    val expectedSha = request.expectedSha256?.takeIf { it.length == 64 }
                    for (candidate in existingMatches) {
                        val candidateSha = Sha256.hex(candidate.bytes)
                        if (expectedSha != null &&
                            candidate.bytes.size.toLong() == request.expectedSizeBytes &&
                            candidateSha.equals(expectedSha, ignoreCase = true)
                        ) {
                            return RestoreWriteResult.Written(
                                localItem = candidate.localItem,
                                targetIdentity = candidate.targetIdentity,
                            )
                        }
                    }
                }
                return RestoreWriteResult.Conflict(existingDisplayName = existingMatches.first().displayName)
            }
        }
        val existingNames = targetRestores.mapTo(LinkedHashSet()) { it.displayName }
        val chosenName = RestoreFileNamePolicy.uniqueName(request.originalDisplayName, existingNames)
        restoredNames += chosenName
        val identity = "restored:${request.remoteBackupId.value}:${request.targetLocationRef}:$chosenName"
        val localId = StableIds.localMediaId(LocalSourceKind.OTHER, identity)
        val targetIdentity = "mediastore:restored:${restoredFiles.size + 1}"
        restoredFiles[targetIdentity] = bytes
        val item = LocalMediaItem(
            id = localId,
            sourceKind = LocalSourceKind.OTHER,
            sourceIdentity = identity,
            contentUri = "content://fake-restored/${restoredFiles.size}",
            accessState = LocalAccessState.ACCESSIBLE,
            permissionState = MediaPermissionState.FULL,
            displayName = chosenName,
            mimeType = request.mimeType,
            sizeBytes = bytes.size.toLong(),
            dateModifiedMillis = request.nowMillis,
            sha256 = sha,
            hashState = HashState.COMPUTED,
            hidden = false,
            lastIndexedAtMillis = request.nowMillis,
        )
        files[localId.value] = LocalFile(item, bytes)
        publishedRestores[restoreKey(request.targetLocationRef, chosenName)] = PublishedRestore(
            targetLocationRef = request.targetLocationRef,
            displayName = chosenName,
            localItem = item,
            targetIdentity = targetIdentity,
            bytes = bytes,
        )
        return RestoreWriteResult.Written(item, targetIdentity)
    }

    private fun restoreKey(targetLocationRef: String, displayName: String): String =
        "$targetLocationRef\u0000${displayName.lowercase()}"
}

fun openDatabase(name: String? = null): FcgDatabase {
    val context = ApplicationProvider.getApplicationContext<Context>()
    return if (name == null) {
        Room.inMemoryDatabaseBuilder(context, FcgDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    } else {
        Room.databaseBuilder(context, FcgDatabase::class.java, name)
            .allowMainThreadQueries()
            .build()
    }
}

fun sha256(bytes: ByteArray): String = Sha256.hex(bytes)


/**
 * Test wrapper around a TelegramGateway that can interleave database state changes or scripted
 * gateway results at precise points in orchestrator/service flows. It never alters production
 * code paths by itself.
 */
class HookedTelegramGateway(
    private val delegate: TelegramGateway,
) : TelegramGateway {
    var beforeAuthStatus: (suspend () -> Unit)? = null
    var beforeUploadOriginal: (suspend () -> Unit)? = null
    var afterUploadOriginal: (suspend () -> Unit)? = null
    var beforeFindByClientToken: (suspend () -> Unit)? = null
    var beforeDownloadOriginal: (suspend () -> Unit)? = null
    var afterDownloadOriginal: (suspend () -> Unit)? = null
    var verifyDestinationAction: (suspend (DestinationId) -> GatewayResult<BackupDestination>?)? = null
    var beforeDeleteRemote: (suspend () -> Unit)? = null
    var afterDeleteRemote: (suspend () -> Unit)? = null
    var deleteRemoteAction: (suspend (com.fcg.core.model.RemoteReference) -> GatewayResult<Unit>?)? = null
    var enumerateAction: (suspend (com.fcg.core.model.DestinationId, String?) -> GatewayResult<ArchivePage>?)? = null
    var checkAvailabilityAction: (suspend (com.fcg.core.model.RemoteReference) -> GatewayResult<RemoteAvailabilityStatus>?)? = null

    override suspend fun authStatus(): GatewayResult<AuthStatus> {
        beforeAuthStatus?.invoke()
        return delegate.authStatus()
    }

    override suspend fun beginAuthorization(): GatewayResult<AuthStatus> = delegate.beginAuthorization()

    override suspend fun submitPhoneNumber(phoneNumber: String): GatewayResult<AuthStatus> =
        delegate.submitPhoneNumber(phoneNumber)

    override suspend fun submitEmailAddress(emailAddress: String): GatewayResult<AuthStatus> =
        delegate.submitEmailAddress(emailAddress)

    override suspend fun submitEmailCode(code: String): GatewayResult<AuthStatus> =
        delegate.submitEmailCode(code)

    override suspend fun submitVerificationCode(code: String): GatewayResult<AuthStatus> =
        delegate.submitVerificationCode(code)

    override suspend fun submitPassword(password: String): GatewayResult<AuthStatus> =
        delegate.submitPassword(password)

    override suspend fun cancelAuthorization(): GatewayResult<AuthStatus> = delegate.cancelAuthorization()

    override suspend fun logout(): GatewayResult<AuthStatus> = delegate.logout()

    override suspend fun listDestinations(): GatewayResult<List<BackupDestination>> = delegate.listDestinations()

    override suspend fun verifyDestination(destinationId: DestinationId): GatewayResult<BackupDestination> =
        verifyDestinationAction?.invoke(destinationId)
            ?: delegate.verifyDestination(destinationId)

    override suspend fun uploadOriginal(
        request: RemoteUploadRequest,
        onProgress: (bytesTransferred: Long) -> Unit,
    ): GatewayResult<RemoteUploadReceipt> {
        beforeUploadOriginal?.invoke()
        val result = delegate.uploadOriginal(request, onProgress)
        afterUploadOriginal?.invoke()
        return result
    }

    override suspend fun findByClientToken(
        destinationId: DestinationId,
        remotePeerId: String,
        clientToken: String,
    ): GatewayResult<RemoteUploadReceipt?> {
        beforeFindByClientToken?.invoke()
        return delegate.findByClientToken(destinationId, remotePeerId, clientToken)
    }

    override suspend fun downloadOriginal(
        reference: com.fcg.core.model.RemoteReference,
        sink: OutputStream,
        onProgress: (bytesTransferred: Long) -> Unit,
    ): GatewayResult<DownloadReceipt> {
        beforeDownloadOriginal?.invoke()
        val result = delegate.downloadOriginal(reference, sink, onProgress)
        afterDownloadOriginal?.invoke()
        return result
    }

    override suspend fun downloadThumbnail(
        reference: com.fcg.core.model.RemoteReference,
        sink: OutputStream,
        onProgress: (bytesTransferred: Long) -> Unit,
    ): GatewayResult<ThumbnailReceipt> = delegate.downloadThumbnail(reference, sink, onProgress)

    override suspend fun enumerateDestination(
        destinationId: DestinationId,
        pageToken: String?,
    ): GatewayResult<ArchivePage> =
        enumerateAction?.invoke(destinationId, pageToken)
            ?: delegate.enumerateDestination(destinationId, pageToken)

    override suspend fun deleteRemote(reference: com.fcg.core.model.RemoteReference): GatewayResult<Unit> {
        beforeDeleteRemote?.invoke()
        val result = deleteRemoteAction?.invoke(reference) ?: delegate.deleteRemote(reference)
        afterDeleteRemote?.invoke()
        return result
    }

    override suspend fun checkRemoteAvailability(
        reference: com.fcg.core.model.RemoteReference,
    ): GatewayResult<RemoteAvailabilityStatus> =
        checkAvailabilityAction?.invoke(reference)
            ?: delegate.checkRemoteAvailability(reference)
}
