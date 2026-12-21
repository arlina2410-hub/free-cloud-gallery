package com.fcg.core.security

/**
 * Defensive redaction for diagnostics and logs. FCG must never write credentials, phone numbers,
 * verification codes, passwords, Telegram session material, local paths or media URIs to logs,
 * reports, issue text or crash messages.
 *
 * Redaction is intentionally conservative: unrecognised long opaque values are also replaced.
 */
object Redactor {
    private const val MAX_OUTPUT_LENGTH = 2_000
    private const val REPLACEMENT = "[redacted]"

    private val keyValuePattern = Regex(
        """(?i)\b(phone(?:Number)?|tel|password|passcode|verificationCode|code|api[_-]?hash|api[_-]?id|token|access[_-]?token|refresh[_-]?token|secret|session(?:Key|String)?|auth[_-]?key|otp)\b(\s*[:=]\s*)("[^"]*"|'[^']*'|[^\s,;}\]]+)""",
    )
    private val authorizationHeaderPattern = Regex(
        """(?i)\bauthorization\s*[:=]\s*(?:bearer|basic)?\s*[A-Za-z0-9._~+/=-]{6,}""",
    )
    private val authorizationSchemePattern = Regex(
        """(?i)\b(bearer|basic)\s+[A-Za-z0-9._~+/=-]{6,}""",
    )
    private val botTokenPattern = Regex("""\b\d{6,12}:[A-Za-z0-9_-]{20,}\b""")
    private val internationalPhonePattern = Regex("""(?<![\w])\+\d[\d\s().-]{6,}\d(?!\w)""")
    private val contentUriPattern = Regex("""\bcontent://[^\s"'<>]+""")
    private val localPathPattern = Regex(
        """(?<![\w:/])/(?:data|storage|sdcard|home|tmp|Users|private|var|mnt|root)/[^\s"'<>]+""",
    )
    private val windowsPathPattern = Regex("""\b[A-Za-z]:\\[^\s"'<>]+""")
    private val longOpaquePattern = Regex("""\b[A-Za-z0-9+/=_-]{40,}\b""")
    private val emailPattern = Regex("""\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b""")

    fun redact(input: String?): String {
        if (input == null) return ""
        var value = input
        value = authorizationHeaderPattern.replace(value, "Authorization: $REPLACEMENT")
        value = authorizationSchemePattern.replace(value) { match ->
            "${match.groupValues[1]} $REPLACEMENT"
        }
        value = keyValuePattern.replace(value) { match ->
            val key = match.groupValues[1]
            val separator = match.groupValues[2]
            "$key$separator$REPLACEMENT"
        }
        value = botTokenPattern.replace(value, REPLACEMENT)
        value = internationalPhonePattern.replace(value, REPLACEMENT)
        value = contentUriPattern.replace(value, "[redacted-uri]")
        value = localPathPattern.replace(value, "[redacted-path]")
        value = windowsPathPattern.replace(value, "[redacted-path]")
        value = emailPattern.replace(value, "[redacted-email]")
        value = longOpaquePattern.replace(value, REPLACEMENT)
        value = value.replace(Regex("""\s+"""), " ").trim()
        return if (value.length > MAX_OUTPUT_LENGTH) {
            value.take(MAX_OUTPUT_LENGTH - 14) + "…[truncated]"
        } else {
            value
        }
    }

    /** Redacts and also removes the exact provided sensitive values even if patterns missed them. */
    fun redactWithKnownSecrets(input: String?, secrets: Collection<String>): String {
        var value = input ?: return ""
        for (secret in secrets) {
            if (secret.length >= 3) {
                value = value.replace(secret, REPLACEMENT)
            }
        }
        return redact(value)
    }
}

enum class LogLevel { INFO, WARN, ERROR }

fun interface LogSink {
    fun write(level: LogLevel, tag: String, message: String)
}

/**
 * Safe logger wrapper. It never receives or logs raw Throwable stack traces (which can contain file
 * paths and request data); only the exception class name and redacted message are recorded.
 */
class SafeLogger(
    private val sink: LogSink,
    private val baseTag: String = "FCG",
) {
    fun info(message: String, throwable: Throwable? = null) = log(LogLevel.INFO, message, throwable)
    fun warn(message: String, throwable: Throwable? = null) = log(LogLevel.WARN, message, throwable)
    fun error(message: String, throwable: Throwable? = null) = log(LogLevel.ERROR, message, throwable)

    private fun log(level: LogLevel, message: String, throwable: Throwable?) {
        val safeMessage = buildString {
            append(Redactor.redact(message))
            if (throwable != null) {
                append(" | error=")
                append(throwable::class.java.simpleName)
                val throwableMessage = throwable.message
                if (!throwableMessage.isNullOrBlank()) {
                    append(": ")
                    append(Redactor.redact(throwableMessage))
                }
            }
        }
        val safeTag = baseTag.filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }
            .ifBlank { "FCG" }
            .take(48)
        sink.write(level, safeTag, safeMessage.take(2_400))
    }
}
