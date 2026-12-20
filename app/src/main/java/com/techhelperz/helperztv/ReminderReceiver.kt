package com.techhelperz.helperztv

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * Fired by the EPG guide's "Remind me" alarm, about a minute before a
 * programme starts. Shows a heads-up notification; tapping it opens
 * Helperz TV. POST_NOTIFICATIONS permission is requested by the parent;
 * posting is guarded so a missing permission never crashes.
 *
 * Manifest (parent adds):
 *   <receiver android:name=".ReminderReceiver" android:exported="false" />
 */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        try {
            val title = intent?.getStringExtra("title")?.takeIf { it.isNotBlank() }
                ?: "Programme"
            val channel = intent?.getStringExtra("channel")?.takeIf { it.isNotBlank() }
                ?: "Helperz TV"
            val startMs = intent?.getLongExtra("startMs", 0L) ?: 0L

            createChannel(context)

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val notificationId =
                (channel + "|" + title + "|" + startMs).hashCode() and 0x7fffffff
            val contentPending = PendingIntent.getActivity(
                context, notificationId, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val text = "$channel: $title"
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Programme starting")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setContentIntent(contentPending)
                .setAutoCancel(true)
                .build()

            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (e: SecurityException) {
            // POST_NOTIFICATIONS not granted: reminder silently skipped.
        } catch (e: Exception) {
            // Never crash from a reminder alarm.
        }
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID, "Programme reminders", NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Reminders for programmes you asked about in the EPG guide"
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "reminders"
    }
}
