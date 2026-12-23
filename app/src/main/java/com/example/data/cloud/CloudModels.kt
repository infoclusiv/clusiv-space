package com.example.data.cloud

import androidx.annotation.Keep
import com.example.data.model.Note
import com.example.data.model.Reminder
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class CloudRecurrenceType {
    ONCE,
    DAILY,
    WEEKLY,
    MONTHLY
}

enum class CloudReminderType {
    REMINDER,
    TASK
}

sealed interface CloudSyncUiState {
    data object Idle : CloudSyncUiState
    data object Syncing : CloudSyncUiState
    data class Active(val lastSyncedAtMillis: Long) : CloudSyncUiState
    data class Error(val message: String) : CloudSyncUiState
}

data class CloudSnapshotBatch<T>(
    val items: List<T>,
    val isFromCache: Boolean,
    val hasPendingWrites: Boolean
)

@Keep
@IgnoreExtraProperties
data class CloudReminder(
    val projectId: String = "",
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val description: String = "",
    val dateTimeMillis: Long = 0L,
    val completed: Boolean = false,
    val category: String = "General",
    val recurrenceType: String = "ONCE",
    val recurrenceDaysOfWeek: String = "",
    val recurrenceDayOfMonth: Long = 0L,
    val recurrenceTimes: String = "",
    val type: String = "REMINDER",
    val includeOnHolidays: Boolean = true,
    val playAlarmSound: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toLocalReminder(existingLocalId: Int = 0, existingImageUris: String = ""): Reminder {
        val safeRecurrence = enumValues<CloudRecurrenceType>()
            .firstOrNull { it.name == recurrenceType }?.name ?: CloudRecurrenceType.ONCE.name
        val safeType = enumValues<CloudReminderType>()
            .firstOrNull { it.name == type }?.name ?: CloudReminderType.REMINDER.name

        return Reminder(
            id = existingLocalId,
            title = title,
            description = description,
            dateTimeMillis = dateTimeMillis,
            isCompleted = completed,
            category = category.ifBlank { "General" },
            recurrenceType = safeRecurrence,
            recurrenceDaysOfWeek = recurrenceDaysOfWeek,
            recurrenceDayOfMonth = recurrenceDayOfMonth.toInt().coerceIn(0, 31),
            recurrenceTimes = recurrenceTimes,
            type = safeType,
            includeOnHolidays = includeOnHolidays,
            imageUris = existingImageUris,
            playAlarmSound = playAlarmSound,
            cloudId = id
        )
    }

    companion object {
        fun sanitizeReminder(reminder: Reminder): Reminder {
            val safeRecurrence = enumValues<CloudRecurrenceType>()
                .firstOrNull { it.name == reminder.recurrenceType }?.name ?: CloudRecurrenceType.ONCE.name
            val safeType = enumValues<CloudReminderType>()
                .firstOrNull { it.name == reminder.type }?.name ?: CloudReminderType.REMINDER.name

            return reminder.copy(
                title = reminder.title.trim().ifBlank { "Recordatorio" }.take(300),
                description = reminder.description.take(2000),
                category = reminder.category.trim().ifBlank { "General" }.take(100),
                recurrenceType = safeRecurrence,
                recurrenceDaysOfWeek = reminder.recurrenceDaysOfWeek.take(50),
                recurrenceDayOfMonth = reminder.recurrenceDayOfMonth.coerceIn(0, 31),
                recurrenceTimes = reminder.recurrenceTimes.take(500),
                type = safeType
            )
        }

        fun toCreateMap(userId: String, reminder: Reminder): Map<String, Any> {
            val safe = sanitizeReminder(reminder)
            return mapOf(
                "userId" to userId,
                "title" to safe.title,
                "description" to safe.description,
                "dateTimeMillis" to safe.dateTimeMillis,
                "completed" to safe.isCompleted,
                "category" to safe.category,
                "recurrenceType" to safe.recurrenceType,
                "recurrenceDaysOfWeek" to safe.recurrenceDaysOfWeek,
                "recurrenceDayOfMonth" to safe.recurrenceDayOfMonth.toLong(),
                "recurrenceTimes" to safe.recurrenceTimes,
                "type" to safe.type,
                "includeOnHolidays" to safe.includeOnHolidays,
                "playAlarmSound" to safe.playAlarmSound,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        }

        fun toUpdateMap(reminder: Reminder): Map<String, Any> {
            val safe = sanitizeReminder(reminder)
            return mapOf(
                "title" to safe.title,
                "description" to safe.description,
                "dateTimeMillis" to safe.dateTimeMillis,
                "completed" to safe.isCompleted,
                "category" to safe.category,
                "recurrenceType" to safe.recurrenceType,
                "recurrenceDaysOfWeek" to safe.recurrenceDaysOfWeek,
                "recurrenceDayOfMonth" to safe.recurrenceDayOfMonth.toLong(),
                "recurrenceTimes" to safe.recurrenceTimes,
                "type" to safe.type,
                "includeOnHolidays" to safe.includeOnHolidays,
                "playAlarmSound" to safe.playAlarmSound,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        }
    }
}

@Keep
@IgnoreExtraProperties
data class CloudNote(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val content: String = "",
    val category: String = "General",
    val createdAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toLocalNote(existingLocalId: Int = 0, existingImageUris: String = ""): Note {
        return Note(
            id = existingLocalId,
            title = title,
            content = content,
            category = category.ifBlank { "General" },
            createdAtMillis = createdAtMillis.coerceAtLeast(0L),
            imageUris = existingImageUris,
            cloudId = id
        )
    }

    companion object {
        fun sanitizeNote(note: Note): Note {
            return note.copy(
                title = note.title.take(300),
                content = note.content.take(10000),
                category = note.category.trim().ifBlank { "General" }.take(100),
                createdAtMillis = note.createdAtMillis.coerceAtLeast(0L)
            )
        }

        fun toCreateMap(userId: String, note: Note): Map<String, Any> {
            val safe = sanitizeNote(note)
            return mapOf(
                "userId" to userId,
                "title" to safe.title,
                "content" to safe.content,
                "category" to safe.category,
                "createdAtMillis" to safe.createdAtMillis,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
        }

        fun toUpdateMap(note: Note): Map<String, Any> {
            val safe = sanitizeNote(note)
            return mapOf(
                "title" to safe.title,
                "content" to safe.content,
                "category" to safe.category,
                "createdAtMillis" to safe.createdAtMillis,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        }
    }
}
