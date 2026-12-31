package dev.geeb.wallet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.geeb.wallet.data.CardVisibilityStore
import dev.geeb.wallet.data.WalletRepository
import dev.geeb.wallet.demo.DemoCards
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardFrontVisibility
import dev.geeb.wallet.model.CardNetwork
import dev.geeb.wallet.model.NewCardInput
import dev.geeb.wallet.security.CardAuthenticator
import dev.geeb.wallet.security.CardVisibilityCoordinator
import dev.geeb.wallet.security.DeviceAuthResult
import dev.geeb.wallet.security.RevealSessionController
import dev.geeb.wallet.security.RevealStatusNotice
import dev.geeb.wallet.security.VisibilityPromptText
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
import javax.crypto.Cipher

@RunWith(AndroidJUnit4::class)
class WalletCardVisibilityTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class ScriptedUiAuthenticator : CardAuthenticator {
        var nextResult: (Cipher?) -> DeviceAuthResult = { cipher -> DeviceAuthResult.Succeeded(cipher) }
        var cryptoCallCount: Int = 0
        var nonCryptoCallCount: Int = 0

        fun resetCounts() {
            cryptoCallCount = 0
            nonCryptoCallCount = 0
        }

        override fun authenticate(
            title: String,
            subtitle: String,
            decryptCipher: Cipher?,
            onResult: (DeviceAuthResult) -> Unit,
        ) {
            cryptoCallCount += 1
            onResult(nextResult(decryptCipher))
        }

