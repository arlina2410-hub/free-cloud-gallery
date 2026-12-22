package com.fcg.core.telegramtdlib

import java.util.Locale

/**
 * Build-time Telegram application credentials. Values are injected by the private build environment
 * and are never written to source, reports, logs, databases or test fixtures.
 *
 * The API hash is embedded in a distributed APK and must therefore be treated as extractable. It is
 * not a user secret; the user's Telegram session and the TDLib database key are the secrets that FCG
 * protects with the Android Keystore.
 */
class TdlibCredentials private constructor(
    val apiId: Int,
    val apiHash: String,
) {
    init {
        require(apiId > 0) { "apiId must be positive" }
        require(API_HASH_PATTERN.matches(apiHash)) { "apiHash must be 32 hexadecimal characters" }
    }

    override fun toString(): String = "TdlibCredentials(apiId=$apiId, apiHash=[redacted])"

    override fun equals(other: Any?): Boolean =
        other is TdlibCredentials && other.apiId == apiId && other.apiHash.equals(apiHash, ignoreCase = true)

    override fun hashCode(): Int = 31 * apiId + apiHash.lowercase(Locale.ROOT).hashCode()

    companion object {
        private val API_HASH_PATTERN = Regex("^[0-9a-fA-F]{32}$")

        /**
         * Parses build-time values. Returns null when either value is absent or malformed so the
         * application can fail closed with [com.fcg.core.telegramapi.UnconfiguredTelegramGateway]
         * rather than starting a misconfigured TDLib session.
         */
        fun from(apiIdRaw: String?, apiHashRaw: String?): TdlibCredentials? {
            val apiIdText = apiIdRaw?.trim().orEmpty()
            val apiHash = apiHashRaw?.trim().orEmpty()
            if (apiIdText.isEmpty() || apiHash.isEmpty()) return null
            val apiId = apiIdText.toIntOrNull() ?: return null
            if (apiId <= 0) return null
            if (!API_HASH_PATTERN.matches(apiHash)) return null
            return try {
                TdlibCredentials(apiId, apiHash)
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}
