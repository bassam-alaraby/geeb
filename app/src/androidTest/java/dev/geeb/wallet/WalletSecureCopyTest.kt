package dev.geeb.wallet

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.geeb.wallet.demo.DemoCards
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardNetwork
import dev.geeb.wallet.model.CardPaymentDetails
import dev.geeb.wallet.security.ClipboardCleanupScheduler
import dev.geeb.wallet.security.RevealSessionController
import dev.geeb.wallet.security.SecureClipboardBackend
import dev.geeb.wallet.security.SecureClipboardController
import dev.geeb.wallet.ui.theme.GeebTheme
import dev.geeb.wallet.ui.wallet.WalletScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WalletSecureCopyTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeClipboardBackend : SecureClipboardBackend {
        var currentText: String? = null
        var currentToken: String? = null
        var writeResult: Boolean = true
        var clearCount: Int = 0

        override fun writeSensitiveClip(label: String, text: String, token: String): Boolean {
            if (!writeResult) return false
            currentText = text
            currentToken = token
            return true
        }

        override fun currentClipToken(): String? = currentToken

        override fun clearClip(): Boolean {
            clearCount += 1
            currentText = null
            currentToken = null
            return true
        }
    }

    private class ManualScheduler : ClipboardCleanupScheduler {
        data class Task(val triggerAtMs: Long, val action: () -> Unit)

        var nowMs: Long = 0L
        private val tasks = mutableListOf<Task>()

        override fun schedule(delayMs: Long, action: () -> Unit) {
            tasks += Task(triggerAtMs = nowMs + delayMs, action = action)
        }

        fun advanceTo(targetMs: Long) {
            nowMs = targetMs
            while (true) {
                val due = tasks.filter { it.triggerAtMs <= nowMs }
                if (due.isEmpty()) break
                tasks.removeAll(due)
                due.forEach { it.action() }
            }
        }
    }

    private class RecordingHapticFeedback : HapticFeedback {
        val events = mutableListOf<HapticFeedbackType>()

        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            events += hapticFeedbackType
        }
    }

    @Test
    fun copiesEachPopulatedFieldWithHapticsAndValueFreeConfirmationAndIndependentCleanup() {
        val card = CardFront(
            id = "card-full",
            label = "Reserve card",
            network = CardNetwork.VISA,
            colorArgb = 0xFF1E3A5FL,
        )
        val details = CardPaymentDetails(
            cardId = card.id,
            number = "4000123456789004",
            expiryMonth = 8,
            expiryYear = 29,
            cardholderName = "Amira Hassan",
            cvv = "007",
        )
        val revealController = RevealSessionController()
        val backend = FakeClipboardBackend()
        val scheduler = ManualScheduler()
        var tokenCounter = 0
        val clipboardController = SecureClipboardController(
            backend = backend,
            scheduler = scheduler,
            tokenGenerator = { "tok-${++tokenCounter}" },
        )
        val haptics = RecordingHapticFeedback()

        composeRule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                GeebTheme {
                    WalletScreen(
                        ownerCards = listOf(card),
                        demoCards = DemoCards.entries,
                        revealController = revealController,
                        onRequestFlipCard = { requested ->
                            val gen = revealController.beginAuthentication(requested.id) ?: return@WalletScreen
                            revealController.onAuthenticationSucceeded(gen, details)
                        },
                        onCopyField = { field, value -> clipboardController.copy(field, value) },
                    )
                }
            }
        }

        // Locked front has no copy actions and never leaks payment data.
        composeRule.onNodeWithTag("card_front_${card.id}").performTouchInput {
            click(percentOffset(0.5f, 0.5f))
        }
        composeRule.onNodeWithTag("centered_card_front").assertIsDisplayed()
        composeRule.onNodeWithTag("copy_card_number").assertDoesNotExist()
        composeRule.onNodeWithTag("copy_card_expiry").assertDoesNotExist()
        composeRule.onNodeWithTag("copy_cardholder_name").assertDoesNotExist()
        composeRule.onNodeWithTag("copy_card_cvv").assertDoesNotExist()
        composeRule.assertNoPaymentLeak("4000", "9004", "08/29", "Amira Hassan", "007")

        // Reveal card back and ensure no bulk copy action is offered.
        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("revealed_card_back").assertIsDisplayed()
        composeRule.onNodeWithText("Copy all", substring = true, ignoreCase = true).assertDoesNotExist()

        val cases = listOf(
            Triple("copy_card_number", "4000123456789004", "Card number copied"),
            Triple("copy_card_expiry", "08/29", "Expiry copied"),
            Triple("copy_cardholder_name", "Amira Hassan", "Cardholder name copied"),
            Triple("copy_card_cvv", "007", "CVV copied"),
        )

        cases.forEachIndexed { index, (tag, expectedClip, expectedMessage) ->
            composeRule.onNodeWithTag(tag).assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            assertEquals(expectedClip, backend.currentText)
            assertEquals(index + 1, haptics.events.size)
            assertEquals(HapticFeedbackType.TextHandleMove, haptics.events.last())

            val confirmationNode = composeRule.onNodeWithTag("copy_confirmation").assertIsDisplayed()
            val confirmationText = collectSemanticsStrings(confirmationNode.fetchSemanticsNode())
            assertTrue(confirmationText.any { it == expectedMessage })
            assertFalse(
                "Copy confirmation must never echo the copied value",
                confirmationText.any {
                    it.contains("4000") ||
                        it.contains("9004") ||
                        it.contains("08/29") ||
                        it.contains("Amira Hassan") ||
                        it.contains("007")
                },
            )
        }

        // Locking hides confirmation and copy actions, but cleanup timer still runs independently.
        composeRule.runOnIdle { revealController.onAppBackgrounded() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("copy_confirmation").assertDoesNotExist()
        composeRule.onNodeWithTag("copy_card_number").assertDoesNotExist()
        composeRule.assertNoPaymentLeak("4000", "9004", "08/29", "Amira Hassan", "007")

        scheduler.advanceTo(SecureClipboardController.CLEANUP_DELAY_MS)
        assertNull(backend.currentText)
        assertEquals(1, backend.clearCount)

        // When clipboard write fails, show failure notice without claiming copied.
        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.waitForIdle()
        backend.writeResult = false
        composeRule.onNodeWithTag("copy_card_number").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Could not copy to clipboard.").assertIsDisplayed()
    }

    @Test
    fun omitsCopyActionsForMissingOptionalFields() {
        val card = CardFront(
            id = "card-minimal",
            label = "Minimal card",
            network = CardNetwork.MEEZA,
            colorArgb = 0xFF3E5F47L,
        )
        val details = CardPaymentDetails(
            cardId = card.id,
            number = "4000123456789001",
            expiryMonth = 1,
            expiryYear = 29,
            cardholderName = null,
            cvv = null,
        )
        val revealController = RevealSessionController()

        composeRule.setContent {
            GeebTheme {
                WalletScreen(
                    ownerCards = listOf(card),
                    demoCards = DemoCards.entries,
                    revealController = revealController,
                    onRequestFlipCard = { requested ->
                        val gen = revealController.beginAuthentication(requested.id) ?: return@WalletScreen
                        revealController.onAuthenticationSucceeded(gen, details)
                    },
                    onCopyField = { _, _ -> true },
                )
            }
        }

        composeRule.onNodeWithTag("card_front_${card.id}").performTouchInput {
            click(percentOffset(0.5f, 0.5f))
        }
        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("copy_card_number").assertIsDisplayed()
        composeRule.onNodeWithTag("copy_card_expiry").assertIsDisplayed()
        composeRule.onNodeWithTag("copy_cardholder_name").assertDoesNotExist()
        composeRule.onNodeWithTag("copy_card_cvv").assertDoesNotExist()
    }

    @Test
    fun copyTapAfterInactivityExpiryLocksCardWithoutCopying() {
        var nowMs = 0L
        val card = CardFront(
            id = "card-expiry",
            label = "Boundary card",
            network = CardNetwork.VISA,
            colorArgb = 0xFF1E3A5FL,
        )
        val details = CardPaymentDetails(
            cardId = card.id,
            number = "4000123456789099",
            expiryMonth = 8,
            expiryYear = 29,
            cvv = "321",
        )
        val revealController = RevealSessionController(elapsedRealtimeMs = { nowMs })
        val backend = FakeClipboardBackend()
        val scheduler = ManualScheduler()
        val clipboardController = SecureClipboardController(
            backend = backend,
            scheduler = scheduler,
            tokenGenerator = { "tok-expiry" },
        )

        composeRule.setContent {
            GeebTheme {
                WalletScreen(
                    ownerCards = listOf(card),
                    demoCards = DemoCards.entries,
                    revealController = revealController,
                    onRequestFlipCard = { requested ->
                        val gen = revealController.beginAuthentication(requested.id) ?: return@WalletScreen
                        revealController.onAuthenticationSucceeded(gen, details)
                    },
                    onCopyField = { field, value -> clipboardController.copy(field, value) },
                )
            }
        }

        composeRule.onNodeWithTag("card_front_${card.id}").performTouchInput {
            click(percentOffset(0.5f, 0.5f))
        }
        composeRule.onNodeWithTag("flip_card_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("copy_card_number").assertIsDisplayed()

        // Advance wall clock past 60s without advancing the Compose timer so the tap races the expiry boundary.
        nowMs = RevealSessionController.INACTIVITY_TIMEOUT_MS
        composeRule.onNodeWithTag("copy_card_number").performClick()
        composeRule.waitForIdle()

        assertNull("Expired tap must never copy payment data", backend.currentText)
        assertEquals(0, backend.clearCount)
        assertFalse(revealController.state.isRevealed)
        composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()
        composeRule.onNodeWithTag("copy_confirmation").assertDoesNotExist()
        composeRule.assertNoPaymentLeak("4000", "9099", "08/29", "321")
    }
}
