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
    fun editingRequiresCurrentRevealAndNeverSurvivesPauseOrScreenOff() {
        val controller = RevealSessionController()
        for (lock in listOf(controller::onAppBackgrounded, controller::onScreenOff)) {
            controller.openCard("card-1")
            assertFalse(controller.beginEditing("card-1"))
            controller.onAuthenticationSucceeded(controller.beginAuthentication("card-1")!!, sampleDetails())
            assertFalse(controller.beginEditing("card-2"))
            assertTrue(controller.beginEditing("card-1"))
            controller.onWindowFocusLost() // Color sheet or dropdown.
            assertTrue(controller.state.isEditing)
            lock()
            controller.onAppResumed()
            assertFalse(controller.state.isEditing)
            assertNull(controller.state.revealedDetails)
            assertNull(controller.state.centeredCardId)
        }
    }

    @Test
    fun editingUsesTheSameIdleDeadlineAsTheRevealedBack() {
        var now = 0L
        val controller = RevealSessionController { now }
        controller.openCard("card-1")
        controller.onAuthenticationSucceeded(controller.beginAuthentication("card-1")!!, sampleDetails())
        assertTrue(controller.beginEditing("card-1"))
        now = 59_000L
        assertTrue(controller.recordUserInteraction())
        now += 59_999L
        assertFalse(controller.checkInactivity())
        now++
        assertTrue(controller.checkInactivity())
        assertFalse(controller.state.isEditing)
        assertNull(controller.state.revealedDetails)
    }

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

    @Test
    fun hidesDetailsOnBackgroundAndResumesOnlyStrictlyBeforeReturnWindow() {
        var nowMs = 1_000L
        val controller = RevealSessionController(elapsedRealtimeMs = { nowMs })
        controller.openCard("card-1")
        val gen1 = controller.beginAuthentication("card-1")!!
        controller.onAuthenticationSucceeded(gen1, sampleDetails())

        // Leaving hides details immediately.
        controller.onAppBackgrounded()
        assertFalse(controller.state.isRevealed)
        assertNull(controller.state.revealedDetails)
        assertFalse(controller.state.resumedFromBackground)

        // Repeated background call (e.g. onPause followed by onStop) preserves original start time.
        nowMs = 11_000L
        controller.onAppBackgrounded()
        assertFalse(controller.state.isRevealed)

        // Returning at 29_999ms after original backgrounding resumes the same card.
        nowMs = 1_000L + RevealSessionController.RETURN_WINDOW_MS - 1L
        controller.onAppResumed()
        assertTrue(controller.state.isRevealed)
        assertEquals("4000123456789010", controller.state.revealedDetails?.number)
        assertTrue(controller.state.resumedFromBackground)

        // Leaving again and returning at exactly 30_000ms stays locked and requires new auth.
        val backgroundedAt = nowMs
        controller.onAppBackgrounded()
        assertFalse(controller.state.isRevealed)
        nowMs = backgroundedAt + RevealSessionController.RETURN_WINDOW_MS
        controller.onAppResumed()
        assertFalse(controller.state.isRevealed)
        assertNull(controller.state.revealedDetails)
        assertFalse(controller.state.resumedFromBackground)
        assertEquals("card-1", controller.state.centeredCardId)

        // Subsequent return after expiry cannot revive the consumed session.
        controller.onAppResumed()
        assertFalse(controller.state.isRevealed)
    }

    @Test
    fun lockScreenOffCloseAndSwitchingCardsCancelSuspendedReturnWindow() {
        var nowMs = 0L
        val controller = RevealSessionController(elapsedRealtimeMs = { nowMs })

        fun revealAndBackground(cardId: String) {
            controller.openCard(cardId)
            val gen = controller.beginAuthentication(cardId)!!
            controller.onAuthenticationSucceeded(gen, sampleDetails(cardId = cardId))
            controller.onAppBackgrounded()
            assertFalse(controller.state.isRevealed)
        }

        // lockImmediately cancels return window.
        revealAndBackground("card-1")
        nowMs = 5_000L
        controller.lockImmediately()
        controller.onAppResumed()
        assertFalse(controller.state.isRevealed)

        // Screen off cancels return window.
        revealAndBackground("card-1")
        nowMs = 10_000L
        controller.onScreenOff()
        controller.onAppResumed()
        assertFalse(controller.state.isRevealed)

        // Returning to the stack (closeCard) cancels return window.
        revealAndBackground("card-1")
        nowMs = 15_000L
        controller.closeCard()
        controller.openCard("card-1")
        controller.onAppResumed()
        assertFalse(controller.state.isRevealed)

        // Opening a different card never transfers suspended access.
        revealAndBackground("card-1")
        nowMs = 20_000L
        controller.openCard("card-2")
        controller.onAppResumed()
        assertFalse(controller.state.isRevealed)
        assertEquals("card-2", controller.state.centeredCardId)
    }

    @Test
    fun enforcesInactivityTimeoutAcrossForegroundAndOverlappingReturnWindow() {
        var nowMs = 0L
        val controller = RevealSessionController(elapsedRealtimeMs = { nowMs })

        fun revealCard() {
            controller.openCard("card-1")
            val gen = controller.beginAuthentication("card-1")!!
            controller.onAuthenticationSucceeded(gen, sampleDetails())
            assertTrue(controller.state.isRevealed)
        }

        // Exact issue #5 overlapping scenario: idle 50s, leave, return 11s later -> locked.
        revealCard()
        assertEquals(RevealSessionController.INACTIVITY_TIMEOUT_MS, controller.remainingInactivityMs())
        nowMs = 50_000L
        controller.onAppBackgrounded()
        nowMs = 61_000L
        controller.onAppResumed()
        assertFalse(controller.state.isRevealed)
        assertNull(controller.remainingInactivityMs())

        // Idle 50s, leave, return 9s later (t=59s) -> resumed WITHOUT resetting inactivity deadline.
        nowMs = 100_000L
        revealCard()
        nowMs = 150_000L
        controller.onAppBackgrounded()
        nowMs = 159_000L
        controller.onAppResumed()
        assertTrue(controller.state.isRevealed)
        assertTrue(controller.state.resumedFromBackground)
        assertEquals(1_000L, controller.remainingInactivityMs())

        // Still revealed at 59_999ms idle; locks at 60_000ms idle.
        nowMs = 159_999L
        assertFalse(controller.checkInactivity())
        assertTrue(controller.state.isRevealed)
        nowMs = 160_000L
        assertTrue(controller.checkInactivity())
        assertFalse(controller.state.isRevealed)

        // User interaction before expiry refreshes the 60s inactivity window.
        nowMs = 200_000L
        revealCard()
        nowMs = 245_000L
        val prevVersion = controller.state.interactionVersion
        assertTrue(controller.recordUserInteraction())
        assertTrue(controller.state.interactionVersion > prevVersion)
        assertEquals(60_000L, controller.remainingInactivityMs())
        nowMs = 304_999L
        assertFalse(controller.checkInactivity())
        assertTrue(controller.state.isRevealed)

        // User interaction at or after expiry locks immediately instead of reviving.
        nowMs = 305_000L
        assertFalse(controller.recordUserInteraction())
        assertFalse(controller.state.isRevealed)
        assertNull(controller.state.revealedDetails)

        // Leaving when already expired does not create a resumable session.
        nowMs = 400_000L
        revealCard()
        nowMs = 460_000L
        controller.onAppBackgrounded()
        controller.onAppResumed()
        assertFalse(controller.state.isRevealed)
    }

    @Test
    fun recordUserInteractionWhileLockedDoesNothing() {
        var nowMs = 0L
        val controller = RevealSessionController(elapsedRealtimeMs = { nowMs })
        controller.openCard("card-1")
        val initialVersion = controller.state.interactionVersion
        nowMs = 5_000L
        assertFalse(controller.recordUserInteraction())
        assertEquals(initialVersion, controller.state.interactionVersion)
        assertFalse(controller.state.isRevealed)
        assertNull(controller.remainingInactivityMs())
    }

    @Test
    fun repeatedBackgroundPreservesInteractionTimestampAndResumingAuthPromptStaysAlive() {
        var nowMs = 0L
        val controller = RevealSessionController(elapsedRealtimeMs = { nowMs })
        controller.openCard("card-1")
        val gen = controller.beginAuthentication("card-1")!!
        controller.onAuthenticationSucceeded(gen, sampleDetails())

        nowMs = 50_000L
        controller.onAppBackgrounded()
        nowMs = 52_000L
        controller.onAppBackgrounded()
        nowMs = 59_000L
        controller.onAppResumed()
        assertTrue(controller.state.isRevealed)
        assertEquals(1_000L, controller.remainingInactivityMs())

        // On resume during pending device-credential auth, prompt stays alive without leaking.
        controller.closeCard()
        controller.openCard("card-1")
        val fallbackGen = controller.beginAuthentication("card-1")!!
        controller.onAppBackgrounded()
        controller.onAppResumed()
        assertTrue(controller.state.isAuthenticating)
        assertFalse(controller.state.isRevealed)
        controller.onAuthenticationSucceeded(fallbackGen, sampleDetails())
        assertTrue(controller.state.isRevealed)

        // Clock moving backwards fails closed.
        val revealedAt = nowMs
        controller.onAppBackgrounded()
        nowMs = revealedAt - 1L
        controller.onAppResumed()
        assertFalse(controller.state.isRevealed)
    }

    @Test
    fun deleteConfirmationHidesDetailsCancelsReturnWindowAndPreservesCardOnCancelOrFailure() {
        var nowMs = 0L
        val controller = RevealSessionController(elapsedRealtimeMs = { nowMs })
        controller.openCard("card-1")
        val revealGen = controller.beginAuthentication("card-1")!!
        controller.onAuthenticationSucceeded(revealGen, sampleDetails())
        assertTrue(controller.state.isRevealed)

        // Opening overflow menu prevents focus-loss from closing the revealed card,
        // while real backgrounding (onPause/onStop) still hides details immediately.
        controller.setOverflowMenuOpen(true)
        controller.onWindowFocusLost()
        assertTrue(controller.state.isRevealed)

        controller.onAppBackgrounded()
        assertFalse(controller.state.isRevealed)
        nowMs = 5_000L
        controller.onAppResumed()
        assertTrue(controller.state.isRevealed)

        // Requesting delete confirmation immediately hides details and clears return window.
        assertFalse(controller.requestDeleteConfirmation("card-2"))
        assertTrue(controller.requestDeleteConfirmation("card-1"))
        assertEquals("card-1", controller.state.deleteConfirmationCardId)
        assertFalse(controller.state.isRevealed)
        assertNull(controller.state.revealedDetails)

        // Focus loss from the AlertDialog keeps the confirmation dialog open without leaking details.
        controller.onWindowFocusLost()
        assertEquals("card-1", controller.state.deleteConfirmationCardId)
        assertFalse(controller.state.isRevealed)
        controller.onAppResumed()
        assertEquals("card-1", controller.state.deleteConfirmationCardId)
        assertFalse(controller.state.isRevealed)

        // Real backgrounding (onPause/onStop) dismisses the confirmation dialog cleanly.
        controller.onAppBackgrounded()
        assertNull(controller.state.deleteConfirmationCardId)
        assertFalse(controller.state.isRevealed)

        // Re-reveal and request delete confirmation to test cancellation path.
        val revealGenConfirm = controller.beginAuthentication("card-1")!!
        controller.onAuthenticationSucceeded(revealGenConfirm, sampleDetails())
        assertTrue(controller.requestDeleteConfirmation("card-1"))
        assertEquals("card-1", controller.state.deleteConfirmationCardId)

        // Cancelling confirmation leaves the card centered and locked with no return window.
        controller.cancelDeleteConfirmation()
        assertNull(controller.state.deleteConfirmationCardId)
        assertEquals("card-1", controller.state.centeredCardId)
        assertFalse(controller.state.isRevealed)

        // Cannot begin delete authentication without explicit confirmation.
        assertNull(controller.beginDeleteAuthentication("card-1"))

        // Confirming delete after fresh reveal or resumed return window requires fresh auth.
        assertFalse(controller.requestDeleteConfirmation("card-1"))
        val revealGen2 = controller.beginAuthentication("card-1")!!
        controller.onAuthenticationSucceeded(revealGen2, sampleDetails())
        controller.onAppBackgrounded()
        nowMs = 10_000L
        controller.onAppResumed()
        assertTrue(controller.state.isRevealed)
        assertNull(controller.beginDeleteAuthentication("card-1"))
        assertTrue(controller.requestDeleteConfirmation("card-1"))
        assertNull(controller.beginDeleteAuthentication("card-2"))

        val deleteGenCancel = controller.beginDeleteAuthentication("card-1")!!
        assertNull(controller.state.deleteConfirmationCardId)
        assertTrue(controller.state.isAuthenticatingForDelete)
        assertFalse(controller.state.isRevealed)
        // Device credential fallback pause/focus-loss keeps in-flight delete auth alive.
        controller.onAppBackgrounded()
        controller.onWindowFocusLost()
        controller.onAppResumed()
        assertTrue(controller.state.isAuthenticatingForDelete)

        controller.onDeleteAuthenticationCancelled(deleteGenCancel)
        assertFalse(controller.state.isAuthenticatingForDelete)
        assertEquals("card-1", controller.state.centeredCardId)
        assertEquals(RevealStatusNotice.DELETE_CANCELLED, controller.state.statusNotice)
        assertFalse(controller.completeDeleteAuthentication(deleteGenCancel, "card-1"))

        // Failed delete auth leaves card intact and locked (requires fresh reveal + confirmation).
        assertNull(controller.beginDeleteAuthentication("card-1"))
        val revealGen3 = controller.beginAuthentication("card-1")!!
        controller.onAuthenticationSucceeded(revealGen3, sampleDetails())
        assertTrue(controller.requestDeleteConfirmation("card-1"))
        val deleteGenFail = controller.beginDeleteAuthentication("card-1")!!
        controller.onDeleteAuthenticationFailed(deleteGenFail, RevealStatusNotice.DELETE_FAILED)
        assertFalse(controller.state.isAuthenticatingForDelete)
        assertEquals("card-1", controller.state.centeredCardId)
        assertEquals(RevealStatusNotice.DELETE_FAILED, controller.state.statusNotice)
        assertFalse(controller.completeDeleteAuthentication(deleteGenFail, "card-1"))
    }

    @Test
    fun deleteAuthenticationAuthorizesOnceAndScreenOffInvalidatesConfirmationAndInFlightAuth() {
        var nowMs = 0L
        val controller = RevealSessionController(elapsedRealtimeMs = { nowMs })
        controller.openCard("card-1")
        val revealGen = controller.beginAuthentication("card-1")!!
        controller.onAuthenticationSucceeded(revealGen, sampleDetails())

        // Opening overflow menu after inactivity expiry locks instead of extending reveal.
        nowMs = RevealSessionController.INACTIVITY_TIMEOUT_MS
        controller.setOverflowMenuOpen(true)
        assertFalse(controller.state.isRevealed)
        controller.onWindowFocusLost()
        assertFalse(controller.state.isRevealed)

        // Screen off closes confirmation dialog and locks immediately.
        val revealGenConfirm = controller.beginAuthentication("card-1")!!
        controller.onAuthenticationSucceeded(revealGenConfirm, sampleDetails())
        assertTrue(controller.requestDeleteConfirmation("card-1"))
        controller.onScreenOff()
        assertNull(controller.state.deleteConfirmationCardId)
        assertFalse(controller.state.isRevealed)
        assertNull(controller.beginDeleteAuthentication("card-1"))

        // Screen off invalidates in-flight delete authentication.
        val revealGenStale = controller.beginAuthentication("card-1")!!
        controller.onAuthenticationSucceeded(revealGenStale, sampleDetails())
        assertTrue(controller.requestDeleteConfirmation("card-1"))
        val staleDeleteGen = controller.beginDeleteAuthentication("card-1")!!
        controller.onScreenOff()
        assertFalse(controller.state.isAuthenticatingForDelete)
        assertFalse(controller.completeDeleteAuthentication(staleDeleteGen, "card-1"))
        assertNull(controller.beginDeleteAuthentication("card-1"))

        // Matching generation authorizes the exact card once; wrong card and duplicate callbacks are rejected.
        val revealGenValid = controller.beginAuthentication("card-1")!!
        controller.onAuthenticationSucceeded(revealGenValid, sampleDetails())
        assertTrue(controller.requestDeleteConfirmation("card-1"))
        val validDeleteGen = controller.beginDeleteAuthentication("card-1")!!
        assertFalse(controller.completeDeleteAuthentication(validDeleteGen, "card-2"))
        assertTrue(controller.state.isAuthenticatingForDelete)
        assertTrue(controller.completeDeleteAuthentication(validDeleteGen, "card-1"))
        assertFalse(controller.state.isAuthenticatingForDelete)
        assertFalse(controller.completeDeleteAuthentication(validDeleteGen, "card-1"))

        // Attempting delete directly while revealed without confirmation is rejected.
        val revealGen2 = controller.beginAuthentication("card-1")!!
        controller.onAuthenticationSucceeded(revealGen2, sampleDetails())
        assertNull(controller.beginDeleteAuthentication("card-1"))
        assertTrue(controller.state.isRevealed)
        assertTrue(controller.requestDeleteConfirmation("card-1"))
        val deleteAfterConfirm = controller.beginDeleteAuthentication("card-1")!!
        assertFalse(controller.state.isRevealed)
        controller.onAuthenticationSucceeded(revealGen2, sampleDetails())
        assertFalse(controller.state.isRevealed)
        assertTrue(controller.completeDeleteAuthentication(deleteAfterConfirm, "card-1"))
    }
}
