package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Durable local outbox. A series may advance locally even without connectivity. */
@Entity(tableName = "occurrence_transfers")
data class OccurrenceTransfer(
    @PrimaryKey val id: String,
    val ownerId: String,
    val seriesCloudId: String,
    val dueMillis: Long,
    val nextMillis: Long,
    val hasOccurrence: Boolean,
    val recurrenceType: String,
    val recurrenceDaysOfWeek: String,
    val recurrenceDayOfMonth: Int,
    val recurrenceTimes: String,
    val includeOnHolidays: Boolean,
    val completionOverride: Boolean? = null,
    val published: Boolean = false
)
