package dev.geeb.wallet

import dev.geeb.wallet.update.ReleaseInfo
import dev.geeb.wallet.update.UpdateNotificationStage
import dev.geeb.wallet.update.UpdatePreferences
import dev.geeb.wallet.update.UpdatePreferencesStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UpdatePreferencesStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun defaultsToAutoCheckOnAndWifiAutoDownloadOff() {
        val store = UpdatePreferencesStore(tempFolder.newFolder("prefs-default"))
        val loaded = store.load()

        assertTrue(loaded.autoCheckEnabled)
        assertFalse(loaded.autoDownloadOnWifiEnabled)
        assertFalse(loaded.autoDownloadOnWifiEffective)
        assertFalse(loaded.notificationPermissionPromptShown)
        assertNull(loaded.lastNotifiedVersionCode)
        assertNull(loaded.lastNotifiedStage)
        assertNull(loaded.availableRelease)
    }

    @Test
    fun persistsChoicesNotificationStateAndCachedReleaseAcrossRestartAndRetainsWifiPreference() {
        val dir = tempFolder.newFolder("prefs-persist")
        val release = ReleaseInfo(
            versionCode = 3L,
            versionName = "1.1.0",
            tagName = "v1.1.0",
            downloadUrl = "https://github.com/bassam-alaraby/geeb/releases/download/v1.1.0/geeb.apk",
            sizeBytes = 2_345_678L,
            sha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            summary = "Line one \"quoted\"\\nLine two",
        )
        val first = UpdatePreferencesStore(dir)
        val saved = first.update {
            it.copy(
                autoCheckEnabled = false,
                autoDownloadOnWifiEnabled = true,
                notificationPermissionPromptShown = true,
                lastNotifiedVersionCode = 3L,
                lastNotifiedStage = UpdateNotificationStage.READY,
                availableRelease = release,
            )
        }
        assertFalse(saved.autoDownloadOnWifiEffective)

        val restarted = UpdatePreferencesStore(dir)
        val loaded = restarted.load()
        assertFalse(loaded.autoCheckEnabled)
        assertTrue(loaded.autoDownloadOnWifiEnabled)
        assertFalse(loaded.autoDownloadOnWifiEffective)
        assertTrue(loaded.notificationPermissionPromptShown)
        assertEquals(3L, loaded.lastNotifiedVersionCode)
        assertEquals(UpdateNotificationStage.READY, loaded.lastNotifiedStage)
        assertEquals(release, loaded.availableRelease)

        // Re-enabling automatic checks restores the remembered Wi-Fi preference.
        val restored = restarted.update { it.copy(autoCheckEnabled = true) }
        assertTrue(restored.autoCheckEnabled)
        assertTrue(restored.autoDownloadOnWifiEnabled)
        assertTrue(restored.autoDownloadOnWifiEffective)
    }

    @Test
    fun failsClosedWhenExistingPreferencesFileIsCorruptUnreadableOrInvalid() {
        val corruptCases = mapOf(
            "invalid-json" to "{not valid json",
            "wrong-schema" to """{"schemaVersion":99,"autoCheckEnabled":true,"autoDownloadOnWifiEnabled":true}""",
            "missing-auto-check" to """{"schemaVersion":1,"autoDownloadOnWifiEnabled":true}""",
            "invalid-auto-check" to """{"schemaVersion":1,"autoCheckEnabled":"yes","autoDownloadOnWifiEnabled":false}""",
            "invalid-auto-wifi" to """{"schemaVersion":1,"autoCheckEnabled":true,"autoDownloadOnWifiEnabled":"yes"}""",
            "non-object" to """[]""",
        )

        for ((name, raw) in corruptCases) {
            val dir = tempFolder.newFolder("prefs-corrupt-$name")
            File(dir, "update_preferences.json").writeText(raw)
            val loaded = UpdatePreferencesStore(dir).load()
            assertFalse("Case $name must fail closed with autoCheckEnabled=false", loaded.autoCheckEnabled)
            assertFalse("Case $name must fail closed with autoDownloadOnWifiEnabled=false", loaded.autoDownloadOnWifiEnabled)
            assertFalse("Case $name must not enable effective Wi-Fi download", loaded.autoDownloadOnWifiEffective)
        }

        // Unreadable existing path (directory where file is expected) also fails closed.
        val unreadableDir = tempFolder.newFolder("prefs-unreadable")
        File(unreadableDir, "update_preferences.json").mkdir()
        val unreadable = UpdatePreferencesStore(unreadableDir).load()
        assertFalse(unreadable.autoCheckEnabled)
        assertFalse(unreadable.autoDownloadOnWifiEnabled)
        assertFalse(unreadable.autoDownloadOnWifiEffective)
    }

    @Test
    fun updateAfterCorruptFileRecoversOnlyExplicitlyChangedField() {
        val dir = tempFolder.newFolder("prefs-corrupt-recover")
        File(dir, "update_preferences.json").writeText("{corrupt")

        val store = UpdatePreferencesStore(dir)
        val afterPrompt = store.update { it.copy(notificationPermissionPromptShown = true) }
        assertFalse(afterPrompt.autoCheckEnabled)
        assertFalse(afterPrompt.autoDownloadOnWifiEnabled)
        assertTrue(afterPrompt.notificationPermissionPromptShown)

        val reloaded = UpdatePreferencesStore(dir).load()
        assertFalse(reloaded.autoCheckEnabled)
        assertFalse(reloaded.autoDownloadOnWifiEnabled)
        assertTrue(reloaded.notificationPermissionPromptShown)
    }
}
