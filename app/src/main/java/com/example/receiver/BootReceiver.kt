package com.example.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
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

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == "android.intent.action.LOCKED_BOOT_COMPLETED" ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON"
        ) {
            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    checkMissedAndScheduleReminders(context.applicationContext)
                } catch (e: Exception) {
                    e.printStackTrace()
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    companion object {
        suspend fun checkMissedAndScheduleReminders(context: Context, forceReschedule: Boolean = true) {
            val db = ReminderDatabase.getDatabase(context)
            val dao = db.reminderDao()
            val currentTime = System.currentTimeMillis()
            val uncompleted = dao.getUncompletedReminders()

            for (reminder in uncompleted) {
                if (reminder.dateTimeMillis > currentTime) {
                    // Future reminder: schedule on boot or only if PendingIntent is missing on app launch
                    if (forceReschedule || !AlarmScheduler.isScheduled(context, reminder.id)) {
                        AlarmScheduler.schedule(context, reminder)
                    }
                } else {
                    // Scheduled time has passed (e.g. while the phone was off or discharged)
                    val lastNotified = NotificationHelper.getLastNotifiedTime(context, reminder.id)
                    val wasMissed = lastNotified < reminder.dateTimeMillis
                    val isWithinRecentWindow = (currentTime - reminder.dateTimeMillis) < (7L * 24 * 60 * 60 * 1000L) // within 7 days

                    if (reminder.recurrenceType != "ONCE") {
                        if (wasMissed && isWithinRecentWindow) {
                            NotificationHelper.showNotification(
                                context,
                                reminder.id,
                                reminder.title,
                                reminder.description,
                                reminder.category,
                                playAlarmSound = reminder.playAlarmSound
                            )
                        }
                        val nextTime = com.example.data.model.calculateNextOccurrence(
                            reminder.dateTimeMillis,
                            reminder.recurrenceType,
                            reminder.recurrenceDaysOfWeek,
                            reminder.recurrenceDayOfMonth,
                            reminder.recurrenceTimes,
                            reminder.includeOnHolidays
                        )
                        val updated = reminder.copy(dateTimeMillis = nextTime, isCompleted = false)
                        dao.updateReminder(updated)
                        AlarmScheduler.schedule(context, updated)
                        if (updated.cloudId.isNotBlank() && FirebaseApp.getApps(context).isNotEmpty()) {
                            val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
                            if (uid != null) {
                                runCatching {
                                    CloudSyncRepository(context.applicationContext).updateReminderStatus(
                                        userId = uid,
                                        cloudId = updated.cloudId,
                                        isCompleted = updated.isCompleted,
                                        dateTimeMillis = updated.dateTimeMillis
                                    )
                                }
                            }
                        }
                    } else {
                        if (wasMissed && isWithinRecentWindow) {
                            // Show the missed notification now that the phone is on
                            NotificationHelper.showNotification(
                                context,
                                reminder.id,
                                reminder.title,
                                reminder.description,
                                reminder.category,
                                playAlarmSound = reminder.playAlarmSound
                            )
                        }
                    }
                }
            }
        }
    }
}
