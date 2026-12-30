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

    @Synchronized
    fun refresh(nowMillis: Long = timeProvider.nowMillis()) {
        val gateState = gate.state(nowMillis)
        val current = _state.value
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
        val before = synchronized(this) {
            val snapshot = snapshotFor(now)
            _state.value = snapshot.copy(authenticating = true, message = null)
            snapshot.gateState
        }
        if (before == GateState.UNLOCKED) {
            updateAfterUnlock(UnlockResult.Unlocked, now)
            return UnlockResult.Unlocked
        }
        val result = try {
            gate.unlock()
        } catch (e: Throwable) {
            synchronized(this) {
                refreshLocked(timeProvider.nowMillis())
            }
            throw e
        }
        updateAfterUnlock(result, timeProvider.nowMillis())
        return result
    }

    @Synchronized
    fun lock() {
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
