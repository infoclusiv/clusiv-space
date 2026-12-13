package com.example.voice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.text.Normalizer
import java.util.Locale

sealed interface VoiceRecognitionState {
    data object Idle : VoiceRecognitionState
    data class Listening(
        val partialTranscript: String = "",
        val audioLevel: Float = 0f
    ) : VoiceRecognitionState
    data class Processing(
        val partialTranscript: String = ""
    ) : VoiceRecognitionState
    data class Success(
        val transcript: String,
        val alternatives: List<String> = emptyList(),
        val confidenceScores: List<Float> = emptyList()
    ) : VoiceRecognitionState
    data class Error(
        val message: String,
        val canTrySystemDialog: Boolean = false,
        val preservedTranscript: String = ""
    ) : VoiceRecognitionState
}

internal interface SpeechRecognizerHandle {
    fun setRecognitionListener(listener: RecognitionListener)
    fun startListening(recognizerIntent: Intent)
    fun stopListening()
    fun cancel()
    fun destroy()
}

class VoiceSpeechManager internal constructor(
    context: Context,
    private val onStateChange: (VoiceRecognitionState) -> Unit,
    private val availabilityChecker: (Context) -> Boolean,
    private val recognizerFactory: (Context) -> SpeechRecognizerHandle,
    private val onDeviceRecognizerFactory: ((Context) -> SpeechRecognizerHandle)? = null
) {
    constructor(
        context: Context,
        onStateChange: (VoiceRecognitionState) -> Unit
    ) : this(
        context = context,
        onStateChange = onStateChange,
        availabilityChecker = { ctx ->
            try {
                SpeechRecognizer.isRecognitionAvailable(ctx) || isOnDeviceAvailable(ctx)
            } catch (_: Throwable) {
                false
            }
        },
        recognizerFactory = { ctx ->
            wrapSpeechRecognizer(SpeechRecognizer.createSpeechRecognizer(ctx))
        },
        onDeviceRecognizerFactory = { ctx ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && isOnDeviceAvailable(ctx)) {
                wrapSpeechRecognizer(SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx))
            } else {
                wrapSpeechRecognizer(SpeechRecognizer.createSpeechRecognizer(ctx))
            }
        }
    )

    private val appContext: Context = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager: AudioManager? = try {
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    } catch (_: Throwable) {
        null
    }
    private var activeAudioFocusRequest: Any? = null

    private var speechRecognizer: SpeechRecognizerHandle? = null
    private var committedTranscript: String = ""
    private var committedAlternatives: List<String> = emptyList()
    private var lastConfidenceScores: List<Float> = emptyList()
    private var currentSegmentPartial: String = ""
    private var activeSessionId: Long = 0L
    private var activeAttemptId: Long = 0L
    private var isListeningActive: Boolean = false
    private var isProcessingFinalResult: Boolean = false
    private var isContinuousManualMode: Boolean = false
    private var currentLocaleTag: String = "es-CO"
    private var currentEngineMode: VoiceEngineMode = VoiceEngineMode.STANDARD
    private var fallbackToStandardForSession: Boolean = false
    private var consecutiveRestartErrors: Int = 0
    private var lastRmsEmitTimeMs: Long = 0L
    private var processingFallbackRunnable: Runnable? = null
    private var restartListeningRunnable: Runnable? = null

    fun isDirectRecognizerAvailable(): Boolean {
        return availabilityChecker(appContext)
    }

    fun startListening(
        localeTag: String = VoicePreferences.resolveLocaleTag(appContext),
        continuousManualSend: Boolean = false,
        engineMode: VoiceEngineMode = VoicePreferences.getEngineMode(appContext)
    ) {
        runOnMainThread {
            if (!isDirectRecognizerAvailable()) {
                dispatchState(
                    VoiceRecognitionState.Error(
                        message = "El micrófono directo no está disponible. Usa el dictado de Google.",
                        canTrySystemDialog = true
                    )
                )
                return@runOnMainThread
            }

            cancelProcessingFallback()
            cancelRestartRunnable()
            activeSessionId++
            activeAttemptId++
            stopAndResetInternal(callCancel = true)

            val sessionId = activeSessionId
            committedTranscript = ""
            committedAlternatives = emptyList()
            lastConfidenceScores = emptyList()
            currentSegmentPartial = ""
            currentLocaleTag = localeTag
            currentEngineMode = engineMode
            fallbackToStandardForSession = false
            isContinuousManualMode = continuousManualSend
            consecutiveRestartErrors = 0
            isListeningActive = true
            isProcessingFinalResult = false
            lastRmsEmitTimeMs = 0L
            requestTransientAudioFocus()
            dispatchState(VoiceRecognitionState.Listening())

            startRecognizerSession(
                sessionId = sessionId,
                localeTag = localeTag,
                continuousManualSend = continuousManualSend,
                reuseExisting = false
            )
        }
    }

    fun clearTranscriptAndContinue() {
        runOnMainThread {
            if (!isListeningActive || isProcessingFinalResult) return@runOnMainThread
            committedTranscript = ""
            committedAlternatives = emptyList()
            lastConfidenceScores = emptyList()
            currentSegmentPartial = ""
            dispatchState(VoiceRecognitionState.Listening(partialTranscript = "", audioLevel = 0f))
        }
    }

    fun stopListening() {
        runOnMainThread {
            if (!isListeningActive || isProcessingFinalResult) return@runOnMainThread
            val sessionId = activeSessionId
            cancelRestartRunnable()

            val accumulated = fullAccumulatedTranscript()

            // In continuous manual mode, if nothing is currently mid-segment (or recognizer is awaiting
            // restart) and we already have committed text, submit immediately without waiting.
            if (isContinuousManualMode &&
                (currentSegmentPartial.isBlank() || speechRecognizer == null) &&
                accumulated.isNotBlank()
            ) {
                isListeningActive = false
                isProcessingFinalResult = false
                activeAttemptId++
                stopAndResetInternal(callCancel = true)
                abandonTransientAudioFocus()
                dispatchState(VoiceRecognitionState.Processing(partialTranscript = accumulated))
                dispatchState(
                    VoiceRecognitionState.Success(
                        transcript = accumulated,
                        alternatives = buildCombinedAlternatives(accumulated),
                        confidenceScores = lastConfidenceScores
                    )
                )
                return@runOnMainThread
            }

            val currentRecognizer = speechRecognizer
            if (currentRecognizer == null) {
                isListeningActive = false
                isProcessingFinalResult = false
                activeAttemptId++
                abandonTransientAudioFocus()
                if (accumulated.isNotBlank()) {
                    dispatchState(
                        VoiceRecognitionState.Success(
                            transcript = accumulated,
                            alternatives = buildCombinedAlternatives(accumulated),
                            confidenceScores = lastConfidenceScores
                        )
                    )
                } else {
                    dispatchState(
                        VoiceRecognitionState.Error(
                            message = "El micrófono se estaba reconectando. Toca Reintentar o usa el dictado de Google.",
                            canTrySystemDialog = true
                        )
                    )
                }
                return@runOnMainThread
            }

            isListeningActive = false
            isProcessingFinalResult = true

            // Tell SpeechRecognizer to finalize audio and deliver full rescored onResults.
            try {
                currentRecognizer.stopListening()
            } catch (_: Throwable) {
            }

            dispatchState(VoiceRecognitionState.Processing(partialTranscript = accumulated))

            // Give the recognizer enough time (~2.6s) to return final rescored onResults with N-best alternatives
            // instead of cutting off prematurely with noisy partial results.
            val fallbackDelayMs = if (isContinuousManualMode && accumulated.isNotBlank()) 2600L else 2800L
            scheduleProcessingFallback(sessionId, fallbackDelayMs)
        }
    }

    fun cancel() {
        runOnMainThread {
            activeSessionId++
            activeAttemptId++
            isListeningActive = false
            isProcessingFinalResult = false
            isContinuousManualMode = false
            committedTranscript = ""
            committedAlternatives = emptyList()
            lastConfidenceScores = emptyList()
            currentSegmentPartial = ""
            cancelProcessingFallback()
            cancelRestartRunnable()
            stopAndResetInternal(callCancel = true)
            abandonTransientAudioFocus()
            dispatchState(VoiceRecognitionState.Idle)
        }
    }

    fun destroy() {
        runOnMainThread {
            activeSessionId++
            activeAttemptId++
            isListeningActive = false
            isProcessingFinalResult = false
            isContinuousManualMode = false
            cancelProcessingFallback()
            cancelRestartRunnable()
            stopAndResetInternal(callCancel = true)
            abandonTransientAudioFocus()
        }
    }

    private fun startRecognizerSession(
        sessionId: Long,
        localeTag: String,
        continuousManualSend: Boolean,
        reuseExisting: Boolean
    ) {
        if (sessionId != activeSessionId || !isListeningActive || isProcessingFinalResult) return
        activeAttemptId++
        val attemptId = activeAttemptId
        val useOnDevice = currentEngineMode == VoiceEngineMode.ON_DEVICE &&
            !fallbackToStandardForSession &&
            onDeviceRecognizerFactory != null &&
            isOnDeviceAvailable(appContext)

        val intent = createSpeechIntent(
            localeTag = localeTag,
            continuousManualSend = continuousManualSend,
            callingPackage = appContext.packageName,
            preferOffline = useOnDevice
        )

        val existing = if (reuseExisting) speechRecognizer else null
        if (existing != null) {
            try {
                existing.setRecognitionListener(createListener(sessionId, attemptId))
                existing.startListening(intent)
                return
            } catch (_: Throwable) {
                stopAndResetInternal(callCancel = false)
            }
        } else {
            stopAndResetInternal(callCancel = false)
        }

        try {
            val recognizer = if (useOnDevice) {
                onDeviceRecognizerFactory!!.invoke(appContext)
            } else {
                recognizerFactory(appContext)
            }
            speechRecognizer = recognizer
            recognizer.setRecognitionListener(createListener(sessionId, attemptId))
            recognizer.startListening(intent)
        } catch (t: Throwable) {
            if (useOnDevice && !fallbackToStandardForSession) {
                fallbackToStandardForSession = true
                startRecognizerSession(
                    sessionId = sessionId,
                    localeTag = localeTag,
                    continuousManualSend = continuousManualSend,
                    reuseExisting = false
                )
                return
            }
            if (sessionId != activeSessionId || attemptId != activeAttemptId) return
            isListeningActive = false
            isProcessingFinalResult = false
            stopAndResetInternal(callCancel = false)
            abandonTransientAudioFocus()
            val accumulated = fullAccumulatedTranscript()
            if (accumulated.isNotBlank()) {
                dispatchState(
                    VoiceRecognitionState.Error(
                        message = "No se pudo reiniciar el micrófono (${t.localizedMessage ?: "error"}).",
                        canTrySystemDialog = true,
                        preservedTranscript = accumulated
                    )
                )
            } else {
                dispatchState(
                    VoiceRecognitionState.Error(
                        message = "No se pudo iniciar el micrófono directo (${t.localizedMessage ?: "error"}).",
                        canTrySystemDialog = true
                    )
                )
            }
        }
    }

    private fun scheduleRestartRecognition(
        sessionId: Long,
        delayMs: Long = 50L,
        recreateRecognizer: Boolean = false
    ) {
        cancelRestartRunnable()
        val runnable = Runnable {
            if (sessionId != activeSessionId || !isListeningActive || isProcessingFinalResult) {
                return@Runnable
            }
            if (recreateRecognizer) {
                stopAndResetInternal(callCancel = false)
            }
            startRecognizerSession(
                sessionId = sessionId,
                localeTag = currentLocaleTag,
                continuousManualSend = isContinuousManualMode,
                reuseExisting = !recreateRecognizer
            )
        }
        restartListeningRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun scheduleProcessingFallback(sessionId: Long, delayMs: Long) {
        cancelProcessingFallback()
        val fallback = Runnable {
            if (sessionId != activeSessionId || !isProcessingFinalResult) return@Runnable
            isProcessingFinalResult = false
            activeAttemptId++
            stopAndResetInternal(callCancel = false)
            abandonTransientAudioFocus()
            val finalAccumulated = fullAccumulatedTranscript()
            if (finalAccumulated.isNotBlank()) {
                dispatchState(
                    VoiceRecognitionState.Success(
                        transcript = finalAccumulated,
                        alternatives = buildCombinedAlternatives(finalAccumulated),
                        confidenceScores = lastConfidenceScores
                    )
                )
            } else {
                dispatchState(
                    VoiceRecognitionState.Error(
                        message = "No se detectó voz. Intenta de nuevo o usa el dictado de Google.",
                        canTrySystemDialog = true
                    )
                )
            }
        }
        processingFallbackRunnable = fallback
        mainHandler.postDelayed(fallback, delayMs)
    }

    private fun fullAccumulatedTranscript(): String {
        return combineTranscripts(committedTranscript, currentSegmentPartial)
    }

    private fun buildCombinedAlternatives(primaryText: String): List<String> {
        return SpanishTranscriptRefiner.cleanAlternatives(primaryText, committedAlternatives).take(4)
    }

    private fun createListener(sessionId: Long, attemptId: Long): RecognitionListener {
        return object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                runOnMainThread {
                    if (sessionId != activeSessionId || attemptId != activeAttemptId || !isListeningActive) {
                        return@runOnMainThread
                    }
                    dispatchState(VoiceRecognitionState.Listening(partialTranscript = fullAccumulatedTranscript()))
                }
            }

            override fun onBeginningOfSpeech() {
                runOnMainThread {
                    if (sessionId != activeSessionId || attemptId != activeAttemptId) return@runOnMainThread
                    consecutiveRestartErrors = 0
                }
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (!rmsdB.isFinite()) return
                val now = SystemClock.elapsedRealtime()
                if (now - lastRmsEmitTimeMs < 75L) return
                lastRmsEmitTimeMs = now

                val rawNorm = (rmsdB + 2f) / 12f
                val normalized = if (rawNorm.isFinite()) rawNorm.coerceIn(0f, 1f) else 0f

                runOnMainThread {
                    if (sessionId != activeSessionId || attemptId != activeAttemptId || !isListeningActive) {
                        return@runOnMainThread
                    }
                    dispatchState(
                        VoiceRecognitionState.Listening(
                            partialTranscript = fullAccumulatedTranscript(),
                            audioLevel = normalized
                        )
                    )
                }
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                runOnMainThread {
                    if (sessionId != activeSessionId || attemptId != activeAttemptId || !isListeningActive) {
                        return@runOnMainThread
                    }
                    // In continuous manual-send mode, a pause should NOT switch to Processing.
                    // Wait for onResults so we can commit the segment and resume listening seamlessly.
                    if (isContinuousManualMode) {
                        dispatchState(
                            VoiceRecognitionState.Listening(
                                partialTranscript = fullAccumulatedTranscript(),
                                audioLevel = 0f
                            )
                        )
                    } else {
                        isListeningActive = false
                        isProcessingFinalResult = true
                        dispatchState(VoiceRecognitionState.Processing(partialTranscript = fullAccumulatedTranscript()))
                        scheduleProcessingFallback(sessionId, delayMs = 2500L)
                    }
                }
            }

            override fun onError(error: Int) {
                runOnMainThread {
                    if (sessionId != activeSessionId || attemptId != activeAttemptId) return@runOnMainThread
                    if (!isListeningActive && !isProcessingFinalResult) return@runOnMainThread

                    val wasProcessingFinal = isProcessingFinalResult

                    // If on-device recognizer lacks the Spanish offline pack, smoothly switch to standard
                    // Google recognizer instead of failing.
                    if (currentEngineMode == VoiceEngineMode.ON_DEVICE &&
                        !fallbackToStandardForSession &&
                        (error == ERROR_LANGUAGE_UNAVAILABLE_CODE || error == ERROR_LANGUAGE_NOT_SUPPORTED_CODE)
                    ) {
                        fallbackToStandardForSession = true
                        activeAttemptId++
                        stopAndResetInternal(callCancel = false)
                        if (!wasProcessingFinal) {
                            scheduleRestartRecognition(
                                sessionId = sessionId,
                                delayMs = 80L,
                                recreateRecognizer = true
                            )
                            return@runOnMainThread
                        }
                    }

                    // If user is in continuous manual mode and hasn't tapped Send yet,
                    // commit any captured partial and recover cleanly from pauses or service disconnects.
                    if (isContinuousManualMode && !wasProcessingFinal) {
                        if (currentSegmentPartial.isNotBlank()) {
                            committedTranscript = combineTranscripts(committedTranscript, currentSegmentPartial)
                            currentSegmentPartial = ""
                        }

                        if (isPauseError(error)) {
                            consecutiveRestartErrors = 0
                            dispatchState(
                                VoiceRecognitionState.Listening(
                                    partialTranscript = committedTranscript,
                                    audioLevel = 0f
                                )
                            )
                            scheduleRestartRecognition(
                                sessionId = sessionId,
                                delayMs = 50L,
                                recreateRecognizer = false
                            )
                            return@runOnMainThread
                        }

                        if (isTransientDisconnectError(error) &&
                            consecutiveRestartErrors < MAX_CONTINUOUS_TRANSIENT_RETRIES
                        ) {
                            consecutiveRestartErrors++
                            // Destroy immediately so the remote RecognitionService binder can unbind
                            // before we create a new SpeechRecognizer after the backoff delay.
                            activeAttemptId++
                            stopAndResetInternal(callCancel = false)
                            dispatchState(
                                VoiceRecognitionState.Listening(
                                    partialTranscript = committedTranscript,
                                    audioLevel = 0f
                                )
                            )
                            scheduleRestartRecognition(
                                sessionId = sessionId,
                                delayMs = transientRetryDelayMs(error, consecutiveRestartErrors),
                                recreateRecognizer = true
                            )
                            return@runOnMainThread
                        }
                    }

                    // In single-shot mode, if the service disconnects before any speech was captured,
                    // silently recreate and retry once/twice so code 11 doesn't interrupt startup.
                    if (!isContinuousManualMode &&
                        !wasProcessingFinal &&
                        fullAccumulatedTranscript().isBlank() &&
                        isTransientDisconnectError(error) &&
                        consecutiveRestartErrors < MAX_SINGLE_SHOT_TRANSIENT_RETRIES
                    ) {
                        consecutiveRestartErrors++
                        activeAttemptId++
                        stopAndResetInternal(callCancel = false)
                        scheduleRestartRecognition(
                            sessionId = sessionId,
                            delayMs = transientRetryDelayMs(error, consecutiveRestartErrors),
                            recreateRecognizer = true
                        )
                        return@runOnMainThread
                    }

                    isListeningActive = false
                    isProcessingFinalResult = false
                    activeAttemptId++
                    cancelProcessingFallback()
                    cancelRestartRunnable()
                    stopAndResetInternal(callCancel = false)
                    abandonTransientAudioFocus()

                    val accumulated = fullAccumulatedTranscript()

                    // If we were finalizing (user already tapped Send/Stop or onEndOfSpeech fired)
                    // and we already have captured transcript, NEVER block on a late code 11 / service error!
                    if (accumulated.isNotBlank() &&
                        (wasProcessingFinal ||
                            (!isContinuousManualMode && error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) ||
                            isPauseError(error) ||
                            error == SpeechRecognizer.ERROR_CLIENT)
                    ) {
                        dispatchState(
                            VoiceRecognitionState.Success(
                                transcript = accumulated,
                                alternatives = buildCombinedAlternatives(accumulated),
                                confidenceScores = lastConfidenceScores
                            )
                        )
                        return@runOnMainThread
                    }

                    val (msg, allowFallback) = mapErrorMessage(error, hasPreservedTranscript = accumulated.isNotBlank())
                    dispatchState(
                        VoiceRecognitionState.Error(
                            message = msg,
                            canTrySystemDialog = allowFallback,
                            preservedTranscript = accumulated
                        )
                    )
                }
            }

            override fun onResults(results: Bundle?) {
                runOnMainThread {
                    if (sessionId != activeSessionId || attemptId != activeAttemptId) return@runOnMainThread
                    if (!isListeningActive && !isProcessingFinalResult) return@runOnMainThread

                    val rawCandidates = try {
                        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.map { it.trim() }
                            ?.filter { it.isNotBlank() }
                            ?.distinct()
                            .orEmpty()
                    } catch (_: Throwable) {
                        emptyList()
                    }

                    val scores = try {
                        results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.toList().orEmpty()
                    } catch (_: Throwable) {
                        emptyList()
                    }
                    if (scores.isNotEmpty()) {
                        lastConfidenceScores = scores
                    }

                    val best = rawCandidates.firstOrNull().orEmpty()
                    val segmentText = best.ifBlank { currentSegmentPartial }
                    val segmentAlts = rawCandidates.drop(1)

                    // Update combined alternatives for this segment
                    val previousCommitted = committedTranscript
                    if (segmentAlts.isNotEmpty()) {
                        val mergedSegmentAlts = segmentAlts.map { alt ->
                            combineTranscripts(previousCommitted, alt)
                        }
                        val mergedFromPriorAlts = committedAlternatives.map { priorAlt ->
                            combineTranscripts(priorAlt, segmentText)
                        }
                        committedAlternatives = (mergedSegmentAlts + mergedFromPriorAlts)
                            .distinct()
                            .take(4)
                    } else if (committedAlternatives.isNotEmpty() && segmentText.isNotBlank()) {
                        committedAlternatives = committedAlternatives.map { priorAlt ->
                            combineTranscripts(priorAlt, segmentText)
                        }.distinct().take(4)
                    }

                    // In continuous manual-send mode, when Android finishes a segment after a pause,
                    // append it to committedTranscript and restart listening until the user taps Send.
                    if (isContinuousManualMode && !isProcessingFinalResult) {
                        if (segmentText.isNotBlank()) {
                            committedTranscript = combineTranscripts(committedTranscript, segmentText)
                            consecutiveRestartErrors = 0
                        }
                        currentSegmentPartial = ""
                        dispatchState(
                            VoiceRecognitionState.Listening(
                                partialTranscript = committedTranscript,
                                audioLevel = 0f
                            )
                        )
                        scheduleRestartRecognition(
                            sessionId = sessionId,
                            delayMs = 50L,
                            recreateRecognizer = false
                        )
                        return@runOnMainThread
                    }

                    isListeningActive = false
                    isProcessingFinalResult = false
                    activeAttemptId++
                    cancelProcessingFallback()
                    cancelRestartRunnable()
                    stopAndResetInternal(callCancel = false)
                    abandonTransientAudioFocus()

                    val finalText = combineTranscripts(committedTranscript, segmentText)
                    if (finalText.isNotBlank()) {
                        dispatchState(
                            VoiceRecognitionState.Success(
                                transcript = finalText,
                                alternatives = buildCombinedAlternatives(finalText),
                                confidenceScores = lastConfidenceScores
                            )
                        )
                    } else {
                        dispatchState(
                            VoiceRecognitionState.Error(
                                message = "No se detectó texto. Intenta hablar más claro o usa el dictado de Google.",
                                canTrySystemDialog = true
                            )
                        )
                    }
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = try {
                    partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                } catch (_: Throwable) {
                    ""
                }
                if (partial.isBlank()) return

                runOnMainThread {
                    if (sessionId != activeSessionId || attemptId != activeAttemptId) return@runOnMainThread
                    if (!isListeningActive && !isProcessingFinalResult) return@runOnMainThread
                    consecutiveRestartErrors = 0
                    currentSegmentPartial = partial
                    val accumulated = fullAccumulatedTranscript()
                    if (isProcessingFinalResult) {
                        dispatchState(VoiceRecognitionState.Processing(partialTranscript = accumulated))
                    } else {
                        dispatchState(VoiceRecognitionState.Listening(partialTranscript = accumulated))
                    }
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        }
    }

    private fun dispatchState(state: VoiceRecognitionState) {
        try {
            onStateChange(state)
        } catch (_: Throwable) {
        }
    }

    private fun runOnMainThread(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            try {
                block()
            } catch (_: Throwable) {
            }
        } else {
            mainHandler.post {
                try {
                    block()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun cancelProcessingFallback() {
        processingFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
        processingFallbackRunnable = null
    }

    private fun cancelRestartRunnable() {
        restartListeningRunnable?.let { mainHandler.removeCallbacks(it) }
        restartListeningRunnable = null
    }

    private fun stopAndResetInternal(callCancel: Boolean) {
        val current = speechRecognizer ?: return
        speechRecognizer = null
        if (callCancel) {
            try {
                current.cancel()
            } catch (_: Throwable) {
            }
        }
        try {
            current.destroy()
        } catch (_: Throwable) {
        }
    }

    private fun requestTransientAudioFocus() {
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(false)
                    .build()
                am.requestAudioFocus(req)
                activeAudioFocusRequest = req
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    null,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
                )
            }
        } catch (_: Throwable) {
        }
    }

    private fun abandonTransientAudioFocus() {
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                (activeAudioFocusRequest as? AudioFocusRequest)?.let { req ->
                    am.abandonAudioFocusRequest(req)
                }
                activeAudioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val ERROR_TOO_MANY_REQUESTS_CODE = 10
        private const val ERROR_SERVER_DISCONNECTED_CODE = 11
        private const val ERROR_LANGUAGE_NOT_SUPPORTED_CODE = 12
        private const val ERROR_LANGUAGE_UNAVAILABLE_CODE = 13

        private const val MAX_CONTINUOUS_TRANSIENT_RETRIES = 3
        private const val MAX_SINGLE_SHOT_TRANSIENT_RETRIES = 2

        private val REMINDER_BIASING_STRINGS = listOf(
            "recuérdame", "recordatorio", "tarea", "alarma",
            "mañana", "pasado mañana", "hoy", "mediodía", "medianoche",
            "lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo",
            "todos los días", "sin festivos", "con festivos", "días hábiles",
            "cita médica", "reunión", "pagar", "llamar", "comprar", "enviar",
            "revisar", "tomar", "pastilla", "medicina", "mercado", "recibo",
            "almuerzo", "desayuno", "cena", "banco", "correo", "informe"
        )

        fun isOnDeviceAvailable(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
                } catch (_: Throwable) {
                    false
                }
            } else {
                false
            }
        }

        private fun wrapSpeechRecognizer(recognizer: SpeechRecognizer): SpeechRecognizerHandle {
            return object : SpeechRecognizerHandle {
                override fun setRecognitionListener(listener: RecognitionListener) {
                    recognizer.setRecognitionListener(listener)
                }

                override fun startListening(recognizerIntent: Intent) {
                    recognizer.startListening(recognizerIntent)
                }

                override fun stopListening() {
                    recognizer.stopListening()
                }

                override fun cancel() {
                    recognizer.cancel()
                }

                override fun destroy() {
                    recognizer.destroy()
                }
            }
        }

        private fun isPauseError(error: Int): Boolean {
            return error == SpeechRecognizer.ERROR_NO_MATCH ||
                error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
        }

        private fun isTransientDisconnectError(error: Int): Boolean {
            return error == ERROR_SERVER_DISCONNECTED_CODE ||
                error == SpeechRecognizer.ERROR_CLIENT ||
                error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                error == SpeechRecognizer.ERROR_SERVER ||
                error == SpeechRecognizer.ERROR_AUDIO ||
                error == SpeechRecognizer.ERROR_NETWORK ||
                error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                error == ERROR_TOO_MANY_REQUESTS_CODE
        }

        private fun transientRetryDelayMs(error: Int, attempt: Int): Long {
            val base = when (error) {
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                ERROR_TOO_MANY_REQUESTS_CODE -> 500L
                else -> 350L
            }
            return when (attempt) {
                1 -> base
                2 -> base + 300L
                else -> base + 650L
            }
        }

        private fun mapErrorMessage(error: Int, hasPreservedTranscript: Boolean): Pair<String, Boolean> {
            if (hasPreservedTranscript) {
                return when (error) {
                    ERROR_SERVER_DISCONNECTED_CODE,
                    SpeechRecognizer.ERROR_SERVER,
                    SpeechRecognizer.ERROR_CLIENT ->
                        "Se interrumpió la conexión del dictado, pero conservamos lo que dijiste. Puedes enviarlo ahora o reintentar." to true
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                        "Se perdió la conexión de red, pero conservamos tu texto. Puedes enviarlo ahora o reintentar." to true
                    else ->
                        "El dictado se detuvo, pero conservamos tu texto. Puedes enviarlo ahora o reintentar." to true
                }
            }
            return when (error) {
                SpeechRecognizer.ERROR_AUDIO ->
                    "No se pudo capturar el audio del micrófono." to true
                SpeechRecognizer.ERROR_CLIENT ->
                    "El servicio de voz cerró la sesión. Usa el dictado de Google." to true
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                    "Falta permiso de micrófono para dictar." to false
                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                    "Sin conexión para el motor de voz. Verifica tu red o prueba con el dictado de Google." to true
                SpeechRecognizer.ERROR_NO_MATCH ->
                    "No entendí lo que dijiste. Toca Reintentar e intenta de nuevo." to true
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                    "El servicio de voz está ocupado. Intenta nuevamente." to true
                SpeechRecognizer.ERROR_SERVER ->
                    "El servicio de voz del sistema respondió con error." to true
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                    "No se detectó voz a tiempo. Toca Reintentar para intentar de nuevo." to true
                ERROR_TOO_MANY_REQUESTS_CODE ->
                    "Demasiadas solicitudes de voz seguidas. Espera un momento o usa el dictado de Google." to true
                ERROR_SERVER_DISCONNECTED_CODE ->
                    "Se interrumpió la conexión con el servicio de voz. Toca Reintentar o usa el dictado de Google." to true
                ERROR_LANGUAGE_NOT_SUPPORTED_CODE ->
                    "El idioma configurado no es compatible con el dictado directo. Usa el dictado de Google." to true
                ERROR_LANGUAGE_UNAVAILABLE_CODE ->
                    "El idioma español no está disponible ahora en el motor directo. Verifica tu red o usa el dictado de Google." to true
                else ->
                    "No se pudo completar el dictado (código $error)." to true
            }
        }

        private fun normalizeOverlapToken(word: String): String {
            val decomposed = Normalizer.normalize(word, Normalizer.Form.NFD)
            return decomposed
                .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
                .lowercase(Locale.ROOT)
                .trim(',', '.', ';', ':', '!', '?')
        }

        internal fun combineTranscripts(committed: String, segment: String): String {
            val left = committed.trim()
            val right = segment.trim()
            if (left.isBlank()) return right
            if (right.isBlank()) return left

            val leftWords = left.split(Regex("""\s+""")).filter { it.isNotBlank() }
            val rightWords = right.split(Regex("""\s+""")).filter { it.isNotBlank() }
            val maxOverlap = minOf(4, leftWords.size, rightWords.size)
            var overlapCount = 0

            for (k in maxOverlap downTo 1) {
                val leftSlice = leftWords.subList(leftWords.size - k, leftWords.size)
                val rightSlice = rightWords.subList(0, k)
                val allMatch = leftSlice.indices.all { idx ->
                    normalizeOverlapToken(leftSlice[idx]) == normalizeOverlapToken(rightSlice[idx])
                }
                if (allMatch) {
                    // For single-word overlap, only deduplicate meaningful words (>= 4 chars)
                    // to avoid accidentally swallowing short prepositions like "a" or "el".
                    if (k >= 2 || normalizeOverlapToken(rightSlice[0]).length >= 4) {
                        overlapCount = k
                        break
                    }
                }
            }

            val remainingRight = if (overlapCount > 0) {
                rightWords.drop(overlapCount).joinToString(" ")
            } else {
                right
            }

            return if (remainingRight.isBlank()) left else "$left $remainingRight"
        }

        fun createSpeechIntent(
            localeTag: String = "es-CO",
            continuousManualSend: Boolean = false,
            callingPackage: String? = null,
            preferOffline: Boolean = false
        ): Intent {
            return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                if (preferOffline) {
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    putExtra(
                        RecognizerIntent.EXTRA_ENABLE_FORMATTING,
                        RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY
                    )
                    putExtra(RecognizerIntent.EXTRA_HIDE_PARTIAL_TRAILING_PUNCTUATION, true)
                    putStringArrayListExtra(
                        RecognizerIntent.EXTRA_BIASING_STRINGS,
                        ArrayList(REMINDER_BIASING_STRINGS)
                    )
                }
                if (!callingPackage.isNullOrBlank()) {
                    putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, callingPackage)
                }
                putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS,
                    if (continuousManualSend) 3000L else 2000L
                )
                putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                    if (continuousManualSend) 4500L else 2200L
                )
                putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                    if (continuousManualSend) 3200L else 1500L
                )
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Ej: Recuérdame mañana a las 3 pm pagar el recibo")
            }
        }
    }
}
