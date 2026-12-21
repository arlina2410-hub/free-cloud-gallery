package com.fcg.core.media

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.MediaStore
import com.fcg.core.model.HashState
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.LocalMediaSource
import com.fcg.core.model.LocalSourceKind
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.MediaDiscoveryFailure
import com.fcg.core.model.MediaDiscoveryResult
import com.fcg.core.model.MediaPermissionSnapshot
import com.fcg.core.model.MediaPermissionState
import com.fcg.core.model.StableIds
import com.fcg.core.model.TimeProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object MediaStoreIdentity {
    const val COLLECTION_IMAGES = "images"
    const val COLLECTION_VIDEO = "video"
    const val COLLECTION_DOWNLOADS = "downloads"

    fun forRow(collection: String, rowId: Long): String = "mediastore:$collection:$rowId"
}

/**
 * Queries MediaStore Images and Videos with the user's actual permission scope. Rows that fail
 * parsing are isolated and reported as generic failures without leaking paths or filenames.
 */
class MediaStoreLocalMediaSource(
    private val context: Context,
    private val permissionInspector: MediaPermissionInspector,
    private val timeProvider: TimeProvider,
) : LocalMediaSource {
    override val sourceKind: LocalSourceKind = LocalSourceKind.MEDIASTORE

    override suspend fun discover(nowMillis: Long): MediaDiscoveryResult = withContext(Dispatchers.IO) {
        val snapshot = permissionInspector.inspect(nowMillis)
        if (snapshot.state == MediaPermissionState.DENIED ||
            snapshot.state == MediaPermissionState.UNKNOWN ||
            snapshot.availableCategories.isEmpty()
        ) {
            return@withContext MediaDiscoveryResult(
                permission = snapshot,
                items = emptyList(),
                failures = emptyList(),
            )
        }
        val items = ArrayList<LocalMediaItem>()
        val failures = ArrayList<MediaDiscoveryFailure>()
        var securityDenied = false
        val resolvedCategories = snapshot.availableCategories.toMutableSet()

        if (MediaCategory.PHOTO in snapshot.availableCategories) {
            val outcome = queryCollection(
                collectionKey = MediaStoreIdentity.COLLECTION_IMAGES,
                collectionUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                nowMillis = nowMillis,
                permissionState = snapshot.state,
            )
            if (outcome.securityDenied) {
                securityDenied = true
                resolvedCategories.remove(MediaCategory.PHOTO)
            }
            items += outcome.items
            failures += outcome.failures
        }
        if (MediaCategory.VIDEO in snapshot.availableCategories) {
            val outcome = queryCollection(
                collectionKey = MediaStoreIdentity.COLLECTION_VIDEO,
                collectionUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                nowMillis = nowMillis,
                permissionState = snapshot.state,
            )
            if (outcome.securityDenied) {
                securityDenied = true
                resolvedCategories.remove(MediaCategory.VIDEO)
            }
            items += outcome.items
            failures += outcome.failures
        }

        val finalSnapshot = if (securityDenied) {
            val state = when {
                resolvedCategories.isEmpty() -> MediaPermissionState.DENIED
                snapshot.state == MediaPermissionState.FULL && resolvedCategories.size < snapshot.availableCategories.size ->
                    MediaPermissionState.PARTIAL
                else -> snapshot.state
            }
            MediaPermissionSnapshot(
                state = state,
                availableCategories = resolvedCategories.toSet(),
                observedAtMillis = nowMillis,
            )
        } else {
            snapshot
        }
        MediaDiscoveryResult(permission = finalSnapshot, items = items, failures = failures)
    }

    private data class QueryOutcome(
        val items: List<LocalMediaItem>,
        val failures: List<MediaDiscoveryFailure>,
        val securityDenied: Boolean,
    )

    private fun queryCollection(
        collectionKey: String,
        collectionUri: Uri,
        nowMillis: Long,
        permissionState: MediaPermissionState,
    ): QueryOutcome {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.BUCKET_ID,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
        )
        val items = ArrayList<LocalMediaItem>()
        val failures = ArrayList<MediaDiscoveryFailure>()
        val cursor: Cursor? = try {
            context.contentResolver.query(
                collectionUri,
                projection,
                null,
                null,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
            )
        } catch (_: SecurityException) {
            failures += MediaDiscoveryFailure("MediaStore access was denied")
            return QueryOutcome(emptyList(), failures, securityDenied = true)
        } catch (_: Exception) {
            failures += MediaDiscoveryFailure("MediaStore query failed")
            return QueryOutcome(emptyList(), failures, securityDenied = false)
        }
        if (cursor == null) {
            failures += MediaDiscoveryFailure("MediaStore returned no results")
            return QueryOutcome(emptyList(), failures, securityDenied = false)
        }
        cursor.use { c ->
            val idIndex = c.getColumnIndex(MediaStore.MediaColumns._ID)
            val nameIndex = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            val mimeIndex = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
            val sizeIndex = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
            val modifiedIndex = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
            val takenIndex = c.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)
            val widthIndex = c.getColumnIndex(MediaStore.MediaColumns.WIDTH)
            val heightIndex = c.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
            val durationIndex = c.getColumnIndex(MediaStore.MediaColumns.DURATION)
            val bucketIndex = c.getColumnIndex(MediaStore.MediaColumns.BUCKET_ID)
            val bucketNameIndex = c.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            if (idIndex < 0 || nameIndex < 0) {
                failures += MediaDiscoveryFailure("MediaStore result had an unexpected schema")
                return QueryOutcome(emptyList(), failures, securityDenied = false)
            }
            while (c.moveToNext()) {
                try {
                    val rowId = c.getLong(idIndex)
                    val displayName = c.getString(nameIndex)
                    if (displayName.isNullOrBlank()) {
                        failures += MediaDiscoveryFailure("MediaStore row was missing a display name")
                        continue
                    }
                    val sourceIdentity = MediaStoreIdentity.forRow(collectionKey, rowId)
                    val sizeRaw = if (sizeIndex >= 0 && !c.isNull(sizeIndex)) c.getLong(sizeIndex) else null
                    val modifiedSec = if (modifiedIndex >= 0 && !c.isNull(modifiedIndex)) c.getLong(modifiedIndex) else 0L
                    val takenMs = if (takenIndex >= 0 && !c.isNull(takenIndex)) c.getLong(takenIndex) else 0L
                    val widthRaw = if (widthIndex >= 0 && !c.isNull(widthIndex)) c.getInt(widthIndex) else 0
                    val heightRaw = if (heightIndex >= 0 && !c.isNull(heightIndex)) c.getInt(heightIndex) else 0
                    val durationRaw = if (durationIndex >= 0 && !c.isNull(durationIndex)) c.getLong(durationIndex) else 0L
                    val bucketId = if (bucketIndex >= 0 && !c.isNull(bucketIndex)) c.getString(bucketIndex) else null
                    val bucketName = if (bucketNameIndex >= 0 && !c.isNull(bucketNameIndex)) c.getString(bucketNameIndex) else null
                    val mime = if (mimeIndex >= 0 && !c.isNull(mimeIndex)) c.getString(mimeIndex) else null
                    items += LocalMediaItem(
                        id = StableIds.localMediaId(LocalSourceKind.MEDIASTORE, sourceIdentity),
                        sourceKind = LocalSourceKind.MEDIASTORE,
                        sourceIdentity = sourceIdentity,
                        contentUri = ContentUris.withAppendedId(collectionUri, rowId).toString(),
                        accessState = LocalAccessState.ACCESSIBLE,
                        permissionState = permissionState,
                        displayName = displayName,
                        mimeType = mime,
                        sizeBytes = sizeRaw?.takeIf { it >= 0 },
                        captureDateMillis = takenMs.takeIf { it > 0 },
                        dateModifiedMillis = modifiedSec.takeIf { it > 0 }?.times(1_000L),
                        width = widthRaw.takeIf { it > 0 },
                        height = heightRaw.takeIf { it > 0 },
                        durationMs = durationRaw.takeIf { it > 0 },
                        sha256 = null,
                        hashState = HashState.NOT_COMPUTED,
                        hidden = false,
                        folderId = bucketId?.let { "mediastore:$collectionKey:bucket:$it" },
                        folderName = bucketName,
                        lastIndexedAtMillis = nowMillis,
                    )
                } catch (_: Exception) {
                    failures += MediaDiscoveryFailure("MediaStore row could not be read")
                }
            }
        }
        return QueryOutcome(items, failures, securityDenied = false)
    }
}
