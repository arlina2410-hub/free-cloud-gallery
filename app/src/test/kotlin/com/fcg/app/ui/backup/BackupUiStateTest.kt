package com.fcg.app.ui.backup

import com.fcg.app.platform.BackupAuthUiState
import com.fcg.core.data.CacheEntryState
import com.fcg.core.model.BackupRule
import com.fcg.core.model.BackupRuleId
import com.fcg.core.model.DestinationAvailability
import com.fcg.core.model.DestinationId
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.IntegrityEvidence
import com.fcg.core.model.IntegrityLevel
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.NetworkPolicy
import com.fcg.core.model.PreflightOutcome
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.RemoteBackupRecord
import com.fcg.core.model.RemoteBackupStatus
import com.fcg.core.model.RemoteReference
import com.fcg.core.model.WorkItem
import com.fcg.core.model.WorkItemId
import com.fcg.core.model.WorkOperation
import com.fcg.core.model.WorkProvenance
import com.fcg.core.model.WorkState
import com.fcg.core.security.GateState
import com.fcg.core.telegramapi.AuthFlowState
import com.fcg.core.telegramapi.AuthUnavailableReason
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.time.ZoneOffset
import org.junit.Test

class BackupUiStateTest {
    private fun record(
        id: String = "rb-1",
        name: String = "photo.jpg",
        mime: String? = "image/jpeg",
        size: Long = 1_000L,
        uploadedAt: Long = 1_700_100_000_000L,
        captureAt: Long? = 1_700_000_000_000L,
        status: RemoteBackupStatus = RemoteBackupStatus.CONFIRMED,
        confirmedAt: Long? = 1_700_100_000_000L,
        localId: String? = "local-1",
        destinationId: String = "dst_test",
        ref: RemoteReference = RemoteReference(
            destinationId = DestinationId(destinationId),
            remotePeerId = "peer-1",
            remoteMessageId = "msg-$id",
            remoteFileReference = "file-$id",
            remoteFileSizeBytes = size,
        ),
    ): RemoteBackupRecord = RemoteBackupRecord(
        id = RemoteBackupId(id),
        localMediaId = localId?.let { com.fcg.core.model.LocalMediaId(it) },
        destinationId = DestinationId(destinationId),
        remoteReference = ref,
        originalDisplayName = name,
        originalMimeType = mime,
        originalSizeBytes = size,
        originalCaptureDateMillis = captureAt,
        uploadedAtMillis = uploadedAt,
        originalSha256 = "a".repeat(64),
        integrity = IntegrityEvidence(IntegrityLevel.SHA256_VERIFIED, "hash matched", uploadedAt),
        status = status,
        confirmedAtMillis = confirmedAt,
    )

    private fun work(
        id: String = "w-1",
        operation: WorkOperation = WorkOperation.UPLOAD,
        state: WorkState = WorkState.QUEUED,
        localId: String? = "local-1",
        remoteId: String? = null,
        errorCategory: ErrorCategory? = null,
        detail: String? = null,
        now: Long = 1_700_000_000_000L,
    ): WorkItem = WorkItem(
        id = WorkItemId(id),
        operation = operation,
        provenance = WorkProvenance.MANUAL,
        localMediaId = localId?.let { com.fcg.core.model.LocalMediaId(it) },
        remoteBackupId = remoteId?.let { RemoteBackupId(it) },
        newRemoteBackupId = if (operation == WorkOperation.UPLOAD) RemoteBackupId("new-$id") else null,
        destinationId = DestinationId("dst_test"),
        state = state,
        lastErrorCategory = errorCategory,
        redactedErrorDetail = detail,
        restoreTargetLocationRef = if (operation == WorkOperation.RESTORE) "mediastore:images:Pictures/FCG" else null,
        idempotencyKey = "key-$id",
        createdAtMillis = now,
        updatedAtMillis = now,
    )

