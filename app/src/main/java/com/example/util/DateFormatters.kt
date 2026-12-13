package com.example.util

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Thread-safe reusable formatters and calendar helpers to avoid repeated
 * SimpleDateFormat / Calendar.getInstance() allocations in Compose lists and loops.
 */
object DateFormatters {
    private val esLocale = Locale("es", "ES")

    private val timeFormatThreadLocal = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    }

    private val dateFormatThreadLocal = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
    }

    private val dateTimeFormatThreadLocal = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
    }

    private val dateTimeSecondsFormatThreadLocal = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())
    }

    private val dayMonthEsFormatThreadLocal = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("dd MMM", esLocale)
    }

    private val calendarThreadLocal = object : ThreadLocal<Calendar>() {
        override fun initialValue(): Calendar = Calendar.getInstance()
    }

    fun formatTime(millis: Long): String =
        timeFormatThreadLocal.get()!!.format(Date(millis))

    fun formatDate(millis: Long): String =
        dateFormatThreadLocal.get()!!.format(Date(millis))

    fun formatDateTime(millis: Long): String =
        dateTimeFormatThreadLocal.get()!!.format(Date(millis))

    fun formatDateTimeSeconds(millis: Long): String =
        dateTimeSecondsFormatThreadLocal.get()!!.format(Date(millis))

    fun formatDayMonthUpperEs(millis: Long): String =
        dayMonthEsFormatThreadLocal.get()!!.format(Date(millis)).uppercase(esLocale)

    fun formatDateFromYmd(year: Int, month: Int, dayOfMonth: Int): String {
        val cal = calendarThreadLocal.get()!!
        cal.set(year, month, dayOfMonth, 0, 0, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return dateFormatThreadLocal.get()!!.format(cal.time)
    }

    fun getDayStartMillis(millis: Long): Long {
        val cal = calendarThreadLocal.get()!!
        cal.timeInMillis = millis
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    fun getDayOfWeek(millis: Long): Int {
        val cal = calendarThreadLocal.get()!!
        cal.timeInMillis = millis
        return cal.get(Calendar.DAY_OF_WEEK)
    }

    fun getYear(millis: Long): Int {
        val cal = calendarThreadLocal.get()!!
        cal.timeInMillis = millis
        return cal.get(Calendar.YEAR)
    }

    fun getRelativeDayLabel(millis: Long): String {
        val cal = calendarThreadLocal.get()!!
        cal.timeInMillis = millis
        val remYear = cal.get(Calendar.YEAR)
        val remDay = cal.get(Calendar.DAY_OF_YEAR)

        cal.timeInMillis = System.currentTimeMillis()
        val todayYear = cal.get(Calendar.YEAR)
        val todayDay = cal.get(Calendar.DAY_OF_YEAR)

        if (remYear == todayYear && remDay == todayDay) {
            return "HOY"
        }

        cal.add(Calendar.DAY_OF_YEAR, 1)
        val tomorrowYear = cal.get(Calendar.YEAR)
        val tomorrowDay = cal.get(Calendar.DAY_OF_YEAR)

        return if (remYear == tomorrowYear && remDay == tomorrowDay) {
            "MAÑ"
        } else {
            formatDayMonthUpperEs(millis)
        }
    }
}
