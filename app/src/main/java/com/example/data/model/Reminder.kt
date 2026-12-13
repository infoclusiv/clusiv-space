package com.example.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.util.ColombiaHolidays
import java.util.Calendar
import java.util.Locale

@Entity(
    tableName = "reminders",
    indices = [
        Index(value = ["dateTimeMillis"]),
        Index(value = ["isCompleted"]),
        Index(value = ["cloudId"])
    ]
)
data class Reminder(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val title: String,
    val description: String,
    val dateTimeMillis: Long,
    val isCompleted: Boolean = false,
    val category: String = "General",
    val recurrenceType: String = "ONCE", // "ONCE", "DAILY", "WEEKLY", "MONTHLY"
    val recurrenceDaysOfWeek: String = "", // comma separated "1,2,3" (1=SUNDAY, 2=MONDAY, ..., 7=SATURDAY)
    val recurrenceDayOfMonth: Int = 0,
    val recurrenceTimes: String = "", // comma separated times in "HH:mm" format, e.g. "10:00,17:00"
    val type: String = "REMINDER", // "REMINDER" or "TASK"
    val includeOnHolidays: Boolean = true, // Por defecto se incluye en días festivos de Colombia
    val imageUris: String = "",
    val playAlarmSound: Boolean = false,
    val cloudId: String = ""
)

private fun parseHourMinutePairs(times: List<String>): List<Pair<Int, Int>> {
    return times.mapNotNull { timeStr ->
        val colonIdx = timeStr.indexOf(':')
        if (colonIdx <= 0 || colonIdx >= timeStr.length - 1) return@mapNotNull null
        val hr = timeStr.substring(0, colonIdx).toIntOrNull() ?: return@mapNotNull null
        val mn = timeStr.substring(colonIdx + 1).toIntOrNull() ?: return@mapNotNull null
        hr to mn
    }
}

