package com.example.voice

import java.text.Normalizer
import java.util.Calendar
import java.util.Locale

data class VoiceReminderDraft(
    val rawTranscript: String,
    val title: String,
    val description: String = "",
    val year: Int,
    val month: Int, // 0-based Calendar.MONTH
    val dayOfMonth: Int,
    val hour: Int,
    val minute: Int,
    val recurrenceType: String, // "ONCE", "DAILY", "WEEKLY", "MONTHLY"
    val weeklyDays: Set<Int>, // Calendar.SUNDAY (1) .. Calendar.SATURDAY (7)
    val dailyTimes: List<String>, // "HH:mm"
    val weeklyDayTimes: Map<Int, List<String>> = emptyMap(),
    val type: String, // "REMINDER" or "TASK"
    val includeOnHolidays: Boolean,
    val detectedSummary: List<String>,
    val poweredByAi: Boolean = false,
    val aiModelName: String = "",
    val transcriptAlternatives: List<String> = emptyList(),
    val playAlarmSound: Boolean = false
)

interface ReminderVoiceParser {
    fun parse(
        transcript: String,
        nowMillis: Long = System.currentTimeMillis()
    ): VoiceReminderDraft
}

class SpanishRegexVoiceReminderParser : ReminderVoiceParser {

    private data class NormalizedText(
        val original: String,
        val normalized: String,
        val normToOrigStart: IntArray,
        val normToOrigEnd: IntArray
    )

    private data class TimeMatch(
        val range: IntRange,
        val hour: Int,
        val minute: Int,
        val hasExplicitPeriod: Boolean
    )

    fun parseWithAlternatives(
        transcript: String,
        alternatives: List<String> = emptyList(),
        confidenceScores: List<Float> = emptyList(),
        nowMillis: Long = System.currentTimeMillis()
    ): VoiceReminderDraft {
        val chosen = SpanishTranscriptRefiner.pickBestLocalCandidate(
            primary = transcript,
            alternatives = alternatives,
            confidenceScores = confidenceScores
        )
        val cleanedAlternatives = SpanishTranscriptRefiner.cleanAlternatives(chosen, listOf(transcript) + alternatives)
        return parse(chosen, nowMillis).copy(transcriptAlternatives = cleanedAlternatives)
    }

    override fun parse(transcript: String, nowMillis: Long): VoiceReminderDraft {
        val trimmed = SpanishTranscriptRefiner.clean(transcript)
        val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }

        val defaultCal = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            add(Calendar.MINUTE, 10)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        if (trimmed.isBlank()) {
            val defaultTime = formatHm(
                defaultCal.get(Calendar.HOUR_OF_DAY),
                defaultCal.get(Calendar.MINUTE)
            )
            return VoiceReminderDraft(
                rawTranscript = trimmed,
                title = "",
                year = defaultCal.get(Calendar.YEAR),
                month = defaultCal.get(Calendar.MONTH),
                dayOfMonth = defaultCal.get(Calendar.DAY_OF_MONTH),
                hour = defaultCal.get(Calendar.HOUR_OF_DAY),
                minute = defaultCal.get(Calendar.MINUTE),
                recurrenceType = "ONCE",
                weeklyDays = setOf(defaultCal.get(Calendar.DAY_OF_WEEK)),
                dailyTimes = listOf(defaultTime),
                type = "REMINDER",
                includeOnHolidays = true,
                detectedSummary = emptyList()
            )
        }

        val normText = normalizeWithMapping(trimmed)
        val norm = normText.normalized
        val rangesToRemove = mutableListOf<IntRange>()
        val summary = mutableListOf<String>()

        // 1. Detect type (TASK vs REMINDER)
        var detectedType = "REMINDER"
        val taskRegex = Regex("""\b(nueva\s+tarea|agregar\s+tarea|crear\s+tarea|tarea)\b""")
        taskRegex.find(norm)?.let { match ->
            detectedType = "TASK"
            rangesToRemove.add(match.range)
            summary.add("Tipo: Tarea")
        }

        // 2. Detect Colombian holiday preference
        var includeOnHolidays = true
        val excludeHolidaysRegex = Regex(
            """\b(sin\s+(los\s+)?(dias\s+)?festivos|excepto\s+(los\s+)?(dias\s+)?festivos|no\s+(en\s+)?(dias\s+)?festivos|no\s+incluir\s+festivos|solo\s+dias\s+habiles|en\s+dias\s+habiles)\b"""
        )
        val includeHolidaysRegex = Regex(
            """\b(con\s+(los\s+)?(dias\s+)?festivos|incluir\s+(los\s+)?festivos|tambien\s+en\s+festivos)\b"""
        )
        excludeHolidaysRegex.find(norm)?.let { match ->
            includeOnHolidays = false
            rangesToRemove.add(match.range)
            summary.add("Sin festivos")
        } ?: includeHolidaysRegex.find(norm)?.let { match ->
            includeOnHolidays = true
            rangesToRemove.add(match.range)
        }

