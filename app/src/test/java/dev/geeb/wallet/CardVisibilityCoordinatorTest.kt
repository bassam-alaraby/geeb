package dev.geeb.wallet

import dev.geeb.wallet.data.CardVisibilityStore
import dev.geeb.wallet.data.EncryptedBlob
import dev.geeb.wallet.data.FrontCipher
import dev.geeb.wallet.data.PaymentKeyProtector
import dev.geeb.wallet.data.WalletRepository
import dev.geeb.wallet.data.WalletStorageException
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardFrontVisibility
import dev.geeb.wallet.model.NewCardInput
import dev.geeb.wallet.security.CardAuthenticator
import dev.geeb.wallet.security.CardVisibilityCoordinator
import dev.geeb.wallet.security.DeviceAuthResult
import dev.geeb.wallet.security.RevealStatusNotice
import dev.geeb.wallet.security.VisibilityPromptText
import dev.geeb.wallet.security.VisibilityStatusNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

class CardVisibilityCoordinatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class TestFrontCipher : FrontCipher {
        private val keyBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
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

    private class TestPaymentKeyProtector(
        private val secureAuthAvailable: Boolean = true,
    ) : PaymentKeyProtector {
        private val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        var prepareDecryptCount: Int = 0

        private fun oaepSpec() = OAEPParameterSpec(
            "SHA-256",
            "MGF1",
            MGF1ParameterSpec.SHA1,
            PSource.PSpecified.DEFAULT,
        )

        override fun ensureReadyForEncryption() {
            if (!secureAuthAvailable) throw WalletStorageException.SecureAuthUnavailable()
        }

        override fun wrapDek(dek: ByteArray): ByteArray =
            Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding").run {
                init(Cipher.ENCRYPT_MODE, keyPair.public, oaepSpec())
                doFinal(dek)
            }

