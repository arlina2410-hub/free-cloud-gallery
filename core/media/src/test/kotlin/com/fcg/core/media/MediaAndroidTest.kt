package com.fcg.core.media

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import com.fcg.core.model.ArchiveScanId
import com.fcg.core.model.BackupDestination
import com.fcg.core.model.BackupRule
import com.fcg.core.model.DestinationAvailability
import com.fcg.core.model.DestinationCapabilities
import com.fcg.core.model.DestinationId
import com.fcg.core.model.DestinationKind
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.HashState
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.LocalSourceKind
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.MediaPermissionSnapshot
import com.fcg.core.model.MediaPermissionState
import com.fcg.core.model.RestoreFileNamePolicy
import com.fcg.core.model.RestoreWriteRequest
import com.fcg.core.model.RestoreWriteResult
import com.fcg.core.model.Sha256
import com.fcg.core.model.StableIds
import com.fcg.core.model.TimeProvider
import com.fcg.core.model.WorkItem
import com.fcg.core.model.WorkItemId
import com.fcg.core.model.WorkOperation
import com.fcg.core.model.WorkProvenance
import com.fcg.core.model.WorkState
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaAndroidTest {
    private lateinit var context: Context
    private lateinit var mediaProvider: FakeMediaProvider

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        mediaProvider = FakeMediaProvider(context)
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, mediaProvider)
    }

    private class FixedPermissionInspector(
        private val snapshot: MediaPermissionSnapshot,
    ) : MediaPermissionInspector {
        var inspectCalls: Int = 0
            private set

        override fun inspect(nowMillis: Long): MediaPermissionSnapshot {
            inspectCalls++
            return snapshot.copy(observedAtMillis = nowMillis)
        }
    }

    private fun snapshot(
        state: MediaPermissionState,
        categories: Set<MediaCategory>,
    ) = MediaPermissionSnapshot(state, categories, 0L)

    @Test
    fun mediaStoreSourceMapsRowsAcrossImagesAndVideoAndIsolatesMalformedRows() = runTest {
        mediaProvider.addRow(
            collection = "images",
            displayName = "sunset.jpg",
            mime = "image/jpeg",
            size = 1_234,
            dateModifiedSeconds = 1_700_000_100,
            dateTakenMillis = 1_699_999_000_000,
            width = 4032,
            height = 3024,
            duration = null,
            bucketId = "42",
            bucketName = "Camera",
        )
        mediaProvider.addRow(
            collection = "images",
            displayName = null,
            mime = "image/jpeg",
            size = 10,
            dateModifiedSeconds = 1_700_000_050,
            dateTakenMillis = null,
            width = null,
            height = null,
            duration = null,
            bucketId = null,
            bucketName = null,
        )
        mediaProvider.addRow(
            collection = "video",
            displayName = "clip.mp4",
            mime = "video/mp4",
            size = 5_000,
            dateModifiedSeconds = 1_700_000_090,
            dateTakenMillis = null,
            width = 1920,
            height = 1080,
            duration = 12_345,
            bucketId = "7",
            bucketName = "Videos",
        )
        val inspector = FixedPermissionInspector(
            snapshot(
                MediaPermissionState.FULL,
                setOf(MediaCategory.PHOTO, MediaCategory.VIDEO),
            ),
        )
        val source = MediaStoreLocalMediaSource(context, inspector, TimeProvider { 1_700_000_000_000L })
        assertThat(source.sourceKind).isEqualTo(LocalSourceKind.MEDIASTORE)
        val result = source.discover(1_700_000_000_000L)
        assertThat(result.permission.state).isEqualTo(MediaPermissionState.FULL)
        assertThat(result.failures).hasSize(1)
        assertThat(result.items).hasSize(2)

        val photo = result.items.single { it.displayName == "sunset.jpg" }
        assertThat(photo.sourceKind).isEqualTo(LocalSourceKind.MEDIASTORE)
        assertThat(photo.sourceIdentity).startsWith("mediastore:images:")
        assertThat(photo.id).isEqualTo(StableIds.localMediaId(LocalSourceKind.MEDIASTORE, photo.sourceIdentity))
        assertThat(photo.contentUri).contains("/images/media/")
        assertThat(photo.mimeType).isEqualTo("image/jpeg")
        assertThat(photo.sizeBytes).isEqualTo(1_234)
        assertThat(photo.dateModifiedMillis).isEqualTo(1_700_000_100_000L)
        assertThat(photo.captureDateMillis).isEqualTo(1_699_999_000_000L)
        assertThat(photo.width).isEqualTo(4032)
        assertThat(photo.height).isEqualTo(3024)
        assertThat(photo.folderId).isEqualTo("mediastore:images:bucket:42")
        assertThat(photo.folderName).isEqualTo("Camera")
        assertThat(photo.category).isEqualTo(MediaCategory.PHOTO)
        assertThat(photo.hashState).isEqualTo(HashState.NOT_COMPUTED)
        assertThat(photo.accessState).isEqualTo(LocalAccessState.ACCESSIBLE)
        assertThat(photo.permissionState).isEqualTo(MediaPermissionState.FULL)
        assertThat(photo.lastIndexedAtMillis).isEqualTo(1_700_000_000_000L)

        val video = result.items.single { it.displayName == "clip.mp4" }
        assertThat(video.category).isEqualTo(MediaCategory.VIDEO)
        assertThat(video.durationMs).isEqualTo(12_345)
        assertThat(video.sourceIdentity).startsWith("mediastore:video:")
        assertThat(video.contentUri).contains("/video/media/")
        assertThat(video.captureDateMillis).isNull()
    }

    @Test
    fun mediaStoreSourceRespectsPartialPermissionAndDeniedShortCircuitsQuery() = runTest {
        mediaProvider.addRow(
            collection = "images",
            displayName = "photo.jpg",
            mime = "image/jpeg",
            size = 10,
            dateModifiedSeconds = 1_700_000_100,
            dateTakenMillis = null,
            width = null,
            height = null,
            duration = null,
            bucketId = null,
            bucketName = null,
        )
        mediaProvider.addRow(
            collection = "video",
            displayName = "video.mp4",
            mime = "video/mp4",
            size = 10,
            dateModifiedSeconds = 1_700_000_100,
            dateTakenMillis = null,
            width = null,
            height = null,
            duration = null,
            bucketId = null,
            bucketName = null,
        )
        val partialInspector = FixedPermissionInspector(
            snapshot(MediaPermissionState.PARTIAL, setOf(MediaCategory.PHOTO)),
        )
        val partialResult = MediaStoreLocalMediaSource(
            context,
            partialInspector,
            TimeProvider { 1L },
        ).discover(1L)
        assertThat(partialResult.permission.state).isEqualTo(MediaPermissionState.PARTIAL)
        assertThat(partialResult.items.map { it.displayName }).containsExactly("photo.jpg")
        assertThat(partialResult.items.single().permissionState).isEqualTo(MediaPermissionState.PARTIAL)
        assertThat(mediaProvider.queryCount).isEqualTo(1)

        val deniedInspector = FixedPermissionInspector(snapshot(MediaPermissionState.DENIED, emptySet()))
        val deniedResult = MediaStoreLocalMediaSource(
            context,
            deniedInspector,
            TimeProvider { 1L },
        ).discover(1L)
        assertThat(deniedResult.permission.state).isEqualTo(MediaPermissionState.DENIED)
        assertThat(deniedResult.items).isEmpty()
        assertThat(deniedResult.failures).isEmpty()
        assertThat(mediaProvider.queryCount).isEqualTo(1)
    }

    @Test
    fun mediaStoreSourceDowngradesPermissionWhenProviderThrowsSecurityException() = runTest {
        mediaProvider.addRow(
            collection = "video",
            displayName = "video.mp4",
            mime = "video/mp4",
            size = 10,
            dateModifiedSeconds = 1_700_000_100,
            dateTakenMillis = null,
            width = null,
            height = null,
            duration = null,
            bucketId = null,
            bucketName = null,
        )
        mediaProvider.throwSecurityForCollection = "images"
        val inspector = FixedPermissionInspector(
            snapshot(MediaPermissionState.FULL, setOf(MediaCategory.PHOTO, MediaCategory.VIDEO)),
        )
        val result = MediaStoreLocalMediaSource(context, inspector, TimeProvider { 1L }).discover(1L)
        assertThat(result.permission.state).isEqualTo(MediaPermissionState.PARTIAL)
        assertThat(result.permission.availableCategories).containsExactly(MediaCategory.VIDEO)
        assertThat(result.items.map { it.displayName }).containsExactly("video.mp4")
        assertThat(result.failures).hasSize(1)
    }

    @Test
    fun safSourceWalksGrantedTreeAndHonorsNestingLimit() = runTest {
        val authority = "com.fcg.test.documents"
        val docProvider = FakeDocumentProvider(context)
        docProvider.addDirectory("root", null, null)
        docProvider.addFile("root", "doc-1", "one.jpg", "image/jpeg", 111, 1_700_000_100_000)
        docProvider.addDirectory("folder-a", "root", "Trips")
        docProvider.addFile("folder-a", "doc-2", "two.mp4", "video/mp4", 222, 1_700_000_200_000)
        docProvider.addDirectory("folder-b", "folder-a", "Deep")
        docProvider.addFile("folder-b", "doc-3", "three.pdf", "application/pdf", 333, 1_700_000_300_000)
        ShadowContentResolver.registerProviderInternal(authority, docProvider)
        val treeUri = Uri.parse("content://$authority/tree/root")
        val source = SafLocalMediaSource(
            context = context,
            treeUri = treeUri,
            timeProvider = TimeProvider { 1_700_000_000_000L },
            maxDepth = 1,
            grantValidator = { true },
        )
        val result = source.discover(1_700_000_000_000L)
        assertThat(source.sourceKind).isEqualTo(LocalSourceKind.SAF)
        assertThat(result.permission.state).isEqualTo(MediaPermissionState.FULL)
        assertThat(result.items.map { it.displayName }).containsExactly("one.jpg", "two.mp4")
        assertThat(result.items.all { it.sourceKind == LocalSourceKind.SAF }).isTrue()
        assertThat(result.items.all { it.contentUri!!.startsWith("content://$authority/tree/root/document/") }).isTrue()
        val photo = result.items.single { it.displayName == "one.jpg" }
        assertThat(photo.category).isEqualTo(MediaCategory.PHOTO)
        assertThat(photo.sizeBytes).isEqualTo(111)
        assertThat(photo.sourceIdentity).isEqualTo("saf:doc-1")
        assertThat(photo.id).isEqualTo(StableIds.localMediaId(LocalSourceKind.SAF, "saf:doc-1"))
        assertThat(result.failures.any { it.reason.contains("depth") }).isTrue()
    }

    @Test
    fun safSourceReportsDeniedWithoutPersistedGrant() = runTest {
        val source = SafLocalMediaSource(
            context = context,
            treeUri = Uri.parse("content://com.fcg.test.documents/tree/root"),
            timeProvider = TimeProvider { 1L },
            grantValidator = { false },
        )
        val result = source.discover(1L)
        assertThat(result.permission.state).isEqualTo(MediaPermissionState.DENIED)
        assertThat(result.items).isEmpty()
        assertThat(result.failures).hasSize(1)

        val malformed = SafLocalMediaSource(
            context = context,
            treeUri = Uri.parse("content://com.fcg.test.documents/not-a-tree"),
            timeProvider = TimeProvider { 1L },
            grantValidator = { true },
        ).discover(1L)
        assertThat(malformed.permission.state).isEqualTo(MediaPermissionState.DENIED)
    }

    @Test
    fun androidContentAccessStreamsAndStagesWithoutPublishing() = runTest {
        val rowId = mediaProvider.addRow(
            collection = "images",
            displayName = "stream.jpg",
            mime = "image/jpeg",
            size = 11,
            dateModifiedSeconds = 1_700_000_100,
            dateTakenMillis = null,
            width = null,
            height = null,
            duration = null,
            bucketId = null,
            bucketName = null,
        )
        val bytes = "hello world".toByteArray()
        mediaProvider.setRowBytes(rowId, bytes)
        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, rowId)
        Shadows.shadowOf(context.contentResolver).registerInputStream(uri, ByteArrayInputStream(bytes))
        val item = LocalMediaItem(
            id = LocalMediaId("local-stream"),
            sourceKind = LocalSourceKind.MEDIASTORE,
            sourceIdentity = MediaStoreIdentity.forRow("images", rowId),
            contentUri = uri.toString(),
            displayName = "stream.jpg",
            mimeType = "image/jpeg",
            sizeBytes = bytes.size.toLong(),
            dateModifiedMillis = 1_700_000_100_000L,
            lastIndexedAtMillis = 1_700_000_000_000L,
        )
        val access = AndroidLocalContentAccess(context)
        val descriptor = access.descriptor(item)
        assertThat(descriptor).isNotNull()
        assertThat(descriptor!!.sizeBytes).isEqualTo(11)
        val streamed = access.openStream(item)!!.use { it.readBytes() }
        assertThat(streamed).isEqualTo(bytes)
        assertThat(access.availableStorageBytes()).isNotNull()

        val missing = item.copy(contentUri = null)
        assertThat(access.descriptor(missing)).isNull()
        assertThat(access.openStream(missing)).isNull()

        val staging = access.createTransferStagingFile()
        staging.outputStream.write(bytes)
        staging.outputStream.close()
        val stagedBytes = staging.openInput().use { it.readBytes() }
        assertThat(stagedBytes).isEqualTo(bytes)
        val stagingDir = File(context.cacheDir, "fcg_restore_staging")
        assertThat(stagingDir.listFiles()!!.size).isEqualTo(1)
        staging.delete()
        staging.delete()
        assertThat(stagingDir.listFiles()!!.size).isEqualTo(0)
    }

    @Test
    fun androidContentAccessPublishesRestoreWithConflictAndIntegrityProtection() = runTest {
        val access = AndroidLocalContentAccess(context)
        val now = 1_700_000_500_000L
        val bytes = "restored original bytes".toByteArray()
        val sha = Sha256.hex(bytes)
        // Robolectric's shadow openOutputStream uses registered streams rather than provider.openFile.
        registerWriteCaptureForIds(1L..4L)
        val request = RestoreWriteRequest(
            remoteBackupId = com.fcg.core.model.RemoteBackupId("rb_test"),
            targetLocationRef = "mediastore:images:Pictures/FCG",
            originalDisplayName = "../evil/../holiday.jpg",
            mimeType = "image/jpeg",
            expectedSizeBytes = bytes.size.toLong(),
            expectedSha256 = sha,
            explicitDuplicateRequested = false,
            nowMillis = now,
            content = ByteArrayInputStream(bytes),
        )
        val written = access.writeRestoredFile(request)
        assertThat(written).isInstanceOf(RestoreWriteResult.Written::class.java)
        val writtenResult = written as RestoreWriteResult.Written
        assertThat(writtenResult.localItem.displayName).isEqualTo("holiday.jpg")
        assertThat(writtenResult.localItem.sourceIdentity).startsWith("mediastore:images:")
        assertThat(writtenResult.localItem.sha256).isEqualTo(sha)
        assertThat(writtenResult.localItem.hashState).isEqualTo(HashState.COMPUTED)
        assertThat(writtenResult.localItem.sourceKind).isEqualTo(LocalSourceKind.MEDIASTORE)
        assertThat(writtenResult.localItem.folderName).isEqualTo("FCG")
        val id = ContentUris.parseId(Uri.parse(writtenResult.targetIdentity))
        assertThat(writtenResult.localItem.id)
            .isEqualTo(StableIds.localMediaId(LocalSourceKind.MEDIASTORE, MediaStoreIdentity.forRow("images", id)))
        assertThat(mediaProvider.rowBytes(id)).isEqualTo(bytes)
        assertThat(mediaProvider.rowValue(id, MediaStore.MediaColumns.IS_PENDING)).isEqualTo(0)
        assertThat(mediaProvider.rowValue(id, MediaStore.MediaColumns.RELATIVE_PATH)).isEqualTo("Pictures/FCG/")
        assertThat(mediaProvider.rowValue(id, MediaStore.MediaColumns.DISPLAY_NAME)).isEqualTo("holiday.jpg")
        assertThat(mediaProvider.deleteCount).isEqualTo(0)

        val conflict = access.writeRestoredFile(
            request.copy(content = ByteArrayInputStream(bytes)),
        )
        assertThat(conflict).isInstanceOf(RestoreWriteResult.Conflict::class.java)
        assertThat((conflict as RestoreWriteResult.Conflict).existingDisplayName).isEqualTo("holiday.jpg")

        val duplicate = access.writeRestoredFile(
            request.copy(
                explicitDuplicateRequested = true,
                content = ByteArrayInputStream(bytes),
            ),
        )
        assertThat(duplicate).isInstanceOf(RestoreWriteResult.Written::class.java)
        assertThat((duplicate as RestoreWriteResult.Written).localItem.displayName).isEqualTo("holiday (2).jpg")

        val corrupted = access.writeRestoredFile(
            request.copy(
                originalDisplayName = "bad.jpg",
                expectedSha256 = "f".repeat(64),
                content = ByteArrayInputStream(bytes),
            ),
        )
        assertThat(corrupted).isInstanceOf(RestoreWriteResult.Failed::class.java)
        assertThat((corrupted as RestoreWriteResult.Failed).category).isEqualTo(ErrorCategory.INTEGRITY_MISMATCH)
        assertThat(mediaProvider.deleteCount).isEqualTo(1)

        val wrongSize = access.writeRestoredFile(
            request.copy(
                originalDisplayName = "toolong.jpg",
                expectedSizeBytes = 3,
                content = ByteArrayInputStream(bytes),
            ),
        )
        assertThat(wrongSize).isInstanceOf(RestoreWriteResult.Failed::class.java)
        assertThat((wrongSize as RestoreWriteResult.Failed).category).isEqualTo(ErrorCategory.INTEGRITY_MISMATCH)

        val badTarget = access.writeRestoredFile(
            request.copy(targetLocationRef = "file:///tmp/evil", content = ByteArrayInputStream(bytes)),
        )
        assertThat(badTarget).isInstanceOf(RestoreWriteResult.Failed::class.java)
        assertThat((badTarget as RestoreWriteResult.Failed).category)
            .isEqualTo(ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE)
        val traversal = access.writeRestoredFile(
            request.copy(targetLocationRef = "mediastore:images:../escape", content = ByteArrayInputStream(bytes)),
        )
        assertThat(traversal).isInstanceOf(RestoreWriteResult.Failed::class.java)
    }

    @Test
    fun androidContentAccessAdoptsExactPublishedRestoreOnlyWhenAllowed() = runTest {
        val access = AndroidLocalContentAccess(context)
        val now = 1_700_000_600_000L
        val bytes = "verified published restore bytes".toByteArray()
        val sha = Sha256.hex(bytes)
        val request = RestoreWriteRequest(
            remoteBackupId = com.fcg.core.model.RemoteBackupId("rb_reuse"),
            targetLocationRef = "mediastore:images:Pictures/FCG",
            originalDisplayName = "holiday.jpg",
            mimeType = "image/jpeg",
            expectedSizeBytes = bytes.size.toLong(),
            expectedSha256 = sha,
            explicitDuplicateRequested = false,
            nowMillis = now,
            content = ByteArrayInputStream(bytes),
        )

        val existingId = mediaProvider.addRow(
            collection = "images",
            displayName = "holiday.jpg",
            mime = "image/jpeg",
            size = bytes.size.toLong(),
            dateModifiedSeconds = 1_700_000_100,
            dateTakenMillis = null,
            width = null,
            height = null,
            duration = null,
            bucketId = null,
            bucketName = null,
            relativePath = "Pictures/FCG/",
        )
        mediaProvider.setRowBytes(existingId, bytes)
        val existingUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, existingId)

        val defaultConflict = access.writeRestoredFile(request.copy(content = ByteArrayInputStream(bytes)))
        assertThat(defaultConflict).isInstanceOf(RestoreWriteResult.Conflict::class.java)
        assertThat(mediaProvider.insertCount).isEqualTo(0)

        Shadows.shadowOf(context.contentResolver).registerInputStream(existingUri, ByteArrayInputStream(bytes))
        val adopted = access.writeRestoredFile(
            request.copy(
                content = ByteArrayInputStream(bytes),
                reuseVerifiedExistingFile = true,
            ),
        )
        assertThat(adopted).isInstanceOf(RestoreWriteResult.Written::class.java)
        val adoptedResult = adopted as RestoreWriteResult.Written
        assertThat(adoptedResult.targetIdentity).isEqualTo(existingUri.toString())
        assertThat(adoptedResult.localItem.id).isEqualTo(
            StableIds.localMediaId(LocalSourceKind.MEDIASTORE, MediaStoreIdentity.forRow("images", existingId)),
        )
        assertThat(adoptedResult.localItem.sha256).isEqualTo(sha)
        assertThat(adoptedResult.localItem.sizeBytes).isEqualTo(bytes.size.toLong())
        assertThat(adoptedResult.localItem.displayName).isEqualTo("holiday.jpg")
        assertThat(mediaProvider.rowBytes(existingId)).isEqualTo(bytes)
        assertThat(mediaProvider.insertCount).isEqualTo(0)

        val otherId = mediaProvider.addRow(
            collection = "images",
            displayName = "different.jpg",
            mime = "image/jpeg",
            size = 5,
            dateModifiedSeconds = 1_700_000_100,
            dateTakenMillis = null,
            width = null,
            height = null,
            duration = null,
            bucketId = null,
            bucketName = null,
            relativePath = "Pictures/FCG/",
        )
        val otherBytes = "other".toByteArray()
        mediaProvider.setRowBytes(otherId, otherBytes)
        val otherUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, otherId)
        Shadows.shadowOf(context.contentResolver).registerInputStream(otherUri, ByteArrayInputStream(otherBytes))
        val mismatch = access.writeRestoredFile(
            request.copy(
                originalDisplayName = "different.jpg",
                content = ByteArrayInputStream(bytes),
                reuseVerifiedExistingFile = true,
            ),
        )
        assertThat(mismatch).isInstanceOf(RestoreWriteResult.Conflict::class.java)
        assertThat((mismatch as RestoreWriteResult.Conflict).existingDisplayName).isEqualTo("different.jpg")
        assertThat(mediaProvider.insertCount).isEqualTo(0)
        assertThat(mediaProvider.rowBytes(otherId)).isEqualTo(otherBytes)
    }

    @Test
    fun androidContentAccessIgnoresPendingRestoreRowsAndPreservesExplicitDuplicate() = runTest {
        val access = AndroidLocalContentAccess(context)
        val now = 1_700_000_700_000L
        val bytes = "pending and duplicate bytes".toByteArray()
        val sha = Sha256.hex(bytes)
        val request = RestoreWriteRequest(
            remoteBackupId = com.fcg.core.model.RemoteBackupId("rb_pending"),
            targetLocationRef = "mediastore:images:Pictures/FCG",
            originalDisplayName = "holiday.jpg",
            mimeType = "image/jpeg",
            expectedSizeBytes = bytes.size.toLong(),
            expectedSha256 = sha,
            explicitDuplicateRequested = false,
            nowMillis = now,
            content = ByteArrayInputStream(bytes),
        )

        val pendingId = mediaProvider.addRow(
            collection = "images",
            displayName = "holiday.jpg",
            mime = "image/jpeg",
            size = bytes.size.toLong(),
            dateModifiedSeconds = 1_700_000_100,
            dateTakenMillis = null,
            width = null,
            height = null,
            duration = null,
            bucketId = null,
            bucketName = null,
            relativePath = "Pictures/FCG/",
            isPending = 1,
        )
        mediaProvider.setRowBytes(pendingId, bytes)
        val pendingUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, pendingId)
        Shadows.shadowOf(context.contentResolver).registerInputStream(pendingUri, ByteArrayInputStream(bytes))
        registerWriteCaptureForIds(2L..3L)

        val written = access.writeRestoredFile(
            request.copy(reuseVerifiedExistingFile = true),
        )
        assertThat(written).isInstanceOf(RestoreWriteResult.Written::class.java)
        val writtenResult = written as RestoreWriteResult.Written
        assertThat(writtenResult.localItem.displayName).isEqualTo("holiday.jpg")
        assertThat(writtenResult.targetIdentity).isNotEqualTo(pendingUri.toString())
        assertThat(mediaProvider.rowValue(pendingId, MediaStore.MediaColumns.IS_PENDING)).isEqualTo(1)
        val publishedId = ContentUris.parseId(Uri.parse(writtenResult.targetIdentity))
        assertThat(mediaProvider.rowValue(publishedId, MediaStore.MediaColumns.IS_PENDING)).isEqualTo(0)
        assertThat(mediaProvider.rowBytes(publishedId)).isEqualTo(bytes)
        assertThat(mediaProvider.insertCount).isEqualTo(1)

        val publishedUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, publishedId)
        Shadows.shadowOf(context.contentResolver).registerInputStream(publishedUri, ByteArrayInputStream(bytes))
        val explicitDuplicate = access.writeRestoredFile(
            request.copy(
                explicitDuplicateRequested = true,
                reuseVerifiedExistingFile = true,
                content = ByteArrayInputStream(bytes),
            ),
        )
        assertThat(explicitDuplicate).isInstanceOf(RestoreWriteResult.Written::class.java)
        val duplicateResult = explicitDuplicate as RestoreWriteResult.Written
        assertThat(duplicateResult.localItem.displayName).isEqualTo("holiday (2).jpg")
        assertThat(duplicateResult.targetIdentity).isNotEqualTo(publishedUri.toString())
        assertThat(mediaProvider.insertCount).isEqualTo(2)
    }

    @Test
    fun startupStagingCleanupRemovesOnlyOrphanedOwnedPartFiles() = runTest {
        val access = AndroidLocalContentAccess(context)
        val stagingDir = File(context.cacheDir, AndroidLocalContentAccess.STAGING_DIR_NAME).apply { mkdirs() }
        val stale = File(stagingDir, "fcg-restore-stale.part").apply { writeText("stale") }
        val unrelated = File(stagingDir, "notes.txt").apply { writeText("keep") }
        val wrongSuffix = File(stagingDir, "fcg-restore-keep.tmp").apply { writeText("keep") }
        val wrongPrefix = File(stagingDir, "other.part").apply { writeText("keep") }
        val directoryWithMatchingName = File(stagingDir, "fcg-restore-dir.part").apply { mkdirs() }
        val outsideFile = File(context.cacheDir, "keep-outside.txt").apply { writeText("keep outside") }
        val symlink = File(stagingDir, "fcg-restore-link.part")
        val symlinkCreated = try {
            Files.createSymbolicLink(symlink.toPath(), outsideFile.toPath())
            true
        } catch (_: Exception) {
            false
        }
        val active = access.createTransferStagingFile()
        active.outputStream.write("active bytes".toByteArray())

        val deleted = access.cleanupOrphanedStagingFiles()

        assertThat(deleted).isEqualTo(1)
        assertThat(stale.exists()).isFalse()
        assertThat(unrelated.exists()).isTrue()
        assertThat(wrongSuffix.exists()).isTrue()
        assertThat(wrongPrefix.exists()).isTrue()
        assertThat(directoryWithMatchingName.isDirectory).isTrue()
        assertThat(outsideFile.exists()).isTrue()
        if (symlinkCreated) {
            assertThat(Files.isSymbolicLink(symlink.toPath())).isTrue()
        }
        assertThat(active.openInput().use { it.readBytes() }).isEqualTo("active bytes".toByteArray())
        assertThat(access.cleanupOrphanedStagingFiles()).isEqualTo(0)
        active.delete()
    }

    @Test
    fun restorePublishFailureDeletesPendingMediaStoreRow() = runTest {
        val access = AndroidLocalContentAccess(context)
        registerWriteCaptureForIds(1L..2L)
        mediaProvider.failNextPublishUpdate = true
        val bytes = "pending restore bytes".toByteArray()
        val result = access.writeRestoredFile(
            RestoreWriteRequest(
                remoteBackupId = com.fcg.core.model.RemoteBackupId("rb_publish_fail"),
                targetLocationRef = "mediastore:images:Pictures/FCG",
                originalDisplayName = "publish.jpg",
                mimeType = "image/jpeg",
                expectedSizeBytes = bytes.size.toLong(),
                expectedSha256 = Sha256.hex(bytes),
                explicitDuplicateRequested = false,
                nowMillis = 1_700_000_500_000L,
                content = ByteArrayInputStream(bytes),
            ),
        )

        assertThat(result).isInstanceOf(RestoreWriteResult.Failed::class.java)
        assertThat((result as RestoreWriteResult.Failed).category).isEqualTo(ErrorCategory.UNKNOWN_REDACTED)
        assertThat(mediaProvider.deleteCount).isEqualTo(1)
        assertThat(mediaProvider.rowValue(1L, MediaStore.MediaColumns._ID)).isNull()
    }

    private fun registerWriteCaptureForIds(ids: LongRange) {
        for (id in ids) {
            val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
            Shadows.shadowOf(context.contentResolver).registerOutputStreamSupplier(uri) {
                object : java.io.FilterOutputStream(java.io.ByteArrayOutputStream()) {
                    private val buffer = out as java.io.ByteArrayOutputStream

                    override fun close() {
                        super.close()
                        mediaProvider.setRowBytes(id, buffer.toByteArray())
                    }
                }
            }
        }
    }

    private class FakeMediaProvider(private val context: Context) : ContentProvider() {
        data class Row(
            val id: Long,
            val collection: String,
            val values: MutableMap<String, Any?>,
            val file: File,
        )

        private val rows = LinkedHashMap<Long, Row>()
        private var nextId = 1L
        var queryCount = 0
            private set
        var insertCount = 0
            private set
        var deleteCount = 0
            private set
        var failNextPublishUpdate: Boolean = false
        var throwSecurityForCollection: String? = null
        private val backingDir: File = File(context.cacheDir, "fake-media-provider").apply { mkdirs() }

        fun addRow(
            collection: String,
            displayName: String?,
            mime: String?,
            size: Long?,
            dateModifiedSeconds: Long?,
            dateTakenMillis: Long?,
            width: Int?,
            height: Int?,
            duration: Long?,
            bucketId: String?,
            bucketName: String?,
            relativePath: String = "DCIM/Camera/",
            isPending: Int = 0,
        ): Long {
            val id = nextId++
            val values = mutableMapOf<String, Any?>(
                MediaStore.MediaColumns._ID to id,
                MediaStore.MediaColumns.DISPLAY_NAME to displayName,
                MediaStore.MediaColumns.MIME_TYPE to mime,
                MediaStore.MediaColumns.SIZE to size,
                MediaStore.MediaColumns.DATE_MODIFIED to dateModifiedSeconds,
                MediaStore.MediaColumns.DATE_TAKEN to dateTakenMillis,
                MediaStore.MediaColumns.WIDTH to width,
                MediaStore.MediaColumns.HEIGHT to height,
                MediaStore.MediaColumns.DURATION to duration,
                MediaStore.MediaColumns.BUCKET_ID to bucketId,
                MediaStore.MediaColumns.BUCKET_DISPLAY_NAME to bucketName,
                MediaStore.MediaColumns.RELATIVE_PATH to relativePath,
                MediaStore.MediaColumns.IS_PENDING to isPending,
            )
            rows[id] = Row(id, collection, values, File(backingDir, "row-$id.bin").apply { writeBytes(ByteArray(0)) })
            return id
        }

        fun setRowBytes(id: Long, bytes: ByteArray) {
            rows[id]?.file?.writeBytes(bytes)
        }

        fun rowBytes(id: Long): ByteArray = rows[id]?.file?.readBytes() ?: ByteArray(0)

        fun rowValue(id: Long, column: String): Any? = rows[id]?.values?.get(column)

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? {
            queryCount++
            val segments = uri.pathSegments
            val collection = segments.firstOrNull { it == "images" || it == "video" || it == "downloads" || it == "file" }
                ?: "images"
            if (throwSecurityForCollection == collection) throw SecurityException("simulated denial")
            val columns = projection?.toList() ?: emptyList()
            val cursor = MatrixCursor(columns.toTypedArray())
            val last = segments.lastOrNull()
            val singleId = last?.toLongOrNull()
            if (singleId != null) {
                rows[singleId]?.let { row ->
                    cursor.addRow(columns.map { column -> row.values[column] }.toTypedArray())
                }
                return cursor
            }
            val relativeFilter = if (selection?.contains("relative_path") == true) {
                selectionArgs?.firstOrNull()
            } else {
                null
            }
            val selected = rows.values.filter { it.collection == collection }.filter { row ->
                relativeFilter == null || row.values[MediaStore.MediaColumns.RELATIVE_PATH] == relativeFilter
            }.sortedByDescending { (it.values[MediaStore.MediaColumns.DATE_MODIFIED] as? Number)?.toLong() ?: 0L }
            for (row in selected) {
                cursor.addRow(columns.map { column -> row.values[column] }.toTypedArray())
            }
            return cursor
        }

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            insertCount++
            val segments = uri.pathSegments
            val collection = segments.firstOrNull { it == "images" || it == "video" || it == "downloads" || it == "file" }
                ?: "images"
            val id = nextId++
            val map = mutableMapOf<String, Any?>()
            values?.keySet()?.forEach { key -> map[key] = values.get(key) }
            map[MediaStore.MediaColumns._ID] = id
            rows[id] = Row(id, collection, map, File(backingDir, "row-$id.bin").apply { writeBytes(ByteArray(0)) })
            return ContentUris.withAppendedId(uri, id)
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            val id = uri.lastPathSegment?.toLongOrNull() ?: return 0
            val row = rows[id] ?: return 0
            val publishing = (values?.get(MediaStore.MediaColumns.IS_PENDING) as? Number)?.toInt() == 0
            if (publishing && failNextPublishUpdate) {
                failNextPublishUpdate = false
                return 0
            }
            values?.keySet()?.forEach { key -> row.values[key] = values.get(key) }
            return 1
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            deleteCount++
            val id = uri.lastPathSegment?.toLongOrNull() ?: return 0
            val removed = rows.remove(id) ?: return 0
            removed.file.delete()
            return 1
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val id = uri.lastPathSegment?.toLongOrNull()
                ?: throw java.io.FileNotFoundException("No id in $uri")
            val row = rows[id] ?: throw java.io.FileNotFoundException("No row $id")
            val flags = when (mode) {
                "r" -> ParcelFileDescriptor.MODE_READ_ONLY
                "w", "wt" -> ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or
                    ParcelFileDescriptor.MODE_TRUNCATE
                else -> ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE
            }
            return ParcelFileDescriptor.open(row.file, flags)
        }
    }

    private class FakeDocumentProvider(private val context: Context) : ContentProvider() {
        data class Node(
            val documentId: String,
            val parentId: String?,
            val displayName: String?,
            val mime: String,
            val size: Long?,
            val lastModified: Long?,
        )

        private val nodes = LinkedHashMap<String, Node>()
        private val childOrder = LinkedHashMap<String, MutableList<String>>()

        fun addDirectory(documentId: String, parentId: String?, displayName: String?) {
            nodes[documentId] = Node(
                documentId,
                parentId,
                displayName,
                android.provider.DocumentsContract.Document.MIME_TYPE_DIR,
                null,
                null,
            )
            if (parentId != null) childOrder.getOrPut(parentId) { mutableListOf() }.add(documentId)
        }

        fun addFile(
            parentId: String,
            documentId: String,
            displayName: String,
            mime: String,
            size: Long,
            lastModified: Long,
        ) {
            nodes[documentId] = Node(documentId, parentId, displayName, mime, size, lastModified)
            childOrder.getOrPut(parentId) { mutableListOf() }.add(documentId)
        }

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? {
            val segments = uri.pathSegments
            val documentIndex = segments.indexOf("document")
            val parentId = if (documentIndex >= 0 && documentIndex + 1 < segments.size) {
                segments[documentIndex + 1]
            } else {
                segments.lastOrNull() ?: "root"
            }
            val columns = projection?.toList() ?: emptyList()
            val cursor = MatrixCursor(columns.toTypedArray())
            for (childId in childOrder[parentId].orEmpty()) {
                val node = nodes[childId] ?: continue
                val values = mapOf<String, Any?>(
                    android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID to node.documentId,
                    android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME to node.displayName,
                    android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE to node.mime,
                    android.provider.DocumentsContract.Document.COLUMN_SIZE to node.size,
                    android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED to node.lastModified,
                )
                cursor.addRow(columns.map { values[it] }.toTypedArray())
            }
            return cursor
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }
}
