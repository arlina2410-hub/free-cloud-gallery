package com.fcg.app.ui.backup

import com.fcg.app.platform.BackupAuthUiState
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.core.data.CacheEntryState
import com.fcg.core.data.CacheUsage
import com.fcg.core.database.ArchiveScanRecord
import com.fcg.core.model.BackupDestination
import com.fcg.core.model.BackupRule
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.LocalFolderSummary
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.NetworkPolicy
import com.fcg.core.model.PreflightOutcome
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.RemoteBackupRecord
import com.fcg.core.model.RemoteBackupStatus
import com.fcg.core.model.WorkItem
import com.fcg.core.model.WorkOperation
import com.fcg.core.model.WorkState
import com.fcg.core.model.WorkStateMachine
import com.fcg.core.telegramapi.AuthFlowState
import com.fcg.core.telegramapi.AuthUnavailableReason
import java.util.Locale

/** Top-level sections inside the Backup tab. Only [GALLERY] and [RECOVERY] show confirmed/remote data. */
enum class BackupSection(val label: String, val iconName: String) {
    GALLERY("Backup Gallery", "cloud_upload"),
    QUEUE("Queue", "schedule"),
    RULES("Rules", "checklist"),
    DESTINATIONS("Destinations", "folder"),
    CONNECTION("Connection", "lock"),
    RECOVERY("Recovery", "refresh");

    @Composable
    fun icon(): ImageVector = when (iconName) {
        "cloud_upload" -> FcgIcons.CloudUpload
        "schedule" -> FcgIcons.Schedule
        "checklist" -> FcgIcons.Checklist
        "folder" -> FcgIcons.Folder
        "lock" -> FcgIcons.Lock
        "refresh" -> FcgIcons.Refresh
        else -> FcgIcons.CloudUpload
    }
}

/** Routes used by Settings links to open an existing real control in the Backup tab. */
enum class BackupRoute(val section: BackupSection) {
    CONNECTION(BackupSection.CONNECTION),
    DESTINATIONS(BackupSection.DESTINATIONS),
    RULES(BackupSection.RULES),
    QUEUE(BackupSection.QUEUE),
    GALLERY(BackupSection.GALLERY),
    RECOVERY(BackupSection.RECOVERY),
}

data class AuthUiState(
    val state: AuthFlowState = AuthFlowState.DISCONNECTED,
    val accountRef: String? = null,
    val safeDetail: String? = null,
    val unavailableReason: AuthUnavailableReason? = null,
    val refreshing: Boolean = false,
    val submitting: Boolean = false,
    val error: String? = null,
) {
    val isConnected: Boolean get() = state == AuthFlowState.CONNECTED
    val isUnavailable: Boolean get() = state == AuthFlowState.UNAVAILABLE
    val isWaitingForInput: Boolean
        get() = state == AuthFlowState.WAITING_PHONE_NUMBER ||
            state == AuthFlowState.WAITING_EMAIL_ADDRESS ||
            state == AuthFlowState.WAITING_EMAIL_CODE ||
            state == AuthFlowState.WAITING_CODE ||
            state == AuthFlowState.WAITING_PASSWORD
}

data class BackupMessage(val id: Long, val text: String)

data class WorkItemUi(
    val item: WorkItem,
    val title: String,
    val operationLabel: String,
    val stateLabel: String,
    val stateHelp: String,
    val errorMessage: String?,
    val canRetry: Boolean,
    val canCancel: Boolean,
) {
    val remoteBackupId: RemoteBackupId? get() = item.remoteBackupId
    val localMediaId: LocalMediaId? get() = item.localMediaId
}

object WorkUiMapping {
    fun operationLabel(operation: WorkOperation): String = when (operation) {
        WorkOperation.UPLOAD -> "Backup"
        WorkOperation.RESTORE -> "Restore"
        WorkOperation.VERIFY_REMOTE -> "Verify remote copy"
        WorkOperation.DELETE_REMOTE -> "Delete remote copy"
        WorkOperation.RECONCILE -> "Check remote availability"
    }

    fun stateLabel(state: WorkState): String = when (state) {
        WorkState.QUEUED -> "Queued"
        WorkState.WAITING_CONSTRAINTS -> "Waiting for conditions"
        WorkState.PREPARING -> "Preparing original"
        WorkState.UPLOADING -> "Uploading original"
        WorkState.DOWNLOADING -> "Downloading original"
        WorkState.VERIFYING -> "Verifying"
        WorkState.CONFIRMED -> "Backed up — confirmed"
        WorkState.COMPLETED -> "Completed"
        WorkState.RETRY_WAIT -> "Waiting to retry"
        WorkState.FAILED -> "Failed"
        WorkState.PAUSED -> "Paused"
        WorkState.CANCELLED -> "Cancelled"
        WorkState.LOCAL_MISSING -> "Local file missing"
        WorkState.AUTH_REQUIRED -> "Telegram authorization required"
    }

