package dev.geeb.wallet

import dev.geeb.wallet.model.CardPaymentDetails
import dev.geeb.wallet.model.CardValidationError
import dev.geeb.wallet.model.CardValidationResult
import dev.geeb.wallet.model.validateNewCardInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardInputValidationTest {

    @Test
    fun acceptsValidCardLabelSpacedNumberAndMmYyExpiry() {
        val result = validateNewCardInput(
            rawLabel = "  Travel card  ",
            rawNumber = "4000 1234 5678 9010",
            rawExpiry = "08/29",
        )

        assertTrue("Expected valid input, got $result", result is CardValidationResult.Valid)
        val input = (result as CardValidationResult.Valid).input
        assertEquals("Travel card", input.label)
        assertEquals("4000123456789010", input.number)
        assertEquals(8, input.expiryMonth)
        assertEquals(29, input.expiryYear)
    }

    @Test
    fun rejectsBlankLabelInvalidNumberAndInvalidExpiry() {
        val result = validateNewCardInput(
            rawLabel = "   ",
            rawNumber = "4000 12",
            rawExpiry = "13/29",
        )

        assertTrue(result is CardValidationResult.Invalid)
        val errors = (result as CardValidationResult.Invalid).errors
        assertTrue(CardValidationError.LABEL_REQUIRED in errors)
        assertTrue(CardValidationError.NUMBER_INVALID in errors)
        assertTrue(CardValidationError.EXPIRY_INVALID in errors)
    }

    @Test
    fun acceptsExpiredMmYySoExpiredCardsCanBeSaved() {
        val result = validateNewCardInput(
            rawLabel = "Old Debit",
            rawNumber = "5078030000000000",
            rawExpiry = "01/20",
        )

        assertTrue(result is CardValidationResult.Valid)
    }

    @Test
    fun rejectsNonNumericCharactersInCardNumberAndBadExpiryFormats() {
        assertEquals(
            setOf(CardValidationError.NUMBER_INVALID, CardValidationError.EXPIRY_INVALID),
            (validateNewCardInput("Test", "4000abcd56789010", "8/29") as CardValidationResult.Invalid).errors,
        )
        assertEquals(
            setOf(CardValidationError.EXPIRY_INVALID),
            (validateNewCardInput("Test", "4000123456789010", "00/29") as CardValidationResult.Invalid).errors,
        )
        assertEquals(
            setOf(CardValidationError.EXPIRY_INVALID),
            (validateNewCardInput("Test", "4000123456789010", "0829") as CardValidationResult.Invalid).errors,
        )
    }

    @Test
    fun paymentDetailsRedactsSensitiveValuesInToStringAndFormatsForDisplay() {
        val details = CardPaymentDetails(
            cardId = "card-1",
            number = "4000123456789010",
            expiryMonth = 8,
            expiryYear = 29,
        )

        assertEquals("4000 1234 5678 9010", details.formattedNumber())
        assertEquals("08/29", details.formattedExpiry())
        assertFalse(details.toString().contains("4000"))
        assertFalse(details.toString().contains("9010"))
        assertFalse(details.toString().contains("08/29"))
    }
}
