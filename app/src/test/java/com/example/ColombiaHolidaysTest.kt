package com.example

import com.example.data.model.calculateNextOccurrence
import com.example.util.ColombiaHolidays
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar

class ColombiaHolidaysTest {

    @Test
    fun testColombianHolidaysCountAndDates2026() {
        val holidays2026 = ColombiaHolidays.getHolidays(2026)
        assertEquals("Debe haber exactamente 18 días festivos en Colombia en 2026", 18, holidays2026.size)

        // 1. Fixed date holidays
        assertTrue("1 de Enero es Año Nuevo", ColombiaHolidays.isHoliday(2026, Calendar.JANUARY, 1))
        assertEquals("Año Nuevo", ColombiaHolidays.getHoliday(2026, Calendar.JANUARY, 1)?.name)

        assertTrue("1 de Mayo es Día del Trabajo", ColombiaHolidays.isHoliday(2026, Calendar.MAY, 1))
        assertTrue("20 de Julio es Día de la Independencia", ColombiaHolidays.isHoliday(2026, Calendar.JULY, 20))
        assertTrue("7 de Agosto es Batalla de Boyacá", ColombiaHolidays.isHoliday(2026, Calendar.AUGUST, 7))
        assertTrue("8 de Diciembre es Inmaculada Concepción", ColombiaHolidays.isHoliday(2026, Calendar.DECEMBER, 8))
        assertTrue("25 de Diciembre es Navidad", ColombiaHolidays.isHoliday(2026, Calendar.DECEMBER, 25))

        // 2. Easter 2026 is April 5
        // Jueves Santo: April 2, 2026
        assertTrue("2 de Abril 2026 es Jueves Santo", ColombiaHolidays.isHoliday(2026, Calendar.APRIL, 2))
        assertEquals("Jueves Santo", ColombiaHolidays.getHoliday(2026, Calendar.APRIL, 2)?.name)

        // Viernes Santo: April 3, 2026
        assertTrue("3 de Abril 2026 es Viernes Santo", ColombiaHolidays.isHoliday(2026, Calendar.APRIL, 3))
        assertEquals("Viernes Santo", ColombiaHolidays.getHoliday(2026, Calendar.APRIL, 3)?.name)

        // 3. Ley Emiliani (Movable to following Monday)
        // Reyes Magos (Jan 6 -> Monday Jan 12)
        assertTrue("12 de Enero 2026 es Reyes Magos (puente)", ColombiaHolidays.isHoliday(2026, Calendar.JANUARY, 12))
        assertFalse("6 de Enero 2026 no es festivo porque se traslada al lunes 12", ColombiaHolidays.isHoliday(2026, Calendar.JANUARY, 6))

        // San José (Mar 19 -> Monday Mar 23)
        assertTrue("23 de Marzo 2026 es San José (puente)", ColombiaHolidays.isHoliday(2026, Calendar.MARCH, 23))

        // Ascensión (Easter + 43 days -> Monday May 18)
        assertTrue("18 de Mayo 2026 es Ascensión del Señor", ColombiaHolidays.isHoliday(2026, Calendar.MAY, 18))

        // Corpus Christi (Easter + 64 days -> Monday Jun 8)
        assertTrue("8 de Junio 2026 es Corpus Christi", ColombiaHolidays.isHoliday(2026, Calendar.JUNE, 8))

        // Sagrado Corazón (Easter + 71 days -> Monday Jun 15)
        assertTrue("15 de Junio 2026 es Sagrado Corazón de Jesús", ColombiaHolidays.isHoliday(2026, Calendar.JUNE, 15))

        // San Pedro y San Pablo (Jun 29 is Monday)
        assertTrue("29 de Junio 2026 es San Pedro y San Pablo", ColombiaHolidays.isHoliday(2026, Calendar.JUNE, 29))

        // Asunción (Aug 15 was Saturday -> Monday Aug 17)
        assertTrue("17 de Agosto 2026 es Asunción de la Virgen", ColombiaHolidays.isHoliday(2026, Calendar.AUGUST, 17))

        // Día de la Raza (Oct 12 is Monday)
        assertTrue("12 de Octubre 2026 es Día de la Raza", ColombiaHolidays.isHoliday(2026, Calendar.OCTOBER, 12))

        // Todos los Santos (Nov 1 was Sunday -> Monday Nov 2)
        assertTrue("2 de Noviembre 2026 es Todos los Santos", ColombiaHolidays.isHoliday(2026, Calendar.NOVEMBER, 2))

        // Independencia de Cartagena (Nov 11 was Wednesday -> Monday Nov 16)
        assertTrue("16 de Noviembre 2026 es Independencia de Cartagena", ColombiaHolidays.isHoliday(2026, Calendar.NOVEMBER, 16))

        // Regular non-holidays
        assertFalse("2 de Enero 2026 no es festivo", ColombiaHolidays.isHoliday(2026, Calendar.JANUARY, 2))
        assertFalse("10 de Marzo 2026 no es festivo", ColombiaHolidays.isHoliday(2026, Calendar.MARCH, 10))
    }

