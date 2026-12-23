package com.example

import com.example.data.model.Reminder
import com.example.ui.dayAt
import com.example.ui.slotsForDay
import java.util.Calendar
import org.junit.Assert.*
import org.junit.Test

class SpaceDayTest {
    private fun at(day: Int, hour: Int) = Calendar.getInstance().apply {
        clear()
        set(2026,11,day,hour,0)
    }.timeInMillis

    private val one = Reminder(id=1,title="Plan",description="",dateTimeMillis=at(22,8),type="TASK")
    private val hourly = one.copy(id=2, type="REMINDER",dateTimeMillis=at(22,9), recurrenceType="DAILY",
        recurrenceDaysOfWeek="interval:60@09:00-12:00")

    @Test fun dayCombinesCompletedAndUpcomingWithoutDuplicates() {
        val rows=slotsForDay(listOf(hourly,one.copy(isCompleted=true),one.copy(id=3,dateTimeMillis=at(23,0))),at(22,0))
        assertEquals((8..12).map { at(22,it) },rows.map { it.due })
        assertTrue(rows.first().item.isCompleted)
        assertTrue(rows.last().item===hourly)
    }

    @Test fun agendaUsesLocalBoundariesAndDoesNotRepeatCompletedItems() {
        assertEquals(at(23,0),dayAt(at(22,12),1))
        val rows=slotsForDay(listOf(hourly,one.copy(isCompleted=true)),at(23,0))
        assertEquals((9..12).map { at(23,it) },rows.map { it.due })
        assertEquals(emptyList<Long>(),slotsForDay(listOf(hourly),at(21,0)).map { it.due })
    }

    @Test fun earlierOccurrenceAndNextSeriesAreSeparate() {
        val before=one.copy(id=4,dateTimeMillis=at(22,9),isCompleted=true)
        val rows=slotsForDay(listOf(before,hourly.copy(dateTimeMillis=at(22,10))),at(22,0))
        assertEquals((9..12).map { at(22,it) },rows.map { it.due })
        assertEquals(1,rows.count { it.item.isCompleted })
    }
}