    @Test
    fun authUiStateFlagsMatchFlowState() {
        assertThat(AuthUiState().isConnected).isFalse()
        assertThat(AuthUiState().isUnavailable).isFalse()
        assertThat(AuthUiState().isWaitingForInput).isFalse()
        assertThat(AuthUiState(AuthFlowState.CONNECTED).isConnected).isTrue()
        assertThat(AuthUiState(AuthFlowState.UNAVAILABLE).isUnavailable).isTrue()
        for (state in listOf(
            AuthFlowState.WAITING_PHONE_NUMBER,
            AuthFlowState.WAITING_CODE,
            AuthFlowState.WAITING_PASSWORD,
        )) {
            assertThat(AuthUiState(state).isWaitingForInput).isTrue()
        }
        for (state in listOf(
            AuthFlowState.DISCONNECTED,
            AuthFlowState.CONNECTED,
            AuthFlowState.SESSION_EXPIRED,
            AuthFlowState.SESSION_REVOKED,
            AuthFlowState.CANCELLED,
            AuthFlowState.UNAVAILABLE,
        )) {
            assertThat(AuthUiState(state).isWaitingForInput).isFalse()
        }
    }

    @Test
    fun workUiMappingCoversOperationsStatesHelpAndErrors() {
        assertThat(WorkUiMapping.operationLabel(WorkOperation.UPLOAD)).isEqualTo("Backup")
        assertThat(WorkUiMapping.operationLabel(WorkOperation.RESTORE)).isEqualTo("Restore")
        assertThat(WorkUiMapping.operationLabel(WorkOperation.VERIFY_REMOTE)).isEqualTo("Verify remote copy")
        assertThat(WorkUiMapping.operationLabel(WorkOperation.DELETE_REMOTE)).isEqualTo("Delete remote copy")
        assertThat(WorkUiMapping.operationLabel(WorkOperation.RECONCILE)).isEqualTo("Check remote availability")
        for (state in WorkState.entries) {
            assertThat(WorkUiMapping.stateLabel(state)).isNotEmpty()
            assertThat(WorkUiMapping.stateHelp(state)).isNotEmpty()
        }
        assertThat(WorkUiMapping.stateLabel(WorkState.CONFIRMED)).isEqualTo("Backed up — confirmed")
        assertThat(WorkUiMapping.stateHelp(WorkState.UPLOADING)).contains("not a byte-accurate percentage")

        val upload = WorkUiMapping.toUi(work(), localName = "Holiday.jpg", remoteName = null)
        assertThat(upload.title).isEqualTo("Holiday.jpg")
        assertThat(upload.operationLabel).isEqualTo("Backup")
        assertThat(upload.canRetry).isFalse()
        assertThat(upload.canCancel).isTrue()
        assertThat(upload.errorMessage).isNull()

        val missingLocal = WorkUiMapping.toUi(work(), localName = null, remoteName = null)
        assertThat(missingLocal.title).isEqualTo("Original file")

        val remoteOps = listOf(
            WorkOperation.RESTORE,
            WorkOperation.VERIFY_REMOTE,
            WorkOperation.DELETE_REMOTE,
        )
        for (op in remoteOps) {
            val withRemote = WorkUiMapping.toUi(work(operation = op, remoteId = "rb-1"), null, "Remote.jpg")
            assertThat(withRemote.title).isEqualTo("Remote.jpg")
            val withoutRemote = WorkUiMapping.toUi(work(operation = op, remoteId = "rb-1"), null, null)
            assertThat(withoutRemote.title).isEqualTo("Backup item")
        }
        val reconcile = WorkUiMapping.toUi(work(operation = WorkOperation.RECONCILE), "x", "y")
        assertThat(reconcile.title).isEqualTo("Archive availability check")

        val retryable = listOf(
            WorkState.FAILED,
            WorkState.LOCAL_MISSING,
            WorkState.AUTH_REQUIRED,
            WorkState.RETRY_WAIT,
        )
        for (state in retryable) {
            val ui = WorkUiMapping.toUi(work(state = state), "x", null)
            assertThat(ui.canRetry).isTrue()
        }
        for (state in listOf(WorkState.CONFIRMED, WorkState.CANCELLED)) {
            val ui = WorkUiMapping.toUi(work(state = state), "x", null)
            assertThat(ui.canRetry).isFalse()
            assertThat(ui.canCancel).isFalse()
        }
        val completed = WorkUiMapping.toUi(
            work(
                operation = WorkOperation.RESTORE,
                remoteId = "rb-1",
                state = WorkState.COMPLETED,
            ),
            null,
            "x",
        )
        assertThat(completed.canRetry).isFalse()
        assertThat(completed.canCancel).isFalse()

        val withDetail = WorkUiMapping.toUi(
            work(state = WorkState.FAILED, errorCategory = ErrorCategory.NETWORK_UNAVAILABLE, detail = "offline"),
            "x",
            null,
        )
        assertThat(withDetail.errorMessage).isEqualTo(
            "${ErrorCategory.NETWORK_UNAVAILABLE.userMessage} (offline)",
        )
        val noDetail = WorkUiMapping.toUi(
            work(state = WorkState.FAILED, errorCategory = ErrorCategory.NETWORK_UNAVAILABLE, detail = "  "),
            "x",
            null,
        )
        assertThat(noDetail.errorMessage).isEqualTo(ErrorCategory.NETWORK_UNAVAILABLE.userMessage)
    }

