package dev.geeb.wallet.security

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.geeb.wallet.model.CardPaymentDetails

enum class RevealStatusNotice {
    AUTH_CANCELLED,
    AUTH_FAILED,
    DELETE_CANCELLED,
    DELETE_FAILED,
    SECURE_AUTH_UNAVAILABLE,
    KEY_INVALIDATED,
    KEY_UNAVAILABLE,
    DATA_ERROR,
}

data class RevealSessionState(
    val centeredCardId: String? = null,
    val revealedDetails: CardPaymentDetails? = null,
    val isAuthenticating: Boolean = false,
    val isAuthenticatingForDelete: Boolean = false,
    val deleteConfirmationCardId: String? = null,
    val statusNotice: RevealStatusNotice? = null,
    val resumedFromBackground: Boolean = false,
    val interactionVersion: Long = 0L,
) {
    val isRevealed: Boolean get() = revealedDetails != null
}

private data class SuspendedRevealSession(
    val cardId: String,
    val details: CardPaymentDetails,
    val backgroundedAtMs: Long,
    val lastInteractionAtMs: Long,
)

/**
 * Coordinates the locked/revealed lifecycle for the currently centered card.
 * Revealed payment details and return-window state stay strictly in memory and are cleared immediately on lock events.
 */
class RevealSessionController(
    private val elapsedRealtimeMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    companion object {
        const val RETURN_WINDOW_MS = 30_000L
        const val INACTIVITY_TIMEOUT_MS = 60_000L
    }

    var state by mutableStateOf(RevealSessionState())
        private set

    private var authGeneration: Long = 0L
    private var pendingCardId: String? = null
    private var pendingDeleteCardId: String? = null
    private var isOverflowMenuOpen: Boolean = false
    private var lastInteractionAtMs: Long? = null
    private var suspendedSession: SuspendedRevealSession? = null

    fun openCard(cardId: String) {
        authGeneration += 1L
        pendingCardId = null
        pendingDeleteCardId = null
        isOverflowMenuOpen = false
        clearSessionTimers()
        state = RevealSessionState(centeredCardId = cardId)
    }

    fun setOverflowMenuOpen(isOpen: Boolean) {
        isOverflowMenuOpen = isOpen && state.isRevealed
    }

    fun beginAuthentication(cardId: String): Long? {
        if (
            state.centeredCardId != cardId ||
            state.isRevealed ||
            state.isAuthenticating ||
            state.isAuthenticatingForDelete
        ) {
            return null
        }
        clearSessionTimers()
        isOverflowMenuOpen = false
        pendingDeleteCardId = null
        val generation = ++authGeneration
        pendingCardId = cardId
        state = state.copy(
            isAuthenticating = true,
            isAuthenticatingForDelete = false,
            deleteConfirmationCardId = null,
            revealedDetails = null,
            statusNotice = null,
            resumedFromBackground = false,
        )
        return generation
    }

    fun requestDeleteConfirmation(cardId: String): Boolean {
        if (state.centeredCardId != cardId || !state.isRevealed) {
            return false
        }
        authGeneration += 1L
        pendingCardId = null
        pendingDeleteCardId = null
        isOverflowMenuOpen = false
        clearSessionTimers()
        state = state.copy(
            revealedDetails = null,
            isAuthenticating = false,
            isAuthenticatingForDelete = false,
            deleteConfirmationCardId = cardId,
            statusNotice = null,
            resumedFromBackground = false,
        )
        return true
    }

    fun cancelDeleteConfirmation() {
        if (state.deleteConfirmationCardId == null) return
        state = state.copy(deleteConfirmationCardId = null)
    }

    fun beginDeleteAuthentication(cardId: String): Long? {
        if (
            state.centeredCardId != cardId ||
            state.isAuthenticating ||
            state.isAuthenticatingForDelete
        ) {
            return null
        }
        clearSessionTimers()
        isOverflowMenuOpen = false
        pendingCardId = null
        val generation = ++authGeneration
        pendingDeleteCardId = cardId
        state = state.copy(
            revealedDetails = null,
            isAuthenticating = false,
            isAuthenticatingForDelete = true,
            deleteConfirmationCardId = null,
            statusNotice = null,
            resumedFromBackground = false,
        )
        return generation
    }

    fun completeDeleteAuthentication(generation: Long, cardId: String): Boolean {
        if (
            generation != authGeneration ||
            !state.isAuthenticatingForDelete ||
            state.centeredCardId != cardId ||
            pendingDeleteCardId != cardId
        ) {
            return false
        }
        pendingDeleteCardId = null
        isOverflowMenuOpen = false
        clearSessionTimers()
        state = state.copy(
            revealedDetails = null,
            isAuthenticating = false,
            isAuthenticatingForDelete = false,
            deleteConfirmationCardId = null,
            statusNotice = null,
            resumedFromBackground = false,
        )
        return true
    }

    fun onDeleteAuthenticationCancelled(generation: Long) {
        if (generation != authGeneration || !state.isAuthenticatingForDelete) return
        pendingDeleteCardId = null
        clearSessionTimers()
        state = state.copy(
            revealedDetails = null,
            isAuthenticating = false,
            isAuthenticatingForDelete = false,
            deleteConfirmationCardId = null,
            statusNotice = RevealStatusNotice.DELETE_CANCELLED,
            resumedFromBackground = false,
        )
    }

    fun onDeleteAuthenticationFailed(generation: Long, notice: RevealStatusNotice) {
        if (generation != authGeneration || !state.isAuthenticatingForDelete) return
        pendingDeleteCardId = null
        clearSessionTimers()
        state = state.copy(
            revealedDetails = null,
            isAuthenticating = false,
            isAuthenticatingForDelete = false,
            deleteConfirmationCardId = null,
            statusNotice = notice,
            resumedFromBackground = false,
        )
    }

    fun onAuthenticationSucceeded(generation: Long, details: CardPaymentDetails) {
        if (
            generation != authGeneration ||
            !state.isAuthenticating ||
            state.centeredCardId != details.cardId ||
            pendingCardId != details.cardId
        ) {
            return
        }
        pendingCardId = null
        suspendedSession = null
        lastInteractionAtMs = elapsedRealtimeMs()
        state = state.copy(
            revealedDetails = details,
            isAuthenticating = false,
            statusNotice = null,
            resumedFromBackground = false,
            interactionVersion = state.interactionVersion + 1L,
        )
    }

    fun onAuthenticationCancelled(generation: Long) {
        if (generation != authGeneration) return
        pendingCardId = null
        clearSessionTimers()
        state = state.copy(
            revealedDetails = null,
            isAuthenticating = false,
            statusNotice = RevealStatusNotice.AUTH_CANCELLED,
            resumedFromBackground = false,
        )
    }

    fun onAuthenticationFailed(generation: Long, notice: RevealStatusNotice) {
        if (generation != authGeneration) return
        pendingCardId = null
        clearSessionTimers()
        state = state.copy(
            revealedDetails = null,
            isAuthenticating = false,
            statusNotice = notice,
            resumedFromBackground = false,
        )
    }

    fun showNotice(notice: RevealStatusNotice) {
        authGeneration += 1L
        pendingCardId = null
        pendingDeleteCardId = null
        isOverflowMenuOpen = false
        clearSessionTimers()
        state = state.copy(
            revealedDetails = null,
            isAuthenticating = false,
            isAuthenticatingForDelete = false,
            deleteConfirmationCardId = null,
            statusNotice = notice,
            resumedFromBackground = false,
        )
    }

    fun lockImmediately() {
        authGeneration += 1L
        pendingCardId = null
        pendingDeleteCardId = null
        isOverflowMenuOpen = false
        clearSessionTimers()
        state = state.copy(
            revealedDetails = null,
            isAuthenticating = false,
            isAuthenticatingForDelete = false,
            deleteConfirmationCardId = null,
            statusNotice = null,
            resumedFromBackground = false,
        )
    }

    fun onWindowFocusLost() {
        // Keep the revealed card open while its own overflow DropdownMenu popup holds window focus.
        // Real pause/stop events still hide details immediately via onAppBackgrounded().
        if (isOverflowMenuOpen && state.isRevealed) return
        onAppBackgrounded()
    }

    fun onAppBackgrounded() {
        isOverflowMenuOpen = false
        // Keep an active system auth prompt alive for device-credential fallback UI;
        // nothing sensitive is revealed while authenticating.
        if ((state.isAuthenticating || state.isAuthenticatingForDelete) && !state.isRevealed) return
        // Keep the already-locked delete confirmation dialog open across dialog focus loss.
        if (state.deleteConfirmationCardId != null && !state.isRevealed) return
        // Preserve the original background and interaction timestamps across repeated pause/stop callbacks.
        if (suspendedSession != null && !state.isRevealed) return

        val details = state.revealedDetails
        if (details != null && state.centeredCardId == details.cardId) {
            val now = elapsedRealtimeMs()
            val lastInteraction = lastInteractionAtMs
            if (lastInteraction == null || isInactivityExpired(now, lastInteraction)) {
                lockImmediately()
                return
            }
            authGeneration += 1L
            pendingCardId = null
            pendingDeleteCardId = null
            suspendedSession = SuspendedRevealSession(
                cardId = details.cardId,
                details = details,
                backgroundedAtMs = now,
                lastInteractionAtMs = lastInteraction,
            )
            lastInteractionAtMs = null
            state = state.copy(
                revealedDetails = null,
                isAuthenticating = false,
                isAuthenticatingForDelete = false,
                deleteConfirmationCardId = null,
                statusNotice = null,
                resumedFromBackground = false,
            )
        } else {
            lockImmediately()
        }
    }

    fun onAppResumed() {
        val suspended = suspendedSession ?: run {
            if (state.isRevealed) checkInactivity()
            return
        }
        suspendedSession = null
        val now = elapsedRealtimeMs()
        val awayDurationMs = now - suspended.backgroundedAtMs
        val idleDurationMs = now - suspended.lastInteractionAtMs
        if (
            suspended.cardId == state.centeredCardId &&
            awayDurationMs >= 0L &&
            awayDurationMs < RETURN_WINDOW_MS &&
            idleDurationMs >= 0L &&
            idleDurationMs < INACTIVITY_TIMEOUT_MS
        ) {
            // Do not reset lastInteractionAtMs: returning from background is not a new interaction.
            lastInteractionAtMs = suspended.lastInteractionAtMs
            state = state.copy(
                revealedDetails = suspended.details,
                isAuthenticating = false,
                statusNotice = null,
                resumedFromBackground = true,
            )
        } else {
            lockImmediately()
        }
    }

    fun recordUserInteraction() {
        if (!state.isRevealed) return
        val now = elapsedRealtimeMs()
        val last = lastInteractionAtMs
        if (isInactivityExpired(now, last)) {
            lockImmediately()
            return
        }
        if (now != last) {
            lastInteractionAtMs = now
            state = state.copy(interactionVersion = state.interactionVersion + 1L)
        }
    }

    fun remainingInactivityMs(): Long? {
        if (!state.isRevealed) return null
        val last = lastInteractionAtMs ?: return 0L
        val elapsedMs = elapsedRealtimeMs() - last
        if (elapsedMs < 0L) return 0L
        return (INACTIVITY_TIMEOUT_MS - elapsedMs).coerceAtLeast(0L)
    }

    fun checkInactivity(): Boolean {
        if (!state.isRevealed) return false
        if (isInactivityExpired(elapsedRealtimeMs(), lastInteractionAtMs)) {
            lockImmediately()
            return true
        }
        return false
    }

    fun onScreenOff() {
        lockImmediately()
    }

    fun closeCard() {
        authGeneration += 1L
        pendingCardId = null
        pendingDeleteCardId = null
        isOverflowMenuOpen = false
        clearSessionTimers()
        state = RevealSessionState()
    }

    private fun isInactivityExpired(now: Long, last: Long?): Boolean =
        last == null || now < last || now - last >= INACTIVITY_TIMEOUT_MS

    private fun clearSessionTimers() {
        lastInteractionAtMs = null
        suspendedSession = null
    }
}
