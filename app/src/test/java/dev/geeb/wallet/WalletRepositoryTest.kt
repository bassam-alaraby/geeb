package dev.geeb.wallet

import dev.geeb.wallet.data.EncryptedBlob
import dev.geeb.wallet.data.FrontCipher
import dev.geeb.wallet.data.PaymentKeyProtector
import dev.geeb.wallet.data.WalletRepository
import dev.geeb.wallet.data.WalletStorageException
import dev.geeb.wallet.model.CardNetwork
import dev.geeb.wallet.model.NewCardInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

class WalletRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeFrontCipher(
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

    private class FakePaymentKeyProtector(
        private val secureAuthAvailable: Boolean = true,
        private val keyInvalidated: Boolean = false,
    ) : PaymentKeyProtector {
        private val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        var paymentAccessCount: Int = 0
            private set

        private fun oaepSpec() = OAEPParameterSpec(
            "SHA-256",
            "MGF1",
            MGF1ParameterSpec.SHA1,
            PSource.PSpecified.DEFAULT,
        )

        override fun ensureReadyForEncryption() {
            if (!secureAuthAvailable) throw WalletStorageException.SecureAuthUnavailable()
            if (keyInvalidated) throw WalletStorageException.KeyInvalidated()
        }

        override fun wrapDek(dek: ByteArray): ByteArray {
            if (!secureAuthAvailable) throw WalletStorageException.SecureAuthUnavailable()
            if (keyInvalidated) throw WalletStorageException.KeyInvalidated()
            return Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding").run {
                init(Cipher.ENCRYPT_MODE, keyPair.public, oaepSpec())
                doFinal(dek)
            }
        }

        override fun prepareDecryptCipher(): Cipher {
            paymentAccessCount += 1
            if (!secureAuthAvailable) throw WalletStorageException.SecureAuthUnavailable()
            if (keyInvalidated) throw WalletStorageException.KeyInvalidated()
            return Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding").apply {
                init(Cipher.DECRYPT_MODE, keyPair.private, oaepSpec())
            }
        }

        override fun unwrapDek(wrappedDek: ByteArray, unlockedCipher: Cipher): ByteArray {
            paymentAccessCount += 1
            return unlockedCipher.doFinal(wrappedDek)
        }
    }

    @Test
    fun startsEmptyAndPersistsMultipleCardsAcrossColdStartWithoutTouchingPaymentKeyForFronts() {
        val dir = tempFolder.newFolder("wallet")
        val frontCipher = FakeFrontCipher()
        val paymentProtector = FakePaymentKeyProtector()

        val firstSession = WalletRepository(dir, frontCipher, paymentProtector)
        assertTrue(firstSession.loadFronts().isEmpty())
        assertEquals(0, paymentProtector.paymentAccessCount)

        val savedFirst = firstSession.saveCard(
            NewCardInput(
                label = "Travel Card",
                number = "4000123456789010",
                expiryMonth = 8,
                expiryYear = 29,
                network = CardNetwork.OTHER,
                colorArgb = 0xFF1B5E3FL,
            ),
        )
        val savedSecond = firstSession.saveCard(
            NewCardInput(
                label = "Groceries",
                number = "5555444433332222",
                expiryMonth = 12,
                expiryYear = 28,
                network = CardNetwork.OTHER,
                colorArgb = 0xFF1B5E3FL,
            ),
        )

        // Files on disk must not contain plaintext card labels, numbers, or expiry.
        val allDiskBytes = dir.listFiles().orEmpty()
            .joinToString(separator = "\n") { it.readBytes().toString(Charsets.ISO_8859_1) }
        assertFalse("Front label leaked on disk", allDiskBytes.contains("Travel Card"))
        assertFalse("Card number leaked on disk", allDiskBytes.contains("4000123456789010"))
        assertFalse("Second card number leaked on disk", allDiskBytes.contains("5555444433332222"))

        // Cold start with a fresh repository instance using the same directory and keys.
        val coldRestartSession = WalletRepository(dir, frontCipher, paymentProtector)
        val loadedFronts = coldRestartSession.loadFronts()
        assertEquals(listOf(savedFirst, savedSecond), loadedFronts)
        assertEquals(
            "Loading fronts must never access the payment wrapping key",
            0,
            paymentProtector.paymentAccessCount,
        )

        // Revealing a card unlocks only that card's payment details.
        val decryptCipher = coldRestartSession.prepareRevealCipher()
        val revealedFirst = coldRestartSession.decryptPaymentDetails(savedFirst.id, decryptCipher)
        assertEquals("4000123456789010", revealedFirst.number)
        assertEquals("08/29", revealedFirst.formattedExpiry())

        val secondCipher = coldRestartSession.prepareRevealCipher()
        val revealedSecond = coldRestartSession.decryptPaymentDetails(savedSecond.id, secondCipher)
        assertEquals("5555444433332222", revealedSecond.number)
        assertEquals("12/28", revealedSecond.formattedExpiry())
    }

    @Test
    fun failsClosedWithoutWritingFilesWhenSecureAuthIsUnavailable() {
        val dir = tempFolder.newFolder("wallet-no-auth")
        val repository = WalletRepository(
            storageDir = dir,
            frontCipher = FakeFrontCipher(),
            paymentKeyProtector = FakePaymentKeyProtector(secureAuthAvailable = false),
        )

        assertThrows(WalletStorageException.SecureAuthUnavailable::class.java) {
            repository.saveCard(
                NewCardInput(
                    label = "Blocked Card",
                    number = "4000123456789010",
                    expiryMonth = 1,
                    expiryYear = 30,
                ),
            )
        }
        assertTrue("No wallet files may be created when secure auth is missing", dir.listFiles().isNullOrEmpty())
    }

    @Test
    fun failsClosedWhenFrontOrPaymentKeyIsLostOrInvalidated() {
        val dir = tempFolder.newFolder("wallet-lost-key")
        val originalFrontCipher = FakeFrontCipher()
        val originalPaymentProtector = FakePaymentKeyProtector()
        val repo = WalletRepository(dir, originalFrontCipher, originalPaymentProtector)
        val saved = repo.saveCard(
            NewCardInput(
                label = "Key Test",
                number = "4000123456789010",
                expiryMonth = 5,
                expiryYear = 31,
            ),
        )

        val wrongFrontKeyRepo = WalletRepository(dir, FakeFrontCipher(), originalPaymentProtector)
        assertThrows(WalletStorageException.KeyUnavailable::class.java) {
            wrongFrontKeyRepo.loadFronts()
        }

        val invalidatedPaymentRepo = WalletRepository(
            dir,
            originalFrontCipher,
            FakePaymentKeyProtector(keyInvalidated = true),
        )
        // Fronts are still separate, while revealing payment fails closed.
        assertEquals(listOf(saved), invalidatedPaymentRepo.loadFronts())
        assertThrows(WalletStorageException.KeyInvalidated::class.java) {
            invalidatedPaymentRepo.prepareRevealCipher()
        }
    }

    @Test
    fun rollsBackPaymentEnvelopeWhenFrontWriteFails() {
        val dir = tempFolder.newFolder("wallet-rollback")
        val failingFrontCipher = object : FrontCipher {
            override fun encrypt(plaintext: ByteArray): EncryptedBlob {
                throw WalletStorageException.KeyUnavailable()
            }

            override fun decrypt(blob: EncryptedBlob): ByteArray {
                throw WalletStorageException.KeyUnavailable()
            }
        }
        val repo = WalletRepository(dir, failingFrontCipher, FakePaymentKeyProtector())

        assertThrows(WalletStorageException.KeyUnavailable::class.java) {
            repo.saveCard(
                NewCardInput(
                    label = "Rollback Card",
                    number = "4000123456789010",
                    expiryMonth = 6,
                    expiryYear = 30,
                ),
            )
        }

        val paymentFile = dir.resolve("wallet_payments.enc")
        assertFalse(
            "Payment envelope file must not linger when front write fails on an empty wallet",
            paymentFile.exists(),
        )
    }
}
