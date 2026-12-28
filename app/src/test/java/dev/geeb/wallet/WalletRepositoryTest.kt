package dev.geeb.wallet

import dev.geeb.wallet.data.EncryptedBlob
import dev.geeb.wallet.data.FrontCipher
import dev.geeb.wallet.data.PaymentKeyProtector
import dev.geeb.wallet.data.WalletRepository
import dev.geeb.wallet.data.WalletStorageException
import dev.geeb.wallet.model.CardNetwork
import dev.geeb.wallet.model.NewCardInput
import dev.geeb.wallet.security.PaymentEnvelopeCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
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

    @Test
    fun persistsAllFourOptionalFieldCombinationsEncryptedInPaymentEnvelopeOnly() {
        val dir = tempFolder.newFolder("wallet-optional-fields")
        val frontCipher = FakeFrontCipher()
        val paymentProtector = FakePaymentKeyProtector()
        val repo = WalletRepository(dir, frontCipher, paymentProtector)

        val neither = repo.saveCard(
            NewCardInput(
                label = "Plain Card",
                number = "4000123456789001",
                expiryMonth = 1,
                expiryYear = 29,
                cardholderName = null,
                cvv = null,
            ),
        )
        val nameOnly = repo.saveCard(
            NewCardInput(
                label = "Travel Nickname",
                number = "4000123456789002",
                expiryMonth = 2,
                expiryYear = 29,
                cardholderName = "Amira Hassan",
                cvv = null,
            ),
        )
        val cvvOnly = repo.saveCard(
            NewCardInput(
                label = "Daily Nickname",
                number = "4000123456789003",
                expiryMonth = 3,
                expiryYear = 29,
                cardholderName = null,
                cvv = "007",
            ),
        )
        val both = repo.saveCard(
            NewCardInput(
                label = "Reserve Nickname",
                number = "4000123456789004",
                expiryMonth = 4,
                expiryYear = 30,
                cardholderName = "Karim Nabil",
                cvv = "0123",
            ),
        )

        val allDiskBytes = dir.listFiles().orEmpty()
            .joinToString(separator = "\n") { it.readBytes().toString(Charsets.ISO_8859_1) }
        listOf("Amira Hassan", "Karim Nabil", "007", "0123").forEach { secret ->
            assertFalse("Sensitive value '$secret' leaked as plaintext on disk", allDiskBytes.contains(secret))
        }

        // Cold restart: fronts never expose cardholderName or cvv and never touch the payment key.
        val restarted = WalletRepository(dir, frontCipher, paymentProtector)
        val loadedFronts = restarted.loadFronts()
        assertEquals(listOf(neither, nameOnly, cvvOnly, both), loadedFronts)
        assertTrue(loadedFronts.all { it.cardholderName == null })
        assertEquals(0, paymentProtector.paymentAccessCount)

        val frontFile = dir.resolve("wallet_fronts.enc").readBytes()
        val frontBlobInput = java.io.DataInputStream(java.io.ByteArrayInputStream(frontFile))
        frontBlobInput.readInt() // format version
        val ivLen = frontBlobInput.readInt()
        val iv = ByteArray(ivLen).also { frontBlobInput.readFully(it) }
        val ctLen = frontBlobInput.readInt()
        val ct = ByteArray(ctLen).also { frontBlobInput.readFully(it) }
        val decryptedFrontsText = frontCipher.decrypt(EncryptedBlob(iv, ct)).toString(Charsets.UTF_8)
        listOf("Amira Hassan", "Karim Nabil", "007", "0123").forEach { secret ->
            assertFalse(
                "Sensitive value '$secret' must not be stored in wallet_fronts.enc",
                decryptedFrontsText.contains(secret),
            )
        }

        val neitherDetails = restarted.decryptPaymentDetails(neither.id, restarted.prepareRevealCipher())
        assertNull(neitherDetails.cardholderName)
        assertNull(neitherDetails.cvv)

        val nameOnlyDetails = restarted.decryptPaymentDetails(nameOnly.id, restarted.prepareRevealCipher())
        assertEquals("Amira Hassan", nameOnlyDetails.cardholderName)
        assertNull(nameOnlyDetails.cvv)

        val cvvOnlyDetails = restarted.decryptPaymentDetails(cvvOnly.id, restarted.prepareRevealCipher())
        assertNull(cvvOnlyDetails.cardholderName)
        assertEquals("007", cvvOnlyDetails.cvv)

        val bothDetails = restarted.decryptPaymentDetails(both.id, restarted.prepareRevealCipher())
        assertEquals("Karim Nabil", bothDetails.cardholderName)
        assertEquals("0123", bothDetails.cvv)
    }

    @Test
    fun decodesLegacyV1PaymentRecordsWithNullOptionalFields() {
        val dir = tempFolder.newFolder("wallet-v1-compat")
        val frontCipher = FakeFrontCipher()
        val paymentProtector = FakePaymentKeyProtector()
        val repo = WalletRepository(dir, frontCipher, paymentProtector)

        val saved = repo.saveCard(
            NewCardInput(
                label = "Legacy Card",
                number = "4000123456789010",
                expiryMonth = 8,
                expiryYear = 29,
                cardholderName = "Should Be Replaced",
                cvv = "999",
            ),
        )

        // Overwrite wallet_payments.enc with a v1 payment record (no optional name or CVV).
        val v1Plaintext = ByteArrayOutputStream().use { baos ->
            DataOutputStream(baos).use { out ->
                out.writeInt(1) // legacy v1 payment record version
                out.writeUTF("4000123456789010")
                out.writeInt(8)
                out.writeInt(29)
            }
            baos.toByteArray()
        }
        val v1Envelope = PaymentEnvelopeCipher.encrypt(
            cardId = saved.id,
            plaintext = v1Plaintext,
            wrapDek = paymentProtector::wrapDek,
        )
        val v1FileBytes = ByteArrayOutputStream().use { baos ->
            DataOutputStream(baos).use { out ->
                out.writeInt(1) // PAYMENTS_FORMAT_VERSION
                out.writeInt(1) // count
                out.writeUTF(saved.id)
                out.writeInt(v1Envelope.version)
                out.writeInt(v1Envelope.wrappedDek.size)
                out.write(v1Envelope.wrappedDek)
                out.writeInt(v1Envelope.iv.size)
                out.write(v1Envelope.iv)
                out.writeInt(v1Envelope.ciphertext.size)
                out.write(v1Envelope.ciphertext)
            }
            baos.toByteArray()
        }
        dir.resolve("wallet_payments.enc").writeBytes(v1FileBytes)

        val restarted = WalletRepository(dir, frontCipher, paymentProtector)
        val details = restarted.decryptPaymentDetails(saved.id, restarted.prepareRevealCipher())
        assertEquals("4000123456789010", details.number)
        assertEquals(8, details.expiryMonth)
        assertEquals(29, details.expiryYear)
        assertNull(details.cardholderName)
        assertNull(details.cvv)
    }

    @Test
    fun deletesOnlyTargetCardAcrossRestartWithoutTouchingPaymentKeyOrV1Envelopes() {
        val dir = tempFolder.newFolder("wallet-delete")
        val frontCipher = FakeFrontCipher()
        val paymentProtector = FakePaymentKeyProtector()
        val repo = WalletRepository(dir, frontCipher, paymentProtector)

        val v1Card = repo.saveCard(
            NewCardInput(
                label = "Legacy Card",
                number = "4000123456789001",
                expiryMonth = 8,
                expiryYear = 29,
            ),
        )
        val v2ToDelete = repo.saveCard(
            NewCardInput(
                label = "Delete Me",
                number = "5555444433332222",
                expiryMonth = 12,
                expiryYear = 28,
                cardholderName = "Amira Hassan",
                cvv = "007",
            ),
        )

        // Replace v1Card's envelope with a legacy v1 payment record while keeping v2ToDelete intact.
        val v1Plaintext = ByteArrayOutputStream().use { baos ->
            DataOutputStream(baos).use { out ->
                out.writeInt(1)
                out.writeUTF("4000123456789001")
                out.writeInt(8)
                out.writeInt(29)
            }
            baos.toByteArray()
        }
        val v1Envelope = PaymentEnvelopeCipher.encrypt(
            cardId = v1Card.id,
            plaintext = v1Plaintext,
            wrapDek = paymentProtector::wrapDek,
        )
        val currentPayments = dir.resolve("wallet_payments.enc").readBytes()
        val parsedPayments = java.io.DataInputStream(java.io.ByteArrayInputStream(currentPayments)).use { input ->
            assertEquals(1, input.readInt()) // PAYMENTS_FORMAT_VERSION
            val count = input.readInt()
            assertEquals(2, count)
            val map = LinkedHashMap<String, dev.geeb.wallet.security.EncryptedPaymentEnvelope>()
            repeat(count) {
                val id = input.readUTF()
                val version = input.readInt()
                val wrappedDek = ByteArray(input.readInt()).also { input.readFully(it) }
                val iv = ByteArray(input.readInt()).also { input.readFully(it) }
                val ct = ByteArray(input.readInt()).also { input.readFully(it) }
                map[id] = dev.geeb.wallet.security.EncryptedPaymentEnvelope(version, wrappedDek, iv, ct)
            }
            map
        }
        parsedPayments[v1Card.id] = v1Envelope
        val mixedFileBytes = ByteArrayOutputStream().use { baos ->
            DataOutputStream(baos).use { out ->
                out.writeInt(1)
                out.writeInt(parsedPayments.size)
                for ((id, env) in parsedPayments) {
                    out.writeUTF(id)
                    out.writeInt(env.version)
                    out.writeInt(env.wrappedDek.size)
                    out.write(env.wrappedDek)
                    out.writeInt(env.iv.size)
                    out.write(env.iv)
                    out.writeInt(env.ciphertext.size)
                    out.write(env.ciphertext)
                }
            }
            baos.toByteArray()
        }
        dir.resolve("wallet_payments.enc").writeBytes(mixedFileBytes)

        assertTrue(repo.deleteCard(v2ToDelete.id))
        assertEquals(
            "Deleting a card must not touch the payment wrapping key",
            0,
            paymentProtector.paymentAccessCount,
        )
        assertFalse(repo.deleteCard("missing-card-id"))

        val restarted = WalletRepository(dir, frontCipher, paymentProtector)
        assertEquals(listOf(v1Card), restarted.loadFronts())
        assertThrows(WalletStorageException.PaymentRecordMissing::class.java) {
            restarted.decryptPaymentDetails(v2ToDelete.id, restarted.prepareRevealCipher())
        }

        val surviving = restarted.decryptPaymentDetails(v1Card.id, restarted.prepareRevealCipher())
        assertEquals("4000123456789001", surviving.number)
        assertEquals(8, surviving.expiryMonth)
        assertEquals(29, surviving.expiryYear)
        assertNull(surviving.cardholderName)
        assertNull(surviving.cvv)

        // Deleting the last remaining card leaves an empty wallet across restart.
        assertTrue(restarted.deleteCard(v1Card.id))
        assertTrue(WalletRepository(dir, frontCipher, paymentProtector).loadFronts().isEmpty())
    }

    @Test
    fun updatesExistingCardInPlaceAcrossRestartWithoutDuplicatingOrDroppingUntouchedValues() {
        val dir = tempFolder.newFolder("wallet-update")
        val frontCipher = FakeFrontCipher()
        val paymentProtector = FakePaymentKeyProtector()
        val repo = WalletRepository(dir, frontCipher, paymentProtector)

        val travel = repo.saveCard(
            NewCardInput(
                label = "Travel card",
                number = "4000123456789010",
                expiryMonth = 8,
                expiryYear = 29,
                network = CardNetwork.VISA,
                colorArgb = 0xFF1E3A5FL,
                cardholderName = "Amira Hassan",
                cvv = "432",
                tags = listOf("Travel", "Debit"),
            ),
        )
        val daily = repo.saveCard(
            NewCardInput(
                label = "Daily card",
                number = "5555444433332222",
                expiryMonth = 12,
                expiryYear = 28,
                network = CardNetwork.MASTERCARD,
                colorArgb = 0xFF3E5F47L,
                cardholderName = "Karim Nabil",
                cvv = "876",
                tags = listOf("Debit"),
            ),
        )

        val updated = repo.updateCard(
            cardId = travel.id,
            input = NewCardInput(
                label = "Renamed card",
                number = "4000123456789999",
                expiryMonth = 1,
                expiryYear = 30,
                network = CardNetwork.MEEZA,
                colorArgb = travel.colorArgb,
                cardholderName = "Updated Name",
                cvv = "007",
                tags = listOf("debit", "Prepaid"),
            ),
        )
        assertEquals(
            travel.copy(
                label = "Renamed card",
                network = CardNetwork.MEEZA,
                tags = listOf("Debit", "Prepaid"),
            ),
            updated,
        )
        assertEquals(listOf(travel.id, daily.id), repo.loadFronts().map { it.id })
        assertNull(
            repo.updateCard(
                cardId = "missing-card",
                input = NewCardInput(
                    label = "Missing",
                    number = "4000123456789010",
                    expiryMonth = 1,
                    expiryYear = 30,
                ),
            ),
        )

        val restarted = WalletRepository(dir, frontCipher, paymentProtector)
        assertEquals(listOf(updated, daily), restarted.loadFronts())

        val updatedDetails = restarted.decryptPaymentDetails(travel.id, restarted.prepareRevealCipher())
        assertEquals("4000123456789999", updatedDetails.number)
        assertEquals("01/30", updatedDetails.formattedExpiry())
        assertEquals("Updated Name", updatedDetails.cardholderName)
        assertEquals("007", updatedDetails.cvv)

        val untouchedDetails = restarted.decryptPaymentDetails(daily.id, restarted.prepareRevealCipher())
        assertEquals("5555444433332222", untouchedDetails.number)
        assertEquals("12/28", untouchedDetails.formattedExpiry())
        assertEquals("Karim Nabil", untouchedDetails.cardholderName)
        assertEquals("876", untouchedDetails.cvv)
    }

    @Test
    fun rollsBackPaymentEnvelopeWhenFrontWriteFailsDuringUpdate() {
        val dir = tempFolder.newFolder("wallet-update-rollback")
        var failNextEncrypt = false
        val delegateCipher = FakeFrontCipher()
        val flakyFrontCipher = object : FrontCipher {
            override fun encrypt(plaintext: ByteArray): EncryptedBlob {
                if (failNextEncrypt) throw WalletStorageException.KeyUnavailable()
                return delegateCipher.encrypt(plaintext)
            }

            override fun decrypt(blob: EncryptedBlob): ByteArray = delegateCipher.decrypt(blob)
        }
        val paymentProtector = FakePaymentKeyProtector()
        val repo = WalletRepository(dir, flakyFrontCipher, paymentProtector)
        val original = repo.saveCard(
            NewCardInput(
                label = "Original",
                number = "4000123456789010",
                expiryMonth = 8,
                expiryYear = 29,
                cardholderName = "Amira Hassan",
                cvv = "432",
            ),
        )

        failNextEncrypt = true
        assertThrows(WalletStorageException.KeyUnavailable::class.java) {
            repo.updateCard(
                original.id,
                NewCardInput(
                    label = "Changed",
                    number = "5555444433332222",
                    expiryMonth = 1,
                    expiryYear = 30,
                    cardholderName = "Karim Nabil",
                    cvv = "876",
                ),
            )
        }

        val restarted = WalletRepository(dir, delegateCipher, paymentProtector)
        assertEquals(listOf(original), restarted.loadFronts())
        val details = restarted.decryptPaymentDetails(original.id, restarted.prepareRevealCipher())
        assertEquals("4000123456789010", details.number)
        assertEquals("Amira Hassan", details.cardholderName)
        assertEquals("432", details.cvv)
    }

    @Test
    fun rollsBackPaymentEnvelopeWhenFrontWriteFailsDuringDelete() {
        val dir = tempFolder.newFolder("wallet-delete-rollback")
        var failNextEncrypt = false
        val delegateCipher = FakeFrontCipher()
        val flakyFrontCipher = object : FrontCipher {
            override fun encrypt(plaintext: ByteArray): EncryptedBlob {
                if (failNextEncrypt) throw WalletStorageException.KeyUnavailable()
                return delegateCipher.encrypt(plaintext)
            }

            override fun decrypt(blob: EncryptedBlob): ByteArray = delegateCipher.decrypt(blob)
        }
        val paymentProtector = FakePaymentKeyProtector()
        val repo = WalletRepository(dir, flakyFrontCipher, paymentProtector)

        val first = repo.saveCard(
            NewCardInput(
                label = "Keep One",
                number = "4000123456789001",
                expiryMonth = 8,
                expiryYear = 29,
            ),
        )
        val second = repo.saveCard(
            NewCardInput(
                label = "Keep Two",
                number = "5555444433332222",
                expiryMonth = 12,
                expiryYear = 28,
            ),
        )

        failNextEncrypt = true
        assertThrows(WalletStorageException.KeyUnavailable::class.java) {
            repo.deleteCard(first.id)
        }

        val restarted = WalletRepository(dir, delegateCipher, paymentProtector)
        assertEquals(listOf(first, second), restarted.loadFronts())
        assertEquals(
            "4000123456789001",
            restarted.decryptPaymentDetails(first.id, restarted.prepareRevealCipher()).number,
        )
        assertEquals(
            "5555444433332222",
            restarted.decryptPaymentDetails(second.id, restarted.prepareRevealCipher()).number,
        )
    }

    @Test
    fun persistsAllCardNetworksAndManualOverridesAcrossColdStart() {
        val dir = tempFolder.newFolder("wallet-networks")
        val frontCipher = FakeFrontCipher()
        val paymentProtector = FakePaymentKeyProtector()
        val repo = WalletRepository(dir, frontCipher, paymentProtector)

        val savedNetworks = CardNetwork.entries.mapIndexed { index, network ->
            repo.saveCard(
                NewCardInput(
                    label = "Card ${network.displayName}",
                    // Use a Visa prefix for every card to verify manual overrides are preserved verbatim.
                    number = "40001234567890%02d".format(index),
                    expiryMonth = 8,
                    expiryYear = 29,
                    network = network,
                ),
            )
        }

        val restarted = WalletRepository(dir, frontCipher, paymentProtector)
        val loadedFronts = restarted.loadFronts()
        assertEquals(savedNetworks, loadedFronts)
        assertEquals(CardNetwork.entries, loadedFronts.map { it.network })
        assertEquals(0, paymentProtector.paymentAccessCount)
    }

    @Test
    fun persistsSharedAndDistinctTagsReusesCanonicalCasingAndRenamesOrDeletesWithoutTouchingPaymentKey() {
        val dir = tempFolder.newFolder("wallet-tags")
        val frontCipher = FakeFrontCipher()
        val paymentProtector = FakePaymentKeyProtector()
        val repo = WalletRepository(dir, frontCipher, paymentProtector)

        val travelCard = repo.saveCard(
            NewCardInput(
                label = "Travel Visa",
                number = "4000123456789001",
                expiryMonth = 8,
                expiryYear = 29,
                network = CardNetwork.VISA,
                tags = listOf("  Debit ", "Travel", "debit"),
            ),
        )
        val prepaidCard = repo.saveCard(
            NewCardInput(
                label = "Online Meeza",
                number = "5078030000000002",
                expiryMonth = 9,
                expiryYear = 30,
                network = CardNetwork.MEEZA,
                tags = listOf("debit", "Prepaid"),
            ),
        )
        val untaggedCard = repo.saveCard(
            NewCardInput(
                label = "Untagged Card",
                number = "5555444433330003",
                expiryMonth = 10,
                expiryYear = 31,
                network = CardNetwork.MASTERCARD,
                tags = emptyList(),
            ),
        )

        assertEquals(listOf("Debit", "Travel"), travelCard.tags)
        assertEquals(listOf("Debit", "Prepaid"), prepaidCard.tags)
        assertEquals(emptyList<String>(), untaggedCard.tags)

        // Tags are stored encrypted in wallet_fronts.enc, never plaintext on disk.
        val allDiskBytes = dir.listFiles().orEmpty()
            .joinToString(separator = "\n") { it.readBytes().toString(Charsets.ISO_8859_1) }
        listOf("Debit", "Travel", "Prepaid").forEach { tag ->
            assertFalse("Tag '$tag' leaked as plaintext on disk", allDiskBytes.contains(tag))
        }

        // Duplicate and blank renames fail without altering cards.
        assertEquals(
            dev.geeb.wallet.data.RenameTagResult.InvalidName,
            repo.renameTag("Debit", "   "),
        )
        assertEquals(
            dev.geeb.wallet.data.RenameTagResult.DuplicateName,
            repo.renameTag("Debit", "travel"),
        )
        assertEquals(
            dev.geeb.wallet.data.RenameTagResult.NotFound,
            repo.renameTag("Missing", "Renamed"),
        )

        // Case-only rename is allowed and updates all linked cards.
        val caseRename = repo.renameTag("Debit", "debit")
        assertTrue(caseRename is dev.geeb.wallet.data.RenameTagResult.Renamed)
        assertEquals("debit", (caseRename as dev.geeb.wallet.data.RenameTagResult.Renamed).newName)

        // Rename shared tag across cards and verify cold-start persistence.
        val renamed = repo.renameTag("debit", "Checking")
        assertTrue(renamed is dev.geeb.wallet.data.RenameTagResult.Renamed)
        assertEquals(
            "Renaming tags must never access the auth-bound payment key",
            0,
            paymentProtector.paymentAccessCount,
        )

        val afterRename = WalletRepository(dir, frontCipher, paymentProtector).loadFronts()
        assertEquals(listOf("Checking", "Travel"), afterRename[0].tags)
        assertEquals(listOf("Checking", "Prepaid"), afterRename[1].tags)
        assertEquals(emptyList<String>(), afterRename[2].tags)

        // Delete a shared tag: only its associations disappear; all cards and other tags stay intact.
        assertFalse(repo.deleteTag("Nonexistent"))
        assertTrue(repo.deleteTag("Checking"))
        assertEquals(
            "Deleting tags must never access the auth-bound payment key",
            0,
            paymentProtector.paymentAccessCount,
        )

        val afterDelete = WalletRepository(dir, frontCipher, paymentProtector)
        val finalFronts = afterDelete.loadFronts()
        assertEquals(3, finalFronts.size)
        assertEquals(listOf("Travel"), finalFronts[0].tags)
        assertEquals(listOf("Prepaid"), finalFronts[1].tags)
        assertEquals(emptyList<String>(), finalFronts[2].tags)

        // Encrypted payment records for every card remain intact and decryptable.
        assertEquals(
            "4000123456789001",
            afterDelete.decryptPaymentDetails(travelCard.id, afterDelete.prepareRevealCipher()).number,
        )
        assertEquals(
            "5078030000000002",
            afterDelete.decryptPaymentDetails(prepaidCard.id, afterDelete.prepareRevealCipher()).number,
        )
        assertEquals(
            "5555444433330003",
            afterDelete.decryptPaymentDetails(untaggedCard.id, afterDelete.prepareRevealCipher()).number,
        )
    }

    @Test
    fun syncsAndClearsCardholderNamesOnFrontsWhilePreservingPaymentsAndV1Compatibility() {
        val dir = tempFolder.newFolder("wallet-cardholder-sync")
        val frontCipher = FakeFrontCipher()
        val paymentProtector = FakePaymentKeyProtector()
        val repo = WalletRepository(dir, frontCipher, paymentProtector)

        val namedCard = repo.saveCard(
            NewCardInput(
                label = "Travel Card",
                number = "4000123456789001",
                expiryMonth = 8,
                expiryYear = 29,
                cardholderName = "  Amira Hassan  ",
                cvv = "432",
            ),
        )
        val namelessCard = repo.saveCard(
            NewCardInput(
                label = "Plain Card",
                number = "5555444433339002",
                expiryMonth = 12,
                expiryYear = 28,
                cardholderName = null,
            ),
        )
        val v1Card = repo.saveCard(
            NewCardInput(
                label = "Legacy Card",
                number = "4111111111119003",
                expiryMonth = 5,
                expiryYear = 30,
            ),
        )

        // Replace v1Card with a v1 payment record (no optional fields).
        val v1Plaintext = ByteArrayOutputStream().use { baos ->
            DataOutputStream(baos).use { out ->
                out.writeInt(1)
                out.writeUTF("4111111111119003")
                out.writeInt(5)
                out.writeInt(30)
            }
            baos.toByteArray()
        }
        val v1Envelope = PaymentEnvelopeCipher.encrypt(
            cardId = v1Card.id,
            plaintext = v1Plaintext,
            wrapDek = paymentProtector::wrapDek,
        )
        val currentPayments = dir.resolve("wallet_payments.enc").readBytes()
        val parsedPayments = java.io.DataInputStream(java.io.ByteArrayInputStream(currentPayments)).use { input ->
            assertEquals(1, input.readInt())
            val count = input.readInt()
            val map = LinkedHashMap<String, dev.geeb.wallet.security.EncryptedPaymentEnvelope>()
            repeat(count) {
                val id = input.readUTF()
                val version = input.readInt()
                val wrappedDek = ByteArray(input.readInt()).also { input.readFully(it) }
                val iv = ByteArray(input.readInt()).also { input.readFully(it) }
                val ct = ByteArray(input.readInt()).also { input.readFully(it) }
                map[id] = dev.geeb.wallet.security.EncryptedPaymentEnvelope(version, wrappedDek, iv, ct)
            }
            map
        }
        parsedPayments[v1Card.id] = v1Envelope
        dir.resolve("wallet_payments.enc").writeBytes(
            ByteArrayOutputStream().use { baos ->
                DataOutputStream(baos).use { out ->
                    out.writeInt(1)
                    out.writeInt(parsedPayments.size)
                    for ((id, env) in parsedPayments) {
                        out.writeUTF(id)
                        out.writeInt(env.version)
                        out.writeInt(env.wrappedDek.size)
                        out.write(env.wrappedDek)
                        out.writeInt(env.iv.size)
                        out.write(env.iv)
                        out.writeInt(env.ciphertext.size)
                        out.write(env.ciphertext)
                    }
                }
                baos.toByteArray()
            },
        )

        // Default OFF leaves cardholderName null on every front.
        assertTrue(repo.loadFronts().all { it.cardholderName == null })
        assertEquals(
            "Amira Hassan",
            repo.decryptCardholderName(namedCard.id, repo.prepareRevealCipher()),
        )
        assertNull(repo.decryptCardholderName(namelessCard.id, repo.prepareRevealCipher()))
        assertNull(repo.decryptCardholderName(v1Card.id, repo.prepareRevealCipher()))

        // Sync ON using unlocked cipher populates only cards that have a saved name.
        val synced = repo.applyCardholderNamesOnFronts(
            mapOf(
                namedCard.id to "  Amira Hassan  ",
                namelessCard.id to "   ",
                v1Card.id to null,
            ),
        )
        assertEquals("Amira Hassan", synced.first { it.id == namedCard.id }.cardholderName)
        assertNull(synced.first { it.id == namelessCard.id }.cardholderName)
        assertNull(synced.first { it.id == v1Card.id }.cardholderName)

        // Persisted across cold start without touching payment key when reading fronts.
        val accessCountBeforeLoad = paymentProtector.paymentAccessCount
        val reloadedOn = WalletRepository(dir, frontCipher, paymentProtector).loadFronts()
        assertEquals("Amira Hassan", reloadedOn.first { it.id == namedCard.id }.cardholderName)
        assertNull(reloadedOn.first { it.id == namelessCard.id }.cardholderName)
        assertEquals(accessCountBeforeLoad, paymentProtector.paymentAccessCount)

        // Turning OFF clears cardholderName from wallet_fronts.enc while keeping wallet_payments.enc untouched.
        val accessCountBeforeClear = paymentProtector.paymentAccessCount
        val paymentsBeforeClear = dir.resolve("wallet_payments.enc").readBytes()
        val cleared = repo.clearCardholderNamesOnFronts()
        assertTrue(cleared.all { it.cardholderName == null })
        assertEquals(accessCountBeforeClear, paymentProtector.paymentAccessCount)
        assertTrue(paymentsBeforeClear.contentEquals(dir.resolve("wallet_payments.enc").readBytes()))

        // Encrypted front file must not retain the cardholder name once cleared.
        val frontFile = dir.resolve("wallet_fronts.enc").readBytes()
        val frontBlobInput = java.io.DataInputStream(java.io.ByteArrayInputStream(frontFile))
        frontBlobInput.readInt()
        val iv = ByteArray(frontBlobInput.readInt()).also { frontBlobInput.readFully(it) }
        val ct = ByteArray(frontBlobInput.readInt()).also { frontBlobInput.readFully(it) }
        val decryptedFrontsText = frontCipher.decrypt(EncryptedBlob(iv, ct)).toString(Charsets.UTF_8)
        assertFalse(decryptedFrontsText.contains("Amira Hassan"))

        // Authenticated back still has the preserved name.
        val detailsAfterClear = WalletRepository(dir, frontCipher, paymentProtector)
            .decryptPaymentDetails(namedCard.id, repo.prepareRevealCipher())
        assertEquals("  Amira Hassan  ", detailsAfterClear.cardholderName)
        assertEquals("432", detailsAfterClear.cvv)
    }

    @Test
    fun saveAndUpdateRespectShowCardholderNameOnFrontFlag() {
        val dir = tempFolder.newFolder("wallet-cardholder-save-update")
        val frontCipher = FakeFrontCipher()
        val paymentProtector = FakePaymentKeyProtector()
        val repo = WalletRepository(dir, frontCipher, paymentProtector)

        val savedVisible = repo.saveCard(
            NewCardInput(
                label = "Visible Name",
                number = "4000123456789001",
                expiryMonth = 8,
                expiryYear = 29,
                cardholderName = "  Karim Nabil ",
            ),
            showCardholderNameOnFront = true,
        )
        assertEquals("Karim Nabil", savedVisible.cardholderName)

        val updatedHidden = repo.updateCard(
            cardId = savedVisible.id,
            input = NewCardInput(
                label = "Visible Name",
                number = "4000123456789001",
                expiryMonth = 8,
                expiryYear = 29,
                cardholderName = "Nadia Samir",
            ),
            showCardholderNameOnFront = false,
        )
        assertNull(updatedHidden?.cardholderName)
        assertEquals(
            "Nadia Samir",
            repo.decryptPaymentDetails(savedVisible.id, repo.prepareRevealCipher()).cardholderName,
        )

        val updatedVisible = repo.updateCard(
            cardId = savedVisible.id,
            input = NewCardInput(
                label = "Visible Name",
                number = "4000123456789001",
                expiryMonth = 8,
                expiryYear = 29,
                cardholderName = "Nadia Samir",
            ),
            showCardholderNameOnFront = true,
        )
        assertEquals("Nadia Samir", updatedVisible?.cardholderName)
        assertEquals(
            "Nadia Samir",
            WalletRepository(dir, frontCipher, paymentProtector).loadFronts().single().cardholderName,
        )
    }

    @Test
    fun reordersCardsAcrossColdStartWithoutTouchingPaymentsOrDroppingV1OrV2Records() {
        val dir = tempFolder.newFolder("wallet-reorder")
        val frontCipher = FakeFrontCipher()
        val paymentProtector = FakePaymentKeyProtector()
        val repo = WalletRepository(dir, frontCipher, paymentProtector)

        val first = repo.saveCard(
            NewCardInput(
                label = "Legacy Travel",
                number = "4000123456789001",
                expiryMonth = 8,
                expiryYear = 29,
                network = CardNetwork.VISA,
                colorArgb = 0xFF1E3A5FL,
                tags = listOf("Travel", "Debit"),
            ),
        )
        val second = repo.saveCard(
            NewCardInput(
                label = "Everyday Green",
                number = "5555444433332222",
                expiryMonth = 12,
                expiryYear = 28,
                network = CardNetwork.MASTERCARD,
                colorArgb = 0xFF3E5F47L,
                cardholderName = "Amira Hassan",
                cvv = "432",
                tags = listOf("Debit"),
            ),
        )
        val third = repo.saveCard(
            NewCardInput(
                label = "Online Meeza",
                number = "5078030000000003",
                expiryMonth = 4,
                expiryYear = 30,
                network = CardNetwork.MEEZA,
                colorArgb = 0xFF6B3F46L,
                cardholderName = "Karim Nabil",
                cvv = "007",
                tags = listOf("Prepaid"),
            ),
        )

        // Downgrade first card's payment record to legacy v1 to prove reorder leaves envelopes untouched.
        val v1Plaintext = ByteArrayOutputStream().use { baos ->
            DataOutputStream(baos).use { out ->
                out.writeInt(1)
                out.writeUTF("4000123456789001")
                out.writeInt(8)
                out.writeInt(29)
            }
            baos.toByteArray()
        }
        val v1Envelope = PaymentEnvelopeCipher.encrypt(
            cardId = first.id,
            plaintext = v1Plaintext,
            wrapDek = paymentProtector::wrapDek,
        )
        val paymentsFile = dir.resolve("wallet_payments.enc")
        val currentPayments = paymentsFile.readBytes()
        val parsedPayments = java.io.DataInputStream(java.io.ByteArrayInputStream(currentPayments)).use { input ->
            assertEquals(1, input.readInt())
            val count = input.readInt()
            assertEquals(3, count)
            val map = LinkedHashMap<String, dev.geeb.wallet.security.EncryptedPaymentEnvelope>()
            repeat(count) {
                val id = input.readUTF()
                val version = input.readInt()
                val wrappedDek = ByteArray(input.readInt()).also { input.readFully(it) }
                val iv = ByteArray(input.readInt()).also { input.readFully(it) }
                val ct = ByteArray(input.readInt()).also { input.readFully(it) }
                map[id] = dev.geeb.wallet.security.EncryptedPaymentEnvelope(version, wrappedDek, iv, ct)
            }
            map
        }
        parsedPayments[first.id] = v1Envelope
        val mixedBytes = ByteArrayOutputStream().use { baos ->
            DataOutputStream(baos).use { out ->
                out.writeInt(1)
                out.writeInt(parsedPayments.size)
                for ((id, env) in parsedPayments) {
                    out.writeUTF(id)
                    out.writeInt(env.version)
                    out.writeInt(env.wrappedDek.size)
                    out.write(env.wrappedDek)
                    out.writeInt(env.iv.size)
                    out.write(env.iv)
                    out.writeInt(env.ciphertext.size)
                    out.write(env.ciphertext)
                }
            }
            baos.toByteArray()
        }
        paymentsFile.writeBytes(mixedBytes)

        val reordered = repo.reorderCards(listOf(third.id, first.id, second.id))
        assertEquals(listOf(third, first, second), reordered)
        assertEquals(
            "Reordering cards must never access the auth-bound payment key",
            0,
            paymentProtector.paymentAccessCount,
        )
        assertTrue(
            "Reordering cards must not modify wallet_payments.enc bytes",
            paymentsFile.readBytes().contentEquals(mixedBytes),
        )

        // Omitted, duplicate, or unknown IDs never drop or duplicate saved cards.
        val safePartial = repo.reorderCards(listOf("unknown-id", second.id, second.id))
        assertEquals(listOf(second, third, first), safePartial)
        assertTrue(paymentsFile.readBytes().contentEquals(mixedBytes))

        // Cold restart preserves exact order, identity, colors, tags, and matching payment backs.
        val restarted = WalletRepository(dir, frontCipher, paymentProtector)
        val loaded = restarted.loadFronts()
        assertEquals(listOf(second, third, first), loaded)
        assertEquals(0, paymentProtector.paymentAccessCount)

        val secondDetails = restarted.decryptPaymentDetails(loaded[0].id, restarted.prepareRevealCipher())
        assertEquals("5555444433332222", secondDetails.number)
        assertEquals("Amira Hassan", secondDetails.cardholderName)
        assertEquals("432", secondDetails.cvv)

        val thirdDetails = restarted.decryptPaymentDetails(loaded[1].id, restarted.prepareRevealCipher())
        assertEquals("5078030000000003", thirdDetails.number)
        assertEquals("Karim Nabil", thirdDetails.cardholderName)
        assertEquals("007", thirdDetails.cvv)

        val firstDetails = restarted.decryptPaymentDetails(loaded[2].id, restarted.prepareRevealCipher())
        assertEquals("4000123456789001", firstDetails.number)
        assertEquals(8, firstDetails.expiryMonth)
        assertEquals(29, firstDetails.expiryYear)
        assertNull(firstDetails.cardholderName)
        assertNull(firstDetails.cvv)
    }

    @Test
    fun keepsPreviousOrderWhenFrontWriteFailsDuringReorder() {
        val dir = tempFolder.newFolder("wallet-reorder-failure")
        var failNextEncrypt = false
        val delegateCipher = FakeFrontCipher()
        val flakyFrontCipher = object : FrontCipher {
            override fun encrypt(plaintext: ByteArray): EncryptedBlob {
                if (failNextEncrypt) throw WalletStorageException.KeyUnavailable()
                return delegateCipher.encrypt(plaintext)
            }

            override fun decrypt(blob: EncryptedBlob): ByteArray = delegateCipher.decrypt(blob)
        }
        val paymentProtector = FakePaymentKeyProtector()
        val repo = WalletRepository(dir, flakyFrontCipher, paymentProtector)

        val first = repo.saveCard(
            NewCardInput(
                label = "First",
                number = "4000123456789001",
                expiryMonth = 8,
                expiryYear = 29,
            ),
        )
        val second = repo.saveCard(
            NewCardInput(
                label = "Second",
                number = "5555444433332222",
                expiryMonth = 12,
                expiryYear = 28,
            ),
        )
        val paymentBytesBefore = dir.resolve("wallet_payments.enc").readBytes()

        failNextEncrypt = true
        assertThrows(WalletStorageException.KeyUnavailable::class.java) {
            repo.reorderCards(listOf(second.id, first.id))
        }

        val restarted = WalletRepository(dir, delegateCipher, paymentProtector)
        assertEquals(listOf(first, second), restarted.loadFronts())
        assertTrue(dir.resolve("wallet_payments.enc").readBytes().contentEquals(paymentBytesBefore))
    }
}
