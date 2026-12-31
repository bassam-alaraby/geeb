package dev.geeb.wallet

import dev.geeb.wallet.update.DownloadAbortSignal
import dev.geeb.wallet.update.GitHubReleaseSource
import dev.geeb.wallet.update.HttpGetResponse
import dev.geeb.wallet.update.HttpTransport
import dev.geeb.wallet.update.ReleaseMetadataParser
import dev.geeb.wallet.update.ReleaseSourceResult
import dev.geeb.wallet.update.UpdateFailureReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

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

    @Test
    fun abortingDuringFirstResponsePreventsSecondMetadataRequest() = runBlocking {
        val requests = mutableListOf<String>()
        val abortSignal = DownloadAbortSignal()
        val transport = object : HttpTransport {
            override fun get(url: String, headers: Map<String, String>, maxBytes: Int): HttpGetResponse =
                error("Expected abort-aware transport overload")

            override fun get(
                url: String,
                headers: Map<String, String>,
                maxBytes: Int,
                abortSignal: DownloadAbortSignal?,
            ): HttpGetResponse {
                requests += url
                // Simulate owner disabling automatic checks while the first response arrives.
                abortSignal?.abort()
                return HttpGetResponse(200, emptyMap(), releasesJson)
            }
        }

        var cancelled = false
        try {
            GitHubReleaseSource(transport).fetchLatestStableRelease(abortSignal)
        } catch (_: CancellationException) {
            cancelled = true
        }

        assertTrue("Expected CancellationException after opt-out abort", cancelled)
        assertEquals(listOf(ReleaseMetadataParser.RELEASES_API_URL), requests)
    }

    @Test
    fun abortingDuringRedirectPreventsFollowingRedirectAndPropagatesAbort() = runBlocking {
        val requests = mutableListOf<String>()
        val abortSignal = DownloadAbortSignal()
        val disconnectCalls = AtomicInteger(0)
        val transport = object : HttpTransport {
            override fun get(url: String, headers: Map<String, String>, maxBytes: Int): HttpGetResponse =
                error("Expected abort-aware transport overload")

            override fun get(
                url: String,
                headers: Map<String, String>,
                maxBytes: Int,
                abortSignal: DownloadAbortSignal?,
            ): HttpGetResponse {
                requests += url
                abortSignal?.registerClosable { disconnectCalls.incrementAndGet() }
                if (url == ReleaseMetadataParser.RELEASES_API_URL) {
                    abortSignal?.abort()
                    return HttpGetResponse(
                        statusCode = 302,
                        headers = mapOf("Location" to "https://api.github.com/repositories/1/releases"),
                        body = "",
                    )
                }
                error("Must not follow redirect after abort: $url")
            }
        }

        var cancelled = false
        try {
            GitHubReleaseSource(transport).fetchLatestStableRelease(abortSignal)
        } catch (_: CancellationException) {
            cancelled = true
        }

        assertTrue("Expected CancellationException when aborted on redirect", cancelled)
        assertEquals(listOf(ReleaseMetadataParser.RELEASES_API_URL), requests)
        assertEquals(1, disconnectCalls.get())
    }

    @Test
    fun preAbortedSignalMakesZeroHttpRequests() = runBlocking {
        var calls = 0
        val abortSignal = DownloadAbortSignal().apply { abort() }
        val transport = HttpTransport { _, _, _ ->
            calls++
            HttpGetResponse(200, emptyMap(), releasesJson)
        }

        var cancelled = false
        try {
            GitHubReleaseSource(transport).fetchLatestStableRelease(abortSignal)
        } catch (_: CancellationException) {
            cancelled = true
        }

        assertTrue("Expected CancellationException when already aborted", cancelled)
        assertEquals(0, calls)
    }
}