    @Test
    fun galleryCategoryUsesMimeThenFilenameFallback() {
        assertThat(BackupGalleryQuerying.categoryFor(record(mime = "image/png"))).isEqualTo(MediaCategory.PHOTO)
        assertThat(BackupGalleryQuerying.categoryFor(record(mime = "video/mp4"))).isEqualTo(MediaCategory.VIDEO)
        assertThat(BackupGalleryQuerying.categoryFor(record(mime = "application/pdf"))).isEqualTo(MediaCategory.FILE)
        assertThat(BackupGalleryQuerying.categoryFor(record(mime = null, name = "PIC.HEIC"))).isEqualTo(MediaCategory.PHOTO)
        assertThat(BackupGalleryQuerying.categoryFor(record(mime = null, name = "clip.MKV"))).isEqualTo(MediaCategory.VIDEO)
        assertThat(BackupGalleryQuerying.categoryFor(record(mime = null, name = "archive.zip"))).isEqualTo(MediaCategory.FILE)
        assertThat(BackupGalleryQuerying.categoryFor(record(mime = "", name = "photo.jpeg"))).isEqualTo(MediaCategory.PHOTO)
    }

    @Test
    fun galleryQueryFiltersConfirmedOnlySearchCategoryDateAndSorts() {
        val now = 1_700_000_000_000L
        val day = 24L * 60L * 60L * 1000L
        val oldPhoto = record(
            id = "old",
            name = "Beach.JPG",
            mime = "image/jpeg",
            size = 500,
            uploadedAt = now - 300 * day,
            captureAt = now - 300 * day,
        )
        val recentPhoto = record(
            id = "recent",
            name = "Family Portrait.png",
            mime = "image/png",
            size = 2_000,
            uploadedAt = now - 2 * day,
            captureAt = now - 5 * day,
        )
        val recentVideo = record(
            id = "video",
            name = "Trip Clip.mp4",
            mime = "video/mp4",
            size = 9_000,
            uploadedAt = now - 3 * day,
            captureAt = now - 4 * day,
        )
        val unavailable = record(
            id = "gone",
            name = "Gone.jpg",
            status = RemoteBackupStatus.REMOTE_UNAVAILABLE,
            confirmedAt = now - 1_000,
        )
        val deleted = record(
            id = "deleted",
            name = "Deleted.jpg",
            status = RemoteBackupStatus.DELETED_REMOTE,
            confirmedAt = now - 1_000,
        )
        val items = listOf(oldPhoto, recentPhoto, recentVideo, unavailable, deleted).map {
            BackupGalleryQuerying.itemFor(it, localCopyInCatalogue = it.localMediaId != null)
        }

        val all = BackupGalleryQuerying.apply(items, BackupGalleryQuery(), now)
        assertThat(all.map { it.record.id.value }).containsExactly("recent", "video", "old").inOrder()
        assertThat(all.first().localRelationLabel).isEqualTo("Local and cloud copies")

        val oldest = BackupGalleryQuerying.apply(items, BackupGalleryQuery(sort = BackupSort.OLDEST_FIRST), now)
        assertThat(oldest.map { it.record.id.value }).containsExactly("old", "video", "recent").inOrder()

        val byName = BackupGalleryQuerying.apply(items, BackupGalleryQuery(sort = BackupSort.NAME_ASC), now)
        assertThat(byName.map { it.record.originalDisplayName })
            .containsExactly("Beach.JPG", "Family Portrait.png", "Trip Clip.mp4").inOrder()
        val byNameDesc = BackupGalleryQuerying.apply(items, BackupGalleryQuery(sort = BackupSort.NAME_DESC), now)
        assertThat(byNameDesc.map { it.record.originalDisplayName })
            .containsExactly("Trip Clip.mp4", "Family Portrait.png", "Beach.JPG").inOrder()

        val largest = BackupGalleryQuerying.apply(items, BackupGalleryQuery(sort = BackupSort.LARGEST_FIRST), now)
        assertThat(largest.map { it.record.id.value }).containsExactly("video", "recent", "old").inOrder()

        val photos = BackupGalleryQuerying.apply(
            items,
            BackupGalleryQuery(category = BackupCategoryFilter.PHOTOS),
            now,
        )
        assertThat(photos.map { it.record.id.value }).containsExactly("recent", "old").inOrder()
        val videos = BackupGalleryQuerying.apply(
            items,
            BackupGalleryQuery(category = BackupCategoryFilter.VIDEOS),
            now,
        )
        assertThat(videos.map { it.record.id.value }).containsExactly("video")
        val files = BackupGalleryQuerying.apply(
            items,
            BackupGalleryQuery(category = BackupCategoryFilter.FILES),
            now,
        )
        assertThat(files).isEmpty()

        val search = BackupGalleryQuerying.apply(items, BackupGalleryQuery(search = "  trip "), now)
        assertThat(search.map { it.record.id.value }).containsExactly("video")
        val mimeSearch = BackupGalleryQuerying.apply(items, BackupGalleryQuery(search = "png"), now)
        assertThat(mimeSearch.map { it.record.id.value }).containsExactly("recent")

        val last7 = BackupGalleryQuerying.apply(items, BackupGalleryQuery(dateFilter = BackupDateFilter.LAST_7_DAYS), now)
        assertThat(last7.map { it.record.id.value }).containsExactly("recent", "video").inOrder()
        val last30 = BackupGalleryQuerying.apply(items, BackupGalleryQuery(dateFilter = BackupDateFilter.LAST_30_DAYS), now)
        assertThat(last30.map { it.record.id.value }).containsExactly("recent", "video").inOrder()
        val last12 = BackupGalleryQuerying.apply(items, BackupGalleryQuery(dateFilter = BackupDateFilter.LAST_12_MONTHS), now)
        assertThat(last12.map { it.record.id.value }).containsExactly("recent", "video", "old").inOrder()

        // Date filter falls back to upload time when capture date is missing.
        val noCapture = record(
            id = "uploaded",
            name = "NoCapture.jpg",
            uploadedAt = now - 1 * day,
            captureAt = null,
        )
        val noCaptureItems = listOf(BackupGalleryQuerying.itemFor(noCapture, true))
        val filtered = BackupGalleryQuerying.apply(
            noCaptureItems,
            BackupGalleryQuery(dateFilter = BackupDateFilter.LAST_7_DAYS),
            now,
        )
        assertThat(filtered.map { it.record.id.value }).containsExactly("uploaded")

        assertThat(BackupGalleryQuery().hasActiveFilters).isFalse()
        assertThat(BackupGalleryQuery(search = "x").hasActiveFilters).isTrue()
        assertThat(BackupGalleryQuery(category = BackupCategoryFilter.PHOTOS).hasActiveFilters).isTrue()
        assertThat(BackupGalleryQuery(dateFilter = BackupDateFilter.LAST_7_DAYS).hasActiveFilters).isTrue()
        assertThat(BackupGalleryQuery(sort = BackupSort.OLDEST_FIRST).hasActiveFilters).isFalse()
    }

