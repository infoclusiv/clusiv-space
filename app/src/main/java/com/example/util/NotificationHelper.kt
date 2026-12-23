package com.example.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.example.MainActivity

object NotificationHelper {
    const val CHANNEL_ID = "reminders_channel_id"
    const val ALARM_CHANNEL_ID = "reminders_alarm_channel_id"
    const val ACTION_DISMISS_ALARM = "com.example.action.DISMISS_ALARM"
    private const val CHANNEL_NAME = "Recordatorios de Eventos"
    private const val CHANNEL_DESC = "Canal para notificar recordatorios programados"
    private const val ALARM_CHANNEL_NAME = "Recordatorios con Alarma"
    private const val ALARM_CHANNEL_DESC = "Canal para notificar recordatorios con sonido de alarma"
    private const val PREFS_NAME = "notification_helper_prefs"

    fun getAlarmSoundUri(): Uri {
        return RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ?: Settings.System.DEFAULT_ALARM_ALERT_URI
    }

    fun markAsNotified(context: Context, id: Int, timestamp: Long = System.currentTimeMillis()) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putLong("last_notified_$id", timestamp).apply()
    }

    fun getLastNotifiedTime(context: Context, id: Int): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong("last_notified_$id", 0L)
    }

    fun clearNotified(context: Context, id: Int) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove("last_notified_$id").apply()
    }

    fun cancelNotification(context: Context, id: Int) {
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancel(id)
    }

    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = CHANNEL_DESC
                enableVibration(true)
                setShowBadge(true)
            }
            notificationManager.createNotificationChannel(channel)

            val alarmAudioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            val alarmChannel = NotificationChannel(
                ALARM_CHANNEL_ID,
                ALARM_CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = ALARM_CHANNEL_DESC
                enableVibration(true)
                vibrationPattern = longArrayOf(0L, 500L, 250L, 500L, 250L, 500L)
                setSound(getAlarmSoundUri(), alarmAudioAttributes)
                setShowBadge(true)
            }
            notificationManager.createNotificationChannel(alarmChannel)
        }
    }

    fun showNotification(
        context: Context,
        id: Int,
        title: String,
        message: String,
        category: String,
        playAlarmSound: Boolean = false
    ) {
        if (CategoryPauses.paused(category, CategoryPauses.read(context))) return
        // Ensure channels are created
        createNotificationChannel(context)

        // Mark this reminder occurrence as notified
        markAsNotified(context, id)

        // Intent to open MainActivity when tapped
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra("REMINDER_ID", id)
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val rescheduleIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            action = "com.example.action.RESCHEDULE"
            putExtra("REMINDER_ID", id)
        }

        val reschedulePendingIntent = PendingIntent.getActivity(
            context,
            id * 1000 + 1,
            rescheduleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val rescheduleAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_edit,
            "Reprogramar",
            reschedulePendingIntent
        ).build()

        val dismissIntent = Intent(context, com.example.receiver.AlarmReceiver::class.java).apply {
            action = ACTION_DISMISS_ALARM
            putExtra("id", id)
        }
        val dismissPendingIntent = PendingIntent.getBroadcast(
            context,
            id * 1000 + 3,
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Choose a suitable small icon
        val smallIcon = if (playAlarmSound) {
            android.R.drawable.ic_lock_idle_alarm
        } else {
            android.R.drawable.ic_dialog_info
        }

        val targetChannelId = if (playAlarmSound) ALARM_CHANNEL_ID else CHANNEL_ID
        val builder = NotificationCompat.Builder(context, targetChannelId)
            .setSmallIcon(smallIcon)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(pendingIntent)
            .setDeleteIntent(dismissPendingIntent)
            .setAutoCancel(true)

        if (playAlarmSound) {
            builder
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setSound(getAlarmSoundUri(), AudioManager.STREAM_ALARM)
                .setVibrate(longArrayOf(0L, 500L, 250L, 500L, 250L, 500L))
                .setDefaults(NotificationCompat.DEFAULT_LIGHTS)
        } else {
            builder
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
        }

        // Add actions if it is a reminder (not battery alert)
        if (id != 202020) {
            if (playAlarmSound) {
                val dismissAction = NotificationCompat.Action.Builder(
                    android.R.drawable.ic_lock_silent_mode,
                    "Silenciar",
                    dismissPendingIntent
                ).build()
                builder.addAction(dismissAction)
            }

            val completeIntent = Intent(context, com.example.receiver.AlarmReceiver::class.java).apply {
                action = "com.example.action.MARK_COMPLETED"
                putExtra("id", id)
            }
            val completePendingIntent = PendingIntent.getBroadcast(
                context,
                id * 1000 + 2,
                completeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val completeAction = NotificationCompat.Action.Builder(
                android.R.drawable.checkbox_on_background,
                if (playAlarmSound) "Completar" else "Marcar como completado",
                completePendingIntent
            ).build()

            builder.addAction(completeAction)
            builder.addAction(rescheduleAction)
        }

        val notification = builder.build().apply {
            if (playAlarmSound) {
                flags = flags or Notification.FLAG_INSISTENT
            }
        }

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(id, notification)
    }
}
