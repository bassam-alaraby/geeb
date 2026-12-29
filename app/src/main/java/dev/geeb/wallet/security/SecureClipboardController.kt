package dev.geeb.wallet.security

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import androidx.annotation.StringRes
import dev.geeb.wallet.R
import dev.geeb.wallet.model.CardPaymentDetails
import java.util.UUID

enum class CardCopyField(
    @param:StringRes val labelRes: Int,
    @param:StringRes val confirmedMessageRes: Int,
) {
    NUMBER(
        labelRes = R.string.card_back_number_label,
        confirmedMessageRes = R.string.copy_confirmed_number,
    ),
    EXPIRY(
        labelRes = R.string.card_back_expiry_label,
        confirmedMessageRes = R.string.copy_confirmed_expiry,
    ),
    CARDHOLDER_NAME(
        labelRes = R.string.card_back_cardholder_label,
        confirmedMessageRes = R.string.copy_confirmed_cardholder,
    ),
    CVV(
        labelRes = R.string.card_back_cvv_label,
        confirmedMessageRes = R.string.copy_confirmed_cvv,
    ),
}

interface SecureClipboardBackend {
    fun writeSensitiveClip(label: String, text: String, token: String): Boolean
    fun currentClipToken(): String?
    fun clearClip(): Boolean
}

fun interface ClipboardCleanupScheduler {
    fun schedule(delayMs: Long, action: () -> Unit)
}

/**
 * Returns the canonical value to place on the clipboard for [field], or null if the field is empty.
 */
fun CardPaymentDetails?.valueForCopy(field: CardCopyField): String? {
    val details = this ?: return null
    return when (field) {
        CardCopyField.NUMBER -> details.number.trim().takeIf { it.isNotEmpty() }
        CardCopyField.EXPIRY -> details.formattedExpiry().trim().takeIf { it.isNotEmpty() }
        CardCopyField.CARDHOLDER_NAME -> details.cardholderName?.trim()?.takeIf { it.isNotEmpty() }
        CardCopyField.CVV -> details.cvv?.trim()?.takeIf { it.isNotEmpty() }
    }
}

/**
 * Writes individual payment values to the clipboard marked sensitive and schedules an independent
 * 30-second cleanup attempt guarded by a unique per-copy token.
 *
 * Cleanup never cancels when a card locks or closes and never promises guaranteed background deletion.
 */
class SecureClipboardController(
    private val backend: SecureClipboardBackend,
    private val scheduler: ClipboardCleanupScheduler,
    private val tokenGenerator: () -> String = { UUID.randomUUID().toString() },
    private val labelProvider: (CardCopyField) -> String = CardCopyField::name,
) {
    companion object {
        const val CLEANUP_DELAY_MS = 30_000L
        const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
        const val EXTRA_COPY_TOKEN = "dev.geeb.wallet.extra.CLIP_TOKEN"
    }

    fun copy(field: CardCopyField, rawValue: String?): Boolean {
        val value = rawValue?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val token = tokenGenerator()
        val label = labelProvider(field)
        val wrote = try {
            backend.writeSensitiveClip(label = label, text = value, token = token)
        } catch (_: SecurityException) {
            false
        }
        if (!wrote) return false

        scheduler.schedule(CLEANUP_DELAY_MS) {
            attemptClear(token)
        }
        return true
    }

    private fun attemptClear(expectedToken: String): Boolean {
        val currentToken = try {
            backend.currentClipToken()
        } catch (_: SecurityException) {
            return false
        }
        if (currentToken != expectedToken) return false

        return try {
            backend.clearClip()
        } catch (_: SecurityException) {
            false
        }
    }
}

/**
 * Android clipboard adapter using applicationContext so scheduled cleanup runnables do not leak
 * an Activity instance after lock or destruction.
 */
class AndroidSecureClipboardBackend(
    context: Context,
    private val sdkInt: Int = Build.VERSION.SDK_INT,
) : SecureClipboardBackend {
    private val appContext = context.applicationContext
    private val clipboardManager: ClipboardManager?
        get() = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager

    override fun writeSensitiveClip(label: String, text: String, token: String): Boolean {
        val manager = clipboardManager ?: return false
        val clip = ClipData.newPlainText(label, text)
        val sensitiveKey = if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            ClipDescription.EXTRA_IS_SENSITIVE
        } else {
            SecureClipboardController.EXTRA_IS_SENSITIVE
        }
        clip.description.extras = PersistableBundle().apply {
            putBoolean(sensitiveKey, true)
            putString(SecureClipboardController.EXTRA_COPY_TOKEN, token)
        }
        return try {
            manager.setPrimaryClip(clip)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    override fun currentClipToken(): String? {
        val manager = clipboardManager ?: return null
        return try {
            manager.primaryClipDescription
                ?.extras
                ?.getString(SecureClipboardController.EXTRA_COPY_TOKEN)
        } catch (_: SecurityException) {
            null
        }
    }

    @SuppressLint("NewApi")
    override fun clearClip(): Boolean {
        // The sdkInt guard below protects the API-28 clearPrimaryClip() call.
        val manager = clipboardManager ?: return false
        return try {
            if (sdkInt >= Build.VERSION_CODES.P) {
                manager.clearPrimaryClip()
            } else {
                manager.setPrimaryClip(ClipData.newPlainText("", ""))
            }
            true
        } catch (_: SecurityException) {
            false
        }
    }
}

/**
 * Schedules cleanup on the process main looper so pending timers survive card locks and Activity recreation.
 */
class MainLooperCleanupScheduler : ClipboardCleanupScheduler {
    private val handler = Handler(Looper.getMainLooper())

    override fun schedule(delayMs: Long, action: () -> Unit) {
        handler.postDelayed(action, delayMs)
    }
}
