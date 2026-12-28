package dev.geeb.wallet

import dev.geeb.wallet.security.PaymentEnvelopeCipher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.spec.MGF1ParameterSpec
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

class PaymentEnvelopeCipherTest {

    private fun testKeyPair() = KeyPairGenerator.getInstance("RSA").apply {
        initialize(2048)
    }.generateKeyPair()

    private fun oaepSpec() = OAEPParameterSpec(
        "SHA-256",
        "MGF1",
        MGF1ParameterSpec.SHA1,
        PSource.PSpecified.DEFAULT,
    )

    private fun wrapWith(publicKey: java.security.PublicKey): (ByteArray) -> ByteArray = { dek ->
        Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding").run {
            init(Cipher.ENCRYPT_MODE, publicKey, oaepSpec())
            doFinal(dek)
        }
    }

    private fun unwrapWith(privateKey: java.security.PrivateKey): (ByteArray) -> ByteArray = { wrapped ->
        Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding").run {
            init(Cipher.DECRYPT_MODE, privateKey, oaepSpec())
            doFinal(wrapped)
        }
    }

    @Test
    fun encryptsAndDecryptsPaymentBytesUsingAes256GcmEnvelopeAndZeroesDek() {
        val keyPair = testKeyPair()
        val plaintext = """{"n":"4000123456789010","m":8,"y":29}""".toByteArray(Charsets.UTF_8)
        var capturedDekRef: ByteArray? = null

        val envelope = PaymentEnvelopeCipher.encrypt(
            cardId = "card-abc",
            plaintext = plaintext,
            wrapDek = { dek ->
                capturedDekRef = dek
                assertEquals("Expected 256-bit AES DEK", 32, dek.size)
                wrapWith(keyPair.public)(dek)
            },
        )

        assertEquals(1, envelope.version)
        assertEquals(12, envelope.iv.size)
        assertFalse(
            "Ciphertext must not contain plaintext card number",
            envelope.ciphertext.toString(Charsets.ISO_8859_1).contains("4000123456789010"),
        )
        assertTrue(
            "Plaintext DEK buffer must be zeroed after wrapping",
            capturedDekRef!!.all { it == 0.toByte() },
        )

        val decrypted = PaymentEnvelopeCipher.decrypt(
            cardId = "card-abc",
            envelope = envelope,
            unwrapDek = unwrapWith(keyPair.private),
        )
        assertArrayEquals(plaintext, decrypted)
    }

    @Test
    fun generatesFreshIvAndDistinctCiphertextOnEveryEncryption() {
        val keyPair = testKeyPair()
        val plaintext = """{"n":"4000123456789010","m":8,"y":29}""".toByteArray(Charsets.UTF_8)

        val first = PaymentEnvelopeCipher.encrypt("card-1", plaintext, wrapWith(keyPair.public))
        val second = PaymentEnvelopeCipher.encrypt("card-1", plaintext, wrapWith(keyPair.public))

        assertFalse(first.iv.contentEquals(second.iv))
        assertFalse(first.ciphertext.contentEquals(second.ciphertext))
        assertFalse(first.wrappedDek.contentEquals(second.wrappedDek))
    }

    @Test
    fun rejectsSwappedCardIdOrTamperedCiphertext() {
        val keyPair = testKeyPair()
        val plaintext = """{"n":"4000123456789010","m":8,"y":29}""".toByteArray(Charsets.UTF_8)
        val envelope = PaymentEnvelopeCipher.encrypt("card-1", plaintext, wrapWith(keyPair.public))

        assertThrows(GeneralSecurityException::class.java) {
            PaymentEnvelopeCipher.decrypt("card-2", envelope, unwrapWith(keyPair.private))
        }

        val tampered = envelope.copy(
            ciphertext = envelope.ciphertext.clone().apply { this[0] = (this[0].toInt() xor 0xFF).toByte() },
        )
        assertThrows(GeneralSecurityException::class.java) {
            PaymentEnvelopeCipher.decrypt("card-1", tampered, unwrapWith(keyPair.private))
        }
    }

    @Test
    fun rejectsWrongWrappingKey() {
        val encryptKeyPair = testKeyPair()
        val wrongKeyPair = testKeyPair()
        val plaintext = """{"n":"4000123456789010","m":8,"y":29}""".toByteArray(Charsets.UTF_8)
        val envelope = PaymentEnvelopeCipher.encrypt("card-1", plaintext, wrapWith(encryptKeyPair.public))

        assertThrows(GeneralSecurityException::class.java) {
            PaymentEnvelopeCipher.decrypt("card-1", envelope, unwrapWith(wrongKeyPair.private))
        }
    }
}
