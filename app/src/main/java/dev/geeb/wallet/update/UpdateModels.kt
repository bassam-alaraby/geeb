package dev.geeb.wallet.update

import java.io.File
import java.util.Locale

data class AppVersion(
    val versionCode: Long,
    val versionName: String,
)

data class InstalledAppIdentity(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val signingCertSha256s: Set<String>,
) {
    val appVersion: AppVersion
        get() = AppVersion(versionCode = versionCode, versionName = versionName)
}

data class ReleaseInfo(
    val versionCode: Long,
    val versionName: String,
    val tagName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val sha256: String,
    val summary: String? = null,
)

enum class UpdateFailureReason {
    OFFLINE,
    RATE_LIMITED,
    MALFORMED,
    INCOMPLETE,
    DOWNLOAD_INTERRUPTED,
    INSUFFICIENT_STORAGE,
    VERIFICATION_SIZE_MISMATCH,
    VERIFICATION_DIGEST_MISMATCH,
    VERIFICATION_INVALID_APK,
    VERIFICATION_PACKAGE_MISMATCH,
    VERIFICATION_VERSION_MISMATCH,
    VERIFICATION_SIGNER_MISMATCH,
    INSTALL_PERMISSION_DENIED,
    INSTALL_CANCELLED,
    INSTALL_FAILED,
}

sealed interface ReleaseSourceResult {
    data class Found(val release: ReleaseInfo) : ReleaseSourceResult
    data class Failure(val reason: UpdateFailureReason) : ReleaseSourceResult
}

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class UpToDate(val installedVersion: AppVersion) : UpdateUiState
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateUiState
    data class Downloading(
        val release: ReleaseInfo,
        val bytesDownloaded: Long,
        val totalBytes: Long,
    ) : UpdateUiState
    data class DownloadFailed(
        val release: ReleaseInfo,
        val reason: UpdateFailureReason,
    ) : UpdateUiState
    data class ReadyToInstall(
        val release: ReleaseInfo,
        val stagedFile: File,
        val installNotice: UpdateFailureReason? = null,
    ) : UpdateUiState
    data class Failed(val reason: UpdateFailureReason) : UpdateUiState
}

val UpdateUiState.activeRelease: ReleaseInfo?
    get() = when (this) {
        is UpdateUiState.UpdateAvailable -> release
        is UpdateUiState.Downloading -> release
        is UpdateUiState.DownloadFailed -> release
        is UpdateUiState.ReadyToInstall -> release
        UpdateUiState.Idle,
        UpdateUiState.Checking,
        is UpdateUiState.UpToDate,
        is UpdateUiState.Failed,
        -> null
    }

val UpdateUiState.hasAvailableUpdate: Boolean
    get() = activeRelease != null

fun interface ReleaseSource {
    suspend fun fetchLatestStableRelease(): ReleaseSourceResult

    suspend fun fetchLatestStableRelease(abortSignal: DownloadAbortSignal?): ReleaseSourceResult =
        fetchLatestStableRelease()
}

fun formatDownloadSize(sizeBytes: Long): String {
    if (sizeBytes < 1024L) return "$sizeBytes B"
    val kib = sizeBytes / 1024.0
    if (kib < 1024.0) return String.format(Locale.US, "%.1f KB", kib)
    val mib = kib / 1024.0
    return String.format(Locale.US, "%.1f MB", mib)
}
