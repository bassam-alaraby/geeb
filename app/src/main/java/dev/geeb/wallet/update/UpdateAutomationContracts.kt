package dev.geeb.wallet.update

enum class AutoCheckOutcome {
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    FAILED,
    SKIPPED_DISABLED,
    SKIPPED_BUSY,
}

enum class AutoDownloadOutcome {
    READY_TO_INSTALL,
    WIFI_UNAVAILABLE,
    CANCELLED_DISABLED,
    NO_UPDATE,
    FAILED,
    SKIPPED_BUSY,
}

interface UpdateScheduler {
    fun schedulePeriodicChecks()
    fun cancelPeriodicChecks()
    fun enqueueAutoDownload(versionCode: Long)
    fun cancelAutoDownload()
    fun cancelAllAutomaticWork()
}

interface UpdateNotifier {
    fun showUpdateNotification(release: ReleaseInfo, stage: UpdateNotificationStage)
    fun clearUpdateNotification()
}
