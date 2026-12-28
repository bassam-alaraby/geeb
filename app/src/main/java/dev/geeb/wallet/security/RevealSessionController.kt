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
    private var lastInteractionAtMs: Long? = null
    private var suspendedSession: SuspendedRevealSession? = null

    fun openCard(cardId: String) {
        authGeneration += 1L
        pendingCardId = null
        lastInteractionAtMs = null
        suspendedSession = null
        state = RevealSessionState(centeredCardId = cardId)
    }

    fun beginAuthentication(cardId: String): Long? {
        if (state.centeredCardId != cardId || state.isRevealed || state.isAuthenticating) {
            return null
        }
        lastInteractionAtMs = null
        suspendedSession = null
        val generation = ++authGeneration
        pendingCardId = cardId
        state = state.copy(
            isAuthenticating = true,
            revealedDetails = null,
            statusNotice = null,
            resumedFromBackground = false,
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
        lastInteractionAtMs = null
        suspendedSession = null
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
        lastInteractionAtMs = null
        suspendedSession = null
        state = state.copy(
            revealedDetails = null,
            isAuthenticating = false,
            statusNotice = notice,
            resumedFromBackground = false,
        )
    }

    fun showNotice(notice: RevealStatusNotice) {
        lastInteractionAtMs = null
        suspendedSession = null
        state = state.copy(
            revealedDetails = null,
            isAuthenticating = false,
            statusNotice = notice,
            resumedFromBackground = false,
        )
    }

    fun lockImmediately() {
        authGeneration += 1L
        pendingCardId = null
        lastInteractionAtMs = null
        suspendedSession = null
        state = state.copy(
            revealedDetails = null,
            isAuthenticating = false,
            statusNotice = null,
            resumedFromBackground = false,
        )
    }

    fun onAppBackgrounded() {
        // Keep an active system auth prompt alive for device-credential fallback UI;
        // nothing sensitive is revealed while authenticating.
        if (state.isAuthenticating && !state.isRevealed) return
        // Preserve the original background and interaction timestamps across repeated pause/stop callbacks.
        if (suspendedSession != null && !state.isRevealed) return

        val details = state.revealedDetails
        if (details != null && state.centeredCardId == details.cardId) {
            val now = elapsedRealtimeMs()
            val lastInteraction = lastInteractionAtMs
            if (lastInteraction == null || now < lastInteraction || now - lastInteraction >= INACTIVITY_TIMEOUT_MS) {
                lockImmediately()
                return
            }
            authGeneration += 1L
            pendingCardId = null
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
        if (last == null || now < last || now - last >= INACTIVITY_TIMEOUT_MS) {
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
        val last = lastInteractionAtMs
        val now = elapsedRealtimeMs()
        if (last == null || now < last || now - last >= INACTIVITY_TIMEOUT_MS) {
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
        lastInteractionAtMs = null
        suspendedSession = null
        state = RevealSessionState()
    }
}
