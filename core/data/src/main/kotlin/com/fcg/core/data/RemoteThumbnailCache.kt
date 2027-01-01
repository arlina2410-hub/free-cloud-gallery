package com.fcg.core.data

import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.RemoteBackupRecord
import com.fcg.core.model.RemoteReference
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
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import java.util.UUID

/** Transient cache state for one remote preview thumbnail. Never persisted backup truth. */
sealed interface ThumbnailEntryState {
    data object NotCached : ThumbnailEntryState
    data object Loading : ThumbnailEntryState

    data class Cached(
        val file: File,
        val mimeType: String,
        val width: Int?,
        val height: Int?,
        val sizeBytes: Long,
        val sha256: String?,
        val cachedAtMillis: Long,
        val lastAccessedAtMillis: Long,
    ) : ThumbnailEntryState

    data class Failed(
        val category: ErrorCategory,
        val detail: String?,
    ) : ThumbnailEntryState
}

sealed interface ThumbnailFetchResult {
    data class Ready(
        val reference: RemoteReference,
        val file: File,
        val mimeType: String,
        val width: Int?,
        val height: Int?,
        val sizeBytes: Long,
        val sha256: String?,
        val fromCache: Boolean,
    ) : ThumbnailFetchResult

    data class Failed(
        val category: ErrorCategory,
        val detail: String?,
    ) : ThumbnailFetchResult

    data object Cancelled : ThumbnailFetchResult
}

data class ThumbnailCacheUsage(
    val totalBytes: Long,
    val maxBytes: Long,
    val entryCount: Int,
)

data class ThumbnailCacheClearResult(
    val entriesRemoved: Int,
    val bytesFreed: Long,
)

/**
 * App-private, bounded, on-demand cache for small remote preview thumbnails.
 *
 * Previews are derived from Telegram thumbnails/minithumbnails, never from full originals. A
 * verified cached preview is served even when offline; clearing/evicting the cache never touches
 * remote backups, local media, restored originals or the original-media cache. Writes are atomic
 * and only committed after size/checksum verification.
 */
