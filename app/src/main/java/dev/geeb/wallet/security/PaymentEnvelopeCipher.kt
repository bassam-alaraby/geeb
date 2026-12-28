package dev.geeb.wallet.security

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
private const val AES_ALGORITHM = "AES"
private const val DEK_SIZE_BYTES = 32
private const val GCM_IV_SIZE_BYTES = 12
private const val GCM_TAG_LENGTH_BITS = 128
const val PAYMENT_ENVELOPE_VERSION = 1

/**
 * Encrypted payment record for a single card.
 * Plaintext payment details are encrypted with a fresh per-card AES-256-GCM DEK;
 * the DEK itself is wrapped by an authentication-bound Android Keystore key.
 */
data class EncryptedPaymentEnvelope(
    val version: Int = PAYMENT_ENVELOPE_VERSION,
    val wrappedDek: ByteArray,
    val iv: ByteArray,
    val ciphertext: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncryptedPaymentEnvelope) return false
        return version == other.version &&
            wrappedDek.contentEquals(other.wrappedDek) &&
            iv.contentEquals(other.iv) &&
            ciphertext.contentEquals(other.ciphertext)
    }

    override fun hashCode(): Int {
        var result = version
        result = 31 * result + wrappedDek.contentHashCode()
        result = 31 * result + iv.contentHashCode()
        result = 31 * result + ciphertext.contentHashCode()
        return result
    }

    override fun toString(): String = "EncryptedPaymentEnvelope(version=$version, redacted=true)"
}

object PaymentEnvelopeCipher {

    private val secureRandom = SecureRandom()

    fun encrypt(
        cardId: String,
        plaintext: ByteArray,
        wrapDek: (ByteArray) -> ByteArray,
    ): EncryptedPaymentEnvelope {
        val dek = ByteArray(DEK_SIZE_BYTES)
        val iv = ByteArray(GCM_IV_SIZE_BYTES)
        secureRandom.nextBytes(dek)
        secureRandom.nextBytes(iv)

        return try {
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(dek, AES_ALGORITHM),
                GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv),
            )
            cipher.updateAAD(aadBytes(cardId, PAYMENT_ENVELOPE_VERSION))
            val ciphertext = cipher.doFinal(plaintext)
            val wrappedDek = wrapDek(dek)
            EncryptedPaymentEnvelope(
                version = PAYMENT_ENVELOPE_VERSION,
                wrappedDek = wrappedDek,
                iv = iv,
                ciphertext = ciphertext,
            )
        } finally {
            dek.fill(0)
        }
    }

    fun decrypt(
        cardId: String,
        envelope: EncryptedPaymentEnvelope,
        unwrapDek: (ByteArray) -> ByteArray,
    ): ByteArray {
        require(envelope.version == PAYMENT_ENVELOPE_VERSION) {
            "Unsupported payment envelope version: ${envelope.version}"
        }
        val dek = unwrapDek(envelope.wrappedDek)
        return try {
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(dek, AES_ALGORITHM),
                GCMParameterSpec(GCM_TAG_LENGTH_BITS, envelope.iv),
            )
            cipher.updateAAD(aadBytes(cardId, envelope.version))
            cipher.doFinal(envelope.ciphertext)
        } finally {
            dek.fill(0)
        }
    }

    private fun aadBytes(cardId: String, version: Int): ByteArray =
        "geeb:payment:v$version:$cardId".toByteArray(Charsets.UTF_8)
}
