package dev.geeb.wallet

import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardNetwork
import dev.geeb.wallet.model.CardValidationResult
import dev.geeb.wallet.model.DEFAULT_CARD_COLOR_ARGB
import dev.geeb.wallet.model.collectUniqueTags
import dev.geeb.wallet.model.countCardsWithTag
import dev.geeb.wallet.model.filterCardsByTag
import dev.geeb.wallet.model.normalizeTagList
import dev.geeb.wallet.model.normalizeTagName
import dev.geeb.wallet.model.parseTagDraft
import dev.geeb.wallet.model.validateNewCardInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CardTagsTest {

    @Test
    fun normalizesWhitespaceAndReusesExistingCanonicalCasing() {
        assertEquals("Debit", normalizeTagName("  Debit  "))
        assertEquals("Online Shopping", normalizeTagName("  Online   Shopping\t"))
        assertEquals("", normalizeTagName("   \t  "))

        val normalized = normalizeTagList(
            rawTags = listOf("  debit ", "PREPAID", "Debit", "  ", "travel   card", "TRAVEL CARD"),
            existingTags = listOf("Debit", "Travel Card"),
        )
        assertEquals(listOf("Debit", "PREPAID", "Travel Card"), normalized)
    }

    @Test
    fun collectsUniqueTagsSortedIgnoringCaseAndFiltersCardsByTag() {
        val travelDebit = CardFront(
            id = "c1",
            label = "Blue Travel",
            network = CardNetwork.VISA,
            colorArgb = DEFAULT_CARD_COLOR_ARGB,
            tags = listOf("Travel", "Debit"),
        )
        val everydayPrepaid = CardFront(
            id = "c2",
            label = "Green Prepaid",
            network = CardNetwork.MEEZA,
            colorArgb = DEFAULT_CARD_COLOR_ARGB,
            tags = listOf("prepaid", "Debit"),
        )
        val untagged = CardFront(
            id = "c3",
            label = "Plain Card",
            network = CardNetwork.OTHER,
            colorArgb = DEFAULT_CARD_COLOR_ARGB,
            tags = emptyList(),
        )
        val wallet = listOf(travelDebit, everydayPrepaid, untagged)

        assertEquals(listOf("Debit", "prepaid", "Travel"), collectUniqueTags(wallet))
        assertEquals(wallet, filterCardsByTag(wallet, null))
        assertEquals(wallet, filterCardsByTag(wallet, "   "))
        assertEquals(listOf(travelDebit, everydayPrepaid), filterCardsByTag(wallet, "debit"))
        assertEquals(listOf(travelDebit), filterCardsByTag(wallet, "Travel"))
        assertEquals(listOf(everydayPrepaid), filterCardsByTag(wallet, "Prepaid"))
        assertTrue(filterCardsByTag(wallet, "Missing").isEmpty())
    }

    @Test
    fun validateNewCardInputAllowsZeroOrMultipleNormalizedTags() {
        val zeroTags = validateNewCardInput(
            rawLabel = "Plain",
            rawNumber = "4000123456789010",
            rawExpiry = "08/29",
        ) as CardValidationResult.Valid
        assertEquals(emptyList<String>(), zeroTags.input.tags)

        val multipleTags = validateNewCardInput(
            rawLabel = "Everyday",
            rawNumber = "4000123456789010",
            rawExpiry = "08/29",
            rawTags = listOf("  Debit ", "Travel", "debit", " "),
        ) as CardValidationResult.Valid
        assertEquals(listOf("Debit", "Travel"), multipleTags.input.tags)
    }

    @Test
    fun parseTagDraftSplitsNormalizesDeduplicatesAndDropsBlanks() {
        assertEquals(listOf("Debit"), parseTagDraft("Debit"))
        assertEquals(
            listOf("Debit", "Prepaid", "Travel"),
            parseTagDraft("Debit, Prepaid, Travel"),
        )
        assertEquals(
            listOf("Debit", "Online Shopping", "Travel"),
            parseTagDraft("  Debit , ,  Online   Shopping , ,Travel, "),
        )
        assertEquals(
            listOf("Debit", "Travel Card", "Prepaid"),
            parseTagDraft(
                raw = "debit, DEBIT, travel   card, Prepaid, TRAVEL CARD",
                existingTags = listOf("Debit", "Travel Card"),
            ),
        )
        assertEquals(emptyList<String>(), parseTagDraft(""))
        assertEquals(emptyList<String>(), parseTagDraft("   \t  "))
        assertEquals(emptyList<String>(), parseTagDraft(", , ,"))
    }

    @Test
    fun countsLinkedCardsIgnoringCaseAndBlankQueries() {
        val wallet = listOf(
            CardFront("c1", "Blue Travel", CardNetwork.VISA, DEFAULT_CARD_COLOR_ARGB, tags = listOf("Travel", "Debit")),
            CardFront("c2", "Green Prepaid", CardNetwork.MEEZA, DEFAULT_CARD_COLOR_ARGB, tags = listOf("prepaid", "debit")),
            CardFront("c3", "Plain Card", CardNetwork.OTHER, DEFAULT_CARD_COLOR_ARGB, tags = emptyList()),
        )

        assertEquals(2, countCardsWithTag(wallet, "Debit"))
        assertEquals(2, countCardsWithTag(wallet, "  DEBIT "))
        assertEquals(1, countCardsWithTag(wallet, "Travel"))
        assertEquals(1, countCardsWithTag(wallet, "Prepaid"))
        assertEquals(0, countCardsWithTag(wallet, "Missing"))
        assertEquals(0, countCardsWithTag(wallet, "   "))
    }
}
