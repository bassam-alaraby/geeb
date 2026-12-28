package dev.geeb.wallet

import dev.geeb.wallet.model.CardPaymentDetails
import dev.geeb.wallet.security.CardCopyField
import dev.geeb.wallet.security.ClipboardCleanupScheduler
import dev.geeb.wallet.security.SecureClipboardBackend
import dev.geeb.wallet.security.SecureClipboardController
import dev.geeb.wallet.security.valueForCopy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecureClipboardControllerTest {

    private class FakeClipboardBackend : SecureClipboardBackend {
        var currentText: String? = null
        var currentToken: String? = null
        var currentLabel: String? = null
        var writeResult: Boolean = true
        var writeException: SecurityException? = null
        var readException: SecurityException? = null
        var clearException: SecurityException? = null
        var readableToken: Boolean = true
        var clearResult: Boolean = true
        var writeCount: Int = 0
        var clearCount: Int = 0

        override fun writeSensitiveClip(label: String, text: String, token: String): Boolean {
            writeException?.let { throw it }
            if (!writeResult) return false
            writeCount += 1
            currentLabel = label
            currentText = text
            currentToken = token
            return true
        }

        override fun currentClipToken(): String? {
            readException?.let { throw it }
            return if (readableToken) currentToken else null
        }

        override fun clearClip(): Boolean {
            clearCount += 1
            clearException?.let { throw it }
            if (!clearResult) return false
            currentText = null
            currentToken = null
            currentLabel = null
            return true
        }
    }

    private class ManualScheduler : ClipboardCleanupScheduler {
        data class Task(val triggerAtMs: Long, val action: () -> Unit)

        var nowMs: Long = 0L
        val scheduledCount: Int get() = tasks.size
        private val tasks = mutableListOf<Task>()

        override fun schedule(delayMs: Long, action: () -> Unit) {
            tasks += Task(triggerAtMs = nowMs + delayMs, action = action)
        }

        fun advanceTo(targetMs: Long) {
            nowMs = targetMs
            while (true) {
                val due = tasks.filter { it.triggerAtMs <= nowMs }
                if (due.isEmpty()) break
                tasks.removeAll(due)
                due.forEach { it.action() }
            }
        }
    }

    @Test
    fun copiesFieldWithTokenAndClearsAfterThirtySecondsWhenStillCurrent() {
        val backend = FakeClipboardBackend()
        val scheduler = ManualScheduler()
        var tokenCounter = 0
        val controller = SecureClipboardController(
            backend = backend,
            scheduler = scheduler,
            tokenGenerator = { "tok-${++tokenCounter}" },
        )

        val copied = controller.copy(CardCopyField.NUMBER, "4000123456789010")
        assertTrue(copied)
        assertEquals("4000123456789010", backend.currentText)
        assertEquals("tok-1", backend.currentToken)
        assertNotNull(backend.currentLabel)
        assertFalse(backend.currentLabel!!.contains("4000"))

        // Still present just before 30 seconds.
        scheduler.advanceTo(SecureClipboardController.CLEANUP_DELAY_MS - 1L)
        assertEquals("4000123456789010", backend.currentText)
        assertEquals(0, backend.clearCount)

        // Cleared at 30 seconds when original token is still current.
        scheduler.advanceTo(SecureClipboardController.CLEANUP_DELAY_MS)
        assertNull(backend.currentText)
        assertNull(backend.currentToken)
        assertEquals(1, backend.clearCount)
    }

    @Test
    fun secondCopyWithIdenticalTextGetsOwnTokenAndTimerAndSurvivesFirstTimer() {
        val backend = FakeClipboardBackend()
        val scheduler = ManualScheduler()
        var tokenCounter = 0
        val controller = SecureClipboardController(
            backend = backend,
            scheduler = scheduler,
            tokenGenerator = { "tok-${++tokenCounter}" },
        )

        assertTrue(controller.copy(CardCopyField.NUMBER, "4000123456789010"))
        assertEquals("tok-1", backend.currentToken)

        // Copy exact same value 10s later.
        scheduler.advanceTo(10_000L)
        assertTrue(controller.copy(CardCopyField.NUMBER, "4000123456789010"))
        assertEquals("tok-2", backend.currentToken)
        assertEquals(2, scheduler.scheduledCount)

        // First timer fires at 30s -> must NOT clear second clip even with identical text.
        scheduler.advanceTo(30_000L)
        assertEquals("4000123456789010", backend.currentText)
        assertEquals("tok-2", backend.currentToken)
        assertEquals(0, backend.clearCount)

        // Second timer fires at 40s -> clears second clip.
        scheduler.advanceTo(39_999L)
        assertEquals("4000123456789010", backend.currentText)
        scheduler.advanceTo(40_000L)
        assertNull(backend.currentText)
        assertNull(backend.currentToken)
        assertEquals(1, backend.clearCount)
    }

    @Test
    fun clipReplacedByAnotherAppWithIdenticalTextSurvivesTimer() {
        val backend = FakeClipboardBackend()
        val scheduler = ManualScheduler()
        val controller = SecureClipboardController(
            backend = backend,
            scheduler = scheduler,
            tokenGenerator = { "tok-1" },
        )

        assertTrue(controller.copy(CardCopyField.CVV, "007"))

        // Another app overwrites clipboard with the exact same text and no Geeb token.
        scheduler.advanceTo(5_000L)
        backend.currentText = "007"
        backend.currentToken = null

        scheduler.advanceTo(SecureClipboardController.CLEANUP_DELAY_MS)
        assertEquals("007", backend.currentText)
        assertEquals(0, backend.clearCount)
    }

    @Test
    fun rejectsEmptyBlankAndNullValuesWithoutWritingOrScheduling() {
        val backend = FakeClipboardBackend()
        val scheduler = ManualScheduler()
        val controller = SecureClipboardController(backend = backend, scheduler = scheduler)

        assertFalse(controller.copy(CardCopyField.CVV, null))
        assertFalse(controller.copy(CardCopyField.CVV, ""))
        assertFalse(controller.copy(CardCopyField.CARDHOLDER_NAME, "   "))
        assertEquals(0, backend.writeCount)
        assertEquals(0, scheduler.scheduledCount)
    }

    @Test
    fun handlesBackendFailuresAndRestrictedBackgroundAccessGracefully() {
        val backend = FakeClipboardBackend()
        val scheduler = ManualScheduler()
        var tokenCounter = 0
        val controller = SecureClipboardController(
            backend = backend,
            scheduler = scheduler,
            tokenGenerator = { "tok-${++tokenCounter}" },
        )

        // Write returns false -> no timer scheduled.
        backend.writeResult = false
        assertFalse(controller.copy(CardCopyField.NUMBER, "4000123456789010"))
        assertEquals(0, scheduler.scheduledCount)

        // Write throws SecurityException -> returns false cleanly, no timer scheduled.
        backend.writeResult = true
        backend.writeException = SecurityException("clipboard denied")
        assertFalse(controller.copy(CardCopyField.NUMBER, "4000123456789010"))
        assertEquals(0, scheduler.scheduledCount)

        // Read returns null (e.g. Android background restriction) -> does NOT blindly clear.
        backend.writeException = null
        assertTrue(controller.copy(CardCopyField.EXPIRY, "08/29"))
        backend.readableToken = false
        scheduler.advanceTo(30_000L)
        assertEquals("08/29", backend.currentText)
        assertEquals(0, backend.clearCount)

        // Read throws SecurityException -> swallowed, does NOT clear.
        backend.readableToken = true
        assertTrue(controller.copy(CardCopyField.EXPIRY, "08/29"))
        backend.readException = SecurityException("background read denied")
        scheduler.advanceTo(60_000L)
        assertEquals("08/29", backend.currentText)
        assertEquals(0, backend.clearCount)

        // Clear throws SecurityException -> swallowed cleanly.
        backend.readException = null
        assertTrue(controller.copy(CardCopyField.EXPIRY, "08/29"))
        backend.clearException = SecurityException("background clear denied")
        scheduler.advanceTo(90_000L)
        assertEquals("08/29", backend.currentText)
        assertEquals(1, backend.clearCount)
    }

    @Test
    fun valueForCopyReturnsCanonicalValuesAndOmitsBlankOptionalFields() {
        val complete = CardPaymentDetails(
            cardId = "card-1",
            number = "4000123456789010",
            expiryMonth = 8,
            expiryYear = 29,
            cardholderName = "  Amira Hassan  ",
            cvv = " 007 ",
        )
        assertEquals("4000123456789010", complete.valueForCopy(CardCopyField.NUMBER))
        assertEquals("08/29", complete.valueForCopy(CardCopyField.EXPIRY))
        assertEquals("Amira Hassan", complete.valueForCopy(CardCopyField.CARDHOLDER_NAME))
        assertEquals("007", complete.valueForCopy(CardCopyField.CVV))

        val minimal = CardPaymentDetails(
            cardId = "card-2",
            number = "4000123456789001",
            expiryMonth = 1,
            expiryYear = 29,
            cardholderName = "   ",
            cvv = null,
        )
        assertNull(minimal.valueForCopy(CardCopyField.CARDHOLDER_NAME))
        assertNull(minimal.valueForCopy(CardCopyField.CVV))

        val missing: CardPaymentDetails? = null
        assertNull(missing.valueForCopy(CardCopyField.NUMBER))
    }
}
