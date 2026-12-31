package dev.geeb.wallet.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.util.Locale
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.coroutineContext

data class HttpStreamResponse(
    val statusCode: Int,
    val headers: Map<String, String>,
    val contentLength: Long,
    val stream: InputStream?,
    val close: () -> Unit = {},
)

fun interface HttpStreamTransport {
    @Throws(IOException::class)
    fun openStream(url: String, headers: Map<String, String>): HttpStreamResponse

    @Throws(IOException::class)
    fun openStream(
        url: String,
        headers: Map<String, String>,
        wifiSession: WifiNetworkSession?,
    ): HttpStreamResponse = openStream(url, headers)

    @Throws(IOException::class)
    fun openStream(
        url: String,
        headers: Map<String, String>,
        wifiSession: WifiNetworkSession?,
        abortSignal: DownloadAbortSignal?,
    ): HttpStreamResponse = openStream(url, headers, wifiSession)
}

fun interface StorageSpaceChecker {
    fun availableBytes(directory: File): Long
}

sealed interface ApkDownloadResult {
    data class Success(val file: File) : ApkDownloadResult
    data class Failure(val reason: UpdateFailureReason) : ApkDownloadResult
}

interface ApkDownloader {
    suspend fun download(
        release: ReleaseInfo,
        destination: File,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit,
    ): ApkDownloadResult

    suspend fun download(
        release: ReleaseInfo,
        destination: File,
        wifiSession: WifiNetworkSession?,
        abortSignal: DownloadAbortSignal?,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit,
    ): ApkDownloadResult = download(release, destination, onProgress)
}

/**
 * Standard-library HTTPS streaming transport with timeouts, no cookies, and no automatic redirects.
 */
class HttpsUrlConnectionStreamTransport(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 30_000,
) : HttpStreamTransport {
    override fun openStream(url: String, headers: Map<String, String>): HttpStreamResponse =
        openStream(url, headers, wifiSession = null, abortSignal = null)

    override fun openStream(
        url: String,
        headers: Map<String, String>,
        wifiSession: WifiNetworkSession?,
    ): HttpStreamResponse = openStream(url, headers, wifiSession = wifiSession, abortSignal = null)

    override fun openStream(
        url: String,
        headers: Map<String, String>,
        wifiSession: WifiNetworkSession?,
        abortSignal: DownloadAbortSignal?,
    ): HttpStreamResponse {
        if (abortSignal?.isAborted == true) {
            throw CancellationException("Download aborted")
        }
        val parsedUrl = URL(url)
        val rawConnection = if (wifiSession != null) {
            wifiSession.openHttpsConnection(parsedUrl)
        } else {
            parsedUrl.openConnection() as HttpsURLConnection
        }
        val connection = GitHubHttpsPolicy.configureHttpsGet(
            connection = rawConnection,
            headers = headers,
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs,
        )
        abortSignal?.registerClosable { connection.disconnect() }
        return try {
            if (abortSignal?.isAborted == true) {
                throw CancellationException("Download aborted")
            }
            val status = connection.responseCode
            val responseHeaders = GitHubHttpsPolicy.normalizeResponseHeaders(connection.headerFields)
            val length = connection.contentLengthLong
            val stream = if (status in 200..299) connection.inputStream else null
            HttpStreamResponse(
                statusCode = status,
                headers = responseHeaders,
                contentLength = length,
                stream = stream,
                close = { connection.disconnect() },
            )
        } catch (e: IOException) {
            abortSignal?.clearClosable()
            connection.disconnect()
            if (abortSignal?.isAborted == true) {
                throw CancellationException("Download aborted", e)
            }
            throw e
        } catch (e: Throwable) {
            abortSignal?.clearClosable()
            connection.disconnect()
            throw e
        }
    }
}

/**
 * Downloads a release APK from allowed public GitHub Releases HTTPS hosts only (ADR-0003).
 * Never sends credentials, cookies, wallet data, or user/device/installation identifiers.
 */
