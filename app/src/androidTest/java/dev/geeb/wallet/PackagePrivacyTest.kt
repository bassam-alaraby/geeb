package dev.geeb.wallet

import android.content.pm.PackageManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies privacy and offline guarantees of the installed Geeb package.
 */
@RunWith(AndroidJUnit4::class)
class PackagePrivacyTest {

    @Test
    fun installedPackageOmitsNetworkPermissionsAnalyticsAndDisablesBackup() {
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
        assertFalse(
            "Geeb must not request INTERNET permission",
            "android.permission.INTERNET" in requestedPermissions,
        )
        assertFalse(
            "Geeb must not request ACCESS_NETWORK_STATE permission",
            "android.permission.ACCESS_NETWORK_STATE" in requestedPermissions,
        )
        assertFalse(
            "Geeb must not request ACCESS_WIFI_STATE permission",
            "android.permission.ACCESS_WIFI_STATE" in requestedPermissions,
        )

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
