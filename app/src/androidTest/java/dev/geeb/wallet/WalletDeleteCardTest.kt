package dev.geeb.wallet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.geeb.wallet.data.EncryptedBlob
import dev.geeb.wallet.data.FrontCipher
import dev.geeb.wallet.data.PaymentKeyProtector
import dev.geeb.wallet.data.WalletRepository
import dev.geeb.wallet.demo.DemoCards
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardNetwork
import dev.geeb.wallet.model.NewCardInput
import dev.geeb.wallet.security.RevealSessionController
import dev.geeb.wallet.security.RevealStatusNotice
import dev.geeb.wallet.ui.theme.GeebTheme
import dev.geeb.wallet.ui.wallet.WalletScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

@RunWith(AndroidJUnit4::class)
class WalletDeleteCardTest {

    @get:Rule
    val composeRule = createComposeRule()

    private enum class DeleteAuthOutcome { CANCEL, FAIL, SUCCEED }

    @Test
    fun deleteFromRevealedOverflowMenuHandlesCancelFailureAndSuccessAcrossRestart() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storageDir = File(context.cacheDir, "delete-card-ui-${UUID.randomUUID()}")
        val frontCipher = InMemoryFrontCipher()
        val paymentProtector = InMemoryPaymentKeyProtector()
        var activeRepo = WalletRepository(storageDir, frontCipher, paymentProtector)

        val travelCard = activeRepo.saveCard(
            NewCardInput(
                label = "Travel card",
                number = "4000123456789010",
                expiryMonth = 8,
                expiryYear = 29,
                network = CardNetwork.VISA,
                colorArgb = 0xFF1E3A5FL,
                cardholderName = "Amira Hassan",
                cvv = "432",
            ),
        )
        val dailyCard = activeRepo.saveCard(
            NewCardInput(
                label = "Daily card",
                number = "5555444433332222",
                expiryMonth = 12,
                expiryYear = 28,
                network = CardNetwork.MASTERCARD,
                colorArgb = 0xFF3E5F47L,
                cardholderName = "Karim Nabil",
                cvv = "876",
            ),
        )

        var nowMs = 0L
        var cards by mutableStateOf(activeRepo.loadFronts())
        val controller = RevealSessionController(elapsedRealtimeMs = { nowMs })
        var nextDeleteOutcome = DeleteAuthOutcome.CANCEL
        var deleteAuthRequestCount = 0
        var revealAuthRequestCount = 0

        val allSecrets = arrayOf(
            "4000", "9010", "08/29", "Amira Hassan", "432",
            "5555", "2222", "12/28", "Karim Nabil", "876",
        )