    fun stateHelp(state: WorkState): String = when (state) {
        WorkState.QUEUED -> "Waiting for the queue worker to pick this up."
        WorkState.WAITING_CONSTRAINTS -> "Waiting until the selected network and charging conditions are met."
        WorkState.PREPARING -> "Reading and verifying the original file before transfer."
        WorkState.UPLOADING -> "Transfer is in progress. FCG records stage updates only, not a byte-accurate percentage."
        WorkState.DOWNLOADING -> "Download is in progress. FCG records stage updates only, not a byte-accurate percentage."
        WorkState.VERIFYING -> "Checking transfer integrity and confirmation before marking complete."
        WorkState.CONFIRMED -> "Remote upload was accepted and the remote reference was saved."
        WorkState.COMPLETED -> "Operation finished with its required completion evidence."
        WorkState.RETRY_WAIT -> "A temporary failure occurred; this item will retry automatically."
        WorkState.FAILED -> "This item stopped with a failure. Review the message before retrying."
        WorkState.PAUSED -> "The queue is paused. Resume the queue to continue."
        WorkState.CANCELLED -> "This item was cancelled and will not run."
        WorkState.LOCAL_MISSING -> "The local original is no longer accessible."
        WorkState.AUTH_REQUIRED -> "Connect or reconnect Telegram before this item can run."
    }

    private val retryableStates = setOf(
        WorkState.FAILED,
        WorkState.LOCAL_MISSING,
        WorkState.AUTH_REQUIRED,
        WorkState.RETRY_WAIT,
    )

    fun toUi(
        item: WorkItem,
        localName: String?,
        remoteName: String?,
    ): WorkItemUi {
        val title = when (item.operation) {
            WorkOperation.UPLOAD -> localName ?: "Original file"
            WorkOperation.RESTORE,
            WorkOperation.VERIFY_REMOTE,
            WorkOperation.DELETE_REMOTE,
            -> remoteName ?: "Backup item"
            WorkOperation.RECONCILE -> "Archive availability check"
        }
        val error = item.lastErrorCategory?.let { category ->
            val detail = item.redactedErrorDetail?.takeIf { it.isNotBlank() }
            if (detail == null) category.userMessage else "${category.userMessage} ($detail)"
        }
        return WorkItemUi(
            item = item,
            title = title,
            operationLabel = operationLabel(item.operation),
            stateLabel = stateLabel(item.state),
            stateHelp = stateHelp(item.state),
            errorMessage = error,
            canRetry = item.state in retryableStates,
            canCancel = WorkStateMachine.canTransition(item.state, WorkState.CANCELLED),
        )
    }
}

enum class BackupCategoryFilter(val label: String) {
    ALL("All"),
    PHOTOS("Photos"),
    VIDEOS("Videos"),
    FILES("Files"),
}

enum class BackupDateFilter(val label: String, val daysBack: Long?) {
    ANY("Any date", null),
    LAST_7_DAYS("Last 7 days", 7),
    LAST_30_DAYS("Last 30 days", 30),
    LAST_12_MONTHS("Last 12 months", 365),
}

enum class BackupSort(val label: String) {
    NEWEST_FIRST("Newest first"),
    OLDEST_FIRST("Oldest first"),
    NAME_ASC("Name A–Z"),
    NAME_DESC("Name Z–A"),
    LARGEST_FIRST("Largest first"),
}

data class BackupGalleryQuery(
    val search: String = "",
    val category: BackupCategoryFilter = BackupCategoryFilter.ALL,
    val dateFilter: BackupDateFilter = BackupDateFilter.ANY,
    val sort: BackupSort = BackupSort.NEWEST_FIRST,
) {
    val hasActiveFilters: Boolean
        get() = search.isNotBlank() ||
            category != BackupCategoryFilter.ALL ||
            dateFilter != BackupDateFilter.ANY
}

data class BackupGalleryItem(
    val record: RemoteBackupRecord,
    val category: MediaCategory,
    val localCopyInCatalogue: Boolean,
) {
    val localRelationLabel: String
        get() = if (localCopyInCatalogue) "Local and cloud copies" else "Remote copy only"
}

