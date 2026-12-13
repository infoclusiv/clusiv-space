package com.example.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.example.data.cloud.CloudSyncRepository
import com.example.data.database.ReminderDatabase
import com.example.util.AlarmScheduler
import com.example.util.NotificationHelper
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("id", -1)
        if (id == -1) return

        if (intent.action == NotificationHelper.ACTION_DISMISS_ALARM) {
            NotificationHelper.cancelNotification(context.applicationContext, id)
            return
        }

        if (intent.action == "com.example.action.MARK_COMPLETED") {
            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val db = ReminderDatabase.getDatabase(context.applicationContext)
                    val dao = db.reminderDao()
                    val reminder = dao.getReminderById(id)
                    if (reminder != null) {
                        if (reminder.recurrenceType == "ONCE") {
                            val updated = reminder.copy(isCompleted = true)
                            dao.updateReminder(updated)
                            AlarmScheduler.cancel(context.applicationContext, reminder)
                            syncStatusToCloud(context.applicationContext, updated)
                        }
                    }
                    NotificationHelper.cancelNotification(context.applicationContext, id)
                    withContext(Dispatchers.Main) {
                        val label = if (reminder?.type == "TASK") "Tarea completada" else "Recordatorio completado"
                        val msg = if (!reminder?.title.isNullOrBlank()) "$label: ${reminder?.title}" else label
                        Toast.makeText(context.applicationContext, msg, Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                } finally {
                    pendingResult.finish()
                }
            }
            return
        }

        val title = intent.getStringExtra("title") ?: "Recordatorio"
        val description = intent.getStringExtra("description") ?: "Tienes un evento programado"
        val category = intent.getStringExtra("category") ?: "General"

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = ReminderDatabase.getDatabase(context.applicationContext)
                val dao = db.reminderDao()
                val reminder = dao.getReminderById(id)
                val now = System.currentTimeMillis()
                val isHoliday = com.example.util.ColombiaHolidays.isHoliday(now)

                if (reminder != null && !reminder.includeOnHolidays && isHoliday) {
                    // Omit notification because today is a Colombian holiday and reminder excluded holidays
                    android.util.Log.d("AlarmReceiver", "Omitiendo recordatorio '${reminder.title}' por ser festivo en Colombia")
                    if (reminder.recurrenceType != "ONCE") {
                        val nextTime = com.example.data.model.calculateNextOccurrence(
                            reminder.dateTimeMillis,
                            reminder.recurrenceType,
                            reminder.recurrenceDaysOfWeek,
                            reminder.recurrenceDayOfMonth,
                            reminder.recurrenceTimes,
                            reminder.includeOnHolidays
                        )
                        val updated = reminder.copy(
                            dateTimeMillis = nextTime,
                            isCompleted = false
                        )
                        dao.updateReminder(updated)
                        AlarmScheduler.schedule(context.applicationContext, updated)
                        syncStatusToCloud(context.applicationContext, updated)
                    } else {
                        val updated = reminder.copy(isCompleted = true)
                        dao.updateReminder(updated)
                        syncStatusToCloud(context.applicationContext, updated)
                    }
                    return@launch
                }

                val playAlarmSound = reminder?.playAlarmSound
                    ?: intent.getBooleanExtra("playAlarmSound", false)

                // 1. Show the user notification push in notification tray
                NotificationHelper.showNotification(
                    context = context,
                    id = id,
                    title = title,
                    message = description,
                    category = category,
                    playAlarmSound = playAlarmSound
                )

                // 2. Schedule next recurrence in Room database if recurring
                if (reminder != null) {
                    if (reminder.recurrenceType != "ONCE") {
                        val nextTime = com.example.data.model.calculateNextOccurrence(
                            reminder.dateTimeMillis,
                            reminder.recurrenceType,
                            reminder.recurrenceDaysOfWeek,
                            reminder.recurrenceDayOfMonth,
                            reminder.recurrenceTimes,
                            reminder.includeOnHolidays
                        )
                        val updated = reminder.copy(
                            dateTimeMillis = nextTime,
                            isCompleted = false
                        )
                        dao.updateReminder(updated)
                        AlarmScheduler.schedule(context.applicationContext, updated)
                        syncStatusToCloud(context.applicationContext, updated)
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun syncStatusToCloud(appContext: Context, reminder: com.example.data.model.Reminder) {
        if (reminder.cloudId.isBlank()) return
        if (FirebaseApp.getApps(appContext).isEmpty()) return
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull() ?: return
        runCatching {
            CloudSyncRepository(appContext).updateReminderStatus(
                userId = uid,
                cloudId = reminder.cloudId,
                isCompleted = reminder.isCompleted,
                dateTimeMillis = reminder.dateTimeMillis
            )
        }
    }
}
