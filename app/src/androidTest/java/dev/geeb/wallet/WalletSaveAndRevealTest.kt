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
import java.util.UUID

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
