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
            val pendingResult: PendingResult? = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    checkMissedAndScheduleReminders(context.applicationContext)
                } catch (e: Exception) {
                    e.printStackTrace()
                } finally {
                    pendingResult?.finish()
                }
            }
        }
    }

    companion object {
        suspend fun checkMissedAndScheduleReminders(context: Context, forceReschedule: Boolean = true) {
            val db = ReminderDatabase.getDatabase(context)
            val dao = db.reminderDao()
            val now = System.currentTimeMillis()
            com.example.util.RecurringOccurrenceCoordinator.enqueue(context)
            for (initial in dao.getUncompletedReminders()) {
                var current = dao.getReminderById(initial.id) ?: continue
                if (current.isCompleted) continue
                if (current.dateTimeMillis > now) {
                    if (forceReschedule || !AlarmScheduler.isScheduled(context, current.id)) {
                        AlarmScheduler.schedule(context, current)
                    }
                    continue
                }
                if (current.recurrenceType != "ONCE") {
                    // Retain the stored due occurrence even after a reboot; catch up at most
                    // 100 per pass. The scheduler continues catch-up if more remain.
                    var latest: com.example.data.model.Reminder? = null
                    var splitCount = 0
                    for (attempt in 0 until 100) {
                        if (current.dateTimeMillis > now) break
                        val split = com.example.util.RecurringOccurrenceCoordinator.split(
                            context, current.id, current.dateTimeMillis, scheduleAndEnqueue = false
                        ) ?: break
                        splitCount++
                        if (split.occurrence != null) latest = split.occurrence
                        current = split.next
                    }
                    if (splitCount > 0) {
                        val canCatchUp = current.cloudId.isBlank() || com.example.util.RecurringOccurrenceCoordinator.uid(context) != null
                        if (current.dateTimeMillis > System.currentTimeMillis() || canCatchUp) {
                            AlarmScheduler.schedule(context, current, allowCatchUp = canCatchUp)
                        }
                        com.example.util.RecurringOccurrenceCoordinator.enqueue(context)
                    }
                    latest?.let {
                        if (!it.isCompleted && now - it.dateTimeMillis < 7L * 24 * 60 * 60 * 1000) {
                            NotificationHelper.showNotification(context, it.id, it.title, it.description, it.category, it.playAlarmSound)
                        }
                    }
                } else {
                    // Ordinary overdue reminders, including materialized occurrences, remain pending.
                    val missed = NotificationHelper.getLastNotifiedTime(context, current.id) < current.dateTimeMillis
                    val recent = now - current.dateTimeMillis < 7L * 24 * 60 * 60 * 1000
                    if (missed && recent && (current.includeOnHolidays ||
                            !com.example.util.ColombiaHolidays.isHoliday(current.dateTimeMillis))) {
                        NotificationHelper.showNotification(context, current.id, current.title, current.description, current.category, current.playAlarmSound)
                    }
                }
            }
        }
    }
}