        override fun authenticateWithoutCrypto(
            title: String,
            subtitle: String,
            onResult: (DeviceAuthResult) -> Unit,
        ) {
            nonCryptoCallCount += 1
            onResult(nextResult(null))
        }
    }

    private val prompts = VisibilityPromptText(
        title = "Update card visibility",
        subtitleGeneral = "Verify to apply card visibility changes",
    )

    @Test
    fun defaultsAuthGatingAllTogglesBackPreservationAndColdStartAcrossStackedAndCenteredFronts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storageDir = File(context.cacheDir, "wallet-visibility-ui-${UUID.randomUUID()}")
        val frontCipher = InMemoryFrontCipher()
        val paymentProtector = InMemoryPaymentKeyProtector()
        val repo = WalletRepository(storageDir, frontCipher, paymentProtector)
        val store = CardVisibilityStore(storageDir)
        val authenticator = ScriptedUiAuthenticator()
        val controller = RevealSessionController()

        val expiredCard = repo.saveCard(
            NewCardInput(
                label = "Travel Visa",
                number = "4000123456789010",
                expiryMonth = 1,
                expiryYear = 20,
                network = CardNetwork.VISA,
                colorArgb = 0xFF1F3B52L,
                cardholderName = "Amira Hassan",
                cvv = "432",
                tags = listOf("Travel", "Debit"),
            ),
        )
        val namelessCard = repo.saveCard(
            NewCardInput(
                label = "Plain Meeza",
                number = "5078030000009020",
                expiryMonth = 12,
                expiryYear = 31,
                network = CardNetwork.MEEZA,
                colorArgb = 0xFF5A2E42L,
                cardholderName = null,
                cvv = "987",
                tags = listOf("Prepaid"),
            ),
        )

        var cards by mutableStateOf(repo.loadFronts())
        var visibility by mutableStateOf(store.load())

        val coordinator = CardVisibilityCoordinator(
            visibilityStore = store,
            isSecureAuthAvailable = { true },
            authenticator = authenticator,
            prompts = prompts,
            onStateApplied = { nextVisibility, updatedFronts ->
                visibility = nextVisibility
                if (updatedFronts != null) cards = updatedFronts
            },
        )

        val forbidden = arrayOf(
            "4000", "9010", "5078", "9020",
            "01/20", "12/31", "Expired", "expired",
            "432", "987",
        )

        try {
            composeRule.setContent {
                GeebTheme {
                    WalletScreen(
                        ownerCards = cards,
                        demoCards = DemoCards.entries,
                        visibility = visibility,
                        revealController = controller,
                        currentMonth = YearMonth.of(2026, 6),
                        onRenameTag = { oldName, newName -> repo.renameTag(oldName, newName) },
                        onDeleteTag = { tagName -> repo.deleteTag(tagName) },
                        onRequestVisibilityChange = { requested, onResult ->
                            coordinator.requestVisibilityChange(
                                current = visibility,
                                requested = requested,
                                cards = cards,
                                onResult = onResult,
                            )
                        },
                        onRequestFlipCard = { card ->
                            val generation = controller.beginAuthentication(card.id) ?: return@WalletScreen
                            val details = repo.decryptPaymentDetails(card.id, repo.prepareRevealCipher())
                            controller.onAuthenticationSucceeded(generation, details)
                        },
                    )
                }
            }

            // 1. Default visibility: label, network, chip, tags ON; cardholder name OFF.
            assertEquals(CardFrontVisibility(), visibility)
            assertDescendantCount("card_front_${expiredCard.id}", "card_front_label", 1)
            assertDescendantCount("card_front_${expiredCard.id}", "card_front_network", 1)
            assertDescendantCount("card_front_${expiredCard.id}", "card_front_chip", 1)
            assertDescendantCount("card_front_${expiredCard.id}", "card_front_tags", 1)
            assertDescendantCount("card_front_${expiredCard.id}", "card_front_cardholder", 0)
            assertCardExcludes(expiredCard.id, "Amira Hassan")
            composeRule.assertNoPaymentLeak(*forbidden)

            // Check centered front defaults too.
            openCard(expiredCard.id)
            assertDescendantCount("centered_card_front", "card_front_label", 1)
            assertDescendantCount("centered_card_front", "card_front_network", 1)
            assertDescendantCount("centered_card_front", "card_front_chip", 1)
            assertDescendantCount("centered_card_front", "card_front_tags", 1)
            assertDescendantCount("centered_card_front", "card_front_cardholder", 0)
            composeRule.assertNoPaymentLeak(*forbidden)
            closeCenteredCard()

            // 2. Open Settings -> Card visibility sub-screen: fictitious preview only, Apply hidden initially.
            composeRule.onNodeWithTag("settings_button").performClick()
            composeRule.onNodeWithTag("settings_nav_visibility").performClick()
            composeRule.onNodeWithTag("visibility_preview_card").assertIsDisplayed()
            composeRule.onNodeWithTag("visibility_apply_button").assertDoesNotExist()
            composeRule.onNodeWithTag("visibility_toggle_card_label").assertIsOn()
            composeRule.onNodeWithTag("visibility_toggle_network_logo").assertIsOn()
            composeRule.onNodeWithTag("visibility_toggle_chip").assertIsOn()
            composeRule.onNodeWithTag("visibility_toggle_tags").assertIsOn()
            composeRule.onNodeWithTag("visibility_toggle_cardholder_name").assertIsOff()

            // Preview uses fictitious card only, never real cardholder or card label.
            val initialPreview = collectSemanticsStrings(
                composeRule.onNodeWithTag("visibility_preview_card").fetchSemanticsNode(),
            ).joinToString(" ")
            assertFalse("Preview must not expose real owner card label", initialPreview.contains("Travel Visa"))
            assertFalse("Preview must hide sample cardholder by default", initialPreview.contains("Sample Holder"))
            assertFalse("Preview must never expose real owner cardholder", initialPreview.contains("Amira Hassan"))

            // Draft toggle updates preview immediately with zero prompts, and reverting hides Apply again.
            authenticator.resetCounts()
            composeRule.onNodeWithTag("visibility_toggle_cardholder_name").performScrollTo().performClick()
            composeRule.onNodeWithTag("visibility_toggle_cardholder_name").assertIsOn()
            val draftPreview = collectSemanticsStrings(
                composeRule.onNodeWithTag("visibility_preview_card").fetchSemanticsNode(),
            ).joinToString(" ")
            assertTrue("Preview must show sample cardholder when drafted ON", draftPreview.contains("Sample Holder"))
            assertFalse("Preview must never expose real owner cardholder", draftPreview.contains("Amira Hassan"))
            composeRule.onNodeWithTag("visibility_apply_button").assertIsDisplayed()
            assertEquals(0, authenticator.nonCryptoCallCount)
            assertFalse(store.load().showCardholderName)

            composeRule.onNodeWithTag("visibility_toggle_cardholder_name").performScrollTo().performClick()
            composeRule.onNodeWithTag("visibility_toggle_cardholder_name").assertIsOff()
            composeRule.onNodeWithTag("visibility_apply_button").assertDoesNotExist()
            assertEquals(0, authenticator.nonCryptoCallCount)

            // Leaving Card visibility via Back discards unapplied draft without prompting.
            composeRule.onNodeWithTag("visibility_toggle_chip").performScrollTo().performClick()
            composeRule.onNodeWithTag("visibility_apply_button").assertIsDisplayed()
            composeRule.onNodeWithTag("settings_back").performClick()
            composeRule.onNodeWithTag("settings_nav_visibility").performClick()
            composeRule.onNodeWithTag("visibility_toggle_chip").assertIsOn()
            composeRule.onNodeWithTag("visibility_apply_button").assertDoesNotExist()
            assertTrue(store.load().showChip)
            assertEquals(0, authenticator.nonCryptoCallCount)

            // Cancelled auth leaves saved settings and real cards unchanged, draft stays ready for retry.
            composeRule.onNodeWithTag("visibility_toggle_cardholder_name").performScrollTo().performClick()
            composeRule.onNodeWithTag("visibility_toggle_chip").performScrollTo().performClick()
            authenticator.nextResult = { DeviceAuthResult.Cancelled }
            composeRule.onNodeWithTag("visibility_apply_button").performClick()
            composeRule.onNodeWithTag("visibility_toggle_cardholder_name").assertIsOn()
            composeRule.onNodeWithTag("visibility_toggle_chip").assertIsOff()
            composeRule.onNodeWithTag("settings_visibility_notice").assertIsDisplayed()
            composeRule.onNodeWithTag("visibility_apply_button").assertIsDisplayed()
            assertFalse(store.load().showCardholderName)
            assertTrue(store.load().showChip)

            // Failed auth also retains saved settings untouched.
            authenticator.nextResult = { DeviceAuthResult.Failed(RevealStatusNotice.AUTH_FAILED) }
            composeRule.onNodeWithTag("visibility_apply_button").performClick()
            composeRule.onNodeWithTag("settings_visibility_notice").assertIsDisplayed()
            assertFalse(store.load().showCardholderName)
            assertTrue(store.load().showChip)
            assertFalse(visibility.showCardholderName)
            assertTrue(visibility.showChip)

            // 3. Approve the whole batch (cardholder ON + chip OFF): exactly 1 non-crypto prompt.
            authenticator.resetCounts()
            authenticator.nextResult = { cipher -> DeviceAuthResult.Succeeded(cipher) }
            composeRule.onNodeWithTag("visibility_apply_button").performClick()
            composeRule.onNodeWithTag("visibility_apply_button").assertDoesNotExist()
            assertTrue(store.load().showCardholderName)
            assertFalse(store.load().showChip)
            assertEquals(1, authenticator.nonCryptoCallCount)
            assertEquals(0, authenticator.cryptoCallCount)

            // Back to Settings root, then back to Wallet.
            composeRule.onNodeWithTag("settings_back").performClick()
            composeRule.onNodeWithTag("settings_back").performClick()
            assertDescendantCount("card_front_${expiredCard.id}", "card_front_cardholder", 1)
            assertDescendantCount("card_front_${expiredCard.id}", "card_front_chip", 0)
            assertCardContains(expiredCard.id, "Amira Hassan")
            assertDescendantCount("card_front_${namelessCard.id}", "card_front_cardholder", 0)
            composeRule.assertNoPaymentLeak(*forbidden)

            openCard(expiredCard.id)
            assertDescendantCount("centered_card_front", "card_front_cardholder", 1)
            assertDescendantCount("centered_card_front", "card_front_chip", 0)
            composeRule.assertNoPaymentLeak(*forbidden)
            closeCenteredCard()

            // 4. Turn off all remaining visible fields together in ONE batch (1 prompt total).
            composeRule.onNodeWithTag("settings_button").performClick()
            composeRule.onNodeWithTag("settings_nav_visibility").performClick()
            authenticator.resetCounts()
            listOf(
                "visibility_toggle_card_label",
                "visibility_toggle_network_logo",
                "visibility_toggle_tags",
                "visibility_toggle_cardholder_name",
            ).forEach { tag ->
                composeRule.onNodeWithTag(tag).performScrollTo().performClick()
                composeRule.onNodeWithTag(tag).assertIsOff()
            }
            assertEquals(0, authenticator.nonCryptoCallCount)
            composeRule.onNodeWithTag("visibility_apply_button").performClick()
            composeRule.onNodeWithTag("visibility_apply_button").assertDoesNotExist()
            assertEquals(1, authenticator.nonCryptoCallCount)
            assertEquals(0, authenticator.cryptoCallCount)

            // Simulate cold start reload from disk.
            val reloadedVisibility = CardVisibilityStore(storageDir).load()
            val reloadedCards = WalletRepository(storageDir, frontCipher, paymentProtector).loadFronts()
            assertFalse(reloadedVisibility.showCardLabel)
            assertFalse(reloadedVisibility.showNetworkLogo)
            assertFalse(reloadedVisibility.showChip)
            assertFalse(reloadedVisibility.showTags)
            assertFalse(reloadedVisibility.showCardholderName)
            // Name stays encrypted in wallet_fronts.enc while hidden from UI/semantics.
            assertEquals("Amira Hassan", reloadedCards.first { it.id == expiredCard.id }.cardholderName)
            val diskBytes = storageDir.listFiles().orEmpty()
                .joinToString("\n") { it.readBytes().toString(Charsets.ISO_8859_1) }
            assertFalse(diskBytes.contains("Amira Hassan"))
            assertFalse(diskBytes.contains("4000123456789010"))
            assertFalse(diskBytes.contains("432"))

            composeRule.onNodeWithTag("settings_back").performClick()
            composeRule.onNodeWithTag("settings_back").performClick()
            composeRule.runOnIdle {
                visibility = reloadedVisibility
                cards = reloadedCards
            }
            composeRule.waitForIdle()

            // Stacked front hides all toggled fields and excludes cardholder name from semantics.
            listOf(expiredCard.id, namelessCard.id).forEach { cardId ->
                assertDescendantCount("card_front_$cardId", "card_front_label", 0)
                assertDescendantCount("card_front_$cardId", "card_front_network", 0)
                assertDescendantCount("card_front_$cardId", "card_front_chip", 0)
                assertDescendantCount("card_front_$cardId", "card_front_tags", 0)
                assertDescendantCount("card_front_$cardId", "card_front_cardholder", 0)
                assertCardExcludes(cardId, "Amira Hassan")
            }
            composeRule.assertNoPaymentLeak(*forbidden, "Amira Hassan")

            // Centered front hides all toggled fields too, while authenticated back still shows name & expiry warning.
            openCard(expiredCard.id)
            assertDescendantCount("centered_card_front", "card_front_label", 0)
            assertDescendantCount("centered_card_front", "card_front_network", 0)
            assertDescendantCount("centered_card_front", "card_front_chip", 0)
            assertDescendantCount("centered_card_front", "card_front_tags", 0)
            assertDescendantCount("centered_card_front", "card_front_cardholder", 0)
            composeRule.assertNoPaymentLeak(*forbidden, "Amira Hassan")

            composeRule.onNodeWithTag("flip_card_button").performClick()
            composeRule.onNodeWithTag("card_back_cardholder_name", useUnmergedTree = true).assertIsDisplayed()
            composeRule.onNodeWithTag("card_back_expired_badge", useUnmergedTree = true).assertIsDisplayed()
            closeCenteredCard()

            // 5. Re-enabling Cardholder Name restores the preserved name immediately with 1 prompt.
            composeRule.onNodeWithTag("settings_button").performClick()
            composeRule.onNodeWithTag("settings_nav_visibility").performClick()
            authenticator.resetCounts()
            composeRule.onNodeWithTag("visibility_toggle_cardholder_name").performScrollTo().performClick()
            composeRule.onNodeWithTag("visibility_apply_button").performClick()
            assertEquals(1, authenticator.nonCryptoCallCount)
            assertEquals(0, authenticator.cryptoCallCount)
            composeRule.onNodeWithTag("settings_back").performClick()
            composeRule.onNodeWithTag("settings_back").performClick()
            assertDescendantCount("card_front_${expiredCard.id}", "card_front_cardholder", 1)
            assertCardContains(expiredCard.id, "Amira Hassan")
            assertDescendantCount("card_front_${namelessCard.id}", "card_front_cardholder", 0)
            composeRule.assertNoPaymentLeak(*forbidden)
        } finally {
            storageDir.deleteRecursively()
        }
    }

    @Test
    fun midFlipAnimationDoesNotLeakPaymentDetailsExpiryWarningOrCvv() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storageDir = File(context.cacheDir, "wallet-visibility-flip-${UUID.randomUUID()}")
        val repo = WalletRepository(storageDir, InMemoryFrontCipher(), InMemoryPaymentKeyProtector())
        val controller = RevealSessionController()

        val card = repo.saveCard(
            NewCardInput(
                label = "Flip Guard",
                number = "4000123456789010",
                expiryMonth = 1,
                expiryYear = 20,
                network = CardNetwork.VISA,
                cardholderName = "Amira Hassan",
                cvv = "432",
                tags = listOf("Debit"),
            ),
        )
        val forbidden = arrayOf("4000", "9010", "01/20", "Expired", "expired", "432", "Amira Hassan")

        try {
            composeRule.setContent {
                GeebTheme {
                    WalletScreen(
                        ownerCards = repo.loadFronts(),
                        demoCards = DemoCards.entries,
                        visibility = CardFrontVisibility(showCardholderName = false),
                        revealController = controller,
                        currentMonth = YearMonth.of(2026, 6),
                        onRequestFlipCard = { target ->
                            val generation = controller.beginAuthentication(target.id) ?: return@WalletScreen
                            val details = repo.decryptPaymentDetails(target.id, repo.prepareRevealCipher())
                            controller.onAuthenticationSucceeded(generation, details)
                        },
                    )
                }
            }

            openCard(card.id)
            composeRule.assertNoPaymentLeak(*forbidden)

            composeRule.mainClock.autoAdvance = false
            composeRule.onNodeWithTag("flip_card_button").performClick()
            // Advance 80ms (well before halfway of the 320ms flip): back must still be absent.
            composeRule.mainClock.advanceTimeBy(80L)
            composeRule.assertNoPaymentLeak(*forbidden)
            composeRule.mainClock.advanceTimeBy(400L)
            composeRule.onNodeWithTag("card_back_cardholder_name", useUnmergedTree = true).assertIsDisplayed()
            composeRule.onNodeWithTag("card_back_expired_badge", useUnmergedTree = true).assertIsDisplayed()
        } finally {
            composeRule.mainClock.autoAdvance = true
            storageDir.deleteRecursively()
        }
    }

    private fun openCard(cardId: String) {
        // Click the visible top peek strip so overlapped cards are hit accurately.
        composeRule.onNodeWithTag("card_front_$cardId").performTouchInput {
            click(percentOffset(0.5f, 0.12f))
        }
        composeRule.onNodeWithTag("centered_card_front").assertIsDisplayed()
    }

    private fun closeCenteredCard() {
        Espresso.pressBack()
        composeRule.waitForIdle()
    }

    private fun assertDescendantCount(parentTag: String, childTag: String, expected: Int) {
        val count = collectDescendantTags(
            composeRule.onNodeWithTag(parentTag, useUnmergedTree = true).fetchSemanticsNode(),
        ).count { it == childTag }
        assertEquals(
            "Expected $expected node(s) tagged '$childTag' inside '$parentTag', found $count",
            expected,
            count,
        )
    }

    private fun collectDescendantTags(node: androidx.compose.ui.semantics.SemanticsNode): List<String> {
        val tags = mutableListOf<String>()
        if (androidx.compose.ui.semantics.SemanticsProperties.TestTag in node.config) {
            tags += node.config[androidx.compose.ui.semantics.SemanticsProperties.TestTag]
        }
        node.children.forEach { tags += collectDescendantTags(it) }
        return tags
    }

    private fun assertCardContains(cardId: String, expected: String) {
        val description = collectSemanticsStrings(
            composeRule.onNodeWithTag("card_front_$cardId").fetchSemanticsNode(),
        ).joinToString(" ")
        assertTrue("Expected '$expected' in card $cardId description: '$description'", description.contains(expected))
    }

    private fun assertCardExcludes(cardId: String, forbidden: String) {
        val description = collectSemanticsStrings(
            composeRule.onNodeWithTag("card_front_$cardId").fetchSemanticsNode(),
        ).joinToString(" ")
        assertFalse("Expected '$forbidden' excluded from card $cardId description: '$description'", description.contains(forbidden))
    }
}