    @Test
    fun testReminderIncludeOnHolidaysToggle() {
        // Find a Monday holiday in 2099 (e.g. Reyes Magos) so it is always in the future
        val mondayHoliday = ColombiaHolidays.getHolidays(2099).first { holiday ->
            val cal = Calendar.getInstance().apply { timeInMillis = holiday.dateMillis }
            cal.get(Calendar.DAY_OF_WEEK) == Calendar.MONDAY
        }
        val baseCal = Calendar.getInstance().apply {
            timeInMillis = mondayHoliday.dateMillis
            add(Calendar.DAY_OF_YEAR, -1) // Sunday right before the Monday holiday
            set(Calendar.HOUR_OF_DAY, 9)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        // 1. Weekly reminder WITH holidays (includeOnHolidays = true) should land on the Monday holiday
        val nextWithHolidays = calculateNextOccurrence(
            baseTimeMillis = baseCal.timeInMillis,
            recurrenceType = "WEEKLY",
            recurrenceDaysOfWeek = "2", // Monday
            recurrenceDayOfMonth = 0,
            recurrenceTimes = "09:00",
            includeOnHolidays = true
        )
        val calWithHolidays = Calendar.getInstance().apply { timeInMillis = nextWithHolidays }
        assertEquals(mondayHoliday.year, calWithHolidays.get(Calendar.YEAR))
        assertEquals(mondayHoliday.month, calWithHolidays.get(Calendar.MONTH))
        assertEquals(mondayHoliday.dayOfMonth, calWithHolidays.get(Calendar.DAY_OF_MONTH))

        // 2. Weekly reminder WITHOUT holidays (includeOnHolidays = false) should skip the Monday holiday
        val nextWithoutHolidays = calculateNextOccurrence(
            baseTimeMillis = baseCal.timeInMillis,
            recurrenceType = "WEEKLY",
            recurrenceDaysOfWeek = "2", // Monday
            recurrenceDayOfMonth = 0,
            recurrenceTimes = "09:00",
            includeOnHolidays = false
        )
        val calWithoutHolidays = Calendar.getInstance().apply { timeInMillis = nextWithoutHolidays }
        assertFalse("Debe omitir el lunes festivo", ColombiaHolidays.isHoliday(calWithoutHolidays))
        assertTrue("La siguiente ocurrencia debe ser posterior al festivo", nextWithoutHolidays > nextWithHolidays)
    }

    @Test
    fun testCalculateNextOccurrenceSkipsHolidayWhenConfigured() {
        // Monday Nov 2, 2026 at 08:00 AM (Holiday)
        val mondayHolidayCal = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 2, 8, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }

        // Daily reminder with includeOnHolidays = false starting on Monday Nov 2
        // calculateNextOccurrence should skip Nov 2 and return Tuesday Nov 3!
        val nextTime = calculateNextOccurrence(
            baseTimeMillis = mondayHolidayCal.timeInMillis,
            recurrenceType = "DAILY",
            recurrenceDaysOfWeek = "",
            recurrenceDayOfMonth = 0,
            recurrenceTimes = "08:00",
            includeOnHolidays = false
        )

        val nextCal = Calendar.getInstance().apply { timeInMillis = nextTime }
        assertFalse("El día siguiente no debe ser festivo", ColombiaHolidays.isHoliday(nextCal))
    }
}
