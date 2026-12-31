package dev.geeb.wallet

import dev.geeb.wallet.update.CandidateParseResult
import dev.geeb.wallet.update.ReleaseMetadataParser
import dev.geeb.wallet.update.ReleaseSourceResult
import dev.geeb.wallet.update.UpdateFailureReason
import dev.geeb.wallet.update.formatDownloadSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseMetadataParserTest {

    private val validSha256 = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90"
    private val apkUrl = "https://github.com/bassam-alaraby/geeb/releases/download/v1.0.0/geeb.apk"
    private val metadataUrl = "https://github.com/bassam-alaraby/geeb/releases/download/v1.0.0/geeb-update.json"

    private fun releaseEntry(
        tag: String,
        draft: Boolean = false,
        prerelease: Boolean = false,
        includeApk: Boolean = true,
        includeMetadata: Boolean = true,
        apkSize: Long = 2_621_440L,
        apkDownloadUrl: String = "https://github.com/bassam-alaraby/geeb/releases/download/$tag/geeb.apk",
        metaDownloadUrl: String = "https://github.com/bassam-alaraby/geeb/releases/download/$tag/geeb-update.json",
    ): String {
        val assets = buildList {
            if (includeApk) {
                add("""{"name":"geeb.apk","size":$apkSize,"browser_download_url":"$apkDownloadUrl"}""")
            }
            if (includeMetadata) {
                add("""{"name":"geeb-update.json","size":320,"browser_download_url":"$metaDownloadUrl"}""")
            }
        }.joinToString(",")
        return """{"tag_name":"$tag","draft":$draft,"prerelease":$prerelease,"assets":[$assets]}"""
    }

    @Test
    fun ignoresDraftsAndPrereleasesAndSelectsNewestStableWithMatchingAssets() {
        val json = """[
            ${releaseEntry("v1.2.0-beta.1", prerelease = true)},
            ${releaseEntry("v1.1.0", draft = true)},
            ${releaseEntry("v1.0.0")},
            ${releaseEntry("v0.1.0", includeMetadata = false)}
        ]"""

        val result = ReleaseMetadataParser.parseLatestStableCandidate(json)
        assertTrue("Expected Found, got $result", result is CandidateParseResult.Found)
        val found = result as CandidateParseResult.Found
        assertEquals("v1.0.0", found.tagName)
        assertEquals(apkUrl, found.apkUrl)
        assertEquals(metadataUrl, found.metadataUrl)
        assertEquals(2_621_440L, found.apkSizeBytes)
    }

    @Test
    fun returnsIncompleteWhenNewestStableReleaseLacksMetadataOrApkOrOnlyPrereleasesExist() {
        val missingMeta = "[${releaseEntry("v1.0.0", includeMetadata = false)}]"
        assertEquals(
            CandidateParseResult.Incomplete,
            ReleaseMetadataParser.parseLatestStableCandidate(missingMeta),
        )

        val missingApk = "[${releaseEntry("v1.0.0", includeApk = false)}]"
        assertEquals(
            CandidateParseResult.Incomplete,
            ReleaseMetadataParser.parseLatestStableCandidate(missingApk),
        )

        val onlyPrerelease = "[${releaseEntry("v1.1.0-rc.1", prerelease = true)}]"
        assertEquals(
            CandidateParseResult.Incomplete,
            ReleaseMetadataParser.parseLatestStableCandidate(onlyPrerelease),
        )

        assertEquals(
            CandidateParseResult.Incomplete,
            ReleaseMetadataParser.parseLatestStableCandidate("[]"),
        )
    }

    @Test
    fun returnsIncompleteWhenAssetUsesHttpOrWrongHostOrLatestUrl() {
        val httpAsset = "[${releaseEntry(
            "v1.0.0",
            apkDownloadUrl = "http://github.com/bassam-alaraby/geeb/releases/download/v1.0.0/geeb.apk",
        )}]"
        assertEquals(
            CandidateParseResult.Incomplete,
            ReleaseMetadataParser.parseLatestStableCandidate(httpAsset),
        )

        val latestUrl = "[${releaseEntry(
            "v1.0.0",
            apkDownloadUrl = "https://github.com/bassam-alaraby/geeb/releases/latest/download/geeb.apk",
        )}]"
        assertEquals(
            CandidateParseResult.Incomplete,
            ReleaseMetadataParser.parseLatestStableCandidate(latestUrl),
        )

        val wrongHost = "[${releaseEntry(
            "v1.0.0",
            metaDownloadUrl = "https://evil.example/geeb-update.json",
        )}]"
        assertEquals(
            CandidateParseResult.Incomplete,
            ReleaseMetadataParser.parseLatestStableCandidate(wrongHost),
        )
    }

    @Test
    fun returnsMalformedOnInvalidReleasesJson() {
        assertEquals(
            CandidateParseResult.Malformed,
            ReleaseMetadataParser.parseLatestStableCandidate("{not-an-array"),
        )
        assertEquals(
            CandidateParseResult.Malformed,
            ReleaseMetadataParser.parseLatestStableCandidate("""{"tag_name":"v1.0.0"}"""),
        )
        assertEquals(
            CandidateParseResult.Malformed,
            ReleaseMetadataParser.parseLatestStableCandidate("""[{"draft":false}]"""),
        )
    }

    @Test
    fun parsesValidMetadataWithAndWithoutSummary() {
        val withSummary = """{
            "schemaVersion": 1,
            "packageName": "dev.geeb.wallet",
            "versionCode": 2,
            "versionName": "1.0.0",
            "downloadUrl": "$apkUrl",
            "sizeBytes": 2621440,
            "sha256": "${validSha256.uppercase()}",
            "summary": "  Added in-app update checks and smoother cards.  "
        }"""
        val result = ReleaseMetadataParser.parseReleaseMetadata(
            metadataJson = withSummary,
            expectedTag = "v1.0.0",
            expectedPackageName = "dev.geeb.wallet",
            expectedApkUrl = apkUrl,
            expectedApkSizeBytes = 2_621_440L,
        )
        assertTrue(result is ReleaseSourceResult.Found)
        val release = (result as ReleaseSourceResult.Found).release
        assertEquals(2L, release.versionCode)
        assertEquals("1.0.0", release.versionName)
        assertEquals("v1.0.0", release.tagName)
        assertEquals(apkUrl, release.downloadUrl)
        assertEquals(2_621_440L, release.sizeBytes)
        assertEquals(validSha256, release.sha256)
        assertEquals("Added in-app update checks and smoother cards.", release.summary)

        val withoutSummary = """{
            "schemaVersion": 1,
            "packageName": "dev.geeb.wallet",
            "versionCode": 2,
            "versionName": "1.0.0",
            "downloadUrl": "$apkUrl",
            "sizeBytes": 2621440,
            "sha256": "$validSha256",
            "summary": "   "
        }"""
        val noSummaryResult = ReleaseMetadataParser.parseReleaseMetadata(
            metadataJson = withoutSummary,
            expectedTag = "v1.0.0",
            expectedPackageName = "dev.geeb.wallet",
            expectedApkUrl = apkUrl,
            expectedApkSizeBytes = 2_621_440L,
        ) as ReleaseSourceResult.Found
        assertNull(noSummaryResult.release.summary)
    }

    @Test
    fun rejectsMismatchedOrMalformedMetadataFields() {
        val badCases = listOf(
            """{"schemaVersion":2,"packageName":"dev.geeb.wallet","versionCode":2,"versionName":"1.0.0","downloadUrl":"$apkUrl","sizeBytes":2621440,"sha256":"$validSha256"}""",
            """{"schemaVersion":1,"packageName":"com.evil.app","versionCode":2,"versionName":"1.0.0","downloadUrl":"$apkUrl","sizeBytes":2621440,"sha256":"$validSha256"}""",
            """{"schemaVersion":1,"packageName":"dev.geeb.wallet","versionCode":0,"versionName":"1.0.0","downloadUrl":"$apkUrl","sizeBytes":2621440,"sha256":"$validSha256"}""",
            """{"schemaVersion":1,"packageName":"dev.geeb.wallet","versionCode":2,"versionName":"1.0.1","downloadUrl":"$apkUrl","sizeBytes":2621440,"sha256":"$validSha256"}""",
            """{"schemaVersion":1,"packageName":"dev.geeb.wallet","versionCode":2,"versionName":"1.0.0","downloadUrl":"https://github.com/bassam-alaraby/geeb/releases/latest/download/geeb.apk","sizeBytes":2621440,"sha256":"$validSha256"}""",
            """{"schemaVersion":1,"packageName":"dev.geeb.wallet","versionCode":2,"versionName":"1.0.0","downloadUrl":"$apkUrl","sizeBytes":999,"sha256":"$validSha256"}""",
            """{"schemaVersion":1,"packageName":"dev.geeb.wallet","versionCode":2,"versionName":"1.0.0","downloadUrl":"$apkUrl","sizeBytes":2621440,"sha256":"not-a-sha"}""",
            """{"schemaVersion":1,"packageName":"dev.geeb.wallet","versionCode":2,"versionName":"1.0.0","downloadUrl":"$apkUrl","sizeBytes":2621440,"sha256":"$validSha256","summary":123}""",
            "not json",
        )
        for (payload in badCases) {
            val result = ReleaseMetadataParser.parseReleaseMetadata(
                metadataJson = payload,
                expectedTag = "v1.0.0",
                expectedPackageName = "dev.geeb.wallet",
                expectedApkUrl = apkUrl,
                expectedApkSizeBytes = 2_621_440L,
            )
            assertEquals(
                "Expected MALFORMED for $payload",
                ReleaseSourceResult.Failure(UpdateFailureReason.MALFORMED),
                result,
            )
        }
    }

    @Test
    fun formatsDownloadSizesForDisplay() {
        assertEquals("512 B", formatDownloadSize(512L))
        assertEquals("1.5 KB", formatDownloadSize(1536L))
        assertEquals("2.5 MB", formatDownloadSize(2_621_440L))
    }
}
