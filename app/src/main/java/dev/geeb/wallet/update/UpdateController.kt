package dev.geeb.wallet.update

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

private enum class WorkOrigin {
    MANUAL,
    AUTOMATIC,
}

/**
 * Coordinates manual and automatic stable-release discovery, verified private download
 * (bound strictly to unmetered Wi-Fi when automatic), notifications, and owner-confirmed
 * installation from Settings → Updates.
 */
class UpdateController(
    val installedVersion: AppVersion,
    private val releaseSource: ReleaseSource,
    private val storage: UpdateStorage? = null,
    private val apkDownloader: ApkDownloader? = null,
    private val apkVerifier: ApkVerifier? = null,
    apkInstaller: ApkInstaller? = null,
    private val preferencesStore: UpdatePreferencesStore? = null,
    private val scheduler: UpdateScheduler? = null,
    private val notifier: UpdateNotifier? = null,
    private val wifiMonitor: UnmeteredWifiMonitor? = null,
) {
    @Volatile
    private var activeInstaller: ApkInstaller? = apkInstaller

    var state by mutableStateOf<UpdateUiState>(UpdateUiState.Idle)
        private set

    var preferences by mutableStateOf(preferencesStore?.load() ?: UpdatePreferences())
        private set

    private val lock = Any()
    private var inFlightCheck: CompletableDeferred<Unit>? = null
    private var inFlightCheckOrigin: WorkOrigin? = null
    private var inFlightCheckJob: Job? = null
    private var manualCheckJoiners: Int = 0

    private var inFlightDownload: CompletableDeferred<Unit>? = null
    private var inFlightDownloadVersion: Long? = null
    private var inFlightDownloadOrigin: WorkOrigin? = null
    private var inFlightDownloadJob: Job? = null
    private var inFlightDownloadAbort: DownloadAbortSignal? = null
    private var manualDownloadJoiners: Int = 0

    init {
        syncWithInstalledVersion()
    }

    fun attachInstaller(installer: ApkInstaller) {
        activeInstaller = installer
    }

    fun detachInstaller(installer: ApkInstaller) {
        if (activeInstaller === installer) {
            activeInstaller = null
        }
    }

    /**
     * Reconciles cached availability, notifications, staged APKs, and WorkManager scheduling
     * with the currently installed package version and persisted owner preferences.
     */
    fun syncWithInstalledVersion() {
        storage?.cleanupSuperseded(installedVersion.versionCode)
        val loaded = preferencesStore?.load() ?: preferences
        var updatedPrefs = loaded
        var clearedStale = false

        val cached = loaded.availableRelease
        if (cached != null && cached.versionCode <= installedVersion.versionCode) {
            updatedPrefs = updatedPrefs.copy(
                availableRelease = null,
                lastNotifiedVersionCode = null,
                lastNotifiedStage = null,
            )
            clearedStale = true
        } else if (loaded.lastNotifiedVersionCode != null &&
            loaded.lastNotifiedVersionCode <= installedVersion.versionCode
        ) {
            updatedPrefs = updatedPrefs.copy(
                lastNotifiedVersionCode = null,
                lastNotifiedStage = null,
            )
            clearedStale = true
        }

        if (clearedStale) {
            preferencesStore?.save(updatedPrefs)
            notifier?.clearUpdateNotification()
            if (state.hasAvailableUpdate) {
                state = UpdateUiState.Idle
            }
        }
        preferences = updatedPrefs

        val validCached = updatedPrefs.availableRelease
        if (validCached != null && validCached.versionCode > installedVersion.versionCode) {
            val active = synchronized(lock) { inFlightCheck != null || inFlightDownload != null }
            if (!active) {
                val staged = storage?.findStagedFile(validCached.versionCode)
                state = if (staged != null && apkVerifier != null &&
                    apkVerifier.verify(staged, validCached) is ApkVerificationResult.Valid
                ) {
                    UpdateUiState.ReadyToInstall(validCached, staged)
                } else {
                    UpdateUiState.UpdateAvailable(validCached)
                }
            }
        }

        if (updatedPrefs.autoCheckEnabled) {
            scheduler?.schedulePeriodicChecks()
        } else {
            scheduler?.cancelAllAutomaticWork()
        }
    }

    fun setAutoCheckEnabled(enabled: Boolean) {
        val next = updatePreferences { it.copy(autoCheckEnabled = enabled) }
        if (enabled) {
            scheduler?.schedulePeriodicChecks()
            val candidate = next.availableRelease ?: currentAvailableRelease()
            if (next.autoDownloadOnWifiEffective &&
                candidate != null &&
                candidate.versionCode > installedVersion.versionCode &&
                state !is UpdateUiState.ReadyToInstall
            ) {
                scheduler?.enqueueAutoDownload(candidate.versionCode)
            }
        } else {
            scheduler?.cancelAllAutomaticWork()
            cancelInFlightAutomaticWork("Automatic update checks disabled")
        }
    }

    fun setAutoDownloadOnWifiEnabled(enabled: Boolean) {
        val next = updatePreferences { it.copy(autoDownloadOnWifiEnabled = enabled) }
        if (enabled && next.autoCheckEnabled) {
            val candidate = next.availableRelease ?: currentAvailableRelease()
            if (candidate != null &&
                candidate.versionCode > installedVersion.versionCode &&
                state !is UpdateUiState.ReadyToInstall
            ) {
                scheduler?.enqueueAutoDownload(candidate.versionCode)
            }
        } else {
            scheduler?.cancelAutoDownload()
            cancelInFlightAutomaticDownload("Automatic Wi-Fi downloads disabled")
        }
    }

    fun markNotificationPermissionPromptShown() {
        if (!preferences.notificationPermissionPromptShown) {
            updatePreferences { it.copy(notificationPermissionPromptShown = true) }
        }
    }

    suspend fun checkForUpdates() {
        checkInternal(isAutomatic = false)
    }

    suspend fun performAutomaticCheck(): AutoCheckOutcome = checkInternal(isAutomatic = true)

    private suspend fun checkInternal(isAutomatic: Boolean): AutoCheckOutcome {
        if (isAutomatic) {
            val currentPrefs = refreshPreferences()
            if (!currentPrefs.autoCheckEnabled) {
                return AutoCheckOutcome.SKIPPED_DISABLED
            }
        }

        val existing: CompletableDeferred<Unit>?
        val owned: CompletableDeferred<Unit>?
        val previousState = state
        synchronized(lock) {
            if (inFlightDownload != null) {
                return AutoCheckOutcome.SKIPPED_BUSY
            }
            val active = inFlightCheck
            if (active != null) {
                existing = active
                owned = null
                if (!isAutomatic) {
                    manualCheckJoiners++
                }
            } else {
                val created = CompletableDeferred<Unit>()
                inFlightCheck = created
                inFlightCheckOrigin = if (isAutomatic) WorkOrigin.AUTOMATIC else WorkOrigin.MANUAL
                manualCheckJoiners = if (isAutomatic) 0 else 1
                existing = null
                owned = created
                if (!isAutomatic) {
                    state = UpdateUiState.Checking
                }
            }
        }

        if (existing != null) {
            try {
                existing.await()
            } finally {
                if (!isAutomatic) {
                    synchronized(lock) {
                        manualCheckJoiners = (manualCheckJoiners - 1).coerceAtLeast(0)
                    }
                }
            }
            return outcomeFromCurrentState()
        }

        val cancelledByPolicy = AtomicBoolean(false)
        var result: ReleaseSourceResult? = null
        try {
            coroutineScope {
                val childJob = launch {
                    result = releaseSource.fetchLatestStableRelease()
                }
                synchronized(lock) {
                    inFlightCheckJob = childJob
                    if (isAutomatic && !preferences.autoCheckEnabled && manualCheckJoiners == 0) {
                        cancelledByPolicy.set(true)
                        childJob.cancel(CancellationException("Automatic checks disabled"))
                    }
                }
                childJob.join()
            }

            if (cancelledByPolicy.get()) {
                state = previousState
                return AutoCheckOutcome.SKIPPED_DISABLED
            }

            val resolved = result ?: run {
                if (!isAutomatic) {
                    state = previousState
                }
                return AutoCheckOutcome.FAILED
            }

            return applyCheckResult(resolved, isAutomatic, previousState)
        } catch (e: CancellationException) {
            state = previousState
            if (cancelledByPolicy.get()) {
                return AutoCheckOutcome.SKIPPED_DISABLED
            }
            throw e
        } finally {
            synchronized(lock) {
                inFlightCheck = null
                inFlightCheckOrigin = null
                inFlightCheckJob = null
                manualCheckJoiners = 0
            }
            owned!!.complete(Unit)
        }
    }

    private fun applyCheckResult(
        result: ReleaseSourceResult,
        isAutomatic: Boolean,
        previousState: UpdateUiState,
    ): AutoCheckOutcome = when (result) {
        is ReleaseSourceResult.Found -> {
            val release = result.release
            if (release.versionCode > installedVersion.versionCode) {
                val existingStaged = storage?.findStagedFile(release.versionCode)
                if (existingStaged != null && apkVerifier != null &&
                    apkVerifier.verify(existingStaged, release) is ApkVerificationResult.Valid
                ) {
                    state = UpdateUiState.ReadyToInstall(release, existingStaged)
                    updatePreferences { it.copy(availableRelease = release) }
                    if (isAutomatic) {
                        notifyIfNeeded(release, UpdateNotificationStage.READY)
                    }
                } else {
                    storage?.cleanupSuperseded(release.versionCode)
                    state = UpdateUiState.UpdateAvailable(release)
                    val prefs = updatePreferences { it.copy(availableRelease = release) }
                    if (isAutomatic) {
                        notifyIfNeeded(release, UpdateNotificationStage.AVAILABLE)
                        if (prefs.autoDownloadOnWifiEffective) {
                            scheduler?.enqueueAutoDownload(release.versionCode)
                        }
                    }
                }
                AutoCheckOutcome.UPDATE_AVAILABLE
            } else {
                storage?.cleanupAll()
                updatePreferences {
                    it.copy(
                        availableRelease = null,
                        lastNotifiedVersionCode = null,
                        lastNotifiedStage = null,
                    )
                }
                notifier?.clearUpdateNotification()
                state = UpdateUiState.UpToDate(installedVersion)
                AutoCheckOutcome.UP_TO_DATE
            }
        }
        is ReleaseSourceResult.Failure -> {
            state = if (isAutomatic) {
                if (previousState.hasAvailableUpdate) previousState else UpdateUiState.Idle
            } else {
                UpdateUiState.Failed(result.reason)
            }
            AutoCheckOutcome.FAILED
        }
    }

    suspend fun downloadUpdate() {
        downloadInternal(isAutomatic = false)
    }

    suspend fun performAutomaticDownload(): AutoDownloadOutcome =
        downloadInternal(isAutomatic = true)

    private suspend fun downloadInternal(isAutomatic: Boolean): AutoDownloadOutcome {
        val activeStorage = storage ?: return AutoDownloadOutcome.FAILED
        val activeDownloader = apkDownloader ?: return AutoDownloadOutcome.FAILED
        val activeVerifier = apkVerifier ?: return AutoDownloadOutcome.FAILED

        var wifiSession: WifiNetworkSession? = null
        if (isAutomatic) {
            val currentPrefs = refreshPreferences()
            if (!currentPrefs.autoDownloadOnWifiEffective) {
                return AutoDownloadOutcome.CANCELLED_DISABLED
            }
            wifiSession = wifiMonitor?.currentWifiSession()
                ?: return AutoDownloadOutcome.WIFI_UNAVAILABLE
        }

        val release: ReleaseInfo
        val existing: CompletableDeferred<Unit>?
        val owned: CompletableDeferred<Unit>?
        val abortSignal = if (isAutomatic) DownloadAbortSignal() else null
        synchronized(lock) {
            val active = inFlightDownload
            if (active != null) {
                val activeRelease = currentAvailableRelease()
                    ?: return AutoDownloadOutcome.SKIPPED_BUSY
                if (inFlightDownloadVersion == activeRelease.versionCode) {
                    release = activeRelease
                    existing = active
                    owned = null
                    if (!isAutomatic) {
                        manualDownloadJoiners++
                    }
                } else {
                    return AutoDownloadOutcome.SKIPPED_BUSY
                }
            } else {
                val candidate = if (isAutomatic) {
                    when (val current = state) {
                        is UpdateUiState.UpdateAvailable -> current.release
                        is UpdateUiState.DownloadFailed -> current.release
                        is UpdateUiState.ReadyToInstall -> return AutoDownloadOutcome.READY_TO_INSTALL
                        else -> refreshPreferences().availableRelease
                    }
                } else {
                    when (val current = state) {
                        is UpdateUiState.UpdateAvailable -> current.release
                        is UpdateUiState.DownloadFailed -> current.release
                        else -> return AutoDownloadOutcome.NO_UPDATE
                    }
                }
                if (candidate == null || candidate.versionCode <= installedVersion.versionCode) {
                    return AutoDownloadOutcome.NO_UPDATE
                }
                val alreadyStaged = activeStorage.findStagedFile(candidate.versionCode)
                if (isAutomatic && alreadyStaged != null &&
                    activeVerifier.verify(alreadyStaged, candidate) is ApkVerificationResult.Valid
                ) {
                    state = UpdateUiState.ReadyToInstall(candidate, alreadyStaged)
                    notifyIfNeeded(candidate, UpdateNotificationStage.READY)
                    return AutoDownloadOutcome.READY_TO_INSTALL
                }
                release = candidate
                val created = CompletableDeferred<Unit>()
                inFlightDownload = created
                inFlightDownloadVersion = release.versionCode
                inFlightDownloadOrigin = if (isAutomatic) WorkOrigin.AUTOMATIC else WorkOrigin.MANUAL
                inFlightDownloadAbort = abortSignal
                manualDownloadJoiners = if (isAutomatic) 0 else 1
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
            try {
                existing.await()
            } finally {
                if (!isAutomatic) {
                    synchronized(lock) {
                        manualDownloadJoiners = (manualDownloadJoiners - 1).coerceAtLeast(0)
                    }
                }
            }
            return if (state is UpdateUiState.ReadyToInstall) {
                AutoDownloadOutcome.READY_TO_INSTALL
            } else {
                AutoDownloadOutcome.SKIPPED_BUSY
            }
        }

        val partialFile = try {
            activeStorage.cleanupAll()
            activeStorage.partialFileFor(release)
        } catch (_: IOException) {
            synchronized(lock) {
                clearInFlightDownloadLocked()
            }
            state = if (isAutomatic) {
                UpdateUiState.UpdateAvailable(release)
            } else {
                UpdateUiState.DownloadFailed(release, UpdateFailureReason.INSUFFICIENT_STORAGE)
            }
            owned!!.complete(Unit)
            return AutoDownloadOutcome.FAILED
        }

        val wifiLost = AtomicBoolean(false)
        val disabledMidTransfer = AtomicBoolean(false)
        var wifiSubscription: WifiLossSubscription? = null
        var downloadResult: ApkDownloadResult? = null
        var childCancelled = false

        try {
            coroutineScope {
                val childJob = launch {
                    downloadResult = try {
                        if (isAutomatic) {
                            activeDownloader.download(
                                release = release,
                                destination = partialFile,
                                wifiSession = wifiSession,
                                abortSignal = abortSignal,
                            ) { downloaded, total ->
                                state = UpdateUiState.Downloading(
                                    release = release,
                                    bytesDownloaded = downloaded,
                                    totalBytes = total,
                                )
                            }
                        } else {
                            activeDownloader.download(release, partialFile) { downloaded, total ->
                                state = UpdateUiState.Downloading(
                                    release = release,
                                    bytesDownloaded = downloaded,
                                    totalBytes = total,
                                )
                            }
                        }
                    } catch (_: CancellationException) {
                        childCancelled = true
                        null
                    }
                }

                synchronized(lock) {
                    inFlightDownloadJob = childJob
                    if (isAutomatic && !preferences.autoDownloadOnWifiEffective && manualDownloadJoiners == 0) {
                        disabledMidTransfer.set(true)
                        abortSignal?.abort()
                        childJob.cancel(CancellationException("Automatic downloads disabled"))
                    }
                }

                if (isAutomatic && wifiSession != null) {
                    wifiSubscription = wifiMonitor?.observeWifiLoss(wifiSession) {
                        wifiLost.set(true)
                        abortSignal?.abort()
                        childJob.cancel(CancellationException("Wi-Fi lost"))
                    }
                }

                childJob.join()
            }

            if (isAutomatic) {
                val stillEnabled = refreshPreferences().autoDownloadOnWifiEffective
                val isWifiGone = wifiLost.get() || wifiSession?.isValid() == false
                if (!stillEnabled || disabledMidTransfer.get()) {
                    partialFile.delete()
                    activeStorage.clearPartials()
                    state = UpdateUiState.UpdateAvailable(release)
                    return AutoDownloadOutcome.CANCELLED_DISABLED
                }
                if (isWifiGone) {
                    partialFile.delete()
                    activeStorage.clearPartials()
                    state = UpdateUiState.UpdateAvailable(release)
                    return AutoDownloadOutcome.WIFI_UNAVAILABLE
                }
                if (childCancelled) {
                    partialFile.delete()
                    activeStorage.clearPartials()
                    state = UpdateUiState.UpdateAvailable(release)
                    return if (abortSignal?.isAborted == true) {
                        AutoDownloadOutcome.CANCELLED_DISABLED
                    } else {
                        AutoDownloadOutcome.FAILED
                    }
                }
            } else if (childCancelled) {
                partialFile.delete()
                activeStorage.clearPartials()
                state = UpdateUiState.DownloadFailed(release, UpdateFailureReason.DOWNLOAD_INTERRUPTED)
                return AutoDownloadOutcome.FAILED
            }

            val resolved = downloadResult ?: run {
                partialFile.delete()
                activeStorage.clearPartials()
                state = if (isAutomatic) {
                    UpdateUiState.UpdateAvailable(release)
                } else {
                    UpdateUiState.DownloadFailed(release, UpdateFailureReason.DOWNLOAD_INTERRUPTED)
                }
                return AutoDownloadOutcome.FAILED
            }

            if (resolved is ApkDownloadResult.Failure) {
                partialFile.delete()
                activeStorage.clearPartials()
                state = if (isAutomatic && resolved.reason == UpdateFailureReason.OFFLINE &&
                    wifiSession?.isValid() == false
                ) {
                    UpdateUiState.UpdateAvailable(release)
                } else {
                    UpdateUiState.DownloadFailed(release, resolved.reason)
                }
                return if (isAutomatic && wifiSession?.isValid() == false) {
                    AutoDownloadOutcome.WIFI_UNAVAILABLE
                } else {
                    AutoDownloadOutcome.FAILED
                }
            }

            when (val verification = activeVerifier.verify(partialFile, release)) {
                is ApkVerificationResult.Invalid -> {
                    partialFile.delete()
                    activeStorage.clearPartials()
                    state = UpdateUiState.DownloadFailed(release, verification.reason)
                    return AutoDownloadOutcome.FAILED
                }
                is ApkVerificationResult.Valid -> {
                    if (isAutomatic && !refreshPreferences().autoDownloadOnWifiEffective) {
                        partialFile.delete()
                        activeStorage.clearPartials()
                        state = UpdateUiState.UpdateAvailable(release)
                        return AutoDownloadOutcome.CANCELLED_DISABLED
                    }
                    val stagedFile = try {
                        activeStorage.stageVerified(partialFile, release)
                    } catch (_: IOException) {
                        partialFile.delete()
                        activeStorage.clearPartials()
                        state = UpdateUiState.DownloadFailed(release, UpdateFailureReason.INSUFFICIENT_STORAGE)
                        return AutoDownloadOutcome.FAILED
                    }
                    state = UpdateUiState.ReadyToInstall(release, stagedFile)
                    val prefs = updatePreferences { it.copy(availableRelease = release) }
                    if (isAutomatic) {
                        notifyIfNeeded(release, UpdateNotificationStage.READY)
                    } else if (prefs.lastNotifiedVersionCode == release.versionCode) {
                        // Update existing notification in place when owner downloads manually.
                        notifyIfNeeded(release, UpdateNotificationStage.READY)
                    } else {
                        // Record READY quietly so later background checks do not alert again.
                        updatePreferences {
                            it.copy(
                                lastNotifiedVersionCode = release.versionCode,
                                lastNotifiedStage = UpdateNotificationStage.READY,
                            )
                        }
                    }
                    return AutoDownloadOutcome.READY_TO_INSTALL
                }
            }
        } catch (e: CancellationException) {
            partialFile.delete()
            activeStorage.clearPartials()
            if (isAutomatic) {
                state = UpdateUiState.UpdateAvailable(release)
                if (wifiLost.get() || wifiSession?.isValid() == false) {
                    return AutoDownloadOutcome.WIFI_UNAVAILABLE
                }
                if (disabledMidTransfer.get() || !refreshPreferences().autoDownloadOnWifiEffective) {
                    return AutoDownloadOutcome.CANCELLED_DISABLED
                }
            } else {
                state = UpdateUiState.DownloadFailed(release, UpdateFailureReason.DOWNLOAD_INTERRUPTED)
            }
            throw e
        } finally {
            wifiSubscription?.close()
            synchronized(lock) {
                clearInFlightDownloadLocked()
            }
            owned!!.complete(Unit)
        }
    }

    fun installUpdate() {
        val active = activeInstaller ?: return
        val activeVerifier = apkVerifier ?: return
        val ready = state as? UpdateUiState.ReadyToInstall ?: return

        val verification = activeVerifier.verify(ready.stagedFile, ready.release)
        if (verification is ApkVerificationResult.Invalid) {
            ready.stagedFile.delete()
            storage?.cleanupAll()
            state = UpdateUiState.DownloadFailed(ready.release, verification.reason)
            return
        }

        if (!active.canRequestPackageInstalls()) {
            state = ready.copy(installNotice = UpdateFailureReason.INSTALL_PERMISSION_DENIED)
            return
        }

        when (active.launchInstaller(ready.stagedFile)) {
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
        val active = activeInstaller ?: return
        val ready = state as? UpdateUiState.ReadyToInstall ?: return
        if (!active.openInstallPermissionSettings()) {
            state = ready.copy(installNotice = UpdateFailureReason.INSTALL_FAILED)
        }
    }

    fun onPermissionSettingsReturned() {
        val active = activeInstaller ?: return
        val ready = state as? UpdateUiState.ReadyToInstall ?: return
        state = if (active.canRequestPackageInstalls()) {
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

    private fun cancelInFlightAutomaticWork(reason: String) {
        val checkToCancel: Job?
        val downloadToCancel: Pair<DownloadAbortSignal?, Job?>?
        synchronized(lock) {
            checkToCancel = if (inFlightCheckOrigin == WorkOrigin.AUTOMATIC && manualCheckJoiners == 0) {
                inFlightCheckJob
            } else {
                null
            }
            downloadToCancel = if (inFlightDownloadOrigin == WorkOrigin.AUTOMATIC && manualDownloadJoiners == 0) {
                inFlightDownloadAbort to inFlightDownloadJob
            } else {
                null
            }
        }
        checkToCancel?.cancel(CancellationException(reason))
        downloadToCancel?.first?.abort()
        downloadToCancel?.second?.cancel(CancellationException(reason))
    }

    private fun cancelInFlightAutomaticDownload(reason: String) {
        val downloadToCancel = synchronized(lock) {
            if (inFlightDownloadOrigin == WorkOrigin.AUTOMATIC && manualDownloadJoiners == 0) {
                inFlightDownloadAbort to inFlightDownloadJob
            } else {
                null
            }
        }
        downloadToCancel?.first?.abort()
        downloadToCancel?.second?.cancel(CancellationException(reason))
    }

    private fun clearInFlightDownloadLocked() {
        inFlightDownload = null
        inFlightDownloadVersion = null
        inFlightDownloadOrigin = null
        inFlightDownloadJob = null
        inFlightDownloadAbort = null
        manualDownloadJoiners = 0
    }

    private fun notifyIfNeeded(release: ReleaseInfo, stage: UpdateNotificationStage) {
        val current = refreshPreferences()
        val sameVersion = current.lastNotifiedVersionCode == release.versionCode
        val alreadyNotifiedAtSameOrHigherStage = sameVersion && (
            current.lastNotifiedStage == stage ||
                (current.lastNotifiedStage == UpdateNotificationStage.READY &&
                    stage == UpdateNotificationStage.AVAILABLE)
            )
        if (alreadyNotifiedAtSameOrHigherStage) return

        notifier?.showUpdateNotification(release, stage)
        updatePreferences {
            it.copy(
                lastNotifiedVersionCode = release.versionCode,
                lastNotifiedStage = stage,
            )
        }
    }

    private fun refreshPreferences(): UpdatePreferences {
        val store = preferencesStore ?: return preferences
        val loaded = store.load()
        preferences = loaded
        return loaded
    }

    private fun updatePreferences(transform: (UpdatePreferences) -> UpdatePreferences): UpdatePreferences {
        val next = preferencesStore?.update(transform) ?: transform(preferences)
        preferences = next
        return next
    }

    private fun currentAvailableRelease(): ReleaseInfo? = when (val current = state) {
        is UpdateUiState.UpdateAvailable -> current.release
        is UpdateUiState.Downloading -> current.release
        is UpdateUiState.DownloadFailed -> current.release
        is UpdateUiState.ReadyToInstall -> current.release
        else -> null
    }

    private fun outcomeFromCurrentState(): AutoCheckOutcome = when {
        state is UpdateUiState.UpToDate -> AutoCheckOutcome.UP_TO_DATE
        state.hasAvailableUpdate -> AutoCheckOutcome.UPDATE_AVAILABLE
        else -> AutoCheckOutcome.FAILED
    }
}