class RemoteThumbnailCache(
    private val gateway: TelegramGateway,
    private val directory: File,
    private val timeProvider: TimeProvider,
    val maxCacheBytes: Long = DEFAULT_MAX_CACHE_BYTES,
    val maxEntryBytes: Long = DEFAULT_MAX_ENTRY_BYTES,
) {
    init {
        require(maxCacheBytes > 0) { "maxCacheBytes must be positive" }
        require(maxEntryBytes > 0) { "maxEntryBytes must be positive" }
        require(maxEntryBytes <= maxCacheBytes) { "maxEntryBytes must not exceed maxCacheBytes" }
    }

    private val lock = Any()
    private val states = MutableStateFlow<Map<RemoteReference, ThumbnailEntryState>>(emptyMap())
    private val activeKeys = HashSet<RemoteReference>()
    private val entries = LinkedHashMap<RemoteReference, StoredEntry>()
    private var cacheEpoch: Long = 0L

    init {
        loadExistingEntries()
    }

    val state: StateFlow<Map<RemoteReference, ThumbnailEntryState>> = states.asStateFlow()

    fun observeState(reference: RemoteReference): Flow<ThumbnailEntryState> =
        states.map { it[reference] ?: ThumbnailEntryState.NotCached }

    fun currentState(reference: RemoteReference): ThumbnailEntryState =
        states.value[reference] ?: ThumbnailEntryState.NotCached

    fun usage(): ThumbnailCacheUsage = synchronized(lock) {
        ThumbnailCacheUsage(
            totalBytes = entries.values.sumOf { it.sizeBytes },
            maxBytes = maxCacheBytes,
            entryCount = entries.size,
        )
    }

    suspend fun fetch(record: RemoteBackupRecord): ThumbnailFetchResult =
        fetch(record.remoteReference)

    /**
     * Returns a verified cached preview if present, otherwise downloads only the small provider
     * thumbnail through [TelegramGateway.downloadThumbnail]. Never requests the full original.
     */
    suspend fun fetch(reference: RemoteReference): ThumbnailFetchResult {
        val epoch = synchronized(lock) { cacheEpoch }
        serveVerifiedCacheHit(reference, epoch)?.let { return it }
        val registered = synchronized(lock) {
            when {
                epoch != cacheEpoch -> false
                !activeKeys.add(reference) -> null
                else -> {
                    states.value = states.value + (reference to ThumbnailEntryState.Loading)
                    true
                }
            }
        }
        when (registered) {
            null -> return ThumbnailFetchResult.Failed(
                ErrorCategory.TRANSIENT_SERVICE,
                "A thumbnail fetch for this item is already in progress",
            )
            false -> return ThumbnailFetchResult.Cancelled
            true -> Unit
        }
        val identity = cacheIdentity(reference)
        // A unique temporary name prevents an older fetch that was cancelled by clear() from
        // colliding with a new fetch for the same reference.
        val partFile = File(directory, "$TEMP_PREFIX$identity-${UUID.randomUUID()}.part")
        try {
            if (!ensureDirectory()) {
                return fail(reference, ErrorCategory.STORAGE_LOW, "App thumbnail cache directory is unavailable", epoch)
            }
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            var overflow = false
            val sink = object : OutputStream() {
                private val delegate = FileOutputStream(partFile)

                override fun write(b: Int) {
                    write(byteArrayOf(b.toByte()), 0, 1)
                }

                override fun write(b: ByteArray, off: Int, len: Int) {
                    if (len <= 0) return
                    written += len
                    if (written > maxEntryBytes) {
                        overflow = true
                        throw IOException("Preview exceeded the configured cache entry limit")
                    }
                    digest.update(b, off, len)
                    delegate.write(b, off, len)
                }

                override fun flush() = delegate.flush()
                override fun close() = delegate.close()
            }
            val downloadResult = try {
                sink.use { output ->
                    gateway.downloadThumbnail(reference, output)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (overflow) {
                    return fail(
                        reference,
                        ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                        "The remote preview exceeds FCG's preview size limit",
                        epoch,
                    )
                }
                return fail(
                    reference,
                    ErrorCategory.TRANSIENT_SERVICE,
                    "The remote preview could not be written",
                    epoch,
                )
            }
            currentCoroutineContext().ensureActive()
            if (downloadResult is GatewayResult.Failure) {
                val category = if (overflow) ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE else downloadResult.error.category
                val detail = if (overflow) {
                    "The remote preview exceeds FCG's preview size limit"
                } else {
                    Redactor.redact(downloadResult.error.safeDetail ?: downloadResult.error.category.userMessage)
                }
                return fail(reference, category, detail, epoch)
            }
            if (overflow) {
                return fail(
                    reference,
                    ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                    "The remote preview exceeds FCG's preview size limit",
                    epoch,
                )
            }
            val receipt = (downloadResult as GatewayResult.Success).value
            if (receipt.bytesWritten <= 0 ||
                receipt.bytesWritten > maxEntryBytes ||
                receipt.bytesWritten != partFile.length()
            ) {
                return fail(
                    reference,
                    ErrorCategory.INTEGRITY_MISMATCH,
                    "The downloaded preview size did not match the reported size",
                    epoch,
                )
            }
            val sha = digest.digest().joinToString(separator = "") { byte ->
                String.format(Locale.ROOT, "%02x", byte.toInt() and 0xff)
            }
            if (receipt.sha256 != null && !receipt.sha256.equals(sha, ignoreCase = true)) {
                return fail(
                    reference,
                    ErrorCategory.INTEGRITY_MISMATCH,
                    "The downloaded preview checksum did not match the gateway checksum",
                    epoch,
                )
            }
            if (receipt.mimeType.isBlank() || !receipt.mimeType.startsWith("image/", ignoreCase = true)) {
                return fail(
                    reference,
                    ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                    "The remote preview did not report an image type",
                    epoch,
                )
            }
            currentCoroutineContext().ensureActive()
            val committed = commitDownload(
                reference = reference,
                identity = identity,
                tempFile = partFile,
                mimeType = receipt.mimeType,
                width = receipt.width,
                height = receipt.height,
                sizeBytes = receipt.bytesWritten,
                sha256 = sha,
                expectedEpoch = epoch,
            )
            if (committed == null) {
                return fail(
                    reference,
                    ErrorCategory.STORAGE_LOW,
                    "The thumbnail cache could not make room for this preview",
                    epoch,
                )
            }
            return ThumbnailFetchResult.Ready(
                reference = reference,
                file = committed.cachedFile(directory),
                mimeType = committed.mimeType,
                width = committed.width,
                height = committed.height,
                sizeBytes = committed.sizeBytes,
                sha256 = committed.sha256,
                fromCache = false,
            )
        } catch (_: CacheClearedException) {
            return ThumbnailFetchResult.Cancelled
        } catch (cancelled: CancellationException) {
            publishState(reference, ThumbnailEntryState.NotCached, epoch)
            throw cancelled
        } catch (_: Exception) {
            return fail(
                reference,
                ErrorCategory.UNKNOWN_REDACTED,
                "The remote preview could not be cached",
                epoch,
            )
        } finally {
            synchronized(lock) { activeKeys.remove(reference) }
            bestEffort { partFile.delete() }
        }
    }

    /** Removes one cached preview. Never touches remote backups or original media. */
    fun evict(reference: RemoteReference) {
        synchronized(lock) {
            val existing = entries.remove(reference) ?: return
            deleteEntryFiles(existing)
            states.value = states.value + (reference to ThumbnailEntryState.NotCached)
        }
    }

    /** Removes every cached preview and temporary file owned by this cache. */
    fun clear(): ThumbnailCacheClearResult = synchronized(lock) {
        cacheEpoch++
        activeKeys.clear()
        var removed = 0
        var freed = 0L
        for (reference in entries.keys.toList()) {
            val entry = entries.remove(reference) ?: continue
            removed++
            freed += entry.sizeBytes
            deleteEntryFiles(entry)
        }
        if (directory.isDirectory && !Files.isSymbolicLink(directory.toPath())) {
            directory.listFiles()?.forEach { file ->
                if (!file.isFile || Files.isSymbolicLink(file.toPath())) return@forEach
                if (file.name.startsWith(FILE_PREFIX) || file.name.startsWith(TEMP_PREFIX)) {
                    val size = file.length()
                    if (file.delete()) freed += size
                }
            }
        }
        states.value = emptyMap()
        ThumbnailCacheClearResult(entriesRemoved = removed, bytesFreed = freed)
    }

    /**
     * Removes orphaned/temporary/corrupt cache files and enforces the configured size boundary.
     * Safe to call at startup or periodically; never touches unrelated files or remote data.
     */
    fun cleanup(): ThumbnailCacheClearResult = synchronized(lock) {
        if (!directory.isDirectory || Files.isSymbolicLink(directory.toPath())) {
            return@synchronized ThumbnailCacheClearResult(0, 0)
        }
        var removed = 0
        var freed = 0L
        for ((reference, entry) in entries.entries.toList()) {
            val cached = File(directory, entry.fileName)
            val meta = File(directory, entry.metaFileName)
            val computed = computeFileSha256(cached, entry.sizeBytes)
            val valid = isSafeRegularFile(cached) &&
                isSafeRegularFile(meta) &&
                cached.length() == entry.sizeBytes &&
                entry.sha256 != null &&
                entry.sha256.equals(computed, ignoreCase = true)
            if (!valid) {
                deleteEntryFiles(entry)
                entries.remove(reference)
                states.value = states.value + (reference to ThumbnailEntryState.NotCached)
                removed++
                freed += entry.sizeBytes
            }
        }
        val validNames = entries.values.flatMap { listOf(it.fileName, it.metaFileName) }.toHashSet()
        directory.listFiles()?.forEach { file ->
            if (Files.isSymbolicLink(file.toPath())) return@forEach
            if (!file.isFile) return@forEach
            val owned = file.name.startsWith(FILE_PREFIX) || file.name.startsWith(TEMP_PREFIX)
            if (owned && file.name !in validNames) {
                val size = file.length()
                if (file.delete()) {
                    freed += size
                }
            }
        }
        var total = entries.values.sumOf { it.sizeBytes }
        if (total > maxCacheBytes) {
            for ((reference, entry) in entries.entries.sortedBy { it.value.lastAccessedAtMillis }) {
                if (total <= maxCacheBytes) break
                deleteEntryFiles(entry)
                entries.remove(reference)
                states.value = states.value + (reference to ThumbnailEntryState.NotCached)
                removed++
                freed += entry.sizeBytes
                total -= entry.sizeBytes
            }
        }
        ThumbnailCacheClearResult(entriesRemoved = removed, bytesFreed = freed)
    }

    private suspend fun serveVerifiedCacheHit(
        reference: RemoteReference,
        epoch: Long,
    ): ThumbnailFetchResult.Ready? = withContext(Dispatchers.IO) {
        val identity = cacheIdentity(reference)
        while (true) {
            val snapshot = synchronized(lock) {
                if (epoch != cacheEpoch) return@withContext null
                entries[reference]
            } ?: return@withContext null
            val file = File(directory, snapshot.fileName)
            val computed = computeFileSha256(file, snapshot.sizeBytes)
            val valid = computed != null &&
                snapshot.identity == identity &&
                snapshot.sizeBytes <= maxEntryBytes &&
                snapshot.sha256 != null &&
                snapshot.sha256.equals(computed, ignoreCase = true)
            var retry = false
            var result: ThumbnailFetchResult.Ready? = null
            var proceedToDownload = false
            synchronized(lock) {
                if (epoch != cacheEpoch) return@withContext null
                val current = entries[reference]
                when {
                    current != snapshot -> retry = true
                    !valid -> {
                        entries.remove(reference)
                        deleteEntryFiles(snapshot)
                        states.value = states.value + (reference to ThumbnailEntryState.NotCached)
                        proceedToDownload = true
                    }
                    else -> {
                        val now = timeProvider.nowMillis()
                        val refreshed = snapshot.copy(
                            lastAccessedAtMillis = now,
                            sha256 = computed,
                        )
                        entries[reference] = refreshed
                        writeMeta(refreshed)
                        states.value = states.value + (reference to refreshed.toState(directory))
                        result = ThumbnailFetchResult.Ready(
                            reference = reference,
                            file = file,
                            mimeType = refreshed.mimeType,
                            width = refreshed.width,
                            height = refreshed.height,
                            sizeBytes = refreshed.sizeBytes,
                            sha256 = computed,
                            fromCache = true,
                        )
                    }
                }
            }
            when {
                retry -> continue
                proceedToDownload -> return@withContext null
                else -> return@withContext result
            }
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    private fun computeFileSha256(file: File, expectedSize: Long): String? {
        if (!isSafeRegularFile(file) || file.length() != expectedSize) return null
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            file.inputStream().use { input ->
                val buffer = ByteArray(Sha256.DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    total += read
                    if (total > expectedSize) return null
                    digest.update(buffer, 0, read)
                }
            }
            if (total != expectedSize) {
                null
            } else {
                digest.digest().joinToString(separator = "") { byte ->
                    String.format(Locale.ROOT, "%02x", byte.toInt() and 0xff)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private fun commitDownload(
        reference: RemoteReference,
        identity: String,
        tempFile: File,
        mimeType: String,
        width: Int?,
        height: Int?,
        sizeBytes: Long,
        sha256: String,
        expectedEpoch: Long,
    ): StoredEntry? = synchronized(lock) {
        if (expectedEpoch != cacheEpoch) throw CacheClearedException()
        if (!isSafeRegularFile(tempFile) || tempFile.length() != sizeBytes || sizeBytes > maxEntryBytes) {
            tempFile.delete()
            return null
        }
        if (sizeBytes > maxCacheBytes) {
            tempFile.delete()
            return null
        }
        val previous = entries.remove(reference)
        if (previous != null) deleteEntryFiles(previous)
        var total = entries.values.sumOf { it.sizeBytes }
        if (total + sizeBytes > maxCacheBytes) {
            for ((key, entry) in entries.entries.sortedBy { it.value.lastAccessedAtMillis }) {
                if (total + sizeBytes <= maxCacheBytes) break
                entries.remove(key)
                deleteEntryFiles(entry)
                states.value = states.value + (key to ThumbnailEntryState.NotCached)
                total -= entry.sizeBytes
            }
        }
        if (entries.values.sumOf { it.sizeBytes } + sizeBytes > maxCacheBytes) {
            tempFile.delete()
            return null
        }
        val fileName = "$FILE_PREFIX$identity.thumb"
        val metaName = "$FILE_PREFIX$identity.meta"
        val target = File(directory, fileName)
        val metaTarget = File(directory, metaName)
        val metaTemp = File(directory, "$metaName.tmp")
        val now = timeProvider.nowMillis()
        val entry = StoredEntry(
            reference = reference,
            identity = identity,
            fileName = fileName,
            metaFileName = metaName,
            mimeType = mimeType,
            width = width,
            height = height,
            sizeBytes = sizeBytes,
            sha256 = sha256,
            cachedAtMillis = now,
            lastAccessedAtMillis = now,
        )
        return try {
            Files.move(
                tempFile.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
            writeMetaFile(entry, metaTemp, metaTarget)
            entries[reference] = entry
            states.value = states.value + (reference to entry.toState(directory))
            entry
        } catch (_: Exception) {
            bestEffort { Files.move(tempFile.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING) }
            bestEffort { target.delete() }
            bestEffort { metaTarget.delete() }
            bestEffort { metaTemp.delete() }
            null
        }
    }

    private fun publishState(reference: RemoteReference, state: ThumbnailEntryState, epoch: Long) {
        synchronized(lock) {
            if (epoch != cacheEpoch) return
            states.value = states.value + (reference to state)
        }
    }

    private fun fail(
        reference: RemoteReference,
        category: ErrorCategory,
        detail: String?,
        epoch: Long,
    ): ThumbnailFetchResult {
        val safe = detail?.let(Redactor::redact)
        val published = synchronized(lock) {
            if (epoch != cacheEpoch) {
                false
            } else {
                states.value = states.value + (reference to ThumbnailEntryState.Failed(category, safe))
                true
            }
        }
        return if (published) ThumbnailFetchResult.Failed(category, safe) else ThumbnailFetchResult.Cancelled
    }

    private fun ensureDirectory(): Boolean {
        if (directory.exists()) {
            return !Files.isSymbolicLink(directory.toPath()) && directory.isDirectory
        }
        return (directory.mkdirs() || directory.exists()) &&
            !Files.isSymbolicLink(directory.toPath()) &&
            directory.isDirectory
    }

    private fun loadExistingEntries() = synchronized(lock) {
        if (!directory.isDirectory || Files.isSymbolicLink(directory.toPath())) return@synchronized
        val loaded = LinkedHashMap<RemoteReference, StoredEntry>()
        val metas = directory.listFiles { file ->
            file.isFile && file.name.startsWith(FILE_PREFIX) && file.name.endsWith(".meta")
        }.orEmpty()
        for (meta in metas) {
            if (Files.isSymbolicLink(meta.toPath())) continue
            val parsed = parseMeta(meta) ?: continue
            val cached = File(directory, parsed.fileName)
            if (!isSafeRegularFile(cached) || cached.length() != parsed.sizeBytes ||
                parsed.sizeBytes <= 0 || parsed.sizeBytes > maxEntryBytes ||
                parsed.sha256 == null ||
                !parsed.sha256.equals(computeFileSha256(cached, parsed.sizeBytes), ignoreCase = true)
            ) {
                bestEffort { cached.delete() }
                bestEffort { meta.delete() }
                continue
            }
            if (parsed.identity != cacheIdentity(parsed.reference)) {
                bestEffort { cached.delete() }
                bestEffort { meta.delete() }
                continue
            }
            loaded[parsed.reference] = parsed
        }
        val validNames = loaded.values.flatMap { listOf(it.fileName, it.metaFileName) }.toHashSet()
        directory.listFiles()?.forEach { file ->
            if (Files.isSymbolicLink(file.toPath())) return@forEach
            if (!file.isFile) return@forEach
            val owned = file.name.startsWith(FILE_PREFIX) || file.name.startsWith(TEMP_PREFIX)
            if (owned && file.name !in validNames) {
                try {
                    file.delete()
                } catch (_: Exception) {
                    // Best-effort removal of this cache-owned temp/orphan file.
                }
            }
        }
        entries.clear()
        entries.putAll(loaded)
        var total = entries.values.sumOf { it.sizeBytes }
        if (total > maxCacheBytes) {
            for ((reference, entry) in entries.entries.sortedBy { it.value.lastAccessedAtMillis }) {
                if (total <= maxCacheBytes) break
                entries.remove(reference)
                deleteEntryFiles(entry)
                total -= entry.sizeBytes
            }
        }
        states.value = entries.mapValues { (_, entry) -> entry.toState(directory) }
    }

    private fun writeMeta(entry: StoredEntry) {
        if (!ensureDirectory()) return
        try {
            val meta = File(directory, entry.metaFileName)
            val temp = File(directory, "${entry.metaFileName}.tmp")
            writeMetaFile(entry, temp, meta)
        } catch (_: Exception) {
            // Metadata refresh is best-effort; the already-verified preview remains usable.
        }
    }

    private fun writeMetaFile(entry: StoredEntry, temp: File, target: File) {
        val encoder = Base64.getEncoder()
        fun enc(value: String): String = encoder.encodeToString(value.toByteArray(StandardCharsets.UTF_8))
        val ref = entry.reference
        val content = buildString {
            appendLine("version=1")
            appendLine("destinationId=${enc(ref.destinationId.value)}")
            appendLine("peerId=${enc(ref.remotePeerId)}")
            appendLine("messageId=${enc(ref.remoteMessageId)}")
            appendLine("fileRef=${enc(ref.remoteFileReference.orEmpty())}")
            appendLine("fileSize=${ref.remoteFileSizeBytes?.toString() ?: ""}")
            appendLine("identity=${enc(entry.identity)}")
            appendLine("fileName=${enc(entry.fileName)}")
            appendLine("metaFileName=${enc(entry.metaFileName)}")
            appendLine("mimeType=${enc(entry.mimeType)}")
            appendLine("width=${entry.width?.toString() ?: ""}")
            appendLine("height=${entry.height?.toString() ?: ""}")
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
        val destinationId = dec("destinationId")?.takeIf { it.isNotBlank() } ?: return null
        val peerId = dec("peerId")?.takeIf { it.isNotBlank() } ?: return null
        val messageId = dec("messageId")?.takeIf { it.isNotBlank() } ?: return null
        val fileRef = dec("fileRef")?.takeIf { it.isNotBlank() }
        val fileSize = map["fileSize"]?.takeIf { it.isNotBlank() }?.toLongOrNull()
            ?: if (map["fileSize"].isNullOrEmpty()) null else return null
        val reference = try {
            RemoteReference(
                destinationId = com.fcg.core.model.DestinationId(destinationId),
                remotePeerId = peerId,
                remoteMessageId = messageId,
                remoteFileReference = fileRef,
                remoteFileSizeBytes = fileSize,
            )
        } catch (_: IllegalArgumentException) {
            return null
        }
        val identity = dec("identity")?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
            ?: return null
        val fileName = dec("fileName")?.takeIf { it == "$FILE_PREFIX$identity.thumb" } ?: return null
        val metaFileName = dec("metaFileName")?.takeIf { it == "$FILE_PREFIX$identity.meta" }
            ?: return null
        val mimeType = dec("mimeType")
            ?.takeIf { it.startsWith("image/", ignoreCase = true) }
            ?: return null
        val width = map["width"]?.takeIf { it.isNotBlank() }?.toIntOrNull()?.takeIf { it > 0 }
        val height = map["height"]?.takeIf { it.isNotBlank() }?.toIntOrNull()?.takeIf { it > 0 }
        if (map["width"].isNullOrEmpty().not() && width == null) return null
        if (map["height"].isNullOrEmpty().not() && height == null) return null
        val size = map["size"]?.toLongOrNull()?.takeIf { it > 0 } ?: return null
        val cachedAt = map["cachedAt"]?.toLongOrNull() ?: return null
        val lastAccessed = map["lastAccessed"]?.toLongOrNull() ?: cachedAt
        val sha = map["sha256"]?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
        StoredEntry(
            reference = reference,
            identity = identity,
            fileName = fileName,
            metaFileName = metaFileName,
            mimeType = mimeType,
            width = width,
            height = height,
            sizeBytes = size,
            sha256 = sha,
            cachedAtMillis = cachedAt,
            lastAccessedAtMillis = lastAccessed,
        )
    } catch (_: Exception) {
        null
    }

    private fun deleteEntryFiles(entry: StoredEntry) {
        try {
            File(directory, entry.fileName).delete()
        } catch (_: Exception) {
            // Best-effort cache cleanup; callers remain safe if a file cannot be removed.
        }
        try {
            File(directory, entry.metaFileName).delete()
        } catch (_: Exception) {
            // Best-effort cache cleanup; callers remain safe if a file cannot be removed.
        }
    }

    private inline fun bestEffort(block: () -> Unit) {
        try {
            block()
        } catch (_: Exception) {
            // Cache cleanup is best-effort; callers remain safe if a file cannot be removed.
        }
    }

    private fun isSafeRegularFile(file: File): Boolean = try {
        Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) &&
            !Files.isSymbolicLink(file.toPath())
    } catch (_: Exception) {
        false
    }

    private fun cacheIdentity(reference: RemoteReference): String = StableIds.sha256Hex(
        listOf(
            reference.destinationId.value,
            reference.remotePeerId,
            reference.remoteMessageId,
            reference.remoteFileReference.orEmpty(),
        ).joinToString("\u0000"),
    )

    private class CacheClearedException : Exception()

    private data class StoredEntry(
        val reference: RemoteReference,
        val identity: String,
        val fileName: String,
        val metaFileName: String,
        val mimeType: String,
        val width: Int?,
        val height: Int?,
        val sizeBytes: Long,
        val sha256: String?,
        val cachedAtMillis: Long,
        val lastAccessedAtMillis: Long,
    ) {
        fun cachedFile(directory: File): File = File(directory, fileName)

        fun toState(directory: File): ThumbnailEntryState.Cached = ThumbnailEntryState.Cached(
            file = cachedFile(directory),
            mimeType = mimeType,
            width = width,
            height = height,
            sizeBytes = sizeBytes,
            sha256 = sha256,
            cachedAtMillis = cachedAtMillis,
            lastAccessedAtMillis = lastAccessedAtMillis,
        )
    }

    companion object {
        const val DEFAULT_MAX_CACHE_BYTES = 32L * 1024L * 1024L
        const val DEFAULT_MAX_ENTRY_BYTES = 512L * 1024L
        private const val FILE_PREFIX = "fcg-thumb-"
        private const val TEMP_PREFIX = "fcg-thumb-tmp-"
    }
}
