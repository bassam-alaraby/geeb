package dev.geeb.wallet.security

import dev.geeb.wallet.data.CardVisibilityStore
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardFrontVisibility

enum class VisibilityStatusNotice {
    AUTH_CANCELLED,
    AUTH_FAILED,
    SECURE_AUTH_UNAVAILABLE,
    KEY_INVALIDATED,
    KEY_UNAVAILABLE,
    DATA_ERROR,
}

data class VisibilityPromptText(
    val title: String,
    val subtitleGeneral: String,
)

/**
 * Coordinates single-prompt authentication-gated updates to global card-front visibility settings.
 *
 * Normalized optional cardholder names are stored encrypted in `wallet_fronts.enc` (and hidden
 * from UI, semantics, and animations whenever `showCardholderName` is false), so toggling any
 * visibility field—including Cardholder Name ON/OFF—requires exactly one device authentication
 * prompt regardless of card count and never touches the per-reveal payment wrapping key.
 */
class CardVisibilityCoordinator(
    private val visibilityStore: CardVisibilityStore,
    private val isSecureAuthAvailable: () -> Boolean,
    private val authenticator: CardAuthenticator,
    private val prompts: VisibilityPromptText,
    private val onStateApplied: (visibility: CardFrontVisibility, updatedFronts: List<CardFront>?) -> Unit,
) {
    private var isAuthenticating: Boolean = false

    fun requestVisibilityChange(
        current: CardFrontVisibility,
        requested: CardFrontVisibility,
        @Suppress("UNUSED_PARAMETER") cards: List<CardFront>,
        onResult: (VisibilityStatusNotice?) -> Unit,
    ) {
        if (isAuthenticating) {
            onResult(null)
            return
        }
        if (requested == current) {
            onResult(null)
            return
        }
        if (!isSecureAuthAvailable()) {
            onResult(VisibilityStatusNotice.SECURE_AUTH_UNAVAILABLE)
            return
        }

        isAuthenticating = true
        var finished = false
        fun finish(notice: VisibilityStatusNotice?) {
            if (finished) return
            finished = true
            isAuthenticating = false
            onResult(notice)
        }

        try {
            authenticator.authenticateWithoutCrypto(
                title = prompts.title,
                subtitle = prompts.subtitleGeneral,
            ) { authResult ->
                when (authResult) {
                    is DeviceAuthResult.Cancelled -> {
                        finish(VisibilityStatusNotice.AUTH_CANCELLED)
                    }

                    is DeviceAuthResult.Failed -> {
                        finish(authResult.notice.toVisibilityNotice())
                    }

                    is DeviceAuthResult.Succeeded -> {
                        try {
                            visibilityStore.save(requested)
                            onStateApplied(requested, null)
                            finish(null)
                        } catch (_: Throwable) {
                            finish(VisibilityStatusNotice.DATA_ERROR)
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            finish(VisibilityStatusNotice.AUTH_FAILED)
        }
    }

    private fun RevealStatusNotice.toVisibilityNotice(): VisibilityStatusNotice = when (this) {
        RevealStatusNotice.AUTH_CANCELLED,
        RevealStatusNotice.DELETE_CANCELLED,
        -> VisibilityStatusNotice.AUTH_CANCELLED

        RevealStatusNotice.SECURE_AUTH_UNAVAILABLE -> VisibilityStatusNotice.SECURE_AUTH_UNAVAILABLE
        RevealStatusNotice.KEY_INVALIDATED -> VisibilityStatusNotice.KEY_INVALIDATED
        RevealStatusNotice.KEY_UNAVAILABLE -> VisibilityStatusNotice.KEY_UNAVAILABLE
        RevealStatusNotice.DATA_ERROR -> VisibilityStatusNotice.DATA_ERROR
        RevealStatusNotice.AUTH_FAILED,
        RevealStatusNotice.DELETE_FAILED,
        -> VisibilityStatusNotice.AUTH_FAILED
    }
}
