package dev.geeb.wallet.update

import java.util.Locale

data class AppVersion(
    val versionCode: Long,
    val versionName: String,
)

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
    data class Failed(val reason: UpdateFailureReason) : UpdateUiState
}

fun interface ReleaseSource {
    suspend fun fetchLatestStableRelease(): ReleaseSourceResult
}

fun formatDownloadSize(sizeBytes: Long): String {
    if (sizeBytes < 1024L) return "$sizeBytes B"
    val kib = sizeBytes / 1024.0
    if (kib < 1024.0) return String.format(Locale.US, "%.1f KB", kib)
    val mib = kib / 1024.0
    return String.format(Locale.US, "%.1f MB", mib)
}
