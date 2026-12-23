package com.example.worker

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.data.cloud.CloudSyncRepository
import com.example.data.database.ReminderDatabase
import com.example.util.OccurrenceConflict
import com.example.util.OccurrenceConflictStore
import com.example.util.RecurringOccurrenceCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock

class OccurrenceSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val uid = RecurringOccurrenceCoordinator.uid(applicationContext) ?: return Result.success()
        com.example.util.AccountSwitchGuard.ensureAccountScope(applicationContext, uid)
        val db = ReminderDatabase.getDatabase(applicationContext)
        OccurrenceConflictStore.load(applicationContext)
        var transientFailure = false
        val blockedSeries = mutableSetOf<String>()
        val pending = db.occurrenceTransferDao().forOwner(uid).filterNot { it.published }
        for (candidate in pending) {
            if (RecurringOccurrenceCoordinator.uid(applicationContext) != uid) break
            if (candidate.seriesCloudId in blockedSeries) continue
            if (OccurrenceConflictStore.hasConflict(applicationContext, candidate.id)) {
                blockedSeries.add(candidate.seriesCloudId)
                continue
            }
            try {
                // Never hold the alarm/Room mutex during network I/O.
                val snapshot = RecurringOccurrenceCoordinator.mutex.withLock {
                    val item = db.occurrenceTransferDao().get(candidate.id) ?: return@withLock null
                    if (item.published) return@withLock null
                    check(RecurringOccurrenceCoordinator.uid(applicationContext) == item.ownerId)
                    item to if (item.hasOccurrence) db.reminderDao().getReminderByCloudId(item.id) else null
                } ?: continue
                CloudSyncRepository(applicationContext).publishOccurrence(snapshot.first, snapshot.second)
                OccurrenceConflictStore.remove(applicationContext, candidate.id)
                RecurringOccurrenceCoordinator.mutex.withLock {
                    // A user may have completed/reopened it while the transaction ran.
                    // Keep it pending if the completion override changed.
                    val latest = db.occurrenceTransferDao().get(candidate.id)
                    if (latest == snapshot.first) db.occurrenceTransferDao().markPublished(candidate.id)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (conflict: CloudSyncRepository.OccurrenceConflictException) {
                RecurringOccurrenceCoordinator.mutex.withLock {
                    // A concurrent server snapshot may already have retired this transfer.
                    if (db.occurrenceTransferDao().get(candidate.id) != candidate) return@withLock
                    Log.w("OccurrenceSyncWorker", "Occurrence conflict retained: ${candidate.id}", conflict)
                    OccurrenceConflictStore.record(
                        applicationContext,
                        OccurrenceConflict(
                            transferId = candidate.id,
                            seriesCloudId = candidate.seriesCloudId,
                            ownerId = candidate.ownerId,
                            reason = conflict.message ?: "Conflicto de sincronización en serie recurrente.",
                            detectedAtMillis = System.currentTimeMillis()
                        )
                    )
                    blockedSeries.add(candidate.seriesCloudId)
                }
            } catch (e: Exception) {
                if (RecurringOccurrenceCoordinator.uid(applicationContext) != candidate.ownerId) {
                    Log.i("OccurrenceSyncWorker", "Session switched before publishing ${candidate.id}; stopping worker")
                    break
                }
                Log.e("OccurrenceSyncWorker", "Occurrence transfer retained: ${candidate.id}", e)
                blockedSeries.add(candidate.seriesCloudId)
                transientFailure = true
            }
        }
        return if (transientFailure) Result.retry() else Result.success()
    }
}
