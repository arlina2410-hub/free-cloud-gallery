package com.fcg.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PolicyAndPreflightTest {
    private val now = 500_000L

    private fun localItem(
        id: String = "local-1",
        hidden: Boolean = false,
        mime: String = "image/jpeg",
        folderId: String? = "folder-camera",
        size: Long? = 1_000,
        access: LocalAccessState = LocalAccessState.ACCESSIBLE,
        permission: MediaPermissionState = MediaPermissionState.FULL,
        sha: String? = null,
        modified: Long? = 1234,
    ) = LocalMediaItem(
        id = LocalMediaId(id),
        sourceKind = LocalSourceKind.MEDIASTORE,
        sourceIdentity = "mediastore:$id",
        contentUri = "content://media/external/images/media/1",
        accessState = access,
        permissionState = permission,
        displayName = "photo.jpg",
        mimeType = mime,
        sizeBytes = size,
        dateModifiedMillis = modified,
        sha256 = sha,
        hashState = if (sha != null) HashState.COMPUTED else HashState.NOT_COMPUTED,
        hidden = hidden,
        folderId = folderId,
        folderName = "Camera",
        lastIndexedAtMillis = now,
    )

    private fun destination(
        kind: DestinationKind = DestinationKind.PRIVATE_CHANNEL,
        membership: Boolean = true,
        canPost: Boolean = true,
        availability: DestinationAvailability = DestinationAvailability.AVAILABLE,
        active: Boolean = true,
        canUpload: Boolean = true,
        canDownload: Boolean = true,
        maxUpload: Long? = 10_000,
        maxDownload: Long? = 10_000,
        canVerifySize: Boolean = true,
        canVerifySha: Boolean = false,
        canEnumerate: Boolean = true,
    ) = BackupDestination(
        id = DestinationId("dest-1"),
        provider = "unconfigured-test-double",
        accountRef = "account-ref",
        kind = kind,
        remotePeerId = "peer-1",
        displayName = "My Private Channel",
        capabilities = DestinationCapabilities(
            canUploadOriginal = canUpload,
            canDownloadOriginal = canDownload,
            canEnumerateHistory = canEnumerate,
            canDelete = true,
            canVerifyRemoteSize = canVerifySize,
            canVerifyRemoteSha256 = canVerifySha,
            maxUploadBytes = maxUpload,
            maxDownloadBytes = maxDownload,
        ),
        membershipConfirmed = membership,
        canPost = canPost,
        canReadHistory = canEnumerate,
        availability = availability,
        lastVerifiedAtMillis = now,
        activeForNewWork = active,
    )

    private fun backup(
        id: String = "backup-1",
        localId: String? = "local-1",
        sha: String? = null,
        size: Long = 1_000,
        modified: Long? = 1234,
        status: RemoteBackupStatus = RemoteBackupStatus.CONFIRMED,
    ) = RemoteBackupRecord(
        id = RemoteBackupId(id),
        localMediaId = localId?.let(::LocalMediaId),
        destinationId = DestinationId("dest-1"),
        remoteReference = RemoteReference(
            destinationId = DestinationId("dest-1"),
            remotePeerId = "peer-1",
            remoteMessageId = "message-$id",
            remoteFileSizeBytes = size,
        ),
        sourceIdentity = "mediastore:local-1",
        originalDisplayName = "photo.jpg",
        originalMimeType = "image/jpeg",
        originalSizeBytes = size,
        uploadedAtMillis = now,
        originalSha256 = sha,
        integrity = IntegrityEvidence(
            level = if (sha != null) IntegrityLevel.SHA256_VERIFIED else IntegrityLevel.SIZE_VERIFIED,
            verifiedAtMillis = now,
        ),
        status = status,
        confirmedAtMillis = if (status == RemoteBackupStatus.CONFIRMED) now else now,
        sourceSizeBytes = size,
        sourceDateModifiedMillis = modified,
    )

    private fun rule(
        id: String = "rule-1",
        folders: Set<String> = setOf("folder-camera"),
        categories: Set<MediaCategory> = setOf(MediaCategory.PHOTO, MediaCategory.VIDEO),
        excluded: Set<String> = emptySet(),
        enabled: Boolean = true,
        includeExisting: Boolean = false,
        includeHidden: Boolean = false,
        chargingOnly: Boolean = false,
    ) = BackupRule(
        id = BackupRuleId(id),
        name = "Camera backup",
        folderIds = folders,
        categories = categories,
        excludedFolderIds = excluded,
        networkPolicy = NetworkPolicy.WIFI_ONLY,
        chargingOnly = chargingOnly,
        includeExistingMedia = includeExisting,
        includeHidden = includeHidden,
        enabled = enabled,
        confirmedAtMillis = if (enabled) now else null,
        createdAtMillis = now,
    )

    @Test
    fun networkPolicyMatrixNeverSilentlyUsesMobileData() {
        assertThat(NetworkPolicyEvaluator.evaluate(NetworkPolicy.WIFI_ONLY, NetworkState.UNMETERED).allowed).isTrue()
        assertThat(NetworkPolicyEvaluator.evaluate(NetworkPolicy.WIFI_ONLY, NetworkState.METERED).allowed).isFalse()
        assertThat(NetworkPolicyEvaluator.evaluate(NetworkPolicy.WIFI_AND_MOBILE, NetworkState.METERED).allowed).isTrue()
        assertThat(NetworkPolicyEvaluator.evaluate(NetworkPolicy.WIFI_AND_MOBILE, NetworkState.UNMETERED).allowed).isTrue()
        assertThat(NetworkPolicyEvaluator.evaluate(NetworkPolicy.MOBILE_DATA_DISABLED, NetworkState.METERED).allowed).isFalse()
        assertThat(NetworkPolicyEvaluator.evaluate(NetworkPolicy.MOBILE_DATA_DISABLED, NetworkState.UNMETERED).allowed).isTrue()
        assertThat(NetworkPolicyEvaluator.evaluate(NetworkPolicy.WIFI_AND_MOBILE, NetworkState.OFFLINE).category)
            .isEqualTo(ErrorCategory.NETWORK_UNAVAILABLE)
        assertThat(NetworkPolicyEvaluator.evaluate(NetworkPolicy.WIFI_AND_MOBILE, NetworkState.UNKNOWN).allowed).isFalse()
        assertThat(
            NetworkPolicyEvaluator.evaluate(
                NetworkPolicy.WIFI_AND_MOBILE,
                NetworkState.UNMETERED,
                chargingOnly = true,
                isCharging = false,
            ).category,
        ).isEqualTo(ErrorCategory.CHARGING_REQUIRED)
        assertThat(
            NetworkPolicyEvaluator.evaluate(
                NetworkPolicy.WIFI_AND_MOBILE,
                NetworkState.UNMETERED,
                chargingOnly = true,
                isCharging = true,
            ).allowed,
        ).isTrue()
    }

    @Test
    fun manualSelectionRequiresExplicitSelectionAndNeverAutoUploads() {
        val item = localItem()
        assertThat(BackupPolicyEngine.evaluateManual(item, explicitlySelected = false).eligible).isFalse()
        assertThat(BackupPolicyEngine.evaluateManual(item, explicitlySelected = true).eligible).isTrue()
        assertThat(
            BackupPolicyEngine.evaluateManual(
                item.copy(accessState = LocalAccessState.MISSING),
                explicitlySelected = true,
            ).eligible,
        ).isFalse()
    }

    @Test
    fun automaticRuleRespectsConfirmedRulesFoldersCategoriesAndCourseDefaults() {
        val item = localItem()
        assertThat(BackupPolicyEngine.evaluateAutomatic(item, emptyList(), isNewlyDiscovered = true).eligible).isFalse()
        assertThat(
            BackupPolicyEngine.evaluateAutomatic(item, listOf(rule(enabled = false)), isNewlyDiscovered = true).eligible,
        ).isFalse()
        assertThat(
            BackupPolicyEngine.evaluateAutomatic(item, listOf(rule()), isNewlyDiscovered = true).eligible,
        ).isTrue()
        assertThat(
            BackupPolicyEngine.evaluateAutomatic(item, listOf(rule()), isNewlyDiscovered = false).eligible,
        ).isFalse()
        assertThat(
            BackupPolicyEngine.evaluateAutomatic(
                item,
                listOf(rule(includeExisting = true)),
                isNewlyDiscovered = false,
            ).eligible,
        ).isTrue()
        assertThat(
            BackupPolicyEngine.evaluateAutomatic(
                localItem(folderId = "folder-other"),
                listOf(rule()),
                isNewlyDiscovered = true,
            ).eligible,
        ).isFalse()
        assertThat(
            BackupPolicyEngine.evaluateAutomatic(
                localItem(mime = "video/mp4"),
                listOf(rule(categories = setOf(MediaCategory.PHOTO))),
                isNewlyDiscovered = true,
            ).eligible,
        ).isFalse()
        assertThat(
            BackupPolicyEngine.evaluateAutomatic(
                localItem(folderId = "folder-camera"),
                listOf(rule(excluded = setOf("folder-camera"))),
                isNewlyDiscovered = true,
            ).eligible,
        ).isFalse()
    }

    @Test
    fun hiddenItemsAreExcludedFromAutomaticBackupByDefault() {
        val hidden = localItem(hidden = true)
        assertThat(BackupPolicyEngine.evaluateAutomatic(hidden, listOf(rule()), isNewlyDiscovered = true).eligible).isFalse()
        assertThat(
            BackupPolicyEngine.evaluateAutomatic(
                hidden,
                listOf(rule(includeHidden = true)),
                isNewlyDiscovered = true,
            ).eligible,
        ).isTrue()
    }

    @Test
    fun destinationPolicyRejectsUnverifiedOrPublicLikeSubstitution() {
        assertThat(DestinationSelectionPolicy.validate(DestinationKind.SAVED_MESSAGES, true, true, true, DestinationAvailability.AVAILABLE).selectable)
            .isTrue()
        assertThat(DestinationSelectionPolicy.validate(DestinationKind.PRIVATE_CHANNEL, false, true, true, DestinationAvailability.AVAILABLE).selectable)
            .isFalse()
        assertThat(DestinationSelectionPolicy.validate(DestinationKind.PRIVATE_CHANNEL, true, false, true, DestinationAvailability.AVAILABLE).selectable)
            .isFalse()
        assertThat(DestinationSelectionPolicy.validate(DestinationKind.PRIVATE_CHANNEL, true, true, false, DestinationAvailability.AVAILABLE).selectable)
            .isFalse()
        assertThat(DestinationSelectionPolicy.validate(DestinationKind.PRIVATE_CHANNEL, true, true, true, DestinationAvailability.PERMISSION_DENIED).selectable)
            .isFalse()
    }

    @Test
    fun uploadPreflightBlocksWithoutAlteringAndChecksRealLimit() {
        val item = localItem(size = 1_000)
        val dest = destination(maxUpload = 1_000)
        assertThat(UploadPreflight.evaluate(item, dest)).isEqualTo(PreflightOutcome.Ready)
        val tooLarge = UploadPreflight.evaluate(localItem(size = 1_001), dest)
        assertThat(tooLarge).isInstanceOf(PreflightOutcome.Blocked::class.java)
        assertThat((tooLarge as PreflightOutcome.Blocked).category).isEqualTo(ErrorCategory.FILE_TOO_LARGE)
        val unknownLimit = UploadPreflight.evaluate(item, destination(maxUpload = null))
        assertThat((unknownLimit as PreflightOutcome.Blocked).category).isEqualTo(ErrorCategory.CAPABILITY_UNKNOWN)
        val denied = UploadPreflight.evaluate(localItem(permission = MediaPermissionState.DENIED), dest)
        assertThat((denied as PreflightOutcome.Blocked).category).isEqualTo(ErrorCategory.PERMISSION_REVOKED)
        val missing = UploadPreflight.evaluate(localItem(access = LocalAccessState.MISSING), dest)
        assertThat((missing as PreflightOutcome.Blocked).category).isEqualTo(ErrorCategory.LOCAL_SOURCE_MISSING)
        val inactive = UploadPreflight.evaluate(item, destination(active = false))
        assertThat((inactive as PreflightOutcome.Blocked).category).isEqualTo(ErrorCategory.DESTINATION_UNAVAILABLE)
        val unavailable = UploadPreflight.evaluate(item, destination(availability = DestinationAvailability.UNAVAILABLE))
        assertThat((unavailable as PreflightOutcome.Blocked).category).isEqualTo(ErrorCategory.DESTINATION_UNAVAILABLE)
    }

    @Test
    fun restorePreflightChecksConfirmationLimitsStorageAndDuplicates() {
        val remote = backup()
        val dest = destination(maxDownload = 1_000)
        val ready = RestorePreflight.evaluate(RestorePreflightInput(remote, dest, availableStorageBytes = 10_000))
        assertThat(ready).isEqualTo(PreflightOutcome.Ready)
        val notConfirmed = RestorePreflight.evaluate(
            RestorePreflightInput(remote.copy(status = RemoteBackupStatus.REMOTE_UNAVAILABLE, confirmedAtMillis = now), dest, 10_000),
        )
        assertThat((notConfirmed as PreflightOutcome.Blocked).category).isEqualTo(ErrorCategory.REMOTE_UNAVAILABLE)
        val tooLarge = RestorePreflight.evaluate(
            RestorePreflightInput(backup(size = 2_000), destination(maxDownload = 1_000), 10_000),
        )
        assertThat((tooLarge as PreflightOutcome.Blocked).category).isEqualTo(ErrorCategory.FILE_TOO_LARGE)
        val storageLow = RestorePreflight.evaluate(RestorePreflightInput(remote, dest, availableStorageBytes = 10))
        assertThat((storageLow as PreflightOutcome.Blocked).category).isEqualTo(ErrorCategory.STORAGE_LOW)
        val duplicate = RestorePreflight.evaluate(
            RestorePreflightInput(remote, dest, 10_000, existingLocalCopyForSameTarget = true),
        )
        assertThat((duplicate as PreflightOutcome.Blocked).category).isEqualTo(ErrorCategory.LOCAL_DESTINATION_CONFLICT)
        val explicitDuplicate = RestorePreflight.evaluate(
            RestorePreflightInput(
                remote,
                dest,
                10_000,
                existingLocalCopyForSameTarget = true,
                explicitDuplicateRequested = true,
            ),
        )
        assertThat(explicitDuplicate).isEqualTo(PreflightOutcome.Ready)
        val noDownload = RestorePreflight.evaluate(
            RestorePreflightInput(remote, destination(canDownload = false), 10_000),
        )
        assertThat((noDownload as PreflightOutcome.Blocked).category).isEqualTo(ErrorCategory.DESTINATION_UNAVAILABLE)
    }

    @Test
    fun restorePreflightRequiresDownloadCapabilityNotUploadOrActiveWork() {
        val remote = backup()
        val downloadOnly = destination(
            canPost = false,
            canUpload = false,
            canDownload = true,
            active = false,
        )
        assertThat(downloadOnly.canAcceptNewWork).isFalse()
        assertThat(
            RestorePreflight.evaluate(RestorePreflightInput(remote, downloadOnly, availableStorageBytes = 10_000)),
        ).isEqualTo(PreflightOutcome.Ready)
        assertThat(
            DestinationSelectionPolicy.validateForRestore(
                kind = DestinationKind.PRIVATE_CHANNEL,
                membershipConfirmed = true,
                canDownloadOriginal = true,
                availability = DestinationAvailability.AVAILABLE,
            ).selectable,
        ).isTrue()
        val unverifiedMembership = RestorePreflight.evaluate(
            RestorePreflightInput(remote, downloadOnly.copy(membershipConfirmed = false), 10_000),
        )
        assertThat((unverifiedMembership as PreflightOutcome.Blocked).category)
            .isEqualTo(ErrorCategory.DESTINATION_UNAVAILABLE)
        val unavailable = RestorePreflight.evaluate(
            RestorePreflightInput(remote, downloadOnly.copy(availability = DestinationAvailability.UNAVAILABLE), 10_000),
        )
        assertThat((unavailable as PreflightOutcome.Blocked).category)
            .isEqualTo(ErrorCategory.DESTINATION_UNAVAILABLE)
    }
}
