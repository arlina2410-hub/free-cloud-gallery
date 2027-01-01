package com.fcg.core.security

import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class SecretStoreFailure {
    INVALID_ALIAS,
    KEYSTORE_UNAVAILABLE,
    KEY_LOAD_FAILED,
    KEY_CREATE_FAILED,
    KEY_INVALID_TYPE,
    KEY_PROVIDER_FAILED,
    NON_AES_KEY,
    CIPHER_UNAVAILABLE,
    ENCRYPTION_FAILED,
    DECRYPTION_FAILED,
    ENVELOPE_TRUNCATED,
    ENVELOPE_INVALID_MAGIC,
    ENVELOPE_UNSUPPORTED_VERSION,
    ENVELOPE_INVALID_IV_LENGTH,
    STORAGE_DIRECTORY_UNAVAILABLE,
    STORAGE_READ_FAILED,
    STORAGE_WRITE_FAILED,
    STORAGE_DELETE_FAILED,
}

class SecretStoreException(
    val failure: SecretStoreFailure,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    /**
     * Safe diagnostic summary: controlled operation message plus the redacted root exception
     * class and message. Secret material is never passed to storage exceptions.
     */
    fun safeDiagnostic(): String {
        val root = rootCause()
        if (root === this) return message.orEmpty()
        val causeLabel = buildString {
            append(root.javaClass.simpleName.ifBlank { root.javaClass.name })
            val causeMessage = root.message?.trim().orEmpty()
            if (causeMessage.isNotEmpty()) {
                append(": ")
                append(Redactor.redact(causeMessage))
            }
        }
        return "${message.orEmpty()} — $causeLabel"
    }

    private fun rootCause(): Throwable {
        var current: Throwable = this
        val seen = HashSet<Throwable>()
        while (seen.add(current)) {
            val next = current.cause ?: break
            if (next === current) break
            current = next
        }
        return current
    }
}

/**
 * Supplies an AES key (typically a non-exportable Android Keystore key in production or a
 * SecretKeySpec in tests). Key material is never serialized into FCG's database or reports.
 */
fun interface KeyProvider {
    fun key(): SecretKey
}

/** Persistence boundary for encrypted envelopes only; implementations never receive plaintext. */
interface EncryptedBlobBackend {
    fun read(alias: String): ByteArray?
    fun write(alias: String, envelope: ByteArray)
    fun remove(alias: String)
}

class InMemoryEncryptedBlobBackend : EncryptedBlobBackend {
    private val blobs = ConcurrentHashMap<String, ByteArray>()
    override fun read(alias: String): ByteArray? = blobs[alias]?.copyOf()
    override fun write(alias: String, envelope: ByteArray) {
        blobs[alias] = envelope.copyOf()
    }
    override fun remove(alias: String) {
        blobs.remove(alias)
    }
}

/**
 * Encrypts secrets with AES-256-GCM using a fresh random 96-bit IV per write and authenticated
 * associated data (the alias) so ciphertext cannot be replayed under another alias. Tampered or
 * wrongly-keyed envelopes raise [SecretStoreException] instead of returning corrupted data.
 *
 * Encryption deliberately initializes the cipher without a caller-provided IV. Android Keystore
 * keys require randomized encryption by default and reject caller-provided IVs on encryption;
 * both Android Keystore and standard JCA AES/GCM providers generate a fresh IV available through
 * [Cipher.getIV], which is stored in the envelope for decryption.
 */
