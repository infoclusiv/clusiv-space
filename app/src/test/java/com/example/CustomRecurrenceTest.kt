package com.example

import com.example.data.model.*
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Test

class CustomRecurrenceTest {
    private fun at(month: Int, day: Int, hour: Int = 9) = Calendar.getInstance().apply {
        clear()
        set(2026, month - 1, day, hour, 0)
    }.timeInMillis

    @Test fun multipleTimesOnSpacedDates() {
        val base = at(2,9)
        fun next(now: Long) = calculateNextOccurrence(base,"MONTHLY","m2",9,"18:00,09:00",referenceTimeMillis=now)
        assertEquals(at(2,9,18), next(base))
        assertEquals(at(4,9), next(at(2,9,18)))
        assertEquals(at(4,9), next(at(3,9)))
        assertEquals(at(2,11), calculateNextOccurrence(base,"DAILY","d2",0,"09:00,18:00",referenceTimeMillis=at(2,9,18)))
    }

    @Test fun yearlyTimesAndLeapDay() {
        fun feb(year: Int, day: Int, hour: Int = 9) = Calendar.getInstance().apply {
            clear()
            set(year, Calendar.FEBRUARY, day, hour, 0)
        }.timeInMillis
        fun next(base: Long) = calculateNextOccurrence(base,"MONTHLY","m12",29,"09:00,17:00",referenceTimeMillis=base)
        assertEquals(feb(2028,29,17), next(feb(2028,29)))
        assertEquals(feb(2029,28), next(feb(2028,29,17)))
        assertEquals(feb(2032,29), next(feb(2031,28,17)))
    }

    @Test fun restrictedIntervals() {
        fun next(now: Long, rule: String = "interval:60@08:00-23:00") =
            calculateNextOccurrence(at(12,14,0), "DAILY", rule, 0, referenceTimeMillis = now)
        assertEquals(at(12,14,8), next(at(12,14,6)))
        assertEquals(at(12,14,23), next(at(12,14,22)))
        assertEquals(at(12,15,8), next(at(12,14,23)))
        assertEquals(at(12,15,1), next(at(12,14,22), "interval:180@22:00-02:00"))
        assertEquals(at(12,15,22), next(at(12,15,1), "interval:180@22:00-02:00"))
        assertEquals(at(12,14,8)+45*60000L, next(at(12,14,8), "interval:45@08:00-23:00"))
    }

    @Test fun fixedIntervals() {
        val base = at(12,14,23)
        fun next(minutes: Int, now: Long) = calculateNextOccurrence(base, "DAILY", "interval:$minutes", 0, referenceTimeMillis = now)
        assertEquals(base, next(60, base - 1))
        assertEquals(at(12,15,1), next(120, base))
        assertEquals(at(12,15,2), next(180, base))
        assertEquals(base + 45 * 60000, next(15, base + 30 * 60000))
    }

    @Test fun multipleDaysAndWeeks() {
        fun next(base: Long, now: Long = base) = calculateNextOccurrence(
            base, "WEEKLY", "2,4,w2", 0, "2-09:00,4-14:00", referenceTimeMillis = now)
        assertEquals(at(12,16,14), next(at(12,14)))
        assertEquals(at(12,28), next(at(12,16,14)))
        assertEquals(at(12,28), next(at(12,14),at(12,21)))
        assertEquals(at(12,27), calculateNextOccurrence(at(12,13),"WEEKLY","1,w2",0,referenceTimeMillis=at(12,13)))
    }

    @Test fun monthlyDates() {
        fun next(base: Long, rule: String, day: Int = 0) = calculateNextOccurrence(
            base,"MONTHLY",rule,day,referenceTimeMillis=base-1)
        assertEquals(at(12,18), next(at(12,1),"nth:3:6"))
        assertEquals(at(12,10), next(at(12,2),"nth:2:5"))
        assertEquals(at(12,7), next(at(12,1),"nth:1:2"))
        assertEquals(at(12,25), next(at(12,1),"nth:6:6"))
        assertEquals(at(5,29), next(at(2,1),"nth:5:6"))
        assertEquals(at(2,28), next(at(2,5),"",31))
        assertEquals(at(12,18), next(at(11,29),"",18))
    }

    @Test fun completionUsesActualDayAndOriginalHour() {
        val r = Reminder(title="Test", description="",dateTimeMillis=at(12,1),recurrenceDaysOfWeek="after:7")
        assertEquals(at(12,25),r.completedAt(at(12,18,20)).dateTimeMillis)
        assertEquals(at(12,26),r.copy(includeOnHolidays=false).completedAt(at(12,18,20)).dateTimeMillis)
        assertEquals(false,r.completedAt(at(12,18)).isCompleted)
        assertEquals(true,r.copy(recurrenceDaysOfWeek="").completedAt(at(12,18)).isCompleted)
    }
}
