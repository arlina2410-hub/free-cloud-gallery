package com.fcg.core.security

import com.fcg.core.model.TimeProvider

enum class GateState {
    LOCKED,
    UNLOCKED,
    LOCKED_OUT,
    PROVIDER_UNAVAILABLE,
}

sealed interface AuthAttemptResult {
    data object Success : AuthAttemptResult

    /** Authentication failed or was rejected. No credential data is carried in the result. */
    data object Failed : AuthAttemptResult

    data object Cancelled : AuthAttemptResult

    /** The device has no usable lock screen/biometric provider; access must remain closed. */
    data object Unavailable : AuthAttemptResult
}

/**
 * Platform authentication boundary (e.g. BiometricPrompt / device credential). Sensitive input never
 * crosses this boundary into FCG domain code.
 */
fun interface LocalAuthProvider {
    suspend fun authenticate(): AuthAttemptResult
}

data class AuthGateConfig(
    val idleTimeoutMillis: Long = 120_000L,
    val maxFailedAttempts: Int = 5,
    val lockoutMillis: Long = 30_000L,
) {
    init {
        require(idleTimeoutMillis > 0) { "idleTimeoutMillis must be positive" }
        require(maxFailedAttempts >= 1) { "maxFailedAttempts must be at least 1" }
        require(lockoutMillis >= 0) { "lockoutMillis must not be negative" }
    }
}

sealed interface UnlockResult {
    data object Unlocked : UnlockResult
    data object Failed : UnlockResult
    data object Cancelled : UnlockResult
    data object ProviderUnavailable : UnlockResult
    data class LockedOut(val retryAfterMillis: Long) : UnlockResult
}

class BackupGalleryLockedException : IllegalStateException("Backup Gallery access requires local authentication")

/**
 * Fail-closed local authentication gate for the separately authenticated Backup Gallery.
 * The gate starts LOCKED, never unlocks on errors, cancellation or concurrent attempts, locks on
 * backgrounding, applies an idle timeout, and rate-limits repeated failed attempts.
 */
class BackupGalleryAuthGate(
    private val provider: LocalAuthProvider,
    private val timeProvider: TimeProvider,
    private val config: AuthGateConfig = AuthGateConfig(),
) {
    private var state: GateState = GateState.LOCKED
    private var failedAttempts: Int = 0
    private var lockedOutUntilMillis: Long = 0L
    private var lastActivityMillis: Long = 0L
    private var activeAttemptId: Long? = null
    private var nextAttemptId: Long = 0L
    private var epoch: Long = 0L

    @Synchronized
    fun state(nowMillis: Long = timeProvider.nowMillis()): GateState {
        expireLockoutIfNeeded(nowMillis)
        expireIdleIfNeeded(nowMillis)
        return state
    }

    @Synchronized
    fun isUnlocked(nowMillis: Long = timeProvider.nowMillis()): Boolean = state(nowMillis) == GateState.UNLOCKED

    suspend fun unlock(): UnlockResult {
        val attemptId: Long
        val attemptEpoch: Long
        synchronized(this) {
            val now = timeProvider.nowMillis()
            expireLockoutIfNeeded(now)
            if (state == GateState.LOCKED_OUT) {
                return UnlockResult.LockedOut((lockedOutUntilMillis - now).coerceAtLeast(0L))
            }
            if (activeAttemptId != null) {
                return UnlockResult.Cancelled
            }
            attemptId = ++nextAttemptId
            activeAttemptId = attemptId
            attemptEpoch = epoch
        }
        val result = try {
            provider.authenticate()
        } catch (_: Exception) {
            AuthAttemptResult.Unavailable
        } catch (e: Throwable) {
            // Cooperative cancellation must not be converted into an auth result; reset the guard.
            synchronized(this) {
                if (activeAttemptId == attemptId) activeAttemptId = null
            }
            throw e
        }
        return synchronized(this) {
            if (activeAttemptId == attemptId) activeAttemptId = null
            if (epoch != attemptEpoch) {
                // A lock or background transition happened while the provider prompt was open.
                // A stale result must never unlock, mutate counters or affect a newer attempt.
                UnlockResult.Cancelled
            } else {
                val after = timeProvider.nowMillis()
                expireLockoutIfNeeded(after)
                when (result) {
                    AuthAttemptResult.Success -> {
                        if (state == GateState.LOCKED_OUT) {
                            UnlockResult.LockedOut((lockedOutUntilMillis - after).coerceAtLeast(0L))
                        } else {
                            failedAttempts = 0
                            state = GateState.UNLOCKED
                            lastActivityMillis = after
                            UnlockResult.Unlocked
                        }
                    }
                    AuthAttemptResult.Failed -> {
                        failedAttempts++
                        if (failedAttempts >= config.maxFailedAttempts) {
                            state = GateState.LOCKED_OUT
                            lockedOutUntilMillis = after + config.lockoutMillis
                            UnlockResult.LockedOut(config.lockoutMillis)
                        } else {
                            state = GateState.LOCKED
                            UnlockResult.Failed
                        }
                    }
                    AuthAttemptResult.Cancelled -> {
                        state = GateState.LOCKED
                        UnlockResult.Cancelled
                    }
                    AuthAttemptResult.Unavailable -> {
                        state = GateState.PROVIDER_UNAVAILABLE
                        UnlockResult.ProviderUnavailable
                    }
                }
            }
        }
    }

    /** Any background transition immediately relocks the Backup Gallery and invalidates prompts. */
    @Synchronized
    fun onAppBackgrounded() {
        epoch++
        activeAttemptId = null
        if (state == GateState.UNLOCKED) {
            state = GateState.LOCKED
        }
        lastActivityMillis = 0L
    }

    @Synchronized
    fun markUserActivity(nowMillis: Long = timeProvider.nowMillis()) {
        if (state == GateState.UNLOCKED) {
            lastActivityMillis = nowMillis
        }
    }

    @Synchronized
    fun lock() {
        epoch++
        activeAttemptId = null
        if (state == GateState.UNLOCKED) {
            state = GateState.LOCKED
        }
        lastActivityMillis = 0L
    }

    /**
     * Executes a protected Backup Gallery operation only while unlocked; otherwise fails closed.
     */
    @Synchronized
    fun <T> withUnlockedAccess(block: () -> T): T {
        val now = timeProvider.nowMillis()
        expireLockoutIfNeeded(now)
        expireIdleIfNeeded(now)
        if (state != GateState.UNLOCKED) {
            throw BackupGalleryLockedException()
        }
        lastActivityMillis = now
        return block()
    }

    private fun expireLockoutIfNeeded(nowMillis: Long) {
        if (state == GateState.LOCKED_OUT && nowMillis >= lockedOutUntilMillis) {
            state = GateState.LOCKED
            failedAttempts = 0
        }
    }

    private fun expireIdleIfNeeded(nowMillis: Long) {
        if (state == GateState.UNLOCKED && nowMillis - lastActivityMillis >= config.idleTimeoutMillis) {
            state = GateState.LOCKED
            lastActivityMillis = 0L
        }
    }
}
