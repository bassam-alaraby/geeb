package dev.geeb.wallet

import dev.geeb.wallet.model.CardPaymentDetails
import dev.geeb.wallet.security.RevealSessionController
import dev.geeb.wallet.security.RevealStatusNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RevealSessionControllerTest {

    private fun sampleDetails(cardId: String = "card-1") = CardPaymentDetails(
        cardId = cardId,
        number = "4000123456789010",
        expiryMonth = 8,
        expiryYear = 29,
    )

    @Test
    fun startsLockedAndRevealsOnlyAfterMatchingAuthSuccess() {
        val controller = RevealSessionController()
        controller.openCard("card-1")
        assertNull(controller.state.revealedDetails)
        assertFalse(controller.state.isRevealed)

        val generation = controller.beginAuthentication("card-1")
        assertNotNull(generation)
        assertTrue(controller.state.isAuthenticating)

        // Wrong card result must be ignored.
        controller.onAuthenticationSucceeded(generation!!, sampleDetails(cardId = "card-2"))
        assertNull(controller.state.revealedDetails)

        // Matching result reveals details.
        controller.onAuthenticationSucceeded(generation, sampleDetails(cardId = "card-1"))
        assertTrue(controller.state.isRevealed)
        assertEquals("4000123456789010", controller.state.revealedDetails?.number)
        assertFalse(controller.state.isAuthenticating)
    }

    @Test
    fun cancelOrFailureLeavesCardFrontLockedWithoutPartialDetails() {
        val controller = RevealSessionController()
        controller.openCard("card-1")

        val firstGen = controller.beginAuthentication("card-1")!!
        controller.onAuthenticationCancelled(firstGen)
        assertNull(controller.state.revealedDetails)
        assertEquals("card-1", controller.state.centeredCardId)
        assertEquals(RevealStatusNotice.AUTH_CANCELLED, controller.state.statusNotice)
        assertFalse(controller.state.isAuthenticating)

        val secondGen = controller.beginAuthentication("card-1")!!
        controller.onAuthenticationFailed(secondGen, RevealStatusNotice.AUTH_FAILED)
        assertNull(controller.state.revealedDetails)
        assertEquals("card-1", controller.state.centeredCardId)
        assertEquals(RevealStatusNotice.AUTH_FAILED, controller.state.statusNotice)
    }

    @Test
    fun locksImmediatelyOnBackgroundScreenOffAndCloseAndIgnoresStaleAuthResults() {
        val controller = RevealSessionController()
        controller.openCard("card-1")

        val gen1 = controller.beginAuthentication("card-1")!!
        controller.onAuthenticationSucceeded(gen1, sampleDetails())
        assertTrue(controller.state.isRevealed)

        controller.lockImmediately()
        assertFalse(controller.state.isRevealed)
        assertNull(controller.state.revealedDetails)
        assertEquals("card-1", controller.state.centeredCardId)

        // Late callback after screen-off must not reveal.
        val gen2 = controller.beginAuthentication("card-1")!!
        controller.onScreenOff()
        controller.onAuthenticationSucceeded(gen2, sampleDetails())
        assertFalse(controller.state.isRevealed)
        assertNull(controller.state.revealedDetails)

        // Activity pause during system credential fallback keeps pending auth alive while locked.
        val genFallback = controller.beginAuthentication("card-1")!!
        controller.onAppBackgrounded()
        assertFalse(controller.state.isRevealed)
        assertNull(controller.state.revealedDetails)
        assertTrue(controller.state.isAuthenticating)
        controller.onAuthenticationSucceeded(genFallback, sampleDetails())
        assertTrue(controller.state.isRevealed)

        // Leaving the app while revealed hides details immediately.
        controller.onAppBackgrounded()
        assertFalse(controller.state.isRevealed)
        assertNull(controller.state.revealedDetails)
        assertEquals("card-1", controller.state.centeredCardId)

        // Back/close clears both reveal and centered card.
        val gen3 = controller.beginAuthentication("card-1")!!
        controller.onAuthenticationSucceeded(gen3, sampleDetails())
        assertTrue(controller.state.isRevealed)

        controller.closeCard()
        assertFalse(controller.state.isRevealed)
        assertNull(controller.state.revealedDetails)
        assertNull(controller.state.centeredCardId)
    }

    @Test
    fun ignoresAuthResultWhenUserDidNotInitiateFlipOnCenteredCard() {
        val controller = RevealSessionController()
        assertNull(controller.beginAuthentication("card-1"))

        controller.openCard("card-1")
        assertNull(controller.beginAuthentication("card-2"))
    }
}