        // 2b. Detect explicit alarm sound preference (default false)
        var playAlarmSound = false
        val alarmSoundRegex = Regex(
            """\b((con|activar)\s+(el\s+)?sonido\s+de\s+alarma|activar\s+(la\s+)?alarma|con\s+alarma|que\s+suene\s+(la\s+)?alarma)\b"""
        )
        alarmSoundRegex.find(norm)?.let { match ->
            playAlarmSound = true
            rangesToRemove.add(match.range)
            summary.add("Con alarma")
        }

        // 3. Detect relative offset ("en 20 minutos", "en media hora", "en 2 horas")
        val targetCal = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        var hasExplicitDate = false
        var hasExplicitTime = false
        var relativeMatched = false

        val relativeHalfHourRegex = Regex("""\b(en|dentro\s+de)\s+(una?\s+)?media\s+hora\b""")
        val relativeQuarterHourRegex = Regex("""\b(en|dentro\s+de)\s+un\s+cuarto\s+de\s+hora\b""")
        val relativeNumericRegex = Regex(
            """\b(en|dentro\s+de)\s+([a-z0-9]+(?:\s+y\s+[a-z0-9]+)?)\s+(minutos?|mins?|horas?|hrs?)(?:\s+y\s+(media|cuarto|[a-z0-9]+\s+minutos?))?\b"""
        )

        relativeHalfHourRegex.find(norm)?.let { match ->
            targetCal.add(Calendar.MINUTE, 30)
            rangesToRemove.add(match.range)
            hasExplicitDate = true
            hasExplicitTime = true
            relativeMatched = true
            summary.add("En 30 min")
        } ?: relativeQuarterHourRegex.find(norm)?.let { match ->
            targetCal.add(Calendar.MINUTE, 15)
            rangesToRemove.add(match.range)
            hasExplicitDate = true
            hasExplicitTime = true
            relativeMatched = true
            summary.add("En 15 min")
        } ?: relativeNumericRegex.find(norm)?.let { match ->
            val qty = parseSpanishNumber(match.groupValues[2])
            if (qty != null && qty > 0) {
                val unit = match.groupValues[3]
                val extra = match.groupValues[4]
                if (unit.startsWith("hora") || unit.startsWith("hr")) {
                    targetCal.add(Calendar.HOUR_OF_DAY, qty)
                    if (extra == "media") {
                        targetCal.add(Calendar.MINUTE, 30)
                    } else if (extra == "cuarto") {
                        targetCal.add(Calendar.MINUTE, 15)
                    } else if (extra.isNotBlank()) {
                        val extraMins = parseSpanishNumber(extra.removeSuffix("minutos").removeSuffix("minuto").trim())
                        if (extraMins != null) targetCal.add(Calendar.MINUTE, extraMins)
                    }
                } else {
                    targetCal.add(Calendar.MINUTE, qty)
                }
                rangesToRemove.add(match.range)
                hasExplicitDate = true
                hasExplicitTime = true
                relativeMatched = true
                val formatted = formatHm(
                    targetCal.get(Calendar.HOUR_OF_DAY),
                    targetCal.get(Calendar.MINUTE)
                )
                summary.add("Hora: $formatted")
            }
        }

        // 4. Detect recurrence
        var recurrenceType = "ONCE"
        val weeklyDays = mutableSetOf<Int>()

