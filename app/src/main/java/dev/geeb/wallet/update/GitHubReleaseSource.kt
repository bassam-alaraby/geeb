package dev.geeb.wallet.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.net.URL
import java.util.Locale
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.coroutineContext

data class HttpGetResponse(
    val statusCode: Int,
    val headers: Map<String, String>,
    val body: String,
)

fun interface HttpTransport {
    @Throws(IOException::class)
    fun get(url: String, headers: Map<String, String>, maxBytes: Int): HttpGetResponse

    @Throws(IOException::class)
    fun get(
        url: String,
        headers: Map<String, String>,
        maxBytes: Int,
        abortSignal: DownloadAbortSignal?,
    ): HttpGetResponse = get(url, headers, maxBytes)
}

/**
 * Standard-library HTTPS transport enforcing timeouts, size limits, and no cookies or redirects.
 */
class HttpsUrlConnectionTransport(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 10_000,
) : HttpTransport {
    override fun get(url: String, headers: Map<String, String>, maxBytes: Int): HttpGetResponse =
        get(url, headers, maxBytes, abortSignal = null)

    override fun get(
        url: String,
        headers: Map<String, String>,
        maxBytes: Int,
        abortSignal: DownloadAbortSignal?,
    ): HttpGetResponse {
        if (abortSignal?.isAborted == true) {
            throw CancellationException("Request aborted")
        }
        val connection = GitHubHttpsPolicy.configureHttpsGet(
            connection = URL(url).openConnection() as HttpsURLConnection,
            headers = headers,
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs,
        )
        abortSignal?.registerClosable { connection.disconnect() }
        return try {
            if (abortSignal?.isAborted == true) {
                throw CancellationException("Request aborted")
            }
            val status = connection.responseCode
            val responseHeaders = GitHubHttpsPolicy.normalizeResponseHeaders(connection.headerFields)
            val body = if (status in 200..299) {
                connection.inputStream.use { input -> readBoundedUtf8(input, maxBytes, abortSignal) }
            } else {
                ""
            }
            HttpGetResponse(statusCode = status, headers = responseHeaders, body = body)
        } catch (e: IOException) {
            if (abortSignal?.isAborted == true) {
                throw CancellationException("Request aborted", e)
            }
            throw e
        } finally {
            abortSignal?.clearClosable()
            connection.disconnect()
        }
    }

    private fun readBoundedUtf8(
        stream: java.io.InputStream,
        maxBytes: Int,
        abortSignal: DownloadAbortSignal?,
    ): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        var total = 0
        while (true) {
            if (abortSignal?.isAborted == true) {
                throw CancellationException("Request aborted")
            }
            val read = stream.read(buffer)
            if (read == -1) break
            if (abortSignal?.isAborted == true) {
                throw CancellationException("Request aborted")
            }
            total += read
            if (total > maxBytes) {
                throw IOException("Response exceeded $maxBytes bytes")
            }
            output.write(buffer, 0, read)
        }
        return output.toString(Charsets.UTF_8.name())
    }
}

internal object GitHubHttpsPolicy {
    const val USER_AGENT = "Geeb-Updater"
    const val MAX_REDIRECTS = 5

