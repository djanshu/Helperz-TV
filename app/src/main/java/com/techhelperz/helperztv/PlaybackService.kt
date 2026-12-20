package com.techhelperz.helperztv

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

/**
 * Foreground service that keeps background playback alive and shows the
 * playback notification. The player itself stays in PlayerActivity; this
 * service only holds the foreground state and forwards notification
 * button taps through [onPlayPause] / [onStopPlayback].
 *
 * Manifest (parent adds):
 *   <service android:name=".PlaybackService" android:exported="false"
 *       android:foregroundServiceType="mediaPlayback" />
 *   permissions: FOREGROUND_SERVICE, FOREGROUND_SERVICE_MEDIA_PLAYBACK,
 *   POST_NOTIFICATIONS.
 */
class PlaybackService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> {
                onPlayPause?.invoke()
                return START_STICKY
            }
            ACTION_STOP -> {
                onStopPlayback?.invoke()
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val extraTitle = intent?.getStringExtra(EXTRA_TITLE)
                if (!extraTitle.isNullOrBlank()) title = extraTitle
                createChannel()
                val notification = buildNotification()
                try {
                    if (Build.VERSION.SDK_INT >= 29) {
                        startForeground(
                            NOTIFICATION_ID, notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                        )
                    } else {
                        startForeground(NOTIFICATION_ID, notification)
                    }
                } catch (e: Exception) {
                    // Foreground start refused (e.g. started from background):
                    // playback itself is unaffected, just no notification.
                    stopSelf()
                    return START_NOT_STICKY
                }
                return START_STICKY
            }
        }
    }

    private fun stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (e: Exception) {
            // Best effort.
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID, "Playback", NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Helperz TV background play"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val playPausePending = servicePendingIntent(ACTION_PLAY_PAUSE, 1)
        val stopPending = servicePendingIntent(ACTION_STOP, 2)
        val shownTitle = title.ifBlank { "Helperz TV" }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(shownTitle)
            .setContentText("Helperz TV background play")
            .setContentIntent(contentPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_media_pause, "Play/Pause", playPausePending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending)
            .build()
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, PlaybackService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        const val ACTION_START = "com.techhelperz.helperztv.action.START_PLAYBACK"
        const val ACTION_STOP = "com.techhelperz.helperztv.action.STOP_PLAYBACK"
        const val ACTION_PLAY_PAUSE = "com.techhelperz.helperztv.action.PLAY_PAUSE"

        private const val EXTRA_TITLE = "title"
        private const val CHANNEL_ID = "playback"
        private const val NOTIFICATION_ID = 42

        /** Set by PlayerActivity; invoked from the notification buttons. */
        @Volatile
        var onPlayPause: (() -> Unit)? = null

        @Volatile
        var onStopPlayback: (() -> Unit)? = null

        @Volatile
        var title: String = ""

        fun start(context: Context, title: String) {
            this.title = title
            val intent = Intent(context, PlaybackService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TITLE, title)
            }
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                // Background-start restriction: playback continues without
                // the foreground notification rather than crashing.
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, PlaybackService::class.java))
            } catch (e: Exception) {
                // Best effort.
            }
        }
    }
}
