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

// Shared with desktop. Extra tokens fit the existing Room, backup and Firestore schema.
// Weekly: 2,4,w2. Monthly: nth:3:6 (6th position means last). Once: after:7.
// DAILY stores fixed intervals separately from lists of wall-clock times.
// Optional local window, e.g. interval:60@08:00-23:00. Both ends are inclusive.
private val intervalPattern = Regex("interval:([0-9]+)(?:@((?:[01][0-9]|2[0-3]):[0-5][0-9])-((?:[01][0-9]|2[0-3]):[0-5][0-9]))?")
fun intervalMinutes(rule: String): Int? = intervalPattern.matchEntire(rule)?.groupValues?.get(1)
    ?.toIntOrNull()?.takeIf { it in 1..1440 }

fun intervalWindow(rule: String): Pair<String, String>? {
    val parts = intervalPattern.matchEntire(rule)?.groupValues ?: return null
    return if (parts[2].isEmpty()) null else parts[2] to parts[3]
}

private fun windowTimes(window: Pair<String,String>, step: Int): List<Pair<Int,Int>> {
    fun minute(time: String) = time.take(2).toInt() * 60 + time.takeLast(2).toInt()
    val start = minute(window.first)
    val span = (minute(window.second) - start + 1440) % 1440
    return (0..span step step).map { offset ->
        val value = (start + offset) % 1440
        value / 60 to value % 60
    }
}

fun weekInterval(days: String) = days.substringAfter(",w", "").toIntOrNull()?.takeIf { it in 1..52 } ?: 1
fun dayStride(rule: String) = Regex("d([0-9]+)").matchEntire(rule)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..365 } ?: 1
fun monthStride(rule: String) = Regex("m([0-9]+)").matchEntire(rule.substringAfterLast(','))?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..12 } ?: 1

fun monthlyPosition(days: String): Pair<Int, Int>? {
    val match = Regex("nth:([1-6]):([1-7])").matchEntire(days.substringBefore(",m")) ?: return null
    return match.groupValues[1].toInt() to match.groupValues[2].toInt()
}
val Reminder.afterDays: Int get() = if (recurrenceType == "ONCE")
    recurrenceDaysOfWeek.substringAfter("after:", "").toIntOrNull()?.takeIf { it in 1..365 } ?: 0 else 0

fun Reminder.completedAt(now: Long): Reminder {
    if (afterDays == 0) return copy(isCompleted = true)
    val due = Calendar.getInstance().apply { timeInMillis = dateTimeMillis }
    val next = Calendar.getInstance().apply {
        timeInMillis = now
        add(Calendar.DATE, afterDays)
        set(Calendar.HOUR_OF_DAY, due.get(Calendar.HOUR_OF_DAY))
        set(Calendar.MINUTE, due.get(Calendar.MINUTE))
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        while (!includeOnHolidays && ColombiaHolidays.isHoliday(this)) add(Calendar.DATE, 1)
    }
    return copy(dateTimeMillis = next.timeInMillis, isCompleted = false)
}

private fun Calendar.localDay() = (timeInMillis + timeZone.getOffset(timeInMillis)) / 86400000L

