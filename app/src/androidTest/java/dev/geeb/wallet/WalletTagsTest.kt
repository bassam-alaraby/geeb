package dev.geeb.wallet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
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
import dev.geeb.wallet.data.RenameTagResult
import dev.geeb.wallet.data.WalletRepository
import dev.geeb.wallet.demo.DemoCards
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardNetwork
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
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WalletTagsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun createReuseFilterRenameDeleteAndPersistSharedAndDistinctTagsAcrossColdStart() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storageDir = File(context.cacheDir, "wallet-tags-ui-${UUID.randomUUID()}")
        val frontCipher = InMemoryFrontCipher()
        val delegateProtector = InMemoryPaymentKeyProtector()
        var paymentDecryptAccessCount = 0
        val paymentProtector = object : dev.geeb.wallet.data.PaymentKeyProtector by delegateProtector {
            override fun prepareDecryptCipher(): javax.crypto.Cipher {
                paymentDecryptAccessCount += 1
                return delegateProtector.prepareDecryptCipher()
            }

            override fun unwrapDek(wrappedDek: ByteArray, unlockedCipher: javax.crypto.Cipher): ByteArray {
                paymentDecryptAccessCount += 1
                return delegateProtector.unwrapDek(wrappedDek, unlockedCipher)
            }
        }
        var activeRepo = WalletRepository(storageDir, frontCipher, paymentProtector)
        var cards by mutableStateOf<List<CardFront>>(emptyList())
        val controller = RevealSessionController()

        val forbiddenDigits = arrayOf("4000", "9010", "5078", "9020", "5555", "9030", "08/29", "09/29", "10/29")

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
                        onRenameTag = { oldName, newName ->
                            val result = activeRepo.renameTag(oldName, newName)
                            if (result is RenameTagResult.Renamed) {
                                cards = result.updatedFronts
                            }
                            result
                        },
                        onDeleteTag = { tagName ->
                            val deleted = activeRepo.deleteTag(tagName)
                            if (deleted) {
                                cards = activeRepo.loadFronts()
                            }
                            deleted
                        },
                        onRequestFlipCard = { /* Front browsing and tag management only. */ },
                    )
                }
            }

            // 1. Add first fictitious card with new tags: Debit (shared) and Travel (distinct).
            composeRule.onNodeWithTag("add_card_fab").performClick()
            composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput("Blue Travel")
            composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput("4000123456789010")
            composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextInput("0829")
            composeRule.onNodeWithTag("input_card_tag").performScrollTo().performTextInput("Debit")
            composeRule.onNodeWithTag("add_tag_button").performScrollTo().performClick()
            composeRule.onNodeWithTag("input_card_tag").performScrollTo().performTextInput("Travel")
            composeRule.onNodeWithTag("add_tag_button").performScrollTo().performClick()
            assertPreviewContains("Debit", "Travel")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("add_card_save").assertIsDisplayed().performClick()

            // 2. Add second fictitious card reusing Debit chip and creating Prepaid.
            composeRule.onNodeWithTag("add_card_fab").performClick()
            composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput("Green Prepaid")
            composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput("5078030000009020")
            composeRule.onNodeWithTag("input_card_network").performScrollTo().performClick()
            composeRule.onNodeWithTag("card_network_option_${CardNetwork.MEEZA.name}").performScrollTo().performClick()
            composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextInput("0929")
            composeRule.onNodeWithTag("card_tag_chip_debit").performScrollTo().performClick()
            composeRule.onNodeWithTag("input_card_tag").performScrollTo().performTextInput("Prepaid")
            composeRule.onNodeWithTag("add_tag_button").performScrollTo().performClick()
            assertPreviewContains("Debit", "Prepaid")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("add_card_save").assertIsDisplayed().performClick()

            // 3. Add a third card with zero tags to ensure tags are optional.
            composeRule.onNodeWithTag("add_card_fab").performClick()
            composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput("Plain Card")
            composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput("5555444433339030")
            composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextInput("1029")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("add_card_save").assertIsDisplayed().performClick()

            val initial = activeRepo.loadFronts()
            assertEquals(3, initial.size)
            val travelId = initial[0].id
            val prepaidId = initial[1].id
            val untaggedId = initial[2].id
            assertEquals(listOf("Debit", "Travel"), initial[0].tags)
            assertEquals(listOf("Debit", "Prepaid"), initial[1].tags)
            assertEquals(emptyList<String>(), initial[2].tags)

            // Tags display on card fronts by default without exposing payment digits.
            assertCardDescriptionContains(travelId, "Debit", "Travel")
            assertCardDescriptionContains(prepaidId, "Debit", "Prepaid")
            assertCardDescriptionExcludes(untaggedId, "Debit", "Travel", "Prepaid")
            composeRule.assertNoPaymentLeak(*forbiddenDigits)

            // 4. Filter by shared and distinct tags, then clear back to full wallet.
            composeRule.onNodeWithTag("tag_filter_debit").performClick()
            composeRule.onNodeWithTag("card_front_$travelId").assertIsDisplayed()
            composeRule.onNodeWithTag("card_front_$prepaidId").assertIsDisplayed()
            composeRule.onAllNodesWithTag("card_front_$untaggedId").assertCountEquals(0)

            composeRule.onNodeWithTag("tag_filter_travel").performClick()
            composeRule.onNodeWithTag("card_front_$travelId").assertIsDisplayed()
            composeRule.onAllNodesWithTag("card_front_$prepaidId").assertCountEquals(0)
            composeRule.onAllNodesWithTag("card_front_$untaggedId").assertCountEquals(0)

            // Inspect filtered card front to verify tags show on centered front too.
            composeRule.onNodeWithTag("card_front_$travelId").performTouchInput {
                click(percentOffset(0.5f, 0.5f))
            }
            val centeredText = collectSemanticsStrings(
                composeRule.onNodeWithTag("centered_card_front").assertIsDisplayed().fetchSemanticsNode(),
            ).joinToString(" ")
            assertTrue("Centered front should include Debit: $centeredText", centeredText.contains("Debit"))
            assertTrue("Centered front should include Travel: $centeredText", centeredText.contains("Travel"))
            Espresso.pressBack()
            composeRule.waitForIdle()

            // Clear filter via All chip to return to the full wallet.
            composeRule.onNodeWithTag("tag_filter_all").performClick()
            composeRule.onNodeWithTag("card_front_$travelId").assertIsDisplayed()
            composeRule.onNodeWithTag("card_front_$prepaidId").assertIsDisplayed()
            composeRule.onNodeWithTag("card_front_$untaggedId").assertIsDisplayed()

            // Select Debit filter, open Settings root: tags are NOT inline and tag count reads 3.
            composeRule.onNodeWithTag("tag_filter_debit").performClick()
            composeRule.onNodeWithTag("settings_button").performClick()
            composeRule.onNodeWithTag("settings_screen").assertIsDisplayed()
            composeRule.onAllNodesWithTag("settings_tag_row_debit").assertCountEquals(0)
            composeRule.onNodeWithText("3", useUnmergedTree = true).assertIsDisplayed()

            // Navigate to dedicated Manage tags sub-screen and check linked card counts.
            composeRule.onNodeWithTag("settings_nav_tags").performClick()
            composeRule.onNodeWithTag("manage_tags_screen").assertIsDisplayed()
            composeRule.onNodeWithTag("settings_tag_row_debit").assertIsDisplayed()
            composeRule.onNodeWithText("2 cards").assertIsDisplayed()

            // Duplicate rename error keeps dialog open and leaves tags unchanged.
            composeRule.onNodeWithTag("tag_menu_debit").performClick()
            composeRule.onNodeWithTag("rename_tag_debit").performClick()
            composeRule.onNodeWithTag("rename_tag_input").performTextClearance()
            composeRule.onNodeWithTag("rename_tag_input").performTextInput("travel")
            composeRule.onNodeWithTag("rename_tag_confirm").performClick()
            composeRule.onNodeWithText("A tag with that name already exists.").assertIsDisplayed()

            // Valid rename updates both linked cards.
            composeRule.onNodeWithTag("rename_tag_input").performTextClearance()
            composeRule.onNodeWithTag("rename_tag_input").performTextInput("Checking")
            composeRule.onNodeWithTag("rename_tag_confirm").performClick()
            composeRule.onAllNodesWithTag("rename_tag_dialog").assertCountEquals(0)
            composeRule.onNodeWithTag("settings_tag_row_checking").assertIsDisplayed()
            composeRule.onAllNodesWithTag("settings_tag_row_debit").assertCountEquals(0)

            // Return to wallet: active filter stays applied under the renamed tag Checking.
            composeRule.onNodeWithTag("settings_back").performClick()
            composeRule.onNodeWithTag("settings_back").performClick()
            composeRule.onNodeWithTag("card_front_$travelId").assertIsDisplayed()
            composeRule.onNodeWithTag("card_front_$prepaidId").assertIsDisplayed()
            composeRule.onAllNodesWithTag("card_front_$untaggedId").assertCountEquals(0)
            assertCardDescriptionContains(travelId, "Checking", "Travel")
            assertCardDescriptionContains(prepaidId, "Checking", "Prepaid")

            // Cold restart after rename.
            activeRepo = WalletRepository(storageDir, frontCipher, paymentProtector)
            val afterRenameReload = activeRepo.loadFronts()
            assertEquals(listOf("Checking", "Travel"), afterRenameReload[0].tags)
            assertEquals(listOf("Checking", "Prepaid"), afterRenameReload[1].tags)
            assertEquals(emptyList<String>(), afterRenameReload[2].tags)
            composeRule.runOnIdle { cards = afterRenameReload }
            composeRule.waitForIdle()

            // Delete Checking in Manage tags: cancel first, then confirm with affected count.
            composeRule.onNodeWithTag("settings_button").performClick()
            composeRule.onNodeWithTag("settings_nav_tags").performClick()
            composeRule.onNodeWithTag("tag_menu_checking").performClick()
            composeRule.onNodeWithTag("delete_tag_checking").performClick()
            composeRule.onNode(isDialog()).assertIsDisplayed()
            composeRule.onNodeWithText("from 2 cards", substring = true).assertIsDisplayed()
            composeRule.onNodeWithTag("delete_tag_cancel").performClick()
            composeRule.onNodeWithTag("settings_tag_row_checking").assertIsDisplayed()

            composeRule.onNodeWithTag("tag_menu_checking").performClick()
            composeRule.onNodeWithTag("delete_tag_checking").performClick()
            composeRule.onNodeWithTag("delete_tag_confirm").performClick()
            composeRule.onAllNodesWithTag("settings_tag_row_checking").assertCountEquals(0)
            composeRule.onNodeWithTag("settings_tag_row_travel").assertIsDisplayed()
            composeRule.onNodeWithTag("settings_tag_row_prepaid").assertIsDisplayed()
            composeRule.onNodeWithTag("settings_back").performClick()
            composeRule.onNodeWithText("2", useUnmergedTree = true).assertIsDisplayed()
            composeRule.onNodeWithTag("settings_back").performClick()

            // Active filter on deleted tag clears automatically; all 3 cards and other tags stay intact.
            composeRule.onAllNodesWithTag("tag_filter_checking").assertCountEquals(0)
            composeRule.onNodeWithTag("card_front_$travelId").assertIsDisplayed()
            composeRule.onNodeWithTag("card_front_$prepaidId").assertIsDisplayed()
            composeRule.onNodeWithTag("card_front_$untaggedId").assertIsDisplayed()
            assertCardDescriptionContains(travelId, "Travel")
            assertCardDescriptionExcludes(travelId, "Checking", "Debit")
            assertCardDescriptionContains(prepaidId, "Prepaid")
            assertCardDescriptionExcludes(prepaidId, "Checking", "Debit")

            // Simulate final cold restart after deletion and re-verify UI from persisted fronts.
            activeRepo = WalletRepository(storageDir, frontCipher, paymentProtector)
            val afterDeleteReload = activeRepo.loadFronts()
            assertEquals(3, afterDeleteReload.size)
            assertEquals(listOf("Travel"), afterDeleteReload[0].tags)
            assertEquals(listOf("Prepaid"), afterDeleteReload[1].tags)
            assertEquals(emptyList<String>(), afterDeleteReload[2].tags)
            composeRule.runOnIdle { cards = afterDeleteReload }
            composeRule.waitForIdle()
            composeRule.onAllNodesWithTag("tag_filter_checking").assertCountEquals(0)
            composeRule.onNodeWithTag("card_front_$travelId").assertIsDisplayed()
            composeRule.onNodeWithTag("card_front_$prepaidId").assertIsDisplayed()
            composeRule.onNodeWithTag("card_front_$untaggedId").assertIsDisplayed()
            assertCardDescriptionContains(travelId, "Travel")
            assertCardDescriptionContains(prepaidId, "Prepaid")
            assertCardDescriptionExcludes(travelId, "Checking", "Debit")
            assertCardDescriptionExcludes(prepaidId, "Checking", "Debit")
            assertEquals(0, paymentDecryptAccessCount)
            composeRule.assertNoPaymentLeak(*forbiddenDigits)
        } finally {
            storageDir.deleteRecursively()
        }
    }

    @Test
    fun commaSeparatedTagDraftCreatesIndividualChipsAndSavesSeparateTags() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storageDir = File(context.cacheDir, "wallet-tags-comma-ui-${UUID.randomUUID()}")
        val repo = WalletRepository(storageDir, InMemoryFrontCipher(), InMemoryPaymentKeyProtector())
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
                            repo.saveCard(input)
                            cards = repo.loadFronts()
                        },
                        onRequestFlipCard = { /* Front browsing and tag creation only. */ },
                    )
                }
            }

            // 1. Enter comma-only draft (Add stays disabled), then comma-separated tags and tap Add.
            composeRule.onNodeWithTag("add_card_fab").performClick()
            composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput("Comma Card")
            composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput("4000123456789010")
            composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextInput("0829")
            composeRule.onNodeWithTag("input_card_tag").performScrollTo().performTextInput(" , , ")
            composeRule.onNodeWithTag("add_tag_button").performScrollTo().assertIsNotEnabled()
            composeRule.onNodeWithTag("input_card_tag").performScrollTo().performTextClearance()
            composeRule.onNodeWithTag("input_card_tag").performScrollTo().performTextInput("Debit, Prepaid, Travel")
            composeRule.onNodeWithTag("add_tag_button").performScrollTo().assertIsEnabled().performClick()

            composeRule.onNodeWithTag("card_tag_chip_debit").performScrollTo().assertIsDisplayed().assertIsSelected()
            composeRule.onNodeWithTag("card_tag_chip_prepaid").performScrollTo().assertIsDisplayed().assertIsSelected()
            composeRule.onNodeWithTag("card_tag_chip_travel").performScrollTo().assertIsDisplayed().assertIsSelected()
            assertPreviewContains("Debit", "Prepaid", "Travel")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("add_card_save").assertIsDisplayed().performClick()

            // 2. Save comma-separated tags directly without tapping Add (reusing canonical casing).
            composeRule.onNodeWithTag("add_card_fab").performClick()
            composeRule.onNodeWithTag("input_card_label").performScrollTo().performTextInput("Direct Save Card")
            composeRule.onNodeWithTag("input_card_number").performScrollTo().performTextInput("5078030000009020")
            composeRule.onNodeWithTag("input_card_expiry").performScrollTo().performTextInput("0929")
            composeRule.onNodeWithTag("input_card_tag").performScrollTo()
                .performTextInput("  debit , , Online   Shopping , TRAVEL, ")
            assertPreviewContains("Debit", "Online Shopping", "Travel")
            Espresso.closeSoftKeyboard()
            composeRule.onNodeWithTag("add_card_save").assertIsDisplayed().performClick()

            val saved = repo.loadFronts()
            assertEquals(2, saved.size)
            assertEquals(listOf("Debit", "Prepaid", "Travel"), saved[0].tags)
            assertEquals(listOf("Debit", "Online Shopping", "Travel"), saved[1].tags)

            assertCardDescriptionContains(saved[0].id, "Debit", "Prepaid", "Travel")
            assertCardDescriptionContains(saved[1].id, "Debit", "Online Shopping", "Travel")
        } finally {
            storageDir.deleteRecursively()
        }
    }

    @Test
    fun settingsRootStaysShortWithZeroAndManyTags() {
        val manyTags = (1..20).map { index -> "Tag $index" }
        var cards by mutableStateOf<List<CardFront>>(emptyList())

        composeRule.setContent {
            GeebTheme {
                WalletScreen(
                    ownerCards = cards,
                    demoCards = DemoCards.entries,
                    onRenameTag = { _, _ -> RenameTagResult.NotFound },
                    onDeleteTag = { false },
                    onThemeModeChange = {},
                    onRequestVisibilityChange = { _, onResult -> onResult(null) },
                    onOpenSupport = {},
                    onOpenSourceCode = {},
                    installedVersion = "0.1.0",
                )
            }
        }

        // With zero tags: all three groups visible on root and Manage tags shows empty state.
        composeRule.onNodeWithTag("settings_button").performClick()
        composeRule.onNodeWithTag("settings_group_appearance").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_group_wallet").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_group_about").assertIsDisplayed()
        composeRule.onNodeWithText("0", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("settings_nav_tags").performClick()
        composeRule.onNodeWithTag("settings_tags_empty").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_back").performClick()

        // With 20 tags: Settings root still shows all three groups without inline tag rows.
        composeRule.runOnIdle {
            cards = listOf(
                CardFront("c1", "Travel Card", CardNetwork.VISA, 0xFF1E3A5FL, tags = manyTags),
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_group_appearance").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_group_wallet").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_group_about").assertIsDisplayed()
        composeRule.onNodeWithText("20", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onAllNodesWithTag("settings_tag_row_tag 1").assertCountEquals(0)
    }

    private fun contentDescriptionOf(testTag: String, scrollTo: Boolean = false): String {
        val node = composeRule.onNodeWithTag(testTag).let { if (scrollTo) it.performScrollTo() else it }
        return node.fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
            .orEmpty()
    }

    private fun assertPreviewContains(vararg expectedTags: String) {
        val description = contentDescriptionOf("add_card_preview", scrollTo = true)
        expectedTags.forEach { tag ->
            assertTrue("Expected preview to contain tag '$tag', got '$description'", description.contains(tag))
        }
    }

    private fun assertCardDescriptionContains(cardId: String, vararg expectedTags: String) {
        val description = contentDescriptionOf("card_front_$cardId")
        expectedTags.forEach { tag ->
            assertTrue("Expected card $cardId description to contain '$tag', got '$description'", description.contains(tag))
        }
    }

    private fun assertCardDescriptionExcludes(cardId: String, vararg forbiddenTags: String) {
        val description = contentDescriptionOf("card_front_$cardId")
        forbiddenTags.forEach { tag ->
            assertFalse("Expected card $cardId description to exclude '$tag', got '$description'", description.contains(tag))
        }
    }
}
