package com.fcg.core.media

import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.HashState
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalContentAccess
import com.fcg.core.model.LocalContentDescriptor
import com.fcg.core.model.LocalMediaItem
import com.fcg.core.model.LocalSourceKind
import com.fcg.core.model.MediaPermissionState
import com.fcg.core.model.RestoreFileNamePolicy
import com.fcg.core.model.RestoreWriteRequest
import com.fcg.core.model.RestoreWriteResult
import com.fcg.core.model.StableIds
import com.fcg.core.model.TransferStagingFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.Locale

/**
 * Android implementation of streaming local content access and restore publishing.
 *
 * Originals are read byte-for-byte from their content URI. Restore downloads are staged in the app
 * cache directory, verified by the orchestrator, and only then inserted into MediaStore as a
 * pending item that is published after a second size/hash check.
 */
class AndroidLocalContentAccess(
    private val context: Context,
    private val storageProbe: () -> Long? = {
        try {
            StatFs(context.filesDir.path).availableBytes
        } catch (_: Exception) {
            null
        }
    },
) : LocalContentAccess {
    private val resolver = context.contentResolver

    override suspend fun descriptor(item: LocalMediaItem): LocalContentDescriptor? = withContext(Dispatchers.IO) {
        val uri = item.contentUri?.takeIf { it.isNotBlank() }?.let(Uri::parse) ?: return@withContext null
        val size = resolveSize(uri) ?: return@withContext null
        LocalContentDescriptor(sizeBytes = size, dateModifiedMillis = item.dateModifiedMillis)
    }

    // Ownership of the returned stream transfers to the caller, which must close it.
    @SuppressLint("Recycle")
    override suspend fun openStream(item: LocalMediaItem): InputStream? = withContext(Dispatchers.IO) {
        val uri = item.contentUri?.takeIf { it.isNotBlank() }?.let(Uri::parse) ?: return@withContext null
        try {
            resolver.openInputStream(uri)
        } catch (_: SecurityException) {
            null
        } catch (_: IOException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun availableStorageBytes(): Long? = withContext(Dispatchers.IO) {
        storageProbe()
    }

    override suspend fun createTransferStagingFile(): TransferStagingFile = withContext(Dispatchers.IO) {
        val cacheDir = context.cacheDir
        val stagingDir = File(cacheDir, STAGING_DIR_NAME)
        synchronized(stagingLock) {
            if (!stagingDir.exists() && !stagingDir.mkdirs() && !stagingDir.isDirectory) {
                throw IOException("Staging directory is unavailable")
            }
            val file = File.createTempFile(STAGING_FILE_PREFIX, STAGING_FILE_SUFFIX, stagingDir)
            val output = FileOutputStream(file)
            activeStagingFiles.add(file.absolutePath)
            TransferStagingFile(
                outputStream = output,
                inputStreamFactory = { FileInputStream(file) },
                cleanup = {
                    try {
                        output.close()
                    } finally {
                        activeStagingFiles.remove(file.absolutePath)
                        if (file.exists()) file.delete()
                    }
                },
            )
        }
    }

    /**
     * Best-effort startup cleanup for restore staging files left behind by process death.
     * Only direct regular files with the FCG staging prefix/suffix inside the app cache staging
     * directory are deleted; active staging files in this process and unrelated cache entries are
     * left untouched. Never touches user media.
     */
    fun cleanupOrphanedStagingFiles(): Int = synchronized(stagingLock) {
        val stagingDir = File(context.cacheDir, STAGING_DIR_NAME)
        if (!stagingDir.isDirectory || Files.isSymbolicLink(stagingDir.toPath())) return@synchronized 0
        val canonicalStagingDir = try {
            stagingDir.canonicalFile
        } catch (_: IOException) {
            return@synchronized 0
        }
        val candidates = stagingDir.listFiles() ?: return@synchronized 0
        var deleted = 0
        for (file in candidates) {
            val name = file.name
            if (!name.startsWith(STAGING_FILE_PREFIX) || !name.endsWith(STAGING_FILE_SUFFIX)) continue
            if (Files.isSymbolicLink(file.toPath())) continue
            if (!file.isFile) continue
            if (activeStagingFiles.contains(file.absolutePath)) continue
            val canonicalFile = try {
                file.canonicalFile
            } catch (_: IOException) {
                continue
            }
            if (canonicalFile.parentFile != canonicalStagingDir) continue
            if (canonicalFile.delete()) deleted++
        }
        deleted
    }

    override suspend fun writeRestoredFile(request: RestoreWriteRequest): RestoreWriteResult =
        withContext(Dispatchers.IO) {
            val target = parseTarget(request.targetLocationRef)
                ?: return@withContext RestoreWriteResult.Failed(
                    ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                    "Unsupported restore target",
                )
            val safeName = RestoreFileNamePolicy.sanitize(request.originalDisplayName)
            val mimeType = request.mimeType?.takeIf { it.isNotBlank() } ?: guessMimeType(safeName)
            val existingRows = try {
                queryPublishedRestoreRows(target)
            } catch (_: SecurityException) {
                return@withContext RestoreWriteResult.Failed(
                    ErrorCategory.PERMISSION_REVOKED,
                    "Media library permission is required to restore files",
                )
            } catch (_: Exception) {
                return@withContext RestoreWriteResult.Failed(
                    ErrorCategory.UNKNOWN_REDACTED,
                    "Restore destination could not be inspected",
                )
            }
            val existingNames = existingRows.mapTo(LinkedHashSet()) { it.displayName }
            val existingMatches = existingRows.filter { it.displayName.equals(safeName, ignoreCase = true) }
            val displayName = if (request.explicitDuplicateRequested) {
                RestoreFileNamePolicy.uniqueName(safeName, existingNames)
            } else {
                if (existingMatches.isNotEmpty()) {
                    if (request.reuseVerifiedExistingFile) {
                        var permissionFailure: RestoreWriteResult.Failed? = null
                        for (candidate in existingMatches) {
                            val candidateUri = ContentUris.withAppendedId(target.collectionUri, candidate.id)
                            val adopted = try {
                                verifyPublishedRestoreCandidate(candidate, target, candidateUri, request)
                            } catch (_: SecurityException) {
                                permissionFailure = RestoreWriteResult.Failed(
                                    ErrorCategory.PERMISSION_REVOKED,
                                    "Media library permission is required to restore files",
                                )
                                null
                            } catch (_: Exception) {
                                null
                            }
                            if (adopted != null) {
                                return@withContext RestoreWriteResult.Written(
                                    localItem = adopted,
                                    targetIdentity = candidateUri.toString(),
                                )
                            }
                        }
                        permissionFailure?.let { return@withContext it }
                    }
                    return@withContext RestoreWriteResult.Conflict(
                        existingDisplayName = existingMatches.first().displayName,
                    )
                }
                safeName
            }
            val insertedUri: Uri = try {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, target.relativePath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                resolver.insert(target.collectionUri, values)
            } catch (_: SecurityException) {
                return@withContext RestoreWriteResult.Failed(
                    ErrorCategory.PERMISSION_REVOKED,
                    "Media library permission is required to restore files",
                )
            } catch (_: Exception) {
                return@withContext RestoreWriteResult.Failed(
                    ErrorCategory.UNKNOWN_REDACTED,
                    "Restore destination rejected the file",
                )
            } ?: return@withContext RestoreWriteResult.Failed(
                ErrorCategory.STORAGE_LOW,
                "Restore destination did not create a file",
            )
            val rowId = try {
                ContentUris.parseId(insertedUri)
            } catch (_: Exception) {
                deletePending(insertedUri)
                return@withContext RestoreWriteResult.Failed(
                    ErrorCategory.STORAGE_LOW,
                    "Restore destination returned an unusable identifier",
                )
            }
            var published = false
            try {
                val output = try {
                    resolver.openOutputStream(insertedUri, "w")
                } catch (_: Exception) {
                    null
                }
                if (output == null) {
                    deletePending(insertedUri)
                    return@withContext RestoreWriteResult.Failed(
                        ErrorCategory.STORAGE_LOW,
                        "Restore file could not be opened for writing",
                    )
                }
                val digest = MessageDigest.getInstance("SHA-256")
                var total = 0L
                var overflow = false
                output.use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = request.content.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        total += read
                        if (total > request.expectedSizeBytes) {
                            overflow = true
                            break
                        }
                        out.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                    }
                    out.flush()
                }
                val sha256 = toHex(digest.digest())
                val expectedSha = request.expectedSha256
                val hashMatches = expectedSha == null || expectedSha.equals(sha256, ignoreCase = true)
                if (overflow || total != request.expectedSizeBytes || !hashMatches) {
                    deletePending(insertedUri)
                    return@withContext RestoreWriteResult.Failed(
                        ErrorCategory.INTEGRITY_MISMATCH,
                        "Restored content did not match the verified staged file",
                    )
                }
                val publish = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                val publishRows = resolver.update(insertedUri, publish, null, null)
                if (publishRows <= 0) {
                    deletePending(insertedUri)
                    return@withContext RestoreWriteResult.Failed(
                        ErrorCategory.UNKNOWN_REDACTED,
                        "Restored file could not be published",
                    )
                }
                published = true
                val localItem = restoredLocalItem(
                    target = target,
                    rowId = rowId,
                    uri = insertedUri,
                    displayName = displayName,
                    mimeType = mimeType,
                    sizeBytes = total,
                    sha256 = sha256,
                    nowMillis = request.nowMillis,
                )
                RestoreWriteResult.Written(localItem = localItem, targetIdentity = insertedUri.toString())
            } catch (_: SecurityException) {
                if (!published) deletePending(insertedUri)
                RestoreWriteResult.Failed(
                    ErrorCategory.PERMISSION_REVOKED,
                    "Media library permission is required to restore files",
                )
            } catch (e: IOException) {
                if (!published) deletePending(insertedUri)
                val message = e.message?.lowercase(Locale.ROOT).orEmpty()
                val category = if ("enospc" in message || "no space" in message) {
                    ErrorCategory.STORAGE_LOW
                } else {
                    ErrorCategory.UNKNOWN_REDACTED
                }
                RestoreWriteResult.Failed(category, "Restored file could not be written")
            } catch (_: Exception) {
                if (!published) deletePending(insertedUri)
                RestoreWriteResult.Failed(ErrorCategory.UNKNOWN_REDACTED, "Restored file could not be written")
            }
        }

    private fun resolveSize(uri: Uri): Long? {
        try {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (index >= 0 && !cursor.isNull(index)) {
                        val size = cursor.getLong(index)
                        if (size >= 0) return size
                    }
                }
            }
        } catch (_: SecurityException) {
            return null
        } catch (_: Exception) {
            // Fall through to descriptor length.
        }
        return try {
            resolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
                descriptor.length.takeIf { it >= 0 }
            }
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private data class PublishedRestoreRow(
        val id: Long,
        val displayName: String,
        val mimeType: String?,
    )

    private fun queryPublishedRestoreRows(target: RestoreTarget): List<PublishedRestoreRow> {
        val rows = ArrayList<PublishedRestoreRow>()
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.IS_PENDING,
        )
        resolver.query(
            target.collectionUri,
            projection,
            selection,
            arrayOf(target.relativePath),
            null,
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
            val nameIndex = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            val mimeIndex = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
            val pendingIndex = cursor.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
            if (idIndex < 0 || nameIndex < 0) return rows
            while (cursor.moveToNext()) {
                if (cursor.isNull(idIndex) || cursor.isNull(nameIndex)) continue
                val pending = if (pendingIndex >= 0 && !cursor.isNull(pendingIndex)) {
                    cursor.getInt(pendingIndex)
                } else {
                    0
                }
                if (pending != 0) continue
                val name = cursor.getString(nameIndex)?.takeIf { it.isNotBlank() } ?: continue
                val mime = if (mimeIndex >= 0 && !cursor.isNull(mimeIndex)) {
                    cursor.getString(mimeIndex)
                } else {
                    null
                }
                rows += PublishedRestoreRow(cursor.getLong(idIndex), name, mime)
            }
        }
        return rows
    }

    private fun verifyPublishedRestoreCandidate(
        row: PublishedRestoreRow,
        target: RestoreTarget,
        uri: Uri,
        request: RestoreWriteRequest,
    ): LocalMediaItem? {
        val expectedSha = request.expectedSha256?.takeIf { it.length == 64 } ?: return null
        val expectedSize = request.expectedSizeBytes
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        val input = resolver.openInputStream(uri) ?: return null
        input.use { stream ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                total += read
                if (total > expectedSize) return null
                digest.update(buffer, 0, read)
            }
        }
        if (total != expectedSize) return null
        val sha256 = toHex(digest.digest())
        if (!expectedSha.equals(sha256, ignoreCase = true)) return null
        val mimeType = row.mimeType?.takeIf { it.isNotBlank() }
            ?: request.mimeType?.takeIf { it.isNotBlank() }
            ?: guessMimeType(row.displayName)
        return restoredLocalItem(
            target = target,
            rowId = row.id,
            uri = uri,
            displayName = row.displayName,
            mimeType = mimeType,
            sizeBytes = total,
            sha256 = sha256,
            nowMillis = request.nowMillis,
        )
    }

    private fun restoredLocalItem(
        target: RestoreTarget,
        rowId: Long,
        uri: Uri,
        displayName: String,
        mimeType: String?,
        sizeBytes: Long,
        sha256: String,
        nowMillis: Long,
    ): LocalMediaItem {
        val sourceIdentity = MediaStoreIdentity.forRow(target.collectionKey, rowId)
        return LocalMediaItem(
            id = StableIds.localMediaId(LocalSourceKind.MEDIASTORE, sourceIdentity),
            sourceKind = LocalSourceKind.MEDIASTORE,
            sourceIdentity = sourceIdentity,
            contentUri = uri.toString(),
            accessState = LocalAccessState.ACCESSIBLE,
            permissionState = MediaPermissionState.FULL,
            displayName = displayName,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            captureDateMillis = null,
            dateModifiedMillis = nowMillis,
            width = null,
            height = null,
            durationMs = null,
            sha256 = sha256,
            hashState = HashState.COMPUTED,
            hidden = false,
            folderId = "mediastore:${target.collectionKey}:path:${target.relativePath}",
            folderName = target.relativePath.trimEnd('/').substringAfterLast('/').ifBlank { "FCG" },
            lastIndexedAtMillis = nowMillis,
        )
    }

    private fun deletePending(uri: Uri) {
        try {
            resolver.delete(uri, null, null)
        } catch (_: Exception) {
            // The pending row is hidden from other apps; deletion is best-effort cleanup.
        }
    }

    private data class RestoreTarget(
        val collectionKey: String,
        val collectionUri: Uri,
        val relativePath: String,
    )

    private fun parseTarget(ref: String): RestoreTarget? {
        val parts = ref.trim().split(':', limit = 3)
        if (parts.size < 2 || parts[0] != "mediastore") return null
        val rawCollection = parts[1].lowercase(Locale.ROOT)
        val collectionKey: String
        val collectionUri: Uri
        val defaultPath: String
        when (rawCollection) {
            "images" -> {
                collectionKey = MediaStoreIdentity.COLLECTION_IMAGES
                collectionUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                defaultPath = "Pictures/FCG"
            }
            "video" -> {
                collectionKey = MediaStoreIdentity.COLLECTION_VIDEO
                collectionUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                defaultPath = "Movies/FCG"
            }
            "downloads", "files" -> {
                collectionKey = MediaStoreIdentity.COLLECTION_DOWNLOADS
                collectionUri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                defaultPath = "Download/FCG"
            }
            else -> return null
        }
        val rawPath = parts.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() } ?: defaultPath
        val cleaned = rawPath.trim('/')
        if (cleaned.isEmpty()) return null
        if (cleaned.contains("..") || cleaned.any { it.code < 0x20 || it == '\\' || it == '\u0000' }) {
            return null
        }
        return RestoreTarget(
            collectionKey = collectionKey,
            collectionUri = collectionUri,
            relativePath = "$cleaned/",
        )
    }

    private fun guessMimeType(displayName: String): String? {
        val extension = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (extension.isEmpty()) return null
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
    }

    private fun toHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (byte in bytes) {
            append(String.format(Locale.ROOT, "%02x", byte.toInt() and 0xff))
        }
    }

    companion object {
        const val STAGING_DIR_NAME = "fcg_restore_staging"
        private const val STAGING_FILE_PREFIX = "fcg-restore-"
        private const val STAGING_FILE_SUFFIX = ".part"
        private val activeStagingFiles: MutableSet<String> = ConcurrentHashMap.newKeySet()
        private val stagingLock = Any()
    }
}
