package com.fcg.app.platform

import com.fcg.core.model.TimeProvider
import com.fcg.core.security.BackupGalleryAuthGate
import com.fcg.core.security.BackupGalleryLockedException
import com.fcg.core.security.GateState
import com.fcg.core.security.UnlockResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class BackupAuthUiState(
    val gateState: GateState = GateState.LOCKED,
    val authenticating: Boolean = false,
    val message: String? = null,
    val lockoutUntilMillis: Long? = null,
    val lockoutRemainingMillis: Long = 0L,
    val idleTimeoutMillis: Long = BackupAuthController.DEFAULT_IDLE_TIMEOUT_MILLIS,
) {
    val isUnlocked: Boolean get() = gateState == GateState.UNLOCKED
}

/**
 * App-level observable wrapper around the Phase 1 fail-closed [BackupGalleryAuthGate].
 * Exposes state for Compose and central route guarding without weakening the gate's policy:
 * it starts locked, never unlocks without a provider success, locks on backgrounding and after
 * idle timeout, and surfaces lockout/provider-unavailable information for truthful UI.
 */
class BackupAuthController(
    private val gate: BackupGalleryAuthGate,
    private val timeProvider: TimeProvider,
    private val idleTimeoutMillis: Long = DEFAULT_IDLE_TIMEOUT_MILLIS,
) {
    private val _state = MutableStateFlow(snapshot(message = null, lockoutUntil = null, authenticating = false))
    val state: StateFlow<BackupAuthUiState> = _state.asStateFlow()

    private var epoch: Long = 0L
    private var nextAttemptToken: Long = 0L
    private var activeAttemptToken: Long? = null

    @Synchronized
    fun refresh(nowMillis: Long = timeProvider.nowMillis()) {
        val current = _state.value
        // While a provider prompt is in flight, gate transitions are not yet a final user-facing
        // outcome. Publishing them here would expose an intermediate state/message pair (for
        // example PROVIDER_UNAVAILABLE with a cleared message) before unlock() publishes the
        // authoritative result.
        if (current.authenticating) return
        val gateState = gate.state(nowMillis)
        val lockoutUntil = when {
            gateState == GateState.LOCKED_OUT -> current.lockoutUntilMillis ?: (nowMillis + DEFAULT_LOCKOUT_MILLIS)
            else -> null
        }
        val next = current.copy(
            gateState = gateState,
            lockoutUntilMillis = lockoutUntil,
            lockoutRemainingMillis = if (gateState == GateState.LOCKED_OUT && lockoutUntil != null) {
                (lockoutUntil - nowMillis).coerceAtLeast(0L)
            } else {
                0L
            },
            authenticating = if (gateState == GateState.UNLOCKED) false else current.authenticating,
        )
        if (next != current) _state.value = next
    }

    @Synchronized
    fun markUserActivity(nowMillis: Long = timeProvider.nowMillis()) {
        gate.markUserActivity(nowMillis)
        refresh(nowMillis)
    }

    suspend fun unlock(): UnlockResult {
        val now = timeProvider.nowMillis()
        var alreadyUnlocked = false
        var alreadyAuthenticating = false
        var attemptToken = 0L
        var attemptEpoch = 0L
        synchronized(this) {
            val snapshot = snapshotFor(now)
            when {
                snapshot.gateState == GateState.UNLOCKED -> {
                    _state.value = snapshot.copy(authenticating = false, message = null)
                    alreadyUnlocked = true
                }
                activeAttemptToken != null || snapshot.authenticating -> {
                    // A prompt is already open. Do not overwrite the active attempt's state with a
                    // synthetic Cancelled result; let the in-flight attempt publish the outcome.
                    alreadyAuthenticating = true
                }
                else -> {
                    attemptToken = ++nextAttemptToken
                    attemptEpoch = epoch
                    activeAttemptToken = attemptToken
                    _state.value = snapshot.copy(authenticating = true, message = null)
                }
            }
        }
        if (alreadyUnlocked) return UnlockResult.Unlocked
        if (alreadyAuthenticating) return UnlockResult.Cancelled
        val result = try {
            gate.unlock()
        } catch (e: Throwable) {
            synchronized(this) {
                if (activeAttemptToken == attemptToken) activeAttemptToken = null
                if (epoch == attemptEpoch) {
                    refreshLocked(timeProvider.nowMillis())
                }
            }
            throw e
        }
        return synchronized(this) {
            if (activeAttemptToken == attemptToken) activeAttemptToken = null
            if (epoch != attemptEpoch) {
                // lock()/onAppBackgrounded() happened while the provider prompt was open. Keep the
                // locked state/message established by that boundary and ignore the stale result.
                UnlockResult.Cancelled
            } else {
                updateAfterUnlock(result, timeProvider.nowMillis())
                result
            }
        }
    }

    @Synchronized
    fun lock() {
        epoch++
        activeAttemptToken = null
        val wasUnlocked = gate.state(timeProvider.nowMillis()) == GateState.UNLOCKED
        gate.lock()
        val now = timeProvider.nowMillis()
        _state.value = snapshotFor(now).copy(
            authenticating = false,
            message = if (wasUnlocked) "Backup Gallery locked." else _state.value.message,
            lockoutUntilMillis = null,
            lockoutRemainingMillis = 0L,
        )
    }

    @Synchronized
    fun onAppBackgrounded() {
        epoch++
        activeAttemptToken = null
        gate.onAppBackgrounded()
        _state.value = snapshotFor(timeProvider.nowMillis()).copy(
            authenticating = false,
            message = null,
            lockoutUntilMillis = null,
            lockoutRemainingMillis = 0L,
        )
    }

    /** Protected route guard: throws [BackupGalleryLockedException] whenever not unlocked. */
    fun <T> withUnlockedAccess(block: () -> T): T = try {
        gate.withUnlockedAccess(block).also { refresh() }
    } catch (locked: BackupGalleryLockedException) {
        refresh()
        throw locked
    }

    fun lockoutRemainingMillis(nowMillis: Long = timeProvider.nowMillis()): Long {
        val until = _state.value.lockoutUntilMillis ?: return 0L
        return (until - nowMillis).coerceAtLeast(0L)
    }

    private fun updateAfterUnlock(result: UnlockResult, nowMillis: Long) {
        val (message, lockoutUntil) = when (result) {
            UnlockResult.Unlocked -> null to null
            UnlockResult.Failed -> "Authentication failed. Try again." to null
            UnlockResult.Cancelled -> "Authentication cancelled." to null
            UnlockResult.ProviderUnavailable ->
                "Device screen lock with strong biometric or device credential is required to unlock the Backup Gallery." to null
            is UnlockResult.LockedOut ->
                "Too many failed attempts. Try again in ${(result.retryAfterMillis + 999L) / 1000L} seconds." to
                    (nowMillis + result.retryAfterMillis)
        }
        val gateState = gate.state(nowMillis)
        val current = _state.value
        val resolvedLockoutUntil = if (gateState == GateState.LOCKED_OUT) {
            lockoutUntil ?: (nowMillis + DEFAULT_LOCKOUT_MILLIS)
        } else {
            null
        }
        _state.value = current.copy(
            gateState = gateState,
            authenticating = false,
            message = message,
            lockoutUntilMillis = resolvedLockoutUntil,
            lockoutRemainingMillis = resolvedLockoutUntil?.let { (it - nowMillis).coerceAtLeast(0L) } ?: 0L,
        )
    }

    private fun refreshLocked(nowMillis: Long) {
        val gateState = gate.state(nowMillis)
        _state.value = snapshotFor(nowMillis).copy(
            gateState = gateState,
            authenticating = false,
            message = "Authentication could not be completed.",
        )
    }

    private fun snapshotFor(nowMillis: Long): BackupAuthUiState {
        val gateState = gate.state(nowMillis)
        val lockoutUntil = if (gateState == GateState.LOCKED_OUT) {
            _state.value.lockoutUntilMillis
        } else {
            null
        }
        return BackupAuthUiState(
            gateState = gateState,
            authenticating = false,
            message = _state.value.message,
            lockoutUntilMillis = lockoutUntil,
            lockoutRemainingMillis = if (gateState == GateState.LOCKED_OUT && lockoutUntil != null) {
                (lockoutUntil - nowMillis).coerceAtLeast(0L)
            } else {
                0L
            },
            idleTimeoutMillis = idleTimeoutMillis,
        )
    }

    private fun snapshot(
        message: String?,
        lockoutUntil: Long?,
        authenticating: Boolean,
    ): BackupAuthUiState {
        val gateState = gate.state()
        return BackupAuthUiState(
            gateState = gateState,
            authenticating = authenticating,
            message = message,
            lockoutUntilMillis = lockoutUntil,
            idleTimeoutMillis = idleTimeoutMillis,
        )
    }

    companion object {
        const val DEFAULT_IDLE_TIMEOUT_MILLIS = 120_000L
        const val DEFAULT_LOCKOUT_MILLIS = 30_000L
    }
}
