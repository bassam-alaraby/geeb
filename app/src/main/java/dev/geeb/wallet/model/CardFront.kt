package dev.geeb.wallet.model

enum class CardNetwork(val displayName: String) {
    VISA("Visa"),
    MASTERCARD("Mastercard"),
    MEEZA("Meeza"),
    AMERICAN_EXPRESS("American Express"),
    UNION_PAY("UnionPay"),
    DISCOVER("Discover"),
    JCB("JCB"),
    OTHER("Other"),
}

/**
 * Visibility switches for card fronts, shared by both the wallet stack and the centered front.
 * Cardholder names stay hidden until the owner explicitly enables them on card fronts.
 */
data class CardFrontVisibility(
    val showCardLabel: Boolean = true,
    val showCardholderName: Boolean = false,
    val showNetworkLogo: Boolean = true,
    val showChip: Boolean = true,
    val showTags: Boolean = true,
)

/**
 * Non-sensitive display representation of a card front.
 * Intentionally excludes card number, last four digits, expiry date, and CVV so browsing
 * never touches protected payment details.
 */
data class CardFront(
    val id: String,
    val label: String,
    val network: CardNetwork,
    val colorArgb: Long,
    val cardholderName: String? = null,
    val tags: List<String> = emptyList(),
)