private fun Calendar.sundayIndex(): Long {
    val localMillis = timeInMillis + timeZone.getOffset(timeInMillis)
    return localMillis / 86400000L - (get(Calendar.DAY_OF_WEEK) - 1)
}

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
    if (recurrenceType == "ONCE") {
        if (includeOnHolidays || !recurrenceDaysOfWeek.startsWith("after:")) return baseTimeMillis
        return Calendar.getInstance().apply {
            timeInMillis = baseTimeMillis
            while (ColombiaHolidays.isHoliday(this)) add(Calendar.DATE, 1)
        }.timeInMillis
    }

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
            val window = intervalWindow(recurrenceDaysOfWeek)
            val frequency = intervalMinutes(recurrenceDaysOfWeek)
            if (window == null && frequency != null) {
                val minutes = frequency
                val step = minutes * 60_000L
                var due = if (now < baseTimeMillis) baseTimeMillis
                    else baseTimeMillis + ((now - baseTimeMillis) / step + 1) * step
                while (!includeOnHolidays && ColombiaHolidays.isHoliday(due)) due += step
                return due
            }
            val timePairs = if (window != null && frequency != null) windowTimes(window, frequency)
                else parseHourMinutePairs(finalTimesList).ifEmpty { listOf(defaultTimePair) }
            val scanCal = Calendar.getInstance().apply { timeInMillis = maxOf(now, baseTimeMillis) }
            val candidateCal = Calendar.getInstance()
            var earliestCandidate = Long.MAX_VALUE

            val stride = dayStride(recurrenceDaysOfWeek)
            val remainder = (scanCal.localDay() - baseCal.localDay()) % stride
            if (remainder != 0L) scanCal.add(Calendar.DATE, stride - remainder.toInt())
            for (offset in 0..45) {
                if (offset > 0) scanCal.add(Calendar.DATE, stride)
                if (!includeOnHolidays && ColombiaHolidays.isHoliday(scanCal)) {
                    continue
                }
                val year = scanCal.get(Calendar.YEAR)
                val month = scanCal.get(Calendar.MONTH)
                val day = scanCal.get(Calendar.DAY_OF_MONTH)
                for ((hr, mn) in timePairs) {
                    candidateCal.set(year, month, day, hr, mn, 0)
                    candidateCal.set(Calendar.MILLISECOND, 0)
                    if (candidateCal.get(Calendar.HOUR_OF_DAY) != hr) continue
                    val candidateMillis = candidateCal.timeInMillis
                    if (candidateMillis >= baseTimeMillis && candidateMillis > now && candidateMillis < earliestCandidate) {
                        earliestCandidate = candidateMillis
                    }
                }
                if (earliestCandidate != Long.MAX_VALUE) {
                    return earliestCandidate
                }
            }
            error("No eligible daily date available")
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

            val interval = weekInterval(recurrenceDaysOfWeek)
            val anchor = baseCal.sundayIndex()
            for (offset in 0..(7 * interval * 12)) {
                if (offset > 0) {
                    scanCal.add(Calendar.DAY_OF_YEAR, 1)
                }
                if ((scanCal.sundayIndex() - anchor) % (7 * interval) != 0L) continue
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
            val times = parseHourMinutePairs(finalTimesList).ifEmpty { listOf(defaultTimePair) }.sortedBy { it.first * 60 + it.second }
            val stride = monthStride(recurrenceDaysOfWeek)
            val anchor = baseCal.get(Calendar.YEAR) * 12 + baseCal.get(Calendar.MONTH)
            val targetDay = if (recurrenceDayOfMonth in 1..31) recurrenceDayOfMonth else baseCal.get(Calendar.DAY_OF_MONTH)
            val position = monthlyPosition(recurrenceDaysOfWeek)
            baseCal.timeInMillis = maxOf(now, baseTimeMillis)
            baseCal.set(Calendar.DAY_OF_MONTH, 1)
            val elapsed = baseCal.get(Calendar.YEAR) * 12 + baseCal.get(Calendar.MONTH) - anchor
            baseCal.add(Calendar.MONTH, (stride - elapsed % stride) % stride)
            baseCal.set(Calendar.HOUR_OF_DAY, 12)
            baseCal.set(Calendar.MINUTE, 0)
            baseCal.set(Calendar.SECOND, 0)
            baseCal.set(Calendar.MILLISECOND, 0)
            repeat(120) {
                val last = baseCal.getActualMaximum(Calendar.DAY_OF_MONTH)
                val day = if (position == null) minOf(targetDay, last) else {
                    val (ordinal, weekday) = position
                    val first = 1 + (weekday - baseCal.get(Calendar.DAY_OF_WEEK) + 7) % 7
                    if (ordinal == 6) first + (last - first) / 7 * 7 else first + (ordinal - 1) * 7
                }
                if (day <= last) {
                    baseCal.set(Calendar.DAY_OF_MONTH, day)
                    if (includeOnHolidays || !ColombiaHolidays.isHoliday(baseCal)) {
                        for ((hour, minute) in times) {
                            val candidate = baseCal.clone() as Calendar
                            candidate.set(Calendar.HOUR_OF_DAY, hour)
                            candidate.set(Calendar.MINUTE, minute)
                            if (candidate.get(Calendar.HOUR_OF_DAY) == hour && candidate.timeInMillis >= baseTimeMillis &&
                                candidate.timeInMillis > now) return candidate.timeInMillis
                        }
                    }
                }
                baseCal.set(Calendar.DAY_OF_MONTH, 1)
                baseCal.add(Calendar.MONTH, stride)
            }
            error("No monthly date available")
        }
        else -> return baseTimeMillis
    }
}
