package com.example.receiver

import com.example.data.model.completedAt
import com.example.data.model.afterDays
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.example.data.cloud.CloudSyncRepository
import com.example.data.database.ReminderDatabase
import com.example.util.AlarmScheduler
import com.example.util.ColombiaHolidays
import com.example.util.NotificationHelper
import com.example.util.RecurringOccurrenceCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("id", -1)
        if (id == -1) return
        val app = context.applicationContext
        if (intent.action == NotificationHelper.ACTION_DISMISS_ALARM) {
            NotificationHelper.cancelNotification(app, id)
            return
        }
        val pending: PendingResult? = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = ReminderDatabase.getDatabase(app).reminderDao()
                val reminder = dao.getReminderById(id) ?: return@launch
                if (intent.action == "com.example.action.MARK_COMPLETED") {
                    // Legacy notifications addressed to a series are ambiguous. Never complete the next firing.
                    if (reminder.recurrenceType != "ONCE") {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(app, "Abre Recordatorios y completa la ocurrencia correspondiente.", Toast.LENGTH_LONG).show()
                        }
                        return@launch
                    }
                    if (!RecurringOccurrenceCoordinator.setPendingCompletion(app, reminder, true)) {
                        val uid = RecurringOccurrenceCoordinator.uid(app)
                        val activeScope = com.example.util.AccountSwitchGuard.activeCloudUid(app)
                        if (reminder.cloudId.isNotBlank() && uid != null && activeScope != null && activeScope != uid) {
                            return@launch
                        }
                        if (reminder.afterDays > 0 && reminder.dateTimeMillis > System.currentTimeMillis()) return@launch
                        val updated = reminder.completedAt(System.currentTimeMillis())
                        dao.updateReminder(updated)
                        if (uid != null && updated.cloudId.isNotBlank()) {
                            // Firestore queues ordinary status writes offline; do not hold the broadcast open.
                            CloudSyncRepository(app).queueCompletion(uid, updated.cloudId, updated.isCompleted, updated.dateTimeMillis.takeUnless { updated.isCompleted })
                        }
                    }
                    if (reminder.afterDays > 0) {
                        dao.getReminderById(id)?.let { AlarmScheduler.schedule(app, it) }
                    } else AlarmScheduler.cancel(app, reminder)
                    NotificationHelper.cancelNotification(app, id)
                    com.example.widget.VoiceReminderWidgetProvider.updateAllWidgets(app)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(app, "Completado: ${reminder.title}", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }

                val now = System.currentTimeMillis()
                val expectedDue = intent.getLongExtra("scheduledDueMillis", reminder.dateTimeMillis)
                if (reminder.isCompleted || expectedDue != reminder.dateTimeMillis) return@launch
                if (expectedDue > now) {
                    AlarmScheduler.schedule(app, reminder, allowCatchUp = false)
                    return@launch
                }
                val target = if (reminder.recurrenceType != "ONCE") {
                    val split = RecurringOccurrenceCoordinator.split(app, id, expectedDue)
                    if (split == null) {
                        val latest = dao.getReminderById(id)
                        val canCatchUp = latest != null && (latest.cloudId.isBlank() || RecurringOccurrenceCoordinator.uid(app) != null)
                        if (latest != null && !latest.isCompleted &&
                            latest.recurrenceType != "ONCE" &&
                            (latest.dateTimeMillis > System.currentTimeMillis() || canCatchUp)) {
                            AlarmScheduler.schedule(app, latest, allowCatchUp = canCatchUp)
                        }
                        return@launch
                    }
                    com.example.widget.VoiceReminderWidgetProvider.updateAllWidgets(app)
                    split.occurrence ?: return@launch
                } else {
                    if (!reminder.includeOnHolidays && ColombiaHolidays.isHoliday(expectedDue)) return@launch
                    reminder
                }
                // Keep overdue occurrences, but don't sound a delayed alarm outside the window.
                if (reminder.recurrenceType == "DAILY") {
                    com.example.data.model.intervalWindow(reminder.recurrenceDaysOfWeek)?.let { (start, end) ->
                        val clock = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date())
                        val allowed = if (start <= end) clock in start..end else clock >= start || clock <= end
                        if (!allowed) return@launch
                    }
                }
                if (!target.isCompleted) {
                    NotificationHelper.showNotification(
                        app, target.id, target.title, target.description, target.category, target.playAlarmSound
                    )
                }
            } catch (e: Exception) {
                android.util.Log.e("AlarmReceiver", "Reminder action failed", e)
            } finally {
                pending?.finish()
            }
        }
    }
}