fun calculateNextOccurrence(
    baseTimeMillis: Long,
    recurrenceType: String,
    recurrenceDaysOfWeek: String,
    recurrenceDayOfMonth: Int,
    recurrenceTimes: String = "",
    includeOnHolidays: Boolean = true,
    referenceTimeMillis: Long = System.currentTimeMillis()
): Long {
    if (recurrenceType == "ONCE") return baseTimeMillis

    val now = referenceTimeMillis
    val baseCal = Calendar.getInstance().apply { timeInMillis = baseTimeMillis }
    val baseHour = baseCal.get(Calendar.HOUR_OF_DAY)
    val baseMinute = baseCal.get(Calendar.MINUTE)
    val defaultTimePair = baseHour to baseMinute
    val defaultTimeStr by lazy { String.format(Locale.US, "%02d:%02d", baseHour, baseMinute) }

    val rawTimesList = if (recurrenceTimes.isNotBlank()) {
        recurrenceTimes.split(",").map { it.trim() }.filter { it.contains(":") }
    } else {
        listOf(defaultTimeStr)
    }

    val finalTimesList = rawTimesList.ifEmpty { listOf(defaultTimeStr) }

    when (recurrenceType) {
        "DAILY" -> {
            val timePairs = parseHourMinutePairs(finalTimesList).ifEmpty { listOf(defaultTimePair) }
            val scanCal = Calendar.getInstance().apply { timeInMillis = maxOf(now, baseTimeMillis) }
            val candidateCal = Calendar.getInstance()
            var earliestCandidate = Long.MAX_VALUE

            // Check up to 45 days in case of long holiday stretches
            for (offset in 0..45) {
                if (offset > 0) {
                    scanCal.add(Calendar.DAY_OF_YEAR, 1)
                }
                if (!includeOnHolidays && ColombiaHolidays.isHoliday(scanCal)) {
                    continue
                }
                val year = scanCal.get(Calendar.YEAR)
                val month = scanCal.get(Calendar.MONTH)
                val day = scanCal.get(Calendar.DAY_OF_MONTH)
                for ((hr, mn) in timePairs) {
                    candidateCal.set(year, month, day, hr, mn, 0)
                    candidateCal.set(Calendar.MILLISECOND, 0)
                    val candidateMillis = candidateCal.timeInMillis
                    if (candidateMillis > now && candidateMillis < earliestCandidate) {
                        earliestCandidate = candidateMillis
                    }
                }
                if (earliestCandidate != Long.MAX_VALUE) {
                    return earliestCandidate
                }
            }
            return baseTimeMillis + 24 * 60 * 60 * 1000L
        }
        "WEEKLY" -> {
            val targetDays = if (recurrenceDaysOfWeek.isNotBlank()) {
                recurrenceDaysOfWeek.split(",")
                    .mapNotNull { it.trim().toIntOrNull() }
                    .toSet()
            } else {
                setOf(baseCal.get(Calendar.DAY_OF_WEEK))
            }

            if (targetDays.isEmpty()) {
                return baseTimeMillis + (7 * 24 * 60 * 60 * 1000L)
            }

            val defaultPairs = parseHourMinutePairs(finalTimesList).ifEmpty { listOf(defaultTimePair) }
            val dayToTimePairs = mutableMapOf<Int, List<Pair<Int, Int>>>()

            val bits = if (recurrenceTimes.isNotBlank()) {
                recurrenceTimes.split(",").map { it.trim() }
            } else {
                emptyList()
            }
            val hasDaySpecific = bits.any { it.contains("-") }

            if (hasDaySpecific) {
                val grouped = mutableMapOf<Int, MutableList<Pair<Int, Int>>>()
                for (bit in bits) {
                    val dashIdx = bit.indexOf('-')
                    if (dashIdx > 0 && dashIdx < bit.length - 1) {
                        val dayNum = bit.substring(0, dashIdx).toIntOrNull()
                        val timePart = bit.substring(dashIdx + 1)
                        val colonIdx = timePart.indexOf(':')
                        if (dayNum != null && colonIdx > 0 && colonIdx < timePart.length - 1) {
                            val hr = timePart.substring(0, colonIdx).toIntOrNull()
                            val mn = timePart.substring(colonIdx + 1).toIntOrNull()
                            if (hr != null && mn != null) {
                                grouped.getOrPut(dayNum) { mutableListOf() }.add(hr to mn)
                            }
                        }
                    }
                }
                for (day in targetDays) {
                    val list = grouped[day]
                    dayToTimePairs[day] = if (list.isNullOrEmpty()) listOf(defaultTimePair) else list
                }
            } else {
                for (day in targetDays) {
                    dayToTimePairs[day] = defaultPairs
                }
            }

            val scanCal = Calendar.getInstance().apply { timeInMillis = maxOf(now, baseTimeMillis) }
            val candidateCal = Calendar.getInstance()
            var earliestCandidate = Long.MAX_VALUE

            // Scan up to 60 days into the future
            for (offset in 0..60) {
                if (offset > 0) {
                    scanCal.add(Calendar.DAY_OF_YEAR, 1)
                }
                val currentDayOfWeek = scanCal.get(Calendar.DAY_OF_WEEK)
                if (targetDays.contains(currentDayOfWeek)) {
                    if (!includeOnHolidays && ColombiaHolidays.isHoliday(scanCal)) {
                        continue
                    }
                    val pairs = dayToTimePairs[currentDayOfWeek] ?: continue
                    val year = scanCal.get(Calendar.YEAR)
                    val month = scanCal.get(Calendar.MONTH)
                    val day = scanCal.get(Calendar.DAY_OF_MONTH)
                    for ((hr, mn) in pairs) {
                        candidateCal.set(year, month, day, hr, mn, 0)
                        candidateCal.set(Calendar.MILLISECOND, 0)
                        val candidateMillis = candidateCal.timeInMillis
                        if (candidateMillis > now && candidateMillis < earliestCandidate) {
                            earliestCandidate = candidateMillis
                        }
                    }
                    if (earliestCandidate != Long.MAX_VALUE) {
                        return earliestCandidate
                    }
                }
            }
            return baseTimeMillis + 7 * 24 * 60 * 60 * 1000L
        }
        "MONTHLY" -> {
            val firstPair = parseHourMinutePairs(finalTimesList).firstOrNull() ?: defaultTimePair
            val finalHr = firstPair.first
            val finalMn = firstPair.second

            val targetDay = if (recurrenceDayOfMonth in 1..31) recurrenceDayOfMonth else baseCal.get(Calendar.DAY_OF_MONTH)
            baseCal.set(Calendar.DAY_OF_MONTH, 1)
            baseCal.set(Calendar.HOUR_OF_DAY, finalHr)
            baseCal.set(Calendar.MINUTE, finalMn)
            baseCal.set(Calendar.SECOND, 0)
            baseCal.set(Calendar.MILLISECOND, 0)
            baseCal.set(Calendar.DAY_OF_MONTH, targetDay.coerceAtMost(baseCal.getActualMaximum(Calendar.DAY_OF_MONTH)))

            var attempts = 0
            while ((baseCal.timeInMillis <= now || (!includeOnHolidays && ColombiaHolidays.isHoliday(baseCal))) && attempts < 48) {
                baseCal.add(Calendar.MONTH, 1)
                baseCal.set(Calendar.DAY_OF_MONTH, 1)
                baseCal.set(Calendar.HOUR_OF_DAY, finalHr)
                baseCal.set(Calendar.MINUTE, finalMn)
                baseCal.set(Calendar.SECOND, 0)
                baseCal.set(Calendar.MILLISECOND, 0)
                baseCal.set(Calendar.DAY_OF_MONTH, targetDay.coerceAtMost(baseCal.getActualMaximum(Calendar.DAY_OF_MONTH)))
                attempts++
            }
            return baseCal.timeInMillis
        }
        else -> return baseTimeMillis
    }
}
