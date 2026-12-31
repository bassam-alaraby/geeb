package dev.geeb.wallet.update

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    @Volatile
    private var activeInstaller: ApkInstaller? = apkInstaller

    var state by mutableStateOf<UpdateUiState>(UpdateUiState.Idle)
        private set

    var preferences by mutableStateOf(preferencesStore?.load() ?: UpdatePreferences())
        private set

    var preferencesSaveError by mutableStateOf(false)
        private set

    var isVerifyingInstall by mutableStateOf(false)
        private set

    private val lock = Any()
    private var unsavedPreferences = false
    private var inFlightReconcile = false

    private var inFlightCheck: CompletableDeferred<Unit>? = null
    private var inFlightCheckOrigin: WorkOrigin? = null
    private var inFlightCheckJob: Job? = null
    private var inFlightCheckAbort: DownloadAbortSignal? = null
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
     * Lightweight reconciliation safe to call on startup and resume without touching the main
     * thread for APK hashing/parsing, deleting active partial downloads, or clearing installer
     * notices.
     */
    fun syncWithInstalledVersion() {
        val hasActiveDownload = synchronized(lock) { inFlightDownload != null }
        if (!hasActiveDownload) {
            storage?.cleanupSuperseded(installedVersion.versionCode)
        }
        val loaded = refreshPreferences()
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
            persistPreferences(updatedPrefs, allowMemoryFallback = true)
            notifier?.clearUpdateNotification()
            if (state.hasAvailableUpdate) {
                state = UpdateUiState.Idle
            }
        } else {
            preferences = updatedPrefs
        }

        if (updatedPrefs.autoCheckEnabled) {
            scheduler?.schedulePeriodicChecks()
        } else {
            scheduler?.cancelAllAutomaticWork()
        }
    }

    /**
     * Full reconciliation that runs [syncWithInstalledVersion] and verifies any staged APK off
     * the caller thread on [ioDispatcher], while preserving active transfers and installer notices.
     */
    suspend fun reconcileWithInstalledVersion() {
        syncWithInstalledVersion()
        val activeStorage = storage ?: return
        val activeVerifier = apkVerifier ?: return

        val candidate = synchronized(lock) {
            if (inFlightCheck != null || inFlightDownload != null || inFlightReconcile || isVerifyingInstall) {
                return
            }
            val cached = preferences.availableRelease ?: return
            if (cached.versionCode <= installedVersion.versionCode) return
            inFlightReconcile = true
            cached
        }

        try {
            val staged = activeStorage.findStagedFile(candidate.versionCode)
            val verification = if (staged != null) {
                withContext(ioDispatcher) {
                    activeVerifier.verify(staged, candidate)
                }
            } else {
                null
            }

            synchronized(lock) {
                if (inFlightCheck != null || inFlightDownload != null || isVerifyingInstall) {
                    return
                }
                val currentCached = preferences.availableRelease
                if (currentCached?.versionCode != candidate.versionCode ||
                    candidate.versionCode <= installedVersion.versionCode
                ) {
                    return
                }
                when (verification) {
                    is ApkVerificationResult.Valid -> {
                        val existingReady = state as? UpdateUiState.ReadyToInstall
                        val preservedNotice = if (existingReady != null &&
                            existingReady.release.versionCode == candidate.versionCode &&
                            existingReady.stagedFile.canonicalPath == staged!!.canonicalPath
                        ) {
                            if (existingReady.installNotice == UpdateFailureReason.INSTALL_PERMISSION_DENIED &&
                                activeInstaller?.canRequestPackageInstalls() == true
                            ) {
                                null
                            } else {
                                existingReady.installNotice
                            }
                        } else {
                            null
                        }
                        state = UpdateUiState.ReadyToInstall(
                            release = candidate,
                            stagedFile = staged!!,
                            installNotice = preservedNotice,
                        )
                    }
                    is ApkVerificationResult.Invalid -> {
                        staged?.delete()
                        activeStorage.cleanupSuperseded(installedVersion.versionCode)
                        state = UpdateUiState.UpdateAvailable(candidate)
                    }
                    null -> {
                        val existingFailed = state as? UpdateUiState.DownloadFailed
                        if (existingFailed == null || existingFailed.release.versionCode != candidate.versionCode) {
                            state = UpdateUiState.UpdateAvailable(candidate)
                        }
                    }
                }
            }
        } finally {
            synchronized(lock) {
                inFlightReconcile = false
            }
        }
    }

    fun setAutoCheckEnabled(enabled: Boolean) {
        val result = updatePreferences(
            allowMemoryFallback = !enabled,
            transform = { it.copy(autoCheckEnabled = enabled) },
        )
        if (!result.applied) return
        val next = result.preferences
        if (enabled) {
            scheduler?.schedulePeriodicChecks()
            val candidate = next.availableRelease ?: state.activeRelease
            if (next.autoDownloadOnWifiEffective &&
                candidate != null &&
                candidate.versionCode > installedVersion.versionCode &&
                state !is UpdateUiState.ReadyToInstall
            ) {
                scheduler?.enqueueAutoDownload(candidate.versionCode)
            }
        } else {
            scheduler?.cancelAllAutomaticWork()
            cancelAutomaticWork(includeCheck = true, reason = "Automatic update checks disabled")
        }
    }

    fun setAutoDownloadOnWifiEnabled(enabled: Boolean) {
        val result = updatePreferences(
            allowMemoryFallback = !enabled,
            transform = { it.copy(autoDownloadOnWifiEnabled = enabled) },
        )
        if (!result.applied) return
        val next = result.preferences
        if (enabled && next.autoCheckEnabled) {
            val candidate = next.availableRelease ?: state.activeRelease
            if (candidate != null &&
                candidate.versionCode > installedVersion.versionCode &&
                state !is UpdateUiState.ReadyToInstall
            ) {
                scheduler?.enqueueAutoDownload(candidate.versionCode)
            }
        } else {
            scheduler?.cancelAutoDownload()
            cancelAutomaticWork(includeCheck = false, reason = "Automatic Wi-Fi downloads disabled")
        }
    }

    fun markNotificationPermissionPromptShown() {
        if (!preferences.notificationPermissionPromptShown) {
            updatePreferences(
                allowMemoryFallback = true,
                transform = { it.copy(notificationPermissionPromptShown = true) },
            )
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
        val abortSignal = if (isAutomatic) DownloadAbortSignal() else null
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
                inFlightCheckAbort = abortSignal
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
                    result = try {
                        releaseSource.fetchLatestStableRelease(abortSignal)
                    } catch (_: CancellationException) {
                        if (abortSignal?.isAborted == true) {
                            cancelledByPolicy.set(true)
                            null
                        } else {
                            throw CancellationException("Release check cancelled")
                        }
                    }
                }
                synchronized(lock) {
                    inFlightCheckJob = childJob
                    if (isAutomatic && !preferences.autoCheckEnabled && manualCheckJoiners == 0) {
                        cancelledByPolicy.set(true)
                        abortSignal?.abort()
                        childJob.cancel(CancellationException("Automatic checks disabled"))
                    }
                }
                childJob.join()
            }

            if (cancelledByPolicy.get() || abortSignal?.isAborted == true) {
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
            if (cancelledByPolicy.get() || abortSignal?.isAborted == true) {
                return AutoCheckOutcome.SKIPPED_DISABLED
            }
            throw e
        } finally {
            synchronized(lock) {
                inFlightCheck = null
                inFlightCheckOrigin = null
                inFlightCheckJob = null
                inFlightCheckAbort = null
                manualCheckJoiners = 0
            }
            owned!!.complete(Unit)
        }
    }

    private suspend fun applyCheckResult(
        result: ReleaseSourceResult,
        isAutomatic: Boolean,
        previousState: UpdateUiState,
    ): AutoCheckOutcome = when (result) {
        is ReleaseSourceResult.Found -> {
            val release = result.release
            if (release.versionCode > installedVersion.versionCode) {
                val existingStaged = storage?.findStagedFile(release.versionCode)
                val isExistingValid = existingStaged != null && apkVerifier != null &&
                    withContext(ioDispatcher) {
                        apkVerifier.verify(existingStaged, release) is ApkVerificationResult.Valid
                    }
                if (isExistingValid) {
                    state = UpdateUiState.ReadyToInstall(release, existingStaged)
                    updatePreferences(allowMemoryFallback = true) { it.copy(availableRelease = release) }
                    if (isAutomatic) {
                        notifyIfNeeded(release, UpdateNotificationStage.READY)
                    }
                } else {
                    storage?.cleanupSuperseded(release.versionCode)
                    state = UpdateUiState.UpdateAvailable(release)
                    val prefs = updatePreferences(allowMemoryFallback = true) {
                        it.copy(availableRelease = release)
                    }.preferences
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
                updatePreferences(allowMemoryFallback = true) {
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

        if (isAutomatic) {
            val preCandidate = when (val current = state) {
                is UpdateUiState.UpdateAvailable -> current.release
                is UpdateUiState.DownloadFailed -> current.release
                is UpdateUiState.ReadyToInstall -> return AutoDownloadOutcome.READY_TO_INSTALL
                else -> refreshPreferences().availableRelease
            }
            if (preCandidate != null && preCandidate.versionCode > installedVersion.versionCode) {
                val alreadyStaged = activeStorage.findStagedFile(preCandidate.versionCode)
                if (alreadyStaged != null) {
                    val isValid = withContext(ioDispatcher) {
                        activeVerifier.verify(alreadyStaged, preCandidate) is ApkVerificationResult.Valid
                    }
                    if (isValid) {
                        synchronized(lock) {
                            if (inFlightDownload == null && inFlightCheck == null) {
                                state = UpdateUiState.ReadyToInstall(preCandidate, alreadyStaged)
                            }
                        }
                        notifyIfNeeded(preCandidate, UpdateNotificationStage.READY)
                        return AutoDownloadOutcome.READY_TO_INSTALL
                    }
                }
            }
        }

        val release: ReleaseInfo
        val existing: CompletableDeferred<Unit>?
        val owned: CompletableDeferred<Unit>?
        val abortSignal = if (isAutomatic) DownloadAbortSignal() else null
        synchronized(lock) {
            val active = inFlightDownload
            if (active != null) {
                val activeRelease = state.activeRelease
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

            val verification = withContext(ioDispatcher) {
                activeVerifier.verify(partialFile, release)
            }
            when (verification) {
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
                    val prefs = updatePreferences(allowMemoryFallback = true) {
                        it.copy(availableRelease = release)
                    }.preferences
                    if (isAutomatic) {
                        notifyIfNeeded(release, UpdateNotificationStage.READY)
                    } else if (prefs.lastNotifiedVersionCode == release.versionCode) {
                        // Update existing notification in place when owner downloads manually.
                        notifyIfNeeded(release, UpdateNotificationStage.READY)
                    } else {
                        // Record READY quietly so later background checks do not alert again.
                        updatePreferences(allowMemoryFallback = true) {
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

    /**
     * Re-verifies the staged APK off the caller thread with single-flight, stale-state, and
     * owner-lifecycle guards before launching Android's package installer.
     */
    suspend fun installUpdate(canLaunch: () -> Boolean = { true }) {
        val capturedInstaller: ApkInstaller
        val activeVerifier: ApkVerifier
        val ready: UpdateUiState.ReadyToInstall
        synchronized(lock) {
            if (isVerifyingInstall) return
            capturedInstaller = activeInstaller ?: return
            activeVerifier = apkVerifier ?: return
            ready = state as? UpdateUiState.ReadyToInstall ?: return
            isVerifyingInstall = true
        }

        try {
            val expectedPath = ready.stagedFile.canonicalPath
            val verification = withContext(ioDispatcher) {
                activeVerifier.verify(ready.stagedFile, ready.release)
            }

            val currentReady = synchronized(lock) {
                val current = state as? UpdateUiState.ReadyToInstall ?: return
                if (current.release.versionCode != ready.release.versionCode ||
                    current.stagedFile.canonicalPath != expectedPath
                ) {
                    return
                }
                current
            }

            if (verification is ApkVerificationResult.Invalid) {
                val hasActiveDownload = synchronized(lock) { inFlightDownload != null }
                currentReady.stagedFile.delete()
                if (!hasActiveDownload) {
                    storage?.cleanupAll()
                }
                state = UpdateUiState.DownloadFailed(currentReady.release, verification.reason)
                return
            }

            if (activeInstaller !== capturedInstaller || !canLaunch()) {
                return
            }

            if (!capturedInstaller.canRequestPackageInstalls()) {
                state = currentReady.copy(installNotice = UpdateFailureReason.INSTALL_PERMISSION_DENIED)
                return
            }

            when (capturedInstaller.launchInstaller(currentReady.stagedFile)) {
                InstallLaunchResult.LAUNCHED -> {
                    state = currentReady.copy(installNotice = null)
                }
                InstallLaunchResult.PERMISSION_REQUIRED -> {
                    state = currentReady.copy(installNotice = UpdateFailureReason.INSTALL_PERMISSION_DENIED)
                }
                InstallLaunchResult.FAILED -> {
                    state = currentReady.copy(installNotice = UpdateFailureReason.INSTALL_FAILED)
                }
            }
        } finally {
            synchronized(lock) {
                isVerifyingInstall = false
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

    private fun cancelAutomaticWork(includeCheck: Boolean, reason: String) {
        val checkToCancel: Pair<DownloadAbortSignal?, Job?>?
        val downloadToCancel: Pair<DownloadAbortSignal?, Job?>?
        synchronized(lock) {
            checkToCancel = if (includeCheck &&
                inFlightCheckOrigin == WorkOrigin.AUTOMATIC &&
                manualCheckJoiners == 0
            ) {
                inFlightCheckAbort to inFlightCheckJob
            } else {
                null
            }
            downloadToCancel = if (inFlightDownloadOrigin == WorkOrigin.AUTOMATIC && manualDownloadJoiners == 0) {
                inFlightDownloadAbort to inFlightDownloadJob
            } else {
                null
            }
        }
        checkToCancel?.first?.abort()
        checkToCancel?.second?.cancel(CancellationException(reason))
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
        updatePreferences(allowMemoryFallback = true) {
            it.copy(
                lastNotifiedVersionCode = release.versionCode,
                lastNotifiedStage = stage,
            )
        }
    }

    private data class PreferenceUpdateResult(
        val preferences: UpdatePreferences,
        val applied: Boolean,
    )

    private fun refreshPreferences(): UpdatePreferences {
        val store = preferencesStore ?: return preferences
        synchronized(lock) {
            if (unsavedPreferences) return preferences
        }
        val loaded = store.load()
        preferences = loaded
        return loaded
    }

    private fun persistPreferences(
        next: UpdatePreferences,
        allowMemoryFallback: Boolean,
    ): Boolean {
        val store = preferencesStore
        if (store == null) {
            preferences = next
            preferencesSaveError = false
            return true
        }
        return try {
            store.save(next)
            synchronized(lock) {
                unsavedPreferences = false
            }
            preferences = next
            preferencesSaveError = false
            true
        } catch (_: IOException) {
            preferencesSaveError = true
            if (allowMemoryFallback) {
                synchronized(lock) {
                    unsavedPreferences = true
                }
                preferences = next
                true
            } else {
                false
            }
        }
    }

    private fun updatePreferences(
        allowMemoryFallback: Boolean,
        transform: (UpdatePreferences) -> UpdatePreferences,
    ): PreferenceUpdateResult {
        val base = refreshPreferences()
        val next = transform(base)
        val applied = persistPreferences(next, allowMemoryFallback = allowMemoryFallback)
        return PreferenceUpdateResult(preferences = preferences, applied = applied)
    }

    private fun outcomeFromCurrentState(): AutoCheckOutcome = when {
        state is UpdateUiState.UpToDate -> AutoCheckOutcome.UP_TO_DATE
        state.hasAvailableUpdate -> AutoCheckOutcome.UPDATE_AVAILABLE
        else -> AutoCheckOutcome.FAILED
    }
}