    @Test
    fun restoreTargetMappingHonorsCategoryAndDownloadsOption() {
        val photo = record(name = "photo.jpg", mime = "image/jpeg")
        val video = record(name = "video.mp4", mime = "video/mp4")
        val file = record(name = "doc.pdf", mime = "application/pdf")
        assertThat(restoreTargetLocationRef(photo, RestoreTargetOption.GALLERY_LOCATION))
            .isEqualTo("mediastore:images:Pictures/FCG")
        assertThat(restoreTargetLocationRef(video, RestoreTargetOption.GALLERY_LOCATION))
            .isEqualTo("mediastore:video:Movies/FCG")
        assertThat(restoreTargetLocationRef(file, RestoreTargetOption.GALLERY_LOCATION))
            .isEqualTo("mediastore:downloads:Download/FCG")
        assertThat(restoreTargetLocationRef(photo, RestoreTargetOption.DOWNLOADS))
            .isEqualTo("mediastore:downloads:Download/FCG")
        assertThat(restoreTargetLocationRef(video, RestoreTargetOption.DOWNLOADS))
            .isEqualTo("mediastore:downloads:Download/FCG")

        assertThat(canUseTargetOption(listOf(photo, video), RestoreTargetOption.GALLERY_LOCATION)).isTrue()
        assertThat(canUseTargetOption(listOf(photo, file), RestoreTargetOption.GALLERY_LOCATION)).isFalse()
        assertThat(canUseTargetOption(listOf(file), RestoreTargetOption.DOWNLOADS)).isTrue()
        assertThat(canUseTargetOption(emptyList(), RestoreTargetOption.GALLERY_LOCATION)).isTrue()

        val plan = RestorePlanUi(backupIds = listOf(photo.id), records = listOf(photo))
        assertThat(plan.targetLocationRef(photo)).isEqualTo("mediastore:images:Pictures/FCG")
        assertThat(plan.copy(targetOption = RestoreTargetOption.DOWNLOADS).targetLocationRef(photo))
            .isEqualTo("mediastore:downloads:Download/FCG")
    }

