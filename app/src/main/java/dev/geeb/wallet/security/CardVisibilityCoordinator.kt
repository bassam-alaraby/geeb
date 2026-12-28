package dev.geeb.wallet.security

import dev.geeb.wallet.data.CardVisibilityStore
import dev.geeb.wallet.data.WalletRepository
import dev.geeb.wallet.data.WalletStorageException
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
    val subtitleClearNames: String,
    val subtitleSyncSingleCard: String,
    val subtitleSyncCardProgress: String,
)

/**
 * Coordinates authentication-gated updates to global card-front visibility settings.
 *
 * When turning cardholder name display ON with saved cards, decrypts only the normalized
 * cardholder name from encrypted payment envelopes using the auth-bound payment key before
 * updating card fronts. On API 30+ where each CryptoObject authorizes one cipher operation,
 * prompts sequentially per card so every decryption stays hardware-bound under ADR-0002.
 */
class CardVisibilityCoordinator(
    private val repository: WalletRepository,
    private val visibilityStore: CardVisibilityStore,
    private val isSecureAuthAvailable: () -> Boolean,
    private val requiresPerOperationAuth: Boolean,
    private val authenticator: CardAuthenticator,
    private val prompts: VisibilityPromptText,
    private val onStateApplied: (visibility: CardFrontVisibility, updatedFronts: List<CardFront>?) -> Unit,
) {
    private var isAuthenticating: Boolean = false

    fun requestVisibilityChange(
        current: CardFrontVisibility,
        requested: CardFrontVisibility,
        cards: List<CardFront>,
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

        val turningNamesOn = !current.showCardholderName && requested.showCardholderName
        val turningNamesOff = current.showCardholderName && !requested.showCardholderName

        isAuthenticating = true
        fun finish(notice: VisibilityStatusNotice?) {
            isAuthenticating = false
            onResult(notice)
        }

        when {
            turningNamesOn && cards.isNotEmpty() && requiresPerOperationAuth -> {
                syncCardholderNamesPerCard(
                    cards = cards,
                    index = 0,
                    collectedNames = LinkedHashMap(cards.size),
                    requested = requested,
                    finish = ::finish,
                )
            }

            turningNamesOn && cards.isNotEmpty() -> {
                authenticator.authenticateWithoutCrypto(
                    title = prompts.title,
                    subtitle = if (cards.size == 1) {
                        prompts.subtitleSyncSingleCard.format(cards.single().label)
                    } else {
                        prompts.subtitleGeneral
                    },
                ) { authResult ->
                    when (authResult) {
                        is DeviceAuthResult.Cancelled -> finish(VisibilityStatusNotice.AUTH_CANCELLED)
                        is DeviceAuthResult.Failed -> finish(authResult.notice.toVisibilityNotice())
                        is DeviceAuthResult.Succeeded -> {
                            try {
                                val collected = LinkedHashMap<String, String?>(cards.size)
                                for (card in cards) {
                                    val cipher = authResult.unlockedCipher ?: repository.prepareRevealCipher()
                                    collected[card.id] = repository.decryptCardholderName(card.id, cipher)
                                }
                                commitNamesOnAndPersist(requested, collected, ::finish)
                            } catch (e: WalletStorageException) {
                                finish(e.toVisibilityNotice())
                            } catch (_: Throwable) {
                                finish(VisibilityStatusNotice.DATA_ERROR)
                            }
                        }
                    }
                }
            }

            turningNamesOff -> {
                authenticator.authenticateWithoutCrypto(
                    title = prompts.title,
                    subtitle = prompts.subtitleClearNames,
                ) { authResult ->
                    when (authResult) {
                        is DeviceAuthResult.Cancelled -> finish(VisibilityStatusNotice.AUTH_CANCELLED)
                        is DeviceAuthResult.Failed -> finish(authResult.notice.toVisibilityNotice())
                        is DeviceAuthResult.Succeeded -> {
                            try {
                                val clearedFronts = repository.clearCardholderNamesOnFronts()
                                visibilityStore.save(requested)
                                onStateApplied(requested, clearedFronts)
                                finish(null)
                            } catch (e: WalletStorageException) {
                                finish(e.toVisibilityNotice())
                            } catch (_: Throwable) {
                                finish(VisibilityStatusNotice.DATA_ERROR)
                            }
                        }
                    }
                }
            }

            else -> {
                authenticator.authenticateWithoutCrypto(
                    title = prompts.title,
                    subtitle = prompts.subtitleGeneral,
                ) { authResult ->
                    when (authResult) {
                        is DeviceAuthResult.Cancelled -> finish(VisibilityStatusNotice.AUTH_CANCELLED)
                        is DeviceAuthResult.Failed -> finish(authResult.notice.toVisibilityNotice())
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
            }
        }
    }

    private fun syncCardholderNamesPerCard(
        cards: List<CardFront>,
        index: Int,
        collectedNames: MutableMap<String, String?>,
        requested: CardFrontVisibility,
        finish: (VisibilityStatusNotice?) -> Unit,
    ) {
        val card = cards[index]
        val preparedCipher = try {
            repository.prepareRevealCipher()
        } catch (e: WalletStorageException) {
            collectedNames.clear()
            finish(e.toVisibilityNotice())
            return
        } catch (_: Throwable) {
            collectedNames.clear()
            finish(VisibilityStatusNotice.DATA_ERROR)
            return
        }

        val subtitle = if (cards.size == 1) {
            prompts.subtitleSyncSingleCard.format(card.label)
        } else {
            prompts.subtitleSyncCardProgress.format(index + 1, cards.size)
        }

        authenticator.authenticate(
            title = prompts.title,
            subtitle = subtitle,
            decryptCipher = preparedCipher,
        ) { authResult ->
            when (authResult) {
                is DeviceAuthResult.Cancelled -> {
                    collectedNames.clear()
                    finish(VisibilityStatusNotice.AUTH_CANCELLED)
                }

                is DeviceAuthResult.Failed -> {
                    collectedNames.clear()
                    finish(authResult.notice.toVisibilityNotice())
                }

                is DeviceAuthResult.Succeeded -> {
                    val unlockedCipher = authResult.unlockedCipher ?: preparedCipher
                    val name = try {
                        repository.decryptCardholderName(card.id, unlockedCipher)
                    } catch (e: WalletStorageException) {
                        collectedNames.clear()
                        finish(e.toVisibilityNotice())
                        return@authenticate
                    } catch (_: Throwable) {
                        collectedNames.clear()
                        finish(VisibilityStatusNotice.DATA_ERROR)
                        return@authenticate
                    }
                    collectedNames[card.id] = name

                    if (index + 1 < cards.size) {
                        syncCardholderNamesPerCard(
                            cards = cards,
                            index = index + 1,
                            collectedNames = collectedNames,
                            requested = requested,
                            finish = finish,
                        )
                    } else {
                        commitNamesOnAndPersist(requested, collectedNames, finish)
                    }
                }
            }
        }
    }

    private fun commitNamesOnAndPersist(
        requested: CardFrontVisibility,
        collectedNames: Map<String, String?>,
        finish: (VisibilityStatusNotice?) -> Unit,
    ) {
        val updatedFronts = try {
            repository.applyCardholderNamesOnFronts(collectedNames)
        } catch (e: WalletStorageException) {
            finish(e.toVisibilityNotice())
            return
        } catch (_: Throwable) {
            finish(VisibilityStatusNotice.DATA_ERROR)
            return
        }

        try {
            visibilityStore.save(requested)
        } catch (_: Throwable) {
            // Fail closed: remove names from fronts if persisting the visibility setting failed.
            runCatching { repository.clearCardholderNamesOnFronts() }
            finish(VisibilityStatusNotice.DATA_ERROR)
            return
        }

        onStateApplied(requested, updatedFronts)
        finish(null)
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

    private fun WalletStorageException.toVisibilityNotice(): VisibilityStatusNotice = when (this) {
        is WalletStorageException.SecureAuthUnavailable -> VisibilityStatusNotice.SECURE_AUTH_UNAVAILABLE
        is WalletStorageException.KeyInvalidated -> VisibilityStatusNotice.KEY_INVALIDATED
        is WalletStorageException.KeyUnavailable -> VisibilityStatusNotice.KEY_UNAVAILABLE
        is WalletStorageException.PaymentRecordMissing,
        is WalletStorageException.CorruptedData,
        -> VisibilityStatusNotice.DATA_ERROR
    }
}
