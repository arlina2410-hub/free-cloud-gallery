package com.fcg.core.model

import java.io.InputStream
import java.io.OutputStream

fun interface TimeProvider {
    fun nowMillis(): Long
}

/** Non-secret permission snapshot for a media source. */
data class MediaPermissionSnapshot(
    val state: MediaPermissionState,
    val availableCategories: Set<MediaCategory>,
    val observedAtMillis: Long,
)

data class MediaDiscoveryFailure(
    val reason: String,
)

data class MediaDiscoveryResult(
    val permission: MediaPermissionSnapshot,
    val items: List<LocalMediaItem>,
    val failures: List<MediaDiscoveryFailure> = emptyList(),
)

/**
 * Read-only local media source boundary. Implementations (MediaStore, SAF) must isolate malformed
 * rows and return truthful permission snapshots.
 */
interface LocalMediaSource {
    val sourceKind: LocalSourceKind
    suspend fun discover(nowMillis: Long): MediaDiscoveryResult
}

data class LocalContentDescriptor(
    val sizeBytes: Long,
    val dateModifiedMillis: Long? = null,
)

data class RestoreWriteRequest(
    val remoteBackupId: RemoteBackupId,
    val targetLocationRef: String,
    val originalDisplayName: String,
    val mimeType: String?,
    val expectedSizeBytes: Long,
    val expectedSha256: String?,
    val explicitDuplicateRequested: Boolean,
    val nowMillis: Long,
    val content: InputStream,
    /**
     * When true and a published file with the target name already exists at the resolved target, it
     * is adopted only if its actual bytes match expectedSizeBytes and expectedSha256. Used by
     * restore orchestration to recover after process death between MediaStore publication and the
     * database completion transaction without creating duplicates or modifying existing bytes.
     */
    val reuseVerifiedExistingFile: Boolean = false,
)

sealed interface RestoreWriteResult {
    data class Written(
        val localItem: LocalMediaItem,
        val targetIdentity: String,
    ) : RestoreWriteResult

    data class Failed(
        val category: ErrorCategory,
        val detail: String? = null,
    ) : RestoreWriteResult

    data class Conflict(
        val existingDisplayName: String,
    ) : RestoreWriteResult
}

/**
 * A non-published staging file used while downloading a restore. The orchestrator verifies the
 * staged bytes before asking LocalContentAccess to publish them into the user's media library.
 */
class TransferStagingFile(
    val outputStream: OutputStream,
    private val inputStreamFactory: () -> InputStream,
    private val cleanup: () -> Unit,
) {
    fun openInput(): InputStream = inputStreamFactory()

    fun delete() {
        try {
            cleanup()
        } catch (_: Exception) {
            // Best-effort cleanup of a non-published staging file; the caller has already handled outcome.
        }
    }
}

/**
 * File I/O boundary used by orchestration without depending on Android framework classes.
 * Implementations stream content with bounded buffers and never alter original bytes on backup.
 */
interface LocalContentAccess {
    suspend fun descriptor(item: LocalMediaItem): LocalContentDescriptor?
    suspend fun openStream(item: LocalMediaItem): InputStream?
    suspend fun availableStorageBytes(): Long?
    suspend fun createTransferStagingFile(): TransferStagingFile
    suspend fun writeRestoredFile(request: RestoreWriteRequest): RestoreWriteResult
}

/** Current device connectivity/charging conditions used to enforce persisted constraints at run time. */
interface DeviceConditions {
    fun networkState(): NetworkState
    fun isCharging(): Boolean
}
