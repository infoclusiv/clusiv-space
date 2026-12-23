package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.voice.OpenRouterParseResult
import com.example.voice.OpenRouterPrefs
import com.example.voice.OpenRouterVoiceReminderParser
import com.example.voice.SpanishRegexVoiceReminderParser
import com.example.voice.VoiceReminderDraft
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface VoiceAiUiState {
    data object Idle : VoiceAiUiState
    data class Interpreting(val transcript: String) : VoiceAiUiState
    data class Success(
        val draft: VoiceReminderDraft,
        val warningMessage: String? = null
    ) : VoiceAiUiState
    data class Error(val message: String) : VoiceAiUiState
}

class VoiceReminderViewModel(application: Application) : AndroidViewModel(application) {
    private val openRouterParser = OpenRouterVoiceReminderParser()
    private val localFallbackParser = SpanishRegexVoiceReminderParser()

    private val _aiUiState = MutableStateFlow<VoiceAiUiState>(VoiceAiUiState.Idle)
    val aiUiState: StateFlow<VoiceAiUiState> = _aiUiState.asStateFlow()

    private var activeJob: Job? = null

    fun interpretTranscript(
        transcript: String,
        alternatives: List<String> = emptyList(),
        confidenceScores: List<Float> = emptyList()
    ) {
        val clean = com.example.voice.SpanishTranscriptRefiner.clean(transcript)
        if (clean.isBlank()) {
            _aiUiState.value = VoiceAiUiState.Error("No se detectó texto para interpretar.")
            return
        }
        val cleanAlternatives = com.example.voice.SpanishTranscriptRefiner.cleanAlternatives(clean, alternatives)
        val preferredModelId = OpenRouterPrefs.getSelectedModelId(getApplication())

        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            _aiUiState.value = VoiceAiUiState.Interpreting(clean)
            when (
                val result = openRouterParser.parseWithOpenRouter(
                    transcript = clean,
                    deviceKey = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.example.voice.OpenRouterKey.read(getApplication())
                    },
                    preferredModelId = preferredModelId,
                    alternatives = cleanAlternatives
                )
            ) {
                is OpenRouterParseResult.Success -> {
                    _aiUiState.value = VoiceAiUiState.Success(draft = result.draft)
                }
                is OpenRouterParseResult.Error -> {
                    val localDraft = runCatching {
                        localFallbackParser.parseWithAlternatives(
                            transcript = clean,
                            alternatives = cleanAlternatives,
                            confidenceScores = confidenceScores
                        )
                    }.getOrNull()
                    if (localDraft != null) {
                        _aiUiState.value = VoiceAiUiState.Success(
                            draft = localDraft,
                            warningMessage = "Modo local (OpenRouter: ${result.message})"
                        )
                    } else {
                        _aiUiState.value = VoiceAiUiState.Error(result.message)
                    }
                }
            }
        }
    }

    fun reset() {
        activeJob?.cancel()
        activeJob = null
        _aiUiState.value = VoiceAiUiState.Idle
    }
}
