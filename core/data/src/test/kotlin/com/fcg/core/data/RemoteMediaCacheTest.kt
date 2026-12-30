package com.fcg.core.data

import com.fcg.core.model.DestinationId
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.IntegrityEvidence
import com.fcg.core.model.IntegrityLevel
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.RemoteBackupRecord
import com.fcg.core.model.RemoteBackupStatus
import com.fcg.core.model.RemoteReference
import com.fcg.core.telegramapi.ContentStreamProvider
import com.fcg.core.telegramapi.DownloadReceipt
import com.fcg.core.telegramapi.GatewayError
import com.fcg.core.telegramapi.GatewayResult
import com.fcg.core.telegramapi.InMemoryTelegramGateway
import com.fcg.core.telegramapi.RemoteUploadRequest
import com.fcg.core.telegramapi.TelegramGateway
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class RemoteMediaCacheTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private class Fixture(maxCacheBytes: Long = 1024L * 1024L) {
        val clock = MutableClock(1_700_000_000_000L)
        val destination = testDestination()
        val gateway = InMemoryTelegramGateway(
            destinations = listOf(destination),
            timeProvider = clock,
            initiallyConnected = true,
        )
        val directory: File = File.createTempFile("fcg-cache-test", "").let { file ->
            file.delete()
            file.mkdirs()
            file
        }
        val cache = RemoteMediaCache(gateway, directory, clock, maxCacheBytes)

        suspend fun seedRemote(
            name: String,
            bytes: ByteArray,
            recordSha: String? = sha256(bytes),
            recordSize: Long = bytes.size.toLong(),
        ): RemoteBackupRecord {
            val upload = gateway.uploadOriginal(
                RemoteUploadRequest(
                    destinationId = destination.id,
                    destinationPeerId = destination.remotePeerId,
                    clientToken = "client-$name",
                    marker = "marker-$name",
                    originalDisplayName = name,
                    mimeType = "image/jpeg",
                    sizeBytes = bytes.size.toLong(),
                    sha256 = sha256(bytes),
                    content = ContentStreamProvider { ByteArrayInputStream(bytes) },
                ),
            )
            val receipt = (upload as GatewayResult.Success).value
            return recordFor(
                id = "rb-$name",
                reference = receipt.reference,
                name = name,
                size = recordSize,
                sha = recordSha,
            )
        }

        fun recordFor(
            id: String,
            reference: RemoteReference,
            name: String = "$id.jpg",
            size: Long = 10,
            sha: String? = "a".repeat(64),
        ): RemoteBackupRecord = RemoteBackupRecord(
            id = RemoteBackupId(id),
            destinationId = reference.destinationId,
            remoteReference = reference,
            originalDisplayName = name,
            originalMimeType = "image/jpeg",
            originalSizeBytes = size,
            uploadedAtMillis = clock.now - 1_000,
            originalSha256 = sha,
            integrity = IntegrityEvidence(IntegrityLevel.SHA256_VERIFIED, null, clock.now - 1_000),
            status = RemoteBackupStatus.CONFIRMED,
            confirmedAtMillis = clock.now - 1_000,
        )

        fun cacheEntryFiles(): List<File> =
            directory.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.name }
    }

    @Test
    fun fetchDownloadsOriginalVerifiesIntegrityThenServesFromCache() = runTest {
        val f = Fixture()
        val bytes = "original photo bytes".toByteArray()
        val record = f.seedRemote("photo.jpg", bytes)

        val first = f.cache.fetch(record)
        assertThat(first).isInstanceOf(CacheFetchResult.Ready::class.java)
        val ready = first as CacheFetchResult.Ready
        assertThat(ready.fromCache).isFalse()
        assertThat(ready.sizeBytes).isEqualTo(bytes.size.toLong())
        assertThat(ready.sha256).isEqualTo(sha256(bytes))
        assertThat(ready.file.readBytes()).isEqualTo(bytes)
        assertThat(ready.file.parentFile!!.canonicalPath).isEqualTo(f.directory.canonicalPath)
        assertThat(f.gateway.downloadCallCount).isEqualTo(1)
        assertThat(f.cache.currentState(record.id)).isInstanceOf(CacheEntryState.Cached::class.java)
        assertThat(f.cache.usage().entryCount).isEqualTo(1)
        assertThat(f.cache.usage().totalBytes).isEqualTo(bytes.size.toLong())

        f.clock.now += 5_000
        val second = f.cache.fetch(record) as CacheFetchResult.Ready
        assertThat(second.fromCache).isTrue()
        assertThat(second.file.readBytes()).isEqualTo(bytes)
        assertThat(f.gateway.downloadCallCount).isEqualTo(1)
        val cachedState = f.cache.currentState(record.id) as CacheEntryState.Cached
        assertThat(cachedState.lastAccessedAtMillis).isEqualTo(f.clock.now)
    }

    @Test
    fun fetchRejectsChecksumMismatchAgainstConfirmedRecordAndKeepsNoPartialFile() = runTest {
        val f = Fixture()
        val bytes = "original photo bytes".toByteArray()
        val record = f.seedRemote("bad-sha.jpg", bytes, recordSha = "0".repeat(64))

        val result = f.cache.fetch(record)
        assertThat(result).isInstanceOf(CacheFetchResult.Failed::class.java)
        assertThat((result as CacheFetchResult.Failed).category).isEqualTo(ErrorCategory.INTEGRITY_MISMATCH)
        assertThat(f.cache.currentState(record.id))
            .isEqualTo(CacheEntryState.Failed(ErrorCategory.INTEGRITY_MISMATCH, result.detail))
        assertThat(f.cache.usage().entryCount).isEqualTo(0)
        assertThat(f.cacheEntryFiles()).isEmpty()
    }

    @Test
    fun fetchRejectsGatewayChecksumMismatchAndSizeMismatch() = runTest {
        val f = Fixture()
        val bytes = "exact bytes".toByteArray()
        val uploaded = f.seedRemote("checksum.jpg", bytes)
        val badReceiptGateway = object : TelegramGateway by f.gateway {
            override suspend fun downloadOriginal(
                reference: RemoteReference,
                sink: OutputStream,
                onProgress: (bytesTransferred: Long) -> Unit,
            ): GatewayResult<DownloadReceipt> {
                val delegated = f.gateway.downloadOriginal(reference, sink, onProgress)
                return when (delegated) {
                    is GatewayResult.Success -> GatewayResult.Success(
                        delegated.value.copy(sha256 = "f".repeat(64)),
                    )
                    is GatewayResult.Failure -> delegated
                }
            }
        }
        val checksumCache = RemoteMediaCache(badReceiptGateway, File(f.directory, "checksum").apply { mkdirs() }, f.clock)
        val checksumResult = checksumCache.fetch(uploaded)
        assertThat((checksumResult as CacheFetchResult.Failed).category).isEqualTo(ErrorCategory.INTEGRITY_MISMATCH)
        assertThat(checksumCache.usage().entryCount).isEqualTo(0)
        assertThat(checksumCache.currentState(uploaded.id))
            .isInstanceOf(CacheEntryState.Failed::class.java)

        val wrongSizeRecord = uploaded.copy(originalSizeBytes = bytes.size.toLong() + 1L)
        val sizeResult = f.cache.fetch(wrongSizeRecord)
        assertThat((sizeResult as CacheFetchResult.Failed).category).isEqualTo(ErrorCategory.INTEGRITY_MISMATCH)
        assertThat(f.cache.usage().entryCount).isEqualTo(0)
        assertThat(f.cacheEntryFiles()).isEmpty()
    }

    @Test
    fun fetchMapsGatewayFailureAndCanRetrySuccessfully() = runTest {
        val f = Fixture()
        val bytes = "retryable photo".toByteArray()
        val record = f.seedRemote("retry.jpg", bytes)
        f.gateway.failNextDownload(GatewayError(ErrorCategory.NETWORK_UNAVAILABLE, safeDetail = "Offline"))

        val failed = f.cache.fetch(record)
        assertThat(failed).isInstanceOf(CacheFetchResult.Failed::class.java)
        assertThat((failed as CacheFetchResult.Failed).category).isEqualTo(ErrorCategory.NETWORK_UNAVAILABLE)
        assertThat(f.cache.currentState(record.id)).isInstanceOf(CacheEntryState.Failed::class.java)
        assertThat(f.cacheEntryFiles()).isEmpty()

        f.clock.now += 1_000
        val retried = f.cache.fetch(record)
        assertThat(retried).isInstanceOf(CacheFetchResult.Ready::class.java)
        assertThat((retried as CacheFetchResult.Ready).file.readBytes()).isEqualTo(bytes)
        assertThat(f.cache.usage().entryCount).isEqualTo(1)
    }

    @Test
    fun fetchRejectsItemLargerThanLimitWithoutDownloading() = runTest {
        val f = Fixture(maxCacheBytes = 16)
        val bytes = "this is longer than sixteen bytes".toByteArray()
        val record = f.seedRemote("large.jpg", bytes)

        val result = f.cache.fetch(record)
        assertThat(result).isInstanceOf(CacheFetchResult.Failed::class.java)
        assertThat((result as CacheFetchResult.Failed).category).isEqualTo(ErrorCategory.STORAGE_LOW)
        assertThat(f.gateway.downloadCallCount).isEqualTo(0)
        assertThat(f.cache.usage().entryCount).isEqualTo(0)
        assertThat(f.cacheEntryFiles()).isEmpty()
    }

    @Test
    fun fetchFailsClosedWhenCacheDirectoryIsUnavailable() = runTest {
        val f = Fixture()
        val bytes = "bytes".toByteArray()
        val record = f.seedRemote("dir.jpg", bytes)
        val notDirectory = File(f.directory, "not-a-directory").apply { writeText("file") }
        val blockedCache = RemoteMediaCache(f.gateway, notDirectory, f.clock)

        val result = blockedCache.fetch(record)
        assertThat(result).isInstanceOf(CacheFetchResult.Failed::class.java)
        assertThat((result as CacheFetchResult.Failed).category).isEqualTo(ErrorCategory.STORAGE_LOW)
        assertThat(blockedCache.usage().entryCount).isEqualTo(0)
    }

    @Test
    fun cancelDiscardsPartialDownloadAndMarksCancelled() = runTest {
        val f = Fixture()
        val bytes = "partial download bytes".toByteArray()
        val record = f.seedRemote("cancel.jpg", bytes)
        val started = CompletableDeferred<Unit>()
        val never = CompletableDeferred<Unit>()
        val hangingGateway = object : TelegramGateway by f.gateway {
            override suspend fun downloadOriginal(
                reference: RemoteReference,
                sink: OutputStream,
                onProgress: (bytesTransferred: Long) -> Unit,
            ): GatewayResult<DownloadReceipt> {
                sink.write(bytes, 0, 4)
                sink.flush()
                onProgress(4)
                started.complete(Unit)
                never.await()
                return GatewayResult.Success(DownloadReceipt(bytes.size.toLong(), sha256(bytes)))
            }
        }
        val cache = RemoteMediaCache(hangingGateway, f.directory, f.clock)
        var failed: Throwable? = null
        val job = launch {
            try {
                cache.fetch(record)
            } catch (error: Throwable) {
                failed = error
            }
        }
        started.await()
        runCurrent()
        assertThat(cache.currentState(record.id))
            .isEqualTo(CacheEntryState.Downloading(4L, bytes.size.toLong()))

        cache.cancel(record.id)
        job.join()
        assertThat(failed).isInstanceOf(kotlinx.coroutines.CancellationException::class.java)
        assertThat(cache.currentState(record.id)).isEqualTo(CacheEntryState.Cancelled)
        assertThat(cache.usage().entryCount).isEqualTo(0)
        assertThat(f.cacheEntryFiles()).isEmpty()
    }

    @Test
    fun evictAndClearDeleteOnlyAppPrivateCacheFiles() = runTest {
        val f = Fixture()
        val bytesA = "aaaaa".toByteArray()
        val bytesB = "bbbbb".toByteArray()
        val recordA = f.seedRemote("a.jpg", bytesA)
        val recordB = f.seedRemote("b.jpg", bytesB)
        f.cache.fetch(recordA)
        f.cache.fetch(recordB)
        assertThat(f.cache.usage().entryCount).isEqualTo(2)

        val sibling = File(f.directory.parentFile, "restored-original-${System.nanoTime()}.jpg").apply {
            writeBytes(bytesA)
        }
        val unrelatedInCache = File(f.directory, "unrelated-user-file.bin").apply { writeBytes(bytesB) }
        try {
            f.cache.evict(recordA.id)
            assertThat(f.cache.currentState(recordA.id)).isEqualTo(CacheEntryState.NotCached)
            assertThat(f.cache.currentState(recordB.id)).isInstanceOf(CacheEntryState.Cached::class.java)
            assertThat(f.cache.usage().entryCount).isEqualTo(1)
            assertThat(sibling.readBytes()).isEqualTo(bytesA)
            assertThat(unrelatedInCache.readBytes()).isEqualTo(bytesB)

            val cleared = f.cache.clear()
            assertThat(cleared.entriesRemoved).isEqualTo(1)
            assertThat(cleared.bytesFreed).isEqualTo(bytesB.size.toLong())
            assertThat(f.cache.usage().entryCount).isEqualTo(0)
            assertThat(f.cache.currentState(recordB.id)).isEqualTo(CacheEntryState.NotCached)
            assertThat(f.cacheEntryFiles().map { it.name }).containsExactly("unrelated-user-file.bin")
            assertThat(sibling.readBytes()).isEqualTo(bytesA)
            // Remote originals are untouched by eviction and cache clearing.
            assertThat(f.gateway.storedItemCount()).isEqualTo(2)
            assertThat(f.gateway.storedBytesFor(recordA.remoteReference)).isEqualTo(bytesA)
            assertThat(f.gateway.storedBytesFor(recordB.remoteReference)).isEqualTo(bytesB)
        } finally {
            sibling.delete()
        }
    }

    @Test
    fun restartRecoversValidMetadataEvictsOverflowAndCleansOrphans() = runTest {
        val f = Fixture(maxCacheBytes = 20)
        val bytesA = "0123456789".toByteArray()
        val bytesB = "abcdefghij".toByteArray()
        val recordA = f.seedRemote("restart-a.jpg", bytesA)
        val recordB = f.seedRemote("restart-b.jpg", bytesB)
        f.clock.now = 1_000
        f.cache.fetch(recordA)
        f.clock.now = 2_000
        f.cache.fetch(recordB)

        val orphanBin = File(f.directory, "fcg-cache-orphan.bin").apply { writeText("orphan") }
        val orphanMeta = File(f.directory, "fcg-cache-orphan.meta").apply { writeText("not valid") }
        val partial = File(f.directory, "fcg-cache-tmp-partial.part").apply { writeText("partial") }
        val temp = File(f.directory, "fcg-cache-something.meta.tmp").apply { writeText("tmp") }

        // A new instance simulates process restart with a lower cap than previously used.
        val restarted = RemoteMediaCache(f.gateway, f.directory, f.clock, maxCacheBytes = 10)
        assertThat(restarted.usage().entryCount).isEqualTo(1)
        assertThat(restarted.usage().totalBytes).isEqualTo(10L)
        // B was most recently accessed, so A (older) is evicted to honor the cap after restart.
        assertThat(restarted.currentState(recordA.id)).isEqualTo(CacheEntryState.NotCached)
        assertThat(restarted.currentState(recordB.id)).isInstanceOf(CacheEntryState.Cached::class.java)
        assertThat(orphanBin.exists()).isFalse()
        assertThat(orphanMeta.exists()).isFalse()
        assertThat(partial.exists()).isFalse()
        assertThat(temp.exists()).isFalse()
        assertThat(f.gateway.downloadCallCount).isEqualTo(2)

        val cached = restarted.fetch(recordB) as CacheFetchResult.Ready
        assertThat(cached.fromCache).isTrue()
        assertThat(cached.file.readBytes()).isEqualTo(bytesB)
        assertThat(f.gateway.downloadCallCount).isEqualTo(2)
    }

    @Test
    fun boundedCacheEvictsLeastRecentlyAccessedEntry() = runTest {
        val f = Fixture(maxCacheBytes = 20)
        val bytesA = "0123456789".toByteArray()
        val bytesB = "abcdefghij".toByteArray()
        val bytesC = "klmnopqrst".toByteArray()
        val recordA = f.seedRemote("lru-a.jpg", bytesA)
        val recordB = f.seedRemote("lru-b.jpg", bytesB)
        val recordC = f.seedRemote("lru-c.jpg", bytesC)

        f.clock.now = 1_000
        assertThat(f.cache.fetch(recordA)).isInstanceOf(CacheFetchResult.Ready::class.java)
        f.clock.now = 2_000
        assertThat(f.cache.fetch(recordB)).isInstanceOf(CacheFetchResult.Ready::class.java)
        f.clock.now = 3_000
        assertThat((f.cache.fetch(recordA) as CacheFetchResult.Ready).fromCache).isTrue()
        f.clock.now = 4_000
        assertThat(f.cache.fetch(recordC).let { it is CacheFetchResult.Ready && !it.fromCache }).isTrue()

        assertThat(f.cache.currentState(recordA.id)).isInstanceOf(CacheEntryState.Cached::class.java)
        assertThat(f.cache.currentState(recordB.id)).isEqualTo(CacheEntryState.NotCached)
        assertThat(f.cache.currentState(recordC.id)).isInstanceOf(CacheEntryState.Cached::class.java)
        assertThat(f.cache.usage().totalBytes).isEqualTo(20L)
        assertThat(f.cache.usage().entryCount).isEqualTo(2)
        val cachedNames = f.cacheEntryFiles().map { it.name }
        assertThat(cachedNames.count { it.endsWith(".bin") }).isEqualTo(2)
        assertThat(cachedNames.count { it.endsWith(".meta") }).isEqualTo(2)
    }

    @Test
    fun duplicateFetchWhileActiveIsRejectedWithoutSecondDownload() = runTest {
        val f = Fixture()
        val bytes = "concurrent bytes".toByteArray()
        val record = f.seedRemote("concurrent.jpg", bytes)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val blockingGateway = object : TelegramGateway by f.gateway {
            override suspend fun downloadOriginal(
                reference: RemoteReference,
                sink: OutputStream,
                onProgress: (bytesTransferred: Long) -> Unit,
            ): GatewayResult<DownloadReceipt> {
                started.complete(Unit)
                release.await()
                return f.gateway.downloadOriginal(reference, sink, onProgress)
            }
        }
        val cache = RemoteMediaCache(blockingGateway, f.directory, f.clock)
        val first = launch { cache.fetch(record) }
        started.await()
        val duplicate = cache.fetch(record)
        assertThat(duplicate).isInstanceOf(CacheFetchResult.Failed::class.java)
        assertThat((duplicate as CacheFetchResult.Failed).category).isEqualTo(ErrorCategory.TRANSIENT_SERVICE)
        release.complete(Unit)
        first.join()
        assertThat(cache.usage().entryCount).isEqualTo(1)
        assertThat(f.gateway.downloadCallCount).isEqualTo(1)
    }
}