    @Test
    fun formattingAndCopyHelpersAreTruthful() {
        assertThat(BackupFormatting.formatBytes(null)).isEqualTo("Unknown size")
        assertThat(BackupFormatting.formatBytes(-1)).isEqualTo("Invalid size")
        assertThat(BackupFormatting.formatBytes(0)).isEqualTo("0 B")
        assertThat(BackupFormatting.formatBytes(1023)).isEqualTo("1023 B")
        assertThat(BackupFormatting.formatBytes(1024)).isEqualTo("1.00 KB")
        assertThat(BackupFormatting.formatBytes(5L * 1024 * 1024)).isEqualTo("5.00 MB")
        assertThat(BackupFormatting.formatBytes(512L * 1024 * 1024)).isEqualTo("512 MB")
        assertThat(BackupFormatting.formatBytes(150L * 1024 * 1024)).isEqualTo("150 MB")
        assertThat(BackupFormatting.formatBytes(20L * 1024 * 1024)).isEqualTo("20.0 MB")
        assertThat(BackupFormatting.formatDate(null)).isEqualTo("Unknown date")
        assertThat(BackupFormatting.formatDateTime(null)).isEqualTo("Unknown date")
        assertThat(BackupFormatting.formatDate(0L, ZoneOffset.UTC)).isEqualTo("Jan 1, 1970")
        assertThat(BackupFormatting.formatDateTime(0L, ZoneOffset.UTC)).isEqualTo("Jan 1, 1970 00:00")

        for (policy in NetworkPolicy.entries) {
            assertThat(BackupFormatting.networkPolicyLabel(policy)).isNotEmpty()
            assertThat(BackupFormatting.networkPolicyDescription(policy)).isNotEmpty()
        }
        assertThat(BackupFormatting.networkPolicyLabel(NetworkPolicy.WIFI_ONLY)).doesNotContain("unlimited")
        for (category in MediaCategory.entries) {
            assertThat(BackupFormatting.categoryLabel(category)).isNotEmpty()
        }
        assertThat(BackupFormatting.destinationKindLabel(com.fcg.core.model.DestinationKind.SAVED_MESSAGES))
            .isEqualTo("Saved Messages")
        assertThat(BackupFormatting.destinationKindLabel(com.fcg.core.model.DestinationKind.PRIVATE_CHANNEL))
            .isEqualTo("Private channel")
        for (availability in DestinationAvailability.entries) {
            assertThat(BackupFormatting.destinationAvailabilityLabel(availability)).isNotEmpty()
        }
        for (level in IntegrityLevel.entries) {
            assertThat(BackupFormatting.integrityLabel(level)).isNotEmpty()
        }
        for (state in AuthFlowState.entries) {
            assertThat(BackupFormatting.authStateLabel(state)).isNotEmpty()
            assertThat(BackupFormatting.authStateDescription(state)).isNotEmpty()
        }
        assertThat(BackupFormatting.authStateDescription(AuthFlowState.UNAVAILABLE))
            .contains("no network request")
        assertThat(BackupFormatting.authStateDescription(AuthFlowState.DISCONNECTED))
            .contains("Local Gallery continues to work offline")

        for (reason in AuthUnavailableReason.entries) {
            assertThat(BackupFormatting.authStateLabel(AuthFlowState.UNAVAILABLE, reason)).isNotEmpty()
            assertThat(BackupFormatting.authStateDescription(AuthFlowState.UNAVAILABLE, reason)).isNotEmpty()
            assertThat(BackupFormatting.authStateDescription(AuthFlowState.UNAVAILABLE, reason))
                .doesNotContain("null")
        }
        assertThat(BackupFormatting.authStateLabel(AuthFlowState.UNAVAILABLE, AuthUnavailableReason.NOT_CONFIGURED))
            .isEqualTo("Telegram credentials not configured")
        assertThat(BackupFormatting.authStateDescription(AuthFlowState.UNAVAILABLE, AuthUnavailableReason.NOT_CONFIGURED))
            .contains("compiled without Telegram API credentials")
        assertThat(BackupFormatting.authStateDescription(AuthFlowState.UNAVAILABLE, AuthUnavailableReason.NOT_CONFIGURED))
            .contains("no network request")
        assertThat(BackupFormatting.authStateLabel(AuthFlowState.UNAVAILABLE, AuthUnavailableReason.INVALID_CONFIGURATION))
            .isEqualTo("Telegram configuration invalid")
        assertThat(BackupFormatting.authStateDescription(AuthFlowState.UNAVAILABLE, AuthUnavailableReason.INVALID_CONFIGURATION))
            .contains("credentials compiled into this build are invalid")
        assertThat(BackupFormatting.authStateDescription(AuthFlowState.UNAVAILABLE, AuthUnavailableReason.INVALID_CONFIGURATION))
            .contains("no network request")
        assertThat(BackupFormatting.authStateDescription(AuthFlowState.UNAVAILABLE, AuthUnavailableReason.ACCOUNT_NOT_REGISTERED))
            .contains("does not create Telegram accounts")
        assertThat(BackupFormatting.authStateDescription(AuthFlowState.UNAVAILABLE, AuthUnavailableReason.PREMIUM_PURCHASE_REQUIRED))
            .contains("does not require or initiate Telegram Premium")
        for (reason in listOf(
            AuthUnavailableReason.NOT_CONFIGURED,
            AuthUnavailableReason.INVALID_CONFIGURATION,
            AuthUnavailableReason.NOT_INITIALIZED,
            AuthUnavailableReason.INITIALIZING,
        )) {
            assertThat(BackupFormatting.authUnavailableAllowsReset(reason, "detail")).isFalse()
        }
        for (reason in listOf(
            AuthUnavailableReason.ACCOUNT_NOT_REGISTERED,
            AuthUnavailableReason.QR_CONFIRMATION_REQUIRED,
            AuthUnavailableReason.PREMIUM_PURCHASE_REQUIRED,
            AuthUnavailableReason.UNSUPPORTED_STATE,
        )) {
            assertThat(BackupFormatting.authUnavailableAllowsReset(reason, "detail")).isTrue()
        }
        assertThat(BackupFormatting.authUnavailableAllowsReset(null, null)).isFalse()
        assertThat(BackupFormatting.authUnavailableAllowsReset(null, "Legacy detail")).isTrue()

        val locked = BackupAuthUiState(gateState = GateState.LOCKED)
        assertThat(BackupFormatting.gateMessage(locked)).contains("device screen lock")
        assertThat(BackupFormatting.gateMessage(locked.copy(gateState = GateState.UNLOCKED))).isNull()
        assertThat(BackupFormatting.gateMessage(locked.copy(gateState = GateState.LOCKED_OUT, lockoutRemainingMillis = 1_500)))
            .contains("2 seconds")
        assertThat(BackupFormatting.gateMessage(locked.copy(gateState = GateState.PROVIDER_UNAVAILABLE)))
            .contains("stays locked")

        assertThat(PreflightPresentation.label(PreflightOutcome.Ready)).isEqualTo("Ready")
        assertThat(PreflightPresentation.detail(PreflightOutcome.Ready)).isNull()
        assertThat(PreflightPresentation.isReady(PreflightOutcome.Ready)).isTrue()
        assertThat(PreflightPresentation.isReady(null)).isFalse()
        val blocked = PreflightOutcome.Blocked(ErrorCategory.FILE_TOO_LARGE, "Too large")
        assertThat(PreflightPresentation.label(blocked)).contains(ErrorCategory.FILE_TOO_LARGE.userMessage)
        assertThat(PreflightPresentation.detail(blocked)).isEqualTo("Too large")
        val wait = PreflightOutcome.Wait(ErrorCategory.STORAGE_LOW, "Waiting")
        assertThat(PreflightPresentation.label(wait)).contains(ErrorCategory.STORAGE_LOW.userMessage)
        assertThat(PreflightPresentation.detail(wait)).isEqualTo("Waiting")
    }

