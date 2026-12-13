package com.example.data.repository

import com.example.data.database.ReminderDao
import com.example.data.model.Reminder
import kotlinx.coroutines.flow.Flow

class ReminderRepository(private val reminderDao: ReminderDao) {
    val allReminders: Flow<List<Reminder>> = reminderDao.getAllReminders()

    suspend fun getAllRemindersDirectly(): List<Reminder> {
        return reminderDao.getAllRemindersDirectly()
    }

    suspend fun getReminderById(id: Int): Reminder? {
        return reminderDao.getReminderById(id)
    }

    suspend fun getReminderByCloudId(cloudId: String): Reminder? {
        return reminderDao.getReminderByCloudId(cloudId)
    }

    suspend fun deleteReminderByCloudId(cloudId: String) {
        reminderDao.deleteReminderByCloudId(cloudId)
    }

    suspend fun getActiveFutureReminders(currentTime: Long): List<Reminder> {
        return reminderDao.getActiveFutureReminders(currentTime)
    }

    suspend fun deleteAllHistoryReminders(currentTime: Long) {
        reminderDao.deleteAllHistoryReminders(currentTime)
    }

    suspend fun insertReminder(reminder: Reminder): Long {
        return reminderDao.insertReminder(reminder)
    }

    suspend fun updateReminder(reminder: Reminder) {
        reminderDao.updateReminder(reminder)
    }

    suspend fun deleteReminder(reminder: Reminder) {
        reminderDao.deleteReminder(reminder)
    }
}
