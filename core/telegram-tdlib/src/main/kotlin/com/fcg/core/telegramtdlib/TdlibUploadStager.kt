package com.fcg.core.telegramtdlib

import com.fcg.core.model.ErrorCategory
import com.fcg.core.model.PreviewThumbnail
import com.fcg.core.model.RestoreFileNamePolicy
import com.fcg.core.telegramapi.ContentStreamProvider
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

internal class TdlibStagingException(
    val category: ErrorCategory,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Copies an original stream to an app-private staging file before handing a local path to TDLib.
 * The staged bytes are verified against the declared size and SHA-256 and are never modified.
 */
internal class TdlibUploadStager(
    private val root: File,
    private val bufferSize: Int = 64 * 1024,
) {
    init {
        require(bufferSize >= 1024) { "bufferSize must be at least 1024" }
    }

    data class StagedFile(
        val file: File,
        val sizeBytes: Long,
        val sha256: String,
    )

    fun cleanupOrphanedUploads() {
        val children = root.listFiles() ?: return
        for (child in children) {
            if (child.isDirectory && child.name.startsWith(UPLOAD_DIR_PREFIX)) {
                child.deleteRecursively()
            }
        }
    }

    suspend fun stage(
        displayName: String,
        declaredSizeBytes: Long,
        declaredSha256: String,
        content: ContentStreamProvider,
        onProgress: (Long) -> Unit,
    ): StagedFile {
        if (!RestoreFileNamePolicy.isSafeFileName(displayName)) {
            throw TdlibStagingException(
                ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                "Original filename cannot be represented safely",
            )
        }
        if (declaredSizeBytes < 0) {
            throw TdlibStagingException(ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE, "Original size is invalid")
        }
        if (!root.exists() && !root.mkdirs() && !root.isDirectory) {
            throw TdlibStagingException(ErrorCategory.STORAGE_LOW, "Upload staging directory is unavailable")
        }
        val directory = File(root, UPLOAD_DIR_PREFIX + UUID.randomUUID())
        if (!directory.mkdirs() && !directory.isDirectory) {
            throw TdlibStagingException(ErrorCategory.STORAGE_LOW, "Upload staging directory is unavailable")
        }
        val target = File(directory, displayName)
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            content.openStream().use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(bufferSize)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        total += read
                        if (total > declaredSizeBytes) {
                            throw TdlibStagingException(
                                ErrorCategory.LOCAL_SOURCE_CHANGED,
                                "Original grew while it was being staged",
                            )
                        }
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        onProgress(total)
                    }
                    output.flush()
                }
            }
        } catch (e: TdlibStagingException) {
            directory.deleteRecursively()
            throw e
        } catch (e: CancellationException) {
            directory.deleteRecursively()
            throw e
        } catch (_: Exception) {
            directory.deleteRecursively()
            throw TdlibStagingException(
                ErrorCategory.LOCAL_SOURCE_MISSING,
                "Local original could not be read",
            )
        }
        if (total != declaredSizeBytes) {
            directory.deleteRecursively()
            throw TdlibStagingException(
                ErrorCategory.LOCAL_SOURCE_CHANGED,
                "Original size changed while it was being staged",
            )
        }
        val sha256 = digest.digest().joinToString(separator = "") { byte ->
            String.format(Locale.ROOT, "%02x", byte.toInt() and 0xff)
        }
        if (!sha256.equals(declaredSha256, ignoreCase = true)) {
            directory.deleteRecursively()
            throw TdlibStagingException(
                ErrorCategory.LOCAL_SOURCE_CHANGED,
                "Original content changed while it was being staged",
            )
        }
        return StagedFile(target, total, sha256)
    }

    /**
     * Writes the optional derived preview into the same unique upload directory so cleanup after
     * the send removes both files. The preview is never used as the original document.
     */
    fun stageThumbnail(staged: StagedFile, thumbnail: PreviewThumbnail): File? {
        val directory = staged.file.parentFile ?: return null
        val extension = when (thumbnail.mimeType) {
            PreviewThumbnail.MIME_JPEG -> ".jpg"
            PreviewThumbnail.MIME_WEBP -> ".webp"
            else -> return null
        }
        // Use a unique preview name so an original file named like the preview prefix can never
        // be overwritten or confused with the derived preview.
        var target: File
        do {
            target = File(directory, "fcg-preview-${UUID.randomUUID()}$extension")
        } while (target.exists())
        return try {
            FileOutputStream(target).use { output ->
                output.write(thumbnail.bytes)
                output.flush()
            }
            if (target.isFile && target.length() == thumbnail.bytes.size.toLong()) {
                target
            } else {
                target.delete()
                null
            }
        } catch (_: Exception) {
            target.delete()
            null
        }
    }

    fun cleanup(staged: StagedFile) {
        staged.file.parentFile?.deleteRecursively()
    }

    private companion object {
        const val UPLOAD_DIR_PREFIX = "upload-"
    }
}
