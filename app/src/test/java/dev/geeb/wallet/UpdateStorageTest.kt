package dev.geeb.wallet

import dev.geeb.wallet.update.ReleaseInfo
import dev.geeb.wallet.update.UpdateStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateStorageTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun release(versionCode: Long) = ReleaseInfo(
        versionCode = versionCode,
        versionName = "1.$versionCode.0",
        tagName = "v1.$versionCode.0",
        downloadUrl = "https://github.com/bassam-alaraby/geeb/releases/download/v1.$versionCode.0/geeb.apk",
        sizeBytes = 10L,
        sha256 = "ab".repeat(32),
    )

    @Test
    fun stagesCompleteFileAtomicallyUnderStagedDirAndRemovesPartialAndSupersededFiles() {
        val storage = UpdateStorage(tempFolder.newFolder("updates"))
        val olderPart = storage.partialFileFor(release(2L))
        olderPart.writeBytes("old-part".toByteArray())
        val olderStaged = storage.stageVerified(olderPart, release(2L))
        assertTrue(olderStaged.isFile)
        assertEquals(storage.stagedDir, olderStaged.parentFile)
        assertFalse(olderPart.exists())

        val newPart = storage.partialFileFor(release(3L))
        newPart.writeBytes("new-apk-ok".toByteArray())
        val strayPartial = storage.partialFileFor(release(99L))
        strayPartial.writeBytes("stray".toByteArray())

        val newStaged = storage.stageVerified(newPart, release(3L))
        assertTrue(newStaged.isFile)
        assertEquals("new-apk-ok", newStaged.readText())
        assertFalse(olderStaged.exists())
        assertFalse(newPart.exists())
        assertFalse(strayPartial.exists())
        assertEquals(listOf(newStaged), storage.stagedDir.listFiles()?.toList().orEmpty())
        assertTrue(storage.partialDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun cleanupSupersededRemovesPartialsAndAnyStagedVersionNotNewerThanInstalled() {
        val storage = UpdateStorage(tempFolder.newFolder("updates"))
        val partial = storage.partialFileFor(release(4L))
        partial.writeBytes("partial".toByteArray())
        val stagedCurrent = storage.stageVerified(partial, release(3L))
        val newPartial = storage.partialFileFor(release(4L))
        newPartial.writeBytes("in-flight".toByteArray())

        storage.cleanupSuperseded(installedVersionCode = 3L)

        assertFalse(stagedCurrent.exists())
        assertFalse(newPartial.exists())
        assertNull(storage.findStagedFile(3L))

        val newerPartial = storage.partialFileFor(release(5L))
        newerPartial.writeBytes("valid-new".toByteArray())
        val stagedNewer = storage.stageVerified(newerPartial, release(5L))
        val leftoverPart = storage.partialFileFor(release(6L))
        leftoverPart.writeBytes("leftover".toByteArray())

        storage.cleanupSuperseded(installedVersionCode = 4L)

        assertTrue(stagedNewer.exists())
        assertFalse(leftoverPart.exists())
    }
}
