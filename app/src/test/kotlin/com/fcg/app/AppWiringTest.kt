package com.fcg.app

import androidx.test.core.app.ApplicationProvider
import com.fcg.core.model.ErrorCategory
import com.fcg.core.security.AuthAttemptResult
import com.fcg.core.security.GateState
import com.fcg.core.security.SecretStoreException
import com.fcg.core.security.UnlockResult
import com.fcg.core.telegramapi.AuthFlowState
import com.fcg.core.telegramapi.AuthUnavailableReason
import com.fcg.core.telegramapi.GatewayResult
import com.fcg.core.telegramapi.UnconfiguredTelegramGateway
import com.fcg.core.telegramtdlib.TdlibTelegramGateway
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppWiringTest {
    @Test
    fun applicationContainerUsesFailClosedGatewayAndLockedBackupGallery() = runTest {
        val app = ApplicationProvider.getApplicationContext<FcgApplication>()
        // Explicitly empty credentials keep this wiring test independent of ambient CI secrets.
        val container = AppContainer(app, telegramApiId = "", telegramApiHash = "")
        try {
            val status = container.gateway.authStatus()
            assertThat(status).isInstanceOf(GatewayResult.Success::class.java)
            val authStatus = (status as GatewayResult.Success).value
            assertThat(authStatus.state).isEqualTo(AuthFlowState.UNAVAILABLE)
            assertThat(authStatus.unavailableReason).isEqualTo(AuthUnavailableReason.NOT_CONFIGURED)
            assertThat(authStatus.safeDetail).contains("FCG_TELEGRAM_API_ID")
            assertThat(authStatus.safeDetail).contains("FCG_TELEGRAM_API_HASH")
            assertThat(authStatus.safeDetail).contains("compiled without Telegram API credentials")

            val begin = container.gateway.beginAuthorization()
            assertThat(begin).isInstanceOf(GatewayResult.Failure::class.java)
            assertThat((begin as GatewayResult.Failure).error.category).isEqualTo(ErrorCategory.AUTH_REQUIRED)
            assertThat(begin.error.safeDetail).contains("FCG_TELEGRAM_API_ID")

            assertThat(container.backupGalleryAuthGate.state()).isEqualTo(GateState.LOCKED)
            val unlock = container.backupGalleryAuthGate.unlock()
            assertThat(unlock).isEqualTo(UnlockResult.ProviderUnavailable)
            assertThat(container.backupGalleryAuthGate.isUnlocked()).isFalse()
            assertThat(container.backupQueueRepository.isPaused()).isFalse()
        } finally {
            container.database.close()
        }
    }

    @Test
    fun telegramBuildCredentialClassificationDistinguishesMissingInvalidAndValid() {
        assertThat(parseTelegramBuildCredentials(null, null)).isEqualTo(TelegramBuildCredentials.Missing)
        assertThat(parseTelegramBuildCredentials("  ", "")).isEqualTo(TelegramBuildCredentials.Missing)
        assertThat(parseTelegramBuildCredentials("123456", "")).isEqualTo(TelegramBuildCredentials.Invalid)
        assertThat(parseTelegramBuildCredentials("", "0123456789abcdef0123456789abcdef"))
            .isEqualTo(TelegramBuildCredentials.Invalid)
        assertThat(parseTelegramBuildCredentials("not-an-id", "0123456789abcdef0123456789abcdef"))
            .isEqualTo(TelegramBuildCredentials.Invalid)
        assertThat(parseTelegramBuildCredentials("123456", "too-short"))
            .isEqualTo(TelegramBuildCredentials.Invalid)

        val valid = parseTelegramBuildCredentials("123456", "0123456789abcdef0123456789abcdef")
        assertThat(valid).isInstanceOf(TelegramBuildCredentials.Valid::class.java)
        assertThat(valid.toString()).doesNotContain("0123456789abcdef0123456789abcdef")
    }

    @Test
    fun invalidBuildCredentialConfigurationReportsStructuredReasonWithoutValues() = runTest {
        val app = ApplicationProvider.getApplicationContext<FcgApplication>()
        val container = AppContainer(
            app,
            telegramApiId = "123456",
            telegramApiHash = "not-a-valid-api-hash",
        )
        try {
            val status = container.gateway.authStatus() as GatewayResult.Success
            assertThat(status.value.state).isEqualTo(AuthFlowState.UNAVAILABLE)
            assertThat(status.value.unavailableReason).isEqualTo(AuthUnavailableReason.INVALID_CONFIGURATION)
            assertThat(status.value.safeDetail).contains("invalid Telegram API credentials")
            assertThat(status.value.safeDetail).doesNotContain("not-a-valid-api-hash")
            assertThat(status.value.safeDetail).doesNotContain("123456")
        } finally {
            container.database.close()
        }
    }

    @Test
    fun validBuildCredentialsSelectLiveTdlibGatewayWithoutStartingNativeClient() {
        val app = ApplicationProvider.getApplicationContext<FcgApplication>()
        val container = AppContainer(
            app,
            telegramApiId = "123456",
            telegramApiHash = "0123456789abcdef0123456789abcdef",
        )
        try {
            // Gateway construction is lazy with respect to TDLib's native Client; this JVM test
            // verifies selection without loading libtdjni.
            assertThat(container.gateway).isInstanceOf(TdlibTelegramGateway::class.java)
        } finally {
            (container.gateway as? TdlibTelegramGateway)?.close()
            container.database.close()
        }
    }

    @Test
    fun ambientBuildConfigSelectsGatewayConsistentWithParsedCredentials() {
        val app = ApplicationProvider.getApplicationContext<FcgApplication>()
        val parsed = parseTelegramBuildCredentials(BuildConfig.TELEGRAM_API_ID, BuildConfig.TELEGRAM_API_HASH)
        val container = AppContainer(app)
        try {
            when (parsed) {
                TelegramBuildCredentials.Missing,
                TelegramBuildCredentials.Invalid,
                -> assertThat(container.gateway).isInstanceOf(UnconfiguredTelegramGateway::class.java)
                is TelegramBuildCredentials.Valid ->
                    assertThat(container.gateway).isInstanceOf(TdlibTelegramGateway::class.java)
            }
        } finally {
            (container.gateway as? TdlibTelegramGateway)?.close()
            container.database.close()
        }
    }

    @Test
    fun failClosedLocalAuthProviderNeverReportsSuccess() = runTest {
        assertThat(FailClosedLocalAuthProvider().authenticate()).isEqualTo(AuthAttemptResult.Unavailable)
    }

    @Test
    fun encryptedBlobBackendStoresReadsAndRemovesAtomicFiles() {
        val directory = Files.createTempDirectory("fcg-secure-test").toFile()
        try {
            val backend = FileEncryptedBlobBackend(directory)
            assertThat(backend.read("session")).isNull()
            val envelope = ByteArray(48) { index -> (index + 1).toByte() }
            backend.write("session", envelope)
            assertThat(backend.read("session")).isEqualTo(envelope)
            assertThat(File(directory, "session.envelope").exists()).isTrue()

            backend.write("session", byteArrayOf(9, 8, 7))
            assertThat(backend.read("session")).isEqualTo(byteArrayOf(9, 8, 7))

            backend.remove("session")
            assertThat(backend.read("session")).isNull()

            var threw = false
            try {
                backend.write("../escape", envelope)
            } catch (_: SecretStoreException) {
                threw = true
            }
            assertThat(threw).isTrue()
            assertThat(backend.read("../escape")).isNull()
            assertThat(backend.read("bad/alias")).isNull()
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun appContainerCleansOrphanedRestoreStagingFilesOnCreation() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val stagingDir = File(context.cacheDir, "fcg_restore_staging").apply { mkdirs() }
        val orphan = File(stagingDir, "fcg-restore-orphan.part").apply { writeText("orphan") }
        val unrelated = File(stagingDir, "unrelated.txt").apply { writeText("keep") }
        val container = AppContainer(
            context,
            telegramApiId = "",
            telegramApiHash = "",
        )
        try {
            assertThat(orphan.exists()).isFalse()
            assertThat(unrelated.exists()).isTrue()
        } finally {
            unrelated.delete()
            (container.gateway as? TdlibTelegramGateway)?.close()
            container.database.close()
        }
    }
}
