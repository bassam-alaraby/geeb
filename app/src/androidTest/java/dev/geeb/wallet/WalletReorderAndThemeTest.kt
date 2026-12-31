package dev.geeb.wallet

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.geeb.wallet.data.PaymentKeyProtector
import dev.geeb.wallet.data.RenameTagResult
import dev.geeb.wallet.data.ThemePreferencesStore
import dev.geeb.wallet.data.WalletRepository
import dev.geeb.wallet.demo.DemoCards
import dev.geeb.wallet.model.AppThemeMode
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardNetwork
import dev.geeb.wallet.model.NewCardInput
import dev.geeb.wallet.security.RevealSessionController
import dev.geeb.wallet.ui.theme.GeebTheme
import dev.geeb.wallet.ui.wallet.WalletScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import javax.crypto.Cipher

@RunWith(AndroidJUnit4::class)
class WalletReorderAndThemeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun longPressAndDragReordersWithoutAuthSurvivesInspectionAndColdStartAndRevealsMatchingBack() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storageDir = File(context.cacheDir, "wallet-reorder-ui-${UUID.randomUUID()}")
        val frontCipher = InMemoryFrontCipher()
        val delegateProtector = InMemoryPaymentKeyProtector()
        var paymentDecryptAccessCount = 0
        val paymentProtector = object : PaymentKeyProtector by delegateProtector {
            override fun prepareDecryptCipher(): Cipher {
                paymentDecryptAccessCount += 1
                return delegateProtector.prepareDecryptCipher()
            }

            override fun unwrapDek(wrappedDek: ByteArray, unlockedCipher: Cipher): ByteArray {
                paymentDecryptAccessCount += 1
                return delegateProtector.unwrapDek(wrappedDek, unlockedCipher)
            }
        }
        var activeRepo = WalletRepository(storageDir, frontCipher, paymentProtector)
        val first = activeRepo.saveCard(
            NewCardInput(
                label = "Alpha Travel",
                number = "4000123456789001",
                expiryMonth = 8,
                expiryYear = 29,
                network = CardNetwork.VISA,
                colorArgb = 0xFF1E3A5FL,
                cardholderName = "Nadia Mansour",
                cvv = "111",
                tags = listOf("Travel", "Debit"),
            ),
        )
        val second = activeRepo.saveCard(
            NewCardInput(
                label = "Beta Groceries",
                number = "5555444433339002",
                expiryMonth = 9,
                expiryYear = 29,
                network = CardNetwork.MASTERCARD,
                colorArgb = 0xFF3E5F47L,
                cardholderName = "Omar Farouk",
                cvv = "222",
                tags = listOf("Debit"),
            ),
        )
        val third = activeRepo.saveCard(
            NewCardInput(
                label = "Gamma Meeza",
                number = "5078030000009003",
                expiryMonth = 10,
                expiryYear = 30,
                network = CardNetwork.MEEZA,
                colorArgb = 0xFF6B3F46L,
                cardholderName = "Salma Adel",
                cvv = "333",
                tags = listOf("Prepaid"),
            ),
        )

        var cards by mutableStateOf(activeRepo.loadFronts())
        var authRequestCount = 0
        val controller = RevealSessionController()

        val forbiddenDigits = arrayOf(
            "4000", "9001", "111", "08/29",
            "5555", "9002", "222", "09/29",
            "5078", "9003", "333", "10/30",
        )

        try {
            composeRule.setContent {
                GeebTheme {
                    WalletScreen(
                        ownerCards = cards,
                        demoCards = DemoCards.entries,
                        revealController = controller,
                        onReorderCards = { orderedIds ->
                            cards = activeRepo.reorderCards(orderedIds)
                        },
                        onRequestFlipCard = { card ->
                            authRequestCount += 1
                            val generation = controller.beginAuthentication(card.id) ?: return@WalletScreen
                            val details = activeRepo.decryptPaymentDetails(
                                card.id,
                                activeRepo.prepareRevealCipher(),
                            )
                            controller.onAuthenticationSucceeded(generation, details)
                        },
                    )
                }
            }

            // Verify initial vertical order matches [first, second, third].
            assertVerticalOrder(first.id, second.id, third.id)
            composeRule.assertNoPaymentLeak(*forbiddenDigits)

            // Long-press the first card near its visible peek strip and drag it below the third card.
            val dragDistancePx = with(composeRule.density) { 180.dp.toPx() }
            composeRule.onNodeWithTag("card_front_${first.id}").performTouchInput {
                val start = Offset(x = center.x, y = 40f)
                down(start)
                advanceEventTime(viewConfiguration.longPressTimeoutMillis + 150L)
                val steps = 8
                repeat(steps) { step ->
                    val nextY = start.y + (dragDistancePx * (step + 1) / steps)
                    moveTo(Offset(x = start.x, y = nextY))
                    advanceEventTime(30L)
                }
                up()
            }
            composeRule.waitForIdle()

            // Dragging must NEVER trigger authentication or open centered inspection.
            assertEquals("Dragging must not request authentication", 0, authRequestCount)
            assertEquals("Dragging must not touch payment key", 0, paymentDecryptAccessCount)
            composeRule.onAllNodesWithTag("centered_card_front")
                .fetchSemanticsNodes()
                .also { assertTrue("Drag must not open centered card inspection", it.isEmpty()) }

            // UI reflects new order [second, third, first].
            assertVerticalOrder(second.id, third.id, first.id)

            // Normal tap on a card's visible peek strip still inspects it without authentication, and order survives return.
            composeRule.onNodeWithTag("card_front_${third.id}").performTouchInput {
                click(percentOffset(0.5f, 0.12f))
            }
            composeRule.onNodeWithTag("centered_card_front").assertIsDisplayed()
            assertEquals("Inspecting card front must not request authentication", 0, authRequestCount)
            Espresso.pressBack()
            composeRule.waitForIdle()
            assertVerticalOrder(second.id, third.id, first.id)

            // Simulate cold start with a fresh repository instance.
            activeRepo = WalletRepository(storageDir, frontCipher, paymentProtector)
            val reloaded = activeRepo.loadFronts()
            assertEquals(listOf(second.id, third.id, first.id), reloaded.map { it.id })
            assertEquals(listOf(second.colorArgb, third.colorArgb, first.colorArgb), reloaded.map { it.colorArgb })
            assertEquals(listOf(second.tags, third.tags, first.tags), reloaded.map { it.tags })
            assertEquals(0, paymentDecryptAccessCount)

            composeRule.runOnIdle { cards = reloaded }
            composeRule.waitForIdle()
            assertVerticalOrder(second.id, third.id, first.id)

            // Verify each front reveals its OWN matching back after reorder + restart.
            val expectedBacks = listOf(
                second.id to Triple("5555", "Omar Farouk", "222"),
                third.id to Triple("5078", "Salma Adel", "333"),
                first.id to Triple("4000", "Nadia Mansour", "111"),
            )
            for ((index, entry) in expectedBacks.withIndex()) {
                val (cardId, expected) = entry
                val peekOffsetY = if (index == expectedBacks.lastIndex) 0.5f else 0.12f
                composeRule.onNodeWithTag("card_front_$cardId").performTouchInput {
                    click(percentOffset(0.5f, peekOffsetY))
                }
                composeRule.onNodeWithTag("flip_card_button").performClick()
                composeRule.waitForIdle()
                val backStrings = collectSemanticsStrings(
                    composeRule.onNodeWithTag("centered_card_front").assertIsDisplayed().fetchSemanticsNode(),
                ).joinToString(" ")
                assertTrue("Expected number fragment ${expected.first} in $backStrings", backStrings.contains(expected.first))
                assertTrue("Expected cardholder ${expected.second} in $backStrings", backStrings.contains(expected.second))
                assertTrue("Expected CVV ${expected.third} in $backStrings", backStrings.contains(expected.third))
                Espresso.pressBack()
                composeRule.waitForIdle()
            }
            assertEquals(3, authRequestCount)
        } finally {
            storageDir.deleteRecursively()
        }
    }

    @Test
    fun longPressWithoutDraggingDoesNotOpenCardOrTriggerAuth() {
        val first = CardFront("card-a", "First", CardNetwork.VISA, 0xFF1E3A5FL)
        val second = CardFront("card-b", "Second", CardNetwork.MASTERCARD, 0xFF3E5F47L)
        var reorderCalls = 0
        var authCalls = 0
        val controller = RevealSessionController()

        composeRule.setContent {
            GeebTheme {
                WalletScreen(
                    ownerCards = listOf(first, second),
                    demoCards = DemoCards.entries,
                    revealController = controller,
                    onReorderCards = { reorderCalls += 1 },
                    onRequestFlipCard = { authCalls += 1 },
                )
            }
        }

        // Long-press and lift without moving.
        composeRule.onNodeWithTag("card_front_${first.id}").performTouchInput {
            val start = Offset(x = center.x, y = 40f)
            down(start)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 150L)
            up()
        }
        composeRule.waitForIdle()

        assertEquals(0, reorderCalls)
        assertEquals(0, authCalls)
        assertTrue(composeRule.onAllNodesWithTag("centered_card_front").fetchSemanticsNodes().isEmpty())

        // Subsequent normal tap on the visible peek strip still opens the card front without auth.
        composeRule.onNodeWithTag("card_front_${first.id}").performTouchInput {
            click(percentOffset(0.5f, 0.12f))
        }
        composeRule.onNodeWithTag("centered_card_front").assertIsDisplayed()
        assertEquals(0, authCalls)
    }

    @Test
    fun filteredAndDemoStacksDisableReorderWithoutDroppingHiddenCards() {
        val cardA = CardFront("a", "Travel One", CardNetwork.VISA, 0xFF1E3A5FL, tags = listOf("Travel"))
        val cardB = CardFront("b", "Daily Only", CardNetwork.MASTERCARD, 0xFF3E5F47L, tags = listOf("Daily"))
        val cardC = CardFront("c", "Travel Two", CardNetwork.MEEZA, 0xFF6B3F46L, tags = listOf("Travel"))
        var reorderCalls = 0
        var authCalls = 0
        var cards by mutableStateOf(listOf(cardA, cardB, cardC))

        composeRule.setContent {
            GeebTheme {
                WalletScreen(
                    ownerCards = cards,
                    demoCards = DemoCards.entries,
                    onReorderCards = { orderedIds ->
                        reorderCalls += 1
                        cards = orderedIds.mapNotNull { id -> cards.firstOrNull { it.id == id } }
                    },
                    onRequestFlipCard = { authCalls += 1 },
                )
            }
        }

        // Apply tag filter so only [cardA, cardC] are visible (cardB is hidden).
        composeRule.onNodeWithTag("tag_filter_travel").performClick()
        val dragDistancePx = with(composeRule.density) { 120.dp.toPx() }
        composeRule.onNodeWithTag("card_front_${cardA.id}").performTouchInput {
            val start = Offset(x = center.x, y = 40f)
            down(start)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 150L)
            moveTo(Offset(x = start.x, y = start.y + dragDistancePx))
            advanceEventTime(40L)
            up()
        }
        composeRule.waitForIdle()

        assertEquals("Filtered stack must not reorder", 0, reorderCalls)
        assertEquals(listOf(cardA.id, cardB.id, cardC.id), cards.map { it.id })
        assertEquals(0, authCalls)

        // Demo mode also ignores reorder gestures.
        cards = emptyList()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("demo_open_button").performClick()
        composeRule.onNodeWithTag("card_front_demo-travel").performTouchInput {
            val start = Offset(x = center.x, y = 40f)
            down(start)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 150L)
            moveTo(Offset(x = start.x, y = start.y + dragDistancePx))
            advanceEventTime(40L)
            up()
        }
        composeRule.waitForIdle()

        assertEquals("Demo stack must not persist reorder", 0, reorderCalls)
        assertEquals(0, authCalls)
    }

    @Test
    fun themeSettingDefaultsToSystemPersistsExplicitChoicesAndKeepsReadableContrast() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storageDir = File(context.cacheDir, "wallet-theme-ui-${UUID.randomUUID()}")
        val store = ThemePreferencesStore(storageDir)
        var themeMode by mutableStateOf(store.load())
        var resolvedScheme by mutableStateOf<ColorScheme?>(null)
        var authCalls = 0
        val cards = listOf(
            CardFront("t1", "Travel Card", CardNetwork.VISA, 0xFF1E3A5FL, tags = listOf("Travel")),
            CardFront("t2", "Everyday Card", CardNetwork.MASTERCARD, 0xFF3E5F47L, tags = listOf("Daily")),
        )

        try {
            composeRule.setContent {
                GeebTheme(themeMode = themeMode) {
                    resolvedScheme = MaterialTheme.colorScheme
                    WalletScreen(
                        ownerCards = cards,
                        demoCards = DemoCards.entries,
                        onRenameTag = { _, _ -> RenameTagResult.NotFound },
                        onDeleteTag = { false },
                        onRequestFlipCard = { authCalls += 1 },
                        themeMode = themeMode,
                        onThemeModeChange = { next ->
                            store.save(next)
                            themeMode = next
                        },
                    )
                }
            }

            // Open Settings without authentication.
            composeRule.onNodeWithTag("settings_button").performClick()
            composeRule.onNodeWithTag("settings_theme_section").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("theme_option_system").performScrollTo().assertIsSelected()
            composeRule.onNodeWithTag("theme_option_light").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("theme_option_dark").performScrollTo().assertIsDisplayed()
            assertEquals(0, authCalls)

            // Switch to Dark mode and verify persistence, dark surface luminance, and contrast.
            composeRule.onNodeWithTag("theme_option_dark").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("theme_option_dark").assertIsSelected()
            assertEquals(AppThemeMode.DARK, ThemePreferencesStore(storageDir).load())
            val darkScheme = resolvedScheme!!
            assertTrue("Expected dark background luminance, got ${darkScheme.background.luminance()}", darkScheme.background.luminance() < 0.15f)
            assertReadableContrast("Dark onBackground/background", darkScheme.onBackground, darkScheme.background)
            assertReadableContrast("Dark onSurface/surfaceContainerLow", darkScheme.onSurface, darkScheme.surfaceContainerLow)
            assertReadableContrast("Dark onSurfaceVariant/surfaceContainerLow", darkScheme.onSurfaceVariant, darkScheme.surfaceContainerLow)
            assertReadableContrast("Dark onPrimary/primary", darkScheme.onPrimary, darkScheme.primary)

            // Switch to Light mode and verify persistence, light surface luminance, and contrast.
            composeRule.onNodeWithTag("theme_option_light").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("theme_option_light").assertIsSelected()
            assertEquals(AppThemeMode.LIGHT, ThemePreferencesStore(storageDir).load())
            val lightScheme = resolvedScheme!!
            assertTrue("Expected light background luminance, got ${lightScheme.background.luminance()}", lightScheme.background.luminance() > 0.7f)
            assertReadableContrast("Light onBackground/background", lightScheme.onBackground, lightScheme.background)
            assertReadableContrast("Light onSurface/surfaceContainerLow", lightScheme.onSurface, lightScheme.surfaceContainerLow)
            assertReadableContrast("Light onSurfaceVariant/surfaceContainerLow", lightScheme.onSurfaceVariant, lightScheme.surfaceContainerLow)
            assertReadableContrast("Light onPrimary/primary", lightScheme.onPrimary, lightScheme.primary)

            // Return to Wallet and confirm card order, identity, and colors remain intact.
            composeRule.onNodeWithTag("settings_back").performClick()
            composeRule.waitForIdle()
            assertVerticalOrder("t1", "t2")
            assertEquals(0, authCalls)
            val firstDesc = composeRule.onNodeWithTag("card_front_t1")
                .fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ContentDescription)
                ?.joinToString(" ")
                .orEmpty()
            assertTrue("Card label should stay visible after theme switch: $firstDesc", firstDesc.contains("Travel Card"))
            composeRule.onNodeWithText("Geeb").assertIsDisplayed()

            // Return to Settings and switch back to System mode.
            composeRule.onNodeWithTag("settings_button").performClick()
            composeRule.onNodeWithTag("theme_option_system").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("theme_option_system").assertIsSelected()
            assertEquals(AppThemeMode.SYSTEM, ThemePreferencesStore(storageDir).load())
            assertEquals(0, authCalls)
        } finally {
            storageDir.deleteRecursively()
        }
    }

    @Test
    fun aboutGroupHostsUpdatesEntryAndOpensExternalSupportAndSourceLinksOncePerTap() {
        var supportClicks = 0
        var sourceClicks = 0
        var updatesClicks = 0
        val cards = listOf(
            CardFront("s1", "Travel Card", CardNetwork.VISA, 0xFF1E3A5FL, tags = listOf("Travel")),
        )

        composeRule.setContent {
            GeebTheme {
                WalletScreen(
                    ownerCards = cards,
                    demoCards = DemoCards.entries,
                    onRenameTag = { _, _ -> RenameTagResult.NotFound },
                    onDeleteTag = { false },
                    onThemeModeChange = {},
                    onOpenSupport = { supportClicks += 1 },
                    onOpenSourceCode = { sourceClicks += 1 },
                    installedVersion = "0.1.0",
                    updateStatus = "Update available",
                    hasUpdateIndicator = true,
                    onOpenUpdates = { updatesClicks += 1 },
                )
            }
        }

        // Settings icon on wallet shows update availability indicator when provided.
        composeRule.onNodeWithTag("settings_update_indicator", useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNodeWithTag("settings_button").performClick()
        composeRule.onNodeWithTag("settings_group_appearance").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_group_wallet").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_group_about").assertIsDisplayed()

        val appearanceTop = composeRule.onNodeWithTag("settings_group_appearance").getUnclippedBoundsInRoot().top
        val walletTop = composeRule.onNodeWithTag("settings_group_wallet").getUnclippedBoundsInRoot().top
        val aboutTop = composeRule.onNodeWithTag("settings_group_about").getUnclippedBoundsInRoot().top
        assertTrue("Expected Wallet below Appearance: $walletTop vs $appearanceTop", walletTop > appearanceTop)
        assertTrue("Expected About below Wallet: $aboutTop vs $walletTop", aboutTop > walletTop)

        // Updates row displays version, status, indicator, and opens callback once.
        composeRule.onNodeWithTag("settings_updates_row").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_updates_version", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("settings_updates_indicator", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("v0.1.0", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Update available", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("settings_updates_row").performClick()
        assertEquals(1, updatesClicks)

        // Support Geeb row is marked external/optional and fires callback once per tap.
        composeRule.onNodeWithTag("support_on_paypal_button").assertIsDisplayed()
        val supportDescription = composeRule.onNodeWithTag("support_on_paypal_button")
            .fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
            .orEmpty()
        assertTrue("Expected PayPal external description: $supportDescription", supportDescription.contains("PayPal"))
        assertTrue("Expected optional mention: $supportDescription", supportDescription.contains("optional", ignoreCase = true))
        assertTrue("Expected browser mention: $supportDescription", supportDescription.contains("browser", ignoreCase = true))
        composeRule.onNodeWithTag("support_on_paypal_button").performClick()
        assertEquals(1, supportClicks)

        // Source code row is marked external and fires callback once per tap.
        composeRule.onNodeWithTag("settings_source_code_row").assertIsDisplayed()
        val sourceDescription = composeRule.onNodeWithTag("settings_source_code_row")
            .fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
            .orEmpty()
        assertTrue("Expected GitHub external description: $sourceDescription", sourceDescription.contains("GitHub"))
        assertTrue("Expected browser mention: $sourceDescription", sourceDescription.contains("browser", ignoreCase = true))
        composeRule.onNodeWithTag("settings_source_code_row").performClick()
        assertEquals(1, sourceClicks)
    }

    private fun assertVerticalOrder(vararg cardIds: String) {
        val tops = cardIds.map { id ->
            id to composeRule.onNodeWithTag("card_front_$id").getUnclippedBoundsInRoot().top.value
        }
        for (i in 0 until tops.lastIndex) {
            assertTrue(
                "Expected ${tops[i].first} (${tops[i].second}) above ${tops[i + 1].first} (${tops[i + 1].second})",
                tops[i].second < tops[i + 1].second,
            )
        }
    }

    private fun assertReadableContrast(label: String, foreground: Color, background: Color) {
        val l1 = maxOf(foreground.luminance(), background.luminance())
        val l2 = minOf(foreground.luminance(), background.luminance())
        val ratio = (l1 + 0.05f) / (l2 + 0.05f)
        assertTrue("Expected $label contrast >= 4.5, got $ratio", ratio >= 4.5f)
    }
}
