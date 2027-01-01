package com.fcg.core.data

import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.PreviewThumbnail
import com.fcg.core.model.RemoteReference
import com.fcg.core.model.Sha256
import com.fcg.core.telegramapi.ContentStreamProvider
import com.fcg.core.telegramapi.GatewayError
import com.fcg.core.telegramapi.GatewayResult
import com.fcg.core.telegramapi.InMemoryTelegramGateway
import com.fcg.core.telegramapi.RemoteUploadRequest
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RemoteThumbnailCacheTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private class Fixture(
        maxCacheBytes: Long = 1024L * 1024L,
        maxEntryBytes: Long = 512L * 1024L,
        directory: File = File.createTempFile("fcg-thumb-cache-test", "").let { file ->
            file.delete()
            file
        },
    ) {
        val clock = MutableClock(1_700_000_000_000L)
        val destination = testDestination()
        val gateway = InMemoryTelegramGateway(
            destinations = listOf(destination),
            timeProvider = clock,
            initiallyConnected = true,
        )
        val directory: File = directory
        val cache = RemoteThumbnailCache(gateway, directory, clock, maxCacheBytes, maxEntryBytes)
        private var sequence = 0

        suspend fun seedRemote(
            name: String,
            originalBytes: ByteArray,
            thumbnailBytes: ByteArray? = "preview:$name".toByteArray(),
            thumbnailWidth: Int = 80,
            thumbnailHeight: Int = 60,
        ): Pair<RemoteReference, ByteArray?> {
            sequence++
            val preview = thumbnailBytes?.let {
                PreviewThumbnail(
                    bytes = it,
                    mimeType = PreviewThumbnail.MIME_JPEG,
                    width = thumbnailWidth,
                    height = thumbnailHeight,
                )
            }
            val uploaded = gateway.uploadOriginal(
                RemoteUploadRequest(
                    destinationId = destination.id,
                    destinationPeerId = destination.remotePeerId,
                    clientToken = "client-$sequence",
                    marker = "marker-$sequence",
                    originalDisplayName = name,
                    mimeType = "image/jpeg",
                    sizeBytes = originalBytes.size.toLong(),
                    sha256 = Sha256.hex(originalBytes),
                    content = ContentStreamProvider { ByteArrayInputStream(originalBytes) },
                    thumbnail = preview,
                ),
            )
            assertThat(uploaded).isInstanceOf(GatewayResult.Success::class.java)
            return (uploaded as GatewayResult.Success).value.reference to thumbnailBytes
        }

        fun files(): List<File> = directory.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.name }
    }

    @Test
    fun fetchDownloadsOnlyTheProviderPreviewVerifiesItAndServesOfflineFromCache() = runTest {
        val f = Fixture()
        val original = "full-resolution original photo bytes".toByteArray()
        val previewBytes = "small preview bytes".toByteArray()
        val (reference, _) = f.seedRemote("photo.jpg", original, previewBytes)

        val result = f.cache.fetch(reference)
        assertThat(result).isInstanceOf(ThumbnailFetchResult.Ready::class.java)
        val ready = result as ThumbnailFetchResult.Ready
        assertThat(ready.fromCache).isFalse()
        assertThat(ready.file.readBytes()).isEqualTo(previewBytes)
        assertThat(ready.mimeType).isEqualTo(PreviewThumbnail.MIME_JPEG)
        assertThat(ready.width).isEqualTo(80)
        assertThat(ready.height).isEqualTo(60)
        assertThat(ready.sizeBytes).isEqualTo(previewBytes.size.toLong())
        assertThat(ready.sha256).isEqualTo(sha256(previewBytes))
        assertThat(ready.file.parentFile!!.canonicalPath).isEqualTo(f.directory.canonicalPath)

        // Only the preview path was used; the full original was never downloaded.
        assertThat(f.gateway.thumbnailDownloadCallCount).isEqualTo(1)
        assertThat(f.gateway.downloadCallCount).isEqualTo(0)
        assertThat(f.gateway.storedBytesFor(reference)).isEqualTo(original)
        assertThat(f.gateway.storedThumbnailBytesFor(reference)).isEqualTo(previewBytes)

        // The verified preview remains usable even when the gateway is offline/disconnected.
        assertThat(f.gateway.logout()).isInstanceOf(GatewayResult.Success::class.java)
        f.clock.now += 5_000
        val offline = f.cache.fetch(reference)
        assertThat(offline).isInstanceOf(ThumbnailFetchResult.Ready::class.java)
        val cached = offline as ThumbnailFetchResult.Ready
        assertThat(cached.fromCache).isTrue()
        assertThat(cached.file.readBytes()).isEqualTo(previewBytes)
        assertThat(f.gateway.thumbnailDownloadCallCount).isEqualTo(1)
        assertThat(f.gateway.downloadCallCount).isEqualTo(0)
        val cachedState = f.cache.currentState(reference) as ThumbnailEntryState.Cached
        assertThat(cachedState.lastAccessedAtMillis).isEqualTo(f.clock.now)
    }

    @Test
    fun missingUnsupportedDeletedAndFailedPreviewsLeaveNoPartialFiles() = runTest {
        val f = Fixture()

        val (withoutPreview, _) = f.seedRemote("no-preview.jpg", "original-a".toByteArray(), thumbnailBytes = null)
        val missing = f.cache.fetch(withoutPreview)
        assertThat(missing).isInstanceOf(ThumbnailFetchResult.Failed::class.java)
        assertThat((missing as ThumbnailFetchResult.Failed).category)
            .isEqualTo(ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE)
        assertThat(f.gateway.downloadCallCount).isEqualTo(0)
        assertThat(f.files()).isEmpty()

        val (deletedPreviews, _) = f.seedRemote("deleted.jpg", "original-b".toByteArray())
        assertThat(f.gateway.deleteRemote(deletedPreviews)).isInstanceOf(GatewayResult.Success::class.java)
        val deleted = f.cache.fetch(deletedPreviews)
        assertThat(deleted).isInstanceOf(ThumbnailFetchResult.Failed::class.java)
        assertThat((deleted as ThumbnailFetchResult.Failed).category)
            .isEqualTo(ErrorCategory.REMOTE_UNAVAILABLE)
        assertThat(f.files()).isEmpty()

        val (unsupported, _) = f.seedRemote("unsupported.jpg", "original-c".toByteArray())
        f.gateway.failNextThumbnail(
            GatewayError(ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE, safeDetail = "Provider has no preview"),
        )
        val failed = f.cache.fetch(unsupported)
        assertThat(failed).isInstanceOf(ThumbnailFetchResult.Failed::class.java)
        assertThat((failed as ThumbnailFetchResult.Failed).category)
            .isEqualTo(ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE)
        assertThat(f.cache.currentState(unsupported)).isInstanceOf(ThumbnailEntryState.Failed::class.java)
        assertThat(f.files()).isEmpty()
        assertThat(f.gateway.downloadCallCount).isEqualTo(0)

        // A later retry after a transient provider failure can succeed.
        val (transientItem, _) = f.seedRemote("retry.jpg", "original-d".toByteArray())
        f.gateway.failNextThumbnail(
            GatewayError(ErrorCategory.NETWORK_UNAVAILABLE, safeDetail = "Offline"),
        )
        val transientFailure = f.cache.fetch(transientItem)
        assertThat((transientFailure as ThumbnailFetchResult.Failed).category)
            .isEqualTo(ErrorCategory.NETWORK_UNAVAILABLE)
        assertThat(f.files()).isEmpty()
        val retried = f.cache.fetch(transientItem)
        assertThat(retried).isInstanceOf(ThumbnailFetchResult.Ready::class.java)
        assertThat((retried as ThumbnailFetchResult.Ready).fromCache).isFalse()
    }

    @Test
    fun cacheIsBoundedByEntrySizeAndTotalSizeWithLruEviction() = runTest {
        val f = Fixture(maxCacheBytes = 20, maxEntryBytes = 10)

        val (tooLargeRef, _) = f.seedRemote("too-large.jpg", "original".toByteArray(), ByteArray(11) { 1 })
        val tooLarge = f.cache.fetch(tooLargeRef)
        assertThat(tooLarge).isInstanceOf(ThumbnailFetchResult.Failed::class.java)
        assertThat((tooLarge as ThumbnailFetchResult.Failed).category)
            .isEqualTo(ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE)
        assertThat(f.cache.usage().entryCount).isEqualTo(0)
        assertThat(f.files()).isEmpty()

        val (a, bytesA) = f.seedRemote("a.jpg", "original-a".toByteArray(), ByteArray(8) { 1 })
        val (b, bytesB) = f.seedRemote("b.jpg", "original-b".toByteArray(), ByteArray(8) { 2 })
        val (c, bytesC) = f.seedRemote("c.jpg", "original-c".toByteArray(), ByteArray(8) { 3 })
        assertThat(f.cache.fetch(a)).isInstanceOf(ThumbnailFetchResult.Ready::class.java)
        f.clock.now += 1_000
        assertThat(f.cache.fetch(b)).isInstanceOf(ThumbnailFetchResult.Ready::class.java)
        f.clock.now += 1_000
        // Refresh A so B becomes least recently used.
        val refreshedA = f.cache.fetch(a) as ThumbnailFetchResult.Ready
        assertThat(refreshedA.fromCache).isTrue()
        f.clock.now += 1_000
        assertThat(f.cache.usage().totalBytes).isEqualTo(16)
        assertThat(f.cache.usage().entryCount).isEqualTo(2)

        assertThat(f.cache.fetch(c)).isInstanceOf(ThumbnailFetchResult.Ready::class.java)
        assertThat(f.cache.usage().totalBytes).isEqualTo(16)
        assertThat(f.cache.usage().entryCount).isEqualTo(2)
        assertThat(f.cache.currentState(b)).isEqualTo(ThumbnailEntryState.NotCached)
        val stateA = f.cache.currentState(a) as ThumbnailEntryState.Cached
        assertThat(stateA.file.readBytes()).isEqualTo(bytesA)
        val stateC = f.cache.currentState(c) as ThumbnailEntryState.Cached
        assertThat(stateC.file.readBytes()).isEqualTo(bytesC)
        assertThat(bytesB).isNotNull()

        // The evicted item is re-fetched from Telegram's preview path, not from the full original.
        val refetchedB = f.cache.fetch(b) as ThumbnailFetchResult.Ready
        assertThat(refetchedB.fromCache).isFalse()
        assertThat(f.cache.usage().totalBytes).isEqualTo(16)
        assertThat(f.gateway.downloadCallCount).isEqualTo(0)
        assertThat(f.cache.usage().totalBytes).isAtMost(f.cache.maxCacheBytes)
    }

    @Test
    fun corruptedOrTruncatedCacheFileIsRejectedAndReplacedOnlyAfterVerification() = runTest {
        val f = Fixture()
        val previewBytes = "preview bytes exactly".toByteArray()
        val (reference, _) = f.seedRemote("tamper.jpg", "original".toByteArray(), previewBytes)

        val first = f.cache.fetch(reference) as ThumbnailFetchResult.Ready
        val cachedFile = first.file
        // Same length, different bytes: must be detected by checksum rather than served.
        val tampered = ByteArray(previewBytes.size) { (previewBytes[it].toInt() xor 0x55).toByte() }
        cachedFile.writeBytes(tampered)
        val second = f.cache.fetch(reference)
        assertThat(second).isInstanceOf(ThumbnailFetchResult.Ready::class.java)
        val ready = second as ThumbnailFetchResult.Ready
        assertThat(ready.fromCache).isFalse()
        assertThat(ready.file.readBytes()).isEqualTo(previewBytes)
        assertThat(f.gateway.thumbnailDownloadCallCount).isEqualTo(2)
        assertThat(f.gateway.downloadCallCount).isEqualTo(0)

        // Same-length corruption is also rejected during cleanup and cannot survive as cached.
        f.cache.currentState(reference).let { state ->
            assertThat(state).isInstanceOf(ThumbnailEntryState.Cached::class.java)
            (state as ThumbnailEntryState.Cached).file.writeBytes(tampered)
        }
        val cleaned = f.cache.cleanup()
        assertThat(cleaned.entriesRemoved).isGreaterThan(0)
        assertThat(f.cache.usage().entryCount).isEqualTo(0)
        assertThat(f.cache.currentState(reference)).isEqualTo(ThumbnailEntryState.NotCached)
        val third = f.cache.fetch(reference) as ThumbnailFetchResult.Ready
        assertThat(third.file.readBytes()).isEqualTo(previewBytes)

        // Truncated files are rejected too.
        (f.cache.currentState(reference) as ThumbnailEntryState.Cached).file.writeBytes(byteArrayOf(1))
        assertThat(f.cache.cleanup().entriesRemoved).isGreaterThan(0)
        assertThat(f.cache.usage().entryCount).isEqualTo(0)
        val fourth = f.cache.fetch(reference) as ThumbnailFetchResult.Ready
        assertThat(fourth.file.readBytes()).isEqualTo(previewBytes)
        assertThat(f.gateway.downloadCallCount).isEqualTo(0)
    }

    @Test
    fun cleanupRemovesOnlyOwnedOrphansAndClearKeepsRemoteAndOtherFilesIntact() = runTest {
        val directory = temporaryFolder.newFolder("thumb-cache")
        val f = Fixture(directory = directory)
        val previewBytes = "clearable preview".toByteArray()
        val originalBytes = "original must remain".toByteArray()
        val (reference, _) = f.seedRemote("clear.jpg", originalBytes, previewBytes)
        val ready = f.cache.fetch(reference) as ThumbnailFetchResult.Ready
        assertThat(ready.file.exists()).isTrue()

        val orphanPart = File(directory, "fcg-thumb-tmp-orphan.part").apply { writeBytes(ByteArray(4)) }
        val orphanThumb = File(directory, "fcg-thumb-orphan.thumb").apply { writeBytes(ByteArray(3)) }
        val unrelated = File(directory, "keep.txt").apply { writeText("not owned by the cache") }
        val unrelatedTemp = File(directory, "keep.tmp").apply { writeText("not owned either") }
        val cleanup = f.cache.cleanup()
        assertThat(cleanup.entriesRemoved).isEqualTo(0)
        assertThat(orphanPart.exists()).isFalse()
        assertThat(orphanThumb.exists()).isFalse()
        assertThat(unrelated.exists()).isTrue()
        assertThat(unrelatedTemp.exists()).isTrue()
        assertThat(ready.file.exists()).isTrue()

        val clear = f.cache.clear()
        assertThat(clear.entriesRemoved).isEqualTo(1)
        assertThat(clear.bytesFreed).isEqualTo(previewBytes.size.toLong())
        assertThat(f.cache.usage().entryCount).isEqualTo(0)
        assertThat(f.catalogFiles(directory)).isEmpty()
        assertThat(unrelated.exists()).isTrue()
        assertThat(unrelatedTemp.exists()).isTrue()
        assertThat(f.gateway.storedItemCount()).isEqualTo(1)
        assertThat(f.gateway.storedBytesFor(reference)).isEqualTo(originalBytes)
        assertThat(f.gateway.storedThumbnailBytesFor(reference)).isEqualTo(previewBytes)
        assertThat(f.gateway.deleteCallCount).isEqualTo(0)

        val fetchedAgain = f.cache.fetch(reference) as ThumbnailFetchResult.Ready
        assertThat(fetchedAgain.fromCache).isFalse()
        assertThat(fetchedAgain.file.readBytes()).isEqualTo(previewBytes)
    }

    @Test
    fun failedPreviewReceiptChecksumAndNonImageTypeAreRejectedWithoutPartialFiles() = runTest {
        val f = Fixture()
        val previewBytes = "preview bytes".toByteArray()
        val (reference, _) = f.seedRemote("receipt.jpg", "original".toByteArray(), previewBytes)

        val badChecksumGateway = object : com.fcg.core.telegramapi.TelegramGateway by f.gateway {
            override suspend fun downloadThumbnail(
                reference: RemoteReference,
                sink: java.io.OutputStream,
                onProgress: (bytesTransferred: Long) -> Unit,
            ): GatewayResult<com.fcg.core.telegramapi.ThumbnailReceipt> {
                val delegated = f.gateway.downloadThumbnail(reference, sink, onProgress)
                return when (delegated) {
                    is GatewayResult.Success -> GatewayResult.Success(
                        delegated.value.copy(sha256 = "f".repeat(64)),
                    )
                    is GatewayResult.Failure -> delegated
                }
            }
        }
        val badChecksumCache = RemoteThumbnailCache(
            badChecksumGateway,
            File(f.directory, "checksum").apply { mkdirs() },
            f.clock,
        )
        val checksumResult = badChecksumCache.fetch(reference)
        assertThat(checksumResult).isInstanceOf(ThumbnailFetchResult.Failed::class.java)
        assertThat((checksumResult as ThumbnailFetchResult.Failed).category)
            .isEqualTo(ErrorCategory.INTEGRITY_MISMATCH)
        assertThat(badChecksumCache.usage().entryCount).isEqualTo(0)
        assertThat(File(f.directory, "checksum").listFiles().orEmpty()).isEmpty()

        val nonImageGateway = object : com.fcg.core.telegramapi.TelegramGateway by f.gateway {
            override suspend fun downloadThumbnail(
                reference: RemoteReference,
                sink: java.io.OutputStream,
                onProgress: (bytesTransferred: Long) -> Unit,
            ): GatewayResult<com.fcg.core.telegramapi.ThumbnailReceipt> {
                val delegated = f.gateway.downloadThumbnail(reference, sink, onProgress)
                return when (delegated) {
                    is GatewayResult.Success -> GatewayResult.Success(
                        delegated.value.copy(mimeType = "application/octet-stream"),
                    )
                    is GatewayResult.Failure -> delegated
                }
            }
        }
        val nonImageCache = RemoteThumbnailCache(
            nonImageGateway,
            File(f.directory, "non-image").apply { mkdirs() },
            f.clock,
        )
        val nonImageResult = nonImageCache.fetch(reference)
        assertThat(nonImageResult).isInstanceOf(ThumbnailFetchResult.Failed::class.java)
        assertThat((nonImageResult as ThumbnailFetchResult.Failed).category)
            .isEqualTo(ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE)
        assertThat(nonImageCache.usage().entryCount).isEqualTo(0)
        assertThat(File(f.directory, "non-image").listFiles().orEmpty()).isEmpty()
    }

    @Test
    fun clearDuringInFlightFetchNeverCommitsLateBytes() = runTest {
        val f = Fixture()
        val previewBytes = "concurrent preview".toByteArray()
        val (reference, _) = f.seedRemote("race.jpg", "original".toByteArray(), previewBytes)
        val blocker = kotlinx.coroutines.CompletableDeferred<Unit>()
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val blockingGateway = object : com.fcg.core.telegramapi.TelegramGateway by f.gateway {
            override suspend fun downloadThumbnail(
                reference: RemoteReference,
                sink: java.io.OutputStream,
                onProgress: (bytesTransferred: Long) -> Unit,
            ): GatewayResult<com.fcg.core.telegramapi.ThumbnailReceipt> {
                entered.complete(Unit)
                blocker.await()
                return f.gateway.downloadThumbnail(reference, sink, onProgress)
            }
        }
        val cache = RemoteThumbnailCache(blockingGateway, f.directory, f.clock)
        val job = CoroutineScope(Dispatchers.Default).async {
            cache.fetch(reference)
        }
        entered.await()
        cache.clear()
        blocker.complete(Unit)
        val result = job.await()
        assertThat(result).isEqualTo(ThumbnailFetchResult.Cancelled)
        assertThat(cache.usage().entryCount).isEqualTo(0)
        assertThat(cache.currentState(reference)).isEqualTo(ThumbnailEntryState.NotCached)
        assertThat(f.files()).isEmpty()
    }

    private fun Fixture.catalogFiles(directory: File): List<File> =
        directory.listFiles().orEmpty().filter {
            it.isFile && (it.name.startsWith("fcg-thumb-") || it.name.startsWith("fcg-thumb-tmp-"))
        }
}
