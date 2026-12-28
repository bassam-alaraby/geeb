package dev.geeb.wallet.model

/**
 * Offline card network suggestion from recognizable BIN/IIN prefixes.
 * Returns null when the prefix is empty, ambiguous, invalid, or unrecognized so the owner
 * can always choose manually and saving is never blocked.
 */
fun detectCardNetwork(rawNumber: String): CardNetwork? {
    val digits = rawNumber.replace(" ", "").replace("-", "")
    if (digits.isEmpty() || !digits.all { it in '0'..'9' }) {
        return null
    }

    // Meeza (Egypt national payment scheme): conservative EBC BIN range 507803–507810.
    // Other Meeza BINs remain selectable manually in the picker.
    if (digits.length >= 6 && digits.substring(0, 6).toInt() in 507803..507810) {
        return CardNetwork.MEEZA
    }

    // Discover 622126–622925 overlaps UnionPay's 62 prefix, so check Discover first.
    if (isDiscoverPrefix(digits)) {
        return CardNetwork.DISCOVER
    }

    if (digits.startsWith("62")) {
        return CardNetwork.UNION_PAY
    }

    if (digits.length >= 4 && digits.substring(0, 4).toInt() in 3528..3589) {
        return CardNetwork.JCB
    }

    if (digits.startsWith("34") || digits.startsWith("37")) {
        return CardNetwork.AMERICAN_EXPRESS
    }

    if (isMastercardPrefix(digits)) {
        return CardNetwork.MASTERCARD
    }

    if (digits.startsWith("4")) {
        return CardNetwork.VISA
    }

    return null
}

private fun isDiscoverPrefix(digits: String): Boolean {
    if (digits.length >= 6 && digits.substring(0, 6).toInt() in 622126..622925) return true
    if (digits.startsWith("6011")) return true
    if (digits.length >= 3 && digits.substring(0, 3).toInt() in 644..649) return true
    return digits.startsWith("65")
}

private fun isMastercardPrefix(digits: String): Boolean {
    if (digits.length >= 2 && digits.substring(0, 2).toInt() in 51..55) return true
    return digits.length >= 4 && digits.substring(0, 4).toInt() in 2221..2720
}