        if (!relativeMatched) {
            val dailyRegex = Regex("""\b(todos\s+los\s+dias|cada\s+dia|diariamente|diario)\b""")
            val monthlyPatternRegex = Regex(
                """\b((el|los)\s+([0-9]{1,2}|[a-z]+)\s+de\s+cada\s+mes|todos\s+los\s+meses|cada\s+mes|mensualmente|mensual)\b"""
            )
            val weekdaysPresetRegex = Regex("""\b((de\s+)?lunes\s+a\s+viernes|entre\s+semana)\b""")
            val weekendPresetRegex = Regex("""\b((los\s+)?fines?\s+de\s+semana|sabados?\s+y\s+domingos?)\b""")
            val allWeekPresetRegex = Regex("""\btodos\s+los\s+dias\s+de\s+la\s+semana\b""")

            when {
                allWeekPresetRegex.containsMatchIn(norm) -> {
                    val m = allWeekPresetRegex.find(norm)!!
                    recurrenceType = "WEEKLY"
                    weeklyDays.addAll(listOf(2, 3, 4, 5, 6, 7, 1))
                    rangesToRemove.add(m.range)
                    summary.add("Semanal: Todos los días")
                }
                weekdaysPresetRegex.containsMatchIn(norm) -> {
                    val m = weekdaysPresetRegex.find(norm)!!
                    recurrenceType = "WEEKLY"
                    weeklyDays.addAll(listOf(2, 3, 4, 5, 6))
                    rangesToRemove.add(m.range)
                    summary.add("Semanal: Lun-Vie")
                }
                weekendPresetRegex.containsMatchIn(norm) -> {
                    val m = weekendPresetRegex.find(norm)!!
                    recurrenceType = "WEEKLY"
                    weeklyDays.addAll(listOf(7, 1))
                    rangesToRemove.add(m.range)
                    summary.add("Semanal: Fin de semana")
                }
                monthlyPatternRegex.containsMatchIn(norm) -> {
                    val m = monthlyPatternRegex.find(norm)!!
                    recurrenceType = "MONTHLY"
                    val dayToken = m.groupValues[3]
                    val dayNum = parseSpanishNumber(dayToken)
                    if (dayNum != null && dayNum in 1..31) {
                        val maxDay = targetCal.getActualMaximum(Calendar.DAY_OF_MONTH)
                        targetCal.set(Calendar.DAY_OF_MONTH, dayNum.coerceAtMost(maxDay))
                        hasExplicitDate = true
                        summary.add("Mensual: día $dayNum")
                    } else {
                        summary.add("Mensual")
                    }
                    rangesToRemove.add(m.range)
                }
                dailyRegex.containsMatchIn(norm) -> {
                    val m = dailyRegex.find(norm)!!
                    recurrenceType = "DAILY"
                    rangesToRemove.add(m.range)
                    summary.add("Diario")
                }
            }

            // Detect recurring weekdays: "cada lunes y miercoles", "todos los martes", "los jueves y viernes"
            if (recurrenceType == "ONCE") {
                val recurringDaysRegex = Regex(
                    """\b(cada|todos\s+los|los)\s+((?:lunes|martes|miercoles|jueves|viernes|sabados?|domingos?)(?:\s*(?:,|y)\s*(?:lunes|martes|miercoles|jueves|viernes|sabados?|domingos?))*)\b"""
                )
                recurringDaysRegex.find(norm)?.let { m ->
                    val prefix = m.groupValues[1]
                    val daysText = m.groupValues[2]
                    val foundDays = extractWeekdays(daysText)
                    if (foundDays.isNotEmpty()) {
                        // "los lunes" / "cada lunes" / "todos los lunes" -> WEEKLY
                        // (note: "el lunes" is handled below as ONCE)
                        if (prefix == "cada" || prefix == "todos los" || foundDays.size > 1 || daysText.endsWith("s")) {
                            recurrenceType = "WEEKLY"
                            weeklyDays.addAll(foundDays)
                            rangesToRemove.add(m.range)
                            summary.add("Semanal: ${formatWeekdaysShort(foundDays)}")
                        }
                    }
                }
            }
        }

