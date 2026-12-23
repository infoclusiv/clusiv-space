package com.example.voice

import android.content.Context
import android.util.Log
import com.example.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

private const val TAG = "OpenRouterVoiceParser"
private const val OPENROUTER_CHAT_URL = "https://openrouter.ai/api/v1/chat/completions"

enum class OpenRouterModelOption(
    val modelId: String,
    val displayName: String,
    val subtitle: String
) {
    FREE_ROUTER(
        modelId = "openrouter/free",
        displayName = "Free Models Router",
        subtitle = "Ruteo automático al mejor modelo gratuito disponible (recomendado)"
    ),
    GEMMA_4_31B_FREE(
        modelId = "google/gemma-4-31b-it:free",
        displayName = "Google: Gemma 4 31B",
        subtitle = "Modelo específico gratuito y rápido para español"
    );

    companion object {
        fun fromModelId(id: String?): OpenRouterModelOption {
            return entries.firstOrNull { it.modelId == id } ?: FREE_ROUTER
        }
    }
}

object OpenRouterPrefs {
    private const val PREFS_NAME = "openrouter_prefs"
    private const val KEY_SELECTED_MODEL = "selected_model_id"

    fun getSelectedModelId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_SELECTED_MODEL, OpenRouterModelOption.FREE_ROUTER.modelId)
        return OpenRouterModelOption.fromModelId(saved).modelId
    }

    fun setSelectedModelId(context: Context, modelId: String) {
        val validId = OpenRouterModelOption.fromModelId(modelId).modelId
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SELECTED_MODEL, validId)
            .apply()
    }
}

sealed interface OpenRouterParseResult {
    data class Success(val draft: VoiceReminderDraft) : OpenRouterParseResult
    data class Error(val message: String) : OpenRouterParseResult
}

