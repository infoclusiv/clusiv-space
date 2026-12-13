package com.example.data.database

import androidx.room.*
import com.example.data.model.Reminder
import kotlinx.coroutines.flow.Flow

@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminders ORDER BY dateTimeMillis ASC")
    fun getAllReminders(): Flow<List<Reminder>>

    @Query("SELECT * FROM reminders ORDER BY dateTimeMillis ASC")
    suspend fun getAllRemindersDirectly(): List<Reminder>

    @Query("SELECT * FROM reminders WHERE id = :id")
    suspend fun getReminderById(id: Int): Reminder?

    @Query("SELECT * FROM reminders WHERE cloudId = :cloudId LIMIT 1")
    suspend fun getReminderByCloudId(cloudId: String): Reminder?

    @Query("DELETE FROM reminders WHERE cloudId = :cloudId")
    suspend fun deleteReminderByCloudId(cloudId: String)

    @Query("DELETE FROM reminders WHERE isCompleted = 1 AND cloudId NOT IN (SELECT id FROM occurrence_transfers UNION SELECT seriesCloudId FROM occurrence_transfers)")
    suspend fun deleteAllHistoryReminders()

    @Query("SELECT * FROM reminders WHERE dateTimeMillis > :currentTime AND isCompleted = 0")
    suspend fun getActiveFutureReminders(currentTime: Long): List<Reminder>

    @Query("SELECT * FROM reminders WHERE isCompleted = 0")
    suspend fun getUncompletedReminders(): List<Reminder>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReminder(reminder: Reminder): Long

    @Update
    suspend fun updateReminder(reminder: Reminder)

    @Delete
    suspend fun deleteReminder(reminder: Reminder)
}
