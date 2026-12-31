package dev.geeb.wallet.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

fun readInstalledAppIdentity(context: Context): InstalledAppIdentity {
    val packageManager = context.packageManager
    val flags = signingQueryFlags()
    val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        packageManager.getPackageInfo(
            context.packageName,
            PackageManager.PackageInfoFlags.of(flags.toLong()),
        )
    } else {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(context.packageName, flags)
    }
    return InstalledAppIdentity(
        packageName = packageInfo.packageName ?: context.packageName,
        versionCode = packageInfo.compatVersionCode(),
        versionName = packageInfo.versionName ?: "0.0.0",
        signingCertSha256s = packageInfo.extractSigningCertSha256s(),
    )
}

fun androidStorageSpaceChecker(): StorageSpaceChecker = StorageSpaceChecker { dir ->
    val existing = generateSequence(dir) { it.parentFile }.firstOrNull { it.exists() } ?: return@StorageSpaceChecker 0L
    try {
        StatFs(existing.absolutePath).availableBytes
    } catch (_: IllegalArgumentException) {
        existing.usableSpace
    }
}

class AndroidApkArchiveInspector(private val context: Context) : ApkArchiveInspector {
    override fun inspect(apkFile: File): ApkArchiveInfo? {
        if (!apkFile.isFile) return null
        val flags = signingQueryFlags()
        val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageArchiveInfo(
                apkFile.absolutePath,
                PackageManager.PackageInfoFlags.of(flags.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, flags)
        } ?: return null

        val packageName = packageInfo.packageName ?: return null
        return ApkArchiveInfo(
            packageName = packageName,
            versionCode = packageInfo.compatVersionCode(),
            signingCertSha256s = packageInfo.extractSigningCertSha256s(),
        )
    }
}

class AndroidApkInstaller(
    private val context: Context,
    private val startPermissionSettings: (Intent) -> Unit,
    private val startInstaller: (Intent) -> Unit,
) : ApkInstaller {

    override fun canRequestPackageInstalls(): Boolean =
        context.packageManager.canRequestPackageInstalls()

    override fun openInstallPermissionSettings(): Boolean {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        )
        return try {
            startPermissionSettings(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    override fun launchInstaller(stagedApk: File): InstallLaunchResult {
        if (!canRequestPackageInstalls()) {
            return InstallLaunchResult.PERMISSION_REQUIRED
        }
        val authority = "${context.packageName}.fileprovider"
        val apkUri = try {
            FileProvider.getUriForFile(context, authority, stagedApk)
        } catch (_: IllegalArgumentException) {
            return InstallLaunchResult.FAILED
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return try {
            startInstaller(intent)
            InstallLaunchResult.LAUNCHED
        } catch (_: ActivityNotFoundException) {
            InstallLaunchResult.FAILED
        } catch (_: SecurityException) {
            InstallLaunchResult.FAILED
        }
    }
}

private fun signingQueryFlags(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
    PackageManager.GET_SIGNING_CERTIFICATES
} else {
    @Suppress("DEPRECATION")
    PackageManager.GET_SIGNATURES
}

private fun PackageInfo.compatVersionCode(): Long = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
    longVersionCode
} else {
    @Suppress("DEPRECATION")
    versionCode.toLong()
}

private fun PackageInfo.extractSigningCertSha256s(): Set<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        signingInfo?.apkContentsSigners
            ?.map { sig -> ApkVerifier.computeSha256Hex(sig.toByteArray()) }
            ?.toSet()
            .orEmpty()
    } else {
        @Suppress("DEPRECATION")
        signatures
            ?.map { sig -> ApkVerifier.computeSha256Hex(sig.toByteArray()) }
            ?.toSet()
            .orEmpty()
    }
