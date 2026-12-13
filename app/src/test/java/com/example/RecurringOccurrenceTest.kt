package com.example

import com.example.data.model.OccurrenceIdentity
import com.example.data.model.calculateNextOccurrence
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar

class RecurringOccurrenceTest {

    private fun cal(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance().apply {
            set(year, month, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun stableIdentityAndDistinctDates() {
        val a = OccurrenceIdentity.of("series-a", 123L)
        assertEquals(a, OccurrenceIdentity.of("series-a", 123L))
        assertNotEquals(a, OccurrenceIdentity.of("series-a", 124L))
        assertNotEquals(a, OccurrenceIdentity.of("series-b", 123L))
        assertTrue(OccurrenceIdentity.isOccurrence(a))
        assertFalse(OccurrenceIdentity.isOccurrence("regular-cloud-id"))
        // Matches firestore.rules isValidId: 1..128 chars, ^[a-zA-Z0-9_\-]+$
        assertEquals(68, a.length)
        assertTrue(Regex("^[a-zA-Z0-9_\\-]+$").matches(a))
    }

    @Test
    fun catchUpUsesDueNotWallClock() {
        val due = cal(2024, Calendar.JANUARY, 10, 9, 0)
        val next = calculateNextOccurrence(
            due, "DAILY", "", 0, "09:00",
            includeOnHolidays = true,
            referenceTimeMillis = due
        )
        assertEquals(cal(2024, Calendar.JANUARY, 11, 9, 0), next)
    }

    @Test
    fun dailyMultipleScheduledTimesOnSameDayProgressInOrder() {
        val t1 = cal(2026, Calendar.MARCH, 10, 9, 0)
        val t2 = calculateNextOccurrence(
            t1, "DAILY", "", 0, "09:00,14:00,20:00",
            includeOnHolidays = true,
            referenceTimeMillis = t1
        )
        assertEquals(cal(2026, Calendar.MARCH, 10, 14, 0), t2)

        val t3 = calculateNextOccurrence(
            t2, "DAILY", "", 0, "09:00,14:00,20:00",
            includeOnHolidays = true,
            referenceTimeMillis = t2
        )
        assertEquals(cal(2026, Calendar.MARCH, 10, 20, 0), t3)

        val nextDay = calculateNextOccurrence(
            t3, "DAILY", "", 0, "09:00,14:00,20:00",
            includeOnHolidays = true,
            referenceTimeMillis = t3
        )
        assertEquals(cal(2026, Calendar.MARCH, 11, 9, 0), nextDay)
    }

    @Test
    fun weeklyUsesAndroidDaysAndDaySpecificTimes() {
        // 2026-12-12 is Saturday (7), 2026-12-13 is Sunday (1)
        val sat = cal(2026, Calendar.DECEMBER, 12, 8, 0)
        val sun = calculateNextOccurrence(
            sat, "WEEKLY", "7,1", 0, "7-08:00,1-08:00",
            includeOnHolidays = true,
            referenceTimeMillis = sat
        )
        assertEquals(cal(2026, Calendar.DECEMBER, 13, 8, 0), sun)

        // Multiple times on Monday (2) then Wednesday (4)
        val monMorning = cal(2026, Calendar.MARCH, 9, 8, 0) // Monday
        val monEvening = calculateNextOccurrence(
            monMorning, "WEEKLY", "2,4", 0, "2-08:00,2-18:00,4-09:30",
            includeOnHolidays = true,
            referenceTimeMillis = monMorning
        )
        assertEquals(cal(2026, Calendar.MARCH, 9, 18, 0), monEvening)

        val wedMorning = calculateNextOccurrence(
            monEvening, "WEEKLY", "2,4", 0, "2-08:00,2-18:00,4-09:30",
            includeOnHolidays = true,
            referenceTimeMillis = monEvening
        )
        assertEquals(cal(2026, Calendar.MARCH, 11, 9, 30), wedMorning)
    }

    @Test
    fun monthlyEndOfMonthPreservesTargetDay31() {
        val jan31 = cal(2026, Calendar.JANUARY, 31, 10, 30)
        val feb28 = calculateNextOccurrence(
            jan31, "MONTHLY", "", 31, "10:30",
            includeOnHolidays = true,
            referenceTimeMillis = jan31
        )
        assertEquals(cal(2026, Calendar.FEBRUARY, 28, 10, 30), feb28)

        val mar31 = calculateNextOccurrence(
            feb28, "MONTHLY", "", 31, "10:30",
            includeOnHolidays = true,
            referenceTimeMillis = feb28
        )
        assertEquals(cal(2026, Calendar.MARCH, 31, 10, 30), mar31)
    }

    @Test
    fun colombianHolidayExclusionForDailyWeeklyMonthlyAndSemanaSanta() {
        // 1. Daily skips Navidad (Dec 25)
        val dec24 = cal(2026, Calendar.DECEMBER, 24, 9, 0)
        val afterNavidad = calculateNextOccurrence(
            dec24, "DAILY", "", 0, "09:00",
            includeOnHolidays = false,
            referenceTimeMillis = dec24
        )
        assertEquals(cal(2026, Calendar.DECEMBER, 26, 9, 0), afterNavidad)

        // 2. Weekly Monday skips Ley Emiliani Reyes Magos (2026-01-12)
        val jan5 = cal(2026, Calendar.JANUARY, 5, 8, 0) // Monday
        val afterReyes = calculateNextOccurrence(
            jan5, "WEEKLY", "2", 0, "08:00",
            includeOnHolidays = false,
            referenceTimeMillis = jan5
        )
        assertEquals(cal(2026, Calendar.JANUARY, 19, 8, 0), afterReyes)

        // 3. Monthly 25th skips Dec 25 Navidad -> Jan 25, 2027
        val nov25 = cal(2026, Calendar.NOVEMBER, 25, 11, 0)
        val jan25 = calculateNextOccurrence(
            nov25, "MONTHLY", "", 25, "11:00",
            includeOnHolidays = false,
            referenceTimeMillis = nov25
        )
        assertEquals(cal(2027, Calendar.JANUARY, 25, 11, 0), jan25)

        // 4. Semana Santa 2026 (Apr 2 Jueves Santo, Apr 3 Viernes Santo)
        val apr1 = cal(2026, Calendar.APRIL, 1, 9, 0)
        val apr4 = calculateNextOccurrence(
            apr1, "DAILY", "", 0, "09:00",
            includeOnHolidays = false,
            referenceTimeMillis = apr1
        )
        assertEquals(cal(2026, Calendar.APRIL, 4, 9, 0), apr4)
    }
}
