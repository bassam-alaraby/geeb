package dev.geeb.wallet

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * App-level UI tests exercising the installed wallet through visible UI and accessibility semantics.
 */
@RunWith(AndroidJUnit4::class)
class WalletBrowseTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun ownerWalletLaunchesEmptyAndDoesNotSeedDemoCards() {
        composeRule.onNodeWithText("Geeb").assertIsDisplayed()
        composeRule.onNodeWithText("Your wallet is empty").assertIsDisplayed()
        composeRule.onNodeWithText("Preview demo cards").assertIsDisplayed()
        assertEquals(
            0,
            composeRule.onAllNodesWithContentDescription("Travel Card", substring = true)
                .fetchSemanticsNodes().size,
        )
        assertNoSensitiveFrontContent()
    }

    @Test
    fun browsingDemoCardsCentersFrontAndBackReturnsToSamePlaceWithoutAuth() {
        composeRule.onNodeWithText("Preview demo cards").performClick()

        composeRule.onNodeWithText("Demo").assertIsDisplayed()
        val firstCard = composeRule.onNodeWithTag("card_front_demo-travel")
        val secondCard = composeRule.onNodeWithTag("card_front_demo-everyday")
        firstCard.assertIsDisplayed()
        secondCard.assertIsDisplayed()

        // Default Cardholder Name visibility is Off.
        assertNoTextInTree("Sample Holder")
        assertNoSensitiveFrontContent()

        val initialBounds = firstCard.getUnclippedBoundsInRoot()

        // Tap first card to lift and center its full front; inspect mid-transition too.
        composeRule.mainClock.autoAdvance = false
        firstCard.performClick()
        composeRule.mainClock.advanceTimeBy(120L)
        assertNoTextInTree("Sample Holder")
        assertNoSensitiveFrontContent()

        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.mainClock.autoAdvance = true

        composeRule.onNodeWithTag("centered_card_front").assertIsDisplayed()
        assertEquals(
            0,
            composeRule.onAllNodesWithText("Tap outside or press Back to return to the wallet")
                .fetchSemanticsNodes().size,
        )
        val centeredStateDescription = composeRule.onNodeWithTag("centered_card_front")
            .fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.StateDescription)
            .orEmpty()
        assertTrue(
            "Expected accessible dismissal guidance on centered card, got '$centeredStateDescription'",
            centeredStateDescription.contains("Tap outside or press Back"),
        )
        val scrimDescription = composeRule.onNodeWithTag("centered_card_scrim")
            .fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
            .orEmpty()
        assertTrue(
            "Expected accessible return description on scrim, got '$scrimDescription'",
            scrimDescription.contains("Return to wallet stack"),
        )
        assertNoTextInTree("Sample Holder")
        assertNoSensitiveFrontContent()

        val centeredBounds = composeRule.onNodeWithTag("centered_card_front").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected centered card to move lower toward screen center",
            centeredBounds.top > initialBounds.top,
        )

        // Press Back to return the card to its original place in the stack without auth.
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.mainClock.advanceTimeBy(120L)
        assertNoSensitiveFrontContent()

        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.mainClock.autoAdvance = true

        val returnedBounds = composeRule.onNodeWithTag("card_front_demo-travel").getUnclippedBoundsInRoot()
        assertEquals(
            "Card should return to its original vertical slot",
            initialBounds.top.value,
            returnedBounds.top.value,
            2f,
        )
        assertEquals(
            "Card should return to its original horizontal slot",
            initialBounds.left.value,
            returnedBounds.left.value,
            2f,
        )
        assertNoSensitiveFrontContent()

        // Inspect the second distinct card as well, then return it to the same slot.
        val secondInitialBounds = composeRule.onNodeWithTag("card_front_demo-everyday").getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag("card_front_demo-everyday").performClick()
        composeRule.onNodeWithTag("centered_card_front").assertIsDisplayed()
        assertNoSensitiveFrontContent()

        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        val secondReturnedBounds = composeRule.onNodeWithTag("card_front_demo-everyday").getUnclippedBoundsInRoot()
        assertEquals(
            "Second card should return to its original vertical slot",
            secondInitialBounds.top.value,
            secondReturnedBounds.top.value,
            2f,
        )
        assertNoSensitiveFrontContent()
    }

    @Test
    fun exitingDemoReturnsToEmptyOwnerWallet() {
        composeRule.onNodeWithText("Preview demo cards").performClick()
        composeRule.onNodeWithTag("card_front_demo-travel").assertIsDisplayed()

        composeRule.onNodeWithText("Exit demo").performClick()
        composeRule.onNodeWithText("Your wallet is empty").assertIsDisplayed()
    }

    private fun assertNoSensitiveFrontContent() {
        val digitRegex = Regex("""\d""")
        val expiryRegex = Regex("""\b(0[1-9]|1[0-2])/\d{2}\b""")
        val sensitiveWords = listOf("cvv", "cvc", "expir", "valid thru", "authenticate", "pin", "fingerprint")

        val allText = collectSemanticsStrings(composeRule.onRoot().fetchSemanticsNode())
        for (value in allText) {
            assertFalse("Unexpected digits exposed on front: '$value'", digitRegex.containsMatchIn(value))
            assertFalse("Unexpected expiry exposed on front: '$value'", expiryRegex.containsMatchIn(value))
            for (word in sensitiveWords) {
                assertFalse(
                    "Unexpected sensitive or auth term '$word' in front content: '$value'",
                    value.lowercase().contains(word),
                )
            }
        }
    }

    private fun assertNoTextInTree(forbidden: String) {
        val allText = collectSemanticsStrings(composeRule.onRoot().fetchSemanticsNode())
        for (value in allText) {
            assertFalse("Hidden value '$forbidden' was exposed: '$value'", value.contains(forbidden, ignoreCase = true))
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
