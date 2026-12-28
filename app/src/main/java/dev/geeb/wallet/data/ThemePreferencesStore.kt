package dev.geeb.wallet.data

import dev.geeb.wallet.model.AppThemeMode
import java.io.File
import java.io.IOException

private const val THEME_PREF_FILE_NAME = "theme_mode.pref"

/**
 * Offline-only storage for the selected [AppThemeMode] in `noBackupFilesDir`.
 * Kept completely separate from wallet fronts, payment envelopes, and authentication keys.
 */
class ThemePreferencesStore(private val storageDir: File) {
    private val lock = Any()
    private val prefFile = File(storageDir, THEME_PREF_FILE_NAME)

    fun load(): AppThemeMode = synchronized(lock) {
        if (!prefFile.exists()) return AppThemeMode.SYSTEM
        return try {
            AppThemeMode.fromStorageValue(prefFile.readText(Charsets.UTF_8))
        } catch (_: IOException) {
            AppThemeMode.SYSTEM
        }
    }

    fun save(mode: AppThemeMode) = synchronized(lock) {
        if (!storageDir.exists() && !storageDir.mkdirs()) {
            throw IOException("Could not create theme preferences directory.")
        }
        val tempFile = File(storageDir, "$THEME_PREF_FILE_NAME.tmp")
        try {
            tempFile.outputStream().use { out ->
                out.write(mode.storageValue.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            if (!tempFile.renameTo(prefFile)) {
                if (prefFile.exists()) prefFile.delete()
                if (!tempFile.renameTo(prefFile)) {
                    throw IOException("Failed to persist theme preference atomically.")
                }
            }
        } catch (e: Throwable) {
            tempFile.delete()
            throw e
        }
    }
}