        // 5. Detect explicit date (if not already set by relative offset)
        if (!relativeMatched && !hasExplicitDate) {
            val dayAfterTomorrowRegex = Regex("""\bpasado\s+manana\b""")
            val tomorrowMatch = Regex("""\bmanana\b""").findAll(norm).firstOrNull { match ->
                val before = norm.substring(0, match.range.first)
                !before.endsWith("de la ") &&
                    !before.endsWith("en la ") &&
                    !before.endsWith("por la ")
            }
            val todayRegex = Regex("""\bhoy\b""")
            val explicitDayOfMonthRegex = Regex("""\b(?:el\s+)?dia\s+([0-9]{1,2}|[a-z]+)\b""")
            val explicitMonthDateRegex = Regex(
                """\b(?:el\s+)?([0-9]{1,2}|[a-z]+)\s+de\s+(enero|febrero|marzo|abril|mayo|junio|julio|agosto|septiembre|setiembre|octubre|noviembre|diciembre)(?:\s+de\s+([0-9]{4}))?\b"""
            )
            val slashDateRegex = Regex("""\b([0-9]{1,2})/([0-9]{1,2})(?:/([0-9]{2,4}))?\b""")
            val nextWeekdayRegex = Regex(
                """\b(?:el\s+proximo|este|el)\s+(lunes|martes|miercoles|jueves|viernes|sabado|domingo)\b"""
            )

            when {
                dayAfterTomorrowRegex.containsMatchIn(norm) -> {
                    val m = dayAfterTomorrowRegex.find(norm)!!
                    targetCal.add(Calendar.DAY_OF_YEAR, 2)
                    hasExplicitDate = true
                    rangesToRemove.add(m.range)
                    summary.add("Pasado mañana")
                }
                tomorrowMatch != null -> {
                    targetCal.add(Calendar.DAY_OF_YEAR, 1)
                    hasExplicitDate = true
                    rangesToRemove.add(tomorrowMatch.range)
                    summary.add("Mañana")
                }
                todayRegex.containsMatchIn(norm) -> {
                    val m = todayRegex.find(norm)!!
                    hasExplicitDate = true
                    rangesToRemove.add(m.range)
                    summary.add("Hoy")
                }
                explicitMonthDateRegex.containsMatchIn(norm) -> {
                    val m = explicitMonthDateRegex.find(norm)!!
                    val dayNum = parseSpanishNumber(m.groupValues[1])
                    val monthNum = monthNameToIndex(m.groupValues[2])
                    val yearNum = m.groupValues[3].toIntOrNull()
                    if (dayNum != null && dayNum in 1..31 && monthNum != null) {
                        val targetYear = yearNum ?: run {
                            val currentMonth = nowCal.get(Calendar.MONTH)
                            val currentDay = nowCal.get(Calendar.DAY_OF_MONTH)
                            if (monthNum < currentMonth || (monthNum == currentMonth && dayNum < currentDay)) {
                                nowCal.get(Calendar.YEAR) + 1
                            } else {
                                nowCal.get(Calendar.YEAR)
                            }
                        }
                        targetCal.set(Calendar.DAY_OF_MONTH, 1)
                        targetCal.set(Calendar.YEAR, targetYear)
                        targetCal.set(Calendar.MONTH, monthNum)
                        targetCal.set(Calendar.DAY_OF_MONTH, dayNum.coerceAtMost(targetCal.getActualMaximum(Calendar.DAY_OF_MONTH)))
                        hasExplicitDate = true
                        rangesToRemove.add(m.range)
                        summary.add("Fecha: $dayNum/${monthNum + 1}")
                    }
                }
                slashDateRegex.containsMatchIn(norm) -> {
                    val m = slashDateRegex.find(norm)!!
                    val d = m.groupValues[1].toIntOrNull()
                    val mo = m.groupValues[2].toIntOrNull()
                    val yrRaw = m.groupValues[3].toIntOrNull()
                    if (d != null && d in 1..31 && mo != null && mo in 1..12) {
                        val monthIdx = mo - 1
                        val yr = when {
                            yrRaw == null -> nowCal.get(Calendar.YEAR)
                            yrRaw < 100 -> 2000 + yrRaw
                            else -> yrRaw
                        }
                        targetCal.set(Calendar.DAY_OF_MONTH, 1)
                        targetCal.set(Calendar.YEAR, yr)
                        targetCal.set(Calendar.MONTH, monthIdx)
                        targetCal.set(Calendar.DAY_OF_MONTH, d.coerceAtMost(targetCal.getActualMaximum(Calendar.DAY_OF_MONTH)))
                        hasExplicitDate = true
                        rangesToRemove.add(m.range)
                        summary.add("Fecha: $d/$mo")
                    }
                }
                recurrenceType == "ONCE" && nextWeekdayRegex.containsMatchIn(norm) -> {
                    val m = nextWeekdayRegex.find(norm)!!
                    val isProximo = m.value.contains("proximo")
                    val targetDow = weekdayNameToCalendar(m.groupValues[1])
                    if (targetDow != null) {
                        val currentDow = nowCal.get(Calendar.DAY_OF_WEEK)
                        var diff = (targetDow - currentDow + 7) % 7
                        if (diff == 0 && isProximo) diff = 7
                        targetCal.add(Calendar.DAY_OF_YEAR, diff)
                        hasExplicitDate = true
                        rangesToRemove.add(m.range)
                        summary.add("Día: ${weekdayCalendarToLabel(targetDow)}")
                    }
                }
                explicitDayOfMonthRegex.containsMatchIn(norm) -> {
                    val m = explicitDayOfMonthRegex.find(norm)!!
                    val d = parseSpanishNumber(m.groupValues[1])
                    if (d != null && d in 1..31) {
                        val currentDay = nowCal.get(Calendar.DAY_OF_MONTH)
                        if (d < currentDay) {
                            targetCal.set(Calendar.DAY_OF_MONTH, 1)
                            targetCal.add(Calendar.MONTH, 1)
                        }
                        targetCal.set(Calendar.DAY_OF_MONTH, d.coerceAtMost(targetCal.getActualMaximum(Calendar.DAY_OF_MONTH)))
                        hasExplicitDate = true
                        rangesToRemove.add(m.range)
                        summary.add("Día $d")
                    }
                }
            }
        }

        // 6. Detect time(s) if not already resolved by relative offset
        val detectedTimeMatches = mutableListOf<TimeMatch>()
        if (!relativeMatched) {
            detectedTimeMatches.addAll(extractTimeMatches(norm, rangesToRemove))
            if (detectedTimeMatches.isNotEmpty()) {
                val first = detectedTimeMatches.first()
                targetCal.set(Calendar.HOUR_OF_DAY, first.hour)
                targetCal.set(Calendar.MINUTE, first.minute)
                hasExplicitTime = true
                detectedTimeMatches.forEach { rangesToRemove.add(it.range) }
                val timesJoined = detectedTimeMatches
                    .map { formatHm(it.hour, it.minute) }
                    .distinct()
                    .joinToString(", ")
                summary.add("Hora: $timesJoined")
            }
        }

        // 7. Apply default time (+10 min or 09:00 for future explicit date without time)
        if (!hasExplicitTime) {
            if (hasExplicitDate) {
                targetCal.set(Calendar.HOUR_OF_DAY, 9)
                targetCal.set(Calendar.MINUTE, 0)
            } else {
                targetCal.set(Calendar.HOUR_OF_DAY, defaultCal.get(Calendar.HOUR_OF_DAY))
                targetCal.set(Calendar.MINUTE, defaultCal.get(Calendar.MINUTE))
            }
        } else if (recurrenceType == "ONCE" && targetCal.timeInMillis <= nowMillis) {
            val firstMatch = detectedTimeMatches.firstOrNull()
            if (firstMatch != null && !firstMatch.hasExplicitPeriod && firstMatch.hour in 1..11) {
                // e.g. at 13:15 user says "hoy a las 4" or "a las 4" -> 16:00 today
                val pmCandidate = (targetCal.clone() as Calendar).apply {
                    set(Calendar.HOUR_OF_DAY, firstMatch.hour + 12)
                }
                if (pmCandidate.timeInMillis > nowMillis) {
                    targetCal.set(Calendar.HOUR_OF_DAY, firstMatch.hour + 12)
                    detectedTimeMatches[0] = firstMatch.copy(hour = firstMatch.hour + 12)
                } else if (!hasExplicitDate) {
                    targetCal.add(Calendar.DAY_OF_YEAR, 1)
                }
            } else if (!hasExplicitDate) {
                // If user only said a time (e.g. "a las 3 pm") and that time already passed today, schedule for tomorrow
                targetCal.add(Calendar.DAY_OF_YEAR, 1)
            }
        }