object BackupGalleryQuerying {
    fun categoryFor(record: RemoteBackupRecord): MediaCategory {
        val mime = record.originalMimeType?.lowercase(Locale.ROOT).orEmpty()
        return when {
            mime.startsWith("image/") -> MediaCategory.PHOTO
            mime.startsWith("video/") -> MediaCategory.VIDEO
            mime.isNotBlank() -> MediaCategory.FILE
            else -> {
                val name = record.originalDisplayName.lowercase(Locale.ROOT)
                when {
                    name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png") ||
                        name.endsWith(".webp") || name.endsWith(".heic") || name.endsWith(".gif") ->
                        MediaCategory.PHOTO
                    name.endsWith(".mp4") || name.endsWith(".mkv") || name.endsWith(".webm") ||
                        name.endsWith(".mov") || name.endsWith(".3gp") ->
                        MediaCategory.VIDEO
                    else -> MediaCategory.FILE
                }
            }
        }
    }

    fun itemFor(record: RemoteBackupRecord, localCopyInCatalogue: Boolean): BackupGalleryItem =
        BackupGalleryItem(
            record = record,
            category = categoryFor(record),
            localCopyInCatalogue = localCopyInCatalogue,
        )

    fun apply(
        items: List<BackupGalleryItem>,
        query: BackupGalleryQuery,
        nowMillis: Long,
    ): List<BackupGalleryItem> {
        val search = query.search.trim().lowercase(Locale.ROOT)
        val category = when (query.category) {
            BackupCategoryFilter.ALL -> null
            BackupCategoryFilter.PHOTOS -> MediaCategory.PHOTO
            BackupCategoryFilter.VIDEOS -> MediaCategory.VIDEO
            BackupCategoryFilter.FILES -> MediaCategory.FILE
        }
        val fromMillis = query.dateFilter.daysBack?.let { days ->
            (nowMillis - days * 24L * 60L * 60L * 1000L).coerceAtLeast(0L)
        }
        val filtered = items.filter { item ->
            val record = item.record
            if (record.status != RemoteBackupStatus.CONFIRMED) return@filter false
            if (category != null && item.category != category) return@filter false
            if (search.isNotEmpty()) {
                val haystack = buildString {
                    append(record.originalDisplayName)
                    append(' ')
                    append(record.originalMimeType.orEmpty())
                }.lowercase(Locale.ROOT)
                if (!haystack.contains(search)) return@filter false
            }
            if (fromMillis != null) {
                val date = record.originalCaptureDateMillis ?: record.uploadedAtMillis
                if (date < fromMillis) return@filter false
            }
            true
        }
        return when (query.sort) {
            BackupSort.NEWEST_FIRST -> filtered.sortedByDescending { it.record.uploadedAtMillis }
            BackupSort.OLDEST_FIRST -> filtered.sortedBy { it.record.uploadedAtMillis }
            BackupSort.NAME_ASC -> filtered.sortedBy { it.record.originalDisplayName.lowercase(Locale.ROOT) }
            BackupSort.NAME_DESC -> filtered.sortedByDescending { it.record.originalDisplayName.lowercase(Locale.ROOT) }
            BackupSort.LARGEST_FIRST -> filtered.sortedByDescending { it.record.originalSizeBytes }
        }
    }
}

data class RemoteViewerState(
    val backupId: RemoteBackupId,
    val record: RemoteBackupRecord,
    val explicitFetchRequested: Boolean = false,
)

enum class RestoreTargetOption(val label: String) {
    GALLERY_LOCATION("Gallery location"),
    DOWNLOADS("Downloads folder"),
}

data class RestorePlanUi(
    val backupIds: List<RemoteBackupId>,
    val records: List<RemoteBackupRecord>,
    val targetOption: RestoreTargetOption = RestoreTargetOption.GALLERY_LOCATION,
    val networkPolicy: NetworkPolicy = NetworkPolicy.WIFI_ONLY,
    val chargingOnly: Boolean = false,
    val duplicateRiskIds: Set<RemoteBackupId> = emptySet(),
    val explicitDuplicateRequested: Boolean = false,
    val preflightByBackup: Map<RemoteBackupId, PreflightOutcome> = emptyMap(),
    val enqueuing: Boolean = false,
) {
    fun targetLocationRef(record: RemoteBackupRecord): String =
        restoreTargetLocationRef(record, targetOption)
}

