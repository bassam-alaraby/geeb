package dev.geeb.wallet.security

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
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

    override fun authenticate(
        title: String,
        subtitle: String,
        decryptCipher: Cipher?,
        onResult: (DeviceAuthResult) -> Unit,
    ) {
        var delivered = false
        fun deliver(result: DeviceAuthResult) {
            if (delivered) return
            delivered = true
            onResult(result)
        }

        val useCryptoObject = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        if (useCryptoObject && decryptCipher == null) {
            deliver(DeviceAuthResult.Failed(RevealStatusNotice.AUTH_FAILED))
            return
        }

        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (useCryptoObject) {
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
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
            .build()

        if (useCryptoObject && decryptCipher != null) {
            prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(decryptCipher))
        } else {
            prompt.authenticate(promptInfo)
        }
    }
}
