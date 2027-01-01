package com.fcg.core.model

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import java.io.InputStream
import org.junit.Test

class IntegrityAndCopySemanticsTest {
    private val now = 900_000L

    private fun local(
        id: String = "local-1",
        hidden: Boolean = false,
        size: Long? = 100,
        modified: Long? = 50,
        sha: String? = null,
    ) = LocalMediaItem(
        id = LocalMediaId(id),
        sourceKind = LocalSourceKind.MEDIASTORE,
        sourceIdentity = "mediastore:$id",
        displayName = "photo.jpg",
        mimeType = "image/jpeg",
        sizeBytes = size,
        dateModifiedMillis = modified,
        sha256 = sha,
        hashState = if (sha != null) HashState.COMPUTED else HashState.NOT_COMPUTED,
        hidden = hidden,
        lastIndexedAtMillis = now,
    )

    private fun backup(
        id: String = "backup-1",
        localId: String? = "local-1",
        sha: String? = null,
        size: Long = 100,
        modified: Long? = 50,
        status: RemoteBackupStatus = RemoteBackupStatus.CONFIRMED,
    ) = RemoteBackupRecord(
        id = RemoteBackupId(id),
        localMediaId = localId?.let(::LocalMediaId),
        destinationId = DestinationId("dest-1"),
        remoteReference = RemoteReference(DestinationId("dest-1"), "peer", "msg-$id"),
        originalDisplayName = "photo.jpg",
        originalSizeBytes = size,
        uploadedAtMillis = now,
        originalSha256 = sha,
        integrity = IntegrityEvidence(IntegrityLevel.REMOTE_ACCEPTED, null, now),
        status = status,
        confirmedAtMillis = if (status == RemoteBackupStatus.CONFIRMED) now else now,
        sourceSizeBytes = size,
        sourceDateModifiedMillis = modified,
    )

