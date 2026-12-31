package dev.geeb.wallet

import dev.geeb.wallet.update.ApkArchiveInfo
import dev.geeb.wallet.update.ApkArchiveInspector
import dev.geeb.wallet.update.ApkDownloadResult
import dev.geeb.wallet.update.ApkDownloader
import dev.geeb.wallet.update.ApkInstaller
import dev.geeb.wallet.update.ApkVerifier
import dev.geeb.wallet.update.AppVersion
import dev.geeb.wallet.update.AutoCheckOutcome
import dev.geeb.wallet.update.AutoDownloadOutcome
import dev.geeb.wallet.update.DownloadAbortSignal
import dev.geeb.wallet.update.InstallLaunchResult
import dev.geeb.wallet.update.InstalledAppIdentity
import dev.geeb.wallet.update.ReleaseInfo
import dev.geeb.wallet.update.ReleaseSource
import dev.geeb.wallet.update.ReleaseSourceResult
import dev.geeb.wallet.update.UnmeteredWifiMonitor
import dev.geeb.wallet.update.UpdateController
import dev.geeb.wallet.update.UpdateFailureReason
import dev.geeb.wallet.update.UpdateNotificationStage
import dev.geeb.wallet.update.UpdateNotifier
import dev.geeb.wallet.update.UpdatePreferencesStore
import dev.geeb.wallet.update.UpdateScheduler
import dev.geeb.wallet.update.UpdateStorage
import dev.geeb.wallet.update.UpdateUiState
import dev.geeb.wallet.update.WifiLossSubscription
import dev.geeb.wallet.update.WifiNetworkSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class UpdateControllerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val installedCert = "aa".repeat(32)
    private val otherCert = "bb".repeat(32)
    private val installedIdentity = InstalledAppIdentity(
        packageName = "dev.geeb.wallet",
        versionCode = 2L,
        versionName = "1.0.0",
        signingCertSha256s = setOf(installedCert),
    )
    private val installed = AppVersion(versionCode = 2L, versionName = "1.0.0")
    private val sha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun release(
        versionCode: Long,
        versionName: String,
        summary: String? = null,
        sizeBytes: Long = 2_000_000L,
        sha: String = sha256,
    ) = ReleaseInfo(
        versionCode = versionCode,
        versionName = versionName,
        tagName = "v$versionName",
        downloadUrl = "https://github.com/bassam-alaraby/geeb/releases/download/v$versionName/geeb.apk",
        sizeBytes = sizeBytes,
        sha256 = sha,
        summary = summary,
    )

    private class FakeInstaller(
        var canInstall: Boolean = true,
        var nextLaunchResult: InstallLaunchResult = InstallLaunchResult.LAUNCHED,
    ) : ApkInstaller {
        var launchedFiles = mutableListOf<File>()
        var settingsOpened = 0

        override fun canRequestPackageInstalls(): Boolean = canInstall

        override fun openInstallPermissionSettings(): Boolean {
            settingsOpened++
            return true
        }

        override fun launchInstaller(stagedApk: File): InstallLaunchResult {
            launchedFiles += stagedApk
            return nextLaunchResult
        }
    }

    @Test
    fun startsIdleAndNeverClaimsUpToDateBeforeASuccessfulCheck() = runBlocking {
        val controller = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource { ReleaseSourceResult.Failure(UpdateFailureReason.OFFLINE) },
        )
        assertEquals(UpdateUiState.Idle, controller.state)

        controller.checkForUpdates()
        assertEquals(UpdateUiState.Failed(UpdateFailureReason.OFFLINE), controller.state)
    }

    @Test
    fun reportsNewerAsAvailableAndCurrentOrOlderAsUpToDateWithoutDowngrade() = runBlocking {
        val responses = ArrayDeque<ReleaseSourceResult>(
            listOf(
                ReleaseSourceResult.Found(release(3L, "1.1.0", "New features")),
                ReleaseSourceResult.Found(release(2L, "1.0.0")),
                ReleaseSourceResult.Found(release(1L, "0.1.0")),
            ),
        )
        val controller = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource { responses.removeFirst() },
        )

        controller.checkForUpdates()
        val available = controller.state as UpdateUiState.UpdateAvailable
        assertEquals(3L, available.release.versionCode)
        assertEquals("1.1.0", available.release.versionName)
        assertEquals("New features", available.release.summary)

        controller.checkForUpdates()
        assertEquals(UpdateUiState.UpToDate(installed), controller.state)

        controller.checkForUpdates()
        assertEquals(UpdateUiState.UpToDate(installed), controller.state)
    }

    @Test
    fun deduplicatesOverlappingChecksAndAllowsSubsequentRetry() = runBlocking {
        val calls = AtomicInteger(0)
        val gate = CompletableDeferred<ReleaseSourceResult>()
        val controller = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource {
                val n = calls.incrementAndGet()
                if (n == 1) gate.await() else ReleaseSourceResult.Found(release(2L, "1.0.0"))
            },
        )

        val first = async { controller.checkForUpdates() }
        // Yield until the first request enters the gate.
        while (calls.get() == 0) kotlinx.coroutines.yield()
        assertEquals(UpdateUiState.Checking, controller.state)

        val second = async { controller.checkForUpdates() }
        val third = async { controller.checkForUpdates() }
        kotlinx.coroutines.yield()
        assertEquals("Overlapping checks must share one request", 1, calls.get())

        gate.complete(ReleaseSourceResult.Failure(UpdateFailureReason.RATE_LIMITED))
        first.await()
        second.await()
        third.await()
        assertEquals(UpdateUiState.Failed(UpdateFailureReason.RATE_LIMITED), controller.state)

        // Subsequent explicit retry issues a fresh request.
        controller.checkForUpdates()
        assertEquals(2, calls.get())
        assertEquals(UpdateUiState.UpToDate(installed), controller.state)
    }

    @Test
    fun downloadsVerifiesStagesAndDeduplicatesTransfersForTheSameRelease() = runBlocking {
        val payload = "verified-apk-bytes".toByteArray()
        val nextRelease = release(3L, "1.1.0", sizeBytes = payload.size.toLong(), sha = digest(payload))
        val storage = UpdateStorage(tempFolder.newFolder("updates"))
        val downloadCalls = AtomicInteger(0)
        val gate = CompletableDeferred<Unit>()
        val installer = FakeInstaller()
        val controller = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource { ReleaseSourceResult.Found(nextRelease) },
            storage = storage,
            apkDownloader = object : ApkDownloader {
                override suspend fun download(
                    release: ReleaseInfo,
                    destination: File,
                    onProgress: (Long, Long) -> Unit,
                ): ApkDownloadResult {
                    downloadCalls.incrementAndGet()
                    onProgress(4L, release.sizeBytes)
                    gate.await()
                    destination.writeBytes(payload)
                    onProgress(release.sizeBytes, release.sizeBytes)
                    return ApkDownloadResult.Success(destination)
                }
            },
            apkVerifier = ApkVerifier(
                installed = installedIdentity,
                inspector = ApkArchiveInspector {
                    ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert))
                },
            ),
            apkInstaller = installer,
        )

        controller.checkForUpdates()
        assertEquals(UpdateUiState.UpdateAvailable(nextRelease), controller.state)

        val d1 = async { controller.downloadUpdate() }
        while (downloadCalls.get() == 0) kotlinx.coroutines.yield()
        assertTrue(controller.state is UpdateUiState.Downloading)
        val d2 = async { controller.downloadUpdate() }
        kotlinx.coroutines.yield()
        assertEquals("Duplicate downloads must be prevented", 1, downloadCalls.get())

        gate.complete(Unit)
        d1.await()
        d2.await()

        val ready = controller.state as UpdateUiState.ReadyToInstall
        assertEquals(nextRelease, ready.release)
        assertEquals(storage.stagedDir, ready.stagedFile.parentFile)
        assertTrue(ready.stagedFile.isFile)
        assertTrue(storage.partialDir.listFiles().orEmpty().isEmpty())
        assertTrue("Installer must not run without explicit owner action", installer.launchedFiles.isEmpty())
    }

    @Test
    fun cleansUpInvalidDownloadsAndNeverReachesInstaller() = runBlocking {
        val cases = listOf(
            "truncated" to Pair(
                "short".toByteArray(),
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert)),
            ) to UpdateFailureReason.VERIFICATION_SIZE_MISMATCH,
            "wrong_digest" to Pair(
                "tampered-bytes!".toByteArray(),
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert)),
            ) to UpdateFailureReason.VERIFICATION_DIGEST_MISMATCH,
            "wrong_package" to Pair(
                "valid-size-pkg!".toByteArray(),
                ApkArchiveInfo("dev.geeb.wallet.debug", 3L, setOf(installedCert)),
            ) to UpdateFailureReason.VERIFICATION_PACKAGE_MISMATCH,
            "wrong_version" to Pair(
                "valid-size-ver!".toByteArray(),
                ApkArchiveInfo("dev.geeb.wallet", 2L, setOf(installedCert)),
            ) to UpdateFailureReason.VERIFICATION_VERSION_MISMATCH,
            "wrong_signer" to Pair(
                "valid-size-sig!".toByteArray(),
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(otherCert)),
            ) to UpdateFailureReason.VERIFICATION_SIGNER_MISMATCH,
        )

        for ((spec, expectedReason) in cases) {
            val (name, pair) = spec
            val (writtenBytes, archiveInfo) = pair
            val expectedPayload = if (name == "truncated") "much-longer-apk".toByteArray() else writtenBytes
            val expectedSha = if (name == "wrong_digest") "0".repeat(64) else digest(expectedPayload)
            val nextRelease = release(3L, "1.1.0", sizeBytes = expectedPayload.size.toLong(), sha = expectedSha)
            val storage = UpdateStorage(tempFolder.newFolder("case-$name"))
            val installer = FakeInstaller()
            val controller = UpdateController(
                installedVersion = installed,
                releaseSource = ReleaseSource { ReleaseSourceResult.Found(nextRelease) },
                storage = storage,
                apkDownloader = object : ApkDownloader {
                    override suspend fun download(
                        release: ReleaseInfo,
                        destination: File,
                        onProgress: (Long, Long) -> Unit,
                    ): ApkDownloadResult {
                        destination.writeBytes(writtenBytes)
                        return ApkDownloadResult.Success(destination)
                    }
                },
                apkVerifier = ApkVerifier(installedIdentity) { archiveInfo },
                apkInstaller = installer,
            )

            controller.checkForUpdates()
            controller.downloadUpdate()

            assertEquals("Case $name", UpdateUiState.DownloadFailed(nextRelease, expectedReason), controller.state)
            assertTrue("Case $name must leave partial empty", storage.partialDir.listFiles().orEmpty().isEmpty())
            assertTrue("Case $name must leave staged empty", storage.stagedDir.listFiles().orEmpty().isEmpty())
            assertTrue("Case $name must never invoke installer", installer.launchedFiles.isEmpty())
        }
    }

    @Test
    fun guidesSourcePermissionAndSupportsRetryAfterDenialCancellationOrTampering() = runBlocking {
        val payload = "installable-apk".toByteArray()
        val nextRelease = release(3L, "1.1.0", sizeBytes = payload.size.toLong(), sha = digest(payload))
        val storage = UpdateStorage(tempFolder.newFolder("install-flow"))
        val installer = FakeInstaller(canInstall = false)
        val controller = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource { ReleaseSourceResult.Found(nextRelease) },
            storage = storage,
            apkDownloader = object : ApkDownloader {
                override suspend fun download(
                    release: ReleaseInfo,
                    destination: File,
                    onProgress: (Long, Long) -> Unit,
                ): ApkDownloadResult {
                    destination.writeBytes(payload)
                    return ApkDownloadResult.Success(destination)
                }
            },
            apkVerifier = ApkVerifier(installedIdentity) {
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert))
            },
            apkInstaller = installer,
        )

        controller.checkForUpdates()
        controller.downloadUpdate()
        val ready = controller.state as UpdateUiState.ReadyToInstall

        // Permission missing: does not launch installer, guides owner to permission settings.
        controller.installUpdate()
        assertTrue(installer.launchedFiles.isEmpty())
        assertEquals(UpdateFailureReason.INSTALL_PERMISSION_DENIED, (controller.state as UpdateUiState.ReadyToInstall).installNotice)

        controller.openInstallPermissionSettings()
        assertEquals(1, installer.settingsOpened)

        // Owner returns after denying -> stays guarded.
        controller.onPermissionSettingsReturned()
        assertEquals(UpdateFailureReason.INSTALL_PERMISSION_DENIED, (controller.state as UpdateUiState.ReadyToInstall).installNotice)

        // Owner grants permission and returns -> notice cleared, waits for owner action (does not auto-launch).
        installer.canInstall = true
        controller.onPermissionSettingsReturned()
        assertEquals(null, (controller.state as UpdateUiState.ReadyToInstall).installNotice)
        assertTrue(installer.launchedFiles.isEmpty())

        // Owner taps Install update -> launches installer; cancelling leaves staged APK ready to retry.
        controller.installUpdate()
        assertEquals(listOf(ready.stagedFile), installer.launchedFiles)
        controller.onInstallerReturned(cancelled = true)
        assertEquals(UpdateFailureReason.INSTALL_CANCELLED, (controller.state as UpdateUiState.ReadyToInstall).installNotice)
        assertTrue(ready.stagedFile.isFile)

        // If staged file is altered before retry, controller blocks installation and removes it.
        ready.stagedFile.writeBytes("tampered-after-stage".toByteArray())
        controller.installUpdate()
        assertEquals(1, installer.launchedFiles.size)
        assertFalse(ready.stagedFile.exists())
        assertTrue(controller.state is UpdateUiState.DownloadFailed)
        assertEquals(
            UpdateFailureReason.VERIFICATION_SIZE_MISMATCH,
            (controller.state as UpdateUiState.DownloadFailed).reason,
        )
    }

    @Test
    fun cleansUpSupersededStagedApkWhenUpToDateOrNewerReleaseArrives() = runBlocking {
        val payload3 = "apk-v3".toByteArray()
        val release3 = release(3L, "1.1.0", sizeBytes = payload3.size.toLong(), sha = digest(payload3))
        val release4 = release(4L, "1.2.0", sizeBytes = payload3.size.toLong(), sha = digest(payload3))
        val responses = ArrayDeque(
            listOf(
                ReleaseSourceResult.Found(release3),
                ReleaseSourceResult.Found(release4),
                ReleaseSourceResult.Found(release(2L, "1.0.0")),
            ),
        )
        val storage = UpdateStorage(tempFolder.newFolder("superseded"))
        val controller = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource { responses.removeFirst() },
            storage = storage,
            apkDownloader = object : ApkDownloader {
                override suspend fun download(
                    release: ReleaseInfo,
                    destination: File,
                    onProgress: (Long, Long) -> Unit,
                ): ApkDownloadResult {
                    destination.writeBytes(payload3)
                    return ApkDownloadResult.Success(destination)
                }
            },
            apkVerifier = ApkVerifier(installedIdentity) {
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert))
            },
            apkInstaller = FakeInstaller(),
        )

        controller.checkForUpdates()
        controller.downloadUpdate()
        val staged3 = (controller.state as UpdateUiState.ReadyToInstall).stagedFile
        assertTrue(staged3.isFile)

        // Newer release supersedes staged v3.
        controller.checkForUpdates()
        assertEquals(UpdateUiState.UpdateAvailable(release4), controller.state)
        assertFalse(staged3.exists())

        // Becoming up to date cleans up all staged files.
        controller.checkForUpdates()
        assertEquals(UpdateUiState.UpToDate(installed), controller.state)
        assertTrue(storage.stagedDir.listFiles().orEmpty().isEmpty())
    }

    private class FakeScheduler : UpdateScheduler {
        var periodicScheduledCount = 0
        var periodicCancelledCount = 0
        var autoDownloadEnqueued = mutableListOf<Long>()
        var autoDownloadCancelledCount = 0
        var allCancelledCount = 0

        override fun schedulePeriodicChecks() {
            periodicScheduledCount++
        }

        override fun cancelPeriodicChecks() {
            periodicCancelledCount++
        }

        override fun enqueueAutoDownload(versionCode: Long) {
            autoDownloadEnqueued += versionCode
        }

        override fun cancelAutoDownload() {
            autoDownloadCancelledCount++
        }

        override fun cancelAllAutomaticWork() {
            allCancelledCount++
        }
    }

    private class FakeNotifier : UpdateNotifier {
        val posted = mutableListOf<Pair<Long, UpdateNotificationStage>>()
        var clearedCount = 0

        override fun showUpdateNotification(release: ReleaseInfo, stage: UpdateNotificationStage) {
            posted += release.versionCode to stage
        }

        override fun clearUpdateNotification() {
            clearedCount++
        }
    }

    private class FakeWifiMonitor(
        var connected: Boolean = true,
    ) : UnmeteredWifiMonitor {
        private var lossListener: (() -> Unit)? = null

        override fun currentWifiSession(): WifiNetworkSession? =
            if (connected) {
                WifiNetworkSession(id = "wifi-test", isValid = { connected })
            } else {
                null
            }

        override fun observeWifiLoss(
            session: WifiNetworkSession,
            onLost: () -> Unit,
        ): WifiLossSubscription {
            lossListener = onLost
            return WifiLossSubscription {
                if (lossListener === onLost) lossListener = null
            }
        }

        fun simulateWifiLost() {
            connected = false
            lossListener?.invoke()
        }
    }

    @Test
    fun automaticCheckNotifiesOncePerVersionUpdatesInPlaceWhenReadyAndClearsAfterUpgrade() = runBlocking {
        val prefsDir = tempFolder.newFolder("auto-notify-prefs")
        val storageDir = tempFolder.newFolder("auto-notify-storage")
        val payload = "verified-v3-apk".toByteArray()
        val release3 = release(3L, "1.1.0", sizeBytes = payload.size.toLong(), sha = digest(payload))
        val scheduler = FakeScheduler()
        val notifier = FakeNotifier()
        val wifi = FakeWifiMonitor(connected = true)
        val installer = FakeInstaller()
        val prefsStore = UpdatePreferencesStore(prefsDir)
        val storage = UpdateStorage(storageDir)

        val controller = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource { ReleaseSourceResult.Found(release3) },
            storage = storage,
            apkDownloader = object : ApkDownloader {
                override suspend fun download(
                    release: ReleaseInfo,
                    destination: File,
                    onProgress: (Long, Long) -> Unit,
                ): ApkDownloadResult {
                    destination.writeBytes(payload)
                    return ApkDownloadResult.Success(destination)
                }

                override suspend fun download(
                    release: ReleaseInfo,
                    destination: File,
                    wifiSession: WifiNetworkSession?,
                    abortSignal: DownloadAbortSignal?,
                    onProgress: (Long, Long) -> Unit,
                ): ApkDownloadResult {
                    assertTrue("Automatic download must bind to a Wi-Fi session", wifiSession != null)
                    destination.writeBytes(payload)
                    return ApkDownloadResult.Success(destination)
                }
            },
            apkVerifier = ApkVerifier(installedIdentity) {
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert))
            },
            apkInstaller = installer,
            preferencesStore = prefsStore,
            scheduler = scheduler,
            notifier = notifier,
            wifiMonitor = wifi,
        )

        // Defaults: auto-checks ON, Wi-Fi auto-download OFF.
        assertTrue(controller.preferences.autoCheckEnabled)
        assertFalse(controller.preferences.autoDownloadOnWifiEnabled)
        assertEquals(1, scheduler.periodicScheduledCount)

        // First automatic check discovers v3 and notifies AVAILABLE once.
        assertEquals(AutoCheckOutcome.UPDATE_AVAILABLE, controller.performAutomaticCheck())
        assertEquals(listOf(3L to UpdateNotificationStage.AVAILABLE), notifier.posted)
        assertTrue("Auto-download must not enqueue while Wi-Fi toggle is off", scheduler.autoDownloadEnqueued.isEmpty())

        // Repeated check for the same version does not spam a second notification.
        assertEquals(AutoCheckOutcome.UPDATE_AVAILABLE, controller.performAutomaticCheck())
        assertEquals(listOf(3L to UpdateNotificationStage.AVAILABLE), notifier.posted)

        // Enable Wi-Fi auto-download -> enqueues download and updates notification in place to READY.
        controller.setAutoDownloadOnWifiEnabled(true)
        assertEquals(listOf(3L), scheduler.autoDownloadEnqueued)
        assertEquals(AutoDownloadOutcome.READY_TO_INSTALL, controller.performAutomaticDownload())
        assertEquals(
            listOf(
                3L to UpdateNotificationStage.AVAILABLE,
                3L to UpdateNotificationStage.READY,
            ),
            notifier.posted,
        )
        assertTrue("Auto-download must never launch installer automatically", installer.launchedFiles.isEmpty())
        assertTrue(controller.state is UpdateUiState.ReadyToInstall)

        // Subsequent automatic check keeps READY and does not re-notify or re-download.
        assertEquals(AutoCheckOutcome.UPDATE_AVAILABLE, controller.performAutomaticCheck())
        assertEquals(2, notifier.posted.size)

        // Simulate app upgrade to v3 (versionCode 3): stale availability & notification clear.
        val upgradedController = UpdateController(
            installedVersion = AppVersion(3L, "1.1.0"),
            releaseSource = ReleaseSource { ReleaseSourceResult.Found(release3) },
            storage = UpdateStorage(storageDir),
            apkVerifier = ApkVerifier(
                installedIdentity.copy(versionCode = 3L, versionName = "1.1.0"),
            ) { ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert)) },
            preferencesStore = UpdatePreferencesStore(prefsDir),
            scheduler = FakeScheduler(),
            notifier = notifier,
            wifiMonitor = wifi,
        )
        assertEquals(UpdateUiState.Idle, upgradedController.state)
        assertTrue(notifier.clearedCount >= 1)
        assertEquals(null, UpdatePreferencesStore(prefsDir).load().availableRelease)
        assertTrue(storage.stagedDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun disablingChecksMidTransferCancelsAutoDownloadPersistsOptOutAllowsManualAndRestoresWifiPref() = runBlocking {
        val prefsDir = tempFolder.newFolder("optout-prefs")
        val storageDir = tempFolder.newFolder("optout-storage")
        val payload = "auto-cancel-apk".toByteArray()
        val release3 = release(3L, "1.1.0", sizeBytes = payload.size.toLong(), sha = digest(payload))
        val checkCalls = AtomicInteger(0)
        val downloadStarted = CompletableDeferred<Unit>()
        val downloadAborted = AtomicBoolean(false)
        val scheduler = FakeScheduler()
        val notifier = FakeNotifier()
        val wifi = FakeWifiMonitor(connected = true)
        val storage = UpdateStorage(storageDir)
        val prefsStore = UpdatePreferencesStore(prefsDir)
        var failWithAbortGate: CompletableDeferred<Unit>? = CompletableDeferred()

        val controller = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource {
                checkCalls.incrementAndGet()
                ReleaseSourceResult.Found(release3)
            },
            storage = storage,
            apkDownloader = object : ApkDownloader {
                override suspend fun download(
                    release: ReleaseInfo,
                    destination: File,
                    onProgress: (Long, Long) -> Unit,
                ): ApkDownloadResult {
                    destination.writeBytes(payload)
                    return ApkDownloadResult.Success(destination)
                }

                override suspend fun download(
                    release: ReleaseInfo,
                    destination: File,
                    wifiSession: WifiNetworkSession?,
                    abortSignal: DownloadAbortSignal?,
                    onProgress: (Long, Long) -> Unit,
                ): ApkDownloadResult {
                    val gate = failWithAbortGate
                    if (gate != null) {
                        abortSignal?.registerClosable {
                            downloadAborted.set(true)
                            gate.complete(Unit)
                        }
                        destination.writeBytes("partial".toByteArray())
                        downloadStarted.complete(Unit)
                        gate.await()
                        if (abortSignal?.isAborted == true) {
                            destination.delete()
                            throw kotlinx.coroutines.CancellationException("Aborted by opt-out")
                        }
                    }
                    destination.writeBytes(payload)
                    return ApkDownloadResult.Success(destination)
                }
            },
            apkVerifier = ApkVerifier(installedIdentity) {
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert))
            },
            preferencesStore = prefsStore,
            scheduler = scheduler,
            notifier = notifier,
            wifiMonitor = wifi,
        )

        controller.setAutoDownloadOnWifiEnabled(true)
        assertEquals(AutoCheckOutcome.UPDATE_AVAILABLE, controller.performAutomaticCheck())
        assertEquals(1, checkCalls.get())

        val autoTransfer = async { controller.performAutomaticDownload() }
        downloadStarted.await()
        assertTrue(controller.state is UpdateUiState.Downloading)

        // Owner disables automatic checks mid-transfer.
        controller.setAutoCheckEnabled(false)
        assertEquals(AutoDownloadOutcome.CANCELLED_DISABLED, autoTransfer.await())
        assertTrue("Active automatic stream must be aborted immediately", downloadAborted.get())
        assertTrue(scheduler.allCancelledCount >= 1)
        assertTrue("Partial file must be deleted", storage.partialDir.listFiles().orEmpty().isEmpty())
        assertEquals(UpdateUiState.UpdateAvailable(release3), controller.state)
        assertFalse(controller.preferences.autoCheckEnabled)
        assertTrue("Wi-Fi preference must be remembered", controller.preferences.autoDownloadOnWifiEnabled)
        assertFalse(controller.preferences.autoDownloadOnWifiEffective)

        // Simulate restart with automatic checks still off -> zero background requests.
        val restartedScheduler = FakeScheduler()
        val restarted = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource {
                checkCalls.incrementAndGet()
                ReleaseSourceResult.Found(release3)
            },
            storage = UpdateStorage(storageDir),
            apkDownloader = object : ApkDownloader {
                override suspend fun download(
                    release: ReleaseInfo,
                    destination: File,
                    onProgress: (Long, Long) -> Unit,
                ): ApkDownloadResult {
                    destination.writeBytes(payload)
                    return ApkDownloadResult.Success(destination)
                }
            },
            apkVerifier = ApkVerifier(installedIdentity) {
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert))
            },
            preferencesStore = UpdatePreferencesStore(prefsDir),
            scheduler = restartedScheduler,
            notifier = notifier,
            wifiMonitor = wifi,
        )
        assertEquals(0, restartedScheduler.periodicScheduledCount)
        assertTrue(restartedScheduler.allCancelledCount >= 1)
        assertEquals(AutoCheckOutcome.SKIPPED_DISABLED, restarted.performAutomaticCheck())
        assertEquals(AutoDownloadOutcome.CANCELLED_DISABLED, restarted.performAutomaticDownload())
        assertEquals("Background work must make zero network calls while disabled", 1, checkCalls.get())

        // Manual check and download still work while automatic checks are off.
        restarted.checkForUpdates()
        assertEquals(2, checkCalls.get())
        restarted.downloadUpdate()
        assertTrue(restarted.state is UpdateUiState.ReadyToInstall)

        // Re-enabling automatic checks restores the remembered Wi-Fi preference and reschedules.
        restarted.setAutoCheckEnabled(true)
        assertTrue(restarted.preferences.autoCheckEnabled)
        assertTrue(restarted.preferences.autoDownloadOnWifiEnabled)
        assertTrue(restarted.preferences.autoDownloadOnWifiEffective)
        assertEquals(1, restartedScheduler.periodicScheduledCount)
    }

    @Test
    fun automaticDownloadStopsOnWifiLossWithoutFallingBackToMobileData() = runBlocking {
        val payload = "wifi-only-apk".toByteArray()
        val release3 = release(3L, "1.1.0", sizeBytes = payload.size.toLong(), sha = digest(payload))
        val wifi = FakeWifiMonitor(connected = true)
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val aborted = AtomicBoolean(false)
        val storage = UpdateStorage(tempFolder.newFolder("wifi-loss-storage"))

        val controller = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource { ReleaseSourceResult.Found(release3) },
            storage = storage,
            apkDownloader = object : ApkDownloader {
                override suspend fun download(
                    release: ReleaseInfo,
                    destination: File,
                    onProgress: (Long, Long) -> Unit,
                ): ApkDownloadResult = error("Must not fall back to unbound mobile download")

                override suspend fun download(
                    release: ReleaseInfo,
                    destination: File,
                    wifiSession: WifiNetworkSession?,
                    abortSignal: DownloadAbortSignal?,
                    onProgress: (Long, Long) -> Unit,
                ): ApkDownloadResult {
                    assertTrue(wifiSession != null)
                    abortSignal?.registerClosable {
                        aborted.set(true)
                        gate.complete(Unit)
                    }
                    destination.writeBytes("partial".toByteArray())
                    started.complete(Unit)
                    gate.await()
                    if (abortSignal?.isAborted == true) {
                        destination.delete()
                        throw kotlinx.coroutines.CancellationException("Wi-Fi lost")
                    }
                    destination.writeBytes(payload)
                    return ApkDownloadResult.Success(destination)
                }
            },
            apkVerifier = ApkVerifier(installedIdentity) {
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert))
            },
            preferencesStore = UpdatePreferencesStore(tempFolder.newFolder("wifi-loss-prefs")),
            scheduler = FakeScheduler(),
            notifier = FakeNotifier(),
            wifiMonitor = wifi,
        )

        controller.setAutoDownloadOnWifiEnabled(true)
        controller.performAutomaticCheck()

        val downloadJob = async { controller.performAutomaticDownload() }
        started.await()
        wifi.simulateWifiLost()

        assertEquals(AutoDownloadOutcome.WIFI_UNAVAILABLE, downloadJob.await())
        assertTrue("Stream must be aborted on Wi-Fi loss", aborted.get())
        assertTrue(storage.partialDir.listFiles().orEmpty().isEmpty())
        assertEquals(UpdateUiState.UpdateAvailable(release3), controller.state)

        // Calling again while still off Wi-Fi does not attempt download.
        assertEquals(AutoDownloadOutcome.WIFI_UNAVAILABLE, controller.performAutomaticDownload())
    }

    @Test
    fun deduplicatesOverlappingManualAndAutomaticChecksAcrossUiAndWorker() = runBlocking {
        val calls = AtomicInteger(0)
        val gate = CompletableDeferred<ReleaseSourceResult>()
        val release3 = release(3L, "1.1.0")
        val controller = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource {
                calls.incrementAndGet()
                gate.await()
            },
            preferencesStore = UpdatePreferencesStore(tempFolder.newFolder("dedupe-prefs")),
            scheduler = FakeScheduler(),
            notifier = FakeNotifier(),
            wifiMonitor = FakeWifiMonitor(connected = true),
        )

        val workerCheck = async { controller.performAutomaticCheck() }
        while (calls.get() == 0) kotlinx.coroutines.yield()
        val uiCheck = async { controller.checkForUpdates() }
        kotlinx.coroutines.yield()

        assertEquals("Worker and UI checks must share one network request", 1, calls.get())
        gate.complete(ReleaseSourceResult.Found(release3))
        assertEquals(AutoCheckOutcome.UPDATE_AVAILABLE, workerCheck.await())
        uiCheck.await()
        assertEquals(UpdateUiState.UpdateAvailable(release3), controller.state)
    }

    @Test
    fun prefWriteFailureOnOptOutCancelsWorkBlocksTrafficWithoutCrashAndSurfacesError() = runBlocking {
        val prefsDir = tempFolder.newFolder("write-fail-prefs")
        val prefsStore = UpdatePreferencesStore(prefsDir)
        // Persist initial opt-in state.
        prefsStore.update { it.copy(autoCheckEnabled = true, autoDownloadOnWifiEnabled = true) }

        val checkCalls = AtomicInteger(0)
        val checkStarted = CompletableDeferred<Unit>()
        val checkAborted = AtomicBoolean(false)
        val checkGate = CompletableDeferred<Unit>()
        val release3 = release(3L, "1.1.0")
        val scheduler = FakeScheduler()
        val controller = UpdateController(
            installedVersion = installed,
            releaseSource = object : ReleaseSource {
                override suspend fun fetchLatestStableRelease(): ReleaseSourceResult =
                    error("Expected abort-aware release source call")

                override suspend fun fetchLatestStableRelease(abortSignal: DownloadAbortSignal?): ReleaseSourceResult {
                    checkCalls.incrementAndGet()
                    abortSignal?.registerClosable {
                        checkAborted.set(true)
                        checkGate.complete(Unit)
                    }
                    checkStarted.complete(Unit)
                    checkGate.await()
                    if (abortSignal?.isAborted == true) {
                        throw kotlinx.coroutines.CancellationException("Aborted by opt-out")
                    }
                    return ReleaseSourceResult.Found(release3)
                }
            },
            preferencesStore = prefsStore,
            scheduler = scheduler,
            notifier = FakeNotifier(),
            wifiMonitor = FakeWifiMonitor(connected = true),
        )

        // Force writeFileAtomically to throw IOException reliably by blocking temp file path with a non-empty dir.
        val blocker = File(prefsDir, "update_preferences.json.tmp").apply {
            mkdirs()
            File(this, "keep").writeText("x")
        }

        val checkJob = async { controller.performAutomaticCheck() }
        checkStarted.await()

        // Disabling automatic checks must NOT throw even though disk write fails.
        controller.setAutoCheckEnabled(false)
        assertEquals(AutoCheckOutcome.SKIPPED_DISABLED, checkJob.await())
        assertTrue("Active automatic check must be aborted on opt-out", checkAborted.get())
        assertTrue(scheduler.allCancelledCount >= 1)
        assertFalse(controller.preferences.autoCheckEnabled)
        assertTrue("Write failure must be visible", controller.preferencesSaveError)

        // Later automatic check must NOT resurrect stale on-disk opt-in.
        assertEquals(AutoCheckOutcome.SKIPPED_DISABLED, controller.performAutomaticCheck())
        assertEquals(1, checkCalls.get())

        // Enabling automatic checks while disk write fails must NOT schedule unwanted traffic.
        val scheduledBefore = scheduler.periodicScheduledCount
        controller.setAutoCheckEnabled(true)
        assertFalse(controller.preferences.autoCheckEnabled)
        assertEquals(scheduledBefore, scheduler.periodicScheduledCount)
        assertTrue(controller.preferencesSaveError)

        // Once storage recovers, saving succeeds and clears the error flag.
        blocker.deleteRecursively()
        controller.setAutoCheckEnabled(false)
        assertFalse(controller.preferencesSaveError)
        assertFalse(prefsStore.load().autoCheckEnabled)
    }

    @Test
    fun syncAndReconcilePreserveActiveDownloadsAndInstallerNotices() = runBlocking {
        val prefsDir = tempFolder.newFolder("reconcile-prefs")
        val storageDir = tempFolder.newFolder("reconcile-storage")
        val payload = "verified-reconcile-apk".toByteArray()
        val release3 = release(3L, "1.1.0", sizeBytes = payload.size.toLong(), sha = digest(payload))
        val storage = UpdateStorage(storageDir)
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val installer = FakeInstaller(canInstall = false)
        val prefsStore = UpdatePreferencesStore(prefsDir)

        val controller = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource { ReleaseSourceResult.Found(release3) },
            storage = storage,
            apkDownloader = object : ApkDownloader {
                override suspend fun download(
                    release: ReleaseInfo,
                    destination: File,
                    onProgress: (Long, Long) -> Unit,
                ): ApkDownloadResult {
                    destination.writeBytes("partial-active".toByteArray())
                    started.complete(Unit)
                    gate.await()
                    destination.writeBytes(payload)
                    return ApkDownloadResult.Success(destination)
                }
            },
            apkVerifier = ApkVerifier(installedIdentity) {
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert))
            },
            apkInstaller = installer,
            preferencesStore = prefsStore,
            scheduler = FakeScheduler(),
            notifier = FakeNotifier(),
            wifiMonitor = FakeWifiMonitor(connected = true),
            ioDispatcher = Dispatchers.IO,
        )

        controller.checkForUpdates()
        val downloadJob = async { controller.downloadUpdate() }
        started.await()

        val partialFile = storage.partialFileFor(release3)
        assertTrue("Active partial file should exist mid-download", partialFile.isFile)

        // Simulating onResume mid-download must NOT delete partial files or reset Downloading state.
        controller.syncWithInstalledVersion()
        assertTrue("syncWithInstalledVersion must not delete active partial file", partialFile.isFile)
        assertTrue(controller.state is UpdateUiState.Downloading)

        gate.complete(Unit)
        downloadJob.await()
        val ready = controller.state as UpdateUiState.ReadyToInstall

        // Record INSTALL_PERMISSION_DENIED notice, then simulate onResume + reconcile.
        controller.installUpdate()
        assertEquals(UpdateFailureReason.INSTALL_PERMISSION_DENIED, (controller.state as UpdateUiState.ReadyToInstall).installNotice)
        controller.syncWithInstalledVersion()
        assertEquals(UpdateFailureReason.INSTALL_PERMISSION_DENIED, (controller.state as UpdateUiState.ReadyToInstall).installNotice)
        controller.reconcileWithInstalledVersion()
        assertEquals(UpdateFailureReason.INSTALL_PERMISSION_DENIED, (controller.state as UpdateUiState.ReadyToInstall).installNotice)

        // Grant permission, launch installer, cancel -> notice must survive onResume + reconcile.
        installer.canInstall = true
        controller.onPermissionSettingsReturned()
        controller.installUpdate()
        controller.onInstallerReturned(cancelled = true)
        assertEquals(UpdateFailureReason.INSTALL_CANCELLED, (controller.state as UpdateUiState.ReadyToInstall).installNotice)

        controller.syncWithInstalledVersion()
        assertEquals(UpdateFailureReason.INSTALL_CANCELLED, (controller.state as UpdateUiState.ReadyToInstall).installNotice)
        controller.reconcileWithInstalledVersion()
        assertEquals(UpdateFailureReason.INSTALL_CANCELLED, (controller.state as UpdateUiState.ReadyToInstall).installNotice)
        assertEquals(ready.stagedFile, (controller.state as UpdateUiState.ReadyToInstall).stagedFile)

        // Cold startup syncWithInstalledVersion must NOT verify synchronously on the caller thread.
        val callerThread = Thread.currentThread()
        val coldVerifyCalls = AtomicInteger(0)
        val coldVerifyThread = AtomicReference<Thread?>(null)
        val restarted = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource { ReleaseSourceResult.Found(release3) },
            storage = UpdateStorage(storageDir),
            apkVerifier = ApkVerifier(installedIdentity) {
                coldVerifyCalls.incrementAndGet()
                coldVerifyThread.set(Thread.currentThread())
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert))
            },
            preferencesStore = UpdatePreferencesStore(prefsDir),
            scheduler = FakeScheduler(),
            notifier = FakeNotifier(),
            wifiMonitor = FakeWifiMonitor(connected = true),
            ioDispatcher = Dispatchers.IO,
        )
        assertEquals("Cold init must not hash/parse staged APK synchronously", 0, coldVerifyCalls.get())
        restarted.reconcileWithInstalledVersion()
        assertEquals(1, coldVerifyCalls.get())
        assertNotEquals("Staged APK verification must run off the caller thread", callerThread, coldVerifyThread.get())
        assertTrue(restarted.state is UpdateUiState.ReadyToInstall)
    }

    @Test
    fun installUpdateVerifiesOffThreadWithSingleFlightStaleStateAndLifecycleGuards() = runBlocking {
        val payload = "guarded-install-apk".toByteArray()
        val release3 = release(3L, "1.1.0", sizeBytes = payload.size.toLong(), sha = digest(payload))
        val storage = UpdateStorage(tempFolder.newFolder("install-guards"))
        val installer = FakeInstaller(canInstall = true)
        val verifyCount = AtomicInteger(0)
        val verifyStarted = CompletableDeferred<Unit>()
        val verifyGate = CompletableDeferred<Unit>()
        val verifyThread = AtomicReference<Thread?>(null)
        var canLaunch = true

        val controller = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource { ReleaseSourceResult.Found(release3) },
            storage = storage,
            apkDownloader = object : ApkDownloader {
                override suspend fun download(
                    release: ReleaseInfo,
                    destination: File,
                    onProgress: (Long, Long) -> Unit,
                ): ApkDownloadResult {
                    destination.writeBytes(payload)
                    return ApkDownloadResult.Success(destination)
                }
            },
            apkVerifier = ApkVerifier(installedIdentity) {
                val n = verifyCount.incrementAndGet()
                verifyThread.set(Thread.currentThread())
                if (n >= 2) {
                    verifyStarted.complete(Unit)
                    runBlocking { verifyGate.await() }
                }
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert))
            },
            apkInstaller = installer,
            ioDispatcher = Dispatchers.IO,
        )

        controller.checkForUpdates()
        controller.downloadUpdate()

        // Single-flight: overlapping taps verify and launch only once.
        val callerThread = Thread.currentThread()
        val tap1 = async { controller.installUpdate(canLaunch = { canLaunch }) }
        verifyStarted.await()
        val tap2 = async { controller.installUpdate(canLaunch = { canLaunch }) }
        kotlinx.coroutines.yield()
        assertTrue(controller.isVerifyingInstall)
        assertEquals(2, verifyCount.get())

        verifyGate.complete(Unit)
        tap1.await()
        tap2.await()
        assertFalse(controller.isVerifyingInstall)
        assertNotEquals("installUpdate verification must run off the caller thread", callerThread, verifyThread.get())
        assertEquals(1, installer.launchedFiles.size)

        // Lifecycle guard: if owner leaves screen while verifying, installer must NOT launch.
        val lifecycleVerifyCount = AtomicInteger(0)
        val lifecycleStarted = CompletableDeferred<Unit>()
        val lifecycleGate = CompletableDeferred<Unit>()
        val lifecycleController = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource { ReleaseSourceResult.Found(release3) },
            storage = UpdateStorage(tempFolder.newFolder("install-lifecycle")),
            apkDownloader = object : ApkDownloader {
                override suspend fun download(
                    release: ReleaseInfo,
                    destination: File,
                    onProgress: (Long, Long) -> Unit,
                ): ApkDownloadResult {
                    destination.writeBytes(payload)
                    return ApkDownloadResult.Success(destination)
                }
            },
            apkVerifier = ApkVerifier(installedIdentity) {
                if (lifecycleVerifyCount.incrementAndGet() >= 2) {
                    lifecycleStarted.complete(Unit)
                    runBlocking { lifecycleGate.await() }
                }
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert))
            },
            apkInstaller = installer,
            ioDispatcher = Dispatchers.IO,
        )
        lifecycleController.checkForUpdates()
        lifecycleController.downloadUpdate()

        canLaunch = true
        val launchedBefore = installer.launchedFiles.size
        val installWhileLeaving = async { lifecycleController.installUpdate(canLaunch = { canLaunch }) }
        lifecycleStarted.await()
        canLaunch = false
        lifecycleGate.complete(Unit)
        installWhileLeaving.await()
        assertEquals("Installer must not launch after owner lifecycle became inactive", launchedBefore, installer.launchedFiles.size)

        // Stale-state guard: if state changes (e.g. up-to-date check) while verifying, installer must NOT launch.
        val staleVerifyCount = AtomicInteger(0)
        val staleStarted = CompletableDeferred<Unit>()
        val staleGate = CompletableDeferred<Unit>()
        val responses = ArrayDeque(
            listOf(
                ReleaseSourceResult.Found(release3),
                ReleaseSourceResult.Found(release(2L, "1.0.0")),
            ),
        )
        val staleController = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource { responses.removeFirst() },
            storage = UpdateStorage(tempFolder.newFolder("install-stale")),
            apkDownloader = object : ApkDownloader {
                override suspend fun download(
                    release: ReleaseInfo,
                    destination: File,
                    onProgress: (Long, Long) -> Unit,
                ): ApkDownloadResult {
                    destination.writeBytes(payload)
                    return ApkDownloadResult.Success(destination)
                }
            },
            apkVerifier = ApkVerifier(installedIdentity) {
                if (staleVerifyCount.incrementAndGet() >= 2) {
                    staleStarted.complete(Unit)
                    runBlocking { staleGate.await() }
                }
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert))
            },
            apkInstaller = installer,
            ioDispatcher = Dispatchers.IO,
        )
        staleController.checkForUpdates()
        staleController.downloadUpdate()

        val staleInstall = async { staleController.installUpdate(canLaunch = { true }) }
        staleStarted.await()
        staleController.checkForUpdates()
        assertEquals(UpdateUiState.UpToDate(installed), staleController.state)
        staleGate.complete(Unit)
        staleInstall.await()
        assertEquals("Installer must not launch for stale state", launchedBefore, installer.launchedFiles.size)
    }
}
