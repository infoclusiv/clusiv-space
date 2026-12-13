package com.example.voice

import java.text.Normalizer
import java.util.Locale

/**
 * Lightweight, 100% free local Spanish ASR post-processor.
 * Cleans stuttered duplicate words, common phonetic spacing glitches ("alas 3" -> "a las 3"),
 * and scores N-best recognizer hypotheses when falling back to local parsing.
 */
object SpanishTranscriptRefiner {

    private val spaceCollapseRegex = Regex("""\s+""")
    private val spaceBeforePunctuationRegex = Regex("""\s+([,.;:!?])""")
    private val duplicateWordRegex = Regex(
        """\b([\p{L}\p{N}]{2,})\s+\1\b""",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val alasTimeRegex = Regex(
        """\balas\s+([0-9]{1,2}|una|dos|tres|cuatro|cinco|seis|siete|ocho|nueve|diez|once|doce)\b""",
        RegexOption.IGNORE_CASE
    )
    private val mediodiaRegex = Regex("""\bmedio\s+dia\b""", RegexOption.IGNORE_CASE)
    private val medianocheRegex = Regex("""\bmedia\s+noche\b""", RegexOption.IGNORE_CASE)
    private val porfaVorRegex = Regex("""\bporfa\s+vor\b""", RegexOption.IGNORE_CASE)

    private val allowedRepeatedWords = setOf("muy", "poco", "casi", "nada", "todo")

    fun clean(raw: String): String {
        var text = raw.trim()
        if (text.isBlank()) return ""

        text = text.replace(spaceCollapseRegex, " ")
        text = text.replace(spaceBeforePunctuationRegex, "$1")
        text = alasTimeRegex.replace(text) { m -> "a las ${m.groupValues[1]}" }
        text = mediodiaRegex.replace(text, "mediodía")
        text = medianocheRegex.replace(text, "medianoche")
        text = porfaVorRegex.replace(text, "por favor")

        // Collapse unintentional consecutive duplicate words from ASR pauses/restarts
        var previous: String
        do {
            previous = text
            text = duplicateWordRegex.replace(text) { m ->
                val word = m.groupValues[1]
                if (word.lowercase(Locale.ROOT) in allowedRepeatedWords) m.value else word
            }
        } while (text != previous)

        return text.replace(spaceCollapseRegex, " ").trim()
    }

    fun cleanAlternatives(primary: String, alternatives: List<String>): List<String> {
        val cleanedPrimary = clean(primary)
        val seen = linkedSetOf<String>()
        if (cleanedPrimary.isNotBlank()) {
            seen.add(normalizeKey(cleanedPrimary))
        }
        val result = mutableListOf<String>()
        for (alt in alternatives) {
            val cleaned = clean(alt)
            if (cleaned.isNotBlank()) {
                val key = normalizeKey(cleaned)
                if (seen.add(key)) {
                    result.add(cleaned)
                }
            }
        }
        return result
    }

    /**
     * Picks the best local candidate from primary + N-best alternatives when OpenRouter isn't available.
     * Respects recognizer rank strongly while penalizing broken single-letter fragments or empty content.
     */
    fun pickBestLocalCandidate(
        primary: String,
        alternatives: List<String>,
        confidenceScores: List<Float> = emptyList()
    ): String {
        val cleanedPrimary = clean(primary)
        val candidates = buildList {
            if (cleanedPrimary.isNotBlank()) add(cleanedPrimary)
            alternatives.map { clean(it) }.filter { it.isNotBlank() }.forEach { add(it) }
        }.distinctBy { normalizeKey(it) }

        if (candidates.isEmpty()) return ""
        if (candidates.size == 1) return candidates.first()

        val topConfidence = confidenceScores.firstOrNull()?.takeIf { it in 0f..1f } ?: -1f
        // If recognizer is highly confident in #0, keep #0 directly.
        if (topConfidence >= 0.85f) return candidates.first()

        return candidates.withIndex().maxByOrNull { (idx, candidate) ->
            scoreCandidate(candidate, idx, confidenceScores.getOrNull(idx))
        }?.value ?: candidates.first()
    }

    private fun scoreCandidate(candidate: String, rankIndex: Int, confidence: Float?): Double {
        var score = (5 - rankIndex).coerceAtLeast(0) * 1.5
        if (confidence != null && confidence in 0f..1f) {
            score += confidence * 4.0
        }

        val tokens = candidate.split(spaceCollapseRegex).filter { it.isNotBlank() }
        // Penalize stray 1-letter non-Spanish-connector tokens (often noisy partial/ASR artifacts)
        val validSingleChar = setOf("a", "y", "o", "u", "e")
        val straySingleChars = tokens.count { tok ->
            val cleanTok = tok.trim(',', '.', ':', ';', '!', '?').lowercase(Locale.ROOT)
            cleanTok.length == 1 && !cleanTok[0].isDigit() && cleanTok !in validSingleChar
        }
        score -= straySingleChars * 1.8

        // Slight bonus for containing complete Spanish time/date markers or rich word count
        val norm = normalizeKey(candidate)
        if (Regex("""\b(a\s+las?|manana|hoy|pasado\s+manana|lunes|martes|miercoles|jueves|viernes|sabado|domingo|minutos?|horas?)\b""").containsMatchIn(norm)) {
            score += 0.6
        }
        if (tokens.size >= 3) {
            score += 0.4
        }
        return score
    }

    private fun normalizeKey(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        return decomposed
            .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
            .lowercase(Locale.ROOT)
            .replace(spaceCollapseRegex, " ")
            .trim()
    }
}
