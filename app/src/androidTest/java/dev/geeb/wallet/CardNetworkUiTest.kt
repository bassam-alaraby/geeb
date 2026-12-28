package dev.geeb.wallet

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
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
import dev.geeb.wallet.model.CardFrontVisibility
import dev.geeb.wallet.model.CardNetwork
import dev.geeb.wallet.model.DEFAULT_CARD_COLOR_ARGB
import dev.geeb.wallet.security.RevealSessionController
import dev.geeb.wallet.ui.components.CardFrontView
import dev.geeb.wallet.ui.theme.GeebTheme
import dev.geeb.wallet.ui.wallet.WalletScreen
import org.junit.Assert.assertEquals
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
class CardNetworkUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun suggestsCorrectsOverridesAndPersistsNetworksWithoutExposingDigits() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storageDir = File(context.cacheDir, "card-network-ui-${UUID.randomUUID()}")
        val frontCipher = InMemoryFrontCipher()
        val paymentProtector = InMemoryPaymentKeyProtector()
        var activeRepo = WalletRepository(storageDir, frontCipher, paymentProtector)
        var cards by mutableStateOf<List<CardFront>>(emptyList())
        val controller = RevealSessionController()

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
                        onRequestFlipCard = { /* Front inspection only in this test. */ },
                    )
                }
            }

            // 1. Recognized Visa number suggested offline and saved as Visa.
            composeRule.onNodeWithTag("add_card_fab").performClick()
            composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput("Auto Visa")
            composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput("4000123456789010")
            assertPreviewNetwork(CardNetwork.VISA)
            composeRule.onNodeWithText("Suggested offline from card number").assertIsDisplayed()

            // Verify all 8 network options exist in the picker.
            composeRule.onNodeWithTag("input_card_network").performScrollTo().performClick()
            CardNetwork.entries.forEach { network ->
                composeRule.onNodeWithTag("card_network_option_${network.name}").performScrollTo().assertIsDisplayed()
            }
            Espresso.pressBack()

            composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextInput("0829")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("add_card_save").assertIsDisplayed().performClick()

            // 2. Corrected suggestion: Visa prefix manually changed to Mastercard, stays Mastercard after editing digits.
            composeRule.onNodeWithTag("add_card_fab").performClick()
            composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput("Corrected Card")
            composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput("4000123456789020")
            assertPreviewNetwork(CardNetwork.VISA)

            composeRule.onNodeWithTag("input_card_network").performScrollTo().performClick()
            composeRule.onNodeWithTag("card_network_option_${CardNetwork.MASTERCARD.name}").performScrollTo().performClick()
            assertPreviewNetwork(CardNetwork.MASTERCARD)
            composeRule.onNodeWithText("Selected manually").assertIsDisplayed()

            // Editing digits after manual override must NOT overwrite the manual selection.
            composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextClearance()
            composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput("340012345678902")
            assertPreviewNetwork(CardNetwork.MASTERCARD)

            composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextInput("0929")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("add_card_save").assertIsDisplayed().performClick()

            // 3. Manual Meeza on an unrecognized prefix.
            composeRule.onNodeWithTag("add_card_fab").performClick()
            composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput("Manual Meeza")
            composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput("9876123456789030")
            assertPreviewNetwork(CardNetwork.OTHER)

            composeRule.onNodeWithTag("input_card_network").performScrollTo().performClick()
            composeRule.onNodeWithTag("card_network_option_${CardNetwork.MEEZA.name}").performScrollTo().performClick()
            assertPreviewNetwork(CardNetwork.MEEZA)

            composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextInput("1029")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("add_card_save").assertIsDisplayed().performClick()

            // 4. Unknown network left as Other still saves cleanly.
            composeRule.onNodeWithTag("add_card_fab").performClick()
            composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput("Unknown Card")
            composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput("9999000011119040")
            assertPreviewNetwork(CardNetwork.OTHER)

            composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextInput("1129")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("add_card_save").assertIsDisplayed().performClick()

            // Simulate cold restart by recreating the repository from disk.
            activeRepo = WalletRepository(storageDir, frontCipher, paymentProtector)
            val reloaded = activeRepo.loadFronts()
            assertEquals(
                listOf(CardNetwork.VISA, CardNetwork.MASTERCARD, CardNetwork.MEEZA, CardNetwork.OTHER),
                reloaded.map { it.network },
            )
            composeRule.runOnIdle { cards = reloaded }
            composeRule.waitForIdle()

            val forbiddenDigits = arrayOf(
                "4000", "9010", "3400", "902", "9876", "9030", "9999", "9040",
                "08/29", "09/29", "10/29", "11/29",
            )
            composeRule.assertNoPaymentLeak(*forbiddenDigits)

            // Inspect each stacked and centered front and verify network description with zero digits.
            reloaded.forEachIndexed { index, card ->
                val peekY = if (index == reloaded.lastIndex) 0.5f else 0.12f
                val stackedDescription = composeRule.onNodeWithTag("card_front_${card.id}")
                    .fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.ContentDescription)
                    ?.joinToString(" ")
                    .orEmpty()
                assertTrue(
                    "Stacked front for ${card.label} should describe ${card.network.displayName}: '$stackedDescription'",
                    stackedDescription.contains(card.network.displayName),
                )

                composeRule.onNodeWithTag("card_front_${card.id}").performTouchInput {
                    click(percentOffset(0.5f, peekY))
                }
                val centeredDescription = composeRule.onNodeWithTag("centered_card_front")
                    .assertIsDisplayed()
                    .fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.ContentDescription)
                    ?.joinToString(" ")
                    .orEmpty()
                assertTrue(
                    "Centered front for ${card.label} should describe ${card.network.displayName}: '$centeredDescription'",
                    centeredDescription.contains(card.network.displayName),
                )
                composeRule.assertNoPaymentLeak(*forbiddenDigits)
                Espresso.pressBack()
                composeRule.waitForIdle()
            }
        } finally {
            storageDir.deleteRecursively()
        }
    }

    @Test
    fun allEightNetworkMarksRenderWithAccessibleNamesAndNoDigits() {
        val digitRegex = Regex("""\d""")
        composeRule.setContent {
            GeebTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    CardNetwork.entries.forEach { network ->
                        CardFrontView(
                            card = CardFront(
                                id = "net-${network.name}",
                                label = "Sample Card",
                                network = network,
                                colorArgb = DEFAULT_CARD_COLOR_ARGB,
                            ),
                            visibility = CardFrontVisibility(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("network_card_${network.name}"),
                        )
                    }
                }
            }
        }

        CardNetwork.entries.forEach { network ->
            val node = composeRule.onNodeWithTag("network_card_${network.name}")
                .performScrollTo()
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val strings = collectSemanticsStrings(node)
            assertTrue(
                "Expected ${network.displayName} in semantics for ${network.name}: $strings",
                strings.any { it.contains(network.displayName) },
            )
            strings.forEach { value ->
                assertTrue("Network card front must not contain digits: '$value'", !digitRegex.containsMatchIn(value))
            }
        }
    }

    private fun assertPreviewNetwork(expected: CardNetwork) {
        val previewDescription = composeRule.onNodeWithTag("add_card_preview")
            .performScrollTo()
            .fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
            .orEmpty()
        assertTrue(
            "Expected preview description to contain '${expected.displayName}', got '$previewDescription'",
            previewDescription.contains(expected.displayName),
        )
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