class GitHubApkDownloader(
    private val transport: HttpStreamTransport = HttpsUrlConnectionStreamTransport(),
    private val availableSpaceBytes: StorageSpaceChecker = StorageSpaceChecker { dir ->
        dir.usableSpace
    },
    private val storageHeadroomBytes: Long = 1_048_576L,
) : ApkDownloader {

    override suspend fun download(
        release: ReleaseInfo,
        destination: File,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit,
    ): ApkDownloadResult = download(
        release = release,
        destination = destination,
        wifiSession = null,
        abortSignal = null,
        onProgress = onProgress,
    )

    override suspend fun download(
        release: ReleaseInfo,
        destination: File,
        wifiSession: WifiNetworkSession?,
        abortSignal: DownloadAbortSignal?,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit,
    ): ApkDownloadResult = withContext(Dispatchers.IO) {
        suspend fun checkNotAborted() {
            coroutineContext.ensureActive()
            if (abortSignal?.isAborted == true || wifiSession?.isValid() == false) {
                throw CancellationException("Download aborted")
            }
        }

        val expectedUrl = ReleaseMetadataParser.expectedAssetUrl(
            release.tagName,
            ReleaseMetadataParser.ASSET_APK_NAME,
        )
        if (release.sizeBytes <= 0L ||
            release.downloadUrl != expectedUrl ||
            !GitHubHttpsPolicy.isAllowedHttpsUrl(release.downloadUrl, GitHubHttpsPolicy.ASSET_HOSTS)
        ) {
            destination.delete()
            return@withContext ApkDownloadResult.Failure(UpdateFailureReason.MALFORMED)
        }

        val checkDir = destination.parentFile ?: destination
        val freeBytes = availableSpaceBytes.availableBytes(checkDir)
        if (freeBytes < release.sizeBytes + storageHeadroomBytes) {
            destination.delete()
            return@withContext ApkDownloadResult.Failure(UpdateFailureReason.INSUFFICIENT_STORAGE)
        }

        var currentUrl = release.downloadUrl
        val headers = mapOf(
            "Accept" to "application/octet-stream",
            "User-Agent" to GitHubHttpsPolicy.USER_AGENT,
        )

        var response: HttpStreamResponse? = null
        try {
            for (attempt in 0..GitHubHttpsPolicy.MAX_REDIRECTS) {
                checkNotAborted()
                if (!GitHubHttpsPolicy.isAllowedHttpsUrl(currentUrl, GitHubHttpsPolicy.ASSET_HOSTS)) {
                    destination.delete()
                    return@withContext ApkDownloadResult.Failure(UpdateFailureReason.MALFORMED)
                }
                val res = try {
                    if (wifiSession != null) {
                        transport.openStream(currentUrl, headers, wifiSession, abortSignal)
                    } else {
                        transport.openStream(currentUrl, headers)
                    }
                } catch (_: IOException) {
                    destination.delete()
                    checkNotAborted()
                    return@withContext ApkDownloadResult.Failure(UpdateFailureReason.OFFLINE)
                }
                when (res.statusCode) {
                    in 200..299 -> {
                        response = res
                        abortSignal?.registerClosable(res.close)
                        break
                    }
                    301, 302, 303, 307, 308 -> {
                        abortSignal?.clearClosable()
                        res.close()
                        checkNotAborted()
                        val nextUrl = GitHubHttpsPolicy.resolveRedirect(currentUrl, res.headers)
                        if (nextUrl == null) {
                            destination.delete()
                            return@withContext ApkDownloadResult.Failure(UpdateFailureReason.MALFORMED)
                        }
                        currentUrl = nextUrl
                    }
                    else -> {
                        abortSignal?.clearClosable()
                        res.close()
                        destination.delete()
                        return@withContext ApkDownloadResult.Failure(
                            GitHubHttpsPolicy.mapHttpError(res.statusCode, res.headers),
                        )
                    }
                }
            }

            checkNotAborted()
            val activeResponse = response ?: run {
                destination.delete()
                return@withContext ApkDownloadResult.Failure(UpdateFailureReason.MALFORMED)
            }
            if (activeResponse.contentLength > 0L && activeResponse.contentLength != release.sizeBytes) {
                destination.delete()
                return@withContext ApkDownloadResult.Failure(UpdateFailureReason.VERIFICATION_SIZE_MISMATCH)
            }
            val input = activeResponse.stream ?: run {
                destination.delete()
                return@withContext ApkDownloadResult.Failure(UpdateFailureReason.DOWNLOAD_INTERRUPTED)
            }

            var totalRead = 0L
            val buffer = ByteArray(8192)
            destination.parentFile?.mkdirs()
            input.use { stream ->
                destination.outputStream().use { output ->
                    while (true) {
                        coroutineContext.ensureActive()
                        checkNotAborted()
                        val read = stream.read(buffer)
                        if (read == -1) break
                        checkNotAborted()
                        totalRead += read
                        if (totalRead > release.sizeBytes) {
                            destination.delete()
                            return@withContext ApkDownloadResult.Failure(UpdateFailureReason.VERIFICATION_SIZE_MISMATCH)
                        }
                        output.write(buffer, 0, read)
                        onProgress(totalRead, release.sizeBytes)
                    }
                    checkNotAborted()
                    output.fd.sync()
                }
            }

            if (totalRead != release.sizeBytes) {
                destination.delete()
                return@withContext ApkDownloadResult.Failure(UpdateFailureReason.VERIFICATION_SIZE_MISMATCH)
            }

            ApkDownloadResult.Success(destination)
        } catch (e: CancellationException) {
            destination.delete()
            throw e
        } catch (e: IOException) {
            destination.delete()
            if (abortSignal?.isAborted == true || wifiSession?.isValid() == false) {
                throw CancellationException("Download aborted", e)
            }
            ApkDownloadResult.Failure(
                if (isNoSpaceError(e)) {
                    UpdateFailureReason.INSUFFICIENT_STORAGE
                } else {
                    UpdateFailureReason.DOWNLOAD_INTERRUPTED
                },
            )
        } finally {
            abortSignal?.clearClosable()
            response?.close?.invoke()
        }
    }

    private fun isNoSpaceError(error: IOException): Boolean {
        val message = error.message?.lowercase(Locale.US).orEmpty()
        return "enospc" in message || "no space left" in message || "not enough space" in message
    }
}
