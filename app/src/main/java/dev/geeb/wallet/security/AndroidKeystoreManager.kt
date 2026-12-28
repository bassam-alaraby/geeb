package dev.geeb.wallet.security

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import dev.geeb.wallet.data.EncryptedBlob
import dev.geeb.wallet.data.FrontCipher
import dev.geeb.wallet.data.PaymentKeyProtector
import dev.geeb.wallet.data.WalletStorageException
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.MGF1ParameterSpec
import java.security.spec.RSAKeyGenParameterSpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

private const val ANDROID_KEYSTORE_PROVIDER = "AndroidKeyStore"
private const val FRONT_KEY_ALIAS = "geeb.front.v1"
private const val PAYMENT_WRAP_KEY_ALIAS = "geeb.payment.wrap.v1"
private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
private const val GCM_TAG_LENGTH_BITS = 128
private const val RSA_OAEP_TRANSFORMATION = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding"
private const val LEGACY_AUTH_WINDOW_SECONDS = 5

private fun oaepParameterSpec(): OAEPParameterSpec = OAEPParameterSpec(
    "SHA-256",
    "MGF1",
    MGF1ParameterSpec.SHA1,
    PSource.PSpecified.DEFAULT,
)

/**
 * Android Keystore backed cipher for non-sensitive card front metadata.
 * Kept separate from the authentication-bound payment wrapping key so browsing fronts
 * never requests user authentication or touches payment envelopes.
 */
class AndroidKeystoreFrontCipher(
    private val keyAlias: String = FRONT_KEY_ALIAS,
) : FrontCipher {

    override fun encrypt(plaintext: ByteArray): EncryptedBlob {
        val secretKey = getOrCreateKey()
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val ciphertext = cipher.doFinal(plaintext)
        return EncryptedBlob(iv = cipher.iv, ciphertext = ciphertext)
    }

    override fun decrypt(blob: EncryptedBlob): ByteArray {
        val keyStore = loadKeyStore()
        val secretKey = keyStore.getKey(keyAlias, null) as? SecretKey
            ?: throw WalletStorageException.KeyUnavailable()
        return try {
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, blob.iv))
            cipher.doFinal(blob.ciphertext)
        } catch (e: GeneralSecurityException) {
            throw WalletStorageException.KeyUnavailable(e)
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = loadKeyStore()
        (keyStore.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(false)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun loadKeyStore(): KeyStore =
        KeyStore.getInstance(ANDROID_KEYSTORE_PROVIDER).apply { load(null) }
}

/**
 * Android Keystore RSA-OAEP wrapping key bound to strong biometric or device credential auth
 * under ADR-0002.
 *
 * The public key wraps each card's fresh AES-256-GCM DEK during manual save without prompting.
 * The private key requires Android authentication before unwrapping a single card's DEK.
 */
class AndroidKeystorePaymentKeyProtector(
    context: Context,
    private val keyAlias: String = PAYMENT_WRAP_KEY_ALIAS,
) : PaymentKeyProtector {

    private val appContext = context.applicationContext

    override fun ensureReadyForEncryption() {
        ensureSecureAuthAvailable()
        getOrCreatePublicKey()
    }

    override fun wrapDek(dek: ByteArray): ByteArray {
        ensureSecureAuthAvailable()
        val publicKey = getOrCreatePublicKey()
        return try {
            val cipher = Cipher.getInstance(RSA_OAEP_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, publicKey, oaepParameterSpec())
            cipher.doFinal(dek)
        } catch (e: GeneralSecurityException) {
            throw WalletStorageException.KeyUnavailable(e)
        }
    }

    override fun prepareDecryptCipher(): Cipher {
        ensureSecureAuthAvailable()
        val keyStore = loadKeyStore()
        val privateKey = keyStore.getKey(keyAlias, null) as? PrivateKey
            ?: throw WalletStorageException.KeyUnavailable()
        return try {
            Cipher.getInstance(RSA_OAEP_TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, privateKey, oaepParameterSpec())
            }
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw WalletStorageException.KeyInvalidated(e)
        } catch (e: GeneralSecurityException) {
            throw WalletStorageException.KeyUnavailable(e)
        }
    }

    override fun unwrapDek(wrappedDek: ByteArray, unlockedCipher: Cipher): ByteArray =
        try {
            unlockedCipher.doFinal(wrappedDek)
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw WalletStorageException.KeyInvalidated(e)
        } catch (e: GeneralSecurityException) {
            throw WalletStorageException.KeyInvalidated(e)
        }

    fun isSecureAuthAvailable(): Boolean {
        val keyguardManager = appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (keyguardManager?.isDeviceSecure != true) {
            return false
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val biometricManager = BiometricManager.from(appContext)
            val result = biometricManager.canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
            result == BiometricManager.BIOMETRIC_SUCCESS
        } else {
            true
        }
    }

    private fun ensureSecureAuthAvailable() {
        if (!isSecureAuthAvailable()) {
            throw WalletStorageException.SecureAuthUnavailable()
        }
    }

    private fun getOrCreatePublicKey(): PublicKey {
        val keyStore = loadKeyStore()
        keyStore.getCertificate(keyAlias)?.publicKey?.let { return it }

        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, ANDROID_KEYSTORE_PROVIDER)
        val builder = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setAlgorithmParameterSpec(RSAKeyGenParameterSpec(2048, RSAKeyGenParameterSpec.F4))
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(false)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(
                0,
                KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(LEGACY_AUTH_WINDOW_SECONDS)
        }

        return try {
            generator.initialize(builder.build())
            generator.generateKeyPair().public
        } catch (e: GeneralSecurityException) {
            throw WalletStorageException.SecureAuthUnavailable(e)
        }
    }

    private fun loadKeyStore(): KeyStore =
        KeyStore.getInstance(ANDROID_KEYSTORE_PROVIDER).apply { load(null) }
}
