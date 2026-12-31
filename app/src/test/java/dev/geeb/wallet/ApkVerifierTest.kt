package dev.geeb.wallet

import dev.geeb.wallet.update.ApkArchiveInfo
import dev.geeb.wallet.update.ApkArchiveInspector
import dev.geeb.wallet.update.ApkVerificationResult
import dev.geeb.wallet.update.ApkVerifier
import dev.geeb.wallet.update.InstalledAppIdentity
import dev.geeb.wallet.update.ReleaseInfo
import dev.geeb.wallet.update.UpdateFailureReason
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class ApkVerifierTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val installedCert = "aa".repeat(32)
    private val otherCert = "bb".repeat(32)
    private val installed = InstalledAppIdentity(
        packageName = "dev.geeb.wallet",
        versionCode = 2L,
        versionName = "1.0.0",
        signingCertSha256s = setOf(installedCert),
    )

    private fun writeBytes(name: String, bytes: ByteArray): File {
        val file = tempFolder.newFile(name)
        file.writeBytes(bytes)
        return file
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun releaseFor(bytes: ByteArray, versionCode: Long = 3L, sha256Override: String? = null) =
        ReleaseInfo(
            versionCode = versionCode,
            versionName = "1.1.0",
            tagName = "v1.1.0",
            downloadUrl = "https://github.com/bassam-alaraby/geeb/releases/download/v1.1.0/geeb.apk",
            sizeBytes = bytes.size.toLong(),
            sha256 = sha256Override ?: sha256(bytes),
        )

    @Test
    fun acceptsMatchingDigestPackageNewerVersionAndSigningCertificate() {
        val bytes = "fake-apk-content".toByteArray()
        val file = writeBytes("valid.apk", bytes)
        val verifier = ApkVerifier(
            installed = installed,
            inspector = ApkArchiveInspector {
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert))
            },
        )

        val result = verifier.verify(file, releaseFor(bytes))
        assertEquals(
            ApkVerificationResult.Valid(ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert))),
            result,
        )
    }

    @Test
    fun rejectsTruncatedOrWrongSizeFileBeforeReadingArchive() {
        val expectedBytes = "expected-full-apk-payload".toByteArray()
        val truncated = writeBytes("truncated.apk", expectedBytes.copyOf(5))
        var inspectorCalled = false
        val verifier = ApkVerifier(
            installed = installed,
            inspector = ApkArchiveInspector {
                inspectorCalled = true
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert))
            },
        )

        val result = verifier.verify(truncated, releaseFor(expectedBytes))
        assertEquals(ApkVerificationResult.Invalid(UpdateFailureReason.VERIFICATION_SIZE_MISMATCH), result)
        assertEquals(false, inspectorCalled)
    }

    @Test
    fun rejectsDigestMismatchBeforeReadingArchive() {
        val bytes = "altered-apk-bytes".toByteArray()
        val file = writeBytes("altered.apk", bytes)
        var inspectorCalled = false
        val verifier = ApkVerifier(
            installed = installed,
            inspector = ApkArchiveInspector {
                inspectorCalled = true
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert))
            },
        )

        val result = verifier.verify(file, releaseFor(bytes, sha256Override = "0".repeat(64)))
        assertEquals(ApkVerificationResult.Invalid(UpdateFailureReason.VERIFICATION_DIGEST_MISMATCH), result)
        assertEquals(false, inspectorCalled)
    }

    @Test
    fun rejectsUnreadableArchive() {
        val bytes = "not-a-zip".toByteArray()
        val file = writeBytes("corrupt.apk", bytes)
        val verifier = ApkVerifier(
            installed = installed,
            inspector = ApkArchiveInspector { null },
        )

        val result = verifier.verify(file, releaseFor(bytes))
        assertEquals(ApkVerificationResult.Invalid(UpdateFailureReason.VERIFICATION_INVALID_APK), result)
    }

    @Test
    fun rejectsPackageMismatchIncludingProductionApkOnDebugInstall() {
        val bytes = "prod-apk".toByteArray()
        val file = writeBytes("prod.apk", bytes)
        val debugInstalled = installed.copy(
            packageName = "dev.geeb.wallet.debug",
            versionName = "1.0.0-debug",
        )
        val verifier = ApkVerifier(
            installed = debugInstalled,
            inspector = ApkArchiveInspector {
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(installedCert))
            },
        )

        val result = verifier.verify(file, releaseFor(bytes))
        assertEquals(ApkVerificationResult.Invalid(UpdateFailureReason.VERIFICATION_PACKAGE_MISMATCH), result)
    }

    @Test
    fun rejectsVersionMismatchAndNonNewerVersions() {
        val bytes = "apk-bytes".toByteArray()
        val file = writeBytes("version.apk", bytes)

        val wrongMetaVersion = ApkVerifier(
            installed = installed,
            inspector = ApkArchiveInspector {
                ApkArchiveInfo("dev.geeb.wallet", 4L, setOf(installedCert))
            },
        )
        assertEquals(
            ApkVerificationResult.Invalid(UpdateFailureReason.VERIFICATION_VERSION_MISMATCH),
            wrongMetaVersion.verify(file, releaseFor(bytes, versionCode = 3L)),
        )

        val sameVersion = ApkVerifier(
            installed = installed,
            inspector = ApkArchiveInspector {
                ApkArchiveInfo("dev.geeb.wallet", 2L, setOf(installedCert))
            },
        )
        assertEquals(
            ApkVerificationResult.Invalid(UpdateFailureReason.VERIFICATION_VERSION_MISMATCH),
            sameVersion.verify(file, releaseFor(bytes, versionCode = 2L)),
        )

        val downgrade = ApkVerifier(
            installed = installed,
            inspector = ApkArchiveInspector {
                ApkArchiveInfo("dev.geeb.wallet", 1L, setOf(installedCert))
            },
        )
        assertEquals(
            ApkVerificationResult.Invalid(UpdateFailureReason.VERIFICATION_VERSION_MISMATCH),
            downgrade.verify(file, releaseFor(bytes, versionCode = 1L)),
        )
    }

    @Test
    fun rejectsSignerMismatchAndMissingSigner() {
        val bytes = "signer-apk".toByteArray()
        val file = writeBytes("signer.apk", bytes)

        val wrongSigner = ApkVerifier(
            installed = installed,
            inspector = ApkArchiveInspector {
                ApkArchiveInfo("dev.geeb.wallet", 3L, setOf(otherCert))
            },
        )
        assertEquals(
            ApkVerificationResult.Invalid(UpdateFailureReason.VERIFICATION_SIGNER_MISMATCH),
            wrongSigner.verify(file, releaseFor(bytes)),
        )

        val unsigned = ApkVerifier(
            installed = installed,
            inspector = ApkArchiveInspector {
                ApkArchiveInfo("dev.geeb.wallet", 3L, emptySet())
            },
        )
        assertEquals(
            ApkVerificationResult.Invalid(UpdateFailureReason.VERIFICATION_SIGNER_MISMATCH),
            unsigned.verify(file, releaseFor(bytes)),
        )
    }
}
