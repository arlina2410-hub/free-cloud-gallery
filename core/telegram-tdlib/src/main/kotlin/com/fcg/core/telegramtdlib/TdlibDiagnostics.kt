package com.fcg.core.telegramtdlib

import com.fcg.core.model.ErrorCategory
import com.fcg.core.security.SafeLogger

/**
 * Safe stage diagnostics for Telegram destination discovery.
 *
 * Only caller-controlled stage/outcome tokens and the redacted error category/TDLib numeric code
 * are emitted. Chat/user identifiers, titles, usernames, raw TDLib messages, credentials, phone
 * numbers and session material are never passed to the logger.
 */
internal object TdlibDiagnostics {
    fun stage(
        logger: SafeLogger?,
        stage: String,
        outcome: String,
        error: Throwable? = null,
    ) {
        if (logger == null) return
        val line = buildString {
            append("telegram_destinations stage=").append(stage.safeToken())
            append(" outcome=").append(outcome.safeToken())
            if (error != null) {
                append(" category=").append(TdlibErrors.toGatewayError(error).category.name)
                val code = when (error) {
                    is TdlibRequestException -> error.code
                    is TdlibSendException -> error.error.code
                    else -> null
                }
                if (code != null) append(" tdlib_code=").append(code)
            }
        }
        if (error == null) {
            logger.info(line)
        } else {
            logger.warn(line)
        }
    }

    fun category(error: Throwable): ErrorCategory = TdlibErrors.toGatewayError(error).category

    /**
     * Safe download-stage diagnostics. Only caller-controlled stage/outcome/reason tokens are
     * emitted; no file paths, filenames, chat/user identifiers, tokens or media bytes are logged.
     */
    fun download(
        logger: SafeLogger?,
        stage: String,
        outcome: String,
        reason: String? = null,
    ) {
        if (logger == null) return
        val line = buildString {
            append("telegram_download stage=").append(stage.safeToken())
            append(" outcome=").append(outcome.safeToken())
            if (reason != null) append(" reason=").append(reason.safeToken())
        }
        logger.warn(line)
    }

    private fun String.safeToken(): String =
        filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(48).ifBlank { "unknown" }
}
