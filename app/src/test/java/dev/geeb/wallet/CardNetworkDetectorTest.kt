package dev.geeb.wallet

import dev.geeb.wallet.model.CardNetwork
import dev.geeb.wallet.model.detectCardNetwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CardNetworkDetectorTest {

    @Test
    fun detectsAllSupportedNetworksFromRecognizablePrefixes() {
        assertEquals(CardNetwork.VISA, detectCardNetwork("4000 1234 5678 9010"))
        assertEquals(CardNetwork.VISA, detectCardNetwork("4"))

        assertEquals(CardNetwork.MASTERCARD, detectCardNetwork("5100-0000-0000-0000"))
        assertEquals(CardNetwork.MASTERCARD, detectCardNetwork("5555 4444 3333 2222"))
        assertEquals(CardNetwork.MASTERCARD, detectCardNetwork("2221 0000 0000 0000"))
        assertEquals(CardNetwork.MASTERCARD, detectCardNetwork("2720 9999 9999 9999"))

        assertEquals(CardNetwork.MEEZA, detectCardNetwork("5078030000000000"))
        assertEquals(CardNetwork.MEEZA, detectCardNetwork("5078-0812-3456-7890"))
        assertEquals(CardNetwork.MEEZA, detectCardNetwork("5078100000000000"))

        assertEquals(CardNetwork.AMERICAN_EXPRESS, detectCardNetwork("3400 0000 0000 000"))
        assertEquals(CardNetwork.AMERICAN_EXPRESS, detectCardNetwork("3700-0000-0000-000"))

        assertEquals(CardNetwork.UNION_PAY, detectCardNetwork("6200 0000 0000 0000"))
        assertEquals(CardNetwork.UNION_PAY, detectCardNetwork("6221 2599 9999 9999"))
        assertEquals(CardNetwork.UNION_PAY, detectCardNetwork("6229 2600 0000 0000"))
        assertEquals(CardNetwork.UNION_PAY, detectCardNetwork("6250 1111 2222 3333"))

        assertEquals(CardNetwork.DISCOVER, detectCardNetwork("6011 0000 0000 0000"))
        assertEquals(CardNetwork.DISCOVER, detectCardNetwork("6500 0000 0000 0000"))
        assertEquals(CardNetwork.DISCOVER, detectCardNetwork("6440 0000 0000 0000"))
        assertEquals(CardNetwork.DISCOVER, detectCardNetwork("6499 0000 0000 0000"))
        assertEquals(CardNetwork.DISCOVER, detectCardNetwork("6221 2600 0000 0000"))
        assertEquals(CardNetwork.DISCOVER, detectCardNetwork("6229 2599 9999 9999"))

        assertEquals(CardNetwork.JCB, detectCardNetwork("3528 0000 0000 0000"))
        assertEquals(CardNetwork.JCB, detectCardNetwork("3589 9999 9999 9999"))
    }

    @Test
    fun returnsNullForUnknownAmbiguousOrInvalidInputs() {
        val unknownInputs = listOf(
            "",
            "   ",
            "---",
            "5",
            "50",
            "50780",
            "5078020000000000",
            "5078110000000000",
            "2220000000000000",
            "2721000000000000",
            "3",
            "36000000000000",
            "3527000000000000",
            "3590000000000000",
            "6430000000000000",
            "9999000011112222",
            "4000abcd56789010",
        )
        for (input in unknownInputs) {
            assertNull("Expected null for '$input'", detectCardNetwork(input))
        }
    }
}
