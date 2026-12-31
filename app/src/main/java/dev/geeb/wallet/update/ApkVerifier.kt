package dev.geeb.wallet.update

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

data class ApkArchiveInfo(
    val packageName: String,
    val versionCode: Long,
    val signingCertSha256s: Set<String>,
)

fun interface ApkArchiveInspector {
    /**
     * Reads package identity, version code, and signing certificate SHA-256 digests
     * from an APK file on disk, or returns null when the archive is unreadable or corrupt.
     */
    fun inspect(apkFile: File): ApkArchiveInfo?
}

sealed interface ApkVerificationResult {
    data class Valid(val info: ApkArchiveInfo) : ApkVerificationResult
    data class Invalid(val reason: UpdateFailureReason) : ApkVerificationResult
}

/**
 * Verifies a downloaded APK against release metadata and the actual installed app identity.
 * Ensures debug builds never accept production packages and only strictly newer same-key builds pass.
 */
class ApkVerifier(
    private val installed: InstalledAppIdentity,
    private val inspector: ApkArchiveInspector,
) {
    fun verify(apkFile: File, release: ReleaseInfo): ApkVerificationResult {
        if (!apkFile.isFile || apkFile.length() != release.sizeBytes) {
            return ApkVerificationResult.Invalid(UpdateFailureReason.VERIFICATION_SIZE_MISMATCH)
        }

        val actualSha256 = try {
            computeSha256Hex(apkFile)
        } catch (_: IOException) {
            return ApkVerificationResult.Invalid(UpdateFailureReason.VERIFICATION_INVALID_APK)
        }
        val expectedSha256 = release.sha256.lowercase(Locale.US)
        if (!MessageDigest.isEqual(actualSha256.toByteArray(Charsets.US_ASCII), expectedSha256.toByteArray(Charsets.US_ASCII))) {
            return ApkVerificationResult.Invalid(UpdateFailureReason.VERIFICATION_DIGEST_MISMATCH)
        }

        val archiveInfo = inspector.inspect(apkFile)
            ?: return ApkVerificationResult.Invalid(UpdateFailureReason.VERIFICATION_INVALID_APK)

        if (archiveInfo.packageName != installed.packageName) {
            return ApkVerificationResult.Invalid(UpdateFailureReason.VERIFICATION_PACKAGE_MISMATCH)
        }

        if (archiveInfo.versionCode != release.versionCode ||
            archiveInfo.versionCode <= installed.versionCode
        ) {
            return ApkVerificationResult.Invalid(UpdateFailureReason.VERIFICATION_VERSION_MISMATCH)
        }

        if (installed.signingCertSha256s.isEmpty() ||
            archiveInfo.signingCertSha256s.isEmpty() ||
            archiveInfo.signingCertSha256s != installed.signingCertSha256s
        ) {
            return ApkVerificationResult.Invalid(UpdateFailureReason.VERIFICATION_SIGNER_MISMATCH)
        }

        return ApkVerificationResult.Valid(archiveInfo)
    }

    companion object {
        internal fun computeSha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(8192)
            file.inputStream().use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().toLowerHex()
        }

        internal fun computeSha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).toLowerHex()

        private fun ByteArray.toLowerHex(): String {
            val chars = CharArray(size * 2)
            val alphabet = "0123456789abcdef"
            for (i in indices) {
                val value = this[i].toInt() and 0xFF
                chars[i * 2] = alphabet[value ushr 4]
                chars[i * 2 + 1] = alphabet[value and 0x0F]
            }
            return String(chars)
        }
    }
}