class OpenRouterVoiceReminderParser(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()
) {

    suspend fun parseWithOpenRouter(
        transcript: String,
        preferredModelId: String = OpenRouterModelOption.FREE_ROUTER.modelId,
        nowMillis: Long = System.currentTimeMillis(),
        alternatives: List<String> = emptyList(),
        deviceKey: String = ""
    ): OpenRouterParseResult {
        val cleanTranscript = SpanishTranscriptRefiner.clean(transcript)
        if (cleanTranscript.isBlank()) {
            return OpenRouterParseResult.Error("No se recibió texto para interpretar.")
        }
        val cleanAlternatives = SpanishTranscriptRefiner.cleanAlternatives(cleanTranscript, alternatives)

        val apiKey = deviceKey.ifBlank { BuildConfig.OPENROUTER_API_KEY.trim() }
        if (apiKey.isBlank() || apiKey == "YOUR_OPENROUTER_API_KEY") {
            return OpenRouterParseResult.Error(
                "Añade tu clave en Ajustes → Modelo de voz con IA (OpenRouter)."
            )
        }

        val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }

        return try {
            withTimeout(45_000L) {
                val primaryResult = requestModel(
                    apiKey = apiKey,
                    modelId = preferredModelId,
                    cleanTranscript = cleanTranscript,
                    cleanAlternatives = cleanAlternatives,
                    nowCal = nowCal
                )

                if (primaryResult is OpenRouterParseResult.Error) {
                    val fallbackModelId = if (preferredModelId == OpenRouterModelOption.FREE_ROUTER.modelId) {
                        OpenRouterModelOption.GEMMA_4_31B_FREE.modelId
                    } else {
                        OpenRouterModelOption.FREE_ROUTER.modelId
                    }
                    Log.w(
                        TAG,
                        "$preferredModelId failed (${primaryResult.message}); retrying with $fallbackModelId"
                    )
                    val backupResult = requestModel(
                        apiKey = apiKey,
                        modelId = fallbackModelId,
                        cleanTranscript = cleanTranscript,
                        cleanAlternatives = cleanAlternatives,
                        nowCal = nowCal
                    )
                    if (backupResult is OpenRouterParseResult.Success) {
                        backupResult
                    } else {
                        primaryResult
                    }
                } else {
                    primaryResult
                }
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "OpenRouter voice parsing timed out", e)
            OpenRouterParseResult.Error("OpenRouter tardó más de 45 segundos en responder.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "OpenRouter voice parsing failed", e)
            OpenRouterParseResult.Error(
                e.localizedMessage ?: "No se pudo conectar con OpenRouter."
            )
        }
    }

    private suspend fun requestModel(
        apiKey: String,
        modelId: String,
        cleanTranscript: String,
        cleanAlternatives: List<String>,
        nowCal: Calendar
    ): OpenRouterParseResult = withContext(Dispatchers.IO) {
        val dayName = SimpleDateFormat("EEEE", Locale.forLanguageTag("es-CO")).format(nowCal.time)
        val isoNow = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(nowCal.time)
        val tzId = TimeZone.getDefault().id

        val systemPrompt = """
            Eres el intérprete de voz de una app Android de recordatorios en español.
            El usuario hablará de forma libre o coloquial, y el texto proviene de reconocimiento automático de voz (ASR), por lo que puede contener errores fonéticos, homófonos mal transcritos, palabras partidas o falta de tildes.
            Tu única salida DEBE ser un objeto JSON válido (sin texto adicional, sin etiquetas ni explicaciones) con exactamente estas claves:
            {
              "correctedTranscript": "string (frase completa dictada por el usuario reconstruida y corregida ortográfica y contextualmente en español, comparando la transcripción principal y sus alternativas sin inventar datos)",
              "title": "string (título fiel y claro de la acción con inicial en mayúscula; elimina únicamente muletillas como 'crea un recordatorio', 'recuérdame', 'necesito', fechas y horas, pero conserva nombres propios, números, rutas, lugares y detalles exactos que dijo el usuario)",
              "description": "string (detalles extra o instrucciones adicionales mencionadas; cadena vacía \"\" si no hay)",
              "year": integer (4 dígitos, ej. 2026),
              "month": integer (1 a 12),
              "dayOfMonth": integer (1 a 31),
              "hour": integer (formato 24h, 0 a 23),
              "minute": integer (0 a 59),
              "recurrenceType": "ONCE" | "DAILY" | "WEEKLY" | "MONTHLY",
              "weeklyDays": [integers 1..7 donde 1=Domingo, 2=Lunes, 3=Martes, 4=Miércoles, 5=Jueves, 6=Viernes, 7=Sábado],
              "dailyTimes": ["HH:mm"],
              "weeklySpecificTimes": ["D-HH:mm" solo si pide horas distintas para días distintos en WEEKLY],
              "type": "REMINDER" | "TASK",
              "includeOnHolidays": boolean (true por defecto; false solo si pide omitir festivos o solo días hábiles),
              "playAlarmSound": boolean (false por defecto; true solo si pide explícitamente activar sonido de alarma o que suene alarma),
              "summaryChips": ["hasta 4 etiquetas breves en español resumiendo fecha, hora o repetición"]
            }

            Reglas clave:
            - Si se envían "Alternativas del reconocedor de voz", compáralas con la transcripción principal para elegir o reconstruir las palabras más coherentes en español (por ejemplo: corregir homófonos o errores fonéticos obvios del micrófono).
            - NO resumas en exceso ni cambies el sentido de lo que dijo el usuario en "title" y "description"; respeta sus palabras exactas ya corregidas.
            - Calcula fechas y horas usando exactamente la fecha, hora, día de la semana y zona horaria actuales enviadas en el mensaje del usuario.
            - "en 20 minutos", "en media hora", "ahorita en 2 horas": suma el tiempo exacto a la hora actual.
            - "mañana", "pasado mañana", "el próximo lunes", "este viernes": calcula el año, mes (1..12) y día exactos.
            - Si menciona una hora sin fecha y esa hora ya pasó hoy, prográmalo para mañana.
            - Si menciona fecha pero no hora, usa 09:00. Si no menciona ni fecha ni hora, usa +10 minutos desde la hora actual.
            - Si pide varias horas al día, ponlas en "dailyTimes" como ["08:00","20:00"] y usa la primera en "hour"/"minute".
            - Si menciona una frase de ejemplo como "crea un recordatorio para mañana a las 9 de la mañana para abrir la ventana", "title" debe ser "Abrir la ventana".
        """.trimIndent()

        val alternativesSection = if (cleanAlternatives.isNotEmpty()) {
            buildString {
                appendLine()
                appendLine("Alternativas del reconocedor de voz (ordenadas por probabilidad):")
                cleanAlternatives.forEachIndexed { idx, alt ->
                    appendLine("${idx + 2}. \"$alt\"")
                }
            }.trimEnd()
        } else {
            ""
        }

        val userPrompt = """
            Fecha y hora actual del dispositivo: $isoNow ($dayName), zona horaria: $tzId.
            Transcripción principal dictada por el usuario:
            "$cleanTranscript"$alternativesSection
        """.trimIndent()

        val requestPayload = JSONObject().apply {
            put("model", modelId)
            put("temperature", 0.1)
            put("max_tokens", 2048)
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", systemPrompt)
                    })
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", userPrompt)
                    })
                }
            )
        }

        val request = Request.Builder()
            .url(OPENROUTER_CHAT_URL)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .addHeader("HTTP-Referer", "https://aistudio.google.com")
            .addHeader("X-Title", "Recordatorios Android")
            .post(requestPayload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val errorMsg = parseOpenRouterError(rawBody, response.code)
                    Log.e(TAG, "OpenRouter HTTP ${response.code} for $modelId: $errorMsg")
                    return@withContext OpenRouterParseResult.Error(errorMsg)
                }

                if (rawBody.isBlank()) {
                    return@withContext OpenRouterParseResult.Error("OpenRouter devolvió una respuesta vacía.")
                }

                val rootJson = JSONObject(rawBody)
                val actualModel = rootJson.optString("model", modelId).ifBlank { modelId }
                val choices = rootJson.optJSONArray("choices")
                val firstChoice = choices?.optJSONObject(0)
                val messageObj = firstChoice?.optJSONObject("message")

                val contentText = extractMessageText(messageObj)
                val reasoningFallback = extractReasoningText(messageObj)

                if (contentText.isBlank() && reasoningFallback.isBlank()) {
                    Log.w(TAG, "OpenRouter empty message for $actualModel: $rawBody")
                    return@withContext OpenRouterParseResult.Error("El modelo no devolvió contenido.")
                }

                val jsonPayload = extractJsonObject(contentText)
                    ?: extractJsonObject(reasoningFallback)
                    ?: run {
                        Log.w(
                            TAG,
                            "OpenRouter unexpected format from $actualModel. content=${contentText.take(300)} reasoning=${reasoningFallback.take(300)}"
                        )
                        return@withContext OpenRouterParseResult.Error(
                            "El modelo respondió en un formato inesperado."
                        )
                    }

                val draft = parseJsonToDraft(
                    rawTranscript = cleanTranscript,
                    jsonText = jsonPayload,
                    nowCal = nowCal,
                    aiModelName = actualModel,
                    transcriptAlternatives = cleanAlternatives
                )
                OpenRouterParseResult.Success(draft)
            }
        } catch (e: IOException) {
            Log.e(TAG, "Network error calling OpenRouter ($modelId)", e)
            OpenRouterParseResult.Error("Error de red al conectar con OpenRouter.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error parsing OpenRouter response ($modelId)", e)
            OpenRouterParseResult.Error(e.localizedMessage ?: "Error interpretando respuesta de OpenRouter.")
        }
    }

    internal fun extractMessageText(messageObj: JSONObject?): String {
        if (messageObj == null || messageObj.isNull("content")) return ""
        val rawContent = messageObj.opt("content") ?: return ""
        return when (rawContent) {
            is String -> rawContent.trim()
            is JSONArray -> {
                buildString {
                    for (i in 0 until rawContent.length()) {
                        val part = rawContent.opt(i)
                        when (part) {
                            is String -> append(part)
                            is JSONObject -> {
                                if (!part.isNull("text")) {
                                    append(part.optString("text", ""))
                                }
                            }
                        }
                    }
                }.trim()
            }
            else -> rawContent.toString().trim()
        }
    }

    private fun extractReasoningText(messageObj: JSONObject?): String {
        if (messageObj == null) return ""
        val keys = listOf("reasoning", "reasoning_content")
        for (key in keys) {
            if (!messageObj.isNull(key)) {
                val text = messageObj.optString(key, "").trim()
                if (text.isNotBlank()) return text
            }
        }
        return ""
    }

    internal fun extractJsonObject(rawContent: String): String? {
        if (rawContent.isBlank()) return null

        // Remove <think>...</think> and <thought>...</thought> blocks emitted by reasoning models
        val withoutThinking = rawContent
            .replace(Regex("(?is)<think>.*?</think>"), " ")
            .replace(Regex("(?is)<thought>.*?</thought>"), " ")
            .trim()

        val cleaned = withoutThinking
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val candidates = findBalancedJsonObjects(cleaned)
            .ifEmpty { findBalancedJsonObjects(rawContent) }

        val validCandidates = candidates.filter { candidate ->
            runCatching { JSONObject(candidate) }.isSuccess
        }
        if (validCandidates.isEmpty()) return null

        // Prefer the last valid JSON object that looks like our reminder schema
        val schemaMatch = validCandidates.lastOrNull { candidate ->
            val obj = JSONObject(candidate)
            obj.has("title") || obj.has("hour") || obj.has("year")
        }
        return schemaMatch ?: validCandidates.last()
    }

    private fun findBalancedJsonObjects(text: String): List<String> {
        val results = mutableListOf<String>()
        var depth = 0
        var startIdx = -1
        var inString = false
        var escaped = false

        for (i in text.indices) {
            val ch = text[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
                continue
            }

            when (ch) {
                '"' -> inString = true
                '{' -> {
                    if (depth == 0) startIdx = i
                    depth++
                }
                '}' -> {
                    if (depth > 0) {
                        depth--
                        if (depth == 0 && startIdx != -1) {
                            results.add(text.substring(startIdx, i + 1))
                            startIdx = -1
                        }
                    }
                }
            }
        }
        return results
    }

    internal fun parseJsonToDraft(
        rawTranscript: String,
        jsonText: String,
        nowCal: Calendar,
        aiModelName: String = "",
        transcriptAlternatives: List<String> = emptyList()
    ): VoiceReminderDraft {
        val json = JSONObject(jsonText)
        val defaultCal = (nowCal.clone() as Calendar).apply { add(Calendar.MINUTE, 10) }

        val correctedTranscript = json.optString("correctedTranscript", "").trim().ifBlank { rawTranscript }
        val title = json.optString("title", "").trim().ifBlank { correctedTranscript }
        val description = json.optString("description", "").trim()

        val year = json.optInt("year", defaultCal.get(Calendar.YEAR)).coerceIn(2020, 2100)
        val monthOneBased = json.optInt("month", defaultCal.get(Calendar.MONTH) + 1).coerceIn(1, 12)
        val monthZeroBased = monthOneBased - 1

        val tempCal = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, monthZeroBased)
        }
        val maxDay = tempCal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val dayOfMonth = json.optInt("dayOfMonth", defaultCal.get(Calendar.DAY_OF_MONTH)).coerceIn(1, maxDay)
        tempCal.set(Calendar.DAY_OF_MONTH, dayOfMonth)

        val hour = json.optInt("hour", defaultCal.get(Calendar.HOUR_OF_DAY)).coerceIn(0, 23)
        val minute = json.optInt("minute", defaultCal.get(Calendar.MINUTE)).coerceIn(0, 59)

        val rawRecurrence = json.optString("recurrenceType", "ONCE").uppercase(Locale.ROOT)
        val recurrenceType = if (rawRecurrence in setOf("ONCE", "DAILY", "WEEKLY", "MONTHLY")) {
            rawRecurrence
        } else {
            "ONCE"
        }

        val weeklyDays = parseIntArray(json.optJSONArray("weeklyDays"))
            .filter { it in 1..7 }
            .toMutableSet()

        val dailyTimes = parseStringArray(json.optJSONArray("dailyTimes"))
            .mapNotNull { normalizeHm(it) }
            .distinct()
            .sorted()

        val weeklySpecificMap = mutableMapOf<Int, MutableList<String>>()
        val specificEntries = parseStringArray(json.optJSONArray("weeklySpecificTimes"))
        for (entry in specificEntries) {
            val parts = entry.split("-")
            if (parts.size == 2) {
                val d = parts[0].trim().toIntOrNull()
                val hm = normalizeHm(parts[1])
                if (d != null && d in 1..7 && hm != null) {
                    weeklyDays.add(d)
                    weeklySpecificMap.getOrPut(d) { mutableListOf() }.add(hm)
                }
            }
        }
        val cleanWeeklyDayTimes = weeklySpecificMap.mapValues { (_, list) -> list.distinct().sorted() }

        val finalWeeklyDays = if (weeklyDays.isNotEmpty()) {
            weeklyDays.toSet()
        } else {
            setOf(tempCal.get(Calendar.DAY_OF_WEEK))
        }

        val primaryHm = String.format(Locale.US, "%02d:%02d", hour, minute)
        val finalDailyTimes = dailyTimes.ifEmpty { listOf(primaryHm) }

        val rawType = json.optString("type", "REMINDER").uppercase(Locale.ROOT)
        val type = if (rawType == "TASK") "TASK" else "REMINDER"

        val includeOnHolidays = json.optBoolean("includeOnHolidays", true)
        val playAlarmSound = json.optBoolean("playAlarmSound", false)

        val chips = parseStringArray(json.optJSONArray("summaryChips"))
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(4)

        val finalSummary = if (chips.isNotEmpty()) {
            chips
        } else {
            listOf(
                String.format(Locale.US, "%02d/%02d", dayOfMonth, monthOneBased),
                "Hora: $primaryHm"
            )
        }

        return VoiceReminderDraft(
            rawTranscript = correctedTranscript,
            title = title,
            description = description,
            year = year,
            month = monthZeroBased,
            dayOfMonth = dayOfMonth,
            hour = hour,
            minute = minute,
            recurrenceType = recurrenceType,
            weeklyDays = finalWeeklyDays,
            dailyTimes = finalDailyTimes,
            weeklyDayTimes = cleanWeeklyDayTimes,
            type = type,
            includeOnHolidays = includeOnHolidays,
            detectedSummary = finalSummary,
            poweredByAi = true,
            aiModelName = aiModelName,
            transcriptAlternatives = transcriptAlternatives,
            playAlarmSound = playAlarmSound
        )
    }

    private fun parseOpenRouterError(rawBody: String, statusCode: Int): String {
        val parsedMsg = runCatching {
            val json = JSONObject(rawBody)
            json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: json.optString("message").takeIf { it.isNotBlank() }
        }.getOrNull()

        return when (statusCode) {
            401 -> "API key de OpenRouter inválida o expirada (401)."
            402 -> "Sin créditos disponibles en OpenRouter (402)."
            429 -> parsedMsg ?: "Límite temporal de peticiones en OpenRouter (429)."
            else -> parsedMsg ?: "Error OpenRouter (HTTP $statusCode)."
        }
    }

    private fun parseIntArray(array: JSONArray?): List<Int> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { idx ->
            array.optInt(idx, -1).takeIf { it != -1 }
        }
    }

    private fun parseStringArray(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { idx ->
            array.optString(idx, "").trim().takeIf { it.isNotBlank() }
        }
    }

    private fun normalizeHm(raw: String): String? {
        val parts = raw.trim().split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return String.format(Locale.US, "%02d:%02d", h, m)
    }
}
