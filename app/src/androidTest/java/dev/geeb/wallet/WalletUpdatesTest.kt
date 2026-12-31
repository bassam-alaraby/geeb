package dev.geeb.wallet

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.geeb.wallet.data.RenameTagResult
import dev.geeb.wallet.demo.DemoCards
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardNetwork
import dev.geeb.wallet.security.RevealSessionController
import dev.geeb.wallet.ui.theme.GeebTheme
import dev.geeb.wallet.ui.wallet.UpdatesScreen
import dev.geeb.wallet.ui.wallet.WalletScreen
import dev.geeb.wallet.ui.wallet.settingsUpdateStatusText
import dev.geeb.wallet.update.ApkArchiveInfo
import dev.geeb.wallet.update.ApkDownloadResult
import dev.geeb.wallet.update.ApkDownloader
import dev.geeb.wallet.update.ApkInstaller
import dev.geeb.wallet.update.ApkVerifier
import dev.geeb.wallet.update.AppVersion
import dev.geeb.wallet.update.GitHubReleaseSource
import dev.geeb.wallet.update.HttpGetResponse
import dev.geeb.wallet.update.HttpTransport
import dev.geeb.wallet.update.InstallLaunchResult
import dev.geeb.wallet.update.InstalledAppIdentity
import dev.geeb.wallet.update.ReleaseInfo
import dev.geeb.wallet.update.ReleaseMetadataParser
import dev.geeb.wallet.update.UpdateController
import dev.geeb.wallet.update.UpdateFailureReason
import dev.geeb.wallet.update.UpdateNotificationStage
import dev.geeb.wallet.update.UpdateNotifier
import dev.geeb.wallet.update.UpdatePreferencesStore
import dev.geeb.wallet.update.UpdateScheduler
import dev.geeb.wallet.update.UpdateStorage
import dev.geeb.wallet.update.UpdateUiState
import dev.geeb.wallet.update.hasAvailableUpdate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.io.path.createTempDirectory

