package com.fcg.core.data

import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.RemoteBackupId
import com.fcg.core.model.RemoteBackupRecord
import com.fcg.core.model.Sha256
import com.fcg.core.model.StableIds
import com.fcg.core.model.TimeProvider
import com.fcg.core.security.Redactor
import com.fcg.core.telegramapi.GatewayResult
import com.fcg.core.telegramapi.TelegramGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Transient cache state for one confirmed remote backup. Never persisted truth for the backup itself. */
sealed interface CacheEntryState {
    data object NotCached : CacheEntryState

    /** A fetch is running. Bytes are real bytes reported by the gateway; no percentage is invented. */
    data class Downloading(
        val bytesDownloaded: Long,
        val totalBytes: Long?,
    ) : CacheEntryState

    data class Cached(
        val file: File,
        val sizeBytes: Long,
        val cachedAtMillis: Long,
        val lastAccessedAtMillis: Long,
        val sha256: String?,
    ) : CacheEntryState

    data class Failed(
        val category: ErrorCategory,
        val detail: String?,
    ) : CacheEntryState

    /** The active fetch was cancelled by the user; nothing partial was kept. */
    data object Cancelled : CacheEntryState
}

data class CacheUsage(
    val totalBytes: Long,
    val maxBytes: Long,
    val entryCount: Int,
)

sealed interface CacheFetchResult {
    data class Ready(
        val backupId: RemoteBackupId,
        val file: File,
        val sizeBytes: Long,
        val sha256: String?,
        val fromCache: Boolean,
    ) : CacheFetchResult

    data class Failed(
        val category: ErrorCategory,
        val detail: String?,
    ) : CacheFetchResult

    data object Cancelled : CacheFetchResult
}

data class CacheClearResult(
    val entriesRemoved: Int,
    val bytesFreed: Long,
)

/**
 * App-private, bounded, on-demand cache for confirmed remote originals (A3 / OD-17 policy).
 *
 * The cache is deliberately separate from restored MediaStore files and from FCG's remote catalogue:
 * clearing or evicting cache entries never deletes remote backups or user-restored media. Downloads
 * preserve original bytes, verify size and SHA-256 against the confirmed record when available, and
 * write atomically only after verification succeeds.
 */
