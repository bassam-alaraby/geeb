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
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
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
import dev.geeb.wallet.ui.theme.GeebTheme
import dev.geeb.wallet.ui.wallet.UpdatesScreen
import dev.geeb.wallet.ui.wallet.WalletScreen
import dev.geeb.wallet.ui.wallet.settingsUpdateStatusText
import dev.geeb.wallet.update.AppVersion
import dev.geeb.wallet.update.GitHubReleaseSource
import dev.geeb.wallet.update.HttpGetResponse
import dev.geeb.wallet.update.HttpTransport
import dev.geeb.wallet.update.ReleaseMetadataParser
import dev.geeb.wallet.update.UpdateController
import dev.geeb.wallet.update.UpdateUiState
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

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
                        hasUpdateIndicator = controller.state is UpdateUiState.UpdateAvailable,
                        onOpenUpdates = { isUpdatesOpen = true },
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
        composeRule.onAllNodesWithTag("settings_updates_indicator").assertCountEquals(0)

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
        composeRule.onNodeWithTag("settings_updates_indicator").assertIsDisplayed()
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
}
