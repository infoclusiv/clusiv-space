package com.example

import com.example.voice.SpanishRegexVoiceReminderParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class VoiceReminderParserTest {

    private val parser = SpanishRegexVoiceReminderParser()

    private fun fixedNow(
        year: Int = 2026,
        month: Int = Calendar.NOVEMBER,
        day: Int = 16, // Monday
        hour: Int = 10,
        minute: Int = 0
    ): Long {
        return Calendar.getInstance().apply {
            set(year, month, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun parseRelativeMinutes() {
        val now = fixedNow(hour = 10, minute = 15)
        val draft = parser.parse("Recuérdame en 25 minutos revisar el horno", now)

        assertEquals("Revisar el horno", draft.title)
        assertEquals("ONCE", draft.recurrenceType)
        assertEquals(10, draft.hour)
        assertEquals(40, draft.minute)
        assertEquals(16, draft.dayOfMonth)
    }

    @Test
    fun parseTomorrowMorningWithoutConfusingManana() {
        val now = fixedNow(day = 16, hour = 10, minute = 0)
        val draft = parser.parse("Mañana a las 9 de la mañana cita médica", now)

        assertEquals("Cita médica", draft.title)
        assertEquals("ONCE", draft.recurrenceType)
        assertEquals(17, draft.dayOfMonth)
        assertEquals(9, draft.hour)
        assertEquals(0, draft.minute)
    }

    @Test
    fun parseTodayMorningKeepsToday() {
        val now = fixedNow(day = 16, hour = 7, minute = 0)
        val draft = parser.parse("Hoy a las 8 de la mañana tomar vitamina", now)

        assertEquals("Tomar vitamina", draft.title)
        assertEquals(16, draft.dayOfMonth)
        assertEquals(8, draft.hour)
        assertEquals(0, draft.minute)
    }

    @Test
    fun parseAfternoonTime() {
        val now = fixedNow(day = 16, hour = 10, minute = 0)
        val draft = parser.parse("Recuérdame hoy a las 3 y media de la tarde pagar el internet", now)

        assertEquals("Pagar el internet", draft.title)
        assertEquals(16, draft.dayOfMonth)
        assertEquals(15, draft.hour)
        assertEquals(30, draft.minute)
    }

    @Test
    fun parseDailyWithMultipleTimes() {
        val now = fixedNow()
        val draft = parser.parse("Todos los días a las 8 am y a las 8 pm tomar la pastilla", now)

        assertEquals("Tomar la pastilla", draft.title)
        assertEquals("DAILY", draft.recurrenceType)
        assertEquals(listOf("08:00", "20:00"), draft.dailyTimes)
    }

    @Test
    fun parseWeekdaysPresetAndExcludeHolidays() {
        val now = fixedNow()
        val draft = parser.parse("De lunes a viernes a las 6:30 am empacar los audífonos sin festivos", now)

        assertEquals("Empacar los audífonos", draft.title)
        assertEquals("WEEKLY", draft.recurrenceType)
        assertEquals(setOf(2, 3, 4, 5, 6), draft.weeklyDays)
        assertEquals(listOf("06:30"), draft.dailyTimes)
        assertFalse(draft.includeOnHolidays)
    }

    @Test
    fun parseSpecificWeeklyDays() {
        val now = fixedNow()
        val draft = parser.parse("Cada martes y jueves a las 6 pm ir al gimnasio", now)

        assertEquals("Ir al gimnasio", draft.title)
        assertEquals("WEEKLY", draft.recurrenceType)
        assertEquals(setOf(Calendar.TUESDAY, Calendar.THURSDAY), draft.weeklyDays)
        assertEquals(18, draft.hour)
        assertEquals(0, draft.minute)
    }

    @Test
    fun parseMonthlyDayOfMonth() {
        val now = fixedNow()
        val draft = parser.parse("El 15 de cada mes a las 9 am pagar el arriendo", now)

        assertEquals("Pagar el arriendo", draft.title)
        assertEquals("MONTHLY", draft.recurrenceType)
        assertEquals(15, draft.dayOfMonth)
        assertEquals(9, draft.hour)
        assertTrue(draft.includeOnHolidays)
    }

    @Test
    fun parseTaskType() {
        val now = fixedNow()
        val draft = parser.parse("Nueva tarea comprar leche y pan", now)

        assertEquals("Comprar leche y pan", draft.title)
        assertEquals("TASK", draft.type)
    }

    @Test
    fun parseSimplePhraseFallsBackGracefully() {
        val now = fixedNow(hour = 10, minute = 0)
        val draft = parser.parse("Comprar regalo de cumpleaños", now)

        assertEquals("Comprar regalo de cumpleaños", draft.title)
        assertEquals("ONCE", draft.recurrenceType)
        assertEquals(10, draft.hour)
        assertEquals(10, draft.minute)
    }

    @Test
    fun parseSpokenHourFollowedByActionWithY() {
        val now = fixedNow(day = 16, hour = 7, minute = 0)
        val draft = parser.parse("Hoy a las 8 y sacar el perro", now)

        assertEquals("Sacar el perro", draft.title)
        assertEquals(8, draft.hour)
        assertEquals(0, draft.minute)
    }

    @Test
    fun parseExplicitFebruaryDateOnDay31DoesNotRollIntoMarch() {
        val now = fixedNow(year = 2026, month = Calendar.JANUARY, day = 31, hour = 10, minute = 0)
        val draft = parser.parse("El 14 de febrero a las 10 am regalo", now)

        assertEquals("Regalo", draft.title)
        assertEquals(Calendar.FEBRUARY, draft.month)
        assertEquals(14, draft.dayOfMonth)
    }

    @Test
    fun parseGoogleSttSpacedPmFormat() {
        val now = fixedNow(day = 16, hour = 13, minute = 15)
        val draft = parser.parse("Recuérdame mañana a las 3:00 p. m. pagar el recibo de la luz", now)

        assertEquals("Pagar el recibo de la luz", draft.title)
        assertEquals(17, draft.dayOfMonth)
        assertEquals(15, draft.hour)
        assertEquals(0, draft.minute)
    }

    @Test
    fun parseTodayAfternoonWithoutQualifierInTheAfternoon() {
        val now = fixedNow(day = 16, hour = 13, minute = 15)
        val draft = parser.parse("Hoy a las 4 comprar pan", now)

        assertEquals("Comprar pan", draft.title)
        assertEquals(16, draft.dayOfMonth)
        assertEquals(16, draft.hour)
        assertEquals(0, draft.minute)
    }

    @Test
    fun parseCreaUnRecordatorioParaManana() {
        val now = fixedNow(day = 16, hour = 16, minute = 19)
        val draft = parser.parse(
            "crea un recordatorio para mañana a las 9 de la mañana para abrir la ventana",
            now
        )

        assertEquals("Abrir la ventana", draft.title)
        assertEquals(17, draft.dayOfMonth)
        assertEquals(9, draft.hour)
        assertEquals(0, draft.minute)
    }

    @Test
    fun parseImperativeAndConversationalPrefixes() {
        val now = fixedNow(day = 16, hour = 10, minute = 0)

        val d1 = parser.parse("Ponme una alarma para hoy a las 5 de la tarde sacar al perro", now)
        assertEquals("Sacar al perro", d1.title)
        assertEquals(17, d1.hour)

        val d2 = parser.parse("Por favor avísame en 15 minutos revisar el horno", now)
        assertEquals("Revisar el horno", d2.title)
        assertEquals(10, d2.hour)
        assertEquals(15, d2.minute)

        val d3 = parser.parse("Necesito que me recuerdes mañana a las 8 am enviar el correo", now)
        assertEquals("Enviar el correo", d3.title)
        assertEquals(17, d3.dayOfMonth)
        assertEquals(8, d3.hour)

        val d4 = parser.parse("me gustaría Crear un recordatorio para mañana a las 8 de la mañana para abrir la ventana", now)
        assertEquals("Abrir la ventana", d4.title)
        assertEquals(17, d4.dayOfMonth)
        assertEquals(8, d4.hour)
    }

    @Test
    fun refinerCleansStuttersAndSpacingGlitches() {
        assertEquals(
            "Mañana a las 3 pm pagar el recibo",
            com.example.voice.SpanishTranscriptRefiner.clean("Mañana alas 3 pm pagar pagar el el recibo")
        )
        assertEquals(
            "Cita al mediodía",
            com.example.voice.SpanishTranscriptRefiner.clean("Cita al medio dia")
        )
    }

    @Test
    fun parseWithAlternativesPicksCleanerCandidateWhenConfidenceLow() {
        val now = fixedNow(day = 16, hour = 10, minute = 0)
        val draft = parser.parseWithAlternatives(
            transcript = "mañana x k pagar el recibo",
            alternatives = listOf("mañana a las 9 de la mañana pagar el recibo"),
            confidenceScores = listOf(0.32f, 0.78f),
            nowMillis = now
        )

        assertEquals("Pagar el recibo", draft.title)
        assertEquals(17, draft.dayOfMonth)
        assertEquals(9, draft.hour)
        assertTrue(draft.transcriptAlternatives.isNotEmpty())
    }
}