class RemoteMediaCache(
    private val gateway: TelegramGateway,
    private val directory: File,
    private val timeProvider: TimeProvider,
    val maxCacheBytes: Long = DEFAULT_MAX_CACHE_BYTES,
) {
    init {
        require(maxCacheBytes > 0) { "maxCacheBytes must be positive" }
    }

    private val lock = Any()
    private val states = MutableStateFlow<Map<RemoteBackupId, CacheEntryState>>(emptyMap())
    private val activeJobs = ConcurrentHashMap<RemoteBackupId, kotlinx.coroutines.Job>()
    private val activeIds = ConcurrentHashMap.newKeySet<RemoteBackupId>()
    private val entries = LinkedHashMap<RemoteBackupId, StoredEntry>()

    /**
     * Incremented by [clear] under [lock]. In-flight downloads capture the epoch they started in so
     * a cancelled or late result can never republish Cached/Failed/Cancelled/Downloading state or
     * commit files after a clear. Guarded by [lock].
     */
    private var cacheEpoch: Long = 0L

    init {
        loadExistingEntries()
    }

    val state: StateFlow<Map<RemoteBackupId, CacheEntryState>> = states.asStateFlow()

    fun observeState(backupId: RemoteBackupId): Flow<CacheEntryState> =
        states.map { it[backupId] ?: CacheEntryState.NotCached }

    fun currentState(backupId: RemoteBackupId): CacheEntryState =
        states.value[backupId] ?: CacheEntryState.NotCached

    fun usage(): CacheUsage = synchronized(lock) {
        val total = entries.values.sumOf { it.sizeBytes }
        CacheUsage(totalBytes = total, maxBytes = maxCacheBytes, entryCount = entries.size)
    }

    /**
     * Downloads exactly one original into the app cache. Safe to call only for confirmed remote
     * records; callers must enforce the Backup Gallery confirmed-only rule before invoking this.
     */
    suspend fun fetch(record: RemoteBackupRecord): CacheFetchResult {
        val backupId = record.id
        val identity = cacheIdentity(record)
        val fetchEpoch = synchronized(lock) { cacheEpoch }
        serveVerifiedCacheHit(record, identity, fetchEpoch)?.let { return it }
        val job = currentCoroutineContext()[kotlinx.coroutines.Job]
        val total = record.originalSizeBytes
        val registration: Boolean? = synchronized(lock) {
            when {
                fetchEpoch != cacheEpoch -> false
                !activeIds.add(backupId) -> null
                else -> {
                    if (job != null) activeJobs[backupId] = job
                    states.value = states.value + (backupId to CacheEntryState.Downloading(0L, total))
                    true
                }
            }
        }
        when (registration) {
            null -> return CacheFetchResult.Failed(
                ErrorCategory.TRANSIENT_SERVICE,
                "A cache download for this item is already in progress",
            )
            false -> return CacheFetchResult.Cancelled
            true -> Unit
        }
        var tempFile: File? = null
        try {
            if (!ensureDirectory()) {
                return fail(
                    backupId,
                    ErrorCategory.STORAGE_LOW,
                    "App cache directory is unavailable",
                    fetchEpoch,
                )
            }
            if (record.originalSizeBytes > maxCacheBytes) {
                return fail(
                    backupId,
                    ErrorCategory.STORAGE_LOW,
                    "This file is larger than the configured remote cache limit",
                    fetchEpoch,
                )
            }
            val partFile = File(directory, "$TEMP_PREFIX$identity.part")
            tempFile = partFile
            if (partFile.exists()) partFile.delete()
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            val targetTemp = partFile
            val sink = object : OutputStream() {
                private val delegate = FileOutputStream(targetTemp)

                override fun write(b: Int) {
                    write(byteArrayOf(b.toByte()), 0, 1)
                }

                override fun write(b: ByteArray, off: Int, len: Int) {
                    if (len <= 0) return
                    written += len
                    if (written > record.originalSizeBytes) {
                        throw IOException("Download exceeded the confirmed original size")
                    }
                    digest.update(b, off, len)
                    delegate.write(b, off, len)
                }

                override fun flush() = delegate.flush()
                override fun close() = delegate.close()
            }
            val downloadResult = try {
                sink.use { out ->
                    gateway.downloadOriginal(
                        reference = record.remoteReference,
                        sink = out,
                        onProgress = { bytes ->
                            val clamped = bytes.coerceAtLeast(0L).coerceAtMost(record.originalSizeBytes)
                            publishState(
                                backupId,
                                CacheEntryState.Downloading(clamped.coerceAtMost(written), total),
                                expectedEpoch = fetchEpoch,
                            )
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return fail(
                    backupId,
                    ErrorCategory.TRANSIENT_SERVICE,
                    "Remote download could not be written",
                    fetchEpoch,
                )
            }
            currentCoroutineContext().ensureActive()
            if (downloadResult is GatewayResult.Failure) {
                return fail(
                    backupId,
                    downloadResult.error.category,
                    Redactor.redact(downloadResult.error.safeDetail ?: downloadResult.error.category.userMessage),
                    fetchEpoch,
                )
            }
            val receipt = (downloadResult as GatewayResult.Success).value
            val sha = digest.digest().joinToString(separator = "") { byte ->
                String.format(Locale.ROOT, "%02x", byte.toInt() and 0xff)
            }
            if (receipt.bytesWritten != record.originalSizeBytes || targetTemp.length() != record.originalSizeBytes) {
                return fail(
                    backupId,
                    ErrorCategory.INTEGRITY_MISMATCH,
                    "Downloaded size did not match the confirmed original size",
                    fetchEpoch,
                )
            }
            if (receipt.sha256 != null && !receipt.sha256.equals(sha, ignoreCase = true)) {
                return fail(
                    backupId,
                    ErrorCategory.INTEGRITY_MISMATCH,
                    "Downloaded checksum did not match the gateway checksum",
                    fetchEpoch,
                )
            }
            if (record.originalSha256 != null && !record.originalSha256.equals(sha, ignoreCase = true)) {
                return fail(
                    backupId,
                    ErrorCategory.INTEGRITY_MISMATCH,
                    "Downloaded checksum did not match the confirmed original checksum",
                    fetchEpoch,
                )
            }
            currentCoroutineContext().ensureActive()
            val committed = commitDownload(
                backupId = backupId,
                identity = identity,
                tempFile = partFile,
                sha256 = sha,
                sizeBytes = record.originalSizeBytes,
                expectedEpoch = fetchEpoch,
            )
            tempFile = null
            if (committed == null) {
                return fail(
                    backupId,
                    ErrorCategory.STORAGE_LOW,
                    "The remote cache could not make room for this file",
                    fetchEpoch,
                )
            }
            return CacheFetchResult.Ready(
                backupId = backupId,
                file = committed.cachedFile(directory),
                sizeBytes = committed.sizeBytes,
                sha256 = committed.sha256,
                fromCache = false,
            )
        } catch (cancelled: CancellationException) {
            publishState(backupId, CacheEntryState.Cancelled, expectedEpoch = fetchEpoch)
            throw cancelled
        } catch (_: Exception) {
            return fail(
                backupId,
                ErrorCategory.UNKNOWN_REDACTED,
                "The remote item could not be cached",
                fetchEpoch,
            )
        } finally {
            activeIds.remove(backupId)
            activeJobs.remove(backupId)
            tempFile?.let { runCatching { it.delete() } }
        }
    }

    /** Cancels an active cache fetch. Partial data is discarded; cached entries are unaffected. */
    fun cancel(backupId: RemoteBackupId) {
        activeJobs[backupId]?.cancel()
    }

    fun evict(backupId: RemoteBackupId) {
        cancel(backupId)
        synchronized(lock) {
            val existing = entries.remove(backupId) ?: return
            deleteEntryFiles(existing)
            states.value = states.value + (backupId to CacheEntryState.NotCached)
        }
    }

    /**
     * Removes every app-private cached original and any partial download. Never touches confirmed
     * remote records, MediaStore files, local gallery entries or restore staging files.
     */
    fun clear(): CacheClearResult {
        activeJobs.keys.toList().forEach { cancel(it) }
        return synchronized(lock) {
            cacheEpoch++
            val keys = entries.keys.toList()
            var freed = 0L
            var removed = 0
            for (key in keys) {
                val entry = entries.remove(key) ?: continue
                freed += entry.sizeBytes
                removed++
                deleteEntryFiles(entry)
            }
            if (directory.isDirectory) {
                directory.listFiles()?.forEach { file ->
                    if (file.isFile && file.name.startsWith(TEMP_PREFIX)) {
                        freed += file.length()
                        file.delete()
                    }
                }
            }
            // Scrub every transient per-item entry state (cached, downloading, failed, cancelled or
            // stale keys) back to NotCached. Only cache state is touched; remote catalogue records
            // and restored/local media are separate and never modified here.
            states.value = states.value.mapValues { CacheEntryState.NotCached } +
                keys.associateWith { CacheEntryState.NotCached }
            CacheClearResult(entriesRemoved = removed, bytesFreed = freed)
        }
    }

    private fun cacheIdentity(record: RemoteBackupRecord): String = StableIds.sha256Hex(
        listOf(
            record.destinationId.value,
            record.remoteReference.remotePeerId,
            record.remoteReference.remoteMessageId,
            record.remoteReference.remoteFileReference.orEmpty(),
        ).joinToString("\u0000"),
    )

    /**
     * A cache hit is served only after streaming the cached bytes through SHA-256 and matching
     * them against both the cache metadata and the confirmed record hash/size/identity. Missing,
     * truncated, tampered or unverifiable entries are evicted and return null so the caller performs
     * a clean verified download. Hashing runs on IO and never while holding [lock].
     */
    private suspend fun serveVerifiedCacheHit(
        record: RemoteBackupRecord,
        identity: String,
        fetchEpoch: Long,
    ): CacheFetchResult.Ready? = withContext(Dispatchers.IO) {
        val backupId = record.id
        while (true) {
            var existing: StoredEntry? = null
            var epochChanged = false
            synchronized(lock) {
                epochChanged = fetchEpoch != cacheEpoch
                existing = entries[backupId]
            }
            if (epochChanged) return@withContext null
            val snapshot = existing ?: return@withContext null
            val file = File(directory, snapshot.fileName)
            val computed = computeCachedFileSha256(file, snapshot.sizeBytes)
            val storedSha = snapshot.sha256
            val recordSha = record.originalSha256
            val matchesStored = storedSha != null &&
                computed != null &&
                storedSha.equals(computed, ignoreCase = true)
            val matchesRecord = recordSha != null &&
                computed != null &&
                recordSha.equals(computed, ignoreCase = true)
            val valid = computed != null &&
                snapshot.identity == identity &&
                snapshot.sizeBytes == record.originalSizeBytes &&
                (storedSha != null || recordSha != null) &&
                (storedSha == null || matchesStored) &&
                (recordSha == null || matchesRecord)
            var retry = false
            var proceedToDownload = false
            var aborted = false
            var ready: CacheFetchResult.Ready? = null
            synchronized(lock) {
                if (fetchEpoch != cacheEpoch) {
                    aborted = true
                } else {
                    val current = entries[backupId]
                    when {
                        current != snapshot -> retry = true
                        !valid -> {
                            entries.remove(backupId)
                            deleteEntryFiles(snapshot)
                            states.value = states.value + (backupId to CacheEntryState.NotCached)
                            proceedToDownload = true
                        }
                        else -> {
                            val now = timeProvider.nowMillis()
                            val refreshed = snapshot.copy(lastAccessedAtMillis = now, sha256 = computed)
                            entries[backupId] = refreshed
                            writeMeta(refreshed)
                            states.value = states.value + (backupId to refreshed.toCachedState(directory))
                            ready = CacheFetchResult.Ready(
                                backupId = backupId,
                                file = file,
                                sizeBytes = refreshed.sizeBytes,
                                sha256 = computed,
                                fromCache = true,
                            )
                        }
                    }
                }
            }
            when {
                aborted -> return@withContext null
                retry -> continue
                proceedToDownload -> return@withContext null
                else -> return@withContext ready
            }
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    private suspend fun computeCachedFileSha256(file: File, expectedSize: Long): String? = try {
        if (!file.isFile || file.length() != expectedSize) {
            null
        } else {
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            var tooLarge = false
            file.inputStream().use { input ->
                val buffer = ByteArray(Sha256.DEFAULT_BUFFER_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    total += read
                    if (total > expectedSize) {
                        tooLarge = true
                        break
                    }
                    digest.update(buffer, 0, read)
                }
            }
            if (tooLarge || total != expectedSize) {
                null
            } else {
                digest.digest().joinToString(separator = "") { byte ->
                    String.format(Locale.ROOT, "%02x", byte.toInt() and 0xff)
                }
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private fun publishState(
        backupId: RemoteBackupId,
        state: CacheEntryState,
        expectedEpoch: Long? = null,
    ) {
        synchronized(lock) {
            if (expectedEpoch != null && expectedEpoch != cacheEpoch) return
            states.value = states.value + (backupId to state)
        }
    }

    private fun fail(
        backupId: RemoteBackupId,
        category: ErrorCategory,
        detail: String?,
        expectedEpoch: Long,
    ): CacheFetchResult {
        val safe = detail?.let(Redactor::redact)
        val published = synchronized(lock) {
            if (expectedEpoch != cacheEpoch) {
                false
            } else {
                states.value = states.value + (backupId to CacheEntryState.Failed(category, safe))
                true
            }
        }
        return if (published) {
            CacheFetchResult.Failed(category, safe)
        } else {
            CacheFetchResult.Cancelled
        }
    }

    private fun commitDownload(
        backupId: RemoteBackupId,
        identity: String,
        tempFile: File,
        sha256: String,
        sizeBytes: Long,
        expectedEpoch: Long,
    ): StoredEntry? = synchronized(lock) {
        // A clear that happened while this download was in flight owns the cache now: never commit
        // bytes or publish state after the clear boundary.
        if (expectedEpoch != cacheEpoch) {
            throw CancellationException("The remote cache was cleared")
        }
        if (tempFile.length() != sizeBytes) {
            tempFile.delete()
            return null
        }
        // Make room using LRU order, never counting the entry being replaced.
        val previous = entries.remove(backupId)
        if (previous != null) deleteEntryFiles(previous)
        var total = entries.values.sumOf { it.sizeBytes }
        if (sizeBytes > maxCacheBytes) {
            tempFile.delete()
            return null
        }
        if (total + sizeBytes > maxCacheBytes) {
            val ordered = entries.entries.sortedBy { it.value.lastAccessedAtMillis }
            for ((key, entry) in ordered) {
                if (total + sizeBytes <= maxCacheBytes) break
                entries.remove(key)
                deleteEntryFiles(entry)
                states.value = states.value + (key to CacheEntryState.NotCached)
                total -= entry.sizeBytes
            }
        }
        if (entries.values.sumOf { it.sizeBytes } + sizeBytes > maxCacheBytes) {
            tempFile.delete()
            return null
        }
        val fileName = "$FILE_PREFIX$identity.bin"
        val metaName = "$FILE_PREFIX$identity.meta"
        val target = File(directory, fileName)
        val metaTemp = File(directory, "$metaName.tmp")
        val now = timeProvider.nowMillis()
        val entry = StoredEntry(
            backupId = backupId,
            identity = identity,
            fileName = fileName,
            metaFileName = metaName,
            sizeBytes = sizeBytes,
            sha256 = sha256,
            cachedAtMillis = now,
            lastAccessedAtMillis = now,
        )
        return try {
            Files.move(tempFile.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            writeMetaFile(entry, metaTemp, File(directory, metaName))
            entries[backupId] = entry
            states.value = states.value + (backupId to entry.toCachedState(directory))
            entry
        } catch (_: Exception) {
            runCatching { target.delete() }
            runCatching { File(directory, metaName).delete() }
            runCatching { metaTemp.delete() }
            null
        }
    }

    private fun ensureDirectory(): Boolean {
        if (directory.exists()) return directory.isDirectory
        return directory.mkdirs() || directory.isDirectory
    }

    private fun loadExistingEntries() = synchronized(lock) {
        if (!directory.isDirectory) return@synchronized
        val loaded = LinkedHashMap<RemoteBackupId, StoredEntry>()
        val metas = directory.listFiles { file -> file.isFile && file.name.startsWith(FILE_PREFIX) && file.name.endsWith(".meta") }
            .orEmpty()
        for (meta in metas) {
            if (Files.isSymbolicLink(meta.toPath())) continue
            val parsed = parseMeta(meta) ?: continue
            val cachedFile = File(directory, parsed.fileName)
            if (!cachedFile.isFile || cachedFile.length() != parsed.sizeBytes) {
                runCatching { cachedFile.delete() }
                runCatching { meta.delete() }
                continue
            }
            loaded[parsed.backupId] = parsed
        }
        // Remove orphaned cache binaries/partial files that have no valid metadata.
        val validNames = loaded.values.mapTo(HashSet()) { it.fileName }
        directory.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            if (file.name.startsWith(FILE_PREFIX) && file.name.endsWith(".bin") && file.name !in validNames) {
                runCatching { file.delete() }
            } else if (file.name.startsWith(FILE_PREFIX) && file.name.endsWith(".meta") &&
                loaded.values.none { it.metaFileName == file.name }
            ) {
                runCatching { file.delete() }
            } else if (file.name.startsWith(TEMP_PREFIX) || file.name.endsWith(".tmp")) {
                runCatching { file.delete() }
            }
        }
        entries.clear()
        entries.putAll(loaded)
        // Enforce the boundary after restart as well (e.g. if a lower limit is configured later).
        var total = entries.values.sumOf { it.sizeBytes }
        if (total > maxCacheBytes) {
            for ((key, entry) in entries.entries.sortedBy { it.value.lastAccessedAtMillis }) {
                if (total <= maxCacheBytes) break
                entries.remove(key)
                deleteEntryFiles(entry)
                total -= entry.sizeBytes
            }
        }
        states.value = entries.mapValues { (_, entry) -> entry.toCachedState(directory) }
    }

    private fun writeMeta(entry: StoredEntry) {
        if (!ensureDirectory()) return
        runCatching {
            val meta = File(directory, entry.metaFileName)
            val temp = File(directory, "${entry.metaFileName}.tmp")
            writeMetaFile(entry, temp, meta)
        }
    }

    private fun writeMetaFile(entry: StoredEntry, temp: File, target: File) {
        val encoder = Base64.getEncoder()
        fun enc(value: String): String = encoder.encodeToString(value.toByteArray(StandardCharsets.UTF_8))
        val content = buildString {
            appendLine("version=1")
            appendLine("backupId=${enc(entry.backupId.value)}")
            appendLine("identity=${enc(entry.identity)}")
            appendLine("fileName=${enc(entry.fileName)}")
            appendLine("metaFileName=${enc(entry.metaFileName)}")
            appendLine("size=${entry.sizeBytes}")
            appendLine("sha256=${entry.sha256.orEmpty()}")
            appendLine("cachedAt=${entry.cachedAtMillis}")
            appendLine("lastAccessed=${entry.lastAccessedAtMillis}")
        }
        FileOutputStream(temp).use { out ->
            out.write(content.toByteArray(StandardCharsets.UTF_8))
            out.fd.sync()
        }
        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private fun parseMeta(file: File): StoredEntry? = try {
        val map = file.readLines(StandardCharsets.UTF_8)
            .mapNotNull { line ->
                val index = line.indexOf('=')
                if (index <= 0) null else line.substring(0, index) to line.substring(index + 1)
            }
            .toMap()
        if (map["version"] != "1") return null
        val decoder = Base64.getDecoder()
        fun dec(key: String): String? = map[key]?.let { String(decoder.decode(it), StandardCharsets.UTF_8) }
        val backupId = dec("backupId")?.takeIf { it.isNotBlank() } ?: return null
        val identity = dec("identity")?.takeIf { it.isNotBlank() } ?: return null
        val fileName = dec("fileName")?.takeIf { it.isNotBlank() } ?: return null
        val metaFileName = dec("metaFileName")?.takeIf { it.isNotBlank() } ?: return null
        if (!fileName.startsWith(FILE_PREFIX) || !fileName.endsWith(".bin")) return null
        if (!metaFileName.startsWith(FILE_PREFIX) || !metaFileName.endsWith(".meta")) return null
        val size = map["size"]?.toLongOrNull()?.takeIf { it >= 0 } ?: return null
        val cachedAt = map["cachedAt"]?.toLongOrNull() ?: return null
        val lastAccessed = map["lastAccessed"]?.toLongOrNull() ?: cachedAt
        val sha = map["sha256"]?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
        StoredEntry(
            backupId = RemoteBackupId(backupId),
            identity = identity,
            fileName = fileName,
            metaFileName = metaFileName,
            sizeBytes = size,
            sha256 = sha,
            cachedAtMillis = cachedAt,
            lastAccessedAtMillis = lastAccessed,
        )
    } catch (_: Exception) {
        null
    }

    private fun deleteEntryFiles(entry: StoredEntry) {
        runCatching { File(directory, entry.fileName).delete() }
        runCatching { File(directory, entry.metaFileName).delete() }
    }

    private data class StoredEntry(
        val backupId: RemoteBackupId,
        val identity: String,
        val fileName: String,
        val metaFileName: String,
        val sizeBytes: Long,
        val sha256: String?,
        val cachedAtMillis: Long,
        val lastAccessedAtMillis: Long,
    ) {
        fun cachedFile(directory: File): File = File(directory, fileName)
        fun toCachedState(directory: File): CacheEntryState.Cached = CacheEntryState.Cached(
            file = cachedFile(directory),
            sizeBytes = sizeBytes,
            cachedAtMillis = cachedAtMillis,
            lastAccessedAtMillis = lastAccessedAtMillis,
            sha256 = sha256,
        )
    }

    companion object {
        const val DEFAULT_MAX_CACHE_BYTES = 512L * 1024L * 1024L
        private const val FILE_PREFIX = "fcg-cache-"
        private const val TEMP_PREFIX = "fcg-cache-tmp-"
    }
}
