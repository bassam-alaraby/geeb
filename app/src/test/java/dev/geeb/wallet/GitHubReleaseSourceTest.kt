package dev.geeb.wallet

import dev.geeb.wallet.update.GitHubReleaseSource
import dev.geeb.wallet.update.HttpGetResponse
import dev.geeb.wallet.update.HttpTransport
import dev.geeb.wallet.update.ReleaseMetadataParser
import dev.geeb.wallet.update.ReleaseSourceResult
import dev.geeb.wallet.update.UpdateFailureReason
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class GitHubReleaseSourceTest {

    private val sha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    private val apkUrl = "https://github.com/bassam-alaraby/geeb/releases/download/v1.0.0/geeb.apk"
    private val metadataUrl = "https://github.com/bassam-alaraby/geeb/releases/download/v1.0.0/geeb-update.json"
    private val releasesJson = """[
        {
            "tag_name": "v1.0.0",
            "draft": false,
            "prerelease": false,
            "assets": [
                {"name": "geeb.apk", "size": 1024, "browser_download_url": "$apkUrl"},
                {"name": "geeb-update.json", "size": 250, "browser_download_url": "$metadataUrl"}
            ]
        }
    ]"""
    private val metadataJson = """{
        "schemaVersion": 1,
        "packageName": "dev.geeb.wallet",
        "versionCode": 2,
        "versionName": "1.0.0",
        "downloadUrl": "$apkUrl",
        "sizeBytes": 1024,
        "sha256": "$sha256",
        "summary": "Check for updates in Settings."
    }"""

    private data class RecordedRequest(val url: String, val headers: Map<String, String>)

    @Test
    fun sendsOnlyFixedPublicHttpsRequestsWithoutCredentialsOrIdentifiersAndFollowsSafeRedirect() = runBlocking {
        val requests = mutableListOf<RecordedRequest>()
        val transport = HttpTransport { url, headers, _ ->
            requests += RecordedRequest(url, headers)
            when (url) {
                ReleaseMetadataParser.RELEASES_API_URL -> HttpGetResponse(
                    statusCode = 200,
                    headers = emptyMap(),
                    body = releasesJson,
                )
                metadataUrl -> HttpGetResponse(
                    statusCode = 302,
                    headers = mapOf("Location" to "https://objects.githubusercontent.com/geeb/v1.0.0/geeb-update.json"),
                    body = "",
                )
                "https://objects.githubusercontent.com/geeb/v1.0.0/geeb-update.json" -> HttpGetResponse(
                    statusCode = 200,
                    headers = emptyMap(),
                    body = metadataJson,
                )
                else -> error("Unexpected URL: $url")
            }
        }

        val result = GitHubReleaseSource(transport).fetchLatestStableRelease()
        assertTrue(result is ReleaseSourceResult.Found)
        val release = (result as ReleaseSourceResult.Found).release
        assertEquals(2L, release.versionCode)
        assertEquals("1.0.0", release.versionName)
        assertEquals("Check for updates in Settings.", release.summary)

        assertEquals(3, requests.size)
        for (req in requests) {
            assertTrue("Expected HTTPS URL: ${req.url}", req.url.startsWith("https://"))
            assertNull("Must not send Authorization", req.headers["Authorization"])
            assertNull("Must not send Cookie", req.headers["Cookie"])
            assertEquals("Geeb-Updater", req.headers["User-Agent"])
            assertEquals(setOf("Accept", "User-Agent"), req.headers.keys)
        }
        assertEquals(ReleaseMetadataParser.RELEASES_API_URL, requests[0].url)
    }

    @Test
    fun rejectsInsecureOrDisallowedRedirectTarget() = runBlocking {
        for (badLocation in listOf(
            "http://objects.githubusercontent.com/geeb-update.json",
            "https://evil.example/geeb-update.json",
        )) {
            val transport = HttpTransport { url, _, _ ->
                when (url) {
                    ReleaseMetadataParser.RELEASES_API_URL -> HttpGetResponse(200, emptyMap(), releasesJson)
                    metadataUrl -> HttpGetResponse(302, mapOf("Location" to badLocation), "")
                    else -> error("Must not follow disallowed redirect: $url")
                }
            }
            val result = GitHubReleaseSource(transport).fetchLatestStableRelease()
            assertEquals(
                ReleaseSourceResult.Failure(UpdateFailureReason.MALFORMED),
                result,
            )
        }
    }

    @Test
    fun mapsRateLimitOfflineAndHttpErrorsToActionableFailureReasons() = runBlocking {
        val rateLimited429 = GitHubReleaseSource { _, _, _ ->
            HttpGetResponse(429, emptyMap(), "")
        }
        assertEquals(
            ReleaseSourceResult.Failure(UpdateFailureReason.RATE_LIMITED),
            rateLimited429.fetchLatestStableRelease(),
        )

        val rateLimited403 = GitHubReleaseSource { _, _, _ ->
            HttpGetResponse(403, mapOf("x-ratelimit-remaining" to "0"), "")
        }
        assertEquals(
            ReleaseSourceResult.Failure(UpdateFailureReason.RATE_LIMITED),
            rateLimited403.fetchLatestStableRelease(),
        )

        val offline = GitHubReleaseSource { _, _, _ ->
            throw IOException("Network unreachable")
        }
        assertEquals(
            ReleaseSourceResult.Failure(UpdateFailureReason.OFFLINE),
            offline.fetchLatestStableRelease(),
        )

        val notFound = GitHubReleaseSource { _, _, _ ->
            HttpGetResponse(404, emptyMap(), "")
        }
        assertEquals(
            ReleaseSourceResult.Failure(UpdateFailureReason.INCOMPLETE),
            notFound.fetchLatestStableRelease(),
        )
    }
}
