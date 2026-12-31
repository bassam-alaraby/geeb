package dev.geeb.wallet.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.net.URL
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

data class HttpGetResponse(
    val statusCode: Int,
    val headers: Map<String, String>,
    val body: String,
)

fun interface HttpTransport {
    @Throws(IOException::class)
    fun get(url: String, headers: Map<String, String>, maxBytes: Int): HttpGetResponse
}

/**
 * Standard-library HTTPS transport enforcing timeouts, size limits, and no cookies or redirects.
 */
class HttpsUrlConnectionTransport(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 10_000,
) : HttpTransport {
    override fun get(url: String, headers: Map<String, String>, maxBytes: Int): HttpGetResponse {
        val connection = (URL(url).openConnection() as HttpsURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = false
            useCaches = false
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            for ((name, value) in headers) {
                setRequestProperty(name, value)
            }
        }
        return try {
            val status = connection.responseCode
            val responseHeaders = LinkedHashMap<String, String>()
            for ((key, values) in connection.headerFields) {
                if (key != null && !values.isNullOrEmpty()) {
                    responseHeaders[key.lowercase(Locale.US)] = values.first()
                }
            }
            val body = if (status in 200..299) {
                connection.inputStream.use { input -> readBoundedUtf8(input, maxBytes) }
            } else {
                ""
            }
            HttpGetResponse(statusCode = status, headers = responseHeaders, body = body)
        } finally {
            connection.disconnect()
        }
    }

    private fun readBoundedUtf8(stream: java.io.InputStream, maxBytes: Int): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw IOException("Response exceeded $maxBytes bytes")
            }
            output.write(buffer, 0, read)
        }
        return output.toString(Charsets.UTF_8.name())
    }
}

/**
 * Fetches stable Geeb release metadata from public GitHub Releases endpoints over HTTPS.
 * Sends no credentials, cookies, wallet data, or user/device/installation identifiers (ADR-0003).
 */
class GitHubReleaseSource(
    private val transport: HttpTransport = HttpsUrlConnectionTransport(),
) : ReleaseSource {

    companion object {
        private const val USER_AGENT = "Geeb-Updater"
        private const val MAX_REDIRECTS = 5
        private const val MAX_RELEASES_JSON_BYTES = 512 * 1024
        private const val MAX_METADATA_JSON_BYTES = 64 * 1024

        private val API_HOSTS = setOf("api.github.com")
        private val ASSET_HOSTS = setOf(
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com",
            "github-releases.githubusercontent.com",
        )
    }

    override suspend fun fetchLatestStableRelease(): ReleaseSourceResult = withContext(Dispatchers.IO) {
        val releasesResponse = when (
            val res = fetchWithSafeRedirects(
                initialUrl = ReleaseMetadataParser.RELEASES_API_URL,
                accept = "application/vnd.github+json",
                allowedHosts = API_HOSTS,
                maxBytes = MAX_RELEASES_JSON_BYTES,
            )
        ) {
            is FetchResult.Ok -> res.body
            is FetchResult.Error -> return@withContext ReleaseSourceResult.Failure(res.reason)
        }

        val candidate = when (val parsed = ReleaseMetadataParser.parseLatestStableCandidate(releasesResponse)) {
            is CandidateParseResult.Found -> parsed
            CandidateParseResult.Incomplete ->
                return@withContext ReleaseSourceResult.Failure(UpdateFailureReason.INCOMPLETE)
            CandidateParseResult.Malformed ->
                return@withContext ReleaseSourceResult.Failure(UpdateFailureReason.MALFORMED)
        }

        val metadataResponse = when (
            val res = fetchWithSafeRedirects(
                initialUrl = candidate.metadataUrl,
                accept = "application/json",
                allowedHosts = ASSET_HOSTS,
                maxBytes = MAX_METADATA_JSON_BYTES,
            )
        ) {
            is FetchResult.Ok -> res.body
            is FetchResult.Error -> return@withContext ReleaseSourceResult.Failure(res.reason)
        }

        ReleaseMetadataParser.parseReleaseMetadata(
            metadataJson = metadataResponse,
            expectedTag = candidate.tagName,
            expectedApkUrl = candidate.apkUrl,
            expectedApkSizeBytes = candidate.apkSizeBytes,
        )
    }

    private sealed interface FetchResult {
        data class Ok(val body: String) : FetchResult
        data class Error(val reason: UpdateFailureReason) : FetchResult
    }

    private fun fetchWithSafeRedirects(
        initialUrl: String,
        accept: String,
        allowedHosts: Set<String>,
        maxBytes: Int,
    ): FetchResult {
        var currentUrl = initialUrl
        val headers = mapOf(
            "Accept" to accept,
            "User-Agent" to USER_AGENT,
        )
        repeat(MAX_REDIRECTS + 1) {
            if (!isAllowedHttpsUrl(currentUrl, allowedHosts)) {
                return FetchResult.Error(UpdateFailureReason.MALFORMED)
            }
            val response = try {
                transport.get(currentUrl, headers, maxBytes)
            } catch (_: IOException) {
                return FetchResult.Error(UpdateFailureReason.OFFLINE)
            }

            when (response.statusCode) {
                in 200..299 -> return FetchResult.Ok(response.body)
                301, 302, 303, 307, 308 -> {
                    val location = response.headers.entries
                        .firstOrNull { it.key.equals("location", ignoreCase = true) }
                        ?.value
                        ?.trim()
                        ?: return FetchResult.Error(UpdateFailureReason.MALFORMED)
                    val resolved = try {
                        URI(currentUrl).resolve(location).toString()
                    } catch (_: IllegalArgumentException) {
                        return FetchResult.Error(UpdateFailureReason.MALFORMED)
                    }
                    currentUrl = resolved
                }
                429 -> return FetchResult.Error(UpdateFailureReason.RATE_LIMITED)
                403 -> {
                    val remaining = response.headers.entries
                        .firstOrNull { it.key.equals("x-ratelimit-remaining", ignoreCase = true) }
                        ?.value
                        ?.trim()
                    return if (remaining == "0") {
                        FetchResult.Error(UpdateFailureReason.RATE_LIMITED)
                    } else {
                        FetchResult.Error(UpdateFailureReason.INCOMPLETE)
                    }
                }
                404 -> return FetchResult.Error(UpdateFailureReason.INCOMPLETE)
                else -> return FetchResult.Error(UpdateFailureReason.INCOMPLETE)
            }
        }
        return FetchResult.Error(UpdateFailureReason.MALFORMED)
    }

    private fun isAllowedHttpsUrl(rawUrl: String, allowedHosts: Set<String>): Boolean {
        val uri = try {
            URI(rawUrl)
        } catch (_: IllegalArgumentException) {
            return false
        }
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        return scheme == "https" && uri.userInfo == null && host in allowedHosts
    }
}
