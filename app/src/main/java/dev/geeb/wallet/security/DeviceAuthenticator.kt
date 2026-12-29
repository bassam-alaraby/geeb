package dev.geeb.wallet.security

import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import dev.geeb.wallet.R
import javax.crypto.Cipher

sealed interface DeviceAuthResult {
    data class Succeeded(val unlockedCipher: Cipher?) : DeviceAuthResult
    data object Cancelled : DeviceAuthResult
    data class Failed(val notice: RevealStatusNotice) : DeviceAuthResult
}

interface CardAuthenticator {
    fun authenticate(
        title: String,
        subtitle: String,
        decryptCipher: Cipher?,
        onResult: (DeviceAuthResult) -> Unit,
    )

    fun authenticateWithoutCrypto(
        title: String,
        subtitle: String,
        onResult: (DeviceAuthResult) -> Unit,
    ) = authenticate(title = title, subtitle = subtitle, decryptCipher = null, onResult = onResult)
}

/**
 * Invokes Android's native BiometricPrompt with BIOMETRIC_STRONG | DEVICE_CREDENTIAL.
 * On API 30+, binds authentication directly to a Keystore decryption Cipher via CryptoObject.
 * On API 26-29, omits CryptoObject because AndroidX rejects combining it with DEVICE_CREDENTIAL;
 * the caller initializes the short-window auth-bound Keystore cipher only after success.
 * Geeb never collects a phone PIN itself.
 */
class AndroidBiometricCardAuthenticator(
    private val activity: FragmentActivity,
) : CardAuthenticator {

    private var pendingCredential: ((DeviceAuthResult) -> Unit)? = null
    private val confirmCredential = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val callback = pendingCredential
        pendingCredential = null
        callback?.invoke(
            if (result.resultCode == Activity.RESULT_OK) DeviceAuthResult.Succeeded(null)
            else DeviceAuthResult.Cancelled,
        )
    }

    // AndroidX rejects STRONG | DEVICE_CREDENTIAL on Android 9 and 10.
    @Suppress("DEPRECATION")
    private fun requestLegacyCredential(title: String, subtitle: String, deliver: (DeviceAuthResult) -> Unit) {
        val intent = activity.getSystemService(KeyguardManager::class.java)
            ?.createConfirmDeviceCredentialIntent(title, subtitle)
        if (intent == null || pendingCredential != null) {
            deliver(DeviceAuthResult.Failed(RevealStatusNotice.SECURE_AUTH_UNAVAILABLE))
            return
        }
        pendingCredential = deliver
        try {
            confirmCredential.launch(intent)
        } catch (_: ActivityNotFoundException) {
            pendingCredential = null
            deliver(DeviceAuthResult.Failed(RevealStatusNotice.SECURE_AUTH_UNAVAILABLE))
        }
    }

    override fun authenticate(
        title: String,
        subtitle: String,
        decryptCipher: Cipher?,
        onResult: (DeviceAuthResult) -> Unit,
    ) {
        val useCryptoObject = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        if (useCryptoObject && decryptCipher == null) {
            onResult(DeviceAuthResult.Failed(RevealStatusNotice.AUTH_FAILED))
            return
        }
        launchPrompt(
            title = title,
            subtitle = subtitle,
            cryptoCipher = if (useCryptoObject) decryptCipher else null,
            onResult = onResult,
        )
    }

    override fun authenticateWithoutCrypto(
        title: String,
        subtitle: String,
        onResult: (DeviceAuthResult) -> Unit,
    ) {
        launchPrompt(
            title = title,
            subtitle = subtitle,
            cryptoCipher = null,
            onResult = onResult,
        )
    }

    private fun launchPrompt(
        title: String,
        subtitle: String,
        cryptoCipher: Cipher?,
        onResult: (DeviceAuthResult) -> Unit,
    ) {
        var delivered = false
        fun deliver(result: DeviceAuthResult) {
            if (delivered) return
            delivered = true
            onResult(result)
        }

        val separateCredential = Build.VERSION.SDK_INT in 28..29
        val strong = BiometricManager.Authenticators.BIOMETRIC_STRONG
        if (separateCredential &&
            BiometricManager.from(activity).canAuthenticate(strong) != BiometricManager.BIOMETRIC_SUCCESS
        ) {
            requestLegacyCredential(title, subtitle, ::deliver)
            return
        }

        val expectCryptoObject = cryptoCipher != null
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (expectCryptoObject) {
                        val cipher = result.cryptoObject?.cipher
                        if (cipher != null) {
                            deliver(DeviceAuthResult.Succeeded(cipher))
                        } else {
                            deliver(DeviceAuthResult.Failed(RevealStatusNotice.AUTH_FAILED))
                        }
                    } else {
                        deliver(DeviceAuthResult.Succeeded(null))
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (separateCredential && errorCode in setOf(
                            BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                            BiometricPrompt.ERROR_LOCKOUT,
                            BiometricPrompt.ERROR_LOCKOUT_PERMANENT,
                            BiometricPrompt.ERROR_HW_UNAVAILABLE,
                            BiometricPrompt.ERROR_NO_BIOMETRICS,
                        )
                    ) {
                        requestLegacyCredential(title, subtitle, ::deliver)
                        return
                    }
                    when (errorCode) {
                        BiometricPrompt.ERROR_USER_CANCELED,
                        BiometricPrompt.ERROR_CANCELED,
                        BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                        -> deliver(DeviceAuthResult.Cancelled)

                        BiometricPrompt.ERROR_NO_BIOMETRICS,
                        BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL,
                        BiometricPrompt.ERROR_SECURITY_UPDATE_REQUIRED,
                        -> deliver(DeviceAuthResult.Failed(RevealStatusNotice.SECURE_AUTH_UNAVAILABLE))

                        else -> deliver(DeviceAuthResult.Failed(RevealStatusNotice.AUTH_FAILED))
                    }
                }

                override fun onAuthenticationFailed() {
                    // System prompt stays open for retry; keep card locked until final callback.
                }
            },
        )

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .apply {
                if (separateCredential) {
                    setAllowedAuthenticators(strong)
                    setNegativeButtonText(activity.getString(R.string.use_screen_lock))
                } else {
                    setAllowedAuthenticators(strong or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                }
            }
            .build()

        if (cryptoCipher != null) {
            prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cryptoCipher))
        } else {
            prompt.authenticate(promptInfo)
        }
    }
}
