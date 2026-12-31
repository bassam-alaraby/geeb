package dev.geeb.wallet

import dev.geeb.wallet.update.ApkArchiveInfo
import dev.geeb.wallet.update.ApkArchiveInspector
import dev.geeb.wallet.update.ApkDownloadResult
import dev.geeb.wallet.update.ApkDownloader
import dev.geeb.wallet.update.ApkInstaller
import dev.geeb.wallet.update.ApkVerifier
import dev.geeb.wallet.update.AppVersion
import dev.geeb.wallet.update.InstallLaunchResult
import dev.geeb.wallet.update.InstalledAppIdentity
import dev.geeb.wallet.update.ReleaseInfo
import dev.geeb.wallet.update.ReleaseSource
import dev.geeb.wallet.update.ReleaseSourceResult
import dev.geeb.wallet.update.UpdateController
import dev.geeb.wallet.update.UpdateFailureReason
import dev.geeb.wallet.update.UpdateStorage
import dev.geeb.wallet.update.UpdateUiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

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
}
