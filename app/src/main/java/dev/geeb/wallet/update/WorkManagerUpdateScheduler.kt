package dev.geeb.wallet.update

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/**
 * Schedules unique WorkManager jobs for roughly daily release checks and unmetered Wi-Fi
 * automatic downloads. Carries only public release version codes — never wallet data or IDs.
 */
class WorkManagerUpdateScheduler(context: Context) : UpdateScheduler {

    private val workManager = WorkManager.getInstance(context.applicationContext)

    override fun schedulePeriodicChecks() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(
            CHECK_INTERVAL_HOURS,
            TimeUnit.HOURS,
        )
            .setConstraints(constraints)
            .setInitialDelay(CHECK_INTERVAL_HOURS, TimeUnit.HOURS)
            .build()
        workManager.enqueueUniquePeriodicWork(
            PERIODIC_CHECK_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    override fun cancelPeriodicChecks() {
        workManager.cancelUniqueWork(PERIODIC_CHECK_WORK_NAME)
    }

    override fun enqueueAutoDownload(versionCode: Long) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .build()
        val request = OneTimeWorkRequestBuilder<UpdateDownloadWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(KEY_VERSION_CODE to versionCode))
            .build()
        workManager.enqueueUniqueWork(
            AUTO_DOWNLOAD_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    override fun cancelAutoDownload() {
        workManager.cancelUniqueWork(AUTO_DOWNLOAD_WORK_NAME)
    }

    override fun cancelAllAutomaticWork() {
        cancelPeriodicChecks()
        cancelAutoDownload()
    }

    companion object {
        const val PERIODIC_CHECK_WORK_NAME = "geeb_periodic_update_check"
        const val AUTO_DOWNLOAD_WORK_NAME = "geeb_auto_wifi_download"
        const val KEY_VERSION_CODE = "version_code"
        private const val CHECK_INTERVAL_HOURS = 24L
    }
}
