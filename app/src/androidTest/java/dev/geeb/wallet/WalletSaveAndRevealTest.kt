package dev.geeb.wallet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.geeb.wallet.data.EncryptedBlob
import dev.geeb.wallet.data.FrontCipher
import dev.geeb.wallet.data.PaymentKeyProtector
import dev.geeb.wallet.data.WalletRepository
import dev.geeb.wallet.demo.DemoCards
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardPaymentDetails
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
class WalletSaveAndRevealTest {

    @get:Rule
    val composeRule = createComposeRule()

    private enum class AuthOutcome { CANCEL, FAIL, SUCCEED }

    @Test
    fun addValidateSaveInspectCancelFailRevealAndLockFlows() {
        var cards by mutableStateOf<List<CardFront>>(emptyList())
        val savedDetails = mutableMapOf<String, CardPaymentDetails>()
        val controller = RevealSessionController()
        var nextBehavior = AuthOutcome.CANCEL
        var lastFlipRequestedCardId: String? = null
        var authRequestCount = 0

        composeRule.setContent {
            GeebTheme {
                WalletScreen(
                    ownerCards = cards,
                    demoCards = DemoCards.entries,
                    revealController = controller,
                    onAddCard = { input ->
                        val id = UUID.randomUUID().toString()
                        cards = cards + CardFront(
                            id = id,
                            label = input.label,
                            network = input.network,
                            colorArgb = input.colorArgb,
                        )
                        savedDetails[id] = CardPaymentDetails(
                            cardId = id,
                            number = input.number,
                            expiryMonth = input.expiryMonth,
                            expiryYear = input.expiryYear,
                        )
                    },
                    onRequestFlipCard = { card ->
                        authRequestCount += 1
                        lastFlipRequestedCardId = card.id
                        val gen = controller.beginAuthentication(card.id) ?: return@WalletScreen
                        when (nextBehavior) {
                            AuthOutcome.CANCEL -> controller.onAuthenticationCancelled(gen)
                            AuthOutcome.FAIL -> controller.onAuthenticationFailed(gen, RevealStatusNotice.AUTH_FAILED)
                            AuthOutcome.SUCCEED -> controller.onAuthenticationSucceeded(gen, savedDetails.getValue(card.id))
                        }
                    },
                )
            }
        }

        // Start empty and open + manual entry.
        composeRule.onNodeWithText("Your wallet is empty").assertIsDisplayed()
        composeRule.onNodeWithTag("add_card_fab").performClick()

        // Submitting empty form shows validation errors without saving.
        composeRule.onNodeWithTag("add_card_save").performClick()
        composeRule.onNodeWithText("Enter a card label.").assertIsDisplayed()
        composeRule.onNodeWithText("Enter 12 to 19 digits.").assertIsDisplayed()
        composeRule.onNodeWithText("Enter a valid MM/YY date.").assertIsDisplayed()

        // Save first fictitious card.
        composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput("Travel card")
        composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput("4000123456789010")
        composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextInput("0829")
        Espresso.closeSoftKeyboard()
        composeRule.onNodeWithTag("add_card_save").assertIsDisplayed().performClick()

        // Save second fictitious card.
        composeRule.onNodeWithTag("add_card_fab").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput("Daily card")
        composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput("5555444433332222")
        composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextInput("1228")
        Espresso.closeSoftKeyboard()
        composeRule.onNodeWithTag("add_card_save").assertIsDisplayed().performClick()

        assertTrue("Expected two saved cards", cards.size == 2)
        assertNoPaymentLeak("4000", "9010", "08/29", "5555", "2222", "12/28")

        // Inspecting the centered front does NOT request authentication.
        // Tap the visible top peek strip of the first card (lower area is overlapped by the second card).
        val firstCard = cards[0]
        composeRule.onNodeWithTag("card_front_${firstCard.id}").performTouchInput {
            click(percentOffset(0.5f, 0.12f))
        }
        composeRule.onNodeWithTag("centered_card_front").assertIsDisplayed()
        composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()
        assertTrue("Inspecting card front must not trigger auth", authRequestCount == 0)

        val frontBounds = composeRule.onNodeWithTag("centered_card_front").getUnclippedBoundsInRoot()
        val flipBounds = composeRule.onNodeWithTag("flip_card_button").getUnclippedBoundsInRoot()
        assertTrue("Flip Card button must be placed below centered front", flipBounds.top >= frontBounds.bottom)
        assertNoPaymentLeak("4000", "9010", "08/29", "5555", "2222", "12/28")

        // Cancelling auth leaves front locked with no partial values.
        nextBehavior = AuthOutcome.CANCEL
        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.waitForIdle()
        assertEquals(firstCard.id, lastFlipRequestedCardId)
        composeRule.onNodeWithText("Card stayed locked.").assertIsDisplayed()
        assertNoPaymentLeak("4000", "9010", "08/29", "5555", "2222", "12/28")

        // Failing auth leaves front locked with no partial values.
        nextBehavior = AuthOutcome.FAIL
        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Unlock failed. Card stayed locked.").assertIsDisplayed()
        assertNoPaymentLeak("4000", "9010", "08/29", "5555", "2222", "12/28")

        // Successful auth reveals ONLY the selected card's details after passing halfway in flip animation.
        composeRule.mainClock.autoAdvance = false
        nextBehavior = AuthOutcome.SUCCEED
        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(80L)
        assertNoPaymentLeak("4000", "9010", "08/29", "5555", "2222", "12/28")

        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.mainClock.autoAdvance = true
        composeRule.onNodeWithTag("revealed_card_back").assertIsDisplayed()
        composeRule.onNodeWithText("4000 1234 5678 9010").assertIsDisplayed()
        composeRule.onNodeWithText("08/29").assertIsDisplayed()
        assertNoPaymentLeak("5555", "2222", "12/28")

        // Leaving app / backgrounding immediately hides details and locks back to front.
        composeRule.runOnIdle { controller.onAppBackgrounded() }
        composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()
        assertNoPaymentLeak("4000", "9010", "08/29", "5555", "2222", "12/28")
    }

