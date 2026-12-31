package dev.geeb.wallet.update

import java.io.File
import java.io.IOException

/**
 * Manages app-private storage for update downloads.
 * Only verified complete APKs enter [stagedDir]; FileProvider exposes only [stagedDir].
 */
class UpdateStorage(private val rootDir: File) {
    val partialDir: File = File(rootDir, "partial")
    val stagedDir: File = File(rootDir, "staged")

    fun ensureDirectories() {
        if (!partialDir.exists() && !partialDir.mkdirs()) {
            throw IOException("Could not create partial update directory.")
        }
        if (!stagedDir.exists() && !stagedDir.mkdirs()) {
            throw IOException("Could not create staged update directory.")
        }
    }

    fun partialFileFor(release: ReleaseInfo): File {
        ensureDirectories()
        return File(partialDir, "geeb-${release.versionCode}.apk.part")
    }

    fun stagedFileFor(versionCode: Long): File {
        ensureDirectories()
        return File(stagedDir, "geeb-$versionCode.apk")
    }

    fun findStagedFile(versionCode: Long): File? {
        val file = File(stagedDir, "geeb-$versionCode.apk")
        return file.takeIf { it.isFile }
    }

    fun stageVerified(partialFile: File, release: ReleaseInfo): File {
        ensureDirectories()
        val destination = File(stagedDir, "geeb-${release.versionCode}.apk")
        val tempDestination = File(stagedDir, "geeb-${release.versionCode}.apk.staging")
        try {
            if (tempDestination.exists()) tempDestination.delete()
            if (!partialFile.renameTo(tempDestination)) {
                partialFile.copyTo(tempDestination, overwrite = true)
                partialFile.delete()
            }
            if (destination.exists()) destination.delete()
            if (!tempDestination.renameTo(destination)) {
                throw IOException("Failed to stage verified update APK.")
            }
            clearDirectory(partialDir)
            stagedDir.listFiles()?.forEach { file ->
                if (file.canonicalPath != destination.canonicalPath) {
                    file.delete()
                }
            }
            return destination
        } catch (e: Throwable) {
            tempDestination.delete()
            partialFile.delete()
            throw e
        }
    }

    fun clearPartials() {
        clearDirectory(partialDir)
    }

    fun cleanupSuperseded(installedVersionCode: Long) {
        clearDirectory(partialDir)
        stagedDir.listFiles()?.forEach { file ->
            val versionCode = parseStagedVersionCode(file.name)
            if (versionCode == null || versionCode <= installedVersionCode) {
                file.delete()
            }
        }
    }

    fun cleanupAll() {
        clearDirectory(partialDir)
        clearDirectory(stagedDir)
    }

    private fun clearDirectory(dir: File) {
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) child.deleteRecursively() else child.delete()
        }
    }

    private fun parseStagedVersionCode(name: String): Long? {
        val match = STAGED_NAME_REGEX.matchEntire(name) ?: return null
        return match.groupValues[1].toLongOrNull()
    }

    companion object {
        private val STAGED_NAME_REGEX = Regex("^geeb-([0-9]+)\\.apk$")
    }
}
