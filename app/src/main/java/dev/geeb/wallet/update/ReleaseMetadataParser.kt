package dev.geeb.wallet.update

sealed interface CandidateParseResult {
    data class Found(
        val tagName: String,
        val apkUrl: String,
        val metadataUrl: String,
        val apkSizeBytes: Long?,
    ) : CandidateParseResult

    data object Incomplete : CandidateParseResult
    data object Malformed : CandidateParseResult
}

object ReleaseMetadataParser {
    const val GITHUB_REPO = "bassam-alaraby/geeb"
    const val PACKAGE_NAME = "dev.geeb.wallet"
    const val ASSET_APK_NAME = "geeb.apk"
    const val ASSET_METADATA_NAME = "geeb-update.json"
    const val RELEASES_API_URL = "https://api.github.com/repos/$GITHUB_REPO/releases?per_page=10"

    private const val SCHEMA_VERSION = 1L
    private val TAG_REGEX = Regex("^v[0-9]+\\.[0-9]+\\.[0-9]+([+-][0-9A-Za-z.-]+)?$")
    private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")

    fun expectedAssetUrl(tagName: String, assetName: String): String =
        "https://github.com/$GITHUB_REPO/releases/download/$tagName/$assetName"

    fun parseLatestStableCandidate(releasesJson: String): CandidateParseResult {
        val root = try {
            SimpleJson.parse(releasesJson)
        } catch (_: JsonParseException) {
            return CandidateParseResult.Malformed
        }
        val releases = root as? List<*> ?: return CandidateParseResult.Malformed

        for (entry in releases) {
            val obj = entry as? Map<*, *> ?: return CandidateParseResult.Malformed
            val draft = obj["draft"] as? Boolean ?: return CandidateParseResult.Malformed
            val prerelease = obj["prerelease"] as? Boolean ?: return CandidateParseResult.Malformed
            if (draft || prerelease) continue

            val tagName = (obj["tag_name"] as? String)?.trim()
            if (tagName.isNullOrEmpty() || !TAG_REGEX.matches(tagName)) {
                return CandidateParseResult.Malformed
            }
            val assets = obj["assets"] as? List<*> ?: return CandidateParseResult.Malformed

            var apkUrl: String? = null
            var apkSize: Long? = null
            var metadataUrl: String? = null
            val expectedApkUrl = expectedAssetUrl(tagName, ASSET_APK_NAME)
            val expectedMetadataUrl = expectedAssetUrl(tagName, ASSET_METADATA_NAME)

            for (assetEntry in assets) {
                val asset = assetEntry as? Map<*, *> ?: return CandidateParseResult.Malformed
                val name = asset["name"] as? String ?: continue
                val url = asset["browser_download_url"] as? String ?: continue
                when (name) {
                    ASSET_APK_NAME -> {
                        if (url == expectedApkUrl) {
                            apkUrl = url
                            val rawSize = asset["size"]
                            if (rawSize is Long && rawSize > 0L) {
                                apkSize = rawSize
                            }
                        }
                    }
                    ASSET_METADATA_NAME -> {
                        if (url == expectedMetadataUrl) {
                            metadataUrl = url
                        }
                    }
                }
            }

            return if (apkUrl != null && metadataUrl != null) {
                CandidateParseResult.Found(
                    tagName = tagName,
                    apkUrl = apkUrl,
                    metadataUrl = metadataUrl,
                    apkSizeBytes = apkSize,
                )
            } else {
                CandidateParseResult.Incomplete
            }
        }

        return CandidateParseResult.Incomplete
    }

    fun parseReleaseMetadata(
        metadataJson: String,
        expectedTag: String,
        expectedPackageName: String = PACKAGE_NAME,
        expectedApkUrl: String = expectedAssetUrl(expectedTag, ASSET_APK_NAME),
        expectedApkSizeBytes: Long? = null,
    ): ReleaseSourceResult {
        val obj = try {
            SimpleJson.parse(metadataJson) as? Map<*, *>
        } catch (_: JsonParseException) {
            null
        } ?: return ReleaseSourceResult.Failure(UpdateFailureReason.MALFORMED)

        val schemaVersion = obj["schemaVersion"] as? Long
        val packageName = obj["packageName"] as? String
        val versionCode = obj["versionCode"] as? Long
        val versionName = (obj["versionName"] as? String)?.trim()
        val downloadUrl = obj["downloadUrl"] as? String
        val sizeBytes = obj["sizeBytes"] as? Long
        val sha256 = (obj["sha256"] as? String)?.lowercase()
        val rawSummary = obj["summary"]

        if (schemaVersion != SCHEMA_VERSION ||
            packageName != expectedPackageName ||
            versionCode == null || versionCode <= 0L ||
            versionName.isNullOrEmpty() || expectedTag != "v$versionName" ||
            downloadUrl != expectedApkUrl ||
            sizeBytes == null || sizeBytes <= 0L ||
            (expectedApkSizeBytes != null && sizeBytes != expectedApkSizeBytes) ||
            sha256 == null || !SHA256_REGEX.matches(sha256)
        ) {
            return ReleaseSourceResult.Failure(UpdateFailureReason.MALFORMED)
        }

        val summary = when (rawSummary) {
            null -> null
            is String -> rawSummary.trim().takeIf { it.isNotEmpty() }
            else -> return ReleaseSourceResult.Failure(UpdateFailureReason.MALFORMED)
        }

        return ReleaseSourceResult.Found(
            ReleaseInfo(
                versionCode = versionCode,
                versionName = versionName,
                tagName = expectedTag,
                downloadUrl = downloadUrl,
                sizeBytes = sizeBytes,
                sha256 = sha256,
                summary = summary,
            ),
        )
    }
}
