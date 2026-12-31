package dev.geeb.wallet

import android.content.pm.PackageManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies privacy and offline guarantees of the installed Geeb package.
 */
@RunWith(AndroidJUnit4::class)
class PackagePrivacyTest {

    @Test
    fun installedPackageLimitsPermissionsToUpdatesOmitsAnalyticsAndDisablesBackup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val packageManager = context.packageManager
        val flags = PackageManager.GET_PERMISSIONS or
            PackageManager.GET_SERVICES or
            PackageManager.GET_PROVIDERS
        val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(flags.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(context.packageName, flags)
        }

        val requestedPermissions = packageInfo.requestedPermissions?.toSet().orEmpty()
        assertTrue(
            "Geeb updater requires INTERNET permission (ADR-0003)",
            "android.permission.INTERNET" in requestedPermissions,
        )
        assertTrue(
            "Geeb updater requires REQUEST_INSTALL_PACKAGES for owner-confirmed installation",
            "android.permission.REQUEST_INSTALL_PACKAGES" in requestedPermissions,
        )
        assertTrue(
            "Geeb updater declares POST_NOTIFICATIONS for optional release alerts (#28)",
            "android.permission.POST_NOTIFICATIONS" in requestedPermissions,
        )
        assertTrue(
            "Geeb updater uses ACCESS_NETWORK_STATE for WorkManager and unmetered Wi-Fi checks (#28)",
            "android.permission.ACCESS_NETWORK_STATE" in requestedPermissions,
        )
        assertFalse(
            "Geeb must not request ACCESS_WIFI_STATE permission",
            "android.permission.ACCESS_WIFI_STATE" in requestedPermissions,
        )
        val dynamicReceiverPermission = "${context.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
        val unexpectedPermissions = requestedPermissions - setOf(
            "android.permission.INTERNET",
            "android.permission.REQUEST_INSTALL_PACKAGES",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.WAKE_LOCK",
            "android.permission.RECEIVE_BOOT_COMPLETED",
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.USE_BIOMETRIC",
            "android.permission.USE_FINGERPRINT",
            dynamicReceiverPermission,
        )
        assertTrue(
            "Unexpected permissions outside ADR-0002/ADR-0003 allowlist: $unexpectedPermissions",
            unexpectedPermissions.isEmpty(),
        )

        val fileProviders = packageInfo.providers
            ?.filter { it.name == "androidx.core.content.FileProvider" }
            .orEmpty()
        assertEquals("Expected one private FileProvider for staged APKs", 1, fileProviders.size)
        val fileProvider = fileProviders.single()
        assertFalse("FileProvider must not be exported", fileProvider.exported)
        assertEquals("${context.packageName}.fileprovider", fileProvider.authority)

        val forbiddenComponentTokens = listOf("firebase", "gms", "analytics", "crashlytics", "sentry")
        val components = packageInfo.services?.map { it.name }.orEmpty() +
            packageInfo.providers?.map { it.name }.orEmpty()
        for (component in components) {
            for (token in forbiddenComponentTokens) {
                assertFalse(
                    "Unexpected analytics/online component '$component' installed in package",
                    component.lowercase().contains(token),
                )
            }
        }

        val appInfo = packageInfo.applicationInfo
        assertNotNull(appInfo)
        val allowBackup = (appInfo!!.flags and android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP) != 0
        assertFalse("Geeb must disable Android backup", allowBackup)
        assertEquals("dev.geeb.wallet.debug", context.packageName)
        assertEquals("Geeb Debug", appInfo.loadLabel(packageManager).toString())
    }
}
