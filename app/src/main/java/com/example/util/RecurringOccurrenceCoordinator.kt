package com.example.util

import android.content.Context
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.data.database.ReminderDatabase
import com.example.data.model.OccurrenceIdentity
import com.example.data.model.OccurrenceTransfer
import com.example.data.model.Reminder
import com.example.data.model.calculateNextOccurrence
import com.example.worker.OccurrenceSyncWorker
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.auth
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object RecurringOccurrenceCoordinator {
    val mutex = Mutex()

    fun uid(context: Context): String? =
        if (FirebaseApp.getApps(context).isEmpty()) null
        else runCatching { Firebase.auth.currentUser?.uid }.getOrNull()

    data class Split(val occurrence: Reminder?, val next: Reminder)

    /** Atomically retain the due occurrence and advance the series in Room, before notifying. */
    suspend fun split(
        context: Context,
        localId: Int,
        expectedDue: Long,
        scheduleAndEnqueue: Boolean = true
    ): Split? = mutex.withLock {
        val db = ReminderDatabase.getDatabase(context)
        val result = db.withTransaction {
            val dao = db.reminderDao()
            val series = dao.getReminderById(localId) ?: return@withTransaction null
            if (series.isCompleted || series.recurrenceType == "ONCE" ||
                series.dateTimeMillis != expectedDue || expectedDue > System.currentTimeMillis()
            ) return@withTransaction null
            val owner = uid(context)
            // Do not advance a cloud-owned record while its account is unavailable or mismatched.
            val activeScope = AccountSwitchGuard.activeCloudUid(context)
            if (owner != null && activeScope != null && activeScope != owner) return@withTransaction null
            if (series.cloudId.isNotBlank() && owner == null) return@withTransaction null
            val nextMillis = calculateNextOccurrence(
                expectedDue, series.recurrenceType, series.recurrenceDaysOfWeek,
                series.recurrenceDayOfMonth, series.recurrenceTimes, series.includeOnHolidays,
                referenceTimeMillis = expectedDue
            )
            check(nextMillis > expectedDue) { "Recurrence did not advance" }
            val skip = !series.includeOnHolidays && ColombiaHolidays.isHoliday(expectedDue)
            val occurrenceId = if (series.cloudId.isBlank()) "" else
                OccurrenceIdentity.of(series.cloudId, expectedDue)
            val occurrence = if (skip) null else {
                val previous = if (occurrenceId.isBlank()) null else dao.getReminderByCloudId(occurrenceId)
                previous ?: series.copy(
                    id = 0, recurrenceType = "ONCE", recurrenceDaysOfWeek = "",
                    recurrenceDayOfMonth = 0, recurrenceTimes = "", isCompleted = false,
                    cloudId = occurrenceId
                ).let { it.copy(id = dao.insertReminder(it).toInt()) }
            }
            val next = series.copy(dateTimeMillis = nextMillis, isCompleted = false)
            if (occurrenceId.isNotBlank() && owner != null) {
                db.occurrenceTransferDao().insert(OccurrenceTransfer(
                    occurrenceId, owner, series.cloudId, expectedDue, nextMillis, !skip,
                    series.recurrenceType, series.recurrenceDaysOfWeek, series.recurrenceDayOfMonth,
                    series.recurrenceTimes, series.includeOnHolidays
                ))
            }
            dao.updateReminder(next)
            Split(occurrence, next)
        }
        if (result != null && scheduleAndEnqueue) {
            AlarmScheduler.schedule(context, result.next, allowCatchUp = true)
            enqueue(context)
        }
        result
    }

    fun enqueue(context: Context) {
        if (uid(context) == null) return
        val request = OneTimeWorkRequestBuilder<OccurrenceSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "occurrence-sync-v1", ExistingWorkPolicy.APPEND_OR_REPLACE, request
        )
    }

    suspend fun setPendingCompletion(context: Context, item: Reminder, completed: Boolean): Boolean =
        mutex.withLock {
            val db = ReminderDatabase.getDatabase(context)
            val transfer = db.occurrenceTransferDao().get(item.cloudId) ?: return@withLock false
            if (transfer.ownerId != uid(context) || !transfer.hasOccurrence) return@withLock false
            db.withTransaction {
                val current = db.reminderDao().getReminderById(item.id) ?: error("Occurrence missing")
                db.reminderDao().updateReminder(current.copy(isCompleted = completed))
                db.occurrenceTransferDao().setCompletion(transfer.id, completed)
            }
            if (completed) NotificationHelper.cancelNotification(context, item.id)
            if (!OccurrenceConflictStore.hasConflict(context, transfer.id)) {
                enqueue(context)
            }
            true
        }

    suspend fun isProtected(context: Context, id: String): Boolean {
        if (id.isBlank()) return false
        return ReminderDatabase.getDatabase(context).occurrenceTransferDao().isProtected(id)
    }

    suspend fun consumeConflictTransfer(context: Context, transferId: String): Pair<OccurrenceTransfer, Reminder?>? =
        mutex.withLock {
            val db = ReminderDatabase.getDatabase(context)
            val transfer = db.occurrenceTransferDao().get(transferId)
            val occurrence = if (transfer?.hasOccurrence == true) {
                db.reminderDao().getReminderByCloudId(transfer.id)
            } else {
                null
            }
            if (transfer != null) {
                db.occurrenceTransferDao().delete(transferId)
            }
            OccurrenceConflictStore.remove(context, transferId)
            transfer?.let { it to occurrence }
        }
}
