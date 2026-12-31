package dev.geeb.wallet.update

import android.content.Context
import java.io.File

/**
 * Process-wide owner of the shared [UpdateController] so WorkManager workers and the
 * Settings → Updates UI always share one lock, deduplicate overlapping requests, and react
 * immediately when automatic checks or Wi-Fi downloads are disabled mid-transfer.
 */
class UpdateRuntime private constructor(appContext: Context) {
    val controller: UpdateController

    init {
        val installedIdentity = readInstalledAppIdentity(appContext)
        controller = UpdateController(
            installedVersion = installedIdentity.appVersion,
            releaseSource = GitHubReleaseSource(expectedPackageName = installedIdentity.packageName),
            storage = UpdateStorage(File(appContext.filesDir, "updates")),
            apkDownloader = GitHubApkDownloader(availableSpaceBytes = androidStorageSpaceChecker()),
            apkVerifier = ApkVerifier(
                installed = installedIdentity,
                inspector = AndroidApkArchiveInspector(appContext),
            ),
            preferencesStore = UpdatePreferencesStore(appContext.noBackupFilesDir),
            scheduler = WorkManagerUpdateScheduler(appContext),
            notifier = AndroidUpdateNotifier(appContext),
            wifiMonitor = AndroidWifiNetworkMonitor(appContext),
        )
    }

    companion object {
        @Volatile
        private var instance: UpdateRuntime? = null

        fun get(context: Context): UpdateRuntime =
            instance ?: synchronized(this) {
                instance ?: UpdateRuntime(context.applicationContext).also { instance = it }
            }
    }
}
