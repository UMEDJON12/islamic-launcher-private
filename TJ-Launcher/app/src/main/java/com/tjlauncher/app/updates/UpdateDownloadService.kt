package com.tjlauncher.app.updates

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.format.Formatter
import com.tjlauncher.app.core.tr

/** Lightweight foreground service that keeps APK download alive and reports progress in the shade. */
class UpdateDownloadService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            if (active !== this@UpdateDownloadService) return
            try {
                if (UpdateManager.phase == UpdateManager.Phase.DOWNLOADING ||
                    UpdateManager.phase == UpdateManager.Phase.VERIFYING) {
                    manager(this@UpdateDownloadService).notify(NOTIFICATION_ID, buildNotification(this@UpdateDownloadService))
                    handler.postDelayed(this, 1000L)
                } else {
                    finish()
                }
            } catch (_: RuntimeException) {
                UpdateManager.backgroundFailed()
                finish()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            UpdateManager.cancel()
            if (active == null) stopSelf()
            return START_NOT_STICKY
        }
        if (UpdateManager.phase != UpdateManager.Phase.DOWNLOADING &&
            UpdateManager.phase != UpdateManager.Phase.VERIFYING) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ensureChannel(this)
            active = this
            val notification = buildNotification(this)
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            handler.removeCallbacks(tick)
            handler.postDelayed(tick, 1000L)
        } catch (_: RuntimeException) {
            UpdateManager.backgroundFailed()
            active = null
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        UpdateManager.backgroundFailed()
        finish()
    }

    private fun finish() {
        handler.removeCallbacks(tick)
        if (active === this) active = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        if (active === this) active = null
        super.onDestroy()
    }

    companion object {
        private const val ACTION_CANCEL = "com.tjlauncher.app.updates.CANCEL_DOWNLOAD"
        private const val CHANNEL_ID = "app_updates_progress"
        private const val NOTIFICATION_ID = 740103
        @Volatile private var active: UpdateDownloadService? = null

        private fun manager(c: Context) = c.getSystemService(NotificationManager::class.java)

        private fun ensureChannel(c: Context) {
            manager(c).createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    c.tr("Update download progress", "Прогресс загрузки обновления", "Раванди зеркашии навсозӣ"),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }

        private fun canPost(c: Context): Boolean {
            if (Build.VERSION.SDK_INT >= 33 &&
                c.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                return false
            }
            return manager(c).areNotificationsEnabled() &&
                manager(c).getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE &&
                manager(c).getNotificationChannel("app_updates")?.importance != NotificationManager.IMPORTANCE_NONE
        }

        private fun buildNotification(c: Context): Notification {
            val spec = UpdateManager.available
            val percent = UpdateManager.percent()
            val total = spec?.size ?: 0L
            val verifying = UpdateManager.phase == UpdateManager.Phase.VERIFYING
            val title = c.tr(
                "Downloading ${UpdateManager.APP_NAME} ${spec?.name.orEmpty()}",
                "Скачивание ${UpdateManager.APP_NAME} ${spec?.name.orEmpty()}",
                "Зеркашии ${UpdateManager.APP_NAME} ${spec?.name.orEmpty()}"
            ).trim()
            val detail = if (verifying) {
                c.tr("Verifying checksum and signature…", "Проверка контрольной суммы и подписи…", "Санҷиши суммаи назоратӣ ва имзо…")
            } else if (total > 0L) {
                "$percent% (" + Formatter.formatShortFileSize(c, UpdateManager.received) +
                    " / " + Formatter.formatShortFileSize(c, total) + ")"
            } else {
                "$percent%"
            }
            val open = PendingIntent.getActivity(
                c, 3,
                Intent(c, UpdatesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val cancel = PendingIntent.getService(
                c, 4,
                Intent(c, UpdateDownloadService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = Notification.Builder(c, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title)
                .setContentText(detail)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(100, percent, verifying)
                .setContentIntent(open)
            if (!verifying) {
                builder.addAction(
                    Notification.Action.Builder(
                        null,
                        c.tr("Cancel", "Отмена", "Бекор кардан"),
                        cancel
                    ).build()
                )
            }
            return builder.build()
        }

        fun start(c: Context): Boolean = try {
            canPost(c) && c.startForegroundService(Intent(c,UpdateDownloadService::class.java)) != null
        } catch (_: RuntimeException) { false }

        fun stop(c: Context) {
            val service = active
            if (service != null) {
                service.handler.post { service.finish() }
            } else {
                try { manager(c).cancel(NOTIFICATION_ID) } catch (_: RuntimeException) { }
            }
        }
    }
}