    @Test
    fun cacheStateLabelsDescribeRealStatesWithoutPercentages() {
        assertThat(cacheStateLabel(null)).isEqualTo("Not cached")
        assertThat(cacheStateLabel(CacheEntryState.NotCached)).isEqualTo("Not cached")
        assertThat(cacheStateLabel(CacheEntryState.Downloading(512, 1024))).isEqualTo("Downloading original (512 B of 1.00 KB)")
        assertThat(cacheStateLabel(CacheEntryState.Downloading(512, null))).isEqualTo("Downloading original (512 B)")
        val cached = CacheEntryState.Cached(File("x"), 1024, 0, 0, "a".repeat(64))
        assertThat(cacheStateLabel(cached)).contains("Cached · 1.00 KB")
        val failed = CacheEntryState.Failed(ErrorCategory.NETWORK_UNAVAILABLE, "offline")
        assertThat(cacheStateLabel(failed)).contains("Cache download failed")
        assertThat(cacheStateLabel(CacheEntryState.Cancelled)).isEqualTo("Cache download cancelled")
    }

    @Test
    fun stateDerivedPropertiesOnlyExposeConfirmedSelectionsAndDetails() {
        val recordA = record(id = "a")
        val recordB = record(id = "b")
        val dest = BackupDestinationFixtures.eligible()
        val state = BackupUiState(
            destinations = listOf(dest),
            confirmedBackups = listOf(
                BackupGalleryQuerying.itemFor(recordA, true),
                BackupGalleryQuerying.itemFor(recordB, false),
            ),
            selectedBackupIds = setOf(remoteId("b")),
            backupSelectionMode = true,
            backupDetailsId = remoteId("a"),
        )
        assertThat(state.activeDestination?.id).isEqualTo(dest.id)
        assertThat(state.selectedBackups.map { it.record.id }).containsExactly(remoteId("b"))
        assertThat(state.detailsBackup?.record?.id).isEqualTo(remoteId("a"))
        assertThat(state.detailsBackup?.localRelationLabel).isEqualTo("Local and cloud copies")

        val none = state.copy(destinations = listOf(dest.copy(activeForNewWork = false)), backupDetailsId = remoteId("missing"))
        assertThat(none.activeDestination).isNull()
        assertThat(none.detailsBackup).isNull()
    }

