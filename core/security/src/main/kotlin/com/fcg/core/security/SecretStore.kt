package com.fcg.core.security

import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecretStoreException(message: String, cause: Throwable? = null) : Exception(message, cause)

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
 */
class AesGcmSecretStore(
    private val keyProvider: KeyProvider,
    private val backend: EncryptedBlobBackend = InMemoryEncryptedBlobBackend(),
    private val secureRandom: SecureRandom = SecureRandom(),
) {
    private val aliasPattern = Regex("^[A-Za-z0-9_.-]{1,64}$")

    fun putSecret(alias: String, secret: ByteArray) {
        validateAlias(alias)
        require(secret.isNotEmpty()) { "Refusing to store an empty secret" }
        val key = validatedKey()
        val iv = ByteArray(IV_LENGTH_BYTES)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BITS, iv))
        cipher.updateAAD(alias.toByteArray(Charsets.UTF_8))
        val ciphertext = try {
            cipher.doFinal(secret)
        } catch (e: Exception) {
            throw SecretStoreException("Secret encryption failed", e)
        }
        val envelope = ByteBuffer.allocate(MAGIC.size + 1 + 1 + IV_LENGTH_BYTES + ciphertext.size)
            .put(MAGIC)
            .put(VERSION)
            .put(IV_LENGTH_BYTES.toByte())
            .put(iv)
            .put(ciphertext)
            .array()
        backend.write(alias, envelope)
    }

    fun getSecret(alias: String): ByteArray? {
        validateAlias(alias)
        val envelope = backend.read(alias) ?: return null
        return decrypt(alias, envelope)
    }

    fun hasSecret(alias: String): Boolean {
        validateAlias(alias)
        return backend.read(alias) != null
    }

    fun deleteSecret(alias: String) {
        validateAlias(alias)
        backend.remove(alias)
    }

    private fun decrypt(alias: String, envelope: ByteArray): ByteArray {
        val headerLength = MAGIC.size + 2
        if (envelope.size < headerLength + IV_LENGTH_BYTES + TAG_LENGTH_BITS / 8) {
            throw SecretStoreException("Stored secret envelope is truncated")
        }
        val buffer = ByteBuffer.wrap(envelope)
        val magic = ByteArray(MAGIC.size)
        buffer.get(magic)
        if (!magic.contentEquals(MAGIC)) throw SecretStoreException("Stored secret envelope has invalid magic")
        val version = buffer.get().toInt() and 0xff
        if (version != VERSION.toInt()) throw SecretStoreException("Unsupported secret envelope version")
        val ivLength = buffer.get().toInt() and 0xff
        if (ivLength != IV_LENGTH_BYTES) throw SecretStoreException("Stored secret envelope has invalid IV length")
        val iv = ByteArray(ivLength)
        buffer.get(iv)
        val ciphertext = ByteArray(buffer.remaining())
        buffer.get(ciphertext)
        val key = validatedKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        try {
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BITS, iv))
            cipher.updateAAD(alias.toByteArray(Charsets.UTF_8))
            return cipher.doFinal(ciphertext)
        } catch (e: Exception) {
            throw SecretStoreException("Stored secret failed integrity verification", e)
        }
    }

    private fun validatedKey(): SecretKey {
        val key = try {
            keyProvider.key()
        } catch (e: Exception) {
            throw SecretStoreException("Secret key provider failed", e)
        }
        if (!key.algorithm.equals("AES", ignoreCase = true)) {
            throw SecretStoreException("Secret key must be an AES key")
        }
        return key
    }

    private fun validateAlias(alias: String) {
        require(aliasPattern.matches(alias)) { "Invalid secret alias" }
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
