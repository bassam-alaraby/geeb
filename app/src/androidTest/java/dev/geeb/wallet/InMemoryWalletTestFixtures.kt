package dev.geeb.wallet

import dev.geeb.wallet.data.EncryptedBlob
import dev.geeb.wallet.data.FrontCipher
import dev.geeb.wallet.data.PaymentKeyProtector
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

internal class InMemoryFrontCipher(
    private val keyBytes: ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) },
) : FrontCipher {
    override fun encrypt(plaintext: ByteArray): EncryptedBlob {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        return EncryptedBlob(iv = iv, ciphertext = cipher.doFinal(plaintext))
    }

    override fun decrypt(blob: EncryptedBlob): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, blob.iv))
        return cipher.doFinal(blob.ciphertext)
    }
}

internal class InMemoryPaymentKeyProtector : PaymentKeyProtector {
    private val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private fun oaepSpec() = OAEPParameterSpec(
        "SHA-256",
        "MGF1",
        MGF1ParameterSpec.SHA1,
        PSource.PSpecified.DEFAULT,
    )

    override fun ensureReadyForEncryption() = Unit

    override fun wrapDek(dek: ByteArray): ByteArray =
        Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding").run {
            init(Cipher.ENCRYPT_MODE, keyPair.public, oaepSpec())
            doFinal(dek)
        }

    override fun prepareDecryptCipher(): Cipher =
        Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding").apply {
            init(Cipher.DECRYPT_MODE, keyPair.private, oaepSpec())
        }

    override fun unwrapDek(wrappedDek: ByteArray, unlockedCipher: Cipher): ByteArray =
        unlockedCipher.doFinal(wrappedDek)
}
