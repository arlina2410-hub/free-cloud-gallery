package com.fcg.core.model

import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Minimal non-sensitive marker embedded in FCG-managed remote items so a fresh installation can
 * reconstruct the backup catalogue from the destination without the old local database.
 *
 * The marker never contains credentials, file paths, device identifiers, GPS/EXIF metadata or media
 * content. Only protocol version, FCG backup id, original filename/type/size/hash and optional
 * capture timestamp are included.
 */
data class ArchiveMarker(
    val backupId: RemoteBackupId,
    val originalDisplayName: String,
    val originalSizeBytes: Long,
    val originalSha256: String,
    val originalMimeType: String? = null,
    val originalCaptureDateMillis: Long? = null,
    val version: Int = CURRENT_VERSION,
) {
    init {
        require(version == CURRENT_VERSION) { "Unsupported archive marker version $version" }
        require(originalDisplayName.isNotBlank()) { "originalDisplayName must not be blank" }
        require(originalSizeBytes >= 0) { "originalSizeBytes must not be negative" }
        require(originalSha256.length == 64) { "originalSha256 must be 64 hex chars" }
        require(originalMimeType == null || originalMimeType.length <= 255) { "mime type too long" }
    }

    companion object {
        const val CURRENT_VERSION = 1
    }
}

object ArchiveMarkerCodec {
    const val PREFIX = "FCG1"
    const val MAX_MARKER_LENGTH = 1024
    private const val MAX_NAME_BYTES = 300
    private const val MAX_MIME_BYTES = 120

    fun encode(marker: ArchiveMarker): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val nameBytes = marker.originalDisplayName.toByteArray(StandardCharsets.UTF_8)
        require(nameBytes.size <= MAX_NAME_BYTES) {
            "Display name is too long for a remote archive marker (${nameBytes.size} UTF-8 bytes)"
        }
        val fields = mutableListOf(
            "v=${marker.version}",
            "id=${marker.backupId.value}",
            "size=${marker.originalSizeBytes}",
            "sha=${marker.originalSha256.lowercase()}",
            "name=${encoder.encodeToString(nameBytes)}",
        )
        marker.originalMimeType?.takeIf { it.isNotBlank() }?.let { mime ->
            val mimeBytes = mime.toByteArray(StandardCharsets.UTF_8)
            require(mimeBytes.size <= MAX_MIME_BYTES) { "MIME type is too long for an archive marker" }
            fields += "mime=${encoder.encodeToString(mimeBytes)}"
        }
        marker.originalCaptureDateMillis?.let { fields += "cap=$it" }
        val encoded = PREFIX + "|" + fields.joinToString("|")
        require(encoded.length <= MAX_MARKER_LENGTH) {
            "Archive marker exceeds the maximum safe caption length"
        }
        return encoded
    }

    /** Returns null for any missing, malformed or unsupported marker instead of throwing. */
    fun decode(raw: String?): ArchiveMarker? {
        if (raw == null) return null
        val trimmed = raw.trim()
        if (trimmed.length > MAX_MARKER_LENGTH || !trimmed.startsWith("$PREFIX|")) return null
        return try {
            val parts = trimmed.split('|').drop(1)
            val values = mutableMapOf<String, String>()
            for (part in parts) {
                val separator = part.indexOf('=')
                if (separator <= 0) return null
                val key = part.substring(0, separator)
                val value = part.substring(separator + 1)
                if (key in values) return null
                values[key] = value
            }
            val version = values["v"]?.toIntOrNull() ?: return null
            if (version != ArchiveMarker.CURRENT_VERSION) return null
            val backupId = values["id"]?.takeIf { it.isNotBlank() } ?: return null
            val size = values["size"]?.toLongOrNull() ?: return null
            if (size < 0) return null
            val sha = values["sha"]?.lowercase() ?: return null
            if (sha.length != 64 || !sha.all { it in '0'..'9' || it in 'a'..'f' }) return null
            val nameRaw = values["name"] ?: return null
            val decoder = Base64.getUrlDecoder()
            val nameBytes = decoder.decode(nameRaw)
            if (nameBytes.isEmpty() || nameBytes.size > MAX_NAME_BYTES) return null
            val displayName = String(nameBytes, StandardCharsets.UTF_8)
            if (displayName.isBlank()) return null
            val mime = values["mime"]?.let { encoded ->
                val mimeBytes = decoder.decode(encoded)
                if (mimeBytes.isEmpty() || mimeBytes.size > MAX_MIME_BYTES) return null
                String(mimeBytes, StandardCharsets.UTF_8)
            }
            val capture = values["cap"]?.let { rawCapture ->
                val parsed = rawCapture.toLongOrNull() ?: return null
                if (parsed < 0) return null else parsed
            }
            ArchiveMarker(
                backupId = RemoteBackupId(backupId),
                originalDisplayName = displayName,
                originalSizeBytes = size,
                originalSha256 = sha,
                originalMimeType = mime,
                originalCaptureDateMillis = capture,
                version = version,
            )
        } catch (_: Exception) {
            null
        }
    }
}

object ArchiveReconstructionPolicy {
    /**
     * Builds a confirmed remote record from a remote marker after the caller has persisted the
     * retrievable reference. The integrity level is honestly limited to REMOTE_ACCEPTED unless
     * content verification is performed separately.
     */
    fun recordFromMarker(
        marker: ArchiveMarker,
        reference: RemoteReference,
        destinationId: DestinationId,
        uploadedAtMillis: Long,
        persistedAtMillis: Long,
    ): RemoteBackupRecord? {
        if (reference.destinationId != destinationId) return null
        if (reference.remoteFileReference.isNullOrBlank()) return null
        if (reference.remoteFileSizeBytes != null && reference.remoteFileSizeBytes != marker.originalSizeBytes) {
            return null
        }
        return RemoteBackupRecord(
            id = marker.backupId,
            localMediaId = null,
            destinationId = destinationId,
            remoteReference = reference,
            sourceIdentity = null,
            originalDisplayName = marker.originalDisplayName,
            originalMimeType = marker.originalMimeType,
            originalSizeBytes = marker.originalSizeBytes,
            originalCaptureDateMillis = marker.originalCaptureDateMillis,
            uploadedAtMillis = uploadedAtMillis,
            originalSha256 = marker.originalSha256,
            integrity = IntegrityEvidence(
                level = IntegrityLevel.REMOTE_ACCEPTED,
                detail = "Reconstructed from remote FCG marker; content not re-verified during discovery",
                verifiedAtMillis = persistedAtMillis,
            ),
            status = RemoteBackupStatus.CONFIRMED,
            confirmedAtMillis = persistedAtMillis,
            lastVerifiedAtMillis = persistedAtMillis,
            sourceSizeBytes = marker.originalSizeBytes,
        )
    }
}