fun restoreCategory(record: RemoteBackupRecord): MediaCategory =
    BackupGalleryQuerying.categoryFor(record)

fun restoreTargetLocationRef(record: RemoteBackupRecord, option: RestoreTargetOption): String {
    if (option == RestoreTargetOption.DOWNLOADS) return "mediastore:downloads:Download/FCG"
    return when (restoreCategory(record)) {
        MediaCategory.PHOTO -> "mediastore:images:Pictures/FCG"
        MediaCategory.VIDEO -> "mediastore:video:Movies/FCG"
        MediaCategory.FILE -> "mediastore:downloads:Download/FCG"
    }
}

/** True when the target choice can apply to every record in the plan (files only restore to Downloads). */
fun canUseTargetOption(records: List<RemoteBackupRecord>, option: RestoreTargetOption): Boolean {
    if (option == RestoreTargetOption.DOWNLOADS) return true
    return records.none { restoreCategory(it) == MediaCategory.FILE }
}

data class ManualBackupItemUi(
    val item: LocalMediaItem,
    val preflight: PreflightOutcome,
    val result: String? = null,
    val resultCategory: ErrorCategory? = null,
) {
    val isReady: Boolean get() = preflight is PreflightOutcome.Ready && result == null
}

data class ManualBackupUiState(
    val items: List<ManualBackupItemUi>,
    val destination: BackupDestination?,
    val destinationProblem: String?,
    val networkPolicy: NetworkPolicy = NetworkPolicy.WIFI_ONLY,
    val chargingOnly: Boolean = false,
    val queueing: Boolean = false,
    val finished: Boolean = false,
    val summary: String? = null,
) {
    val hasReadyItems: Boolean get() = items.any { it.isReady }
    val queuedCount: Int get() = items.count { it.result?.startsWith("Queued") == true }
    val alreadyCount: Int get() = items.count { it.result?.startsWith("Already backed up") == true }
}

data class RecoveryUiState(
    val scanRecords: List<ArchiveScanRecord> = emptyList(),
    val unavailable: List<RemoteBackupRecord> = emptyList(),
    val deletedRemote: List<RemoteBackupRecord> = emptyList(),
    val loading: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
) {
    val latestScan: ArchiveScanRecord? get() = scanRecords.maxByOrNull { it.startedAtMillis }
}

data class BackupUiState(
    val gate: BackupAuthUiState = BackupAuthUiState(),
    val auth: AuthUiState = AuthUiState(),
    val destinations: List<BackupDestination> = emptyList(),
    val destinationsRefreshing: Boolean = false,
    val destinationsError: String? = null,
    val selectingDestinationId: String? = null,
    val rules: List<BackupRule> = emptyList(),
    val rulesLoading: Boolean = false,
    val folders: List<LocalFolderSummary> = emptyList(),
    val workItems: List<WorkItemUi> = emptyList(),
    val queuePaused: Boolean = false,
    val queueBusy: Boolean = false,
    val confirmedBackups: List<BackupGalleryItem> = emptyList(),
    val backupGalleryLoading: Boolean = false,
    val backupGalleryLoadedOnce: Boolean = false,
    val backupQuery: BackupGalleryQuery = BackupGalleryQuery(),
    val backupSelectionMode: Boolean = false,
    val selectedBackupIds: Set<RemoteBackupId> = emptySet(),
    val backupDetailsId: RemoteBackupId? = null,
    val cacheStates: Map<RemoteBackupId, CacheEntryState> = emptyMap(),
    val cacheUsage: CacheUsage = CacheUsage(
        totalBytes = 0L,
        maxBytes = com.fcg.core.data.RemoteMediaCache.DEFAULT_MAX_CACHE_BYTES,
        entryCount = 0,
    ),
    val remoteViewer: RemoteViewerState? = null,
    val restorePlan: RestorePlanUi? = null,
    val restoreOutcomes: Map<RemoteBackupId, String> = emptyMap(),
    val recovery: RecoveryUiState = RecoveryUiState(),
    val manualBackup: ManualBackupUiState? = null,
    val message: BackupMessage? = null,
) {
    val activeDestination: BackupDestination?
        get() = destinations.firstOrNull { it.activeForNewWork }

    val selectedBackups: List<BackupGalleryItem>
        get() = confirmedBackups.filter { it.record.id in selectedBackupIds }

    val detailsBackup: BackupGalleryItem?
        get() = backupDetailsId?.let { id -> confirmedBackups.firstOrNull { it.record.id == id } }
}
