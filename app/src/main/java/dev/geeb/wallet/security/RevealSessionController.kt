package dev.geeb.wallet.security

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.geeb.wallet.model.CardPaymentDetails

enum class RevealStatusNotice {
    AUTH_CANCELLED,
    AUTH_FAILED,
    SECURE_AUTH_UNAVAILABLE,
    KEY_INVALIDATED,
    KEY_UNAVAILABLE,
    DATA_ERROR,
}

data class RevealSessionState(
    val centeredCardId: String? = null,
    val revealedDetails: CardPaymentDetails? = null,
    val isAuthenticating: Boolean = false,
    val statusNotice: RevealStatusNotice? = null,
) {
    val isRevealed: Boolean get() = revealedDetails != null
}

/**
 * Coordinates the locked/revealed lifecycle for the currently centered card.
 * Revealed payment details stay strictly in memory and are cleared immediately on lock events.
 */
class RevealSessionController {
    var state by mutableStateOf(RevealSessionState())
        private set

    private var authGeneration: Long = 0L
    private var pendingCardId: String? = null

    fun openCard(cardId: String) {
        authGeneration += 1L
        pendingCardId = null
        state = RevealSessionState(centeredCardId = cardId)
    }

    fun beginAuthentication(cardId: String): Long? {
        if (state.centeredCardId != cardId || state.isRevealed || state.isAuthenticating) {
            return null
        }
        val generation = ++authGeneration
        pendingCardId = cardId
        state = state.copy(
            isAuthenticating = true,
            revealedDetails = null,
            statusNotice = null,
        )
        return generation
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
        state = state.copy(
            revealedDetails = details,
            isAuthenticating = false,
            statusNotice = null,
        )
    }

    fun onAuthenticationCancelled(generation: Long) {
        if (generation != authGeneration) return
        pendingCardId = null
        state = state.copy(
            revealedDetails = null,
            isAuthenticating = false,
            statusNotice = RevealStatusNotice.AUTH_CANCELLED,
        )
    }

    fun onAuthenticationFailed(generation: Long, notice: RevealStatusNotice) {
        if (generation != authGeneration) return
        pendingCardId = null
        state = state.copy(
            revealedDetails = null,
            isAuthenticating = false,
            statusNotice = notice,
        )
    }

    fun showNotice(notice: RevealStatusNotice) {
        state = state.copy(
            revealedDetails = null,
            isAuthenticating = false,
            statusNotice = notice,
        )
    }

    fun lockImmediately() {
        authGeneration += 1L
        pendingCardId = null
        state = state.copy(
            revealedDetails = null,
            isAuthenticating = false,
            statusNotice = null,
        )
    }

    fun onAppBackgrounded() {
        // Keep an active system auth prompt alive for device-credential fallback UI;
        // nothing sensitive is revealed while authenticating.
        if (state.isAuthenticating && !state.isRevealed) return
        lockImmediately()
    }

    fun onScreenOff() {
        lockImmediately()
    }

    fun closeCard() {
        authGeneration += 1L
        pendingCardId = null
        state = RevealSessionState()
    }
}
