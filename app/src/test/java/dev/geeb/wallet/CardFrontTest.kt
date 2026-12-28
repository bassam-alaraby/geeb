package dev.geeb.wallet

import dev.geeb.wallet.demo.DemoCards
import dev.geeb.wallet.model.CardFrontVisibility
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardFrontTest {

    @Test
    fun visibilityDefaultsMatchMvpSpec() {
        val defaults = CardFrontVisibility()
        assertTrue(defaults.showCardLabel)
        assertFalse(defaults.showCardholderName)
        assertTrue(defaults.showNetworkLogo)
        assertTrue(defaults.showChip)
        assertTrue(defaults.showTags)
    }

    @Test
    fun demoCardsProvideAtLeastTwoDistinctGenericFrontsWithoutDigitsOrPaymentTerms() {
        val cards = DemoCards.entries
        assertTrue("Expected at least two demo cards", cards.size >= 2)
        assertEquals("Card IDs must be distinct", cards.size, cards.map { it.id }.toSet().size)
        assertEquals("Card labels must be distinct", cards.size, cards.map { it.label }.toSet().size)
        assertEquals("Card colors must be distinct", cards.size, cards.map { it.colorArgb }.toSet().size)

        val digitRegex = Regex("""\d""")
        val forbiddenTerms = listOf("cvv", "cvc", "expiry", "expire", "valid thru", "bank", "chase", "citi", "hsbc")

        for (card in cards) {
            val fields = listOfNotNull(card.label, card.cardholderName) + card.tags
            for (value in fields) {
                assertFalse("Demo card text must not contain digits: '$value'", digitRegex.containsMatchIn(value))
                for (term in forbiddenTerms) {
                    assertFalse(
                        "Demo card text must not contain '$term': '$value'",
                        value.lowercase().contains(term),
                    )
                }
            }
        }
    }
}
