package com.fcg.core.security

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.security.AlgorithmParameters
import java.security.InvalidAlgorithmParameterException
import java.security.Key
import java.security.NoSuchAlgorithmException
import java.security.Provider
import java.security.SecureRandom
import java.security.spec.AlgorithmParameterSpec
import javax.crypto.Cipher
import javax.crypto.CipherSpi
import javax.crypto.NoSuchPaddingException
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class AndroidKeystoreCompatibilityTest {
    private val key = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")

    private fun strictProvider(): Provider =
        object : Provider("AndroidKeystoreLike", 1.0, "Test provider matching AndroidKeyStore IV rules") {
            init {
                put("Cipher.AES/GCM/NoPadding", AndroidKeystoreLikeGcmSpi::class.java.name)
            }
        }

    @Test
    fun `aes-gcm secret store encrypts without caller provided IV for randomized keystore keys`() {
        val provider = strictProvider()
        val backend = InMemoryEncryptedBlobBackend()
        val store = AesGcmSecretStore({ key }, backend) {
            Cipher.getInstance("AES/GCM/NoPadding", provider)
        }
        val plaintext = "synthetic-session-key-material".toByteArray()

        store.putSecret("tdlib_database_key_v1", plaintext)
        val firstEnvelope = backend.read("tdlib_database_key_v1")!!
        assertThat(store.getSecret("tdlib_database_key_v1")).isEqualTo(plaintext)

        // The provider/keystore must generate a new random IV on every write.
        store.putSecret("tdlib_database_key_v1", plaintext)
        val secondEnvelope = backend.read("tdlib_database_key_v1")!!
        assertThat(secondEnvelope).isNotEqualTo(firstEnvelope)
        assertThat(store.getSecret("tdlib_database_key_v1")).isEqualTo(plaintext)
    }

    @Test
    fun `strict provider rejects caller IV encryption to prove regression test models AndroidKeyStore`() {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding", strictProvider())
        val error = runCatching {
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, ByteArray(12)))
        }.exceptionOrNull()
        assertThat(error).isInstanceOf(InvalidAlgorithmParameterException::class.java)
        assertThat(error?.message).contains("Caller-provided IV not permitted")
    }
}

/**
 * Test-only CipherSpi that mirrors AndroidKeyStore's behavior for randomized encryption keys:
 * encryption initialized with caller-provided AlgorithmParameterSpec/AlgorithmParameters is
 * rejected, while provider-generated IVs (initializing without parameters) and decryption with the
 * stored IV are allowed. All cryptography is delegated to the standard SunJCE provider.
 */
class AndroidKeystoreLikeGcmSpi : CipherSpi() {
    private val delegate: Cipher = Cipher.getInstance("AES/GCM/NoPadding", "SunJCE")

    override fun engineSetMode(mode: String) {
        if (!mode.equals("GCM", ignoreCase = true)) throw NoSuchAlgorithmException("Unsupported mode: $mode")
    }

    override fun engineSetPadding(padding: String) {
        if (!padding.equals("NoPadding", ignoreCase = true)) throw NoSuchPaddingException("Unsupported padding: $padding")
    }

    override fun engineGetBlockSize(): Int = delegate.blockSize

    override fun engineGetOutputSize(inputLen: Int): Int = delegate.getOutputSize(inputLen)

    override fun engineGetIV(): ByteArray? = delegate.iv

    override fun engineGetParameters(): AlgorithmParameters? = delegate.parameters

    override fun engineInit(opmode: Int, key: Key, random: SecureRandom?) {
        delegate.init(opmode, key, random)
    }

    override fun engineInit(
        opmode: Int,
        key: Key,
        params: AlgorithmParameterSpec?,
        random: SecureRandom?,
    ) {
        if (opmode == Cipher.ENCRYPT_MODE && params != null) {
            throw InvalidAlgorithmParameterException("Caller-provided IV not permitted when encrypting")
        }
        delegate.init(opmode, key, params, random)
    }

    override fun engineInit(
        opmode: Int,
        key: Key,
        params: AlgorithmParameters?,
        random: SecureRandom?,
    ) {
        if (opmode == Cipher.ENCRYPT_MODE && params != null) {
            throw InvalidAlgorithmParameterException("Caller-provided IV not permitted when encrypting")
        }
        delegate.init(opmode, key, params, random)
    }

    override fun engineUpdate(input: ByteArray?, inputOffset: Int, inputLen: Int): ByteArray? =
        delegate.update(input, inputOffset, inputLen)

    override fun engineUpdate(
        input: ByteArray?,
        inputOffset: Int,
        inputLen: Int,
        output: ByteArray?,
        outputOffset: Int,
    ): Int = delegate.update(input, inputOffset, inputLen, output, outputOffset)

    override fun engineDoFinal(
        input: ByteArray?,
        inputOffset: Int,
        inputLen: Int,
    ): ByteArray = delegate.doFinal(input, inputOffset, inputLen)

    override fun engineDoFinal(
        input: ByteArray?,
        inputOffset: Int,
        inputLen: Int,
        output: ByteArray?,
        outputOffset: Int,
    ): Int = delegate.doFinal(input, inputOffset, inputLen, output, outputOffset)

    override fun engineUpdateAAD(aad: ByteArray?, inputOffset: Int, inputLen: Int) {
        delegate.updateAAD(aad, inputOffset, inputLen)
    }
}