        override fun prepareDecryptCipher(): Cipher {
            prepareDecryptCount += 1
            if (!secureAuthAvailable) throw WalletStorageException.SecureAuthUnavailable()
            return Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding").apply {
                init(Cipher.DECRYPT_MODE, keyPair.private, oaepSpec())
            }
        }

        override fun unwrapDek(wrappedDek: ByteArray, unlockedCipher: Cipher): ByteArray =
            unlockedCipher.doFinal(wrappedDek)
    }

    private class ScriptedAuthenticator(
        private val responses: ArrayDeque<(Cipher?) -> DeviceAuthResult> = ArrayDeque(),
    ) : CardAuthenticator {
        val cryptoCalls = mutableListOf<String>()
        val nonCryptoCalls = mutableListOf<String>()

        fun enqueue(handler: (Cipher?) -> DeviceAuthResult) {
            responses.addLast(handler)
        }

        override fun authenticate(
            title: String,
            subtitle: String,
            decryptCipher: Cipher?,
            onResult: (DeviceAuthResult) -> Unit,
        ) {
            cryptoCalls += subtitle
            val next = responses.removeFirstOrNull() ?: error("No scripted auth response")
            onResult(next(decryptCipher))
        }

        override fun authenticateWithoutCrypto(
            title: String,
            subtitle: String,
            onResult: (DeviceAuthResult) -> Unit,
        ) {
            nonCryptoCalls += subtitle
            val next = responses.removeFirstOrNull() ?: error("No scripted auth response")
            onResult(next(null))
        }
    }

    private val prompts = VisibilityPromptText(
        title = "Update card visibility",
        subtitleGeneral = "Verify to apply card visibility changes",
        subtitleClearNames = "Verify to hide cardholder names on fronts",
        subtitleSyncSingleCard = "Verify to show cardholder name for %s",
        subtitleSyncCardProgress = "Verify card %d of %d to show cardholder names",
    )

    @Test
    fun retainsOldSettingsWhenAuthIsCancelledOrFailedOrUnavailable() {
        val dir = tempFolder.newFolder("vis-auth-fail")
        val repo = WalletRepository(dir, TestFrontCipher(), TestPaymentKeyProtector())
        val store = CardVisibilityStore(dir)
        val auth = ScriptedAuthenticator()
        var currentVisibility = store.load()
        var currentFronts = emptyList<CardFront>()

        val coordinator = CardVisibilityCoordinator(
            repository = repo,
            visibilityStore = store,
            isSecureAuthAvailable = { true },
            requiresPerOperationAuth = true,
            authenticator = auth,
            prompts = prompts,
            onStateApplied = { visibility, updatedFronts ->
                currentVisibility = visibility
                if (updatedFronts != null) currentFronts = updatedFronts
            },
        )

        auth.enqueue { DeviceAuthResult.Cancelled }
        var notice: VisibilityStatusNotice? = null
        coordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = currentVisibility.copy(showChip = false),
            cards = currentFronts,
            onResult = { notice = it },
        )
        assertEquals(VisibilityStatusNotice.AUTH_CANCELLED, notice)
        assertTrue(store.load().showChip)
        assertTrue(currentVisibility.showChip)

        auth.enqueue { DeviceAuthResult.Failed(RevealStatusNotice.AUTH_FAILED) }
        coordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = currentVisibility.copy(showTags = false),
            cards = currentFronts,
            onResult = { notice = it },
        )
        assertEquals(VisibilityStatusNotice.AUTH_FAILED, notice)
        assertTrue(store.load().showTags)
        assertTrue(currentVisibility.showTags)

        val unavailableCoordinator = CardVisibilityCoordinator(
            repository = repo,
            visibilityStore = store,
            isSecureAuthAvailable = { false },
            requiresPerOperationAuth = true,
            authenticator = auth,
            prompts = prompts,
            onStateApplied = { visibility, _ -> currentVisibility = visibility },
        )
        unavailableCoordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = currentVisibility.copy(showCardLabel = false),
            cards = currentFronts,
            onResult = { notice = it },
        )
        assertEquals(VisibilityStatusNotice.SECURE_AUTH_UNAVAILABLE, notice)
        assertTrue(store.load().showCardLabel)
        assertTrue(currentVisibility.showCardLabel)
    }

    @Test
    fun enablesCardholderNameOnEmptyWalletWithoutTouchingPaymentKey() {
        val dir = tempFolder.newFolder("vis-empty")
        val paymentProtector = TestPaymentKeyProtector()
        val repo = WalletRepository(dir, TestFrontCipher(), paymentProtector)
        val store = CardVisibilityStore(dir)
        val auth = ScriptedAuthenticator()
        var currentVisibility = store.load()

        val coordinator = CardVisibilityCoordinator(
            repository = repo,
            visibilityStore = store,
            isSecureAuthAvailable = { true },
            requiresPerOperationAuth = true,
            authenticator = auth,
            prompts = prompts,
            onStateApplied = { visibility, _ -> currentVisibility = visibility },
        )

        auth.enqueue { DeviceAuthResult.Succeeded(null) }
        var notice: VisibilityStatusNotice? = VisibilityStatusNotice.AUTH_FAILED
        coordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = currentVisibility.copy(showCardholderName = true),
            cards = emptyList(),
            onResult = { notice = it },
        )

        assertNull(notice)
        assertTrue(currentVisibility.showCardholderName)
        assertTrue(store.load().showCardholderName)
        assertEquals(0, paymentProtector.prepareDecryptCount)
        assertEquals(1, auth.nonCryptoCalls.size)
        assertTrue(auth.cryptoCalls.isEmpty())
    }

    @Test
    fun perOperationAuthSyncsAllCardsOrAbortsCleanlyWhenSecondCardIsCancelled() {
        val dir = tempFolder.newFolder("vis-per-op")
        val paymentProtector = TestPaymentKeyProtector()
        val repo = WalletRepository(dir, TestFrontCipher(), paymentProtector)
        val store = CardVisibilityStore(dir)
        val auth = ScriptedAuthenticator()

        val cardOne = repo.saveCard(
            NewCardInput(
                label = "Card One",
                number = "4000123456789001",
                expiryMonth = 8,
                expiryYear = 29,
                cardholderName = "Amira Hassan",
            ),
        )
        val cardTwo = repo.saveCard(
            NewCardInput(
                label = "Card Two",
                number = "5555444433339002",
                expiryMonth = 12,
                expiryYear = 28,
                cardholderName = null,
            ),
        )

        var currentVisibility = store.load()
        var currentFronts = listOf(cardOne, cardTwo)
        val coordinator = CardVisibilityCoordinator(
            repository = repo,
            visibilityStore = store,
            isSecureAuthAvailable = { true },
            requiresPerOperationAuth = true,
            authenticator = auth,
            prompts = prompts,
            onStateApplied = { visibility, updatedFronts ->
                currentVisibility = visibility
                if (updatedFronts != null) currentFronts = updatedFronts
            },
        )

        // Cancel on second card: nothing persisted and first card stays null on front.
        auth.enqueue { cipher ->
            assertNotNull(cipher)
            DeviceAuthResult.Succeeded(cipher)
        }
        auth.enqueue { DeviceAuthResult.Cancelled }
        var notice: VisibilityStatusNotice? = null
        coordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = currentVisibility.copy(showCardholderName = true),
            cards = currentFronts,
            onResult = { notice = it },
        )
        assertEquals(VisibilityStatusNotice.AUTH_CANCELLED, notice)
        assertFalse(store.load().showCardholderName)
        assertTrue(repo.loadFronts().all { it.cardholderName == null })

        // Approve both cards: syncs cardOne name and leaves cardTwo null.
        auth.enqueue { cipher -> DeviceAuthResult.Succeeded(cipher) }
        auth.enqueue { cipher -> DeviceAuthResult.Succeeded(cipher) }
        coordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = currentVisibility.copy(showCardholderName = true),
            cards = currentFronts,
            onResult = { notice = it },
        )
        assertNull(notice)
        assertTrue(store.load().showCardholderName)
        assertEquals("Amira Hassan", currentFronts.first { it.id == cardOne.id }.cardholderName)
        assertNull(currentFronts.first { it.id == cardTwo.id }.cardholderName)
        assertEquals("Amira Hassan", repo.loadFronts().first { it.id == cardOne.id }.cardholderName)

        // Turning OFF clears fronts with non-crypto prompt while preserving payment record.
        auth.enqueue { DeviceAuthResult.Succeeded(null) }
        coordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = currentVisibility.copy(showCardholderName = false),
            cards = currentFronts,
            onResult = { notice = it },
        )
        assertNull(notice)
        assertFalse(store.load().showCardholderName)
        assertTrue(repo.loadFronts().all { it.cardholderName == null })
        assertEquals(
            "Amira Hassan",
            repo.decryptPaymentDetails(cardOne.id, repo.prepareRevealCipher()).cardholderName,
        )
    }
}