        try {
            composeRule.setContent {
                GeebTheme {
                    WalletScreen(
                        ownerCards = cards,
                        demoCards = DemoCards.entries,
                        revealController = controller,
                        onRequestFlipCard = { card ->
                            revealAuthRequestCount += 1
                            val gen = controller.beginAuthentication(card.id) ?: return@WalletScreen
                            val unlocked = activeRepo.prepareRevealCipher()
                            val details = activeRepo.decryptPaymentDetails(card.id, unlocked)
                            controller.onAuthenticationSucceeded(gen, details)
                        },
                        onRequestDeleteCard = { card ->
                            deleteAuthRequestCount += 1
                            val gen = controller.beginDeleteAuthentication(card.id) ?: return@WalletScreen
                            when (nextDeleteOutcome) {
                                DeleteAuthOutcome.CANCEL -> {
                                    controller.onDeleteAuthenticationCancelled(gen)
                                }

                                DeleteAuthOutcome.FAIL -> {
                                    controller.onDeleteAuthenticationFailed(gen, RevealStatusNotice.DELETE_FAILED)
                                }

                                DeleteAuthOutcome.SUCCEED -> {
                                    if (controller.completeDeleteAuthentication(gen, card.id)) {
                                        activeRepo.deleteCard(card.id)
                                        cards = cards.filterNot { it.id == card.id }
                                        controller.closeCard()
                                    }
                                }
                            }
                        },
                    )
                }
            }

            // 1. Open and reveal first card, then open overflow menu (focus loss must not hide card).
            openAndReveal(travelCard)
            composeRule.onNodeWithTag("revealed_card_back").assertIsDisplayed()
            composeRule.onNodeWithTag("card_back_overflow_menu").assertIsDisplayed().performClick()
            composeRule.runOnIdle { controller.onWindowFocusLost() }
            composeRule.onNodeWithTag("card_back_menu_delete").assertIsDisplayed().performClick()

            // Confirmation dialog identifies only the card label and exposes no payment details.
            composeRule.onNodeWithTag("delete_card_confirmation_dialog").assertIsDisplayed()
            composeRule.onNodeWithText("Delete Travel card?").assertIsDisplayed()
            assertDialogHasNoPaymentLeak(*allSecrets)
            composeRule.assertNoPaymentLeak(*allSecrets)

            // Cancelling confirmation leaves card intact and locked.
            composeRule.onNodeWithTag("delete_card_cancel_button").performClick()
            composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()
            assertEquals(0, deleteAuthRequestCount)
            assertEquals(2, cards.size)
            composeRule.assertNoPaymentLeak(*allSecrets)

            // 2. Resume inside the 30s return window; Delete still requires fresh authentication.
            composeRule.onNodeWithTag("flip_card_button").performClick()
            composeRule.waitForIdle()
            composeRule.runOnIdle { controller.onAppBackgrounded() }
            nowMs = 5_000L
            composeRule.runOnIdle { controller.onAppResumed() }
            composeRule.onNodeWithTag("revealed_card_back").assertIsDisplayed()

            nextDeleteOutcome = DeleteAuthOutcome.CANCEL
            openOverflowAndConfirmDelete()
            assertEquals(1, deleteAuthRequestCount)
            composeRule.onNodeWithText("Card was not deleted.").assertIsDisplayed()
            composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()
            assertEquals(2, cards.size)
            composeRule.assertNoPaymentLeak(*allSecrets)

            // 3. Authentication failure leaves the card intact and locked.
            composeRule.onNodeWithTag("flip_card_button").performClick()
            composeRule.waitForIdle()
            nextDeleteOutcome = DeleteAuthOutcome.FAIL
            openOverflowAndConfirmDelete()
            assertEquals(2, deleteAuthRequestCount)
            composeRule.onNodeWithText("Verification failed. Card was not deleted.").assertIsDisplayed()
            composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()
            assertEquals(2, cards.size)
            composeRule.assertNoPaymentLeak(*allSecrets)

            // 4. Successful delete removes only Travel card, returns to stack, and survives restart.
            composeRule.onNodeWithTag("flip_card_button").performClick()
            composeRule.waitForIdle()
            nextDeleteOutcome = DeleteAuthOutcome.SUCCEED
            openOverflowAndConfirmDelete()
            assertEquals(3, deleteAuthRequestCount)
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("card_front_${travelCard.id}").assertDoesNotExist()
            composeRule.onNodeWithTag("card_front_${dailyCard.id}").assertIsDisplayed()
            composeRule.assertNoPaymentLeak(*allSecrets)
            assertEquals(listOf(dailyCard.id), cards.map { it.id })

            // Simulate process restart by recreating the repository from the same directory.
            activeRepo = WalletRepository(storageDir, frontCipher, paymentProtector)
            val restartedFronts = activeRepo.loadFronts()
            assertEquals(listOf(dailyCard), restartedFronts)
            composeRule.runOnIdle { cards = restartedFronts }
            composeRule.waitForIdle()

            // Surviving card remains clickable, unchanged, and revealable with no leak of deleted card.
            composeRule.onNodeWithTag("card_front_${dailyCard.id}").performClick()
            composeRule.onNodeWithTag("flip_card_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("5555 4444 3333 2222").assertIsDisplayed()
            composeRule.onNodeWithText("12/28").assertIsDisplayed()
            composeRule.assertNoPaymentLeak("4000", "9010", "08/29", "Amira Hassan", "432")
            assertTrue(revealAuthRequestCount >= 4)
        } finally {
            storageDir.deleteRecursively()
        }
    }

    private fun openAndReveal(card: CardFront) {
        composeRule.onNodeWithTag("card_front_${card.id}").performTouchInput {
            click(percentOffset(0.5f, 0.12f))
        }
        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.waitForIdle()
    }

    private fun openOverflowAndConfirmDelete() {
        composeRule.onNodeWithTag("card_back_overflow_menu").performClick()
        composeRule.onNodeWithTag("card_back_menu_delete").performClick()
        composeRule.onNodeWithTag("delete_card_confirm_button").performClick()
        composeRule.waitForIdle()
    }

    private fun assertDialogHasNoPaymentLeak(vararg forbiddenSubstrings: String) {
        val strings = collectSemanticsStrings(composeRule.onNode(isDialog()).fetchSemanticsNode())
        for (value in strings) {
            for (forbidden in forbiddenSubstrings) {
                assertFalse(
                    "Sensitive value '$forbidden' leaked in confirmation dialog: '$value'",
                    value.contains(forbidden),
                )
            }
        }
    }

    private class InMemoryFrontCipher(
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

    private class InMemoryPaymentKeyProtector : PaymentKeyProtector {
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
}
