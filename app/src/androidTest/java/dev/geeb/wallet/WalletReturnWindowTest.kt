package dev.geeb.wallet

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.geeb.wallet.demo.DemoCards
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardNetwork
import dev.geeb.wallet.model.CardPaymentDetails
import dev.geeb.wallet.security.RevealSessionController
import dev.geeb.wallet.ui.theme.GeebTheme
import dev.geeb.wallet.ui.wallet.WalletScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WalletReturnWindowTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val card1 = CardFront(
        id = "card-1",
        label = "Travel card",
        network = CardNetwork.VISA,
        colorArgb = 0xFF1E3A5FL,
    )
    private val card2 = CardFront(
        id = "card-2",
        label = "Daily card",
        network = CardNetwork.MASTERCARD,
        colorArgb = 0xFF3E5F47L,
    )
    private val detailsById = mapOf(
        card1.id to CardPaymentDetails(
            cardId = card1.id,
            number = "4000123456789010",
            expiryMonth = 8,
            expiryYear = 29,
        ),
        card2.id to CardPaymentDetails(
            cardId = card2.id,
            number = "5555444433332222",
            expiryMonth = 12,
            expiryYear = 28,
        ),
    )

    @Test
    fun returnWindowHidesImmediatelyResumesUnder30sWithoutFlashAndLocksAt30s() {
        var nowMs = 0L
        var authRequestCount = 0
        val controller = RevealSessionController(elapsedRealtimeMs = { nowMs })
        setWalletContent(controller, onAuthRequested = { authRequestCount += 1 })

        openAndReveal(card1)
        composeRule.onNodeWithTag("revealed_card_back").assertIsDisplayed()
        composeRule.onNodeWithText("4000 1234 5678 9010").assertIsDisplayed()

        // Backgrounding immediately removes sensitive values from UI and semantics.
        composeRule.runOnIdle { controller.onAppBackgrounded() }
        composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()
        composeRule.assertNoPaymentLeak("4000", "9010", "08/29", "5555", "2222", "12/28")

        // Returning at 29_999ms resumes the same card back immediately without flashing locked front.
        composeRule.mainClock.autoAdvance = false
        nowMs = RevealSessionController.RETURN_WINDOW_MS - 1L
        composeRule.runOnIdle { controller.onAppResumed() }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("revealed_card_back").assertIsDisplayed()
        composeRule.onNodeWithText("4000 1234 5678 9010").assertIsDisplayed()
        composeRule.assertNoPaymentLeak("5555", "2222", "12/28")
        composeRule.mainClock.autoAdvance = true

        // Leaving again and returning at exactly 30_000ms stays locked and requires fresh auth.
        val backgroundedAt = nowMs
        composeRule.runOnIdle { controller.onAppBackgrounded() }
        composeRule.assertNoPaymentLeak("4000", "9010", "08/29")
        nowMs = backgroundedAt + RevealSessionController.RETURN_WINDOW_MS
        composeRule.runOnIdle { controller.onAppResumed() }
        composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()
        composeRule.assertNoPaymentLeak("4000", "9010", "08/29", "5555", "2222", "12/28")

        val authCountBeforeTap = authRequestCount
        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.waitForIdle()
        assertEquals(authCountBeforeTap + 1, authRequestCount)
    }

    @Test
    fun foregroundInactivityLocksAt60sAndTouchExtendsWindow() {
        var nowMs = 0L
        val controller = RevealSessionController(elapsedRealtimeMs = { nowMs })
        setWalletContent(controller)

        composeRule.mainClock.autoAdvance = false
        openAndRevealWithManualClock(card1)
        composeRule.onNodeWithTag("revealed_card_back").assertIsDisplayed()

        // Touch at 50s refreshes the 60s inactivity window.
        nowMs = 50_000L
        composeRule.mainClock.advanceTimeBy(50_000L)
        composeRule.onNodeWithTag("revealed_card_back").performTouchInput { click() }
        composeRule.mainClock.advanceTimeByFrame()
        assertTrue(controller.state.isRevealed)

        // Still revealed at 59_999ms after the touch.
        nowMs = 109_999L
        composeRule.mainClock.advanceTimeBy(59_999L)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("revealed_card_back").assertIsDisplayed()

        // Locks promptly at 60_000ms after the touch.
        nowMs = 110_000L
        composeRule.mainClock.advanceTimeBy(1L)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()
        composeRule.assertNoPaymentLeak("4000", "9010", "08/29")
        composeRule.mainClock.autoAdvance = true
    }

    @Test
    fun overlappingInactivityAndReturnWindowLocksAt50sPlus11sAndExpires1sAfter50sPlus9s() {
        var nowMs = 0L
        val controller = RevealSessionController(elapsedRealtimeMs = { nowMs })
        setWalletContent(controller)

        // Leave after 50s idle, return 11s later (t=61s) -> locked despite short absence.
        openAndReveal(card1)
        nowMs = 50_000L
        composeRule.runOnIdle { controller.onAppBackgrounded() }
        nowMs = 61_000L
        composeRule.runOnIdle { controller.onAppResumed() }
        composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()
        composeRule.assertNoPaymentLeak("4000", "9010", "08/29")

        // Leave after 50s idle, return 9s later (t=59s) -> resumed and locks 1s later at 60s.
        composeRule.mainClock.autoAdvance = false
        nowMs = 100_000L
        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.onNodeWithTag("revealed_card_back").assertIsDisplayed()

        nowMs = 150_000L
        composeRule.runOnIdle { controller.onAppBackgrounded() }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.assertNoPaymentLeak("4000", "9010", "08/29")

        nowMs = 159_000L
        composeRule.runOnIdle { controller.onAppResumed() }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("revealed_card_back").assertIsDisplayed()

        nowMs = 159_999L
        composeRule.mainClock.advanceTimeBy(999L)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("revealed_card_back").assertIsDisplayed()

        nowMs = 160_000L
        composeRule.mainClock.advanceTimeBy(1L)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()
        composeRule.assertNoPaymentLeak("4000", "9010", "08/29")
        composeRule.mainClock.autoAdvance = true
    }

    @Test
    fun closeScreenOffAndCardSwitchCancelReturnWindow() {
        var nowMs = 0L
        val controller = RevealSessionController(elapsedRealtimeMs = { nowMs })
        setWalletContent(controller)

        // Returning to stack via scrim cancels return window.
        openAndReveal(card1)
        composeRule.runOnIdle { controller.onAppBackgrounded() }
        composeRule.onNodeWithTag("centered_card_scrim").performTouchInput {
            click(percentOffset(0.5f, 0.08f))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("card_front_${card1.id}").performTouchInput {
            click(percentOffset(0.5f, 0.12f))
        }
        nowMs = 5_000L
        composeRule.runOnIdle { controller.onAppResumed() }
        composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()
        composeRule.assertNoPaymentLeak("4000", "9010", "08/29")

        // Returning to stack via Back cancels return window.
        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("revealed_card_back").assertIsDisplayed()
        composeRule.runOnIdle { controller.onAppBackgrounded() }
        Espresso.pressBack()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("card_front_${card1.id}").performTouchInput {
            click(percentOffset(0.5f, 0.12f))
        }
        nowMs = 8_000L
        composeRule.runOnIdle { controller.onAppResumed() }
        composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()
        composeRule.assertNoPaymentLeak("4000", "9010", "08/29")

        // Switching to a different card never transfers access.
        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("revealed_card_back").assertIsDisplayed()
        composeRule.runOnIdle { controller.onAppBackgrounded() }
        composeRule.onNodeWithTag("centered_card_scrim").performTouchInput {
            click(percentOffset(0.5f, 0.08f))
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("card_front_${card2.id}").performClick()
        nowMs = 10_000L
        composeRule.runOnIdle { controller.onAppResumed() }
        composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()
        composeRule.assertNoPaymentLeak("4000", "9010", "08/29", "5555", "2222", "12/28")

        // Screen off cancels return window.
        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("revealed_card_back").assertIsDisplayed()
        composeRule.runOnIdle { controller.onAppBackgrounded() }
        composeRule.runOnIdle { controller.onScreenOff() }
        nowMs = 15_000L
        composeRule.runOnIdle { controller.onAppResumed() }
        composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()
        composeRule.assertNoPaymentLeak("4000", "9010", "08/29", "5555", "2222", "12/28")
    }

    private fun setWalletContent(
        controller: RevealSessionController,
        onAuthRequested: () -> Unit = {},
    ) {
        val cards = mutableStateOf(listOf(card1, card2))
        composeRule.setContent {
            GeebTheme {
                WalletScreen(
                    ownerCards = cards.value,
                    demoCards = DemoCards.entries,
                    revealController = controller,
                    onRequestFlipCard = { card ->
                        onAuthRequested()
                        val gen = controller.beginAuthentication(card.id) ?: return@WalletScreen
                        controller.onAuthenticationSucceeded(gen, detailsById.getValue(card.id))
                    },
                )
            }
        }
    }

    private fun openAndReveal(card: CardFront) {
        composeRule.onNodeWithTag("card_front_${card.id}").performTouchInput {
            click(percentOffset(0.5f, 0.12f))
        }
        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.waitForIdle()
    }

    private fun openAndRevealWithManualClock(card: CardFront) {
        composeRule.onNodeWithTag("card_front_${card.id}").performTouchInput {
            click(percentOffset(0.5f, 0.12f))
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(400L)
    }
}
