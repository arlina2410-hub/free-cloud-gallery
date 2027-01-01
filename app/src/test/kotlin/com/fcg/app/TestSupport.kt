package com.fcg.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.fcg.core.data.LocalMediaRepository
import com.fcg.core.database.FcgDatabase
import com.fcg.core.media.MediaPermissionInspector
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalMediaId
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.LocalMediaSource
import com.fcg.core.model.LocalSourceKind
import com.fcg.core.model.MediaCategory
import com.fcg.core.model.MediaDiscoveryResult
import com.fcg.core.model.MediaPermissionSnapshot
import com.fcg.core.model.MediaPermissionState
import com.fcg.core.model.TimeProvider
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class MutableClock(var now: Long = 1_700_000_000_000L) : TimeProvider {
    override fun nowMillis(): Long = now
}

fun openTestDatabase(): FcgDatabase {
    val context = ApplicationProvider.getApplicationContext<Context>()
    return Room.inMemoryDatabaseBuilder(context, FcgDatabase::class.java)
        .allowMainThreadQueries()
        .build()
}

private val preferenceCounter = AtomicInteger(0)

fun uniquePreferenceName(): String = "fcg_test_prefs_${System.nanoTime()}_${preferenceCounter.incrementAndGet()}"

fun testItem(
    id: String,
    name: String,
    mime: String? = "image/jpeg",
    contentUri: String? = "content://media/external/images/media/$id",
    capture: Long? = 1_700_000_000_000L,
    modified: Long? = 1_699_999_000_000L,
    folderId: String? = "folder-camera",
    folderName: String? = "Camera",
    size: Long = 1_000L,
    hidden: Boolean = false,
    access: LocalAccessState = LocalAccessState.ACCESSIBLE,
    permission: MediaPermissionState = MediaPermissionState.FULL,
    width: Int? = 1080,
    height: Int? = 1920,
    durationMs: Long? = null,
): LocalMediaItem = LocalMediaItem(
    id = LocalMediaId(id),
    sourceKind = LocalSourceKind.MEDIASTORE,
    sourceIdentity = "mediastore:images:$id",
    contentUri = contentUri,
    accessState = access,
    permissionState = permission,
    displayName = name,
    mimeType = mime,
    sizeBytes = size,
    captureDateMillis = capture,
    dateModifiedMillis = modified,
    width = width,
    height = height,
    durationMs = durationMs,
    hidden = hidden,
    folderId = folderId,
    folderName = folderName,
    lastIndexedAtMillis = 1_700_000_000_000L,
)

fun snapshot(
    state: MediaPermissionState,
    categories: Set<MediaCategory> = when (state) {
        MediaPermissionState.FULL -> setOf(MediaCategory.PHOTO, MediaCategory.VIDEO)
        MediaPermissionState.PARTIAL -> setOf(MediaCategory.PHOTO)
        else -> emptySet()
    },
    observedAtMillis: Long = 1_700_000_000_000L,
): MediaPermissionSnapshot = MediaPermissionSnapshot(state, categories, observedAtMillis)

class FakeMediaSource(
    override val sourceKind: LocalSourceKind = LocalSourceKind.MEDIASTORE,
) : LocalMediaSource {
    var result: MediaDiscoveryResult = MediaDiscoveryResult(
        permission = snapshot(MediaPermissionState.FULL),
        items = emptyList(),
    )
    var throwError: Exception? = null
    val calls = AtomicInteger(0)

    override suspend fun discover(nowMillis: Long): MediaDiscoveryResult {
        calls.incrementAndGet()
        throwError?.let { throw it }
        return result
    }
}

class FakePermissionInspector(
    @Volatile var current: MediaPermissionSnapshot = snapshot(MediaPermissionState.FULL),
) : MediaPermissionInspector {
    override fun inspect(nowMillis: Long): MediaPermissionSnapshot = current
}

class TestRepository(
    val database: FcgDatabase = openTestDatabase(),
    val clock: MutableClock = MutableClock(),
) {
    val repository = LocalMediaRepository(database, clock)
}
