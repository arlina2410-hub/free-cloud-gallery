package com.fcg.core.telegramtdlib

import com.fcg.core.model.ErrorCategory
import com.fcg.core.security.Redactor
import com.fcg.core.security.SecretStoreException
import com.fcg.core.telegramapi.GatewayError
import org.drinkless.tdlib.TdApi

/** A TDLib request failed with a typed TDLib error. The message is never exposed to callers. */
internal class TdlibRequestException(
    val code: Int,
    val tdMessage: String,
) : Exception("TDLib request failed with code $code")

internal class TdlibSendException(
    val error: TdApi.Error,
    val retryAfterSeconds: Long? = null,
) : Exception("TDLib message send failed with code ${error.code}")

internal class TdlibTransportException(
    cause: Throwable? = null,
) : Exception("TDLib transport is unavailable", cause)

internal class TdlibTimeoutException(
    message: String,
) : Exception(message)

internal class TdlibUnavailableException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

internal class TdlibConfigurationException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

internal class TdlibCategoryException(
    val category: ErrorCategory,
    message: String,
) : Exception(message)

/**
 * Converts TDLib and transport failures into FCG's provider-neutral, redacted error taxonomy.
 * Raw TDLib messages are deliberately not copied into safe details.
 */
internal object TdlibErrors {
    private val floodWait = Regex("""FLOOD_WAIT_(\d+)""", RegexOption.IGNORE_CASE)

    fun toGatewayError(throwable: Throwable): GatewayError = when (throwable) {
        is TdlibSendException -> fromTdlib(throwable.error.code, throwable.error.message, throwable.retryAfterSeconds)
        is TdlibRequestException -> fromTdlib(throwable.code, throwable.tdMessage)
        is TdlibCategoryException -> GatewayError(
            category = throwable.category,
            safeDetail = throwable.message,
        )
        is TdlibTimeoutException -> GatewayError(
            category = ErrorCategory.TRANSIENT_SERVICE,
            safeDetail = "Telegram did not complete the request in time",
        )
        is TdlibConfigurationException -> GatewayError(
            category = ErrorCategory.AUTH_REQUIRED,
            safeDetail = storageFailureDetail(throwable),
        )
        is TdlibUnavailableException -> GatewayError(
            category = ErrorCategory.AUTH_REQUIRED,
            safeDetail = "The Telegram client is unavailable",
        )
        is TdlibTransportException -> GatewayError(
            category = ErrorCategory.TRANSIENT_SERVICE,
            safeDetail = "The Telegram client is temporarily unavailable",
        )
        else -> GatewayError(
            category = ErrorCategory.TRANSIENT_SERVICE,
            safeDetail = "A temporary Telegram integration problem occurred",
        )
    }