    @Test
    fun savesAndRevealsAllFourOptionalFieldCombinationsAcrossRepositoryRestart() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storageDir = File(context.cacheDir, "optional-fields-ui-${UUID.randomUUID()}")
        val frontCipher = InMemoryFrontCipher()
        val paymentProtector = InMemoryPaymentKeyProtector()
        var activeRepo = WalletRepository(storageDir, frontCipher, paymentProtector)
        var cards by mutableStateOf<List<CardFront>>(emptyList())
        val controller = RevealSessionController()
        var nextBehavior = AuthOutcome.SUCCEED

        try {
            composeRule.setContent {
                GeebTheme {
                    WalletScreen(
                        ownerCards = cards,
                        demoCards = DemoCards.entries,
                        revealController = controller,
                        onAddCard = { input ->
                            activeRepo.saveCard(input)
                            cards = activeRepo.loadFronts()
                        },
                        onRequestFlipCard = { card ->
                            val gen = controller.beginAuthentication(card.id) ?: return@WalletScreen
                            when (nextBehavior) {
                                AuthOutcome.CANCEL -> controller.onAuthenticationCancelled(gen)
                                AuthOutcome.FAIL -> controller.onAuthenticationFailed(gen, RevealStatusNotice.AUTH_FAILED)
                                AuthOutcome.SUCCEED -> {
                                    val unlocked = activeRepo.prepareRevealCipher()
                                    val details = activeRepo.decryptPaymentDetails(card.id, unlocked)
                                    controller.onAuthenticationSucceeded(gen, details)
                                }
                            }
                        },
                    )
                }
            }

            // Invalid CVV fails validation and does not save.
            composeRule.onNodeWithTag("add_card_fab").performClick()
            composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput("Invalid CVV")
            composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput("4000123456789000")
            composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextInput("0129")
            composeRule.onNodeWithTag("input_card_cvv").performScrollTo().performTextInput("12")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("add_card_save").assertIsDisplayed().performClick()
            composeRule.onNodeWithText("Enter 3 or 4 digits, or leave blank.").assertIsDisplayed()
            assertTrue(cards.isEmpty())

            // Close and reopen to confirm ephemeral fields reset cleanly.
            composeRule.onNodeWithTag("add_card_cancel").performClick()

            data class Fixture(
                val label: String,
                val number: String,
                val formattedNumber: String,
                val expiryInput: String,
                val formattedExpiry: String,
                val cardholderName: String?,
                val cvv: String?,
            )

            val fixtures = listOf(
                Fixture("Plain Card", "4000123456789001", "4000 1234 5678 9001", "0129", "01/29", null, null),
                Fixture("Travel Nickname", "4000123456789002", "4000 1234 5678 9002", "0229", "02/29", "Amira Hassan", null),
                Fixture("Daily Nickname", "4000123456789003", "4000 1234 5678 9003", "0329", "03/29", null, "007"),
                Fixture("Reserve Nickname", "4000123456789004", "4000 1234 5678 9004", "0430", "04/30", "Karim Nabil", "0123"),
            )

            fixtures.forEach { fixture ->
                composeRule.onNodeWithTag("add_card_fab").performClick()
                composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput(fixture.label)
                composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput(fixture.number)
                composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextInput(fixture.expiryInput)
                if (fixture.cardholderName != null) {
                    composeRule.onNodeWithTag("input_cardholder_name").performScrollTo()
                        .performTextInput(fixture.cardholderName)
                }
                if (fixture.cvv != null) {
                    composeRule.onNodeWithTag("input_card_cvv").performScrollTo()
                        .performTextInput(fixture.cvv)
                }
                Espresso.closeSoftKeyboard()

                // Live front preview never exposes optional cardholder name or CVV.
                val previewStrings = collectSemanticsStrings(
                    composeRule.onNodeWithTag("add_card_preview").fetchSemanticsNode(),
                )
                fixture.cardholderName?.let { name ->
                    assertTrue(previewStrings.none { it.contains(name) })
                }
                fixture.cvv?.let { code ->
                    assertTrue(previewStrings.none { it.contains(code) })
                }

                composeRule.onNodeWithTag("add_card_save").assertIsDisplayed().performClick()
            }

            // Reopening Add Card shows cleared optional fields after save.
            composeRule.onNodeWithTag("add_card_fab").performClick()
            assertEquals(
                "",
                composeRule.onNodeWithTag("input_cardholder_name").performScrollTo()
                    .fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty(),
            )
            assertEquals(
                "",
                composeRule.onNodeWithTag("input_card_cvv").performScrollTo()
                    .fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty(),
            )
            composeRule.onNodeWithTag("add_card_cancel").performClick()

            // Simulate process restart by recreating WalletRepository on the same directory.
            activeRepo = WalletRepository(storageDir, frontCipher, paymentProtector)
            val restartedFronts = activeRepo.loadFronts()
            assertEquals(4, restartedFronts.size)
            assertTrue(restartedFronts.all { it.cardholderName == null })
            composeRule.runOnIdle { cards = restartedFronts }
            composeRule.waitForIdle()

            val allSecrets = arrayOf(
                "9001", "9002", "9003", "9004",
                "01/29", "02/29", "03/29", "04/30",
                "Amira Hassan", "Karim Nabil", "007", "0123",
            )
            assertNoPaymentLeak(*allSecrets)

            fixtures.forEachIndexed { index, fixture ->
                val card = restartedFronts[index]
                val peekOffsetY = if (index == fixtures.lastIndex) 0.5f else 0.12f
                composeRule.onNodeWithTag("card_front_${card.id}").performTouchInput {
                    click(percentOffset(0.5f, peekOffsetY))
                }
                composeRule.onNodeWithTag("centered_card_front").assertIsDisplayed()
                assertNoPaymentLeak(*allSecrets)

                // Cancellation and failure keep optional fields hidden.
                nextBehavior = AuthOutcome.CANCEL
                composeRule.onNodeWithTag("flip_card_button").performClick()
                composeRule.waitForIdle()
                assertNoPaymentLeak(*allSecrets)

                nextBehavior = AuthOutcome.FAIL
                composeRule.onNodeWithTag("flip_card_button").performClick()
                composeRule.waitForIdle()
                assertNoPaymentLeak(*allSecrets)

                // Pre-halfway flip frames never expose CVV or hidden cardholder name.
                composeRule.mainClock.autoAdvance = false
                nextBehavior = AuthOutcome.SUCCEED
                composeRule.onNodeWithTag("flip_card_button").performClick()
                composeRule.mainClock.advanceTimeByFrame()
                composeRule.mainClock.advanceTimeBy(80L)
                assertNoPaymentLeak(*allSecrets)

                composeRule.mainClock.advanceTimeBy(400L)
                composeRule.mainClock.autoAdvance = true

                val backNode = composeRule.onNodeWithTag("revealed_card_back")
                backNode.assertIsDisplayed()
                composeRule.onNodeWithText(fixture.formattedNumber).assertIsDisplayed()
                composeRule.onNodeWithText(fixture.formattedExpiry).assertIsDisplayed()

                val backDescription = backNode.fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.ContentDescription)
                    ?.joinToString(" ")
                    .orEmpty()
                assertTrue(backDescription.contains(fixture.formattedNumber))
                assertTrue(backDescription.contains(fixture.formattedExpiry))

                if (fixture.cardholderName != null) {
                    composeRule.onNodeWithTag("card_back_cardholder_name", useUnmergedTree = true).assertIsDisplayed()
                    composeRule.onNodeWithText(fixture.cardholderName, useUnmergedTree = true).assertIsDisplayed()
                    composeRule.onNodeWithText("Cardholder", useUnmergedTree = true).assertIsDisplayed()
                    assertTrue(backDescription.contains(fixture.cardholderName))
                } else {
                    composeRule.onNodeWithTag("card_back_cardholder_name", useUnmergedTree = true).assertDoesNotExist()
                    composeRule.onNodeWithText("Cardholder", useUnmergedTree = true).assertDoesNotExist()
                    assertFalse(backDescription.contains("Cardholder"))
                }

                if (fixture.cvv != null) {
                    composeRule.onNodeWithTag("card_back_cvv", useUnmergedTree = true).assertIsDisplayed()
                    composeRule.onNodeWithText(fixture.cvv, useUnmergedTree = true).assertIsDisplayed()
                    composeRule.onNodeWithText("CVV", useUnmergedTree = true).assertIsDisplayed()
                    assertTrue(backDescription.contains(fixture.cvv))
                } else {
                    composeRule.onNodeWithTag("card_back_cvv", useUnmergedTree = true).assertDoesNotExist()
                    composeRule.onNodeWithText("CVV", useUnmergedTree = true).assertDoesNotExist()
                    assertFalse(backDescription.contains("CVV"))
                }

                // Lock / background immediately hides all optional fields.
                composeRule.runOnIdle { controller.onAppBackgrounded() }
                composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()
                assertNoPaymentLeak(*allSecrets)

                // Return to stack and reopen card front to confirm locked state persists.
                Espresso.pressBack()
                composeRule.waitForIdle()
                assertNoPaymentLeak(*allSecrets)

                composeRule.onNodeWithTag("card_front_${card.id}").performTouchInput {
                    click(percentOffset(0.5f, peekOffsetY))
                }
                composeRule.onNodeWithTag("centered_card_front").assertIsDisplayed()
                assertNoPaymentLeak(*allSecrets)
                Espresso.pressBack()
                composeRule.waitForIdle()
            }
        } finally {
            storageDir.deleteRecursively()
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

    private fun assertNoPaymentLeak(vararg forbiddenSubstrings: String) {
        val strings = collectSemanticsStrings(composeRule.onRoot().fetchSemanticsNode())
        for (value in strings) {
            for (forbidden in forbiddenSubstrings) {
                assertFalse(
                    "Sensitive value '$forbidden' leaked in semantics: '$value'",
                    value.contains(forbidden),
                )
            }
        }
    }

    private fun collectSemanticsStrings(root: SemanticsNode): List<String> {
        val results = mutableListOf<String>()
        root.config.getOrNull(SemanticsProperties.Text)?.forEach { results += it.text }
        root.config.getOrNull(SemanticsProperties.ContentDescription)?.forEach { results += it }
        root.config.getOrNull(SemanticsProperties.StateDescription)?.let { results += it }
        root.children.forEach { results += collectSemanticsStrings(it) }
        return results
    }
}