    @Test
    fun manualBackupCountsOnlyQueuedAndAlreadyFinishedEntries() {
        val item = com.fcg.app.testItem("1", "photo.jpg")
        val ready = ManualBackupItemUi(item, PreflightOutcome.Ready)
        assertThat(ready.isReady).isTrue()
        assertThat(ManualBackupItemUi(item, PreflightOutcome.Ready, result = "Queued for backup").isReady).isFalse()
        assertThat(ManualBackupItemUi(item, PreflightOutcome.Ready, result = "Already backed up").isReady).isFalse()
        val plan = ManualBackupUiState(
            items = listOf(
                ready,
                ready.copy(item = item.copy(id = com.fcg.core.model.LocalMediaId("2")), result = "Queued for backup"),
                ready.copy(item = item.copy(id = com.fcg.core.model.LocalMediaId("3")), result = "Already backed up"),
                ready.copy(item = item.copy(id = com.fcg.core.model.LocalMediaId("4")), result = "Already queued", resultCategory = null),
            ),
            destination = BackupDestinationFixtures.eligible(),
            destinationProblem = null,
            finished = true,
        )
        assertThat(plan.hasReadyItems).isTrue()
        assertThat(plan.queuedCount).isEqualTo(1)
        assertThat(plan.alreadyCount).isEqualTo(1)
        assertThat(plan.copy(items = plan.items.drop(1)).hasReadyItems).isFalse()
    }

