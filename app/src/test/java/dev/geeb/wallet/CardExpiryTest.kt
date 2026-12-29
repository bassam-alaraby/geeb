package dev.geeb.wallet

import dev.geeb.wallet.model.CardPaymentDetails
import dev.geeb.wallet.model.isExpired
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth
import java.util.Locale

class CardExpiryTest {

    private fun details(expiryMonth: Int, expiryYear: Int) = CardPaymentDetails(
        cardId = "card-1",
        number = "4000123456789010",
        expiryMonth = expiryMonth,
        expiryYear = expiryYear,
    )

    @Test
    fun expiryUsesAsciiDigitsEvenWithArabicDeviceFormatting() {
        val previous = Locale.getDefault(Locale.Category.FORMAT)
        try {
            Locale.setDefault(Locale.Category.FORMAT, Locale.forLanguageTag("ar-EG-u-nu-arab"))
            assertEquals("08/29", details(8, 29).formattedExpiry())
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, previous)
        }
    }

    @Test
    fun expiresStartingTheMonthAfterPrintedExpiryMonth() {
        val card = details(expiryMonth = 8, expiryYear = 26)

        assertFalse(card.isExpired(YearMonth.of(2026, 7)))
        assertFalse(card.isExpired(YearMonth.of(2026, 8)))
        assertTrue(card.isExpired(YearMonth.of(2026, 9)))
    }

    @Test
    fun handlesYearBoundaryAndRenewal() {
        val decemberCard = details(expiryMonth = 12, expiryYear = 26)
        assertFalse(decemberCard.isExpired(YearMonth.of(2026, 12)))
        assertTrue(decemberCard.isExpired(YearMonth.of(2027, 1)))

        val renewedCard = details(expiryMonth = 12, expiryYear = 27)
        assertFalse(renewedCard.isExpired(YearMonth.of(2027, 1)))
        assertFalse(renewedCard.isExpired(YearMonth.of(2027, 12)))
        assertTrue(renewedCard.isExpired(YearMonth.of(2028, 1)))

        val januaryCard = details(expiryMonth = 1, expiryYear = 27)
        assertFalse(januaryCard.isExpired(YearMonth.of(2027, 1)))
        assertTrue(januaryCard.isExpired(YearMonth.of(2027, 2)))
    }
}
