package dev.geeb.wallet.update

import java.io.File

enum class InstallLaunchResult {
    LAUNCHED,
    PERMISSION_REQUIRED,
    FAILED,
}

interface ApkInstaller {
    fun canRequestPackageInstalls(): Boolean
    fun openInstallPermissionSettings(): Boolean
    fun launchInstaller(stagedApk: File): InstallLaunchResult
}
