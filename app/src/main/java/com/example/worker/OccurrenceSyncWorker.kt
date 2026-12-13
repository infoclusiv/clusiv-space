package com.example.worker

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.data.cloud.CloudSyncRepository
import com.example.data.database.ReminderDatabase
import com.example.util.RecurringOccurrenceCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock

class OccurrenceSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val uid = RecurringOccurrenceCoordinator.uid(applicationContext) ?: return Result.success()
        val db = ReminderDatabase.getDatabase(applicationContext)
        var failed = false
        val blockedSeries = mutableSetOf<String>()
        val pending = db.occurrenceTransferDao().forOwner(uid).filterNot { it.published }
        for (candidate in pending) {
            if (candidate.seriesCloudId in blockedSeries) continue
            try {
                RecurringOccurrenceCoordinator.mutex.withLock {
                    val item = db.occurrenceTransferDao().get(candidate.id) ?: return@withLock
                    if (item.published) return@withLock
                    check(RecurringOccurrenceCoordinator.uid(applicationContext) == item.ownerId)
                    val occurrence = if (item.hasOccurrence) db.reminderDao().getReminderByCloudId(item.id) else null
                    CloudSyncRepository(applicationContext).publishOccurrence(item, occurrence)
                    db.occurrenceTransferDao().markPublished(item.id)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("OccurrenceSyncWorker", "Occurrence transfer retained: ${candidate.id}", e)
                blockedSeries.add(candidate.seriesCloudId)
                failed = true
            }
        }
        return if (failed) Result.retry() else Result.success()
    }
}