    @Test
    fun hidingChangesOnlyLocalVisibilityFlag() {
        val original = local()
        val hidden = CopyRelationshipPolicy.hide(original)
        assertThat(hidden.hidden).isTrue()
        assertThat(hidden.id).isEqualTo(original.id)
        assertThat(hidden.sizeBytes).isEqualTo(original.sizeBytes)
        assertThat(hidden.displayName).isEqualTo(original.displayName)
        assertThat(CopyRelationshipPolicy.unhide(hidden).hidden).isFalse()
        val remote = backup()
        assertThat(remote.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(remote.isConfirmed).isTrue()
    }

    @Test
    fun localDeletionDetachesRemoteCopyWithoutDeletingIt() {
        val backups = listOf(backup(), backup(id = "backup-2", localId = "local-2"))
        val after = CopyRelationshipPolicy.detachRemoteCopiesOnLocalDeletion(LocalMediaId("local-1"), backups)
        assertThat(after[0].localMediaId).isNull()
        assertThat(after[0].status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(after[0].isConfirmed).isTrue()
        assertThat(after[1].localMediaId).isEqualTo(LocalMediaId("local-2"))
        assertThat(CopyRelationshipPolicy.cloudOnly(after)).containsExactly(after[0])
        assertThat(BackupGalleryFilter.confirmedOnly(after)).hasSize(2)
    }

    @Test
    fun remoteDeletionLeavesLocalRecordUntouched() {
        val remote = backup()
        val local = local()
        val after = CopyRelationshipPolicy.markRemoteDeleted(remote.id, listOf(remote), now + 1)
        assertThat(after.single().status).isEqualTo(RemoteBackupStatus.DELETED_REMOTE)
        assertThat(local.displayName).isEqualTo("photo.jpg")
        assertThat(BackupGalleryFilter.confirmedOnly(after)).isEmpty()
        assertThat(CopyRelationshipPolicy.relationFor(local, after)).isEqualTo(LocalBackupRelation.REMOTE_UNAVAILABLE)
    }

    @Test
    fun deletedRemoteStatusIsTerminalAndCannotBeRevived() {
        val confirmed = backup()
        val unavailable = confirmed.markRemoteUnavailable(now + 1)
        assertThat(unavailable.status).isEqualTo(RemoteBackupStatus.REMOTE_UNAVAILABLE)
        assertThat(unavailable.lastVerifiedAtMillis).isEqualTo(now + 1)
        val reverified = unavailable.markRemoteVerified(now + 2)
        assertThat(reverified.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(reverified.confirmedAtMillis).isEqualTo(now)
        assertThat(reverified.lastVerifiedAtMillis).isEqualTo(now + 2)

        val deleted = reverified.markDeletedRemote(now + 3)
        assertThat(deleted.status).isEqualTo(RemoteBackupStatus.DELETED_REMOTE)
        assertThat(deleted.lastVerifiedAtMillis).isEqualTo(now + 3)
        assertThat(deleted.canChangeRemoteStatus()).isFalse()
        assertThat(deleted.markRemoteVerified(now + 4)).isSameInstanceAs(deleted)
        assertThat(deleted.markRemoteUnavailable(now + 5)).isSameInstanceAs(deleted)
        assertThat(deleted.markDeletedRemote(now + 6)).isSameInstanceAs(deleted)
        assertThat(CopyRelationshipPolicy.markRemoteDeleted(deleted.id, listOf(deleted), now + 7).single())
            .isSameInstanceAs(deleted)
    }

    @Test
    fun localChangedDetectedBySizeDateOrHashAndRelationIsReported() {
        val remote = backup(size = 100, modified = 50)
        assertThat(CopyRelationshipPolicy.localChangedSinceBackup(local(size = 100, modified = 50), remote)).isFalse()
        assertThat(CopyRelationshipPolicy.localChangedSinceBackup(local(size = 101, modified = 50), remote)).isTrue()
        assertThat(CopyRelationshipPolicy.localChangedSinceBackup(local(size = 100, modified = 51), remote)).isTrue()
        assertThat(CopyRelationshipPolicy.relationFor(local(size = 100, modified = 50), listOf(remote)))
            .isEqualTo(LocalBackupRelation.BACKED_UP)
        assertThat(CopyRelationshipPolicy.relationFor(local(size = 101, modified = 50), listOf(remote)))
            .isEqualTo(LocalBackupRelation.LOCAL_CHANGED)
        assertThat(CopyRelationshipPolicy.relationFor(local(size = 100, modified = 50), emptyList()))
            .isEqualTo(LocalBackupRelation.NOT_BACKED_UP)

        val shaA = "a".repeat(64)
        val shaB = "b".repeat(64)
        val hashedRemote = backup(sha = shaA)
        assertThat(CopyRelationshipPolicy.localChangedSinceBackup(local(sha = shaA), hashedRemote)).isFalse()
        assertThat(CopyRelationshipPolicy.localChangedSinceBackup(local(sha = shaB), hashedRemote)).isTrue()
    }

    @Test
    fun sha256StreamsAndMatchesKnownVector() {
        val input = ByteArrayInputStream("abc".toByteArray())
        assertThat(Sha256.hex(input)).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        assertThat(Sha256.hex(ByteArray(0))).isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855")
        assertThat(Sha256.hex("abc".toByteArray())).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    }

    @Test
    fun sha256StreamContinuesAfterZeroLengthRead() {
        val input = object : InputStream() {
            private val bytes = "abc".toByteArray()
            private var offset = 0
            private var zeroReadPending = true

            override fun read(): Int {
                if (offset >= bytes.size) return -1
                return bytes[offset++].toInt() and 0xff
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (zeroReadPending) {
                    zeroReadPending = false
                    return 0
                }
                if (offset >= bytes.size) return -1
                val count = minOf(len, bytes.size - offset)
                System.arraycopy(bytes, offset, b, off, count)
                offset += count
                return count
            }
        }
        assertThat(Sha256.hex(input))
            .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    }

    @Test
    fun integrityEvaluatorReportsHonestStrongestEvidence() {
        val sha = "a".repeat(64)
        val caps = DestinationCapabilities(canVerifyRemoteSize = true, canVerifyRemoteSha256 = true)
        val hashVerified = IntegrityVerifier.evaluateRemoteUpload(
            localSizeBytes = 10,
            localSha256 = sha,
            remote = RemoteFileMetadata(sizeBytes = 10, sha256 = sha),
            capabilities = caps,
            nowMillis = now,
        )
        assertThat(hashVerified.mismatch).isFalse()
        assertThat(hashVerified.evidence?.level).isEqualTo(IntegrityLevel.SHA256_VERIFIED)

        val sizeVerified = IntegrityVerifier.evaluateRemoteUpload(10, sha, RemoteFileMetadata(sizeBytes = 10), caps, now)
        assertThat(sizeVerified.evidence?.level).isEqualTo(IntegrityLevel.SIZE_VERIFIED)

        val acceptedOnly = IntegrityVerifier.evaluateRemoteUpload(
            10,
            sha,
            RemoteFileMetadata(),
            DestinationCapabilities(),
            now,
        )
        assertThat(acceptedOnly.mismatch).isFalse()
        assertThat(acceptedOnly.evidence?.level).isEqualTo(IntegrityLevel.REMOTE_ACCEPTED)
        assertThat(acceptedOnly.evidence?.detail).contains("does not support")

        val hashMismatch = IntegrityVerifier.evaluateRemoteUpload(
            10,
            sha,
            RemoteFileMetadata(sizeBytes = 10, sha256 = "b".repeat(64)),
            caps,
            now,
        )
        assertThat(hashMismatch.mismatch).isTrue()
        assertThat(hashMismatch.evidence).isNull()

        val sizeMismatch = IntegrityVerifier.evaluateRemoteUpload(
            10,
            sha,
            RemoteFileMetadata(sizeBytes = 11),
            caps,
            now,
        )
        assertThat(sizeMismatch.mismatch).isTrue()
    }

    @Test
    fun restoreIntegrityRequiresMatchingSizeAndHashWhenAvailable() {
        val sha = "a".repeat(64)
        assertThat(IntegrityVerifier.verifyRestoredContent(10, sha, 10, sha)).isTrue()
        assertThat(IntegrityVerifier.verifyRestoredContent(10, null, 10, null)).isTrue()
        assertThat(IntegrityVerifier.verifyRestoredContent(10, sha, 11, sha)).isFalse()
        assertThat(IntegrityVerifier.verifyRestoredContent(10, sha, 10, "b".repeat(64))).isFalse()
        assertThat(IntegrityVerifier.verifyRestoredContent(10, sha, 10, null)).isFalse()
    }

    @Test
    fun archiveMarkerRoundTripsWithoutSensitiveFieldsAndRejectsMalformedInput() {
        val marker = ArchiveMarker(
            backupId = RemoteBackupId("rb_abc123"),
            originalDisplayName = "Holiday photo (1).jpg",
            originalSizeBytes = 123_456,
            originalSha256 = "A".repeat(64),
            originalMimeType = "image/jpeg",
            originalCaptureDateMillis = 1_700_000_000_000L,
        )
        val encoded = ArchiveMarkerCodec.encode(marker)
        assertThat(encoded).startsWith("FCG1|")
        assertThat(encoded.length).isAtMost(ArchiveMarkerCodec.MAX_MARKER_LENGTH)
        assertThat(encoded).doesNotContain("content://")
        assertThat(encoded).doesNotContain("GPS")
        val decoded = ArchiveMarkerCodec.decode(encoded)
        assertThat(decoded).isEqualTo(marker.copy(originalSha256 = "a".repeat(64)))
        assertThat(ArchiveMarkerCodec.decode(null)).isNull()
        assertThat(ArchiveMarkerCodec.decode("not-a-marker")).isNull()
        assertThat(ArchiveMarkerCodec.decode(encoded.replace("v=1", "v=99"))).isNull()
        assertThat(ArchiveMarkerCodec.decode("FCG1|v=1|id=x|size=-1|sha=${"a".repeat(64)}|name=YQ")).isNull()
        assertThat(ArchiveMarkerCodec.decode("FCG1|v=1|id=x|size=1|sha=zz|name=YQ")).isNull()
    }

    @Test
    fun archiveReconstructionBuildsCloudOnlyConfirmedRecord() {
        val marker = ArchiveMarker(
            backupId = RemoteBackupId("rb_reconstructed"),
            originalDisplayName = "clip.mp4",
            originalSizeBytes = 500,
            originalSha256 = "c".repeat(64),
            originalMimeType = "video/mp4",
        )
        val reference = RemoteReference(
            destinationId = DestinationId("dest-1"),
            remotePeerId = "peer-1",
            remoteMessageId = "remote-message-1",
            remoteFileReference = "remote-file-1",
            remoteFileSizeBytes = 500,
        )
        val record = ArchiveReconstructionPolicy.recordFromMarker(
            marker,
            reference,
            DestinationId("dest-1"),
            uploadedAtMillis = now,
            persistedAtMillis = now + 1,
        )
        assertThat(record).isNotNull()
        assertThat(record!!.localMediaId).isNull()
        assertThat(record.status).isEqualTo(RemoteBackupStatus.CONFIRMED)
        assertThat(record.integrity.level).isEqualTo(IntegrityLevel.REMOTE_ACCEPTED)
        assertThat(record.originalDisplayName).isEqualTo("clip.mp4")
        val mismatch = ArchiveReconstructionPolicy.recordFromMarker(
            marker,
            reference.copy(remoteFileSizeBytes = 501),
            DestinationId("dest-1"),
            now,
            now,
        )
        assertThat(mismatch).isNull()
        val wrongDestination = ArchiveReconstructionPolicy.recordFromMarker(
            marker,
            reference,
            DestinationId("dest-other"),
            now,
            now,
        )
        assertThat(wrongDestination).isNull()
        val missingFileReference = ArchiveReconstructionPolicy.recordFromMarker(
            marker,
            reference.copy(remoteFileReference = null),
            DestinationId("dest-1"),
            now,
            now,
        )
        assertThat(missingFileReference).isNull()
        val blankFileReference = ArchiveReconstructionPolicy.recordFromMarker(
            marker,
            reference.copy(remoteFileReference = "   "),
            DestinationId("dest-1"),
            now,
            now,
        )
        assertThat(blankFileReference).isNull()
    }

    @Test
    fun restoreFilenameSanitizationBlocksTraversalAndDeduplicates() {
        assertThat(RestoreFileNamePolicy.sanitize("../../etc/passwd")).isEqualTo("passwd")
        assertThat(RestoreFileNamePolicy.sanitize("..\\..\\evil.jpg")).isEqualTo("evil.jpg")
        assertThat(RestoreFileNamePolicy.sanitize("..")).isEqualTo("fcg_restored")
        assertThat(RestoreFileNamePolicy.sanitize("bad\u0000name\n.jpg")).isEqualTo("badname.jpg")
        assertThat(RestoreFileNamePolicy.isSafeFileName("photo.jpg")).isTrue()
        assertThat(RestoreFileNamePolicy.isSafeFileName("../photo.jpg")).isFalse()
        assertThat(RestoreFileNamePolicy.isSafeFileName(" ")).isFalse()
        assertThat(RestoreFileNamePolicy.uniqueName("photo.jpg", setOf("photo.jpg", "Photo (2).jpg")))
            .isEqualTo("photo (3).jpg")
        assertThat(RestoreFileNamePolicy.uniqueName("photo.jpg", emptySet())).isEqualTo("photo.jpg")
        val longName = "a".repeat(500) + ".jpg"
        val sanitized = RestoreFileNamePolicy.sanitize(longName)
        assertThat(sanitized.endsWith(".jpg")).isTrue()
        assertThat(sanitized.toByteArray().size).isAtMost(220)
    }

    @Test
    fun idempotencyKeysPreventImplicitDuplicatesButAllowChangedContentAndExplicitVersions() {
        val dest = DestinationId("dest-1")
        val otherDest = DestinationId("dest-2")
        val fingerprint = SourceFingerprint("mediastore:1", "a".repeat(64), 100)
        val key = IdempotencyKeys.upload(dest, fingerprint)
        assertThat(IdempotencyKeys.upload(dest, fingerprint)).isEqualTo(key)
        assertThat(IdempotencyKeys.upload(otherDest, fingerprint)).isNotEqualTo(key)
        assertThat(IdempotencyKeys.upload(dest, fingerprint.copy(sha256 = "b".repeat(64)))).isNotEqualTo(key)
        assertThat(IdempotencyKeys.upload(dest, fingerprint.copy(sizeBytes = 101))).isNotEqualTo(key)
        assertThat(IdempotencyKeys.upload(dest, fingerprint, explicitNewVersionNonce = "user-request-1"))
            .isNotEqualTo(key)
        assertThat(IdempotencyKeys.upload(dest, fingerprint, explicitNewVersionNonce = "user-request-1"))
            .isEqualTo(IdempotencyKeys.upload(dest, fingerprint, explicitNewVersionNonce = "user-request-1"))

        val restoreKey = IdempotencyKeys.restore(RemoteBackupId("rb_1"), "mediastore:images")
        assertThat(IdempotencyKeys.restore(RemoteBackupId("rb_1"), "mediastore:images")).isEqualTo(restoreKey)
        assertThat(
            IdempotencyKeys.restore(
                RemoteBackupId("rb_1"),
                "mediastore:images",
                explicitDuplicateNonce = "copy-2",
            ),
        ).isNotEqualTo(restoreKey)

        val backupId = RemoteBackupId("rb_1")
        val deleteKey = IdempotencyKeys.deleteRemote(backupId, dest)
        assertThat(IdempotencyKeys.deleteRemote(backupId, dest)).isEqualTo(deleteKey)
        assertThat(IdempotencyKeys.deleteRemote(backupId, otherDest)).isNotEqualTo(deleteKey)

        val verifyKey = IdempotencyKeys.verifyRemote(backupId, dest)
        assertThat(IdempotencyKeys.verifyRemote(backupId, dest)).isEqualTo(verifyKey)
        assertThat(IdempotencyKeys.verifyRemote(backupId, otherDest)).isNotEqualTo(verifyKey)
        assertThat(IdempotencyKeys.verifyRemote(backupId, dest, requestNonce = " ")).isEqualTo(verifyKey)
        val verifyRequest = IdempotencyKeys.verifyRemote(backupId, dest, requestNonce = "verify-later")
        assertThat(verifyRequest).isNotEqualTo(verifyKey)
        assertThat(IdempotencyKeys.verifyRemote(backupId, dest, requestNonce = "verify-later"))
            .isEqualTo(verifyRequest)
        assertThat(IdempotencyKeys.verifyRemote(backupId, dest, requestNonce = "another-pass"))
            .isNotEqualTo(verifyRequest)

        val reconcileKey = IdempotencyKeys.reconcile(dest)
        assertThat(IdempotencyKeys.reconcile(dest)).isEqualTo(reconcileKey)
        assertThat(IdempotencyKeys.reconcile(otherDest)).isNotEqualTo(reconcileKey)
        assertThat(IdempotencyKeys.reconcile(dest, requestNonce = "")).isEqualTo(reconcileKey)
        val reconcileRequest = IdempotencyKeys.reconcile(dest, requestNonce = "refresh-now")
        assertThat(reconcileRequest).isNotEqualTo(reconcileKey)
        assertThat(IdempotencyKeys.reconcile(dest, requestNonce = "refresh-now")).isEqualTo(reconcileRequest)
        assertThat(IdempotencyKeys.reconcile(dest, requestNonce = "refresh-later")).isNotEqualTo(reconcileRequest)
    }

    @Test
    fun stableIdsAreDeterministicAndDistinct() {
        val a = StableIds.localMediaId(LocalSourceKind.MEDIASTORE, "mediastore:1")
        val b = StableIds.localMediaId(LocalSourceKind.MEDIASTORE, "mediastore:1")
        val c = StableIds.localMediaId(LocalSourceKind.SAF, "mediastore:1")
        assertThat(a).isEqualTo(b)
        assertThat(a).isNotEqualTo(c)
        assertThat(StableIds.sha256Hex("abc")).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    }
}
