package dev.geeb.wallet

import dev.geeb.wallet.data.CardVisibilityStore
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardFrontVisibility
import dev.geeb.wallet.model.CardNetwork
import dev.geeb.wallet.security.CardAuthenticator
import dev.geeb.wallet.security.CardVisibilityCoordinator
import dev.geeb.wallet.security.DeviceAuthResult
import dev.geeb.wallet.security.RevealStatusNotice
import dev.geeb.wallet.security.VisibilityPromptText
import dev.geeb.wallet.security.VisibilityStatusNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.Cipher

class CardVisibilityCoordinatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class ScriptedAuthenticator(
        private val responses: ArrayDeque<() -> DeviceAuthResult> = ArrayDeque(),
    ) : CardAuthenticator {
        val cryptoCalls = mutableListOf<String>()
        val nonCryptoCalls = mutableListOf<String>()

        fun enqueue(handler: () -> DeviceAuthResult) {
            responses.addLast(handler)
        }

        override fun authenticate(
            title: String,
            subtitle: String,
            decryptCipher: Cipher?,
            onResult: (DeviceAuthResult) -> Unit,
        ) {
            cryptoCalls += subtitle
            val next = responses.removeFirstOrNull() ?: error("No scripted auth response")
            onResult(next())
        }

        override fun authenticateWithoutCrypto(
            title: String,
            subtitle: String,
            onResult: (DeviceAuthResult) -> Unit,
        ) {
            nonCryptoCalls += subtitle
            val next = responses.removeFirstOrNull() ?: error("No scripted auth response")
            onResult(next())
        }
    }

    private val prompts = VisibilityPromptText(
        title = "Update card visibility",
        subtitleGeneral = "Verify to apply card visibility changes",
    )

    private fun sampleCard(id: String, name: String? = "Amira Hassan") = CardFront(
        id = id,
        label = "Card $id",
        network = CardNetwork.VISA,
        colorArgb = 0xFF1B5E3FL,
        cardholderName = name,
    )

    @Test
    fun retainsOldSettingsWhenAuthIsCancelledOrFailedOrUnavailable() {
        val dir = tempFolder.newFolder("vis-auth-fail")
        val store = CardVisibilityStore(dir)
        val auth = ScriptedAuthenticator()
        var currentVisibility = store.load()

        val coordinator = CardVisibilityCoordinator(
            visibilityStore = store,
            isSecureAuthAvailable = { true },
            authenticator = auth,
            prompts = prompts,
            onStateApplied = { visibility, _ -> currentVisibility = visibility },
        )

        auth.enqueue { DeviceAuthResult.Cancelled }
        var notice: VisibilityStatusNotice? = null
        coordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = currentVisibility.copy(showChip = false),
            cards = listOf(sampleCard("1"), sampleCard("2")),
            onResult = { notice = it },
        )
        assertEquals(VisibilityStatusNotice.AUTH_CANCELLED, notice)
        assertTrue(store.load().showChip)
        assertTrue(currentVisibility.showChip)

        auth.enqueue { DeviceAuthResult.Failed(RevealStatusNotice.AUTH_FAILED) }
        coordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = currentVisibility.copy(showTags = false),
            cards = listOf(sampleCard("1"), sampleCard("2")),
            onResult = { notice = it },
        )
        assertEquals(VisibilityStatusNotice.AUTH_FAILED, notice)
        assertTrue(store.load().showTags)
        assertTrue(currentVisibility.showTags)

        // Cancel when turning Cardholder Name ON also retains OFF and never persists.
        auth.enqueue { DeviceAuthResult.Cancelled }
        coordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = currentVisibility.copy(showCardholderName = true),
            cards = listOf(sampleCard("1"), sampleCard("2"), sampleCard("3")),
            onResult = { notice = it },
        )
        assertEquals(VisibilityStatusNotice.AUTH_CANCELLED, notice)
        assertFalse(store.load().showCardholderName)
        assertFalse(currentVisibility.showCardholderName)

        // Fail when turning Cardholder Name ON also retains OFF and resets isAuthenticating.
        auth.enqueue { DeviceAuthResult.Failed(RevealStatusNotice.AUTH_FAILED) }
        coordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = currentVisibility.copy(showCardholderName = true),
            cards = listOf(sampleCard("1"), sampleCard("2"), sampleCard("3")),
            onResult = { notice = it },
        )
        assertEquals(VisibilityStatusNotice.AUTH_FAILED, notice)
        assertFalse(store.load().showCardholderName)
        assertFalse(currentVisibility.showCardholderName)

        assertEquals(4, auth.nonCryptoCalls.size)
        assertTrue(auth.cryptoCalls.isEmpty())

        val unavailableCoordinator = CardVisibilityCoordinator(
            visibilityStore = store,
            isSecureAuthAvailable = { false },
            authenticator = auth,
            prompts = prompts,
            onStateApplied = { visibility, _ -> currentVisibility = visibility },
        )
        unavailableCoordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = currentVisibility.copy(showCardLabel = false),
            cards = emptyList(),
            onResult = { notice = it },
        )
        assertEquals(VisibilityStatusNotice.SECURE_AUTH_UNAVAILABLE, notice)
        assertTrue(store.load().showCardLabel)
        assertTrue(currentVisibility.showCardLabel)
    }

    @Test
    fun enablesAndDisablesCardholderNameWithExactlyOneNonCryptoPromptRegardlessOfCardCount() {
        val dir = tempFolder.newFolder("vis-single-prompt")
        val store = CardVisibilityStore(dir)
        val auth = ScriptedAuthenticator()
        var currentVisibility = store.load()
        var lastUpdatedFronts: List<CardFront>? = listOf(sampleCard("sentinel"))

        val coordinator = CardVisibilityCoordinator(
            visibilityStore = store,
            isSecureAuthAvailable = { true },
            authenticator = auth,
            prompts = prompts,
            onStateApplied = { visibility, updatedFronts ->
                currentVisibility = visibility
                lastUpdatedFronts = updatedFronts
            },
        )

        val cardSets = listOf(
            emptyList(),
            listOf(sampleCard("1")),
            listOf(sampleCard("1"), sampleCard("2", null), sampleCard("3", "Karim Nabil")),
        )

        cardSets.forEach { cards ->
            auth.nonCryptoCalls.clear()
            auth.cryptoCalls.clear()

            // Turn ON: exactly 1 non-crypto prompt.
            auth.enqueue { DeviceAuthResult.Succeeded(null) }
            var notice: VisibilityStatusNotice? = VisibilityStatusNotice.AUTH_FAILED
            coordinator.requestVisibilityChange(
                current = currentVisibility,
                requested = currentVisibility.copy(showCardholderName = true),
                cards = cards,
                onResult = { notice = it },
            )
            assertNull(notice)
            assertTrue(currentVisibility.showCardholderName)
            assertTrue(store.load().showCardholderName)
            assertNull(lastUpdatedFronts)
            assertEquals("Expected 1 non-crypto prompt for ${cards.size} card(s)", 1, auth.nonCryptoCalls.size)
            assertTrue("Must never invoke crypto prompt", auth.cryptoCalls.isEmpty())

            // Turn OFF: exactly 1 non-crypto prompt, fronts untouched (updatedFronts == null).
            auth.enqueue { DeviceAuthResult.Succeeded(null) }
            lastUpdatedFronts = listOf(sampleCard("sentinel"))
            coordinator.requestVisibilityChange(
                current = currentVisibility,
                requested = currentVisibility.copy(showCardholderName = false),
                cards = cards,
                onResult = { notice = it },
            )
            assertNull(notice)
            assertFalse(currentVisibility.showCardholderName)
            assertFalse(store.load().showCardholderName)
            assertNull(lastUpdatedFronts)
            assertEquals("Expected 2 total non-crypto prompts (ON + OFF) for ${cards.size} card(s)", 2, auth.nonCryptoCalls.size)
            assertTrue("Must never invoke crypto prompt", auth.cryptoCalls.isEmpty())
        }
    }

    @Test
    fun resetsAuthenticatingStateWhenAuthenticatorThrowsSynchronously() {
        val dir = tempFolder.newFolder("vis-throw")
        val store = CardVisibilityStore(dir)
        var shouldThrow = true
        val flakyAuth = object : CardAuthenticator {
            override fun authenticate(
                title: String,
                subtitle: String,
                decryptCipher: Cipher?,
                onResult: (DeviceAuthResult) -> Unit,
            ) = error("Must not call crypto authenticate")

            override fun authenticateWithoutCrypto(
                title: String,
                subtitle: String,
                onResult: (DeviceAuthResult) -> Unit,
            ) {
                if (shouldThrow) {
                    throw IllegalStateException("Prompt launch failed")
                }
                onResult(DeviceAuthResult.Succeeded(null))
            }
        }
        var currentVisibility = store.load()
        val coordinator = CardVisibilityCoordinator(
            visibilityStore = store,
            isSecureAuthAvailable = { true },
            authenticator = flakyAuth,
            prompts = prompts,
            onStateApplied = { visibility, _ -> currentVisibility = visibility },
        )

        var notice: VisibilityStatusNotice? = null
        coordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = currentVisibility.copy(showCardholderName = true),
            cards = listOf(sampleCard("1"), sampleCard("2")),
            onResult = { notice = it },
        )
        assertEquals(VisibilityStatusNotice.AUTH_FAILED, notice)
        assertFalse(store.load().showCardholderName)

        // Subsequent request must not stay wedged with isAuthenticating = true.
        shouldThrow = false
        coordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = currentVisibility.copy(showCardholderName = true),
            cards = listOf(sampleCard("1"), sampleCard("2")),
            onResult = { notice = it },
        )
        assertNull(notice)
        assertTrue(store.load().showCardholderName)
        assertTrue(currentVisibility.showCardholderName)
    }

    @Test
    fun ignoresReEntrantRequestsWhileAuthenticatingAndNoOpRequests() {
        val dir = tempFolder.newFolder("vis-reentrant")
        val store = CardVisibilityStore(dir)
        var pendingCallback: ((DeviceAuthResult) -> Unit)? = null
        var promptCount = 0
        val deferredAuth = object : CardAuthenticator {
            override fun authenticate(
                title: String,
                subtitle: String,
                decryptCipher: Cipher?,
                onResult: (DeviceAuthResult) -> Unit,
            ) = error("Must not call crypto authenticate")

            override fun authenticateWithoutCrypto(
                title: String,
                subtitle: String,
                onResult: (DeviceAuthResult) -> Unit,
            ) {
                promptCount += 1
                pendingCallback = onResult
            }
        }
        var currentVisibility = store.load()
        val coordinator = CardVisibilityCoordinator(
            visibilityStore = store,
            isSecureAuthAvailable = { true },
            authenticator = deferredAuth,
            prompts = prompts,
            onStateApplied = { visibility, _ -> currentVisibility = visibility },
        )

        // No-op request does not prompt.
        var noOpNotice: VisibilityStatusNotice? = VisibilityStatusNotice.AUTH_FAILED
        coordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = currentVisibility,
            cards = listOf(sampleCard("1")),
            onResult = { noOpNotice = it },
        )
        assertNull(noOpNotice)
        assertEquals(0, promptCount)

        // Start a request and issue a second one before completion.
        var firstNotice: VisibilityStatusNotice? = VisibilityStatusNotice.AUTH_FAILED
        var secondNotice: VisibilityStatusNotice? = VisibilityStatusNotice.AUTH_FAILED
        coordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = currentVisibility.copy(showCardholderName = true),
            cards = listOf(sampleCard("1"), sampleCard("2")),
            onResult = { firstNotice = it },
        )
        coordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = currentVisibility.copy(showChip = false),
            cards = listOf(sampleCard("1"), sampleCard("2")),
            onResult = { secondNotice = it },
        )
        assertEquals(1, promptCount)
        assertNull(secondNotice)

        // Complete the first request.
        pendingCallback?.invoke(DeviceAuthResult.Succeeded(null))
        assertNull(firstNotice)
        assertTrue(currentVisibility.showCardholderName)
        assertTrue(currentVisibility.showChip)
    }

    @Test
    fun appliesMultiFieldBatchChangeWithOnePromptAndLeavesAllFieldsUnchangedOnCancelOrFailure() {
        val dir = tempFolder.newFolder("vis-batch")
        val store = CardVisibilityStore(dir)
        val auth = ScriptedAuthenticator()
        var currentVisibility = store.load()
        val cards = listOf(sampleCard("1"), sampleCard("2", null), sampleCard("3", "Karim Nabil"))

        val coordinator = CardVisibilityCoordinator(
            visibilityStore = store,
            isSecureAuthAvailable = { true },
            authenticator = auth,
            prompts = prompts,
            onStateApplied = { visibility, _ -> currentVisibility = visibility },
        )

        val batch = CardFrontVisibility(
            showCardLabel = false,
            showCardholderName = true,
            showNetworkLogo = false,
            showChip = false,
            showTags = false,
        )

        // Cancelled batch leaves all five saved flags untouched.
        auth.enqueue { DeviceAuthResult.Cancelled }
        var notice: VisibilityStatusNotice? = null
        coordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = batch,
            cards = cards,
            onResult = { notice = it },
        )
        assertEquals(VisibilityStatusNotice.AUTH_CANCELLED, notice)
        assertEquals(CardFrontVisibility(), store.load())
        assertEquals(CardFrontVisibility(), currentVisibility)
        assertEquals(1, auth.nonCryptoCalls.size)
        assertTrue(auth.cryptoCalls.isEmpty())

        // Failed batch leaves all five saved flags untouched.
        auth.enqueue { DeviceAuthResult.Failed(RevealStatusNotice.AUTH_FAILED) }
        coordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = batch,
            cards = cards,
            onResult = { notice = it },
        )
        assertEquals(VisibilityStatusNotice.AUTH_FAILED, notice)
        assertEquals(CardFrontVisibility(), store.load())
        assertEquals(CardFrontVisibility(), currentVisibility)
        assertEquals(2, auth.nonCryptoCalls.size)
        assertTrue(auth.cryptoCalls.isEmpty())

        // Approved batch persists all five flags atomically in exactly one non-crypto prompt.
        auth.nonCryptoCalls.clear()
        auth.enqueue { DeviceAuthResult.Succeeded(null) }
        coordinator.requestVisibilityChange(
            current = currentVisibility,
            requested = batch,
            cards = cards,
            onResult = { notice = it },
        )
        assertNull(notice)
        assertEquals(batch, store.load())
        assertEquals(batch, currentVisibility)
        assertEquals(1, auth.nonCryptoCalls.size)
        assertTrue(auth.cryptoCalls.isEmpty())
    }
}