        // If recurrence is WEEKLY and no days were parsed, default to targetCal's day
        val finalWeeklyDays = if (recurrenceType == "WEEKLY" && weeklyDays.isEmpty()) {
            setOf(targetCal.get(Calendar.DAY_OF_WEEK))
        } else if (weeklyDays.isNotEmpty()) {
            weeklyDays.toSet()
        } else {
            setOf(targetCal.get(Calendar.DAY_OF_WEEK))
        }

        val finalTimesList = if (detectedTimeMatches.isNotEmpty()) {
            detectedTimeMatches.map { formatHm(it.hour, it.minute) }.distinct().sorted()
        } else {
            listOf(formatHm(targetCal.get(Calendar.HOUR_OF_DAY), targetCal.get(Calendar.MINUTE)))
        }

        // 8. Build clean title by stripping command prefixes and extracted date/time spans
        val cleanedTitle = buildCleanTitle(normText, rangesToRemove)

        return VoiceReminderDraft(
            rawTranscript = trimmed,
            title = cleanedTitle,
            year = targetCal.get(Calendar.YEAR),
            month = targetCal.get(Calendar.MONTH),
            dayOfMonth = targetCal.get(Calendar.DAY_OF_MONTH),
            hour = targetCal.get(Calendar.HOUR_OF_DAY),
            minute = targetCal.get(Calendar.MINUTE),
            recurrenceType = recurrenceType,
            weeklyDays = finalWeeklyDays,
            dailyTimes = finalTimesList,
            type = detectedType,
            includeOnHolidays = includeOnHolidays,
            detectedSummary = summary.distinct(),
            playAlarmSound = playAlarmSound
        )
    }

    private fun extractTimeMatches(
        norm: String,
        alreadyUsedRanges: List<IntRange>
    ): List<TimeMatch> {
        val matches = mutableListOf<TimeMatch>()

        fun overlapsExisting(range: IntRange): Boolean {
            return alreadyUsedRanges.any { it.first <= range.last && range.first <= it.last } ||
                matches.any { it.range.first <= range.last && range.first <= it.range.last }
        }

        // Special words: mediodia / medianoche
        Regex("""\b(a\s+la\s+|al\s+|a\s+)?mediodia\b""").findAll(norm).forEach { m ->
            if (!overlapsExisting(m.range)) {
                matches.add(TimeMatch(m.range, 12, 0, hasExplicitPeriod = true))
            }
        }
        Regex("""\b(a\s+la\s+|a\s+)?medianoche\b""").findAll(norm).forEach { m ->
            if (!overlapsExisting(m.range)) {
                matches.add(TimeMatch(m.range, 0, 0, hasExplicitPeriod = true))
            }
        }

        // Pattern 1: HH:mm with optional "a las" and optional am/pm/period
        val colonTimeRegex = Regex(
            """\b(?:(?:y\s+)?(?:a\s+las?|las?)\s+)?([0-2]?[0-9]):([0-5][0-9])(?:\s*(a\.?\s*m\.?|p\.?\s*m\.?|de\s+la\s+manana|en\s+la\s+manana|por\s+la\s+manana|de\s+la\s+tarde|en\s+la\s+tarde|por\s+la\s+tarde|de\s+la\s+noche|en\s+la\s+noche|por\s+la\s+noche))?\b"""
        )
        colonTimeRegex.findAll(norm).forEach { m ->
            if (!overlapsExisting(m.range)) {
                val rawHour = m.groupValues[1].toIntOrNull()
                val rawMin = m.groupValues[2].toIntOrNull()
                val period = m.groupValues[3]
                if (rawHour != null && rawMin != null && rawHour in 0..23 && rawMin in 0..59) {
                    val adjHour = applyPeriod(rawHour, period)
                    matches.add(TimeMatch(m.range, adjHour, rawMin, hasExplicitPeriod = period.isNotBlank() || rawHour >= 13 || rawHour == 0))
                }
            }
        }

        // Pattern 2: "a las 3 y media de la tarde", "a la 1 pm", "y a las 8 pm", "8 am"
        val spokenHourRegex = Regex(
            """\b(?:(?:y\s+)?(?:a\s+las?|las?)\s+([0-9]{1,2}|[a-z]+)(?:\s+(?:y\s+(media|cuarto|[0-9]{1,2}|[a-z]+)|menos\s+(cuarto|[0-9]{1,2}|[a-z]+)|con\s+([0-9]{1,2}|[a-z]+)|en\s+punto))?(?:\s*(?:horas?|hrs?))?(?:\s*(a\.?\s*m\.?|p\.?\s*m\.?|de\s+la\s+manana|en\s+la\s+manana|por\s+la\s+manana|de\s+la\s+tarde|en\s+la\s+tarde|por\s+la\s+tarde|de\s+la\s+noche|en\s+la\s+noche|por\s+la\s+noche|de\s+la\s+madrugada))?|([0-9]{1,2}|[a-z]+)(?:\s+(?:y\s+(media|cuarto)))?\s*(a\.?\s*m\.?|p\.?\s*m\.?|de\s+la\s+manana|en\s+la\s+manana|por\s+la\s+manana|de\s+la\s+tarde|en\s+la\s+tarde|por\s+la\s+tarde|de\s+la\s+noche|en\s+la\s+noche|por\s+la\s+noche))\b"""
        )
        spokenHourRegex.findAll(norm).forEach { m ->
            if (!overlapsExisting(m.range)) {
                val isShortBranch = m.groupValues[1].isBlank()
                val hourToken = if (isShortBranch) m.groupValues[7] else m.groupValues[1]
                val plusToken = if (isShortBranch) m.groupValues[8] else m.groupValues[2]
                val minusToken = if (isShortBranch) "" else m.groupValues[3]
                val withToken = if (isShortBranch) "" else m.groupValues[4]
                val period = if (isShortBranch) m.groupValues[9] else m.groupValues[5]

                val parsedHour = parseSpanishNumber(hourToken)
                if (parsedHour != null && parsedHour in 0..23) {
                    var finalHour = applyPeriod(parsedHour, period)
                    var finalMin = 0
                    val hasPeriod = period.isNotBlank() || parsedHour >= 13 || parsedHour == 0

                    when {
                        plusToken == "media" -> finalMin = 30
                        plusToken == "cuarto" -> finalMin = 15
                        plusToken.isNotBlank() -> {
                            val mins = parseSpanishNumber(plusToken)
                            if (mins != null && mins in 1..59) {
                                finalMin = mins
                            } else {
                                // e.g. "a las 8 y sacar el perro" -> "sacar" is not a number, trim match before " y ..."
                                val tailMatch = Regex("""\s+y\s+""").findAll(m.value).lastOrNull()
                                val fallbackEnd = if (tailMatch != null) {
                                    m.range.first + tailMatch.range.first
                                } else {
                                    m.range.last + 1
                                }
                                if (fallbackEnd > m.range.first && !overlapsExisting(m.range.first until fallbackEnd)) {
                                    matches.add(TimeMatch(m.range.first until fallbackEnd, finalHour, 0, hasExplicitPeriod = hasPeriod))
                                }
                                return@forEach
                            }
                        }
                        withToken.isNotBlank() -> {
                            val mins = parseSpanishNumber(withToken)
                            if (mins != null && mins in 0..59) finalMin = mins
                        }
                        minusToken == "cuarto" -> {
                            finalHour = if (finalHour == 0) 23 else finalHour - 1
                            finalMin = 45
                        }
                        minusToken.isNotBlank() -> {
                            val mins = parseSpanishNumber(minusToken)
                            if (mins != null && mins in 1..59) {
                                finalHour = if (finalHour == 0) 23 else finalHour - 1
                                finalMin = 60 - mins
                            }
                        }
                    }

                    matches.add(TimeMatch(m.range, finalHour, finalMin, hasExplicitPeriod = hasPeriod))
                }
            }
        }

        // Pattern 3: "cuarto para las 5" / "veinte para las 3 pm"
        val toHourRegex = Regex(
            """\b(?:a\s+)?(cuarto|media|[0-9]{1,2}|[a-z]+)\s+para\s+las?\s+([0-9]{1,2}|[a-z]+)(?:\s*(a\.?\s*m\.?|p\.?\s*m\.?|de\s+la\s+manana|de\s+la\s+tarde|de\s+la\s+noche))?\b"""
        )
        toHourRegex.findAll(norm).forEach { m ->
            if (!overlapsExisting(m.range)) {
                val minsBefore = when (m.groupValues[1]) {
                    "cuarto" -> 15
                    "media" -> 30
                    else -> parseSpanishNumber(m.groupValues[1])
                }
                val targetHourRaw = parseSpanishNumber(m.groupValues[2])
                val period = m.groupValues[3]
                if (minsBefore != null && minsBefore in 1..59 && targetHourRaw != null && targetHourRaw in 1..23) {
                    val adjTarget = applyPeriod(targetHourRaw, period)
                    val finalHour = if (adjTarget == 0) 23 else adjTarget - 1
                    val finalMin = 60 - minsBefore
                    matches.add(TimeMatch(m.range, finalHour, finalMin, hasExplicitPeriod = period.isNotBlank() || targetHourRaw >= 13))
                }
            }
        }

        return matches.sortedBy { it.range.first }
    }

    private fun applyPeriod(rawHour: Int, periodRaw: String): Int {
        val period = periodRaw.replace(".", "").replace(" ", "")
        return when {
            period.contains("pm") || period.contains("tarde") || period.contains("noche") -> {
                when {
                    rawHour in 1..11 -> rawHour + 12
                    rawHour == 12 -> 12
                    else -> rawHour
                }
            }
            period.contains("am") || period.contains("manana") || period.contains("madrugada") -> {
                if (rawHour == 12) 0 else rawHour
            }
            else -> rawHour
        }
    }

    private fun buildCleanTitle(
        normText: NormalizedText,
        rangesToRemove: List<IntRange>
    ): String {
        val orig = normText.original
        val keepMask = BooleanArray(orig.length) { true }

        // Mask out detected ranges in original string coordinates
        for (normRange in rangesToRemove) {
            if (normRange.first < 0 || normRange.last >= normText.normToOrigStart.size) continue
            val origStart = normText.normToOrigStart[normRange.first]
            val origEnd = normText.normToOrigEnd[normRange.last]
            for (i in origStart..origEnd.coerceAtMost(orig.length - 1)) {
                keepMask[i] = false
            }
        }

        val sb = StringBuilder()
        for (i in orig.indices) {
            sb.append(if (keepMask[i]) orig[i] else ' ')
        }

        var cleaned = sb.toString().replace(Regex("""\s+"""), " ").trim()

        // Remove common Spanish voice command prefixes iteratively
        val prefixPatterns = listOf(
            Regex("""^(?:oye|hola|buenos\s+d[ií]as|buenas\s+tardes|buenas\s+noches|por\s+favor|por\s+fa|porfa)\b""", RegexOption.IGNORE_CASE),
            Regex("""^(?:me\s+gustar[ií]a|quisiera|deseo|podr[ií]as|puedes)\b""", RegexOption.IGNORE_CASE),
            Regex("""^(?:necesito|quiero)\s+(?:que\s+)?(?:me\s+)?(?:recuerdes|avises|notifiques|crees|agregues|programes|pongas|anotes)\b""", RegexOption.IGNORE_CASE),
            Regex("""^(?:quiero|necesito|voy\s+a|me\s+gustar[ií]a)\s+(?:crear|agregar|a[nñ]adir|poner|programar|hacer)\s+(?:un\s+|una\s+)?(?:recordatorio|alarma|nota|tarea)\b""", RegexOption.IGNORE_CASE),
            Regex("""^(?:recu[eé]rdame|recuerda|recordarme|acu[eé]rdame|an[oó]tame|anota|av[ií]same|avisarme|notif[ií]came|notificarme)(?:\s+que)?\b""", RegexOption.IGNORE_CASE),
            Regex("""^(?:crea|crear|cr[eé]ame|agrega|agregar|agr[eé]game|a[nñ]ade|a[nñ]adir|pon|poner|ponme|programa|programar|progr[aá]mame|genera|generar|haz|hazme|guarda|guardar|configura|configurar|nuevo|nueva)\s+(?:un\s+|una\s+)?(?:recordatorio|alarma|nota|tarea)\b""", RegexOption.IGNORE_CASE),
            Regex("""^(?:un\s+|una\s+)?(?:recordatorio|alarma)\b""", RegexOption.IGNORE_CASE),
            Regex("""^(?:para|de|que|por|a\s+las?|a\s+la|el|la|los|las|en|y)\b""", RegexOption.IGNORE_CASE)
        )

        var changed = true
        while (changed && cleaned.isNotBlank()) {
            changed = false
            for (pattern in prefixPatterns) {
                val m = pattern.find(cleaned)
                if (m != null && m.range.first == 0) {
                    cleaned = cleaned.substring(m.range.last + 1).trimStart(',', ';', ':', '.', ' ')
                    changed = true
                }
            }
        }

        // Collapse duplicated prepositions left behind after removing date/time spans
        cleaned = cleaned.replace(Regex("""\b(para|de|en|a)\s+\1\b""", RegexOption.IGNORE_CASE), "$1")
            .replace(Regex("""\s+"""), " ")
            .trim()

        // Remove trailing dangling connectors
        val trailingConnectors = Regex("""\s+(?:para|de|el|la|los|las|en|a|por|y|sin|con)[,.:;]*$""", RegexOption.IGNORE_CASE)
        while (trailingConnectors.containsMatchIn(cleaned)) {
            cleaned = trailingConnectors.replace(cleaned, "").trim()
        }

        cleaned = cleaned.trim(',', ';', ':', '.', '-', ' ')
        if (cleaned.isBlank()) {
            cleaned = orig.trim()
        }

        return cleaned.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase(Locale.getDefault()) else ch.toString()
        }
    }

    private fun normalizeWithMapping(input: String): NormalizedText {
        val normBuilder = StringBuilder()
        val startMap = mutableListOf<Int>()
        val endMap = mutableListOf<Int>()

        var i = 0
        while (i < input.length) {
            val ch = input[i]
            val decomposed = Normalizer.normalize(ch.toString(), Normalizer.Form.NFD)
            val baseChars = decomposed.filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
            val lower = baseChars.lowercase(Locale.ROOT)
            if (lower.isNotEmpty()) {
                for (c in lower) {
                    if (c.isWhitespace()) {
                        if (normBuilder.isNotEmpty() && normBuilder.last() != ' ') {
                            normBuilder.append(' ')
                            startMap.add(i)
                            endMap.add(i)
                        }
                    } else {
                        normBuilder.append(c)
                        startMap.add(i)
                        endMap.add(i)
                    }
                }
            }
            i++
        }

        return NormalizedText(
            original = input,
            normalized = normBuilder.toString().trimEnd(),
            normToOrigStart = startMap.toIntArray(),
            normToOrigEnd = endMap.toIntArray()
        )
    }

    private fun extractWeekdays(text: String): Set<Int> {
        val days = mutableSetOf<Int>()
        if (Regex("""\blunes\b""").containsMatchIn(text)) days.add(Calendar.MONDAY)
        if (Regex("""\bmartes\b""").containsMatchIn(text)) days.add(Calendar.TUESDAY)
        if (Regex("""\bmiercoles\b""").containsMatchIn(text)) days.add(Calendar.WEDNESDAY)
        if (Regex("""\bjueves\b""").containsMatchIn(text)) days.add(Calendar.THURSDAY)
        if (Regex("""\bviernes\b""").containsMatchIn(text)) days.add(Calendar.FRIDAY)
        if (Regex("""\bsabados?\b""").containsMatchIn(text)) days.add(Calendar.SATURDAY)
        if (Regex("""\bdomingos?\b""").containsMatchIn(text)) days.add(Calendar.SUNDAY)
        return days
    }

    private fun weekdayNameToCalendar(name: String): Int? = when (name) {
        "domingo" -> Calendar.SUNDAY
        "lunes" -> Calendar.MONDAY
        "martes" -> Calendar.TUESDAY
        "miercoles" -> Calendar.WEDNESDAY
        "jueves" -> Calendar.THURSDAY
        "viernes" -> Calendar.FRIDAY
        "sabado" -> Calendar.SATURDAY
        else -> null
    }

    private fun weekdayCalendarToLabel(day: Int): String = when (day) {
        Calendar.MONDAY -> "Lunes"
        Calendar.TUESDAY -> "Martes"
        Calendar.WEDNESDAY -> "Miércoles"
        Calendar.THURSDAY -> "Jueves"
        Calendar.FRIDAY -> "Viernes"
        Calendar.SATURDAY -> "Sábado"
        Calendar.SUNDAY -> "Domingo"
        else -> ""
    }

    private fun formatWeekdaysShort(days: Set<Int>): String {
        val order = listOf(
            Calendar.MONDAY to "Lun",
            Calendar.TUESDAY to "Mar",
            Calendar.WEDNESDAY to "Mié",
            Calendar.THURSDAY to "Jue",
            Calendar.FRIDAY to "Vie",
            Calendar.SATURDAY to "Sáb",
            Calendar.SUNDAY to "Dom"
        )
        return order.filter { days.contains(it.first) }.joinToString(", ") { it.second }
    }

    private fun monthNameToIndex(name: String): Int? = when (name) {
        "enero" -> Calendar.JANUARY
        "febrero" -> Calendar.FEBRUARY
        "marzo" -> Calendar.MARCH
        "abril" -> Calendar.APRIL
        "mayo" -> Calendar.MAY
        "junio" -> Calendar.JUNE
        "julio" -> Calendar.JULY
        "agosto" -> Calendar.AUGUST
        "septiembre", "setiembre" -> Calendar.SEPTEMBER
        "octubre" -> Calendar.OCTOBER
        "noviembre" -> Calendar.NOVEMBER
        "diciembre" -> Calendar.DECEMBER
        else -> null
    }

    private fun parseSpanishNumber(tokenRaw: String): Int? {
        val token = tokenRaw.trim()
        token.toIntOrNull()?.let { return it }

        val map = mapOf(
            "cero" to 0, "un" to 1, "uno" to 1, "una" to 1, "primero" to 1,
            "dos" to 2, "tres" to 3, "cuatro" to 4, "cinco" to 5,
            "seis" to 6, "siete" to 7, "ocho" to 8, "nueve" to 9,
            "diez" to 10, "once" to 11, "doce" to 12, "trece" to 13,
            "catorce" to 14, "quince" to 15, "dieciseis" to 16, "diecisiete" to 17,
            "dieciocho" to 18, "diecinueve" to 19, "veinte" to 20,
            "veintiuno" to 21, "veintiuna" to 21, "veintidos" to 22, "veintitres" to 23,
            "veinticuatro" to 24, "veinticinco" to 25, "veintiseis" to 26,
            "veintisiete" to 27, "veintiocho" to 28, "veintinueve" to 29,
            "treinta" to 30, "cuarenta" to 40, "cincuenta" to 50
        )
        map[token]?.let { return it }

        // Handle "treinta y cinco", "cuarenta y cinco", etc.
        val compound = Regex("""^(treinta|cuarenta|cincuenta)\s+y\s+([a-z]+)$""").find(token)
        if (compound != null) {
            val tens = map[compound.groupValues[1]] ?: return null
            val ones = map[compound.groupValues[2]] ?: return null
            return tens + ones
        }
        return null
    }

    private fun formatHm(hour: Int, minute: Int): String {
        return String.format(Locale.US, "%02d:%02d", hour, minute)
    }
}
