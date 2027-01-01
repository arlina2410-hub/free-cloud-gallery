package com.fcg.core.model

import java.io.InputStream

/**
 * Small derived preview image for a backed-up original (for example a JPEG thumbnail generated
 * locally before upload). It is always separate from the original bytes and is never persisted as
 * the original or used for restore/backup integrity verification.
 */
@Suppress("ArrayInDataClass")
data class PreviewThumbnail(
    val bytes: ByteArray,
    val mimeType: String,
    val width: Int,
    val height: Int,
) {
    init {
        require(mimeType == MIME_JPEG || mimeType == MIME_WEBP) {
            "Preview thumbnail must be JPEG or WEBP"
        }
        require(width in 1..MAX_DIMENSION && height in 1..MAX_DIMENSION) {
            "Preview thumbnail dimensions must be between 1 and $MAX_DIMENSION"
        }
        require(bytes.isNotEmpty() && bytes.size <= MAX_BYTES) {
            "Preview thumbnail must be between 1 and $MAX_BYTES bytes"
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PreviewThumbnail) return false
        return mimeType == other.mimeType &&
            width == other.width &&
            height == other.height &&
            bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + width
        result = 31 * result + height
        return result
    }

    companion object {
        // TDLib's thumbnail limit is 200 KiB - 1 byte (MAX_THUMBNAIL_SIZE in FileLoaderUtils).
        const val MAX_BYTES = 200 * 1024 - 1
        const val MAX_DIMENSION = 320
        const val MIME_JPEG = "image/jpeg"
        const val MIME_WEBP = "image/webp"
    }
}

/**
 * Provider-neutral media port that produces a bounded preview image from an original stream.
 * Implementations must never modify the original source and should return null when a preview
 * cannot be produced (for example for non-image or malformed content).
 */
fun interface PreviewThumbnailGenerator {
    suspend fun generate(
        mimeType: String?,
        openOriginalStream: suspend () -> InputStream?,
    ): PreviewThumbnail?
}

/** Default generator used when no platform image decoder is wired (for example in JVM tests). */
object NoPreviewThumbnailGenerator : PreviewThumbnailGenerator {
    override suspend fun generate(
        mimeType: String?,
        openOriginalStream: suspend () -> InputStream?,
    ): PreviewThumbnail? = null
}

/**
 * Metadata describing a remote preview thumbnail that is separate from the original file. It never
 * contains local paths, credentials or original bytes.
 */
data class RemoteThumbnailInfo(
    val width: Int? = null,
    val height: Int? = null,
    val mimeType: String? = null,
    val sizeBytes: Long? = null,
    val downloadable: Boolean = false,
    val hasInlinePreview: Boolean = false,
) {
    init {
        require(width == null || width > 0) { "width must be positive" }
        require(height == null || height > 0) { "height must be positive" }
        require(sizeBytes == null || sizeBytes >= 0) { "sizeBytes must not be negative" }
        require(downloadable || hasInlinePreview) {
            "Remote thumbnail metadata must describe a downloadable or inline preview"
        }
    }
}
