package dev.geeb.wallet.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.geeb.wallet.MainActivity
import dev.geeb.wallet.R

/**
 * Posts one non-intrusive update notification per release, updating it in place when the
 * verified APK is ready to install, and routing taps directly to Settings → Updates.
 */
class AndroidUpdateNotifier(private val context: Context) : UpdateNotifier {

    private val appContext = context.applicationContext
    private val notificationManager = NotificationManagerCompat.from(appContext)

    override fun showUpdateNotification(release: ReleaseInfo, stage: UpdateNotificationStage) {
        if (!canPostNotifications(appContext)) return
        ensureChannel()

        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_UPDATES, true)
        }
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            UPDATE_NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = when (stage) {
            UpdateNotificationStage.AVAILABLE ->
                appContext.getString(R.string.updates_notification_available_title, release.versionName)
            UpdateNotificationStage.READY ->
                appContext.getString(R.string.updates_notification_ready_title, release.versionName)
        }
        val body = when (stage) {
            UpdateNotificationStage.AVAILABLE ->
                appContext.getString(R.string.updates_notification_available_body)
            UpdateNotificationStage.READY ->
                appContext.getString(R.string.updates_notification_ready_body)
        }

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        // Cancel any stale notification if a newer version supersedes a previous release.
        if (lastPostedVersionCode != null && lastPostedVersionCode != release.versionCode) {
            notificationManager.cancel(UPDATE_NOTIFICATION_ID)
        }
        lastPostedVersionCode = release.versionCode

        try {
            notificationManager.notify(UPDATE_NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Permission may be revoked concurrently; indicator stays visible in Settings.
        }
    }

    override fun clearUpdateNotification() {
        lastPostedVersionCode = null
        notificationManager.cancel(UPDATE_NOTIFICATION_ID)
    }

    private fun ensureChannel() {
        val systemManager =
            appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            appContext.getString(R.string.updates_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = appContext.getString(R.string.updates_notification_channel_description)
            setShowBadge(false)
        }
        systemManager.createNotificationChannel(channel)
    }

    @Volatile
    private var lastPostedVersionCode: Long? = null

    companion object {
        const val EXTRA_OPEN_UPDATES = "dev.geeb.wallet.extra.OPEN_UPDATES"
        private const val CHANNEL_ID = "geeb_updates"
        private const val UPDATE_NOTIFICATION_ID = 2800

        fun canPostNotifications(context: Context): Boolean {
            val runtimeGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
            return runtimeGranted && NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

        fun needsRuntimePermission(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
    }
}
