package dev.geeb.wallet.update

import dev.geeb.wallet.data.writeFileAtomically
import java.io.File
import java.io.IOException

enum class UpdateNotificationStage {
    AVAILABLE,
    READY,
}

data class UpdatePreferences(
    val autoCheckEnabled: Boolean = true,
    val autoDownloadOnWifiEnabled: Boolean = false,
    val notificationPermissionPromptShown: Boolean = false,
    val lastNotifiedVersionCode: Long? = null,
    val lastNotifiedStage: UpdateNotificationStage? = null,
    val availableRelease: ReleaseInfo? = null,
) {
    val autoDownloadOnWifiEffective: Boolean
        get() = autoCheckEnabled && autoDownloadOnWifiEnabled
}

/**
 * Persists owner update preferences, notification deduplication markers, and the latest
 * discovered public release metadata in `noBackupFilesDir`. Never stores wallet data
 * or user/device/installation identifiers.
 */
class UpdatePreferencesStore(private val storageDir: File) {
    private val lock = Any()
    private val prefFile = File(storageDir, PREF_FILE_NAME)

    fun load(): UpdatePreferences = synchronized(lock) {
        if (!prefFile.exists()) return UpdatePreferences()
        return try {
            decode(prefFile.readText(Charsets.UTF_8))
        } catch (_: IOException) {
            FAIL_CLOSED_PREFERENCES
        } catch (_: SecurityException) {
            FAIL_CLOSED_PREFERENCES
        } catch (_: JsonParseException) {
            FAIL_CLOSED_PREFERENCES
        } catch (_: IllegalArgumentException) {
            FAIL_CLOSED_PREFERENCES
        }
    }

    fun save(preferences: UpdatePreferences): Unit = synchronized(lock) {
        if (!storageDir.exists() && !storageDir.mkdirs()) {
            throw IOException("Could not create update preferences directory.")
        }
        writeFileAtomically(prefFile, encode(preferences).toByteArray(Charsets.UTF_8))
    }

    fun update(transform: (UpdatePreferences) -> UpdatePreferences): UpdatePreferences = synchronized(lock) {
        val next = transform(load())
        save(next)
        next
    }

    private fun encode(prefs: UpdatePreferences): String = buildString {
        append('{')
        append("\"schemaVersion\":").append(SCHEMA_VERSION)
        append(",\"autoCheckEnabled\":").append(prefs.autoCheckEnabled)
        append(",\"autoDownloadOnWifiEnabled\":").append(prefs.autoDownloadOnWifiEnabled)
        append(",\"notificationPermissionPromptShown\":").append(prefs.notificationPermissionPromptShown)
        append(",\"lastNotifiedVersionCode\":").append(prefs.lastNotifiedVersionCode?.toString() ?: "null")
        append(",\"lastNotifiedStage\":")
        if (prefs.lastNotifiedStage != null) {
            appendJsonString(prefs.lastNotifiedStage.name)
        } else {
            append("null")
        }
        append(",\"availableRelease\":")
        val release = prefs.availableRelease
        if (release != null) {
            append('{')
            append("\"versionCode\":").append(release.versionCode)
            append(",\"versionName\":"); appendJsonString(release.versionName)
            append(",\"tagName\":"); appendJsonString(release.tagName)
            append(",\"downloadUrl\":"); appendJsonString(release.downloadUrl)
            append(",\"sizeBytes\":").append(release.sizeBytes)
            append(",\"sha256\":"); appendJsonString(release.sha256)
            append(",\"summary\":")
            if (release.summary != null) {
                appendJsonString(release.summary)
            } else {
                append("null")
            }
            append('}')
        } else {
            append("null")
        }
        append('}')
    }

    private fun decode(raw: String): UpdatePreferences {
        val obj = SimpleJson.parse(raw) as? Map<*, *>
            ?: throw IllegalArgumentException("Expected JSON object")
        val schemaVersion = obj["schemaVersion"] as? Long
            ?: throw IllegalArgumentException("Missing schemaVersion")
        if (schemaVersion != SCHEMA_VERSION) {
            throw IllegalArgumentException("Unsupported schemaVersion: $schemaVersion")
        }
        val autoCheckEnabled = obj["autoCheckEnabled"] as? Boolean
            ?: throw IllegalArgumentException("Invalid or missing autoCheckEnabled")
        val autoDownloadOnWifiEnabled = obj["autoDownloadOnWifiEnabled"] as? Boolean
            ?: throw IllegalArgumentException("Invalid or missing autoDownloadOnWifiEnabled")
        val promptShown = when (val value = obj["notificationPermissionPromptShown"]) {
            null -> false
            is Boolean -> value
            else -> throw IllegalArgumentException("Invalid notificationPermissionPromptShown")
        }
        val lastNotifiedVersionCode = when (val value = obj["lastNotifiedVersionCode"]) {
            null -> null
            is Long -> value
            else -> throw IllegalArgumentException("Invalid lastNotifiedVersionCode")
        }
        val lastNotifiedStage = when (val value = obj["lastNotifiedStage"]) {
            null -> null
            is String -> UpdateNotificationStage.entries.firstOrNull { it.name == value }
            else -> throw IllegalArgumentException("Invalid lastNotifiedStage")
        }
        val availableRelease = when (val value = obj["availableRelease"]) {
            null -> null
            is Map<*, *> -> decodeRelease(value)
            else -> throw IllegalArgumentException("Invalid availableRelease")
        }
        return UpdatePreferences(
            autoCheckEnabled = autoCheckEnabled,
            autoDownloadOnWifiEnabled = autoDownloadOnWifiEnabled,
            notificationPermissionPromptShown = promptShown,
            lastNotifiedVersionCode = lastNotifiedVersionCode,
            lastNotifiedStage = lastNotifiedStage,
            availableRelease = availableRelease,
        )
    }

    private fun decodeRelease(map: Map<*, *>): ReleaseInfo? {
        val versionCode = map["versionCode"] as? Long ?: return null
        val versionName = map["versionName"] as? String ?: return null
        val tagName = map["tagName"] as? String ?: return null
        val downloadUrl = map["downloadUrl"] as? String ?: return null
        val sizeBytes = map["sizeBytes"] as? Long ?: return null
        val sha256 = map["sha256"] as? String ?: return null
        if (versionCode <= 0L || sizeBytes <= 0L) return null
        val summary = when (val raw = map["summary"]) {
            null -> null
            is String -> raw
            else -> return null
        }
        return ReleaseInfo(
            versionCode = versionCode,
            versionName = versionName,
            tagName = tagName,
            downloadUrl = downloadUrl,
            sizeBytes = sizeBytes,
            sha256 = sha256,
            summary = summary,
        )
    }

    private fun StringBuilder.appendJsonString(value: String) {
        append('"')
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append("\\u")
                    append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }

    companion object {
        private const val PREF_FILE_NAME = "update_preferences.json"
        private const val SCHEMA_VERSION = 1L
        private val FAIL_CLOSED_PREFERENCES = UpdatePreferences(
            autoCheckEnabled = false,
            autoDownloadOnWifiEnabled = false,
        )
    }
}
