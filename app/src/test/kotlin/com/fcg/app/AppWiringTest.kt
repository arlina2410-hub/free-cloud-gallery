package com.fcg.app

import androidx.test.core.app.ApplicationProvider
import com.fcg.core.model.ErrorCategory
import com.fcg.core.security.AuthAttemptResult
import com.fcg.core.security.GateState
import com.fcg.core.security.SecretStoreException
import com.fcg.core.security.UnlockResult
import com.fcg.core.telegramapi.AuthFlowState
import com.fcg.core.telegramapi.GatewayResult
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
        val container = app.container

        val status = container.gateway.authStatus()
        assertThat(status).isInstanceOf(GatewayResult.Success::class.java)
        assertThat((status as GatewayResult.Success).value.state).isEqualTo(AuthFlowState.UNAVAILABLE)

        val begin = container.gateway.beginAuthorization()
        assertThat(begin).isInstanceOf(GatewayResult.Failure::class.java)
        assertThat((begin as GatewayResult.Failure).error.category).isEqualTo(ErrorCategory.AUTH_REQUIRED)

        assertThat(container.backupGalleryAuthGate.state()).isEqualTo(GateState.LOCKED)
        val unlock = container.backupGalleryAuthGate.unlock()
        assertThat(unlock).isEqualTo(UnlockResult.ProviderUnavailable)
        assertThat(container.backupGalleryAuthGate.isUnlocked()).isFalse()
        assertThat(container.backupQueueRepository.isPaused()).isFalse()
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
        val container = AppContainer(context)
        try {
            assertThat(orphan.exists()).isFalse()
            assertThat(unrelated.exists()).isTrue()
        } finally {
            unrelated.delete()
            container.database.close()
        }
    }
}
