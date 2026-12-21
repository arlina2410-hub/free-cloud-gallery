package com.fcg.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.fcg.core.security.AuthAttemptResult
import com.fcg.core.security.EncryptedBlobBackend
import com.fcg.core.security.KeyProvider
import com.fcg.core.security.LocalAuthProvider
import com.fcg.core.security.SecretStoreException
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Supplies a non-exportable AES-256 key from the Android Keystore. The key never leaves the
 * keystore and is never serialized into FCG's database, files, logs or backups.
 */
class AndroidKeystoreKeyProvider(
    private val alias: String = DEFAULT_ALIAS,
) : KeyProvider {
    @Synchronized
    override fun key(): SecretKey {
        val keyStore = try {
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        } catch (e: Exception) {
            throw SecretStoreException("Android Keystore is unavailable", e)
        }
        val existing = try {
            keyStore.getKey(alias, null)
        } catch (e: Exception) {
            throw SecretStoreException("Stored secret key could not be loaded", e)
        }
        if (existing is SecretKey) return existing
        return try {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            generator.init(spec)
            generator.generateKey()
        } catch (e: Exception) {
            throw SecretStoreException("Secret key could not be created", e)
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val DEFAULT_ALIAS = "fcg_secret_key_v1"
    }
}

/**
 * Persists only AES-GCM envelopes produced by AesGcmSecretStore. Files live in app-private storage
 * and are written atomically; this backend never sees plaintext secrets.
 */
class FileEncryptedBlobBackend(private val directory: File) : EncryptedBlobBackend {
    private val aliasPattern = Regex("^[A-Za-z0-9_.-]{1,64}$")

    override fun read(alias: String): ByteArray? {
        val file = fileFor(alias) ?: return null
        return try {
            AtomicFile(file).openRead().use { it.readBytes() }
        } catch (_: FileNotFoundException) {
            null
        }
    }

    override fun write(alias: String, envelope: ByteArray) {
        val file = fileFor(alias) ?: throw SecretStoreException("Invalid secret alias")
        if (!directory.exists() && !directory.mkdirs() && !directory.isDirectory) {
            throw SecretStoreException("Secret storage directory is unavailable")
        }
        val atomic = AtomicFile(file)
        val output = atomic.startWrite()
        try {
            output.write(envelope)
            atomic.finishWrite(output)
        } catch (e: Exception) {
            atomic.failWrite(output)
            throw SecretStoreException("Encrypted secret could not be written", e)
        }
    }

    override fun remove(alias: String) {
        val file = fileFor(alias) ?: return
        AtomicFile(file).delete()
    }

    private fun fileFor(alias: String): File? {
        if (!aliasPattern.matches(alias)) return null
        return File(directory, "$alias.envelope")
    }
}

/**
 * Fail-closed local authentication boundary for the Backup Gallery. The platform prompt
 * (BiometricPrompt / device credential) requires a host Activity owned by the future Phase 2 UI;
 * until that exists this provider never reports success, so the Backup Gallery stays locked.
 */
class FailClosedLocalAuthProvider : LocalAuthProvider {
    override suspend fun authenticate(): AuthAttemptResult = AuthAttemptResult.Unavailable
}
