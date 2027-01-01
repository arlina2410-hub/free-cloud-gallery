package com.fcg.core.security

import com.fcg.core.model.TimeProvider
import com.google.common.truth.Truth.assertThat
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SecurityTest {
    private val syntheticKey = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")
    private val otherKey = SecretKeySpec(ByteArray(32) { (it + 33).toByte() }, "AES")

    @Test
    fun redactorRemovesCredentialsPhonesTokensUrisPathsAndPii() {
        val syntheticBotToken = "123456789:" + "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghi"
        val syntheticSession = "session=" + "QWxhZGRpbjpvcGVuIHNlc2FtZSB0aGlzIGlzIGEgc2Vzc2lvbiBzdHJpbmc="
        val input = listOf(
            "Authorization: Bearer abcdef1234567890",
            "bot token $syntheticBotToken",
            "phone +1 (555) 123-4567",
            "password=synthetic-password-123",
            "verificationCode=98765",
            syntheticSession,
            "uri content://media/external/images/media/42",
            "path /data/user/0/com.fcg.app/files/secret.db",
            "win C:\\Users\\Alice\\secret.txt",
            "mail alice@example.com",
        ).joinToString(" | ")
        val redacted = Redactor.redact(input)
        assertThat(redacted).doesNotContain("abcdef1234567890")
        assertThat(redacted).doesNotContain("ABCDEFGHIJKLMNOPQRSTUVWXYZ")
        assertThat(redacted).doesNotContain("555")
        assertThat(redacted).doesNotContain("synthetic-password-123")
        assertThat(redacted).doesNotContain("98765")
        assertThat(redacted).doesNotContain("QWxhZGRpbjpvcGVu")
        assertThat(redacted).doesNotContain("content://")
        assertThat(redacted).doesNotContain("/data/user/0")
        assertThat(redacted).doesNotContain("Alice")
        assertThat(redacted).doesNotContain("alice@example.com")
        assertThat(redacted).contains("[redacted]")
        assertThat(redacted.length).isAtMost(2_000)
    }

    @Test
    fun redactorKeepsSafeOperationalMessagesAndHandlesKnownSecrets() {
        val safe = "Network unavailable; retry scheduled in 30s (attempt 2/5)"
        assertThat(Redactor.redact(safe)).isEqualTo(safe)
        assertThat(Redactor.redact(null)).isEmpty()
        val syntheticSecret = "short-synthetic-value"
        val redacted = Redactor.redactWithKnownSecrets("failed using $syntheticSecret", listOf(syntheticSecret))
        assertThat(redacted).doesNotContain(syntheticSecret)
        val long = "x".repeat(5000)
        assertThat(Redactor.redact(long).length).isAtMost(2_000)
    }

    @Test
    fun safeLoggerNeverPassesRawSecretsOrStackTracesToSink() {
        val entries = mutableListOf<Triple<LogLevel, String, String>>()
        val logger = SafeLogger({ level, tag, message -> entries += Triple(level, tag, message) }, "FCG/Test!")
        val exception = IllegalStateException("failure with token=supersecret123 at /data/user/0/app/file")
        logger.error("upload failed password=synthetic-password at content://media/1", exception)
        assertThat(entries).hasSize(1)
        val (_, tag, message) = entries.single()
        assertThat(tag).isEqualTo("FCGTest")
        assertThat(message).doesNotContain("supersecret123")
        assertThat(message).doesNotContain("synthetic-password")
        assertThat(message).doesNotContain("/data/user/0")
        assertThat(message).doesNotContain("content://")
        assertThat(message).doesNotContain("IllegalStateException\n")
        assertThat(message).contains("IllegalStateException")
    }

    @Test
    fun authGateStartsLockedAndFailsClosedOnUnavailableOrException() = runTest {
        val clock = FakeClock(1_000)
        val unavailable = BackupGalleryAuthGate({ AuthAttemptResult.Unavailable }, clock)
        assertThat(unavailable.isUnlocked()).isFalse()
        assertThat(unavailable.unlock()).isEqualTo(UnlockResult.ProviderUnavailable)
        assertThat(unavailable.state()).isEqualTo(GateState.PROVIDER_UNAVAILABLE)
        assertThat(runCatching { unavailable.withUnlockedAccess { "secret" } }.isFailure).isTrue()

        val throwing = BackupGalleryAuthGate(
            LocalAuthProvider { throw SecurityException("provider crashed") },
            clock,
        )
        assertThat(throwing.unlock()).isEqualTo(UnlockResult.ProviderUnavailable)
        assertThat(throwing.isUnlocked()).isFalse()

        val cancelled = BackupGalleryAuthGate({ AuthAttemptResult.Cancelled }, clock)
        assertThat(cancelled.unlock()).isEqualTo(UnlockResult.Cancelled)
        assertThat(cancelled.isUnlocked()).isFalse()
    }

    @Test
    fun authGateUnlocksOnlyOnSuccessAndRelocksOnBackgroundIdleTimeoutAndManualLock() = runTest {
        val clock = FakeClock(10_000)
        var result: AuthAttemptResult = AuthAttemptResult.Success
        val gate = BackupGalleryAuthGate({ result }, clock, AuthGateConfig(idleTimeoutMillis = 1_000))

        assertThat(gate.unlock()).isEqualTo(UnlockResult.Unlocked)
        assertThat(gate.isUnlocked()).isTrue()
        assertThat(gate.withUnlockedAccess { "ok" }).isEqualTo("ok")

        gate.onAppBackgrounded()
        assertThat(gate.isUnlocked()).isFalse()
        assertThat(runCatching { gate.withUnlockedAccess { "denied" } }.exceptionOrNull())
            .isInstanceOf(BackupGalleryLockedException::class.java)

        result = AuthAttemptResult.Success
        assertThat(gate.unlock()).isEqualTo(UnlockResult.Unlocked)
        gate.markUserActivity(10_500)
        clock.now = 11_400
        assertThat(gate.isUnlocked()).isTrue()
        clock.now = 11_500
        assertThat(gate.isUnlocked()).isFalse()

        result = AuthAttemptResult.Success
        assertThat(gate.unlock()).isEqualTo(UnlockResult.Unlocked)
        gate.lock()
        assertThat(gate.isUnlocked()).isFalse()
    }

    @Test
    fun authGateRateLimitsRepeatedFailuresAndRecoversAfterLockout() = runTest {
        val clock = FakeClock(5_000)
        var result: AuthAttemptResult = AuthAttemptResult.Failed
        val gate = BackupGalleryAuthGate(
            { result },
            clock,
            AuthGateConfig(maxFailedAttempts = 3, lockoutMillis = 2_000),
        )
        assertThat(gate.unlock()).isEqualTo(UnlockResult.Failed)
        assertThat(gate.unlock()).isEqualTo(UnlockResult.Failed)
        assertThat(gate.unlock()).isEqualTo(UnlockResult.LockedOut(2_000))
        assertThat(gate.state()).isEqualTo(GateState.LOCKED_OUT)
        result = AuthAttemptResult.Success
        assertThat(gate.unlock()).isEqualTo(UnlockResult.LockedOut(2_000))
        clock.now = 7_000
        assertThat(gate.state()).isEqualTo(GateState.LOCKED)
        assertThat(gate.unlock()).isEqualTo(UnlockResult.Unlocked)
    }

    @Test
    fun authGateLockDuringInFlightProviderIgnoresStaleSuccessAndAllowsNewAttempt() = runTest {
        val clock = FakeClock(20_000)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val gate = BackupGalleryAuthGate(
            LocalAuthProvider {
                calls++
                if (calls == 1) {
                    started.complete(Unit)
                    release.await()
                    AuthAttemptResult.Success
                } else {
                    AuthAttemptResult.Success
                }
            },
            clock,
        )
        val inFlight = launch { assertThat(gate.unlock()).isEqualTo(UnlockResult.Cancelled) }
        started.await()
        gate.lock()
        release.complete(Unit)
        inFlight.join()
        assertThat(gate.isUnlocked()).isFalse()
        assertThat(gate.state()).isEqualTo(GateState.LOCKED)

        assertThat(gate.unlock()).isEqualTo(UnlockResult.Unlocked)
        assertThat(gate.isUnlocked()).isTrue()
    }

    @Test
    fun authGateBackgroundDuringInFlightProviderIgnoresStaleSuccessAndAllowsNewAttempt() = runTest {
        val clock = FakeClock(30_000)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val gate = BackupGalleryAuthGate(
            LocalAuthProvider {
                calls++
                if (calls == 1) {
                    started.complete(Unit)
                    release.await()
                    AuthAttemptResult.Success
                } else {
                    AuthAttemptResult.Success
                }
            },
            clock,
        )
        val inFlight = launch { assertThat(gate.unlock()).isEqualTo(UnlockResult.Cancelled) }
        started.await()
        gate.onAppBackgrounded()
        release.complete(Unit)
        inFlight.join()
        assertThat(gate.isUnlocked()).isFalse()
        assertThat(gate.state()).isEqualTo(GateState.LOCKED)

        assertThat(gate.unlock()).isEqualTo(UnlockResult.Unlocked)
        assertThat(gate.isUnlocked()).isTrue()
    }

    @Test
    fun authGateStaleFailureAfterLockDoesNotCountTowardLockout() = runTest {
        val clock = FakeClock(40_000)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val gate = BackupGalleryAuthGate(
            LocalAuthProvider {
                calls++
                if (calls == 1) {
                    started.complete(Unit)
                    release.await()
                }
                AuthAttemptResult.Failed
            },
            clock,
            AuthGateConfig(maxFailedAttempts = 1, lockoutMillis = 5_000),
        )
        val staleAttempt = launch { assertThat(gate.unlock()).isEqualTo(UnlockResult.Cancelled) }
        started.await()
        gate.lock()
        release.complete(Unit)
        staleAttempt.join()
        assertThat(gate.state()).isEqualTo(GateState.LOCKED)

        // The stale failure did not consume the single allowed attempt; a new failure locks out.
        assertThat(gate.unlock()).isEqualTo(UnlockResult.LockedOut(5_000))
        assertThat(gate.state()).isEqualTo(GateState.LOCKED_OUT)
    }

    @Test
    fun aesGcmSecretStoreRoundTripsWithUniqueNoncesAndNoPlaintextLeakage() {
        val backend = InMemoryEncryptedBlobBackend()
        val store = AesGcmSecretStore({ syntheticKey }, backend)
        val plaintext = "synthetic-session-material-for-unit-test-only".toByteArray()
        store.putSecret("telegram.session", plaintext)
        val firstEnvelope = backend.read("telegram.session")!!
        assertThat(store.getSecret("telegram.session")!!.toList()).isEqualTo(plaintext.toList())
        assertThat(firstEnvelope.toString(Charsets.UTF_8)).doesNotContain("synthetic-session-material")
        assertThat(String(firstEnvelope, Charsets.ISO_8859_1)).doesNotContain("synthetic-session-material")
        store.putSecret("telegram.session", plaintext)
        val secondEnvelope = backend.read("telegram.session")!!
        assertThat(secondEnvelope.toList()).isNotEqualTo(firstEnvelope.toList())
        assertThat(store.hasSecret("telegram.session")).isTrue()
        store.deleteSecret("telegram.session")
        assertThat(store.hasSecret("telegram.session")).isFalse()
        assertThat(store.getSecret("telegram.session")).isNull()
    }

    @Test
    fun aesGcmSecretStoreRejectsTamperingWrongKeyAndBindingMismatch() {
        val backend = InMemoryEncryptedBlobBackend()
        val store = AesGcmSecretStore({ syntheticKey }, backend)
        store.putSecret("a.session", "synthetic-secret-a".toByteArray())
        val envelope = backend.read("a.session")!!
        val tampered = envelope.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0xff).toByte()
        backend.write("a.session", tampered)
        assertThat(runCatching { store.getSecret("a.session") }.exceptionOrNull())
            .isInstanceOf(SecretStoreException::class.java)

        val wrongKeyStore = AesGcmSecretStore({ otherKey }, backend)
        backend.write("a.session", envelope)
        assertThat(runCatching { wrongKeyStore.getSecret("a.session") }.exceptionOrNull())
            .isInstanceOf(SecretStoreException::class.java)

        // Ciphertext moved to another alias fails authenticated associated-data verification.
        val aliasMoveBackend = InMemoryEncryptedBlobBackend()
        val sourceStore = AesGcmSecretStore({ syntheticKey }, aliasMoveBackend)
        sourceStore.putSecret("alias.one", "value".toByteArray())
        aliasMoveBackend.write("alias.two", aliasMoveBackend.read("alias.one")!!)
        assertThat(runCatching { sourceStore.getSecret("alias.two") }.exceptionOrNull())
            .isInstanceOf(SecretStoreException::class.java)

        assertThat(runCatching { store.putSecret("bad alias!", byteArrayOf(1)) }.exceptionOrNull())
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(runCatching { store.putSecret("empty", ByteArray(0)) }.exceptionOrNull())
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun nonAesKeyProviderFailsClosed() {
        val badKey = SecretKeySpec(ByteArray(32), "ChaCha20") as SecretKey
        val store = AesGcmSecretStore({ badKey })
        val error = runCatching { store.putSecret("a", byteArrayOf(1)) }.exceptionOrNull()
        assertThat(error).isInstanceOf(SecretStoreException::class.java)
        assertThat((error as SecretStoreException).failure).isEqualTo(SecretStoreFailure.NON_AES_KEY)
    }

    @Test
    fun aesGcmSecretStoreClassifiesEnvelopeAndIntegrityFailures() {
        val backend = InMemoryEncryptedBlobBackend()
        val store = AesGcmSecretStore({ syntheticKey }, backend)
        backend.write("truncated", byteArrayOf(1, 2, 3))
        val truncated = runCatching { store.getSecret("truncated") }.exceptionOrNull()
        assertThat(truncated).isInstanceOf(SecretStoreException::class.java)
        assertThat((truncated as SecretStoreException).failure).isEqualTo(SecretStoreFailure.ENVELOPE_TRUNCATED)

        store.putSecret("tampered", "synthetic-secret".toByteArray())
        val tampered = backend.read("tampered")!!.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0xff).toByte()
        backend.write("tampered", tampered)
        val decryptError = runCatching { store.getSecret("tampered") }.exceptionOrNull()
        assertThat(decryptError).isInstanceOf(SecretStoreException::class.java)
        assertThat((decryptError as SecretStoreException).failure).isEqualTo(SecretStoreFailure.DECRYPTION_FAILED)
        assertThat(decryptError.safeDiagnostic()).contains("Stored secret failed integrity verification")
        assertThat(decryptError.safeDiagnostic()).contains("AEADBadTagException")
        assertThat(decryptError.safeDiagnostic()).doesNotContain("synthetic-secret")
    }

    @Test
    fun secretStoreFailureDiagnosticsPreserveRootCauseAndRedactSensitiveDetail() {
        val keystoreError = SecretStoreException(
            SecretStoreFailure.KEY_CREATE_FAILED,
            "Secret key could not be created",
            IllegalStateException("keystore failed for password=synthetic-password at /data/user/0/com.fcg.app/files/secret"),
        )
        assertThat(keystoreError.safeDiagnostic()).contains("Secret key could not be created")
        assertThat(keystoreError.safeDiagnostic()).contains("IllegalStateException")
        assertThat(keystoreError.safeDiagnostic()).doesNotContain("synthetic-password")
        assertThat(keystoreError.safeDiagnostic()).doesNotContain("/data/user/0")

        val store = AesGcmSecretStore({ throw keystoreError })
        val propagated = runCatching { store.putSecret("a", byteArrayOf(1)) }.exceptionOrNull()
        assertThat(propagated).isSameInstanceAs(keystoreError)
        assertThat(propagated?.message).doesNotContain("synthetic-password")
    }

    @Test
    fun aesGcmSecretStoreWrapsBackendFailuresWithClassifiedDiagnostics() {
        val failingRead = object : EncryptedBlobBackend {
            override fun read(alias: String): ByteArray? = throw IllegalStateException("read failed at /data/user/0/private")
            override fun write(alias: String, envelope: ByteArray) = Unit
            override fun remove(alias: String) = Unit
        }
        val readStore = AesGcmSecretStore({ syntheticKey }, failingRead)
        val readError = runCatching { readStore.getSecret("a") }.exceptionOrNull() as SecretStoreException
        assertThat(readError.failure).isEqualTo(SecretStoreFailure.STORAGE_READ_FAILED)
        assertThat(readError.safeDiagnostic()).contains("Encrypted secret could not be read")
        assertThat(readError.safeDiagnostic()).contains("IllegalStateException")
        assertThat(readError.safeDiagnostic()).doesNotContain("/data/user/0")

        val failingWrite = object : EncryptedBlobBackend {
            override fun read(alias: String): ByteArray? = null
            override fun write(alias: String, envelope: ByteArray) = throw IllegalStateException("disk full")
            override fun remove(alias: String) = Unit
        }
        val writeStore = AesGcmSecretStore({ syntheticKey }, failingWrite)
        val writeError = runCatching { writeStore.putSecret("a", byteArrayOf(1)) }.exceptionOrNull() as SecretStoreException
        assertThat(writeError.failure).isEqualTo(SecretStoreFailure.STORAGE_WRITE_FAILED)
        assertThat(writeError.safeDiagnostic()).contains("Encrypted secret could not be written")
        assertThat(writeError.safeDiagnostic()).contains("IllegalStateException")
        assertThat(writeError.safeDiagnostic()).contains("disk full")
    }

    private class FakeClock(var now: Long) : TimeProvider {
        override fun nowMillis(): Long = now
    }
}
