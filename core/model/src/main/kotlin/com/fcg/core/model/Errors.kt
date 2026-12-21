package com.fcg.core.model

/**
 * Error taxonomy used for actionable explanations, retry decisions and safe diagnostics.
 * Details reported alongside a category must be redacted and contain no credentials, paths or media content.
 */
enum class ErrorCategory(
    val retryableAutomatically: Boolean,
    val requiresUserAction: Boolean,
    val userMessage: String,
) {
    PERMISSION_REVOKED(
        retryableAutomatically = false,
        requiresUserAction = true,
        userMessage = "Media access permission was revoked. Grant access to back up this item.",
    ),
    LOCAL_SOURCE_MISSING(
        retryableAutomatically = false,
        requiresUserAction = true,
        userMessage = "The local original is missing or inaccessible.",
    ),
    LOCAL_SOURCE_CHANGED(
        retryableAutomatically = false,
        requiresUserAction = true,
        userMessage = "The local original changed after it was selected. Review it before backing up again.",
    ),
    NETWORK_UNAVAILABLE(
        retryableAutomatically = true,
        requiresUserAction = false,
        userMessage = "No internet connection is available. This item will wait.",
    ),
    NETWORK_POLICY_BLOCKED(
        retryableAutomatically = false,
        requiresUserAction = false,
        userMessage = "The current connection is not allowed by your backup network policy.",
    ),
    CHARGING_REQUIRED(
        retryableAutomatically = false,
        requiresUserAction = false,
        userMessage = "Backup is waiting until the device is charging.",
    ),
    AUTH_REQUIRED(
        retryableAutomatically = false,
        requiresUserAction = true,
        userMessage = "Telegram authorization is required before backup can continue.",
    ),
    SESSION_EXPIRED(
        retryableAutomatically = false,
        requiresUserAction = true,
        userMessage = "The Telegram session expired. Reconnect your account.",
    ),
    SESSION_REVOKED(
        retryableAutomatically = false,
        requiresUserAction = true,
        userMessage = "The Telegram session was revoked. Reconnect your account.",
    ),
    DESTINATION_UNAVAILABLE(
        retryableAutomatically = false,
        requiresUserAction = true,
        userMessage = "The selected backup destination is no longer available.",
    ),
    REMOTE_UNAVAILABLE(
        retryableAutomatically = false,
        requiresUserAction = true,
        userMessage = "The remote backup is no longer available.",
    ),
    CAPABILITY_UNKNOWN(
        retryableAutomatically = false,
        requiresUserAction = true,
        userMessage = "The destination's upload limits or capabilities could not be verified.",
    ),
    FILE_TOO_LARGE(
        retryableAutomatically = false,
        requiresUserAction = true,
        userMessage = "This file exceeds the selected upload path's per-file limit. It was not modified or compressed.",
    ),
    UNSUPPORTED_OR_MISSING_TYPE(
        retryableAutomatically = false,
        requiresUserAction = true,
        userMessage = "This file type or name is unsupported for the selected destination.",
    ),
    LOCAL_DESTINATION_CONFLICT(
        retryableAutomatically = false,
        requiresUserAction = true,
        userMessage = "A different local file already exists at the restore location.",
    ),
    STORAGE_LOW(
        retryableAutomatically = true,
        requiresUserAction = true,
        userMessage = "There is not enough free device storage for this operation.",
    ),
    REMOTE_RATE_LIMIT(
        retryableAutomatically = true,
        requiresUserAction = false,
        userMessage = "Telegram rate limiting is active. This item will retry later.",
    ),
    TRANSIENT_SERVICE(
        retryableAutomatically = true,
        requiresUserAction = false,
        userMessage = "A temporary service or transfer problem occurred. This item will retry later.",
    ),
    INTEGRITY_MISMATCH(
        retryableAutomatically = false,
        requiresUserAction = true,
        userMessage = "The transferred content did not match the original. The operation was not confirmed.",
    ),
    CANCELLED(
        retryableAutomatically = false,
        requiresUserAction = true,
        userMessage = "The operation was cancelled.",
    ),
    UNKNOWN_REDACTED(
        retryableAutomatically = true,
        requiresUserAction = false,
        userMessage = "An unexpected error occurred. The operation can be retried.",
    ),
}

data class RetryPolicyConfig(
    val maxAttempts: Int = 5,
    val baseDelayMillis: Long = 30_000L,
    val maxDelayMillis: Long = 6 * 60 * 60 * 1000L,
) {
    init {
        require(maxAttempts >= 1) { "maxAttempts must be at least 1" }
        require(baseDelayMillis >= 0) { "baseDelayMillis must not be negative" }
        require(maxDelayMillis >= baseDelayMillis) { "maxDelayMillis must be >= baseDelayMillis" }
    }
}

sealed interface RetryDecision {
    data class RetryAt(val epochMillis: Long) : RetryDecision
    data class WaitForConstraints(val category: ErrorCategory) : RetryDecision
    data class PermanentFailure(val category: ErrorCategory, val exhausted: Boolean = false) : RetryDecision
    data class RequiresUserAction(val category: ErrorCategory) : RetryDecision
}

object RetryPolicy {
    /**
     * Deterministic bounded retry/backoff calculation. No jitter is introduced so tests and persisted
     * next-attempt times are reproducible; adapters/service rate limits may supply their own wait.
     */
    fun decide(
        category: ErrorCategory,
        attemptCountAfterFailure: Int,
        nowMillis: Long,
        config: RetryPolicyConfig = RetryPolicyConfig(),
        serviceRetryAfterSeconds: Long? = null,
    ): RetryDecision {
        if (category == ErrorCategory.NETWORK_POLICY_BLOCKED || category == ErrorCategory.CHARGING_REQUIRED) {
            return RetryDecision.WaitForConstraints(category)
        }
        if (category.requiresUserAction && !category.retryableAutomatically) {
            return RetryDecision.RequiresUserAction(category)
        }
        if (!category.retryableAutomatically) {
            return RetryDecision.PermanentFailure(category)
        }
        if (attemptCountAfterFailure >= config.maxAttempts) {
            return RetryDecision.PermanentFailure(category, exhausted = true)
        }
        if (serviceRetryAfterSeconds != null && serviceRetryAfterSeconds > 0) {
            // A server-returned wait must be respected even if it exceeds the regular backoff cap.
            return RetryDecision.RetryAt(nowMillis + serviceRetryAfterSeconds * 1000L)
        }
        val exponent = (attemptCountAfterFailure - 1).coerceAtLeast(0)
        val multiplier = 1L shl exponent.coerceAtMost(20)
        val delay = (config.baseDelayMillis * multiplier).coerceAtMost(config.maxDelayMillis)
        return RetryDecision.RetryAt(nowMillis + delay)
    }
}