    @Test
    fun recoveryUiPicksLatestScanAndDestinationEligibilityMatchesPolicy() {
        val older = com.fcg.core.database.ArchiveScanRecord(
            id = com.fcg.core.model.ArchiveScanId("scan-1"),
            destinationId = DestinationId("dst_test"),
            state = com.fcg.core.database.ArchiveScanState.COMPLETED,
            startedAtMillis = 100,
            completedAtMillis = 200,
            nextPageToken = null,
            pagesScanned = 1,
            itemsSeen = 1,
            itemsReconstructed = 1,
            lastErrorCategory = null,
            redactedDetail = null,
            updatedAtMillis = 200,
        )
        val newer = older.copy(
            id = com.fcg.core.model.ArchiveScanId("scan-2"),
            startedAtMillis = 300,
            updatedAtMillis = 400,
        )
        val recovery = RecoveryUiState(scanRecords = listOf(newer, older))
        assertThat(recovery.latestScan?.id?.value).isEqualTo("scan-2")
        assertThat(RecoveryUiState().latestScan).isNull()

        val eligible = BackupDestinationFixtures.eligible()
        assertThat(DestinationEligibility.isEligible(eligible)).isTrue()
        assertThat(DestinationEligibility.ineligibilityReason(eligible)).isNull()
        val unavailable = eligible.copy(availability = DestinationAvailability.UNAVAILABLE)
        assertThat(DestinationEligibility.isEligible(unavailable)).isFalse()
        assertThat(DestinationEligibility.ineligibilityReason(unavailable)).isNotNull()
        assertThat(DestinationEligibility.isEligible(eligible.copy(canPost = false))).isFalse()
        assertThat(
            DestinationEligibility.isEligible(
                eligible.copy(capabilities = eligible.capabilities.copy(canUploadOriginal = false)),
            ),
        ).isFalse()
    }
}

internal object BackupDestinationFixtures {
    fun eligible(
        id: String = "dst_test",
        active: Boolean = true,
        availability: DestinationAvailability = DestinationAvailability.AVAILABLE,
    ): com.fcg.core.model.BackupDestination = com.fcg.core.model.BackupDestination(
        id = DestinationId(id),
        provider = "fake-test-double",
        accountRef = "fake-account-1",
        kind = com.fcg.core.model.DestinationKind.PRIVATE_CHANNEL,
        remotePeerId = "peer-1",
        displayName = "Synthetic test destination",
        capabilities = com.fcg.core.model.DestinationCapabilities(
            canUploadOriginal = true,
            canDownloadOriginal = true,
            canEnumerateHistory = true,
            canDelete = true,
            canVerifyRemoteSize = true,
            canVerifyRemoteSha256 = true,
            maxUploadBytes = 10_000_000,
            maxDownloadBytes = 10_000_000,
        ),
        membershipConfirmed = true,
        canPost = true,
        canReadHistory = true,
        availability = availability,
        lastVerifiedAtMillis = 1_700_000_000_000L,
        activeForNewWork = active,
    )
}

internal fun remoteId(value: String) = RemoteBackupId(value)

internal fun sampleRule(
    id: String = "rule-1",
    name: String = "Camera photos",
    enabled: Boolean = true,
    confirmed: Boolean = enabled,
    includeExisting: Boolean = false,
    includeHidden: Boolean = false,
    categories: Set<MediaCategory> = setOf(MediaCategory.PHOTO, MediaCategory.VIDEO),
    folders: Set<String> = emptySet(),
    excluded: Set<String> = emptySet(),
    networkPolicy: NetworkPolicy = NetworkPolicy.WIFI_ONLY,
    chargingOnly: Boolean = false,
    now: Long = 1_700_000_000_000L,
): BackupRule = BackupRule(
    id = BackupRuleId(id),
    name = name,
    folderIds = folders,
    categories = categories,
    excludedFolderIds = excluded,
    networkPolicy = networkPolicy,
    chargingOnly = chargingOnly,
    includeExistingMedia = includeExisting,
    includeHidden = includeHidden,
    enabled = enabled,
    confirmedAtMillis = if (confirmed) now else null,
    createdAtMillis = now,
    updatedAtMillis = now,
)
