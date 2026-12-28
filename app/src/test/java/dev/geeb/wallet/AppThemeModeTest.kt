package dev.geeb.wallet

import dev.geeb.wallet.data.ThemePreferencesStore
import dev.geeb.wallet.model.AppThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppThemeModeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun resolvesSystemLightAndDarkModesCorrectly() {
        assertFalse(AppThemeMode.SYSTEM.isDark(systemInDarkTheme = false))
        assertTrue(AppThemeMode.SYSTEM.isDark(systemInDarkTheme = true))

        assertFalse(AppThemeMode.LIGHT.isDark(systemInDarkTheme = false))
        assertFalse(AppThemeMode.LIGHT.isDark(systemInDarkTheme = true))

        assertTrue(AppThemeMode.DARK.isDark(systemInDarkTheme = false))
        assertTrue(AppThemeMode.DARK.isDark(systemInDarkTheme = true))
    }

    @Test
    fun defaultsToSystemPersistsExplicitChoicesAndFallsBackOnInvalidData() {
        val dir = tempFolder.newFolder("theme-prefs")
        val initialStore = ThemePreferencesStore(dir)
        assertEquals(AppThemeMode.SYSTEM, initialStore.load())

        initialStore.save(AppThemeMode.DARK)
        assertEquals(AppThemeMode.DARK, ThemePreferencesStore(dir).load())

        initialStore.save(AppThemeMode.LIGHT)
        assertEquals(AppThemeMode.LIGHT, ThemePreferencesStore(dir).load())

        initialStore.save(AppThemeMode.SYSTEM)
        assertEquals(AppThemeMode.SYSTEM, ThemePreferencesStore(dir).load())

        // Corrupt or unknown content falls back safely to System default.
        dir.resolve("theme_mode.pref").writeText("unexpected_value")
        assertEquals(AppThemeMode.SYSTEM, ThemePreferencesStore(dir).load())

        dir.resolve("theme_mode.pref").writeText("   ")
        assertEquals(AppThemeMode.SYSTEM, ThemePreferencesStore(dir).load())
    }
}
