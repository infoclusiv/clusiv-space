package com.example.util

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.example.data.model.Reminder
import com.example.receiver.AlarmReceiver

object AlarmScheduler {
    private const val TAG = "AlarmScheduler"

    @SuppressLint("ScheduleExactAlarm")
    fun schedule(context: Context, reminder: Reminder, allowCatchUp: Boolean = false) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        // Check if the alarm is in the past
        if (!allowCatchUp && reminder.dateTimeMillis <= System.currentTimeMillis()) {
            Log.w(TAG, "Cannot schedule alarm in the past for reminder: ${reminder.id}")
            return
        }

        val trigger = maxOf(reminder.dateTimeMillis, System.currentTimeMillis() + 1000L)
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra("scheduledDueMillis", reminder.dateTimeMillis)
            putExtra("id", reminder.id)
            putExtra("title", reminder.title)
            putExtra("description", reminder.description)
            putExtra("category", reminder.category)
            putExtra("playAlarmSound", reminder.playAlarmSound)
        }

        val pendingIntent = PendingIntent.getBroadcast(
            context,
            reminder.id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        trigger,
                        pendingIntent
                    )
                    Log.d(TAG, "Successfully scheduled exact alarm for: ${reminder.title} at ${reminder.dateTimeMillis}")
                } else {
                    // Fallback to inexact or normal scheduling
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        trigger,
                        pendingIntent
                    )
                    Log.d(TAG, "Exact alarm permission missing. Fallback to setAndAllowWhileIdle for: ${reminder.title}")
                }
            } else {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    trigger,
                    pendingIntent
                )
                Log.d(TAG, "Scheduled alarm (SDK < S) for: ${reminder.title}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to schedule alarm", e)
        }
    }

    fun isScheduled(context: Context, reminderId: Int): Boolean {
        val intent = Intent(context, AlarmReceiver::class.java)
        return PendingIntent.getBroadcast(
            context,
            reminderId,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) != null
    }

    fun cancel(context: Context, reminder: Reminder) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, AlarmReceiver::class.java)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            reminder.id,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pendingIntent != null) {
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
            Log.d(TAG, "Canceled scheduled alarm for: ${reminder.id}")
        }
    }
}
