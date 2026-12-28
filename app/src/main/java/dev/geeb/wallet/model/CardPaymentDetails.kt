package dev.geeb.wallet.model

const val DEFAULT_CARD_COLOR_ARGB: Long = 0xFF1B5E3FL

/**
 * Non-sensitive card input defaults for a newly created card.
 */
data class NewCardInput(
    val label: String,
    val number: String,
    val expiryMonth: Int,
    val expiryYear: Int,
    val network: CardNetwork = CardNetwork.OTHER,
    val colorArgb: Long = DEFAULT_CARD_COLOR_ARGB,
) {
    override fun toString(): String = "NewCardInput(label=$label, redacted=true)"
}

enum class CardValidationError {
    LABEL_REQUIRED,
    NUMBER_INVALID,
    EXPIRY_INVALID,
}

sealed interface CardValidationResult {
    data class Valid(val input: NewCardInput) : CardValidationResult
    data class Invalid(val errors: Set<CardValidationError>) : CardValidationResult
}

private val ExpiryPattern = Regex("""^(0[1-9]|1[0-2])/(\d{2})$""")
private const val MIN_CARD_NUMBER_LENGTH = 12
private const val MAX_CARD_NUMBER_LENGTH = 19

fun validateNewCardInput(
    rawLabel: String,
    rawNumber: String,
    rawExpiry: String,
): CardValidationResult {
    val errors = linkedSetOf<CardValidationError>()

    val label = rawLabel.trim()
    if (label.isEmpty()) {
        errors += CardValidationError.LABEL_REQUIRED
    }

    val normalizedNumber = rawNumber.replace(" ", "").replace("-", "")
    val hasValidNumber = normalizedNumber.length in MIN_CARD_NUMBER_LENGTH..MAX_CARD_NUMBER_LENGTH &&
        normalizedNumber.all { it in '0'..'9' }
    if (!hasValidNumber) {
        errors += CardValidationError.NUMBER_INVALID
    }

    val expiryMatch = ExpiryPattern.matchEntire(rawExpiry.trim())
    if (expiryMatch == null) {
        errors += CardValidationError.EXPIRY_INVALID
    }

    if (errors.isNotEmpty()) {
        return CardValidationResult.Invalid(errors)
    }

    val month = expiryMatch!!.groupValues[1].toInt()
    val year = expiryMatch.groupValues[2].toInt()
    return CardValidationResult.Valid(
        NewCardInput(
            label = label,
            number = normalizedNumber,
            expiryMonth = month,
            expiryYear = year,
        ),
    )
}

/**
 * Sensitive payment details decrypted only after device authentication.
 * Excluded from toString() to avoid accidental leaks in logs or crash dumps.
 */
data class CardPaymentDetails(
    val cardId: String,
    val number: String,
    val expiryMonth: Int,
    val expiryYear: Int,
) {
    fun formattedNumber(): String = number.chunked(4).joinToString(" ")

    fun formattedExpiry(): String = "%02d/%02d".format(expiryMonth, expiryYear)

    override fun toString(): String = "CardPaymentDetails(cardId=$cardId, redacted=true)"
}
