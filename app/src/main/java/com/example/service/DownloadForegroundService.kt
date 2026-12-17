package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity

class DownloadForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP_SERVICE) {
            isStartPending = false
            isServiceRunning = false
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (_: Throwable) {
            }
            stopSelf()
            return START_NOT_STICKY
        }

        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "Downloading media"
        val progress = intent?.getIntExtra(EXTRA_PROGRESS, 0) ?: 0
        val speed = intent?.getStringExtra(EXTRA_SPEED) ?: ""

        ensureNotificationChannel(this)
        val notification = buildNotification(this, title, progress, speed)
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        isServiceRunning = true
        isStartPending = false
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
        } catch (_: Throwable) {
            isServiceRunning = false
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isServiceRunning = false
        isStartPending = false
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "pulsetube_downloads_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START_DOWNLOAD = "com.example.action.START_DOWNLOAD"
        const val ACTION_STOP_SERVICE = "com.example.action.STOP_SERVICE"

        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_PROGRESS = "extra_progress"
        const val EXTRA_SPEED = "extra_speed"

        @Volatile
        var isServiceRunning: Boolean = false
            private set

        @Volatile
        private var isStartPending: Boolean = false

        @Volatile
        private var startPendingAtMs: Long = 0L

        @Volatile
        private var lastNotificationUpdateMs: Long = 0L

        private fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try {
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        "PulseTube Downloads",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = "Shows live background download progress and queue notifications"
                    }
                    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    manager?.createNotificationChannel(channel)
                } catch (_: Throwable) {
                }
            }
        }

        private fun buildNotification(
            context: Context,
            title: String,
            progress: Int,
            speed: String
        ): Notification {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val contentText = if (speed.isNotBlank()) "$progress% • $speed" else "$progress%"

            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(contentText)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setProgress(100, progress, false)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
        }

        @Synchronized
        fun start(context: Context, title: String, progress: Int, speed: String) {
            val now = System.currentTimeMillis()
            if (isServiceRunning) {
                if (now - lastNotificationUpdateMs < 1000L && progress in 1..99) return
                lastNotificationUpdateMs = now
                try {
                    ensureNotificationChannel(context)
                    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    manager?.notify(NOTIFICATION_ID, buildNotification(context, title, progress, speed))
                } catch (_: Throwable) {
                }
                return
            }

            if (isStartPending && (now - startPendingAtMs) < 5000L) {
                return
            }
            isStartPending = true
            startPendingAtMs = now
            lastNotificationUpdateMs = now

            try {
                val intent = Intent(context, DownloadForegroundService::class.java).apply {
                    action = ACTION_START_DOWNLOAD
                    putExtra(EXTRA_TITLE, title)
                    putExtra(EXTRA_PROGRESS, progress)
                    putExtra(EXTRA_SPEED, speed)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Throwable) {
                isStartPending = false
            }
        }

        @Synchronized
        fun stop(context: Context) {
            if (!isServiceRunning && !isStartPending) return
            try {
                if (isServiceRunning) {
                    val intent = Intent(context, DownloadForegroundService::class.java).apply {
                        action = ACTION_STOP_SERVICE
                    }
                    context.startService(intent)
                } else {
                    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    manager?.cancel(NOTIFICATION_ID)
                }
            } catch (_: Throwable) {
            } finally {
                isStartPending = false
            }
        }
    }
}
