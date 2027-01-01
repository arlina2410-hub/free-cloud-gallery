package com.fcg.app.platform

import com.fcg.app.MutableClock
import com.fcg.core.model.TimeProvider
import com.fcg.core.security.AuthAttemptResult
import com.fcg.core.security.AuthGateConfig
import com.fcg.core.security.BackupGalleryAuthGate
import com.fcg.core.security.BackupGalleryLockedException
import com.fcg.core.security.GateState
import com.fcg.core.security.LocalAuthProvider
import com.fcg.core.security.UnlockResult
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class BackupAuthControllerTest {
    private class ControllerFixture(
        maxFailedAttempts: Int = 2,
        lockoutMillis: Long = 30_000L,
        idleTimeoutMillis: Long = 120_000L,
    ) {
        val clock = MutableClock(1_700_000_000_000L)
        var nextResult: AuthAttemptResult = AuthAttemptResult.Success
        var providerCalls = 0
        var providerGate: CompletableDeferred<Unit>? = null
        val provider = LocalAuthProvider {
            providerCalls++
            providerGate?.await()
            nextResult
        }
        val gate = BackupGalleryAuthGate(
            provider = provider,
            timeProvider = clock,
            config = AuthGateConfig(
                idleTimeoutMillis = idleTimeoutMillis,
                maxFailedAttempts = maxFailedAttempts,
                lockoutMillis = lockoutMillis,
            ),
        )
        val controller = BackupAuthController(
            gate = gate,
            timeProvider = clock,
            idleTimeoutMillis = idleTimeoutMillis,
        )
    }

    @Test
    fun startsLockedAndRejectsProtectedAccess() {
        val f = ControllerFixture()
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.LOCKED)
        assertThat(f.controller.state.value.isUnlocked).isFalse()
        assertThat(f.controller.state.value.message).isNull()
        assertThat(runCatching { f.controller.withUnlockedAccess { "secret" } }.exceptionOrNull())
            .isInstanceOf(BackupGalleryLockedException::class.java)
        assertThat(f.controller.lockoutRemainingMillis()).isEqualTo(0L)
    }

    @Test
    fun successfulUnlockAllowsProtectedAccessAndLockingRelocks() = runTest {
        val f = ControllerFixture()
        assertThat(f.controller.unlock()).isEqualTo(UnlockResult.Unlocked)
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.UNLOCKED)
        assertThat(f.controller.state.value.isUnlocked).isTrue()
        assertThat(f.controller.state.value.message).isNull()
        assertThat(f.controller.withUnlockedAccess { "ok" }).isEqualTo("ok")

        f.controller.lock()
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.LOCKED)
        assertThat(f.controller.state.value.message).isEqualTo("Backup Gallery locked.")
        assertThat(runCatching { f.controller.withUnlockedAccess { "nope" } }.isFailure).isTrue()

        // Calling lock while already locked preserves the prior message.
        f.controller.lock()
        assertThat(f.controller.state.value.message).isEqualTo("Backup Gallery locked.")
    }

    @Test
    fun unlockWhenAlreadyUnlockedDoesNotPromptAgain() = runTest {
        val f = ControllerFixture()
        f.controller.unlock()
        val calls = f.providerCalls
        assertThat(f.controller.unlock()).isEqualTo(UnlockResult.Unlocked)
        assertThat(f.providerCalls).isEqualTo(calls)
    }

    @Test
    fun authenticatingStateIsObservableWhilePromptIsOpen() = runTest {
        val f = ControllerFixture()
        val pending = CompletableDeferred<Unit>()
        f.providerGate = pending
        f.nextResult = AuthAttemptResult.Success
        val job = launch { f.controller.unlock() }
        runCurrent()
        assertThat(f.controller.state.value.authenticating).isTrue()
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.LOCKED)
        pending.complete(Unit)
        job.join()
        assertThat(f.controller.state.value.authenticating).isFalse()
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.UNLOCKED)
    }

    @Test
    fun refreshDuringPendingUnlockDoesNotPublishIntermediateProviderState() = runTest {
        val clock = MutableClock(1_700_000_000_000L)
        val gate = BackupGalleryAuthGate(LocalAuthProvider { AuthAttemptResult.Unavailable }, clock)
        lateinit var controller: BackupAuthController
        var triggered = false
        var observedDuringRefresh: BackupAuthUiState? = null
        val timing = TimeProvider {
            if (!triggered && gate.state() == GateState.PROVIDER_UNAVAILABLE) {
                triggered = true
                controller.refresh()
                observedDuringRefresh = controller.state.value
            }
            clock.now
        }
        controller = BackupAuthController(gate, timing)

        assertThat(controller.unlock()).isEqualTo(UnlockResult.ProviderUnavailable)
        assertThat(triggered).isTrue()
        // The refresh that raced the final gate transition must not publish an intermediate
        // PROVIDER_UNAVAILABLE state with a cleared message while authentication is in flight.
        assertThat(observedDuringRefresh).isNotNull()
        assertThat(observedDuringRefresh!!.gateState).isEqualTo(GateState.LOCKED)
        assertThat(observedDuringRefresh!!.authenticating).isTrue()
        assertThat(observedDuringRefresh!!.message).isNull()

        val expectedMessage =
            "Device screen lock with strong biometric or device credential is required to unlock the Backup Gallery."
        assertThat(controller.state.value.gateState).isEqualTo(GateState.PROVIDER_UNAVAILABLE)
        assertThat(controller.state.value.authenticating).isFalse()
        assertThat(controller.state.value.message).isEqualTo(expectedMessage)
        controller.refresh()
        assertThat(controller.state.value.gateState).isEqualTo(GateState.PROVIDER_UNAVAILABLE)
        assertThat(controller.state.value.message).isEqualTo(expectedMessage)
    }

    @Test
    fun concurrentUnlockWhilePromptOpenReturnsCancelledWithoutDisturbingActiveAttempt() = runTest {
        val f = ControllerFixture()
        val pending = CompletableDeferred<Unit>()
        f.providerGate = pending
        f.nextResult = AuthAttemptResult.Success
        var firstResult: UnlockResult? = null
        val first = launch { firstResult = f.controller.unlock() }
        runCurrent()
        assertThat(f.controller.state.value.authenticating).isTrue()

        assertThat(f.controller.unlock()).isEqualTo(UnlockResult.Cancelled)
        assertThat(f.providerCalls).isEqualTo(1)
        assertThat(f.controller.state.value.authenticating).isTrue()
        assertThat(f.controller.state.value.message).isNull()
        assertThat(f.controller.state.value.isUnlocked).isFalse()

        pending.complete(Unit)
        first.join()
        assertThat(firstResult).isEqualTo(UnlockResult.Unlocked)
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.UNLOCKED)
        assertThat(f.controller.state.value.authenticating).isFalse()
    }

    @Test
    fun lockDuringProviderPromptIgnoresStaleSuccessAndAllowsFreshUnlock() = runTest {
        val f = ControllerFixture()
        val pending = CompletableDeferred<Unit>()
        f.providerGate = pending
        f.nextResult = AuthAttemptResult.Success
        var staleResult: UnlockResult? = null
        val inFlight = launch { staleResult = f.controller.unlock() }
        runCurrent()
        assertThat(f.controller.state.value.authenticating).isTrue()

        f.controller.lock()
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.LOCKED)
        assertThat(f.controller.state.value.authenticating).isFalse()
        assertThat(f.controller.state.value.isUnlocked).isFalse()

        pending.complete(Unit)
        inFlight.join()
        assertThat(staleResult).isEqualTo(UnlockResult.Cancelled)
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.LOCKED)
        assertThat(f.controller.state.value.isUnlocked).isFalse()
        assertThat(runCatching { f.controller.withUnlockedAccess { } }.isFailure).isTrue()

        f.providerGate = null
        assertThat(f.controller.unlock()).isEqualTo(UnlockResult.Unlocked)
        assertThat(f.controller.state.value.isUnlocked).isTrue()
    }

    @Test
    fun backgroundDuringProviderPromptIgnoresStaleSuccessAndAllowsFreshUnlock() = runTest {
        val f = ControllerFixture()
        val pending = CompletableDeferred<Unit>()
        f.providerGate = pending
        f.nextResult = AuthAttemptResult.Success
        var staleResult: UnlockResult? = null
        val inFlight = launch { staleResult = f.controller.unlock() }
        runCurrent()
        assertThat(f.controller.state.value.authenticating).isTrue()

        f.controller.onAppBackgrounded()
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.LOCKED)
        assertThat(f.controller.state.value.authenticating).isFalse()
        assertThat(f.controller.state.value.message).isNull()

        pending.complete(Unit)
        inFlight.join()
        assertThat(staleResult).isEqualTo(UnlockResult.Cancelled)
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.LOCKED)
        assertThat(f.controller.state.value.isUnlocked).isFalse()

        f.providerGate = null
        assertThat(f.controller.unlock()).isEqualTo(UnlockResult.Unlocked)
        assertThat(f.controller.state.value.isUnlocked).isTrue()
    }

    @Test
    fun cancellationKeepsGalleryLockedWithMessage() = runTest {
        val f = ControllerFixture()
        f.nextResult = AuthAttemptResult.Cancelled
        val result = f.controller.unlock()
        assertThat(result).isEqualTo(UnlockResult.Cancelled)
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.LOCKED)
        assertThat(f.controller.state.value.authenticating).isFalse()
        assertThat(f.controller.state.value.message).isEqualTo("Authentication cancelled.")
        assertThat(runCatching { f.controller.withUnlockedAccess { } }.isFailure).isTrue()
    }

    @Test
    fun failedAttemptsLeadToLockoutCountdownAndExpiry() = runTest {
        val f = ControllerFixture(maxFailedAttempts = 2, lockoutMillis = 30_000L)
        f.nextResult = AuthAttemptResult.Failed

        val first = f.controller.unlock()
        assertThat(first).isEqualTo(UnlockResult.Failed)
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.LOCKED)
        assertThat(f.controller.state.value.message).isEqualTo("Authentication failed. Try again.")
        assertThat(f.controller.state.value.lockoutUntilMillis).isNull()

        val second = f.controller.unlock()
        assertThat(second).isEqualTo(UnlockResult.LockedOut(30_000L))
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.LOCKED_OUT)
        assertThat(f.controller.state.value.message)
            .isEqualTo("Too many failed attempts. Try again in 30 seconds.")
        assertThat(f.controller.state.value.lockoutUntilMillis).isEqualTo(f.clock.now + 30_000L)
        assertThat(f.controller.state.value.lockoutRemainingMillis).isEqualTo(30_000L)
        assertThat(f.controller.lockoutRemainingMillis()).isEqualTo(30_000L)

        // While locked out, the provider is not invoked again.
        val callsAtLockout = f.providerCalls
        val duringLockout = f.controller.unlock()
        assertThat(duringLockout).isInstanceOf(UnlockResult.LockedOut::class.java)
        assertThat(f.providerCalls).isEqualTo(callsAtLockout)

        f.clock.now += 10_000L
        f.controller.refresh()
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.LOCKED_OUT)
        assertThat(f.controller.state.value.lockoutRemainingMillis).isEqualTo(20_000L)
        assertThat(f.controller.lockoutRemainingMillis()).isEqualTo(20_000L)

        f.clock.now += 20_000L
        f.controller.refresh()
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.LOCKED)
        assertThat(f.controller.state.value.lockoutUntilMillis).isNull()
        assertThat(f.controller.state.value.lockoutRemainingMillis).isEqualTo(0L)

        f.nextResult = AuthAttemptResult.Success
        assertThat(f.controller.unlock()).isEqualTo(UnlockResult.Unlocked)
    }

    @Test
    fun providerUnavailableFailsClosedWithGuidance() = runTest {
        val f = ControllerFixture()
        f.nextResult = AuthAttemptResult.Unavailable
        val result = f.controller.unlock()
        assertThat(result).isEqualTo(UnlockResult.ProviderUnavailable)
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.PROVIDER_UNAVAILABLE)
        assertThat(f.controller.state.value.message)
            .isEqualTo("Device screen lock with strong biometric or device credential is required to unlock the Backup Gallery.")
        assertThat(runCatching { f.controller.withUnlockedAccess { "x" } }.isFailure).isTrue()

        f.controller.refresh()
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.PROVIDER_UNAVAILABLE)
    }

    @Test
    fun providerThrowingStandardExceptionFailsClosedAndErrorPropagatesSafely() = runTest {
        val f = ControllerFixture()
        val throwing = LocalAuthProvider { throw IllegalStateException("platform failure") }
        val gate = BackupGalleryAuthGate(throwing, f.clock)
        val controller = BackupAuthController(gate, f.clock)
        val result = controller.unlock()
        assertThat(result).isEqualTo(UnlockResult.ProviderUnavailable)
        assertThat(controller.state.value.gateState).isEqualTo(GateState.PROVIDER_UNAVAILABLE)
        assertThat(controller.state.value.authenticating).isFalse()

        // Fatal Throwable from provider is not swallowed by controller; state resets to locked.
        val fatalProvider = LocalAuthProvider { throw AssertionError("broken provider") }
        val fatalGate = BackupGalleryAuthGate(fatalProvider, f.clock)
        val fatalController = BackupAuthController(fatalGate, f.clock)
        val failure = runCatching { fatalController.unlock() }.exceptionOrNull()
        assertThat(failure).isInstanceOf(AssertionError::class.java)
        assertThat(fatalController.state.value.authenticating).isFalse()
        assertThat(fatalController.state.value.isUnlocked).isFalse()
        assertThat(fatalController.state.value.message).isEqualTo("Authentication could not be completed.")
    }

    @Test
    fun backgroundAndIdleTimeoutRelockImmediately() = runTest {
        val f = ControllerFixture(idleTimeoutMillis = 120_000L)
        f.controller.unlock()
        assertThat(f.controller.state.value.isUnlocked).isTrue()

        f.controller.onAppBackgrounded()
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.LOCKED)
        assertThat(f.controller.state.value.authenticating).isFalse()
        assertThat(f.controller.state.value.message).isNull()
        assertThat(runCatching { f.controller.withUnlockedAccess { } }.isFailure).isTrue()

        f.controller.unlock()
        assertThat(f.controller.state.value.isUnlocked).isTrue()
        f.clock.now += 119_999L
        f.controller.refresh()
        assertThat(f.controller.state.value.isUnlocked).isTrue()

        // Activity extends the idle window.
        f.clock.now += 1_000L
        f.controller.markUserActivity()
        assertThat(f.controller.state.value.isUnlocked).isTrue()
        f.clock.now += 119_000L
        f.controller.refresh()
        assertThat(f.controller.state.value.isUnlocked).isTrue()

        f.clock.now += 1_000L
        f.controller.refresh()
        assertThat(f.controller.state.value.gateState).isEqualTo(GateState.LOCKED)
        assertThat(runCatching { f.controller.withUnlockedAccess { } }.isFailure).isTrue()
    }
}
