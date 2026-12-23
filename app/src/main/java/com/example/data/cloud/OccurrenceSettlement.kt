package com.example.data.cloud

import com.example.data.model.OccurrenceIdentity
import com.example.data.model.OccurrenceTransfer

/** Only for complete server snapshots without pending writes. */
internal fun OccurrenceTransfer.settledByServer(records: Map<String, CloudReminder>): Boolean {
    val parent = records[seriesCloudId] ?: return false
    if (parent.userId != ownerId || parent.dateTimeMillis < nextMillis) return false
    val occurrence = records[id]
    if (published) {
        // Once committed, a subsequent desktop deletion or completion wins.
        return true
    }
    // A second device can advance the same schedule before this phone reconnects.
    // Only retire automatic copies. Preserve user edits and divergent schedules.
    if (completionOverride != null || parent.completed || nextMillis <= dueMillis ||
        parent.recurrenceType != recurrenceType ||
        parent.recurrenceDaysOfWeek != recurrenceDaysOfWeek ||
        parent.recurrenceDayOfMonth != recurrenceDayOfMonth.toLong() ||
        parent.recurrenceTimes != recurrenceTimes || parent.includeOnHolidays != includeOnHolidays ||
        id != OccurrenceIdentity.of(seriesCloudId, dueMillis)) return false
    return occurrence == null || (occurrence.userId == ownerId && occurrence.recurrenceType == "ONCE" &&
        occurrence.dateTimeMillis == dueMillis)
}
