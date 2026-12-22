package com.fcg.core.media

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.app.PendingIntent
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.LocalSourceKind
import com.fcg.core.model.MediaPermissionState
import com.fcg.core.model.StableIds
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalDeleteServiceTest {
    private lateinit var context: Context
    private lateinit var provider: FakeDeleteProvider

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        provider = FakeDeleteProvider()
        ShadowContentResolver.registerProviderInternal(
            MediaStore.AUTHORITY,
            provider,
        )
    }

    private fun item(
        rowId: Long,
        sourceKind: LocalSourceKind = LocalSourceKind.MEDIASTORE,
        contentUri: String? = "content://media/external/images/media/$rowId",
    ): LocalMediaItem {
        val identity = if (sourceKind == LocalSourceKind.MEDIASTORE) {
            "mediastore:images:$rowId"
        } else {
            "saf:document:$rowId"
        }
        return LocalMediaItem(
            id = StableIds.localMediaId(sourceKind, identity),
            sourceKind = sourceKind,
            sourceIdentity = identity,
            contentUri = contentUri,
            accessState = LocalAccessState.ACCESSIBLE,
            permissionState = MediaPermissionState.FULL,
            displayName = "media-$rowId.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 100,
            dateModifiedMillis = 1_700_000_000_000L,
            lastIndexedAtMillis = 1_700_000_000_000L,
        )
    }

    private fun fakeSender(requestCode: Int = 0): IntentSender {
        val pending = PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent("com.fcg.test.DELETE_CONFIRM"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return pending.intentSender
    }

    @Test
    fun directDeleteRemovesOwnedRowsWithoutConfirmation() = runTest {
        provider.rows += listOf(1L, 2L)
        val service = AndroidLocalDeleteService(context, sdkProvider = { 34 })
        val first = item(1)
        val second = item(2)

        val step = service.requestDelete(listOf(first, second))

        assertThat(step).isInstanceOf(LocalDeleteStep.Done::class.java)
        val done = step as LocalDeleteStep.Done
        assertThat(done.deleted).containsExactly(first.id, second.id)
        assertThat(done.cancelled).isEmpty()
        assertThat(done.failed).isEmpty()
        assertThat(provider.rows).isEmpty()
    }

    @Test
    fun api30BlockedDeleteRequestsBatchConsentAndCancelLeavesEverything() = runTest {
        provider.rows += listOf(1L, 2L)
        provider.blockedRows += listOf(1L, 2L)
        var requestedUris: List<Uri> = emptyList()
        val sender = fakeSender()
        val service = AndroidLocalDeleteService(
            context,
            sdkProvider = { 34 },
            deleteRequestFactory = { _, uris ->
                requestedUris = uris
                sender
            },
        )
        val first = item(1)
        val second = item(2)

        val start = service.requestDelete(listOf(first, second))
        assertThat(start).isInstanceOf(LocalDeleteStep.NeedsConfirmation::class.java)
        start as LocalDeleteStep.NeedsConfirmation
        assertThat(start.intentSender).isSameInstanceAs(sender)
        assertThat(start.pending).containsExactly(first, second)
        assertThat(start.deletedSoFar).isEmpty()
        assertThat(requestedUris).containsExactly(
            Uri.parse("content://media/external/images/media/1"),
            Uri.parse("content://media/external/images/media/2"),
        ).inOrder()

        val cancelled = service.completeAfterConfirmation(start.pending, confirmed = false)
        assertThat(cancelled).isInstanceOf(LocalDeleteStep.Done::class.java)
        val done = cancelled as LocalDeleteStep.Done
        assertThat(done.deleted).isEmpty()
        assertThat(done.cancelled).containsExactly(first.id, second.id)
        assertThat(done.failed).isEmpty()
        assertThat(provider.rows).containsExactly(1L, 2L)
    }

    @Test
    fun api30ConfirmedDeleteRemovesAllAndDoesNotResurrectAlreadyGoneRows() = runTest {
        provider.rows += listOf(1L, 2L)
        provider.blockedRows += listOf(1L, 2L)
        val sender = fakeSender()
        val service = AndroidLocalDeleteService(
            context,
            sdkProvider = { 34 },
            deleteRequestFactory = { _, _ -> sender },
        )
        val first = item(1)
        val second = item(2)
        val start = service.requestDelete(listOf(first, second)) as LocalDeleteStep.NeedsConfirmation

        // Simulate the OS deleting row 1 after approval while row 2 remains deletable once granted.
        provider.rows.remove(1L)
        provider.blockedRows.remove(2L)

        val completed = service.completeAfterConfirmation(start.pending, confirmed = true)
        val done = completed as LocalDeleteStep.Done
        assertThat(done.deleted).containsExactly(first.id, second.id)
        assertThat(done.cancelled).isEmpty()
        assertThat(done.failed).isEmpty()
        assertThat(provider.rows).isEmpty()
    }

    @Test
    fun api29RecoverableExceptionConfirmsSequentiallyAndPreservesProgress() = runTest {
        provider.rows += listOf(1L, 2L)
        provider.blockedRows += listOf(1L, 2L)
        val sender = fakeSender()
        val service = AndroidLocalDeleteService(
            context,
            sdkProvider = { 29 },
            recoverableIntentSender = { sender },
        )
        val first = item(1)
        val second = item(2)

        val start = service.requestDelete(listOf(first, second))
        assertThat(start).isInstanceOf(LocalDeleteStep.NeedsConfirmation::class.java)
        start as LocalDeleteStep.NeedsConfirmation
        assertThat(start.intentSender).isSameInstanceAs(sender)
        assertThat(start.pending).containsExactly(first, second).inOrder()
        assertThat(start.deletedSoFar).isEmpty()

        // User approves deletion of the first item only.
        provider.blockedRows.remove(1L)
        val next = service.completeAfterConfirmation(
            pending = start.pending,
            confirmed = true,
            deletedSoFar = start.deletedSoFar,
            failedSoFar = start.failedSoFar,
        )
        assertThat(next).isInstanceOf(LocalDeleteStep.NeedsConfirmation::class.java)
        next as LocalDeleteStep.NeedsConfirmation
        assertThat(next.pending).containsExactly(second)
        assertThat(next.deletedSoFar).containsExactly(first.id)
        assertThat(provider.rows).containsExactly(2L)

        provider.blockedRows.remove(2L)
        val done = service.completeAfterConfirmation(
            pending = next.pending,
            confirmed = true,
            deletedSoFar = next.deletedSoFar,
            failedSoFar = next.failedSoFar,
        ) as LocalDeleteStep.Done
        assertThat(done.deleted).containsExactly(first.id, second.id)
        assertThat(done.cancelled).isEmpty()
        assertThat(done.failed).isEmpty()
        assertThat(provider.rows).isEmpty()
    }

    @Test
    fun api29CancelRemovesNothing() = runTest {
        provider.rows += 1L
        provider.blockedRows += 1L
        val service = AndroidLocalDeleteService(
            context,
            sdkProvider = { 29 },
            recoverableIntentSender = { fakeSender() },
        )
        val only = item(1)
        val start = service.requestDelete(listOf(only)) as LocalDeleteStep.NeedsConfirmation
        val done = service.completeAfterConfirmation(start.pending, confirmed = false) as LocalDeleteStep.Done
        assertThat(done.deleted).isEmpty()
        assertThat(done.cancelled).containsExactly(only.id)
        assertThat(provider.rows).containsExactly(1L)
    }

    @Test
    fun unsupportedOrUnsafeUrisFailWithoutTouchingResolver() = runTest {
        provider.rows += 1L
        val service = AndroidLocalDeleteService(
            context,
            sdkProvider = { 34 },
            deleteRequestFactory = { _, _ -> error("must not request consent") },
        )
        val saf = item(
            rowId = 7,
            sourceKind = LocalSourceKind.SAF,
            contentUri = "content://com.android.externalstorage.documents/document/primary%3APictures%2Fa.jpg",
        )
        val missingUri = item(8, contentUri = null)
        val fileUri = item(9, contentUri = "file:///sdcard/Pictures/a.jpg")
        val otherAuthority = item(10, contentUri = "content://evil.example/media/1")
        val invalid = item(11, contentUri = "content://media/external/images/media/1") // valid row in provider
        val result = service.requestDelete(listOf(saf, missingUri, fileUri, otherAuthority))
        val done = result as LocalDeleteStep.Done
        assertThat(done.deleted).isEmpty()
        assertThat(done.failed).hasSize(4)
        assertThat(done.failed.values).containsExactly(
            ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
            ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
            ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
            ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
        )
        assertThat(provider.deleteCalls).isEqualTo(0)
        assertThat(provider.rows).containsExactly(1L)

        // A valid item mixed with unsupported ones is still processed.
        val mixed = service.requestDelete(listOf(saf, invalid)) as LocalDeleteStep.Done
        assertThat(mixed.deleted).containsExactly(invalid.id)
        assertThat(mixed.failed.keys).containsExactly(saf.id)
    }

    @Test
    fun failedDeleteRequestMapsToPermissionRevoked() = runTest {
        provider.rows += 1L
        provider.blockedRows += 1L
        val service = AndroidLocalDeleteService(
            context,
            sdkProvider = { 34 },
            deleteRequestFactory = { _, _ -> throw SecurityException("denied") },
        )
        val only = item(1)
        val done = service.requestDelete(listOf(only)) as LocalDeleteStep.Done
        assertThat(done.deleted).isEmpty()
        assertThat(done.failed).containsExactly(only.id, ErrorCategory.PERMISSION_REVOKED)
        assertThat(provider.rows).containsExactly(1L)
    }

    private class FakeDeleteProvider : ContentProvider() {
        val rows: MutableSet<Long> = linkedSetOf()
        val blockedRows: MutableSet<Long> = linkedSetOf()
        var deleteCalls: Int = 0
            private set

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            val columns = (projection ?: arrayOf(MediaStore.MediaColumns._ID)).copyOf()
            val cursor = MatrixCursor(columns)
            val id = uri.lastPathSegment?.toLongOrNull()
            if (id != null && rows.contains(id)) {
                cursor.addRow(columns.map { column ->
                    if (column == MediaStore.MediaColumns._ID) id else null
                }.toTypedArray())
            }
            return cursor
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            deleteCalls++
            val id = uri.lastPathSegment?.toLongOrNull() ?: return 0
            if (blockedRows.contains(id)) throw SecurityException("consent required")
            return if (rows.remove(id)) 1 else 0
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        override fun getType(uri: Uri): String? = null
    }
}
