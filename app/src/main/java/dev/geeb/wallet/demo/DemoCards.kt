package dev.geeb.wallet.demo

import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardNetwork

/**
 * Fictitious sample cards confined to the explicit demo preview.
 * Never persisted and never seeded into the owner's wallet.
 */
object DemoCards {
    val entries: List<CardFront> = listOf(
        CardFront(
            id = "demo-travel",
            label = "Travel Card",
            network = CardNetwork.VISA,
            colorArgb = 0xFF1F3B52L,
            cardholderName = "Sample Holder",
            tags = listOf("Travel", "Credit"),
        ),
        CardFront(
            id = "demo-everyday",
            label = "Everyday Debit",
            network = CardNetwork.MASTERCARD,
            colorArgb = 0xFF1A5448L,
            cardholderName = "Sample Holder",
            tags = listOf("Debit"),
        ),
        CardFront(
            id = "demo-online",
            label = "Online Prepaid",
            network = CardNetwork.MEEZA,
            colorArgb = 0xFF5A2E42L,
            cardholderName = "Sample Holder",
            tags = listOf("Online", "Prepaid"),
        ),
    )
}
