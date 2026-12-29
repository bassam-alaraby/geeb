package dev.geeb.wallet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import dev.geeb.wallet.data.WalletRepository
import dev.geeb.wallet.demo.DemoCards
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardNetwork
import dev.geeb.wallet.model.NewCardInput
import dev.geeb.wallet.security.RevealSessionController
import dev.geeb.wallet.ui.theme.GeebTheme
import dev.geeb.wallet.ui.wallet.WalletScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.YearMonth
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WalletEditCardTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun editsFromRevealedOverflowMenuWithPrefilledFormValidationCancelAndRestartPersistence() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storageDir = File(context.cacheDir, "edit-card-ui-${UUID.randomUUID()}")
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
                tags = listOf("Travel", "Debit"),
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
                tags = listOf("Debit"),
            ),
        )
        val initialFronts = activeRepo.loadFronts()
        var cards by mutableStateOf(initialFronts)
        val controller = RevealSessionController()

        try {
            composeRule.setContent {
                GeebTheme {
                    WalletScreen(
                        ownerCards = cards,
                        demoCards = DemoCards.entries,
                        revealController = controller,
                        onRequestFlipCard = { card ->
                            val gen = controller.beginAuthentication(card.id) ?: return@WalletScreen
                            val unlocked = activeRepo.prepareRevealCipher()
                            val details = activeRepo.decryptPaymentDetails(card.id, unlocked)
                            controller.onAuthenticationSucceeded(gen, details)
                        },
                        onUpdateCard = { cardId, input ->
                            val updated = activeRepo.updateCard(cardId, input)
                                ?: error("Missing card during edit")
                            cards = cards.map { card -> if (card.id == updated.id) updated else card }
                        },
                    )
                }
            }

            // Open and reveal the first card, then open Edit from the overflow menu.
            openAndReveal(travelCard)
            composeRule.onNodeWithTag("card_back_overflow_menu").assertIsDisplayed().performClick()
            composeRule.onNodeWithTag("card_back_menu_edit").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Edit card").assertIsDisplayed()

            // Saved values are prefilled and sensitive values never appear on the preview front.
            assertEquals("Travel card", editableText("input_card_label"))
            assertEquals("4000 1234 5678 9010", editableText("input_card_number"))
            assertEquals("08/29", editableText("input_card_expiry"))
            assertEquals("Amira Hassan", editableText("input_cardholder_name"))
            assertEquals("432", editableText("input_card_cvv"))
            assertEquals("Visa", editableText("input_card_network"))
            val previewStrings = collectSemanticsStrings(
                composeRule.onNodeWithTag("add_card_preview").fetchSemanticsNode(),
            )
            listOf("4000", "9010", "0829", "Amira Hassan", "432").forEach { secret ->
                assertTrue(
                    "Sensitive value '$secret' leaked in edit preview",
                    previewStrings.none { it.contains(secret) },
                )
            }

            // Cancelling leaves the saved card and its payment details untouched.
            composeRule.onNodeWithTag("add_card_cancel").performClick()
            composeRule.waitForIdle()
            assertEquals(initialFronts, cards)
            assertEquals(initialFronts, activeRepo.loadFronts())

            // A populated editor cannot reopen via the card-back return window.
            openAndReveal(travelCard)
            openEditorFromOverflow()
            composeRule.runOnIdle {
                controller.onAppBackgrounded()
                controller.onAppResumed()
            }
            composeRule.onNodeWithTag("input_card_number").assertDoesNotExist()
            composeRule.onNodeWithTag("input_card_cvv").assertDoesNotExist()
            composeRule.onNodeWithTag("card_front_${travelCard.id}").assertIsDisplayed()

            // Required fields are still enforced when editing.
            openAndReveal(travelCard)
            openEditorFromOverflow()
            composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextClearance()
            composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextClearance()
            composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextClearance()
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("add_card_save").performClick()
            composeRule.onNodeWithText("Enter a card label.").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("Enter 12 to 19 digits.").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("Enter a valid MM/YY date.").performScrollTo().assertIsDisplayed()
            assertEquals(initialFronts, cards)
            composeRule.onNodeWithTag("add_card_cancel").performClick()
            composeRule.waitForIdle()
            assertEquals(initialFronts, activeRepo.loadFronts())

            // Editing the number refreshes the same offline network suggestion as entry.
            openAndReveal(travelCard)
            openEditorFromOverflow()
            composeRule.onNodeWithTag("input_card_number").performScrollTo()
                .performTextClearance()
            composeRule.onNodeWithTag("input_card_number").performTextInput("5555444433332222")
            assertEquals("Mastercard", editableText("input_card_network"))
            composeRule.onNodeWithTag("add_card_cancel").performClick()
            composeRule.waitForIdle()
            assertEquals(initialFronts, activeRepo.loadFronts())

            // Edit only label and CVV; untouched fields survive and no duplicate card is created.
            openAndReveal(travelCard)
            openEditorFromOverflow()
            composeRule.onNodeWithTag("input_card_label").performScrollTo()
                .performTextClearance()
            composeRule.onNodeWithTag("input_card_label").performTextInput("Updated card")
            composeRule.onNodeWithTag("input_card_cvv").performScrollTo()
                .performTextClearance()
            composeRule.onNodeWithTag("input_card_cvv").performTextInput("999")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("add_card_save").performClick()
            composeRule.waitForIdle()

            assertEquals(2, cards.size)
            assertEquals(listOf(travelCard.id, dailyCard.id), cards.map { it.id })
            val updatedFront = cards[0]
            assertEquals("Updated card", updatedFront.label)
            assertEquals(CardNetwork.VISA, updatedFront.network)
            assertEquals(0xFF1E3A5FL, updatedFront.colorArgb)
            assertEquals(listOf("Travel", "Debit"), updatedFront.tags)
            assertEquals(dailyCard, cards[1])

            val updatedDetails = activeRepo.decryptPaymentDetails(
                travelCard.id,
                activeRepo.prepareRevealCipher(),
            )
            assertEquals("4000123456789010", updatedDetails.number)
            assertEquals(8, updatedDetails.expiryMonth)
            assertEquals(29, updatedDetails.expiryYear)
            assertEquals("Amira Hassan", updatedDetails.cardholderName)
            assertEquals("999", updatedDetails.cvv)

            // Simulate process restart: the same card ID, order, and edited values persist.
            activeRepo = WalletRepository(storageDir, frontCipher, paymentProtector)
            val restartedFronts = activeRepo.loadFronts()
            assertEquals(cards, restartedFronts)
            composeRule.runOnIdle { cards = restartedFronts }
            composeRule.waitForIdle()

            openAndReveal(updatedFront)
            composeRule.onNodeWithText("4000 1234 5678 9010").assertIsDisplayed()
            composeRule.onNodeWithText("08/29").assertIsDisplayed()
            composeRule.onNodeWithText("Amira Hassan").assertIsDisplayed()
            composeRule.onNodeWithText("999").assertIsDisplayed()
        } finally {
            storageDir.deleteRecursively()
        }
    }

    @Test
    fun expiredBadgeAppearsOnlyOnRevealedBackFromFollowingMonthAndClearsAfterRenewal() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storageDir = File(context.cacheDir, "expired-card-ui-${UUID.randomUUID()}")
        val frontCipher = InMemoryFrontCipher()
        val paymentProtector = InMemoryPaymentKeyProtector()
        val activeRepo = WalletRepository(storageDir, frontCipher, paymentProtector)
        val yearEndCard = activeRepo.saveCard(
            NewCardInput(
                label = "Year end card",
                number = "4000123456789010",
                expiryMonth = 12,
                expiryYear = 26,
                network = CardNetwork.VISA,
                colorArgb = 0xFF1E3A5FL,
            ),
        )
        var cards by mutableStateOf(activeRepo.loadFronts())
        var currentMonth by mutableStateOf(YearMonth.of(2026, 12))
        val controller = RevealSessionController()

        try {
            composeRule.setContent {
                GeebTheme {
                    WalletScreen(
                        ownerCards = cards,
                        demoCards = DemoCards.entries,
                        revealController = controller,
                        currentMonth = currentMonth,
                        onRequestFlipCard = { card ->
                            val gen = controller.beginAuthentication(card.id) ?: return@WalletScreen
                            val unlocked = activeRepo.prepareRevealCipher()
                            val details = activeRepo.decryptPaymentDetails(card.id, unlocked)
                            controller.onAuthenticationSucceeded(gen, details)
                        },
                        onUpdateCard = { cardId, input ->
                            val updated = activeRepo.updateCard(cardId, input)
                                ?: error("Missing card during edit")
                            cards = cards.map { card -> if (card.id == updated.id) updated else card }
                        },
                    )
                }
            }

            // During the printed expiry month there is no badge on the stack, front, or back.
            composeRule.onNodeWithTag("card_front_${yearEndCard.id}").assertIsDisplayed()
            assertNoExpiredBadge()
            openAndReveal(yearEndCard)
            composeRule.onNodeWithText("12/26").assertIsDisplayed()
            assertNoExpiredBadge()

            // The following month crosses a year boundary: Expired appears only on the revealed back.
            Espresso.pressBack()
            composeRule.waitForIdle()
            composeRule.runOnIdle { currentMonth = YearMonth.of(2027, 1) }
            composeRule.waitForIdle()
            assertEquals(1, cards.size)
            assertEquals(1, activeRepo.loadFronts().size)
            assertNoExpiredBadge()
            openAndReveal(yearEndCard)
            composeRule.onNodeWithText("12/26").assertIsDisplayed()
            composeRule.onNodeWithTag("card_back_expired_badge", useUnmergedTree = true)
                .assertIsDisplayed()
            composeRule.onNodeWithText("Expired", useUnmergedTree = true).assertIsDisplayed()
            val backDescription = composeRule.onNodeWithTag("revealed_card_back")
                .fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ContentDescription)
                ?.joinToString(" ")
                .orEmpty()
            assertTrue(backDescription.contains("Expired"))

            // Renewing the expiry from the edit form removes the badge for the new expiry month.
            openEditorFromOverflow()
            composeRule.onNodeWithTag("input_card_expiry").performScrollTo()
                .performTextClearance()
            composeRule.onNodeWithTag("input_card_expiry").performTextInput("1227")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("add_card_save").performClick()
            composeRule.waitForIdle()
            assertEquals(1, cards.size)
            assertEquals(yearEndCard.id, cards[0].id)

            openAndReveal(cards[0])
            composeRule.onNodeWithText("12/27").assertIsDisplayed()
            assertNoExpiredBadge()

            // The renewed card expires after its new printed month across the next boundary.
            Espresso.pressBack()
            composeRule.waitForIdle()
            composeRule.runOnIdle { currentMonth = YearMonth.of(2028, 1) }
            composeRule.waitForIdle()
            assertNoExpiredBadge()
            openAndReveal(cards[0])
            composeRule.onNodeWithText("12/27").assertIsDisplayed()
            composeRule.onNodeWithTag("card_back_expired_badge", useUnmergedTree = true)
                .assertIsDisplayed()
            assertEquals(1, activeRepo.loadFronts().size)
            assertFalse(activeRepo.loadFronts().isEmpty())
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

    private fun openEditorFromOverflow() {
        composeRule.onNodeWithTag("card_back_overflow_menu").performClick()
        composeRule.onNodeWithTag("card_back_menu_edit").performClick()
        composeRule.waitForIdle()
    }

    private fun editableText(testTag: String): String =
        composeRule.onNodeWithTag(testTag).performScrollTo().fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.EditableText)
            ?.text
            .orEmpty()

    private fun assertNoExpiredBadge() {
        composeRule.onNodeWithTag("card_back_expired_badge", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithText("Expired", useUnmergedTree = true).assertDoesNotExist()
    }
}
