package com.fcg.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.fcg.core.security.SecretStoreException
import com.fcg.core.security.SecretStoreFailure
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.security.Key
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SecureStorageTest {
    private class FakeKeystoreAccess : AndroidKeystoreAccess {
        var existing: Key? = null
        var generated: SecretKey = syntheticAesKey("generated")
        var loadFailure: Throwable? = null
        var generateFailure: Throwable? = null
        var generatedSpec: KeyGenParameterSpec? = null
        var loadCalls = 0
        var generateCalls = 0

        override fun loadExisting(alias: String): Key? {
            loadCalls++
            loadFailure?.let { throw it }
            return existing
        }

        override fun generateKey(spec: KeyGenParameterSpec): SecretKey {
            generateCalls++
            generatedSpec = spec
            generateFailure?.let { throw it }
            return generated
        }
    }

    @Test
    fun `keystore provider creates randomized AES-GCM key and reuses it`() {
        val access = FakeKeystoreAccess()
        val provider = AndroidKeystoreKeyProvider("fcg_test_key", access)

        val first = provider.key()
        assertThat(first).isSameInstanceAs(access.generated)
        val spec = requireNotNull(access.generatedSpec)
        assertThat(spec.keystoreAlias).isEqualTo("fcg_test_key")
        assertThat(spec.purposes)
            .isEqualTo(KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        assertThat(spec.blockModes.toList()).containsExactly(KeyProperties.BLOCK_MODE_GCM)
        assertThat(spec.encryptionPaddings.toList()).containsExactly(KeyProperties.ENCRYPTION_PADDING_NONE)
        assertThat(spec.keySize).isEqualTo(256)
        // Android Keystore must reject caller-supplied encryption IVs. The cipher therefore lets
        // the provider generate each IV and persists it in the envelope.
        assertThat(spec.isRandomizedEncryptionRequired).isTrue()
        assertThat(spec.isUserAuthenticationRequired).isFalse()

        access.existing = access.generated
        val second = provider.key()
        assertThat(second).isSameInstanceAs(access.generated)
        assertThat(access.generateCalls).isEqualTo(1)
        assertThat(access.loadCalls).isEqualTo(2)
    }

    @Test
    fun `keystore provider rejects unexpected existing entries instead of using them`() {
        val nonSecretKey = object : Key {
            override fun getAlgorithm(): String = KeyProperties.KEY_ALGORITHM_AES
            override fun getFormat(): String = "RAW"
            override fun getEncoded(): ByteArray = ByteArray(32)
        }
        val wrongKeyTypeAccess = FakeKeystoreAccess().apply { existing = nonSecretKey }
        val wrongKeyType = runCatching {
            AndroidKeystoreKeyProvider("alias", wrongKeyTypeAccess).key()
        }.exceptionOrNull() as SecretStoreException
        assertThat(wrongKeyType.failure).isEqualTo(SecretStoreFailure.KEY_INVALID_TYPE)
        assertThat(wrongKeyTypeAccess.generateCalls).isEqualTo(0)

        val wrongAlgorithmAccess = FakeKeystoreAccess().apply {
            existing = SecretKeySpec(ByteArray(32), "ChaCha20")
        }
        val wrongAlgorithm = runCatching {
            AndroidKeystoreKeyProvider("alias", wrongAlgorithmAccess).key()
        }.exceptionOrNull() as SecretStoreException
        assertThat(wrongAlgorithm.failure).isEqualTo(SecretStoreFailure.KEY_INVALID_TYPE)
        assertThat(wrongAlgorithmAccess.generateCalls).isEqualTo(0)
    }

    @Test
    fun `keystore provider classifies load and creation failures with redacted diagnostics`() {
        val loadFailure = FakeKeystoreAccess().apply {
            loadFailure = IllegalStateException(
                "keystore load failed for token=synthetic-token at /data/user/0/com.fcg.app/private",
            )
        }
        val loadError = runCatching {
            AndroidKeystoreKeyProvider("alias", loadFailure).key()
        }.exceptionOrNull() as SecretStoreException
        assertThat(loadError.failure).isEqualTo(SecretStoreFailure.KEY_LOAD_FAILED)
        assertThat(loadError.safeDiagnostic()).contains("Stored secret key could not be loaded")
        assertThat(loadError.safeDiagnostic()).contains("IllegalStateException")
        assertThat(loadError.safeDiagnostic()).doesNotContain("synthetic-token")
        assertThat(loadError.safeDiagnostic()).doesNotContain("/data/user/0")

        val generateFailure = FakeKeystoreAccess().apply {
            generateFailure = IllegalStateException(
                "keystore create failed password=synthetic-password at /data/user/0/com.fcg.app/private",
            )
        }
        val createError = runCatching {
            AndroidKeystoreKeyProvider("alias", generateFailure).key()
        }.exceptionOrNull() as SecretStoreException
        assertThat(createError.failure).isEqualTo(SecretStoreFailure.KEY_CREATE_FAILED)
        assertThat(createError.safeDiagnostic()).contains("Secret key could not be created")
        assertThat(createError.safeDiagnostic()).doesNotContain("synthetic-password")
        assertThat(createError.safeDiagnostic()).doesNotContain("/data/user/0")

        val wrongGeneratedAlgorithm = FakeKeystoreAccess().apply {
            generated = SecretKeySpec(ByteArray(32), "ChaCha20")
        }
        val generatedError = runCatching {
            AndroidKeystoreKeyProvider("alias", wrongGeneratedAlgorithm).key()
        }.exceptionOrNull() as SecretStoreException
        assertThat(generatedError.failure).isEqualTo(SecretStoreFailure.KEY_INVALID_TYPE)
    }

    @Test
    fun `file blob backend classifies unavailable directory and write failures`() {
        val tempDir = Files.createTempDirectory("fcg-secure-storage-test").toFile()
        try {
            val notADirectory = java.io.File(tempDir, "not-a-directory").apply {
                writeText("synthetic content")
            }
            val blockedStore = FileEncryptedBlobBackend(notADirectory)
            val blockedError = runCatching {
                blockedStore.write("tdlib_database_key_v1", ByteArray(64) { 1 })
            }.exceptionOrNull() as SecretStoreException
            assertThat(blockedError.failure).isEqualTo(SecretStoreFailure.STORAGE_DIRECTORY_UNAVAILABLE)
            assertThat(blockedError.safeDiagnostic()).contains("Secret storage directory is unavailable")

            val backend = FileEncryptedBlobBackend(java.io.File(tempDir, "nested/secure"))
            val envelope = ByteArray(64) { (it + 1).toByte() }
            backend.write("tdlib_database_key_v1", envelope)
            assertThat(backend.read("tdlib_database_key_v1")).isEqualTo(envelope)
            backend.remove("tdlib_database_key_v1")
            assertThat(backend.read("tdlib_database_key_v1")).isNull()
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private companion object {
        fun syntheticAesKey(label: String): SecretKey =
            SecretKeySpec(ByteArray(32) { index -> (label.length + index).toByte() }, "AES")
    }
}
