package com.fcg.core.data

import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

data class StreamHashResult(
    val sha256: String,
    val bytesRead: Long,
)

/** Streams content with a bounded buffer while computing SHA-256 and exact byte count. */
fun hashInputStream(input: InputStream, bufferSize: Int = 64 * 1024): StreamHashResult {
    require(bufferSize >= 1024) { "bufferSize must be at least 1024" }
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(bufferSize)
    var total = 0L
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        if (read == 0) continue
        digest.update(buffer, 0, read)
        total += read
    }
    val hex = digest.digest().joinToString(separator = "") { byte ->
        String.format(Locale.ROOT, "%02x", byte.toInt() and 0xff)
    }
    return StreamHashResult(hex, total)
}
