package dev.geeb.wallet

import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.view.WindowManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.geeb.wallet.data.WalletRepository
import dev.geeb.wallet.model.NewCardInput
import dev.geeb.wallet.security.AndroidKeystoreFrontCipher
import dev.geeb.wallet.security.AndroidKeystorePaymentKeyProtector
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyFactory
import java.security.KeyStore
import java.security.PrivateKey
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory

/**
 * Verifies real Android Keystore properties, offline encrypted persistence,
 * and window screenshot/Recents protection on device hardware.
 */
@RunWith(AndroidJUnit4::class)
class AndroidKeystoreWalletTest {

    private val testFrontAlias = "geeb.test.front.v1"
    private val testPaymentAlias = "geeb.test.payment.wrap.v1"
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val testDir = File(context.noBackupFilesDir, "keystore-test-wallet")

    @After
    fun tearDown() {
        testDir.deleteRecursively()
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keyStore.containsAlias(testFrontAlias)) keyStore.deleteEntry(testFrontAlias)
        if (keyStore.containsAlias(testPaymentAlias)) keyStore.deleteEntry(testPaymentAlias)
    }

    @Test
    fun mainActivityEnablesFlagSecureForScreenshotsAndRecents() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val flags = activity.window.attributes.flags
                assertTrue(
                    "MainActivity must set FLAG_SECURE",
                    (flags and WindowManager.LayoutParams.FLAG_SECURE) != 0,
                )
            }
        }
    }

    @Test
    fun keystoreKeysEnforceAes256GcmAndAuthBoundPaymentProtectionUnderAdr0002() {
        val frontCipher = AndroidKeystoreFrontCipher(keyAlias = testFrontAlias)
        val paymentProtector = AndroidKeystorePaymentKeyProtector(
            context = context,
            keyAlias = testPaymentAlias,
        )
        assertTrue(
            "Connected test device must have a secure screen lock",
            paymentProtector.isSecureAuthAvailable(),
        )

        val repo = WalletRepository(testDir, frontCipher, paymentProtector)
        val saved = repo.saveCard(
            NewCardInput(
                label = "Hardware Test Card",
                number = "4000123456789010",
                expiryMonth = 9,
                expiryYear = 30,
            ),
        )

        // Confirm files on disk are encrypted (no plaintext label or card number).
        val diskText = testDir.listFiles().orEmpty()
            .joinToString("\n") { it.readBytes().toString(Charsets.ISO_8859_1) }
        assertFalse("Plaintext label found on disk", diskText.contains("Hardware Test Card"))
        assertFalse("Plaintext number found on disk", diskText.contains("4000123456789010"))

        // Confirm cold restart loads front cleanly without auth.
        val restartedRepo = WalletRepository(testDir, frontCipher, paymentProtector)
        assertEquals(listOf(saved), restartedRepo.loadFronts())

        // Inspect actual Android Keystore metadata for both keys.
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val frontKey = keyStore.getKey(testFrontAlias, null) as SecretKey
        val frontInfo = SecretKeyFactory.getInstance(frontKey.algorithm, "AndroidKeyStore")
            .getKeySpec(frontKey, KeyInfo::class.java) as KeyInfo
        assertEquals(256, frontInfo.keySize)
        assertFalse(frontInfo.isUserAuthenticationRequired)

        val paymentPrivateKey = keyStore.getKey(testPaymentAlias, null) as PrivateKey
        val paymentInfo = KeyFactory.getInstance(paymentPrivateKey.algorithm, "AndroidKeyStore")
            .getKeySpec(paymentPrivateKey, KeyInfo::class.java) as KeyInfo
        assertTrue(
            "Payment wrapping key must require user authentication",
            paymentInfo.isUserAuthenticationRequired,
        )
        assertFalse(
            "With device credentials enabled, new biometric enrollment must not invalidate key",
            paymentInfo.isInvalidatedByBiometricEnrollment,
        )
        assertEquals(
            "Auth-per-use timeout must be 0 seconds on API 30+",
            0,
            paymentInfo.userAuthenticationValidityDurationSeconds,
        )
        val expectedAuthTypes = KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL
        assertEquals(expectedAuthTypes, paymentInfo.userAuthenticationType)

        // Preparing decrypt cipher succeeds for BiometricPrompt.CryptoObject binding,
        // but calling decrypt directly without BiometricPrompt authentication MUST fail.
        val unauthenticatedCipher = restartedRepo.prepareRevealCipher()
        assertNotNull(unauthenticatedCipher)
        assertThrows(Exception::class.java) {
            restartedRepo.decryptPaymentDetails(saved.id, unauthenticatedCipher)
        }
    }
}