    val API_HOSTS = setOf("api.github.com")
    val ASSET_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com",
    )

    fun configureHttpsGet(
        connection: HttpsURLConnection,
        headers: Map<String, String>,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): HttpsURLConnection = connection.apply {
        requestMethod = "GET"
        instanceFollowRedirects = false
        useCaches = false
        connectTimeout = connectTimeoutMs
        readTimeout = readTimeoutMs
        for ((name, value) in headers) {
            setRequestProperty(name, value)
        }
    }

    fun normalizeResponseHeaders(headerFields: Map<String?, List<String>?>): Map<String, String> {
        val responseHeaders = LinkedHashMap<String, String>()
        for ((key, values) in headerFields) {
            if (key != null && !values.isNullOrEmpty()) {
                responseHeaders[key.lowercase(Locale.US)] = values.first()
            }
        }
        return responseHeaders
    }

    fun isAllowedHttpsUrl(rawUrl: String, allowedHosts: Set<String>): Boolean {
        val uri = try {
            URI(rawUrl)
        } catch (_: IllegalArgumentException) {
            return false
        }
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        return scheme == "https" && uri.userInfo == null && host in allowedHosts
    }

    fun resolveRedirect(currentUrl: String, headers: Map<String, String>): String? {
        val location = headers.entries
            .firstOrNull { it.key.equals("location", ignoreCase = true) }
            ?.value
            ?.trim()
            ?: return null
        return try {
            URI(currentUrl).resolve(location).toString()
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun mapHttpError(statusCode: Int, headers: Map<String, String>): UpdateFailureReason = when (statusCode) {
        429 -> UpdateFailureReason.RATE_LIMITED
        403 -> {
            val remaining = headers.entries
                .firstOrNull { it.key.equals("x-ratelimit-remaining", ignoreCase = true) }
                ?.value
                ?.trim()
            if (remaining == "0") {
                UpdateFailureReason.RATE_LIMITED
            } else {
                UpdateFailureReason.INCOMPLETE
            }
        }
        404 -> UpdateFailureReason.INCOMPLETE
        else -> UpdateFailureReason.INCOMPLETE
    }
}

/**
 * Fetches stable Geeb release metadata from public GitHub Releases endpoints over HTTPS.
 * Sends no credentials, cookies, wallet data, or user/device/installation identifiers (ADR-0003).
 */
class GitHubReleaseSource(
    private val expectedPackageName: String = ReleaseMetadataParser.PACKAGE_NAME,
    private val transport: HttpTransport = HttpsUrlConnectionTransport(),
) : ReleaseSource {

    constructor(transport: HttpTransport) : this(
        expectedPackageName = ReleaseMetadataParser.PACKAGE_NAME,
        transport = transport,
    )

    companion object {
        private const val MAX_RELEASES_JSON_BYTES = 512 * 1024
        private const val MAX_METADATA_JSON_BYTES = 64 * 1024
    }

    override suspend fun fetchLatestStableRelease(): ReleaseSourceResult =
        fetchLatestStableRelease(abortSignal = null)

    override suspend fun fetchLatestStableRelease(
        abortSignal: DownloadAbortSignal?,
    ): ReleaseSourceResult = withContext(Dispatchers.IO) {
        suspend fun ensureNotAborted() {
            coroutineContext.ensureActive()
            if (abortSignal?.isAborted == true) {
                throw CancellationException("Release check aborted")
            }
        }

        ensureNotAborted()
        val releasesResponse = when (
            val res = fetchWithSafeRedirects(
                initialUrl = ReleaseMetadataParser.RELEASES_API_URL,
                accept = "application/vnd.github+json",
                allowedHosts = GitHubHttpsPolicy.API_HOSTS,
                maxBytes = MAX_RELEASES_JSON_BYTES,
                abortSignal = abortSignal,
            )
        ) {
            is FetchResult.Ok -> res.body
            is FetchResult.Error -> return@withContext ReleaseSourceResult.Failure(res.reason)
        }

        ensureNotAborted()
        val candidate = when (val parsed = ReleaseMetadataParser.parseLatestStableCandidate(releasesResponse)) {
            is CandidateParseResult.Found -> parsed
            CandidateParseResult.Incomplete ->
                return@withContext ReleaseSourceResult.Failure(UpdateFailureReason.INCOMPLETE)
            CandidateParseResult.Malformed ->
                return@withContext ReleaseSourceResult.Failure(UpdateFailureReason.MALFORMED)
        }

        ensureNotAborted()
        val metadataResponse = when (
            val res = fetchWithSafeRedirects(
                initialUrl = candidate.metadataUrl,
                accept = "application/json",
                allowedHosts = GitHubHttpsPolicy.ASSET_HOSTS,
                maxBytes = MAX_METADATA_JSON_BYTES,
                abortSignal = abortSignal,
            )
        ) {
            is FetchResult.Ok -> res.body
            is FetchResult.Error -> return@withContext ReleaseSourceResult.Failure(res.reason)
        }

        ensureNotAborted()
        ReleaseMetadataParser.parseReleaseMetadata(
            metadataJson = metadataResponse,
            expectedTag = candidate.tagName,
            expectedPackageName = expectedPackageName,
            expectedApkUrl = candidate.apkUrl,
            expectedApkSizeBytes = candidate.apkSizeBytes,
        )
    }

    private sealed interface FetchResult {
        data class Ok(val body: String) : FetchResult
        data class Error(val reason: UpdateFailureReason) : FetchResult
    }

    private suspend fun fetchWithSafeRedirects(
        initialUrl: String,
        accept: String,
        allowedHosts: Set<String>,
        maxBytes: Int,
        abortSignal: DownloadAbortSignal?,
    ): FetchResult {
        var currentUrl = initialUrl
        val headers = mapOf(
            "Accept" to accept,
            "User-Agent" to GitHubHttpsPolicy.USER_AGENT,
        )
        repeat(GitHubHttpsPolicy.MAX_REDIRECTS + 1) {
            coroutineContext.ensureActive()
            if (abortSignal?.isAborted == true) {
                throw CancellationException("Release check aborted")
            }
            if (!GitHubHttpsPolicy.isAllowedHttpsUrl(currentUrl, allowedHosts)) {
                return FetchResult.Error(UpdateFailureReason.MALFORMED)
            }
            val response = try {
                transport.get(currentUrl, headers, maxBytes, abortSignal)
            } catch (e: IOException) {
                if (abortSignal?.isAborted == true) {
                    throw CancellationException("Release check aborted", e)
                }
                return FetchResult.Error(UpdateFailureReason.OFFLINE)
            }

            coroutineContext.ensureActive()
            if (abortSignal?.isAborted == true) {
                throw CancellationException("Release check aborted")
            }

            when (response.statusCode) {
                in 200..299 -> return FetchResult.Ok(response.body)
                301, 302, 303, 307, 308 -> {
                    currentUrl = GitHubHttpsPolicy.resolveRedirect(currentUrl, response.headers)
                        ?: return FetchResult.Error(UpdateFailureReason.MALFORMED)
                }
                else -> return FetchResult.Error(GitHubHttpsPolicy.mapHttpError(response.statusCode, response.headers))
            }
        }
        return FetchResult.Error(UpdateFailureReason.MALFORMED)
    }
}
