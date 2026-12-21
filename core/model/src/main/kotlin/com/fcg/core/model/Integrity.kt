package com.fcg.core.model

import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

object Sha256 {
    const val DEFAULT_BUFFER_SIZE = 64 * 1024

    fun hex(bytes: ByteArray): String = toHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    /** Streams input using a bounded buffer; callers own and close the stream. */
    fun hex(input: InputStream, bufferSize: Int = DEFAULT_BUFFER_SIZE): String {
        require(bufferSize >= 1024) { "bufferSize must be at least 1024 bytes" }
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(bufferSize)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            digest.update(buffer, 0, read)
        }
        return toHex(digest.digest())
    }

    private fun toHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (byte in bytes) {
            append(String.format(Locale.ROOT, "%02x", byte.toInt() and 0xff))
        }
    }
}

/** Non-secret file metadata reported by a gateway after or during transfer. */
data class RemoteFileMetadata(
    val sizeBytes: Long? = null,
    val sha256: String? = null,
) {
    init {
        require(sizeBytes == null || sizeBytes >= 0) { "sizeBytes must not be negative" }
        require(sha256 == null || sha256.length == 64) { "sha256 must be 64 hex chars" }
    }
}

data class IntegrityEvaluation(
    val evidence: IntegrityEvidence?,
    val mismatch: Boolean,
    val detail: String? = null,
)

object IntegrityVerifier {
    /**
     * Evaluates the strongest honestly supported guarantee from available evidence:
     * - SHA-256 match -> SHA256_VERIFIED
     * - remote-reported size match -> SIZE_VERIFIED
     * - otherwise -> REMOTE_ACCEPTED (reference/acceptance only; no content verification claim)
     * Any observed size or hash disagreement is a mismatch and must prevent confirmation.
     */
    fun evaluateRemoteUpload(
        localSizeBytes: Long,
        localSha256: String,
        remote: RemoteFileMetadata,
        capabilities: DestinationCapabilities,
        nowMillis: Long,
    ): IntegrityEvaluation {
        require(localSizeBytes >= 0) { "localSizeBytes must not be negative" }
        require(localSha256.length == 64) { "localSha256 must be 64 hex chars" }
        if (remote.sizeBytes != null && remote.sizeBytes != localSizeBytes) {
            return IntegrityEvaluation(
                evidence = null,
                mismatch = true,
                detail = "Remote size ${remote.sizeBytes} differs from local original size $localSizeBytes",
            )
        }
        if (remote.sha256 != null) {
            if (!remote.sha256.equals(localSha256, ignoreCase = true)) {
                return IntegrityEvaluation(
                    evidence = null,
                    mismatch = true,
                    detail = "Remote content hash differs from the local original hash",
                )
            }
            return IntegrityEvaluation(
                evidence = IntegrityEvidence(
                    level = IntegrityLevel.SHA256_VERIFIED,
                    detail = "Remote-provided SHA-256 matches the local original",
                    verifiedAtMillis = nowMillis,
                ),
                mismatch = false,
            )
        }
        if (remote.sizeBytes != null && remote.sizeBytes == localSizeBytes) {
            return IntegrityEvaluation(
                evidence = IntegrityEvidence(
                    level = IntegrityLevel.SIZE_VERIFIED,
                    detail = "Remote-reported size matches the local original size",
                    verifiedAtMillis = nowMillis,
                ),
                mismatch = false,
            )
        }
        val capabilityNote = if (capabilities.canVerifyRemoteSha256 || capabilities.canVerifyRemoteSize) {
            "Adapter declared verification capability but returned no comparable metadata"
        } else {
            "Gateway does not support remote hash/size verification for this path"
        }
        return IntegrityEvaluation(
            evidence = IntegrityEvidence(
                level = IntegrityLevel.REMOTE_ACCEPTED,
                detail = "Remote acceptance and persisted reference only; $capabilityNote",
                verifiedAtMillis = nowMillis,
            ),
            mismatch = false,
        )
    }

    /** Verifies downloaded bytes against the confirmed original metadata before publishing a restore. */
    fun verifyRestoredContent(
        expectedSizeBytes: Long,
        expectedSha256: String?,
        actualSizeBytes: Long,
        actualSha256: String?,
    ): Boolean {
        if (expectedSizeBytes != actualSizeBytes) return false
        if (expectedSha256 == null) return true
        if (actualSha256 == null) return false
        return expectedSha256.equals(actualSha256, ignoreCase = true)
    }
}
