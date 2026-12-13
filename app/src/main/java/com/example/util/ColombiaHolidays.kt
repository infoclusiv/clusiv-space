package com.example.util

import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

data class ColombianHoliday(
    val year: Int,
    val month: Int, // Calendar.JANUARY (0) through Calendar.DECEMBER (11)
    val dayOfMonth: Int,
    val name: String,
    val dateMillis: Long
)

/**
 * Utility for calculating official public holidays in Colombia (Festivos en Colombia).
 * Implements Colombian statutory laws:
 * - Ley 51 de 1983 (Ley Emiliani) for movable holidays to the next Monday
 * - Gregorian Computus algorithm for Easter and Catholic liturgical holidays
 * - Fixed national holidays
 */
object ColombiaHolidays {
    private val cache = ConcurrentHashMap<Int, List<ColombianHoliday>>()
    private val lookupCache = ConcurrentHashMap<Int, Map<Int, ColombianHoliday>>()
    private val calendarThreadLocal = object : ThreadLocal<Calendar>() {
        override fun initialValue(): Calendar = Calendar.getInstance()
    }

    /**
     * Calculates all 18 Colombian statutory holidays for the specified year.
     */
    fun getHolidays(year: Int): List<ColombianHoliday> {
        val holidays = ArrayList<ColombianHoliday>(18)

        // 1. Fixed date holidays (always celebrated on the exact calendar date)
        holidays.add(createFixed(year, Calendar.JANUARY, 1, "Año Nuevo"))
        holidays.add(createFixed(year, Calendar.MAY, 1, "Día del Trabajo"))
        holidays.add(createFixed(year, Calendar.JULY, 20, "Día de la Independencia"))
        holidays.add(createFixed(year, Calendar.AUGUST, 7, "Batalla de Boyacá"))
        holidays.add(createFixed(year, Calendar.DECEMBER, 8, "Inmaculada Concepción"))
        holidays.add(createFixed(year, Calendar.DECEMBER, 25, "Navidad"))

        // 2. Easter Sunday
        val easterCal = getEasterSunday(year)

        // 3. Holy Week holidays (relative to Easter, fixed day of week)
        val juevesSanto = (easterCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -3) }
        holidays.add(fromCalendar(juevesSanto, "Jueves Santo"))

        val viernesSanto = (easterCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -2) }
        holidays.add(fromCalendar(viernesSanto, "Viernes Santo"))

        // 4. Fixed-date holidays moved to the following Monday (Ley Emiliani):
        holidays.add(createEmiliani(year, Calendar.JANUARY, 6, "Reyes Magos"))
        holidays.add(createEmiliani(year, Calendar.MARCH, 19, "Día de San José"))
        holidays.add(createEmiliani(year, Calendar.JUNE, 29, "San Pedro y San Pablo"))
        holidays.add(createEmiliani(year, Calendar.AUGUST, 15, "Asunción de la Virgen"))
        holidays.add(createEmiliani(year, Calendar.OCTOBER, 12, "Día de la Raza"))
        holidays.add(createEmiliani(year, Calendar.NOVEMBER, 1, "Todos los Santos"))
        holidays.add(createEmiliani(year, Calendar.NOVEMBER, 11, "Independencia de Cartagena"))

        // 5. Easter-dependent movable holidays moved to Monday (Ley Emiliani):
        // Ascensión del Señor: Easter + 40 days (Thursday) -> moved to following Monday (+43 days)
        val ascension = (easterCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 43) }
        holidays.add(fromCalendar(ascension, "Ascensión del Señor"))

        // Corpus Christi: Easter + 60 days (Thursday) -> moved to following Monday (+64 days)
        val corpusChristi = (easterCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 64) }
        holidays.add(fromCalendar(corpusChristi, "Corpus Christi"))

        // Sagrado Corazón de Jesús: Easter + 68 days (Friday) -> moved to following Monday (+71 days)
        val sagradoCorazon = (easterCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 71) }
        holidays.add(fromCalendar(sagradoCorazon, "Sagrado Corazón de Jesús"))

        return holidays.sortedBy { it.dateMillis }
    }

    private fun createFixed(year: Int, month: Int, day: Int, name: String): ColombianHoliday {
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return ColombianHoliday(year, month, day, name, cal.timeInMillis)
    }

    private fun createEmiliani(year: Int, month: Int, day: Int, name: String): ColombianHoliday {
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
        if (dayOfWeek != Calendar.MONDAY) {
            val daysToAdd = (Calendar.MONDAY - dayOfWeek + 7) % 7
            cal.add(Calendar.DAY_OF_YEAR, daysToAdd)
        }
        return ColombianHoliday(
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH),
            name,
            cal.timeInMillis
        )
    }

    private fun fromCalendar(cal: Calendar, name: String): ColombianHoliday {
        cal.apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return ColombianHoliday(
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH),
            name,
            cal.timeInMillis
        )
    }

    /**
     * Anonymous Gregorian Computus algorithm for Easter Sunday (Meeus/Jones/Butcher).
     */
    fun getEasterSunday(year: Int): Calendar {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31 // 3 for March, 4 for April
        val day = ((h + l - 7 * m + 114) % 31) + 1

        return Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1) // 0-based
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
    }

    fun getCachedHolidays(year: Int): List<ColombianHoliday> {
        return cache.getOrPut(year) { getHolidays(year) }
    }

    private fun getHolidayLookup(year: Int): Map<Int, ColombianHoliday> {
        return lookupCache.getOrPut(year) {
            getCachedHolidays(year).associateBy { it.month * 100 + it.dayOfMonth }
        }
    }

    fun isHoliday(year: Int, month: Int, dayOfMonth: Int): Boolean {
        return getHolidayLookup(year).containsKey(month * 100 + dayOfMonth)
    }

    fun isHoliday(timeMillis: Long): Boolean {
        val cal = calendarThreadLocal.get()!!
        cal.timeInMillis = timeMillis
        return isHoliday(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH))
    }

    fun isHoliday(calendar: Calendar): Boolean {
        return isHoliday(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH), calendar.get(Calendar.DAY_OF_MONTH))
    }

    fun getHoliday(year: Int, month: Int, dayOfMonth: Int): ColombianHoliday? {
        return getHolidayLookup(year)[month * 100 + dayOfMonth]
    }

    fun getHoliday(timeMillis: Long): ColombianHoliday? {
        val cal = calendarThreadLocal.get()!!
        cal.timeInMillis = timeMillis
        return getHoliday(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH))
    }

    fun getHoliday(calendar: Calendar): ColombianHoliday? {
        return getHoliday(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH), calendar.get(Calendar.DAY_OF_MONTH))
    }

    fun getHolidayName(calendar: Calendar): String? {
        return getHoliday(calendar)?.name
    }

    fun getHolidayName(timeMillis: Long): String? {
        return getHoliday(timeMillis)?.name
    }
}