class AesGcmSecretStore internal constructor(
    private val keyProvider: KeyProvider,
    private val backend: EncryptedBlobBackend,
    private val cipherFactory: () -> Cipher,
) {
    constructor(
        keyProvider: KeyProvider,
        backend: EncryptedBlobBackend = InMemoryEncryptedBlobBackend(),
    ) : this(keyProvider, backend, { Cipher.getInstance(TRANSFORMATION) })

    private val aliasPattern = Regex("^[A-Za-z0-9_.-]{1,64}$")

    fun putSecret(alias: String, secret: ByteArray) {
        validateAlias(alias)
        require(secret.isNotEmpty()) { "Refusing to store an empty secret" }
        val key = validatedKey()
        val cipher = createCipher()
        val iv: ByteArray
        val ciphertext: ByteArray
        try {
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val generatedIv = cipher.iv
                ?: throw SecretStoreException(
                    SecretStoreFailure.ENCRYPTION_FAILED,
                    "Secret encryption failed: the cipher provider did not supply an IV",
                )
            if (generatedIv.size != IV_LENGTH_BYTES) {
                throw SecretStoreException(
                    SecretStoreFailure.ENCRYPTION_FAILED,
                    "Secret encryption failed: unexpected IV length",
                )
            }
            iv = generatedIv.copyOf()
            cipher.updateAAD(alias.toByteArray(Charsets.UTF_8))
            ciphertext = cipher.doFinal(secret)
        } catch (e: SecretStoreException) {
            throw e
        } catch (e: Exception) {
            throw SecretStoreException(SecretStoreFailure.ENCRYPTION_FAILED, "Secret encryption failed", e)
        }
        val envelope = ByteBuffer.allocate(MAGIC.size + 1 + 1 + iv.size + ciphertext.size)
            .put(MAGIC)
            .put(VERSION)
            .put(iv.size.toByte())
            .put(iv)
            .put(ciphertext)
            .array()
        writeEnvelope(alias, envelope)
    }

    fun getSecret(alias: String): ByteArray? {
        validateAlias(alias)
        val envelope = readEnvelope(alias) ?: return null
        return decrypt(alias, envelope)
    }

    fun hasSecret(alias: String): Boolean {
        validateAlias(alias)
        return readEnvelope(alias) != null
    }

    fun deleteSecret(alias: String) {
        validateAlias(alias)
        try {
            backend.remove(alias)
        } catch (e: SecretStoreException) {
            throw e
        } catch (e: Exception) {
            throw SecretStoreException(SecretStoreFailure.STORAGE_DELETE_FAILED, "Encrypted secret could not be deleted", e)
        }
    }

    private fun decrypt(alias: String, envelope: ByteArray): ByteArray {
        val headerLength = MAGIC.size + 2
        if (envelope.size < headerLength + IV_LENGTH_BYTES + TAG_LENGTH_BITS / 8) {
            throw SecretStoreException(SecretStoreFailure.ENVELOPE_TRUNCATED, "Stored secret envelope is truncated")
        }
        val buffer = ByteBuffer.wrap(envelope)
        val magic = ByteArray(MAGIC.size)
        buffer.get(magic)
        if (!magic.contentEquals(MAGIC)) {
            throw SecretStoreException(SecretStoreFailure.ENVELOPE_INVALID_MAGIC, "Stored secret envelope has invalid magic")
        }
        val version = buffer.get().toInt() and 0xff
        if (version != VERSION.toInt()) {
            throw SecretStoreException(SecretStoreFailure.ENVELOPE_UNSUPPORTED_VERSION, "Unsupported secret envelope version")
        }
        val ivLength = buffer.get().toInt() and 0xff
        if (ivLength != IV_LENGTH_BYTES) {
            throw SecretStoreException(SecretStoreFailure.ENVELOPE_INVALID_IV_LENGTH, "Stored secret envelope has invalid IV length")
        }
        val iv = ByteArray(ivLength)
        buffer.get(iv)
        val ciphertext = ByteArray(buffer.remaining())
        buffer.get(ciphertext)
        val key = validatedKey()
        val cipher = createCipher()
        try {
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BITS, iv))
            cipher.updateAAD(alias.toByteArray(Charsets.UTF_8))
            return cipher.doFinal(ciphertext)
        } catch (e: Exception) {
            throw SecretStoreException(SecretStoreFailure.DECRYPTION_FAILED, "Stored secret failed integrity verification", e)
        }
    }

    private fun validatedKey(): SecretKey {
        val key = try {
            keyProvider.key()
        } catch (e: SecretStoreException) {
            throw e
        } catch (e: Exception) {
            throw SecretStoreException(SecretStoreFailure.KEY_PROVIDER_FAILED, "Secret key provider failed", e)
        }
        if (!key.algorithm.equals("AES", ignoreCase = true)) {
            throw SecretStoreException(SecretStoreFailure.NON_AES_KEY, "Secret key must be an AES key")
        }
        return key
    }

    private fun createCipher(): Cipher = try {
        cipherFactory()
    } catch (e: SecretStoreException) {
        throw e
    } catch (e: Exception) {
        throw SecretStoreException(SecretStoreFailure.CIPHER_UNAVAILABLE, "AES-GCM cipher is unavailable", e)
    }

    private fun readEnvelope(alias: String): ByteArray? = try {
        backend.read(alias)
    } catch (e: SecretStoreException) {
        throw e
    } catch (e: Exception) {
        throw SecretStoreException(SecretStoreFailure.STORAGE_READ_FAILED, "Encrypted secret could not be read", e)
    }

    private fun writeEnvelope(alias: String, envelope: ByteArray) {
        try {
            backend.write(alias, envelope)
        } catch (e: SecretStoreException) {
            throw e
        } catch (e: Exception) {
            throw SecretStoreException(SecretStoreFailure.STORAGE_WRITE_FAILED, "Encrypted secret could not be written", e)
        }
    }

    private fun validateAlias(alias: String) {
        if (!aliasPattern.matches(alias)) {
            throw IllegalArgumentException("Invalid secret alias")
        }
    }

    companion object {
        private val MAGIC = byteArrayOf('F'.code.toByte(), 'C'.code.toByte(), 'G'.code.toByte(), 'S'.code.toByte())
        private const val VERSION: Byte = 1
        private const val IV_LENGTH_BYTES = 12
        private const val TAG_LENGTH_BITS = 128
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

object SecretBytes {
    /** Overwrites sensitive byte arrays after use where the caller owns the buffer. */
    fun zeroize(bytes: ByteArray) {
        bytes.fill(0)
    }
}
