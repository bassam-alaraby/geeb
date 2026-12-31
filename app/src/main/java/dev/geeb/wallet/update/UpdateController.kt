package dev.geeb.wallet.update

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import java.io.IOException

/**
 * Coordinates manual stable-release discovery, verified private download, and
 * owner-confirmed installation from Settings → Updates.
 */
class UpdateController(
    val installedVersion: AppVersion,
    private val releaseSource: ReleaseSource,
    private val storage: UpdateStorage? = null,
    private val apkDownloader: ApkDownloader? = null,
    private val apkVerifier: ApkVerifier? = null,
    private val apkInstaller: ApkInstaller? = null,
) {
    var state by mutableStateOf<UpdateUiState>(UpdateUiState.Idle)
        private set

    private val lock = Any()
    private var inFlightCheck: CompletableDeferred<Unit>? = null
    private var inFlightDownload: CompletableDeferred<Unit>? = null
    private var inFlightDownloadVersion: Long? = null

    init {
        storage?.cleanupSuperseded(installedVersion.versionCode)
    }

    suspend fun checkForUpdates() {
        val existing: CompletableDeferred<Unit>?
        val owned: CompletableDeferred<Unit>?
        synchronized(lock) {
            if (inFlightDownload != null) {
                return
            }
            val active = inFlightCheck
            if (active != null) {
                existing = active
                owned = null
            } else {
                val created = CompletableDeferred<Unit>()
                inFlightCheck = created
                existing = null
                owned = created
                state = UpdateUiState.Checking
            }
        }

        if (existing != null) {
            existing.await()
            return
        }

        val previousState = state
        try {
            val result = releaseSource.fetchLatestStableRelease()
            state = when (result) {
                is ReleaseSourceResult.Found -> {
                    val release = result.release
                    if (release.versionCode > installedVersion.versionCode) {
                        val existingStaged = storage?.findStagedFile(release.versionCode)
                        if (existingStaged != null && apkVerifier != null &&
                            apkVerifier.verify(existingStaged, release) is ApkVerificationResult.Valid
                        ) {
                            UpdateUiState.ReadyToInstall(release, existingStaged)
                        } else {
                            storage?.cleanupSuperseded(release.versionCode)
                            UpdateUiState.UpdateAvailable(release)
                        }
                    } else {
                        storage?.cleanupAll()
                        UpdateUiState.UpToDate(installedVersion)
                    }
                }
                is ReleaseSourceResult.Failure -> UpdateUiState.Failed(result.reason)
            }
        } catch (e: CancellationException) {
            state = previousState
            throw e
        } finally {
            synchronized(lock) {
                inFlightCheck = null
            }
            owned!!.complete(Unit)
        }
    }

    suspend fun downloadUpdate() {
        val activeStorage = storage ?: return
        val activeDownloader = apkDownloader ?: return
        val activeVerifier = apkVerifier ?: return

        val release: ReleaseInfo
        val existing: CompletableDeferred<Unit>?
        val owned: CompletableDeferred<Unit>?
        synchronized(lock) {
            val active = inFlightDownload
            if (active != null) {
                release = when (val current = state) {
                    is UpdateUiState.Downloading -> current.release
                    is UpdateUiState.UpdateAvailable -> current.release
                    is UpdateUiState.DownloadFailed -> current.release
                    else -> return
                }
                if (inFlightDownloadVersion == release.versionCode) {
                    existing = active
                    owned = null
                } else {
                    return
                }
            } else {
                release = when (val current = state) {
                    is UpdateUiState.UpdateAvailable -> current.release
                    is UpdateUiState.DownloadFailed -> current.release
                    else -> return
                }
                val created = CompletableDeferred<Unit>()
                inFlightDownload = created
                inFlightDownloadVersion = release.versionCode
                existing = null
                owned = created
                state = UpdateUiState.Downloading(
                    release = release,
                    bytesDownloaded = 0L,
                    totalBytes = release.sizeBytes,
                )
            }
        }

        if (existing != null) {
            existing.await()
            return
        }

        val partialFile = try {
            activeStorage.cleanupAll()
            activeStorage.partialFileFor(release)
        } catch (_: IOException) {
            synchronized(lock) {
                inFlightDownload = null
                inFlightDownloadVersion = null
            }
            state = UpdateUiState.DownloadFailed(release, UpdateFailureReason.INSUFFICIENT_STORAGE)
            owned!!.complete(Unit)
            return
        }

        try {
            val downloadResult = activeDownloader.download(release, partialFile) { downloaded, total ->
                state = UpdateUiState.Downloading(
                    release = release,
                    bytesDownloaded = downloaded,
                    totalBytes = total,
                )
            }

            if (downloadResult is ApkDownloadResult.Failure) {
                partialFile.delete()
                activeStorage.clearPartials()
                state = UpdateUiState.DownloadFailed(release, downloadResult.reason)
                return
            }

            when (val verification = activeVerifier.verify(partialFile, release)) {
                is ApkVerificationResult.Invalid -> {
                    partialFile.delete()
                    activeStorage.clearPartials()
                    state = UpdateUiState.DownloadFailed(release, verification.reason)
                }
                is ApkVerificationResult.Valid -> {
                    val stagedFile = try {
                        activeStorage.stageVerified(partialFile, release)
                    } catch (_: IOException) {
                        partialFile.delete()
                        activeStorage.clearPartials()
                        state = UpdateUiState.DownloadFailed(release, UpdateFailureReason.INSUFFICIENT_STORAGE)
                        return
                    }
                    state = UpdateUiState.ReadyToInstall(release, stagedFile)
                }
            }
        } catch (e: CancellationException) {
            partialFile.delete()
            activeStorage.clearPartials()
            state = UpdateUiState.DownloadFailed(release, UpdateFailureReason.DOWNLOAD_INTERRUPTED)
            throw e
        } finally {
            synchronized(lock) {
                inFlightDownload = null
                inFlightDownloadVersion = null
            }
            owned!!.complete(Unit)
        }
    }

    fun installUpdate() {
        val activeInstaller = apkInstaller ?: return
        val activeVerifier = apkVerifier ?: return
        val ready = state as? UpdateUiState.ReadyToInstall ?: return

        val verification = activeVerifier.verify(ready.stagedFile, ready.release)
        if (verification is ApkVerificationResult.Invalid) {
            ready.stagedFile.delete()
            storage?.cleanupAll()
            state = UpdateUiState.DownloadFailed(ready.release, verification.reason)
            return
        }

        if (!activeInstaller.canRequestPackageInstalls()) {
            state = ready.copy(installNotice = UpdateFailureReason.INSTALL_PERMISSION_DENIED)
            return
        }

        when (activeInstaller.launchInstaller(ready.stagedFile)) {
            InstallLaunchResult.LAUNCHED -> {
                state = ready.copy(installNotice = null)
            }
            InstallLaunchResult.PERMISSION_REQUIRED -> {
                state = ready.copy(installNotice = UpdateFailureReason.INSTALL_PERMISSION_DENIED)
            }
            InstallLaunchResult.FAILED -> {
                state = ready.copy(installNotice = UpdateFailureReason.INSTALL_FAILED)
            }
        }
    }

    fun openInstallPermissionSettings() {
        val activeInstaller = apkInstaller ?: return
        val ready = state as? UpdateUiState.ReadyToInstall ?: return
        if (!activeInstaller.openInstallPermissionSettings()) {
            state = ready.copy(installNotice = UpdateFailureReason.INSTALL_FAILED)
        }
    }

    fun onPermissionSettingsReturned() {
        val activeInstaller = apkInstaller ?: return
        val ready = state as? UpdateUiState.ReadyToInstall ?: return
        state = if (activeInstaller.canRequestPackageInstalls()) {
            ready.copy(installNotice = null)
        } else {
            ready.copy(installNotice = UpdateFailureReason.INSTALL_PERMISSION_DENIED)
        }
    }

    fun onInstallerReturned(cancelled: Boolean) {
        val ready = state as? UpdateUiState.ReadyToInstall ?: return
        if (!ready.stagedFile.isFile) {
            state = UpdateUiState.DownloadFailed(ready.release, UpdateFailureReason.VERIFICATION_SIZE_MISMATCH)
            return
        }
        state = if (cancelled) {
            ready.copy(installNotice = UpdateFailureReason.INSTALL_CANCELLED)
        } else {
            ready.copy(installNotice = null)
        }
    }
}
