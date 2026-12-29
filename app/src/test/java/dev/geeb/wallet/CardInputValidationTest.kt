package dev.geeb.wallet

import dev.geeb.wallet.model.CardNetwork
import dev.geeb.wallet.model.CardPaymentDetails
import dev.geeb.wallet.model.CardValidationError
import dev.geeb.wallet.model.CardValidationResult
import dev.geeb.wallet.model.paymentDigits
import dev.geeb.wallet.model.validateNewCardInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardInputValidationTest {

    @Test
    fun normalizesArabicInputBeforeNetworkDetectionAndValidation() {
        assertEquals("4000123456789010", paymentDigits("٤٠٠٠ ١٢٣٤ ٥٦٧٨ ٩٠١٠", 19))
        assertEquals("0829", paymentDigits("٠٨/٢٩", 4))
        assertEquals("1234", paymentDigits("۱۲۳۴۵", 4))
    }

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

    @Test
    fun acceptsAllFourOptionalFieldCombinationsAndPreservesCvvLeadingZeros() {
        val neither = (validateNewCardInput("Neither", "4000123456789010", "08/29", "   ", "  ")
            as CardValidationResult.Valid).input
        assertEquals("Neither", neither.label)
        assertEquals(null, neither.cardholderName)
        assertEquals(null, neither.cvv)

        val nameOnly = (validateNewCardInput("Travel card", "4000123456789010", "08/29", "  Amira Hassan  ", "")
            as CardValidationResult.Valid).input
        assertEquals("Travel card", nameOnly.label)
        assertEquals("Amira Hassan", nameOnly.cardholderName)
        assertEquals(null, nameOnly.cvv)

        val cvvOnly = (validateNewCardInput("Daily card", "4000123456789010", "08/29", "", "007")
            as CardValidationResult.Valid).input
        assertEquals("Daily card", cvvOnly.label)
        assertEquals(null, cvvOnly.cardholderName)
        assertEquals("007", cvvOnly.cvv)

        val both = (validateNewCardInput("Reserve", "4000123456789010", "08/29", "  Karim Nabil ", "0123")
            as CardValidationResult.Valid).input
        assertEquals("Reserve", both.label)
        assertEquals("Karim Nabil", both.cardholderName)
        assertEquals("0123", both.cvv)

        assertFalse(both.toString().contains("Karim Nabil"))
        assertFalse(both.toString().contains("0123"))

        val details = CardPaymentDetails(
            cardId = "card-2",
            number = "4000123456789010",
            expiryMonth = 8,
            expiryYear = 29,
            cardholderName = "Karim Nabil",
            cvv = "0123",
        )
        assertFalse(details.toString().contains("Karim Nabil"))
        assertFalse(details.toString().contains("0123"))
    }

    @Test
    fun rejectsInvalidCvvLengthsAndNonDigits() {
        listOf("0", "07", "12345", "12a", "12 3", "12-3").forEach { badCvv ->
            val result = validateNewCardInput("Test", "4000123456789010", "08/29", "Amira", badCvv)
            assertTrue("Expected invalid for CVV '$badCvv', got $result", result is CardValidationResult.Invalid)
            assertEquals(
                setOf(CardValidationError.CVV_INVALID),
                (result as CardValidationResult.Invalid).errors,
            )
        }
    }

    @Test
    fun preservesProvidedCardColorWhenEditing() {
        val input = (validateNewCardInput(
            rawLabel = "Recolored",
            rawNumber = "4000123456789010",
            rawExpiry = "08/29",
            colorArgb = 0xFF3E5F47L,
        ) as CardValidationResult.Valid).input

        assertEquals(0xFF3E5F47L, input.colorArgb)
    }

    @Test
    fun preservesExplicitOrDefaultCardNetworkAndAllowsUnknownNetwork() {
        val defaulted = (validateNewCardInput("Default", "4000123456789010", "08/29")
            as CardValidationResult.Valid).input
        assertEquals(CardNetwork.OTHER, defaulted.network)

        val overridden = (validateNewCardInput(
            rawLabel = "Corrected",
            rawNumber = "4000123456789010",
            rawExpiry = "08/29",
            network = CardNetwork.MEEZA,
        ) as CardValidationResult.Valid).input
        assertEquals(CardNetwork.MEEZA, overridden.network)

        val unknownPrefixAsOther = (validateNewCardInput(
            rawLabel = "Unknown BIN",
            rawNumber = "9999000011112222",
            rawExpiry = "08/29",
            network = CardNetwork.OTHER,
        ) as CardValidationResult.Valid).input
        assertEquals(CardNetwork.OTHER, unknownPrefixAsOther.network)
    }
}
