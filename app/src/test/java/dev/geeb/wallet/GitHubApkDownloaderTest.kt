package dev.geeb.wallet

import dev.geeb.wallet.update.ApkDownloadResult
import dev.geeb.wallet.update.DownloadAbortSignal
import dev.geeb.wallet.update.GitHubApkDownloader
import dev.geeb.wallet.update.HttpStreamResponse
import dev.geeb.wallet.update.HttpStreamTransport
import dev.geeb.wallet.update.ReleaseInfo
import dev.geeb.wallet.update.StorageSpaceChecker
import dev.geeb.wallet.update.UpdateFailureReason
import dev.geeb.wallet.update.WifiNetworkSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

class GitHubApkDownloaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun release(
        payload: ByteArray,
        url: String = "https://github.com/bassam-alaraby/geeb/releases/download/v1.1.0/geeb.apk",
        sizeBytes: Long = payload.size.toLong(),
    ) = ReleaseInfo(
        versionCode = 3L,
        versionName = "1.1.0",
        tagName = "v1.1.0",
        downloadUrl = url,
        sizeBytes = sizeBytes,
        sha256 = sha256(payload),
    )

    @Test
    fun downloadsOverAllowedHttpsRedirectsWithoutCredentialsOrIdentifiersAndReportsProgress() = runBlocking {
        val payload = ByteArray(10_000) { (it % 127).toByte() }
        val target = tempFolder.newFile("part.apk")
        val requests = mutableListOf<Pair<String, Map<String, String>>>()
        val progress = mutableListOf<Pair<Long, Long>>()
        val release = release(payload)
        val redirectUrl = "https://objects.githubusercontent.com/geeb/v1.1.0/geeb.apk"

        val downloader = GitHubApkDownloader(
            transport = HttpStreamTransport { url, headers ->
                requests += url to headers
                when (url) {
                    release.downloadUrl -> HttpStreamResponse(
                        statusCode = 302,
                        headers = mapOf("Location" to redirectUrl),
                        contentLength = 0L,
                        stream = null,
                    )
                    redirectUrl -> HttpStreamResponse(
                        statusCode = 200,
                        headers = emptyMap(),
                        contentLength = payload.size.toLong(),
                        stream = ByteArrayInputStream(payload),
                    )
                    else -> error("Unexpected URL: $url")
                }
            },
            availableSpaceBytes = StorageSpaceChecker { 50_000_000L },
        )

        val result = downloader.download(release, target) { downloaded, total ->
            progress += downloaded to total
        }

        assertEquals(ApkDownloadResult.Success(target), result)
        assertTrue(target.readBytes().contentEquals(payload))
        assertTrue(progress.isNotEmpty())
        assertEquals(payload.size.toLong() to payload.size.toLong(), progress.last())
        assertEquals(2, requests.size)
        for ((url, headers) in requests) {
            assertTrue(url.startsWith("https://"))
            assertNull(headers["Authorization"])
            assertNull(headers["Cookie"])
            assertEquals("Geeb-Updater", headers["User-Agent"])
            assertEquals(setOf("Accept", "User-Agent"), headers.keys)
        }
    }

    @Test
    fun rejectsDisallowedUrlAndRedirectTargets() = runBlocking {
        val payload = "abc".toByteArray()
        val target = tempFolder.newFile("bad.apk")
        val badUrlRelease = release(payload, url = "https://evil.example/geeb.apk")
        var called = false
        val downloader1 = GitHubApkDownloader(
            transport = HttpStreamTransport { _, _ ->
                called = true
                error("Should not connect")
            },
            availableSpaceBytes = StorageSpaceChecker { 10_000_000L },
        )
        assertEquals(
            ApkDownloadResult.Failure(UpdateFailureReason.MALFORMED),
            downloader1.download(badUrlRelease, target) { _, _ -> },
        )
        assertFalse(called)
        assertFalse(target.exists())

        val validRelease = release(payload)
        val downloader2 = GitHubApkDownloader(
            transport = HttpStreamTransport { _, _ ->
                HttpStreamResponse(302, mapOf("Location" to "http://objects.githubusercontent.com/geeb.apk"), 0L, null)
            },
            availableSpaceBytes = StorageSpaceChecker { 10_000_000L },
        )
        assertEquals(
            ApkDownloadResult.Failure(UpdateFailureReason.MALFORMED),
            downloader2.download(validRelease, target) { _, _ -> },
        )
        assertFalse(target.exists())
    }

    @Test
    fun failsFastOnInsufficientStorageAndRemovesPartialOnInterruptedTransfer() = runBlocking {
        val payload = "0123456789".repeat(100).toByteArray()
        val target = tempFolder.newFile("space.apk")
        var transportCalled = false
        val noSpaceDownloader = GitHubApkDownloader(
            transport = HttpStreamTransport { _, _ ->
                transportCalled = true
                error("Must not connect when storage is insufficient")
            },
            availableSpaceBytes = StorageSpaceChecker { 100L },
        )
        assertEquals(
            ApkDownloadResult.Failure(UpdateFailureReason.INSUFFICIENT_STORAGE),
            noSpaceDownloader.download(release(payload), target) { _, _ -> },
        )
        assertFalse(transportCalled)
        assertFalse(target.exists())

        val interruptedStream = object : InputStream() {
            var count = 0
            override fun read(): Int {
                count++
                if (count > 10) throw IOException("Connection reset")
                return 'x'.code
            }
        }
        val interruptedDownloader = GitHubApkDownloader(
            transport = HttpStreamTransport { _, _ ->
                HttpStreamResponse(200, emptyMap(), payload.size.toLong(), interruptedStream)
            },
            availableSpaceBytes = StorageSpaceChecker { 50_000_000L },
        )
        val interruptedTarget = tempFolder.newFile("interrupted.apk")
        assertEquals(
            ApkDownloadResult.Failure(UpdateFailureReason.DOWNLOAD_INTERRUPTED),
            interruptedDownloader.download(release(payload), interruptedTarget) { _, _ -> },
        )
        assertFalse(interruptedTarget.exists())
    }

    @Test
    fun rejectsTruncatedAndOversizedStreamsAndCleansUpTempFile() = runBlocking {
        val expectedPayload = ByteArray(100) { 1 }
        val release = release(expectedPayload)

        val truncatedTarget = tempFolder.newFile("trunc.apk")
        val truncatedDownloader = GitHubApkDownloader(
            transport = HttpStreamTransport { _, _ ->
                HttpStreamResponse(200, emptyMap(), 50L, ByteArrayInputStream(ByteArray(50)))
            },
            availableSpaceBytes = StorageSpaceChecker { 50_000_000L },
        )
        assertEquals(
            ApkDownloadResult.Failure(UpdateFailureReason.VERIFICATION_SIZE_MISMATCH),
            truncatedDownloader.download(release, truncatedTarget) { _, _ -> },
        )
        assertFalse(truncatedTarget.exists())

        val oversizedTarget = tempFolder.newFile("over.apk")
        val oversizedDownloader = GitHubApkDownloader(
            transport = HttpStreamTransport { _, _ ->
                HttpStreamResponse(200, emptyMap(), -1L, ByteArrayInputStream(ByteArray(150)))
            },
            availableSpaceBytes = StorageSpaceChecker { 50_000_000L },
        )
        assertEquals(
            ApkDownloadResult.Failure(UpdateFailureReason.VERIFICATION_SIZE_MISMATCH),
            oversizedDownloader.download(release, oversizedTarget) { _, _ -> },
        )
        assertFalse(oversizedTarget.exists())
    }

    @Test
    fun mapsDiskFullIoExceptionToInsufficientStorage() = runBlocking {
        val payload = "data".toByteArray()
        val target = tempFolder.newFile("enospc.apk")
        val stream = object : InputStream() {
            override fun read(): Int = throw IOException("write failed: ENOSPC (No space left on device)")
        }
        val downloader = GitHubApkDownloader(
            transport = HttpStreamTransport { _, _ ->
                HttpStreamResponse(200, emptyMap(), payload.size.toLong(), stream)
            },
            availableSpaceBytes = StorageSpaceChecker { 50_000_000L },
        )
        assertEquals(
            ApkDownloadResult.Failure(UpdateFailureReason.INSUFFICIENT_STORAGE),
            downloader.download(release(payload), target) { _, _ -> },
        )
        assertFalse(target.exists())
    }

    @Test
    fun bindsWifiSessionAcrossRedirectsAndAbortsImmediatelyOnWifiLossWithoutFallback() = runBlocking {
        val payload = ByteArray(16_384) { 7 }
        val target = tempFolder.newFile("wifi.apk")
        val redirectUrl = "https://objects.githubusercontent.com/geeb/v1.1.0/geeb.apk"
        val wifiValid = AtomicBoolean(true)
        val closedCount = AtomicInteger(0)
        val seenSessions = mutableListOf<WifiNetworkSession?>()
        val abortSignal = DownloadAbortSignal()
        val wifiSession = WifiNetworkSession(
            id = "wifi-1",
            isValid = { wifiValid.get() },
        )
        val stream = object : InputStream() {
            private var returned = 0
            override fun read(): Int {
                returned++
                if (returned == 1) return 7
                // Simulate Wi-Fi dropping mid-transfer.
                wifiValid.set(false)
                abortSignal.abort()
                throw IOException("Socket closed after Wi-Fi loss")
            }
        }
        val downloader = GitHubApkDownloader(
            transport = object : HttpStreamTransport {
                override fun openStream(url: String, headers: Map<String, String>): HttpStreamResponse =
                    error("Must pass wifiSession for bound Wi-Fi downloads")

                override fun openStream(
                    url: String,
                    headers: Map<String, String>,
                    wifiSession: WifiNetworkSession?,
                ): HttpStreamResponse {
                    seenSessions += wifiSession
                    return if (url != redirectUrl) {
                        HttpStreamResponse(302, mapOf("Location" to redirectUrl), 0L, null)
                    } else {
                        HttpStreamResponse(
                            statusCode = 200,
                            headers = emptyMap(),
                            contentLength = payload.size.toLong(),
                            stream = stream,
                            close = { closedCount.incrementAndGet() },
                        )
                    }
                }
            },
            availableSpaceBytes = StorageSpaceChecker { 50_000_000L },
        )

        var cancelled = false
        try {
            downloader.download(release(payload), target, wifiSession, abortSignal) { _, _ -> }
        } catch (_: CancellationException) {
            cancelled = true
        }

        assertTrue("Expected immediate cancellation on Wi-Fi loss", cancelled)
        assertEquals(listOf<WifiNetworkSession?>(wifiSession, wifiSession), seenSessions)
        assertTrue("Expected active HTTP response closed on abort", closedCount.get() >= 1)
        assertFalse("Partial APK must be deleted on Wi-Fi loss", target.exists())
    }
}
