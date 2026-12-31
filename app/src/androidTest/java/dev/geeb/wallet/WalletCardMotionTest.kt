package dev.geeb.wallet

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.geeb.wallet.demo.DemoCards
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardNetwork
import dev.geeb.wallet.model.CardPaymentDetails
import dev.geeb.wallet.security.RevealSessionController
import dev.geeb.wallet.ui.motion.LocalReduceMotion
import dev.geeb.wallet.ui.theme.GeebTheme
import dev.geeb.wallet.ui.wallet.WalletScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WalletCardMotionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val firstCard = CardFront(
        id = "m-first",
        label = "First Card",
        network = CardNetwork.VISA,
        colorArgb = 0xFF1E3A5FL,
        tags = listOf("Travel"),
    )
    private val middleCard = CardFront(
        id = "m-middle",
        label = "Middle Card",
        network = CardNetwork.MASTERCARD,
        colorArgb = 0xFF3E5F47L,
        tags = listOf("Daily"),
    )
    private val lastCard = CardFront(
        id = "m-last",
        label = "Last Card",
        network = CardNetwork.MEEZA,
        colorArgb = 0xFF6B3F46L,
        tags = listOf("Travel"),
    )

    private val detailsById = mapOf(
        firstCard.id to CardPaymentDetails(
            cardId = firstCard.id,
            number = "4000123456789010",
            expiryMonth = 8,
            expiryYear = 29,
            cardholderName = "Nadia Mansour",
            cvv = "432",
        ),
        middleCard.id to CardPaymentDetails(
            cardId = middleCard.id,
            number = "5555444433332222",
            expiryMonth = 12,
            expiryYear = 28,
            cardholderName = "Omar Farouk",
            cvv = "876",
        ),
        lastCard.id to CardPaymentDetails(
            cardId = lastCard.id,
            number = "5078030000009090",
            expiryMonth = 10,
            expiryYear = 30,
            cardholderName = "Salma Adel",
            cvv = "519",
        ),
    )

    private val allSecrets = arrayOf(
        "4000", "9010", "08/29", "Nadia Mansour", "432",
        "5555", "2222", "12/28", "Omar Farouk", "876",
        "5078", "9090", "10/30", "Salma Adel", "519",
    )

    @Test
    fun liftAndReturnInterpolateContinuouslyWithoutDuplicatesForFirstMiddleAndLastCards() {
        val cards = listOf(firstCard, middleCard, lastCard)
        val controller = RevealSessionController()
        setWalletContent(cards = cards, controller = controller)

        cards.forEachIndexed { index, card ->
            val initialBounds = composeRule.onNodeWithTag("card_front_${card.id}").getUnclippedBoundsInRoot()
            val tapY = if (index == cards.lastIndex) 0.5f else 0.12f

            composeRule.mainClock.autoAdvance = false
            composeRule.onNodeWithTag("card_front_${card.id}").performTouchInput {
                click(percentOffset(0.5f, tapY))
            }
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeBy(80L)

            // Active card is rendered only once as centered_card_front (no duplicate slot card).
            composeRule.onAllNodesWithTag("centered_card_front").assertCountEquals(1)
            composeRule.onAllNodesWithTag("card_front_${card.id}").assertCountEquals(0)
            val midLiftTop = composeRule.onNodeWithTag("centered_card_front").getUnclippedBoundsInRoot().top

            composeRule.mainClock.advanceTimeBy(320L)
            val centeredTop = composeRule.onNodeWithTag("centered_card_front").getUnclippedBoundsInRoot().top
            assertNoOvershoot(initialBounds.top.value, midLiftTop.value, centeredTop.value)

            // Return via Back for first/last and outside scrim tap for middle.
            if (index == 1) {
                composeRule.onNodeWithTag("centered_card_scrim").performTouchInput {
                    click(percentOffset(0.5f, 0.08f))
                }
            } else {
                Espresso.pressBack()
            }
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeBy(80L)
            val midReturnTop = composeRule.onNodeWithTag("centered_card_front").getUnclippedBoundsInRoot().top
            assertNoOvershoot(initialBounds.top.value, midReturnTop.value, centeredTop.value)

            composeRule.mainClock.advanceTimeBy(400L)
            composeRule.mainClock.autoAdvance = true

            val returnedBounds = composeRule.onNodeWithTag("card_front_${card.id}").getUnclippedBoundsInRoot()
            assertEquals(initialBounds.top.value, returnedBounds.top.value, 2f)
            assertEquals(initialBounds.left.value, returnedBounds.left.value, 2f)
            composeRule.onAllNodesWithTag("centered_card_front").assertCountEquals(0)
        }
        composeRule.assertNoPaymentLeak(*allSecrets)
    }

    @Test
    fun interruptMidLiftReversesImmediatelyFromCurrentPosition() {
        val controller = RevealSessionController()
        setWalletContent(cards = listOf(firstCard, middleCard, lastCard), controller = controller)

        val initialTop = composeRule.onNodeWithTag("card_front_${firstCard.id}").getUnclippedBoundsInRoot().top.value

        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithTag("card_front_${firstCard.id}").performTouchInput {
            click(percentOffset(0.5f, 0.12f))
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(90L)
        val midLiftTop = composeRule.onNodeWithTag("centered_card_front").getUnclippedBoundsInRoot().top.value
        assertTrue("Expected card to have started lifting", midLiftTop > initialTop)

        composeRule.onNodeWithTag("centered_card_scrim").performTouchInput {
            click(percentOffset(0.5f, 0.08f))
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(40L)
        val reversingTop = composeRule.onNodeWithTag("centered_card_front").getUnclippedBoundsInRoot().top.value
        assertTrue(
            "Expected immediate reversal toward $initialTop from $midLiftTop, got $reversingTop",
            reversingTop < midLiftTop,
        )

        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.mainClock.autoAdvance = true
        val returnedTop = composeRule.onNodeWithTag("card_front_${firstCard.id}").getUnclippedBoundsInRoot().top.value
        assertEquals(initialTop, returnedTop, 2f)
    }

    @Test
    fun interruptFlipBeforeMidpointConcealsImmediatelyWithoutBlankBack() {
        val controller = RevealSessionController()
        setWalletContent(cards = listOf(firstCard, middleCard), controller = controller)

        composeRule.mainClock.autoAdvance = false
        openCard(firstCard, tapY = 0.12f)
        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(90L) // Before 190ms midpoint of 380ms flip.

        composeRule.onAllNodesWithTag("revealed_card_back").assertCountEquals(0)
        composeRule.assertNoPaymentLeak(*allSecrets)

        Espresso.pressBack()
        composeRule.mainClock.advanceTimeByFrame()
        assertFalse(controller.state.isRevealed)
        composeRule.onAllNodesWithTag("revealed_card_back").assertCountEquals(0)
        composeRule.onAllNodesWithTag("blank_card_back", useUnmergedTree = true).assertCountEquals(0)
        composeRule.assertNoPaymentLeak(*allSecrets)

        composeRule.mainClock.advanceTimeBy(450L)
        composeRule.mainClock.autoAdvance = true
        composeRule.onAllNodesWithTag("centered_card_front").assertCountEquals(0)
        composeRule.assertNoPaymentLeak(*allSecrets)
    }

    @Test
    fun interruptFlipAfterMidpointShowsBlankBackAndRemovesProtectedValuesImmediately() {
        val controller = RevealSessionController()
        setWalletContent(cards = listOf(firstCard, middleCard), controller = controller)

        // Case 1: interrupt after midpoint (240ms of 380ms) via outside scrim tap.
        composeRule.mainClock.autoAdvance = false
        openCard(firstCard, tapY = 0.12f)
        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(240L)
        composeRule.onNodeWithTag("revealed_card_back").assertIsDisplayed()

        composeRule.onNodeWithTag("centered_card_scrim").performTouchInput {
            click(percentOffset(0.5f, 0.08f))
        }
        composeRule.mainClock.advanceTimeByFrame()
        assertFalse("Dismissal must lock immediately", controller.state.isRevealed)
        composeRule.onAllNodesWithTag("revealed_card_back").assertCountEquals(0)
        composeRule.onNodeWithTag("blank_card_back", useUnmergedTree = true).assertIsDisplayed()
        composeRule.assertNoPaymentLeak(*allSecrets)

        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.mainClock.autoAdvance = true
        composeRule.onAllNodesWithTag("blank_card_back", useUnmergedTree = true).assertCountEquals(0)
        composeRule.onAllNodesWithTag("centered_card_front").assertCountEquals(0)
        composeRule.assertNoPaymentLeak(*allSecrets)

        // Case 2: dismiss fully revealed card (180 deg) via Back.
        composeRule.mainClock.autoAdvance = false
        openCard(firstCard, tapY = 0.12f)
        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(420L)
        composeRule.onNodeWithTag("revealed_card_back").assertIsDisplayed()

        Espresso.pressBack()
        composeRule.mainClock.advanceTimeByFrame()
        assertFalse("Dismissal via Back must lock immediately", controller.state.isRevealed)
        composeRule.onAllNodesWithTag("revealed_card_back").assertCountEquals(0)
        composeRule.onNodeWithTag("blank_card_back", useUnmergedTree = true).assertIsDisplayed()
        composeRule.assertNoPaymentLeak(*allSecrets)

        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.mainClock.autoAdvance = true
        composeRule.onAllNodesWithTag("centered_card_front").assertCountEquals(0)
        composeRule.assertNoPaymentLeak(*allSecrets)
    }

    @Test
    fun filteredAndScrolledStacksPreservePositionAndKeepAccessibleDismissalGuidance() {
        val manyCards = (1..8).map { idx ->
            CardFront(
                id = "scroll-$idx",
                label = "Card $idx",
                network = CardNetwork.VISA,
                colorArgb = 0xFF1E3A5FL,
                tags = if (idx % 2 == 0) listOf("Travel") else listOf("Daily"),
            )
        }
        val controller = RevealSessionController()
        setWalletContent(cards = manyCards, controller = controller)

        // Scroll stack down and confirm inspect + close preserves the scrolled position.
        val lastId = "scroll-8"
        composeRule.onNodeWithTag("card_front_$lastId").performScrollTo()
        composeRule.waitForIdle()
        val scrolledInitialTop = composeRule.onNodeWithTag("card_front_$lastId").getUnclippedBoundsInRoot().top.value

        composeRule.onNodeWithTag("card_front_$lastId").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("centered_card_front").assertIsDisplayed()
        composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()
        composeRule.onAllNodesWithText("Tap outside or press Back to return to the wallet").assertCountEquals(0)
        val stateDesc = composeRule.onNodeWithTag("centered_card_front")
            .fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.StateDescription)
            .orEmpty()
        assertTrue("Expected accessible dismissal guidance, got '$stateDesc'", stateDesc.contains("Tap outside or press Back"))
        Espresso.pressBack()
        composeRule.waitForIdle()
        val scrolledReturnedTop = composeRule.onNodeWithTag("card_front_$lastId").getUnclippedBoundsInRoot().top.value
        assertEquals(scrolledInitialTop, scrolledReturnedTop, 2f)

        // Filter stack and verify inspection + return preserves filtered slot.
        composeRule.onNodeWithTag("tag_filter_travel").performClick()
        composeRule.waitForIdle()
        val filteredCardId = "scroll-2"
        val filteredInitialTop = composeRule.onNodeWithTag("card_front_$filteredCardId").getUnclippedBoundsInRoot().top.value
        composeRule.onNodeWithTag("card_front_$filteredCardId").performTouchInput {
            click(percentOffset(0.5f, 0.12f))
        }
        composeRule.onNodeWithTag("centered_card_front").assertIsDisplayed()
        Espresso.pressBack()
        composeRule.waitForIdle()
        val filteredReturnedTop = composeRule.onNodeWithTag("card_front_$filteredCardId").getUnclippedBoundsInRoot().top.value
        assertEquals(filteredInitialTop, filteredReturnedTop, 2f)
    }

    @Test
    fun disabledMotionSnapsImmediatelyWithoutDelayingInputOrConcealment() {
        val controller = RevealSessionController()
        setWalletContent(cards = listOf(firstCard, middleCard), controller = controller, reduceMotion = true)

        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithTag("card_front_${firstCard.id}").performTouchInput {
            click(percentOffset(0.5f, 0.12f))
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("centered_card_front").assertIsDisplayed()
        composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()

        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("revealed_card_back").assertIsDisplayed()

        Espresso.pressBack()
        composeRule.mainClock.advanceTimeByFrame()
        assertFalse(controller.state.isRevealed)
        composeRule.onAllNodesWithTag("revealed_card_back").assertCountEquals(0)
        composeRule.onAllNodesWithTag("blank_card_back", useUnmergedTree = true).assertCountEquals(0)
        composeRule.onAllNodesWithTag("centered_card_front").assertCountEquals(0)
        composeRule.assertNoPaymentLeak(*allSecrets)
        composeRule.mainClock.autoAdvance = true
    }

    private fun setWalletContent(
        cards: List<CardFront>,
        controller: RevealSessionController,
        reduceMotion: Boolean? = null,
    ) {
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                GeebTheme {
                    WalletScreen(
                        ownerCards = cards,
                        demoCards = DemoCards.entries,
                        revealController = controller,
                        onRequestFlipCard = { card ->
                            val gen = controller.beginAuthentication(card.id) ?: return@WalletScreen
                            val details = detailsById[card.id] ?: return@WalletScreen
                            controller.onAuthenticationSucceeded(gen, details)
                        },
                    )
                }
            }
        }
    }

    private fun openCard(card: CardFront, tapY: Float) {
        composeRule.onNodeWithTag("card_front_${card.id}").performTouchInput {
            click(percentOffset(0.5f, tapY))
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(320L)
        composeRule.onNodeWithTag("centered_card_front").assertIsDisplayed()
    }

    private fun assertNoOvershoot(startTop: Float, midTop: Float, endTop: Float) {
        val low = minOf(startTop, endTop) - 2f
        val high = maxOf(startTop, endTop) + 2f
        assertTrue(
            "Expected intermediate top $midTop between $startTop and $endTop without bounce",
            midTop in low..high,
        )
    }
}
