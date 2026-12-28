package dev.geeb.wallet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.geeb.wallet.data.WalletRepository
import dev.geeb.wallet.demo.DemoCards
import dev.geeb.wallet.model.CardFrontVisibility
import dev.geeb.wallet.model.DEFAULT_CARD_COLOR_ARGB
import dev.geeb.wallet.security.RevealSessionController
import dev.geeb.wallet.ui.components.CardColorArgbSemanticsKey
import dev.geeb.wallet.ui.components.formatHexColor
import dev.geeb.wallet.ui.theme.GeebTheme
import dev.geeb.wallet.ui.wallet.WalletScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WalletCardAppearanceTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun savesDefaultPresetAndCustomColorsWithLivePreviewAndPersistsAcrossRestart() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storageDir = File(context.cacheDir, "card-appearance-ui-${UUID.randomUUID()}")
        val frontCipher = InMemoryFrontCipher()
        val paymentProtector = InMemoryPaymentKeyProtector()
        var activeRepo = WalletRepository(storageDir, frontCipher, paymentProtector)
        var cards by mutableStateOf(activeRepo.loadFronts())
        val controller = RevealSessionController()

        try {
            composeRule.setContent {
                GeebTheme {
                    WalletScreen(
                        ownerCards = cards,
                        demoCards = DemoCards.entries,
                        revealController = controller,
                        onAddCard = { input ->
                            val saved = activeRepo.saveCard(input)
                            cards = cards + saved
                        },
                        onUpdateCard = { cardId, input ->
                            val updated = activeRepo.updateCard(cardId, input)
                                ?: error("Missing card during edit")
                            cards = cards.map { card -> if (card.id == updated.id) updated else card }
                        },
                        onRequestFlipCard = { card ->
                            val gen = controller.beginAuthentication(card.id) ?: return@WalletScreen
                            val unlocked = activeRepo.prepareRevealCipher()
                            val details = activeRepo.decryptPaymentDetails(card.id, unlocked)
                            controller.onAuthenticationSucceeded(gen, details)
                        },
                    )
                }
            }

            // 1. Cancel after picking a preset and custom color leaves the wallet empty.
            composeRule.onNodeWithTag("add_card_fab").performClick()
            assertEquals(DEFAULT_CARD_COLOR_ARGB, previewColorArgb())
            composeRule.onNodeWithTag("card_color_preset_forest").assertIsSelected()
            composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput("Temp Card")
            assertTrue(previewDescription().contains("Temp Card"))

            composeRule.onNodeWithTag("card_color_preset_navy").performScrollTo().performClick()
            assertEquals(0xFF1F3B52L, previewColorArgb())
            openCustomColorSheet()
            replaceHexInput("#C9D8CF")
            assertEquals(0xFFC9D8CFL, sheetPreviewColorArgb())
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("color_picker_apply").performClick()
            composeRule.waitForIdle()
            assertEquals(0xFFC9D8CFL, previewColorArgb())
            composeRule.onNodeWithTag("add_card_cancel").performClick()
            composeRule.waitForIdle()
            assertTrue(cards.isEmpty())
            assertTrue(activeRepo.loadFronts().isEmpty())

            // 2. Save a card with the default color.
            composeRule.onNodeWithTag("add_card_fab").performClick()
            assertEquals(DEFAULT_CARD_COLOR_ARGB, previewColorArgb())
            composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput("Default Card")
            composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput("4000123456789001")
            composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextInput("0829")
            composeRule.onNodeWithTag("input_card_cvv").performScrollTo().performTextInput("123")
            Espresso.closeSoftKeyboard()
            assertTrue(previewDescription().contains("Default Card"))
            assertEquals(DEFAULT_CARD_COLOR_ARGB, previewColorArgb())
            composeRule.assertNoPaymentLeak("4000123456789001", "4000 1234 5678 9001")
            val defaultPreviewStrings = collectSemanticsStrings(
                composeRule.onNodeWithTag("add_card_preview").fetchSemanticsNode(),
            )
            assertTrue(defaultPreviewStrings.none { it.contains("123") || it.contains("08/29") })
            composeRule.onNodeWithTag("add_card_save").performClick()
            composeRule.waitForIdle()

            // 3. Save a card with a preset color.
            composeRule.onNodeWithTag("add_card_fab").performClick()
            composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput("Preset Card")
            composeRule.onNodeWithTag("card_color_preset_plum").performScrollTo().performClick()
            composeRule.onNodeWithTag("card_color_preset_plum").assertIsSelected()
            assertTrue(previewDescription().contains("Preset Card"))
            assertEquals(0xFF5A2E42L, previewColorArgb())
            composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput("5555444433332222")
            composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextInput("0929")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("add_card_save").performClick()
            composeRule.waitForIdle()

            // 4. Save a card with a custom hex color picked via the modal bottom sheet.
            composeRule.onNodeWithTag("add_card_fab").performClick()
            composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput("Custom Card")
            composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput("4000123456789003")
            composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextInput("1029")
            composeRule.onNodeWithTag("input_card_cvv").performScrollTo().performTextInput("789")
            Espresso.closeSoftKeyboard()

            openCustomColorSheet()
            composeRule.onNodeWithTag("color_picker_sheet_title").assertIsDisplayed()
            composeRule.onNodeWithTag("color_picker_preview").assertIsDisplayed()
            composeRule.onNodeWithTag("color_picker_sv_box").assertIsDisplayed()
            composeRule.onNodeWithTag("color_picker_hue_bar").assertIsDisplayed()
            composeRule.onNodeWithTag("input_card_color_hex").assertIsDisplayed()
            composeRule.onNodeWithTag("color_picker_cancel").assertIsDisplayed()
            composeRule.onNodeWithTag("color_picker_apply").assertIsDisplayed().assertIsEnabled()

            // Sheet preview shows identifying details and zero payment details.
            val sheetPreviewStrings = collectSemanticsStrings(
                composeRule.onNodeWithTag("color_picker_preview").fetchSemanticsNode(),
            )
            assertTrue(sheetPreviewStrings.any { it.contains("Custom Card") })
            listOf("4000", "9003", "10/29", "1029", "789").forEach { secret ->
                assertTrue(
                    "Color picker preview leaked '$secret': $sheetPreviewStrings",
                    sheetPreviewStrings.none { it.contains(secret) },
                )
            }

            // Invalid hex shows inline error and disables Apply without altering form preview.
            replaceHexInput("#ZZZ")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("color_picker_hex_error").assertIsDisplayed()
            composeRule.onNodeWithText("Enter a 6-digit hex color like #1B5E3F.").assertIsDisplayed()
            composeRule.onNodeWithTag("color_picker_apply").assertIsNotEnabled()
            assertEquals(DEFAULT_CARD_COLOR_ARGB, previewColorArgb())

            // Tapping and dragging on Hue bar updates preview & hex live and re-enables Apply.
            val beforeHueDrag = sheetPreviewColorArgb()
            composeRule.onNodeWithTag("color_picker_hue_bar").performTouchInput {
                swipe(
                    start = percentOffset(0.10f, 0.5f),
                    end = percentOffset(0.62f, 0.5f),
                )
            }
            composeRule.waitForIdle()
            val afterHueDrag = sheetPreviewColorArgb()
            assertNotEquals(beforeHueDrag, afterHueDrag)
            assertEquals(formatHexColor(afterHueDrag), editableText("input_card_color_hex"))
            composeRule.onNodeWithTag("color_picker_apply").assertIsEnabled()

            // Vertical drag inside 2D SV box updates draft live and must NOT dismiss the sheet.
            composeRule.onNodeWithTag("color_picker_sv_box").performTouchInput {
                swipe(
                    start = percentOffset(0.85f, 0.15f),
                    end = percentOffset(0.85f, 0.85f),
                )
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("color_picker_sheet").assertIsDisplayed()
            val afterSvDrag = sheetPreviewColorArgb()
            assertNotEquals(afterHueDrag, afterSvDrag)
            assertEquals(formatHexColor(afterSvDrag), editableText("input_card_color_hex"))

            // Exact tap on top-right of SV box sets a bright saturated color live.
            composeRule.onNodeWithTag("color_picker_sv_box").performTouchInput {
                click(percentOffset(0.75f, 0.25f))
            }
            composeRule.waitForIdle()
            val afterSvTap = sheetPreviewColorArgb()
            assertNotEquals(afterSvDrag, afterSvTap)
            assertEquals(formatHexColor(afterSvTap), editableText("input_card_color_hex"))

            // Quick preset dot inside the sheet updates draft preview immediately.
            composeRule.onNodeWithTag("color_picker_quick_preset_burgundy").performClick()
            composeRule.waitForIdle()
            assertEquals(0xFF7A2832L, sheetPreviewColorArgb())
            assertEquals("#7A2832", editableText("input_card_color_hex"))

            // Exact custom mid-tone hex color updates sheet preview live and commits on Apply.
            val customColor = 0xFF70B870L
            replaceHexInput("#70B870")
            assertEquals(customColor, sheetPreviewColorArgb())
            composeRule.onNodeWithTag("color_picker_apply").assertIsEnabled()
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("color_picker_apply").performClick()
            composeRule.waitForIdle()

            assertEquals(customColor, previewColorArgb())
            assertTrue(previewDescription().contains("Custom Card"))
            composeRule.onNodeWithTag("add_card_save").performClick()
            composeRule.waitForIdle()

            assertEquals(3, cards.size)
            assertEquals(DEFAULT_CARD_COLOR_ARGB, cards[0].colorArgb)
            assertEquals(0xFF5A2E42L, cards[1].colorArgb)
            assertEquals(customColor, cards[2].colorArgb)

            // 5. Simulate restart and verify stacked and centered fronts match chosen colors.
            activeRepo = WalletRepository(storageDir, frontCipher, paymentProtector)
            val restarted = activeRepo.loadFronts()
            assertEquals(cards, restarted)
            composeRule.runOnIdle { cards = restarted }
            composeRule.waitForIdle()

            restarted.forEach { card ->
                assertEquals(card.colorArgb, nodeColorArgb("card_front_${card.id}"))
                composeRule.onNodeWithTag("card_front_${card.id}").performTouchInput {
                    click(percentOffset(0.5f, 0.12f))
                }
                composeRule.waitForIdle()
                assertEquals(card.colorArgb, nodeColorArgb("centered_card_front"))
                Espresso.pressBack()
                composeRule.waitForIdle()
            }

            // 6. Edit mode shows custom color on form and initializes sheet from it; cancel keeps it intact.
            val customCard = restarted[2]
            composeRule.onNodeWithTag("card_front_${customCard.id}").performTouchInput {
                click(percentOffset(0.5f, 0.12f))
            }
            composeRule.onNodeWithTag("flip_card_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("card_back_overflow_menu").performClick()
            composeRule.onNodeWithTag("card_back_menu_edit").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("card_color_custom_toggle").performScrollTo().assertIsSelected()
            composeRule.onNodeWithTag("card_color_summary").performScrollTo().assertIsDisplayed()
            assertEquals(customColor, previewColorArgb())
            openCustomColorSheet()
            assertEquals("#70B870", editableText("input_card_color_hex"))
            assertEquals(customColor, sheetPreviewColorArgb())
            composeRule.onNodeWithTag("color_picker_cancel").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("input_card_tag").performScrollTo()
                .performTextInput("Debit, Travel")
            composeRule.onNodeWithTag("add_tag_button").performClick()
            composeRule.onNodeWithTag("card_color_preset_teal").performScrollTo().performClick()
            assertEquals(0xFF1A5E63L, previewColorArgb())
            composeRule.onNodeWithTag("add_card_cancel").performClick()
            composeRule.waitForIdle()
            assertEquals(customColor, activeRepo.loadFronts()[2].colorArgb)
            assertTrue(activeRepo.loadFronts()[2].tags.isEmpty())

            // Save edit changing color + comma-separated tags.
            composeRule.onNodeWithTag("card_front_${customCard.id}").performTouchInput {
                click(percentOffset(0.5f, 0.12f))
            }
            composeRule.onNodeWithTag("flip_card_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("card_back_overflow_menu").performClick()
            composeRule.onNodeWithTag("card_back_menu_edit").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("input_card_tag").performScrollTo()
                .performTextInput("Debit, Travel")
            composeRule.onNodeWithTag("add_tag_button").performClick()
            openCustomColorSheet()
            replaceHexInput("#2C5E8A")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("color_picker_apply").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("add_card_save").performClick()
            composeRule.waitForIdle()

            val updated = activeRepo.loadFronts()[2]
            assertEquals(0xFF2C5E8AL, updated.colorArgb)
            assertEquals(listOf("Debit", "Travel"), updated.tags)
            assertEquals(0xFF2C5E8AL, nodeColorArgb("card_front_${updated.id}"))
        } finally {
            storageDir.deleteRecursively()
        }
    }

    @Test
    fun cancellingCustomColorSheetAfterDraftOrInvalidHexPreservesPreviousColor() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storageDir = File(context.cacheDir, "card-appearance-cancel-${UUID.randomUUID()}")
        val repo = WalletRepository(storageDir, InMemoryFrontCipher(), InMemoryPaymentKeyProtector())
        var cards by mutableStateOf(repo.loadFronts())

        try {
            composeRule.setContent {
                GeebTheme {
                    WalletScreen(
                        ownerCards = cards,
                        demoCards = DemoCards.entries,
                        onAddCard = { input ->
                            val saved = repo.saveCard(input)
                            cards = cards + saved
                        },
                    )
                }
            }

            composeRule.onNodeWithTag("add_card_fab").performClick()
            composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput("Fallback Color")
            composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput("4000123456789009")
            composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextInput("1129")

            // Select a valid preset color first, open custom sheet, enter invalid hex, confirm Apply is disabled.
            val lastValidColor = 0xFF1F3B52L
            composeRule.onNodeWithTag("card_color_preset_navy").performScrollTo().performClick()
            assertEquals(lastValidColor, previewColorArgb())
            openCustomColorSheet()
            replaceHexInput("#ZZZ")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("color_picker_hex_error").assertIsDisplayed()
            composeRule.onNodeWithTag("color_picker_apply").assertIsNotEnabled()

            // Cancelling discards the invalid draft and leaves the form preview & color unchanged.
            composeRule.onNodeWithTag("color_picker_cancel").performClick()
            composeRule.waitForIdle()
            assertEquals(lastValidColor, previewColorArgb())

            // Pick a different quick preset inside the sheet, then press Cancel -> still Navy.
            openCustomColorSheet()
            assertEquals("#1F3B52", editableText("input_card_color_hex"))
            composeRule.onNodeWithTag("color_picker_apply").assertIsEnabled()
            composeRule.onNodeWithTag("color_picker_quick_preset_sage").performClick()
            assertEquals(0xFFC9D8CFL, sheetPreviewColorArgb())
            composeRule.onNodeWithTag("color_picker_cancel").performClick()
            composeRule.waitForIdle()
            assertEquals(lastValidColor, previewColorArgb())

            // Saving persists the unchanged Navy preset.
            composeRule.onNodeWithTag("add_card_save").performClick()
            composeRule.waitForIdle()
            assertEquals(1, cards.size)
            assertEquals(lastValidColor, cards.single().colorArgb)

            // Re-opening Add Card, picking Plum, opening sheet, entering bad hex, dismissing via Back resets on reopen.
            composeRule.onNodeWithTag("add_card_fab").performClick()
            composeRule.onNodeWithTag("card_color_preset_plum").performScrollTo().performClick()
            openCustomColorSheet()
            replaceHexInput("bad")
            Espresso.closeSoftKeyboard()
            Espresso.pressBack()
            composeRule.waitForIdle()
            assertEquals(0xFF5A2E42L, previewColorArgb())

            openCustomColorSheet()
            assertEquals("#5A2E42", editableText("input_card_color_hex"))
            composeRule.onNodeWithTag("color_picker_apply").assertIsEnabled()
        } finally {
            storageDir.deleteRecursively()
        }
    }

    @Test
    fun addCardPreviewRespectsCardFrontVisibilityWithoutLeakingPaymentDetails() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storageDir = File(context.cacheDir, "card-appearance-visibility-${UUID.randomUUID()}")
        val repo = WalletRepository(storageDir, InMemoryFrontCipher(), InMemoryPaymentKeyProtector())
        var visibility by mutableStateOf(
            CardFrontVisibility(
                showCardholderName = true,
                showTags = false,
                showChip = false,
            ),
        )

        try {
            composeRule.setContent {
                GeebTheme {
                    WalletScreen(
                        ownerCards = repo.loadFronts(),
                        demoCards = DemoCards.entries,
                        visibility = visibility,
                        onAddCard = { repo.saveCard(it) },
                    )
                }
            }

            composeRule.onNodeWithTag("add_card_fab").performClick()
            composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput("Preview Card")
            composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput("4000123456789012")
            composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextInput("0120")
            composeRule.onNodeWithTag("input_cardholder_name").performScrollTo().performTextInput("Amira Hassan")
            composeRule.onNodeWithTag("input_card_cvv").performScrollTo().performTextInput("432")
            composeRule.onNodeWithTag("input_card_tag").performScrollTo().performTextInput("Travel")
            composeRule.onNodeWithTag("add_tag_button").performClick()
            Espresso.closeSoftKeyboard()

            // Custom visibility: cardholder name shown; tags and chip hidden.
            assertPreviewDescendantCount("card_front_cardholder", 1)
            assertPreviewDescendantCount("card_front_tags", 0)
            assertPreviewDescendantCount("card_front_chip", 0)
            assertTrue(previewDescription().contains("Amira Hassan"))
            assertFalse(previewDescription().contains("Travel"))

            // No payment details, expiry, expiry warning, or CVV leak in preview semantics.
            val previewStrings = collectSemanticsStrings(
                composeRule.onNodeWithTag("add_card_preview").fetchSemanticsNode(),
            )
            listOf("4000", "9012", "01/20", "0120", "Expired", "expired", "432").forEach { secret ->
                assertTrue(
                    "Preview semantics leaked '$secret': $previewStrings",
                    previewStrings.none { it.contains(secret) },
                )
            }

            // Flipping showCardholderName off hides cardholder name in live preview immediately.
            composeRule.runOnIdle {
                visibility = visibility.copy(showCardholderName = false)
            }
            composeRule.waitForIdle()
            assertPreviewDescendantCount("card_front_cardholder", 0)
            assertFalse(previewDescription().contains("Amira Hassan"))
        } finally {
            storageDir.deleteRecursively()
        }
    }

    private fun previewColorArgb(): Long = nodeColorArgb("add_card_preview")

    private fun sheetPreviewColorArgb(): Long = nodeColorArgb("color_picker_preview")

    private fun openCustomColorSheet() {
        composeRule.onNodeWithTag("card_color_custom_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("color_picker_sheet").assertIsDisplayed()
    }

    private fun nodeColorArgb(testTag: String): Long {
        val node = composeRule.onNodeWithTag(testTag).fetchSemanticsNode()
        return findColorArgb(node)
            ?: error("Missing CardColorArgbSemanticsKey on '$testTag' or its descendants")
    }

    private fun findColorArgb(node: androidx.compose.ui.semantics.SemanticsNode): Long? {
        node.config.getOrNull(CardColorArgbSemanticsKey)?.let { return it }
        for (child in node.children) {
            findColorArgb(child)?.let { return it }
        }
        return null
    }

    private fun previewDescription(): String =
        composeRule.onNodeWithTag("add_card_preview")
            .performScrollTo()
            .fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
            .orEmpty()

    private fun replaceHexInput(hex: String) {
        composeRule.onNodeWithTag("input_card_color_hex").performTextClearance()
        composeRule.onNodeWithTag("input_card_color_hex").performTextInput(hex)
    }

    private fun assertPreviewDescendantCount(childTag: String, expected: Int) {
        composeRule.onNodeWithTag("add_card_preview").performScrollTo()
        val count = collectDescendantTags(
            composeRule.onNodeWithTag("add_card_preview", useUnmergedTree = true).fetchSemanticsNode(),
        ).count { it == childTag }
        assertEquals(
            "Expected $expected node(s) tagged '$childTag' inside 'add_card_preview', found $count",
            expected,
            count,
        )
    }

    private fun collectDescendantTags(node: SemanticsNode): List<String> {
        val tags = mutableListOf<String>()
        if (SemanticsProperties.TestTag in node.config) {
            tags += node.config[SemanticsProperties.TestTag]
        }
        node.children.forEach { tags += collectDescendantTags(it) }
        return tags
    }

    private fun editableText(testTag: String): String =
        composeRule.onNodeWithTag(testTag).fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.EditableText)
            ?.text
            .orEmpty()
}
