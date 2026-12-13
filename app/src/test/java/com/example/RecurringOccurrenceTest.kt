package com.example

import com.example.data.model.OccurrenceIdentity
import com.example.data.model.calculateNextOccurrence
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar

class RecurringOccurrenceTest {
    @Test fun stableIdentityAndDistinctDates() {
        val a = OccurrenceIdentity.of("series-a", 123L)
        assertEquals(a, OccurrenceIdentity.of("series-a", 123L))
        assertNotEquals(a, OccurrenceIdentity.of("series-a", 124L))
        assertNotEquals(a, OccurrenceIdentity.of("series-b", 123L))
        assertTrue(OccurrenceIdentity.isOccurrence(a))
    }
    @Test fun catchUpUsesDueNotWallClock() {
        val due = Calendar.getInstance().apply {
            set(2024, Calendar.JANUARY, 10, 9, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val next = calculateNextOccurrence(due.timeInMillis, "DAILY", "", 0, "09:00",
            true, referenceTimeMillis = due.timeInMillis)
        due.add(Calendar.DAY_OF_YEAR, 1)
        assertEquals(due.timeInMillis, next)
    }
    @Test fun weeklyUsesAndroidDays() {
        val due = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 12, 8, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val next = calculateNextOccurrence(due.timeInMillis, "WEEKLY", "7,1", 0, "7-08:00,1-08:00",
            true, referenceTimeMillis = due.timeInMillis)
        due.add(Calendar.DAY_OF_YEAR, 1)
        assertEquals(due.timeInMillis, next)
    }
}
