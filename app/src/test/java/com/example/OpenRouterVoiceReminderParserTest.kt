package com.example

import com.example.voice.OpenRouterModelOption
import com.example.voice.OpenRouterVoiceReminderParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OpenRouterVoiceReminderParserTest {

    private val parser = OpenRouterVoiceReminderParser()

    private fun fixedNow(): Calendar = Calendar.getInstance().apply {
        set(2026, Calendar.NOVEMBER, 16, 16, 0, 0)
        set(Calendar.MILLISECOND, 0)
    }

    @Test
    fun extractJsonObject_handlesMarkdownFencesAndPreamble() {
        val raw = """
            Claro, aquí tienes el JSON:
            ```json
            {
              "title": "Abrir la ventana",
              "year": 2026
            }
            ```
        """.trimIndent()

        val extracted = parser.extractJsonObject(raw)
        assertNotNull(extracted)
        assertTrue(extracted!!.startsWith("{"))
        assertTrue(extracted.endsWith("}"))
        assertTrue(extracted.contains("Abrir la ventana"))
    }

    @Test
    fun parseJsonToDraft_mapsFreeFormFieldsAndModelName() {
        val json = """
            {
              "title": "Abrir la ventana",
              "description": "Ventilar el cuarto unos minutos",
              "year": 2026,
              "month": 11,
              "dayOfMonth": 17,
              "hour": 9,
              "minute": 0,
              "recurrenceType": "ONCE",
              "weeklyDays": [],
              "dailyTimes": ["09:00"],
              "weeklySpecificTimes": [],
              "type": "REMINDER",
              "includeOnHolidays": true,
              "summaryChips": ["Mañana", "09:00"]
            }
        """.trimIndent()

        val draft = parser.parseJsonToDraft(
            rawTranscript = "quiero crear un recordatorio para mañana para abrir la ventana a las 9 de la mañana y ventilar el cuarto",
            jsonText = json,
            nowCal = fixedNow(),
            aiModelName = "google/gemma-4-31b-it:free"
        )

        assertTrue(draft.poweredByAi)
        assertEquals("google/gemma-4-31b-it:free", draft.aiModelName)
        assertEquals("Abrir la ventana", draft.title)
        assertEquals("Ventilar el cuarto unos minutos", draft.description)
        assertEquals(2026, draft.year)
        assertEquals(Calendar.NOVEMBER, draft.month)
        assertEquals(17, draft.dayOfMonth)
        assertEquals(9, draft.hour)
        assertEquals(0, draft.minute)
        assertEquals("ONCE", draft.recurrenceType)
        assertEquals(listOf("Mañana", "09:00"), draft.detectedSummary)
    }

    @Test
    fun parseJsonToDraft_mapsPerDayWeeklyTimesAndExcludesHolidays() {
        val json = """
            {
              "title": "Ir al gimnasio",
              "description": "Llevar toalla y agua",
              "year": 2026,
              "month": 11,
              "dayOfMonth": 16,
              "hour": 17,
              "minute": 30,
              "recurrenceType": "WEEKLY",
              "weeklyDays": [2, 4],
              "dailyTimes": ["17:30"],
              "weeklySpecificTimes": ["2-17:30", "4-07:00"],
              "type": "TASK",
              "includeOnHolidays": false,
              "summaryChips": ["Lun y Mié", "Sin festivos"]
            }
        """.trimIndent()

        val draft = parser.parseJsonToDraft(
            rawTranscript = "ponme una tarea de ir al gimnasio los lunes a las 5:30 pm y miércoles a las 7 am sin festivos",
            jsonText = json,
            nowCal = fixedNow(),
            aiModelName = "openrouter/free"
        )

        assertTrue(draft.poweredByAi)
        assertEquals("openrouter/free", draft.aiModelName)
        assertEquals("Ir al gimnasio", draft.title)
        assertEquals("TASK", draft.type)
        assertEquals("WEEKLY", draft.recurrenceType)
        assertFalse(draft.includeOnHolidays)
        assertEquals(setOf(2, 4), draft.weeklyDays)
        assertEquals(listOf("17:30"), draft.weeklyDayTimes[2])
        assertEquals(listOf("07:00"), draft.weeklyDayTimes[4])
    }

    @Test
    fun modelOptionFromId_fallsBackToFreeRouter() {
        assertEquals(
            OpenRouterModelOption.FREE_ROUTER,
            OpenRouterModelOption.fromModelId("unknown/model")
        )
        assertEquals(
            OpenRouterModelOption.GEMMA_4_31B_FREE,
            OpenRouterModelOption.fromModelId("google/gemma-4-31b-it:free")
        )
    }

    @Test
    fun extractJsonObject_stripsThinkingBlocksAndPicksValidSchemaObject() {
        val raw = """
            <thought>
            El usuario dijo {ejemplo previo} pero ahora debo armar el JSON final.
            </thought>
            ```json
            {
              "title": "Abrir la ventana",
              "description": "",
              "year": 2026,
              "month": 11,
              "dayOfMonth": 18,
              "hour": 8,
              "minute": 0
            }
            ```
        """.trimIndent()

        val extracted = parser.extractJsonObject(raw)
        assertNotNull(extracted)
        val draft = parser.parseJsonToDraft(
            rawTranscript = "me gustaría crear un recordatorio para mañana a las 8 de la mañana para abrir la ventana",
            jsonText = extracted!!,
            nowCal = fixedNow(),
            aiModelName = "google/gemma-4-31b-it:free"
        )
        assertEquals("Abrir la ventana", draft.title)
        assertEquals(8, draft.hour)
        assertEquals(18, draft.dayOfMonth)
    }

    @Test
    fun extractMessageText_handlesJsonNullAndArrayParts() {
        val nullContentMsg = org.json.JSONObject("""{"content": null, "reasoning": "thinking"}""")
        assertEquals("", parser.extractMessageText(nullContentMsg))

        val arrayContentMsg = org.json.JSONObject(
            """{"content": [{"type": "text", "text": "{\"title\": \"Pagar luz\"}"}]}"""
        )
        assertEquals("""{"title": "Pagar luz"}""", parser.extractMessageText(arrayContentMsg))
    }

    @Test
    fun combineTranscripts_joinsPausesCleanly() {
        assertEquals(
            "Mañana a las ocho",
            com.example.voice.VoiceSpeechManager.combineTranscripts("", "Mañana a las ocho")
        )
        assertEquals(
            "Mañana a las ocho pagar el internet",
            com.example.voice.VoiceSpeechManager.combineTranscripts("Mañana a las ocho", "pagar el internet")
        )
    }

    @Test
    fun parseJsonToDraft_usesCorrectedTranscriptAndPreservesAlternatives() {
        val json = """
            {
              "correctedTranscript": "Recuérdame mañana a las 3 pm pagar la luz",
              "title": "Pagar la luz",
              "description": "",
              "year": 2026,
              "month": 11,
              "dayOfMonth": 17,
              "hour": 15,
              "minute": 0,
              "recurrenceType": "ONCE",
              "weeklyDays": [],
              "dailyTimes": ["15:00"],
              "weeklySpecificTimes": [],
              "type": "REMINDER",
              "includeOnHolidays": true,
              "summaryChips": ["Mañana", "15:00"]
            }
        """.trimIndent()

        val draft = parser.parseJsonToDraft(
            rawTranscript = "recuérdame mañana a las 3 pm pagar la los",
            jsonText = json,
            nowCal = fixedNow(),
            aiModelName = "google/gemma-4-31b-it:free",
            transcriptAlternatives = listOf("recuérdame mañana a las 3 pm pagar la luz")
        )

        assertEquals("Recuérdame mañana a las 3 pm pagar la luz", draft.rawTranscript)
        assertEquals("Pagar la luz", draft.title)
        assertEquals(listOf("recuérdame mañana a las 3 pm pagar la luz"), draft.transcriptAlternatives)
    }
}