    fun fromTdlib(code: Int, message: String?, retryAfterSeconds: Long? = null): GatewayError {
        val upper = message.orEmpty().uppercase()
        if (code == 420 || code == 429 || upper.contains("FLOOD_WAIT")) {
            val parsed = retryAfterSeconds ?: floodWait.find(upper)?.groupValues?.getOrNull(1)?.toLongOrNull()
            return GatewayError(
                category = ErrorCategory.REMOTE_RATE_LIMIT,
                retryAfterSeconds = parsed,
                safeDetail = "Telegram rate limiting is active",
            )
        }
        if (code == 401 || upper.contains("AUTH_KEY_UNREGISTERED") || upper.contains("SESSION_REVOKED")) {
            val category = when {
                upper.contains("SESSION_REVOKED") -> ErrorCategory.SESSION_REVOKED
                upper.contains("SESSION_EXPIRED") || upper.contains("AUTH_KEY_UNREGISTERED") ->
                    ErrorCategory.SESSION_EXPIRED
                else -> ErrorCategory.AUTH_REQUIRED
            }
            return GatewayError(category = category, safeDetail = "Telegram authorization is required")
        }
        if (upper.contains("FILE_TOO_BIG") || upper.contains("FILE_PART_TOO_BIG") || upper.contains("TOO_LARGE")) {
            return GatewayError(
                category = ErrorCategory.FILE_TOO_LARGE,
                safeDetail = "The original exceeds Telegram's per-file limit; it was not modified",
            )
        }
        if (upper.contains("PHONE_CODE") || upper.contains("PASSWORD_HASH_INVALID") ||
            upper.contains("PASSWORD_MISSING") || upper.contains("PHONE_NUMBER") ||
            upper.contains("EMAIL_") || upper.contains("CODE_INVALID") || upper.contains("CODE_EXPIRED")
        ) {
            return GatewayError(
                category = ErrorCategory.AUTH_REQUIRED,
                safeDetail = "Telegram rejected the authorization input",
            )
        }
        if (code == 404 || upper.contains("MESSAGE_NOT_FOUND") || upper.contains("MESSAGE_ID_INVALID")) {
            return GatewayError(
                category = ErrorCategory.REMOTE_UNAVAILABLE,
                safeDetail = "The remote backup is no longer available",
            )
        }
        if (code == 403) {
            return GatewayError(
                category = ErrorCategory.DESTINATION_UNAVAILABLE,
                safeDetail = "Telegram denied access to the selected destination",
            )
        }
        if (code == 400) {
            if (upper.contains("CHAT_NOT_FOUND") || upper.contains("CHANNEL") || upper.contains("PEER_ID_INVALID")) {
                return GatewayError(
                    category = ErrorCategory.DESTINATION_UNAVAILABLE,
                    safeDetail = "The selected destination is not available",
                )
            }
            return GatewayError(
                category = ErrorCategory.UNSUPPORTED_OR_MISSING_TYPE,
                safeDetail = "Telegram rejected this original file or request",
            )
        }
        return GatewayError(
            category = ErrorCategory.TRANSIENT_SERVICE,
            safeDetail = "A temporary Telegram service problem occurred",
        )
    }

    fun isNotFound(throwable: Throwable): Boolean =
        throwable is TdlibRequestException && (throwable.code == 404 || throwable.tdMessage.contains("Not Found", true))

    fun isAuthFailure(throwable: Throwable): Boolean {
        val error = toGatewayError(throwable)
        return error.category == ErrorCategory.AUTH_REQUIRED ||
            error.category == ErrorCategory.SESSION_EXPIRED ||
            error.category == ErrorCategory.SESSION_REVOKED
    }

    /**
     * True only for an explicit Telegram/TDLib session authorization failure. Generic local
     * client/transport failures are excluded so one failed destination lookup cannot be mistaken
     * for a revoked session or hide Saved Messages.
     */
    fun isSessionAuthFailure(throwable: Throwable): Boolean = when (throwable) {
        is TdlibRequestException,
        is TdlibSendException,
        is TdlibCategoryException,
        -> isAuthFailure(throwable)
        else -> false
    }

    /**
     * Builds a safe storage diagnostic from FCG's controlled operation message plus the redacted
     * root exception class/message. TDLib raw messages and secret values are never included.
     */
    private fun storageFailureDetail(error: TdlibConfigurationException): String {
        val secretStoreError = generateSequence<Throwable>(error.cause) { it.cause }
            .filterIsInstance<SecretStoreException>()
            .firstOrNull()
        val underlying = secretStoreError?.safeDiagnostic()
            ?: error.cause?.let(::redactedCauseDetail)
        val parts = LinkedHashSet<String>()
        error.message?.trim()?.takeIf { it.isNotEmpty() }?.let(parts::add)
        underlying?.trim()?.takeIf { it.isNotEmpty() }?.let(parts::add)
        val base = "Secure Telegram session storage is unavailable"
        return if (parts.isEmpty()) base else "$base: ${parts.joinToString(" — ")}"
    }

    private fun redactedCauseDetail(throwable: Throwable): String {
        var current = throwable
        val seen = HashSet<Throwable>()
        while (seen.add(current)) {
            val next = current.cause ?: break
            if (next === current) break
            current = next
        }
        val className = current.javaClass.simpleName.ifBlank { current.javaClass.name }
        val message = current.message?.trim()?.takeIf { it.isNotEmpty() }?.let(Redactor::redact)
        return if (message != null) "$className: $message" else className
    }
}
