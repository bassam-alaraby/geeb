package dev.geeb.wallet.update

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * Unique periodic worker reusing the same [UpdateController] instance as Settings → Updates.
 */
class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val runtime = UpdateRuntime.get(applicationContext)
        return when (runtime.controller.performAutomaticCheck()) {
            AutoCheckOutcome.UP_TO_DATE,
            AutoCheckOutcome.UPDATE_AVAILABLE,
            AutoCheckOutcome.SKIPPED_DISABLED,
            AutoCheckOutcome.SKIPPED_BUSY,
            -> Result.success()
            AutoCheckOutcome.FAILED -> Result.retry()
        }
    }
}

/**
 * Unique unmetered Wi-Fi download worker reusing the same download, verification, and staging
 * flow as manual updates. Never falls back to mobile data and never launches the installer.
 */
class UpdateDownloadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val runtime = UpdateRuntime.get(applicationContext)
        return when (runtime.controller.performAutomaticDownload()) {
            AutoDownloadOutcome.READY_TO_INSTALL,
            AutoDownloadOutcome.CANCELLED_DISABLED,
            AutoDownloadOutcome.NO_UPDATE,
            AutoDownloadOutcome.SKIPPED_BUSY,
            -> Result.success()
            AutoDownloadOutcome.WIFI_UNAVAILABLE ->
                if (runtime.controller.preferences.autoDownloadOnWifiEffective) {
                    Result.retry()
                } else {
                    Result.success()
                }
            AutoDownloadOutcome.FAILED -> Result.success()
        }
    }
}
