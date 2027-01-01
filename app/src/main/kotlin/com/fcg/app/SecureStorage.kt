package com.fcg.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.fcg.core.security.AuthAttemptResult
import com.fcg.core.security.EncryptedBlobBackend
import com.fcg.core.security.KeyProvider
import com.fcg.core.security.LocalAuthProvider
import com.fcg.core.security.SecretStoreException
import com.fcg.core.security.SecretStoreFailure
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.security.Key
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

internal interface AndroidKeystoreAccess {
    fun loadExisting(alias: String): Key?
    fun generateKey(spec: KeyGenParameterSpec): SecretKey
}

private object SystemAndroidKeystoreAccess : AndroidKeystoreAccess {
    override fun loadExisting(alias: String): Key? {
        val keyStore = try {
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        } catch (e: Exception) {
            throw SecretStoreException(
                SecretStoreFailure.KEYSTORE_UNAVAILABLE,
                "Android Keystore is unavailable",
                e,
            )
        }
        return try {
            keyStore.getKey(alias, null)
        } catch (e: Exception) {
            throw SecretStoreException(
                SecretStoreFailure.KEY_LOAD_FAILED,
                "Stored secret key could not be loaded",
                e,
            )
        }
    }

    override fun generateKey(spec: KeyGenParameterSpec): SecretKey = try {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(spec)
        generator.generateKey()
    } catch (e: Exception) {
        throw SecretStoreException(
            SecretStoreFailure.KEY_CREATE_FAILED,
            "Secret key could not be created",
            e,
        )
    }

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
}

internal fun buildAndroidKeystoreKeySpec(alias: String): KeyGenParameterSpec =
    KeyGenParameterSpec.Builder(
        alias,
        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
    )
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        // Android Keystore must generate each AES-GCM IV via Cipher.getIV(); caller-supplied IVs
        // are rejected for randomized encryption keys, which is the secure default.
        .setRandomizedEncryptionRequired(true)
        .build()

/**
 * Supplies a non-exportable AES-256 key from the Android Keystore. The key never leaves the
 * keystore and is never serialized into FCG's database, files, logs or backups.
 */
class AndroidKeystoreKeyProvider internal constructor(
    private val alias: String,
    private val access: AndroidKeystoreAccess,
) : KeyProvider {
    constructor(alias: String = DEFAULT_ALIAS) : this(alias, SystemAndroidKeystoreAccess)

    @Synchronized
    override fun key(): SecretKey {
        val existing = try {
            access.loadExisting(alias)
        } catch (e: SecretStoreException) {
            throw e
        } catch (e: Exception) {
            throw SecretStoreException(
                SecretStoreFailure.KEY_LOAD_FAILED,
                "Stored secret key could not be loaded",
                e,
            )
        }
        if (existing != null) {
            if (existing !is SecretKey) {
                throw SecretStoreException(
                    SecretStoreFailure.KEY_INVALID_TYPE,
                    "Stored Android Keystore entry is not a secret key",
                )
            }
            if (!existing.algorithm.equals(KeyProperties.KEY_ALGORITHM_AES, ignoreCase = true)) {
                throw SecretStoreException(
                    SecretStoreFailure.KEY_INVALID_TYPE,
                    "Stored Android Keystore key is not an AES key",
                )
            }
            return existing
        }
        val generated = try {
            access.generateKey(buildAndroidKeystoreKeySpec(alias))
        } catch (e: SecretStoreException) {
            throw e
        } catch (e: Exception) {
            throw SecretStoreException(
                SecretStoreFailure.KEY_CREATE_FAILED,
                "Secret key could not be created",
                e,
            )
        }
        if (!generated.algorithm.equals(KeyProperties.KEY_ALGORITHM_AES, ignoreCase = true)) {
            throw SecretStoreException(
                SecretStoreFailure.KEY_INVALID_TYPE,
                "Created Android Keystore key is not an AES key",
            )
        }
        return generated
    }

    companion object {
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
        } catch (e: Exception) {
            throw SecretStoreException(
                SecretStoreFailure.STORAGE_READ_FAILED,
                "Encrypted secret could not be read",
                e,
            )
        }
    }

    override fun write(alias: String, envelope: ByteArray) {
        val file = fileFor(alias) ?: throw SecretStoreException(
            SecretStoreFailure.INVALID_ALIAS,
            "Invalid secret alias",
        )
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw SecretStoreException(
                SecretStoreFailure.STORAGE_DIRECTORY_UNAVAILABLE,
                "Secret storage directory is unavailable",
            )
        }
        val atomic = AtomicFile(file)
        var output: FileOutputStream? = null
        try {
            output = atomic.startWrite()
            output.write(envelope)
            atomic.finishWrite(output)
        } catch (e: Exception) {
            if (output != null) {
                atomic.failWrite(output)
            }
            throw SecretStoreException(
                SecretStoreFailure.STORAGE_WRITE_FAILED,
                "Encrypted secret could not be written",
                e,
            )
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