@RunWith(AndroidJUnit4::class)
class WalletUpdatesTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val installed = AppVersion(versionCode = 2L, versionName = "1.0.0")
    private val sha256 = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90"

    private fun releaseResponse(
        tag: String,
        versionCode: Long,
        versionName: String,
        sizeBytes: Long = 2_621_440L,
        summary: String? = null,
        includeMetadata: Boolean = true,
    ): Pair<String, String> {
        val apkUrl = "https://github.com/bassam-alaraby/geeb/releases/download/$tag/geeb.apk"
        val metaUrl = "https://github.com/bassam-alaraby/geeb/releases/download/$tag/geeb-update.json"
        val metaAsset = if (includeMetadata) {
            """,{"name":"geeb-update.json","size":300,"browser_download_url":"$metaUrl"}"""
        } else {
            ""
        }
        val releasesJson = """[{
            "tag_name":"$tag",
            "draft":false,
            "prerelease":false,
            "assets":[
                {"name":"geeb.apk","size":$sizeBytes,"browser_download_url":"$apkUrl"}
                $metaAsset
            ]
        }]"""
        val summaryField = if (summary != null) ""","summary":"$summary"""" else ""
        val metadataJson = """{
            "schemaVersion":1,
            "packageName":"dev.geeb.wallet",
            "versionCode":$versionCode,
            "versionName":"$versionName",
            "downloadUrl":"$apkUrl",
            "sizeBytes":$sizeBytes,
            "sha256":"$sha256"
            $summaryField
        }"""
        return releasesJson to metadataJson
    }

    @Test
    fun installedNotesAreReadableOfflineAndSeparateFromAvailableReleaseNotes() {
        val state = mutableStateOf<UpdateUiState>(UpdateUiState.Idle)
        val version = AppVersion(versionCode = 3L, versionName = "1.0.1")
        composeRule.setContent {
            GeebTheme {
                UpdatesScreen(
                    installedVersion = version,
                    updateState = state.value,
                    onCheckForUpdates = { error("Reading installed notes must not check for updates") },
                    onClose = {},
                )
            }
        }
        val toggle = composeRule.onNodeWithTag("updates_installed_whats_new_toggle")
        val body = composeRule.onNodeWithTag("updates_installed_whats_new_body")
        composeRule.onNodeWithText("What's new in 1.0.1").assertIsDisplayed()
        body.assertDoesNotExist()
        toggle.performClick()
        body.performScrollTo().assertIsDisplayed()
        composeRule.runOnIdle { state.value = UpdateUiState.Failed(UpdateFailureReason.OFFLINE) }
        body.assertExists()
        composeRule.runOnIdle { state.value = UpdateUiState.UpToDate(version) }
        body.assertExists()
        composeRule.runOnIdle {
            state.value = UpdateUiState.UpdateAvailable(
                ReleaseInfo(4L, "1.1.0", "v1.1.0", "https://example.com/geeb.apk", 1024L, sha256, "Next release"),
            )
        }
        composeRule.onNodeWithText("Next release").assertDoesNotExist()
        composeRule.onNodeWithTag("updates_whats_new_toggle").performScrollTo().performClick()
        composeRule.onNodeWithText("Next release").assertIsDisplayed()
        toggle.performScrollTo().performClick()
        body.assertDoesNotExist()
        composeRule.onNodeWithText("Next release").assertExists()
    }

    @Test
    fun checksStableReleasesFromSettingsWithoutLeakingWalletDataAndHandlesFailuresAndSummary() {
        val requests = mutableListOf<Pair<String, Map<String, String>>>()
        var currentStep = 0
        val transport = HttpTransport { url, headers, _ ->
            requests += url to headers
            when (currentStep) {
                0 -> throw IOException("Airplane mode")
                1 -> HttpGetResponse(429, emptyMap(), "")
                2 -> {
                    val (releases, _) = releaseResponse("v1.1.0", 3L, "1.1.0", includeMetadata = false)
                    HttpGetResponse(200, emptyMap(), releases)
                }
                3 -> HttpGetResponse(200, emptyMap(), "{broken")
                4 -> {
                    val (releases, meta) = releaseResponse("v0.1.0", 1L, "0.1.0")
                    if (url == ReleaseMetadataParser.RELEASES_API_URL) {
                        HttpGetResponse(200, emptyMap(), releases)
                    } else {
                        HttpGetResponse(200, emptyMap(), meta)
                    }
                }
                5 -> {
                    val (releases, meta) = releaseResponse("v1.0.0", 2L, "1.0.0")
                    if (url == ReleaseMetadataParser.RELEASES_API_URL) {
                        HttpGetResponse(200, emptyMap(), releases)
                    } else {
                        HttpGetResponse(200, emptyMap(), meta)
                    }
                }
                6 -> {
                    val (releases, meta) = releaseResponse(
                        tag = "v1.1.0",
                        versionCode = 3L,
                        versionName = "1.1.0",
                        summary = "Smoother card flips and simpler Settings.",
                    )
                    if (url == ReleaseMetadataParser.RELEASES_API_URL) {
                        HttpGetResponse(200, emptyMap(), releases)
                    } else {
                        HttpGetResponse(200, emptyMap(), meta)
                    }
                }
                else -> {
                    val (releases, meta) = releaseResponse(
                        tag = "v1.2.0",
                        versionCode = 4L,
                        versionName = "1.2.0",
                        summary = null,
                    )
                    if (url == ReleaseMetadataParser.RELEASES_API_URL) {
                        HttpGetResponse(200, emptyMap(), releases)
                    } else {
                        HttpGetResponse(200, emptyMap(), meta)
                    }
                }
            }
        }
        val controller = UpdateController(
            installedVersion = installed,
            releaseSource = GitHubReleaseSource(transport),
        )
        val cards = listOf(
            CardFront("u1", "Fictitious Travel", CardNetwork.VISA, 0xFF1E3A5FL, cardholderName = "Nadia Mansour"),
        )

        composeRule.setContent {
            val scope = rememberCoroutineScope()
            var isUpdatesOpen by remember { mutableStateOf(false) }
            GeebTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    WalletScreen(
                        ownerCards = cards,
                        demoCards = DemoCards.entries,
                        onRenameTag = { _, _ -> RenameTagResult.NotFound },
                        onDeleteTag = { false },
                        installedVersion = controller.installedVersion.versionName,
                        updateStatus = settingsUpdateStatusText(controller.state),
                        hasUpdateIndicator = controller.state.hasAvailableUpdate,
                        onOpenUpdates = { isUpdatesOpen = true },
                        modifier = if (isUpdatesOpen) Modifier.clearAndSetSemantics {} else Modifier,
                    )
                    if (isUpdatesOpen) {
                        UpdatesScreen(
                            installedVersion = controller.installedVersion,
                            updateState = controller.state,
                            onCheckForUpdates = {
                                scope.launch { controller.checkForUpdates() }
                            },
                            onClose = { isUpdatesOpen = false },
                        )
                    }
                }
            }
        }

        // Open Settings -> Updates; verify installed version and never claims Up to date initially.
        composeRule.onNodeWithTag("settings_button").performClick()
        composeRule.onNodeWithTag("settings_updates_row").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("v1.0.0").assertIsDisplayed()
        composeRule.onNodeWithText("Up to date").assertDoesNotExist()
        composeRule.onAllNodesWithTag("settings_updates_indicator", useUnmergedTree = true).assertCountEquals(0)

        composeRule.onNodeWithTag("settings_updates_row").performClick()
        composeRule.onNodeWithTag("updates_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("updates_app_icon").assertIsDisplayed()
        composeRule.onNodeWithText("Installed version 1.0.0").assertIsDisplayed()
        composeRule.onNodeWithText("Not checked yet").assertIsDisplayed()
        composeRule.onNodeWithTag("updates_check_button").assertIsDisplayed()

        // Step 0: Offline -> Retry shown, back to wallet still works.
        composeRule.onNodeWithTag("updates_check_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Could not reach GitHub. Check your connection and try again.").assertIsDisplayed()
        composeRule.onNodeWithTag("updates_retry_button").assertIsDisplayed()
        composeRule.onNodeWithTag("updates_back").performClick()
        Espresso.pressBack()
        composeRule.onNodeWithTag("card_front_u1").assertIsDisplayed()

        // Re-open Updates for remaining controlled responses.
        composeRule.onNodeWithTag("settings_button").performClick()
        composeRule.onNodeWithTag("settings_updates_row").performScrollTo().performClick()

        // Step 1: Rate limited.
        currentStep = 1
        composeRule.onNodeWithTag("updates_retry_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("GitHub rate limit reached. Try again later.").assertIsDisplayed()

        // Step 2: Incomplete (missing metadata asset).
        currentStep = 2
        composeRule.onNodeWithTag("updates_retry_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("No complete stable release is available right now.").assertIsDisplayed()

        // Step 3: Malformed JSON.
        currentStep = 3
        composeRule.onNodeWithTag("updates_retry_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Update metadata was invalid. Try again later.").assertIsDisplayed()

        // Step 4: Older release never offers a downgrade.
        currentStep = 4
        composeRule.onNodeWithTag("updates_retry_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Up to date").assertIsDisplayed()
        composeRule.onAllNodesWithTag("updates_available_card").assertCountEquals(0)

        // Step 5: Current release shows Up to date.
        currentStep = 5
        composeRule.onNodeWithTag("updates_check_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Up to date").assertIsDisplayed()

        // Step 6: Newer release with summary shows version, size, and collapsed What's new.
        currentStep = 6
        composeRule.onNodeWithTag("updates_check_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Version 1.1.0").assertIsDisplayed()
        composeRule.onNodeWithText("Download size: 2.5 MB").assertIsDisplayed()
        val stateDesc = composeRule.onNodeWithTag("updates_whats_new_toggle")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.StateDescription)
        assertEquals("Collapsed", stateDesc)
        composeRule.onAllNodesWithTag("updates_whats_new_body").assertCountEquals(0)

        composeRule.onNodeWithTag("updates_whats_new_toggle").performClick()
        composeRule.onNodeWithText("Smoother card flips and simpler Settings.").assertIsDisplayed()

        // Settings root shows availability dot and label.
        composeRule.onNodeWithTag("updates_back").performClick()
        composeRule.onNodeWithTag("settings_updates_row").performScrollTo()
        composeRule.onNodeWithTag("settings_updates_indicator", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("v1.1.0 available").assertIsDisplayed()

        // Step 7: Newer release without summary omits What's new.
        composeRule.onNodeWithTag("settings_updates_row").performScrollTo().performClick()
        currentStep = 7
        composeRule.onNodeWithTag("updates_check_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Version 1.2.0").assertIsDisplayed()
        composeRule.onAllNodesWithTag("updates_whats_new_toggle").assertCountEquals(0)

        // Verify outgoing requests contain no wallet data, credentials, or identifiers.
        assertTrue(requests.isNotEmpty())
        for ((url, headers) in requests) {
            assertTrue("Expected HTTPS URL: $url", url.startsWith("https://"))
            assertFalse("URL must not contain wallet label: $url", url.contains("Fictitious"))
            assertFalse("URL must not contain cardholder: $url", url.contains("Nadia"))
            assertNull("Must not send Authorization", headers["Authorization"])
            assertNull("Must not send Cookie", headers["Cookie"])
            assertEquals("Geeb-Updater", headers["User-Agent"])
        }
    }

    @Test
    fun downloadsVerifiesRejectsInvalidAndInstallsOnlyAfterOwnerAction() {
        val tempRoot = createTempDirectory("geeb-update-ui-test").toFile()
        try {
            val payload = "verified-geeb-release-apk".toByteArray()
            val expectedDigest = MessageDigest.getInstance("SHA-256")
                .digest(payload)
                .joinToString("") { "%02x".format(it) }
            val installedCert = "aa".repeat(32)
            val wrongCert = "bb".repeat(32)
            val installedIdentity = InstalledAppIdentity(
                packageName = "dev.geeb.wallet",
                versionCode = 2L,
                versionName = "1.0.0",
                signingCertSha256s = setOf(installedCert),
            )
            val apkUrl = "https://github.com/bassam-alaraby/geeb/releases/download/v1.1.0/geeb.apk"
            val metaUrl = "https://github.com/bassam-alaraby/geeb/releases/download/v1.1.0/geeb-update.json"
            val releasesJson = """[{
                "tag_name":"v1.1.0",
                "draft":false,
                "prerelease":false,
                "assets":[
                    {"name":"geeb.apk","size":${payload.size},"browser_download_url":"$apkUrl"},
                    {"name":"geeb-update.json","size":300,"browser_download_url":"$metaUrl"}
                ]
            }]"""
            val metadataJson = """{
                "schemaVersion":1,
                "packageName":"dev.geeb.wallet",
                "versionCode":3,
                "versionName":"1.1.0",
                "downloadUrl":"$apkUrl",
                "sizeBytes":${payload.size},
                "sha256":"$expectedDigest"
            }"""
            val transport = HttpTransport { url, _, _ ->
                if (url == ReleaseMetadataParser.RELEASES_API_URL) {
                    HttpGetResponse(200, emptyMap(), releasesJson)
                } else {
                    HttpGetResponse(200, emptyMap(), metadataJson)
                }
            }

            var downloadMode = 0 // 0=interrupted, 1=signer mismatch, 2=valid gated
            val progressGate = CompletableDeferred<Unit>()
            var archiveCert = wrongCert
            var canInstall = false
            var settingsOpens = 0
            val launchedFiles = mutableListOf<File>()
            val storage = UpdateStorage(tempRoot)

            val controller = UpdateController(
                installedVersion = installed,
                releaseSource = GitHubReleaseSource(transport),
                storage = storage,
                apkDownloader = object : ApkDownloader {
                    override suspend fun download(
                        release: ReleaseInfo,
                        destination: File,
                        onProgress: (Long, Long) -> Unit,
                    ): ApkDownloadResult = when (downloadMode) {
                        0 -> ApkDownloadResult.Failure(UpdateFailureReason.DOWNLOAD_INTERRUPTED)
                        1 -> {
                            destination.writeBytes(payload)
                            ApkDownloadResult.Success(destination)
                        }
                        else -> {
                            onProgress(payload.size / 2L, payload.size.toLong())
                            progressGate.await()
                            destination.writeBytes(payload)
                            onProgress(payload.size.toLong(), payload.size.toLong())
                            ApkDownloadResult.Success(destination)
                        }
                    }
                },
                apkVerifier = ApkVerifier(installedIdentity) {
                    ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(archiveCert))
                },
                apkInstaller = object : ApkInstaller {
                    override fun canRequestPackageInstalls(): Boolean = canInstall
                    override fun openInstallPermissionSettings(): Boolean {
                        settingsOpens++
                        return true
                    }
                    override fun launchInstaller(stagedApk: File): InstallLaunchResult {
                        launchedFiles += stagedApk
                        return InstallLaunchResult.LAUNCHED
                    }
                },
            )

            composeRule.setContent {
                val scope = rememberCoroutineScope()
                GeebTheme {
                    UpdatesScreen(
                        installedVersion = controller.installedVersion,
                        updateState = controller.state,
                        onCheckForUpdates = { scope.launch { controller.checkForUpdates() } },
                        onDownloadUpdate = { scope.launch { controller.downloadUpdate() } },
                        onInstallUpdate = { scope.launch { controller.installUpdate() } },
                        onAllowInstallSource = { controller.openInstallPermissionSettings() },
                        onClose = {},
                    )
                }
            }

            composeRule.onNodeWithTag("updates_check_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("updates_download_button").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Download was interrupted. Try again.").assertIsDisplayed()
            composeRule.onNodeWithTag("updates_retry_download_button").assertIsDisplayed()
            assertTrue(launchedFiles.isEmpty())

            // Signer mismatch is rejected and never reaches installer.
            downloadMode = 1
            composeRule.onNodeWithTag("updates_retry_download_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Downloaded file signature does not match this app and was removed.").assertIsDisplayed()
            assertTrue(storage.partialDir.listFiles().orEmpty().isEmpty())
            assertTrue(storage.stagedDir.listFiles().orEmpty().isEmpty())
            assertTrue(launchedFiles.isEmpty())

            // Valid download shows progress and waits for owner action to install.
            downloadMode = 2
            archiveCert = installedCert
            composeRule.onNodeWithTag("updates_retry_download_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("updates_download_progress").assertIsDisplayed()
            progressGate.complete(Unit)
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Ready to install").assertIsDisplayed()
            composeRule.onNodeWithTag("updates_install_button").assertIsDisplayed()
            assertTrue(launchedFiles.isEmpty())

            // Permission missing guides owner to settings.
            composeRule.onNodeWithTag("updates_install_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("updates_permission_button").assertIsDisplayed().performClick()
            assertEquals(1, settingsOpens)
            assertTrue(launchedFiles.isEmpty())

            // Grant permission, return, tap Install update, cancel, and verify retry stays ready.
            canInstall = true
            composeRule.runOnIdle { controller.onPermissionSettingsReturned() }
            composeRule.waitForIdle()
            assertTrue(launchedFiles.isEmpty())
            composeRule.onNodeWithTag("updates_install_button").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { launchedFiles.isNotEmpty() }
            assertEquals(1, launchedFiles.size)
            assertEquals(storage.stagedDir, launchedFiles.first().parentFile)

            composeRule.runOnIdle { controller.onInstallerReturned(cancelled = true) }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Installation was cancelled. You can install when ready.").assertIsDisplayed()
            composeRule.onNodeWithTag("updates_install_button").assertIsDisplayed()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun controlsAutoChecksWifiPreferenceRestorationAndFirstVisitNotificationRationale() {
        val tempRoot = createTempDirectory("geeb-auto-ui-test").toFile()
        try {
            val prefsStore = UpdatePreferencesStore(tempRoot)
            val scheduler = object : UpdateScheduler {
                override fun schedulePeriodicChecks() {}
                override fun cancelPeriodicChecks() {}
                override fun enqueueAutoDownload(versionCode: Long) {}
                override fun cancelAutoDownload() {}
                override fun cancelAllAutomaticWork() {}
            }
            val notifier = object : UpdateNotifier {
                override fun showUpdateNotification(release: ReleaseInfo, stage: UpdateNotificationStage) {}
                override fun clearUpdateNotification() {}
            }
            val controller = UpdateController(
                installedVersion = installed,
                releaseSource = {
                    val (releases, meta) = releaseResponse("v1.1.0", 3L, "1.1.0")
                    GitHubReleaseSource(
                        HttpTransport { url, _, _ ->
                            if (url == ReleaseMetadataParser.RELEASES_API_URL) {
                                HttpGetResponse(200, emptyMap(), releases)
                            } else {
                                HttpGetResponse(200, emptyMap(), meta)
                            }
                        },
                    ).fetchLatestStableRelease()
                },
                preferencesStore = prefsStore,
                scheduler = scheduler,
                notifier = notifier,
            )

            var permissionRequested = false
            composeRule.setContent {
                val scope = rememberCoroutineScope()
                var showRationale by remember { mutableStateOf(true) }
                GeebTheme {
                    UpdatesScreen(
                        installedVersion = controller.installedVersion,
                        updateState = controller.state,
                        onCheckForUpdates = { scope.launch { controller.checkForUpdates() } },
                        autoCheckEnabled = controller.preferences.autoCheckEnabled,
                        autoDownloadOnWifiEnabled = controller.preferences.autoDownloadOnWifiEnabled,
                        onAutoCheckEnabledChange = { controller.setAutoCheckEnabled(it) },
                        onAutoDownloadOnWifiEnabledChange = { controller.setAutoDownloadOnWifiEnabled(it) },
                        showNotificationRationale = showRationale,
                        onAllowNotifications = {
                            controller.markNotificationPermissionPromptShown()
                            permissionRequested = true
                            showRationale = false
                        },
                        onDismissNotificationRationale = {
                            controller.markNotificationPermissionPromptShown()
                            showRationale = false
                        },
                        onClose = {},
                    )
                }
            }

            // First-visit rationale dialog explains notifications inside UpdatesScreen.
            composeRule.onNodeWithTag("updates_notification_rationale_dialog").assertIsDisplayed()
            composeRule.onNodeWithTag("updates_notification_not_now").performClick()
            composeRule.onAllNodesWithTag("updates_notification_rationale_dialog").assertCountEquals(0)
            assertTrue(controller.preferences.notificationPermissionPromptShown)
            assertFalse(permissionRequested)

            // Defaults: Automatic checks ON, Auto-download on Wi-Fi OFF.
            composeRule.onNodeWithTag("updates_auto_check_toggle").performScrollTo().assertIsOn().assertIsEnabled()
            composeRule.onNodeWithTag("updates_auto_wifi_toggle").performScrollTo().assertIsOff().assertIsEnabled()

            // Enable Wi-Fi auto-download, then disable automatic checks -> Wi-Fi toggle disabled & remembered.
            composeRule.onNodeWithTag("updates_auto_wifi_toggle").performClick()
            composeRule.onNodeWithTag("updates_auto_wifi_toggle").assertIsOn()
            composeRule.onNodeWithTag("updates_auto_check_toggle").performClick()
            composeRule.onNodeWithTag("updates_auto_check_toggle").assertIsOff()
            composeRule.onNodeWithTag("updates_auto_wifi_toggle").assertIsNotEnabled().assertIsOff()
            composeRule.onNodeWithText("Saved while automatic checks are off").assertIsDisplayed()
            assertTrue(prefsStore.load().autoDownloadOnWifiEnabled)
            assertFalse(prefsStore.load().autoCheckEnabled)

            // Manual check still works while automatic checks are off.
            composeRule.onNodeWithTag("updates_check_button").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Version 1.1.0").assertIsDisplayed()

            // Re-enabling automatic checks restores the remembered Wi-Fi toggle state.
            composeRule.onNodeWithTag("updates_auto_check_toggle").performScrollTo().performClick()
            composeRule.onNodeWithTag("updates_auto_check_toggle").assertIsOn()
            composeRule.onNodeWithTag("updates_auto_wifi_toggle").performScrollTo().assertIsEnabled().assertIsOn()
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun notificationNavigationResetsCenteredInspectionSoFlipCardWorksOnReturn() {
        val revealController = RevealSessionController()
        val cards = listOf(
            CardFront("u1", "Fictitious Travel", CardNetwork.VISA, 0xFF1E3A5FL, cardholderName = "Nadia Mansour"),
        )
        val flipGenerations = mutableListOf<Long?>()
        var isUpdatesOpen by mutableStateOf(false)

        composeRule.setContent {
            GeebTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    WalletScreen(
                        ownerCards = cards,
                        demoCards = DemoCards.entries,
                        revealController = revealController,
                        onRequestFlipCard = { card ->
                            flipGenerations += revealController.beginAuthentication(card.id)
                        },
                        onRenameTag = { _, _ -> RenameTagResult.NotFound },
                        onDeleteTag = { false },
                        onOpenUpdates = { isUpdatesOpen = true },
                    )
                    if (isUpdatesOpen) {
                        UpdatesScreen(
                            installedVersion = installed,
                            updateState = dev.geeb.wallet.update.UpdateUiState.Idle,
                            onCheckForUpdates = {},
                            onClose = { isUpdatesOpen = false },
                        )
                    }
                }
            }
        }

        // Open card into centered inspection, then simulate notification deep-link into Updates.
        composeRule.onNodeWithTag("card_front_u1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed()

        composeRule.runOnIdle {
            revealController.closeCard()
            isUpdatesOpen = true
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("updates_screen").assertIsDisplayed()

        // Returning from Updates must not leave a stale centered card whose Flip action is rejected.
        composeRule.onNodeWithTag("updates_back").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("flip_card_button").assertCountEquals(0)

        // Re-opening the card allows Flip Card authentication cleanly.
        composeRule.onNodeWithTag("card_front_u1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("flip_card_button").assertIsDisplayed().performClick()
        assertEquals(1, flipGenerations.size)
        assertTrue("Flip Card authentication generation must be non-null", flipGenerations.single() != null)
    }
}
