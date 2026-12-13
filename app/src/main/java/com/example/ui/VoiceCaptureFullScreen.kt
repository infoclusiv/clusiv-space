package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.SystemClock
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlarmOn
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EventRepeat
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.model.Reminder
import com.example.util.DateFormatters
import com.example.voice.VoiceEngineMode
import com.example.voice.VoicePreferences
import com.example.voice.VoiceRecognitionState
import com.example.voice.VoiceReminderDraft
import com.example.voice.VoiceSpeechManager
import kotlinx.coroutines.delay

private enum class VoiceFlowPhase {
    LISTENING,
    PROCESSING,
    REVIEW,
    CONFIRMED,
    ERROR
}

private data class CreatedVoiceResult(
    val reminder: Reminder,
    val draft: VoiceReminderDraft,
    val warningMessage: String?
)

@Composable
fun VoiceCaptureFullScreen(
    reminderViewModel: ReminderViewModel,
    onDismiss: () -> Unit,
    onEditReminder: (Reminder) -> Unit,
    onOpenManualCreate: () -> Unit,
    sessionNonce: Int = 0,
    voiceViewModel: VoiceReminderViewModel = viewModel()
) {
    val context = LocalContext.current
    val aiUiState by voiceViewModel.aiUiState.collectAsStateWithLifecycle()

    var voiceState by remember { mutableStateOf<VoiceRecognitionState>(VoiceRecognitionState.Idle) }
    var createdResult by remember { mutableStateOf<CreatedVoiceResult?>(null) }
    var pendingReviewDraft by remember { mutableStateOf<Pair<VoiceReminderDraft, String?>?>(null) }
    var isSavingReminder by remember { mutableStateOf(false) }
    var hasTriggeredAutoSave by remember { mutableStateOf(false) }
    var processingStartElapsedMs by remember { mutableLongStateOf(0L) }
    var isEditingLiveTranscript by remember { mutableStateOf(false) }
    var editedLiveTranscript by remember { mutableStateOf("") }
    var isReinterpretingConfirmed by remember { mutableStateOf(false) }

    val speechManager = remember(context, voiceViewModel) {
        VoiceSpeechManager(context) { newState ->
            voiceState = newState
            if (newState is VoiceRecognitionState.Processing && processingStartElapsedMs == 0L) {
                processingStartElapsedMs = SystemClock.elapsedRealtime()
            }
            if (newState is VoiceRecognitionState.Success) {
                if (processingStartElapsedMs == 0L) {
                    processingStartElapsedMs = SystemClock.elapsedRealtime()
                }
                voiceViewModel.interpretTranscript(
                    transcript = newState.transcript,
                    alternatives = newState.alternatives,
                    confidenceScores = newState.confidenceScores
                )
            }
        }
    }

    val closeFlow: () -> Unit = remember(speechManager, voiceViewModel, onDismiss) {
        {
            speechManager.cancel()
            voiceViewModel.reset()
            onDismiss()
        }
    }

    BackHandler { closeFlow() }

    DisposableEffect(speechManager, voiceViewModel) {
        onDispose {
            speechManager.destroy()
            voiceViewModel.reset()
        }
    }

    val fallbackVoiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.map { it.trim() }
                ?.filter { it.isNotBlank() }
                ?.distinct()
                .orEmpty()
            val scores = result.data
                ?.getFloatArrayExtra(RecognizerIntent.EXTRA_CONFIDENCE_SCORES)
                ?.toList()
                .orEmpty()
            val transcript = matches.firstOrNull().orEmpty()
            if (transcript.isNotBlank()) {
                val alternatives = matches.drop(1)
                processingStartElapsedMs = SystemClock.elapsedRealtime()
                voiceState = VoiceRecognitionState.Success(
                    transcript = transcript,
                    alternatives = alternatives,
                    confidenceScores = scores
                )
                voiceViewModel.interpretTranscript(
                    transcript = transcript,
                    alternatives = alternatives,
                    confidenceScores = scores
                )
            } else {
                voiceState = VoiceRecognitionState.Error("No se detectó voz en el dictado.")
            }
        } else {
            if (createdResult == null && pendingReviewDraft == null && voiceState !is VoiceRecognitionState.Success) {
                voiceState = VoiceRecognitionState.Error(
                    message = "Dictado cancelado. Toca Reintentar cuando estés listo.",
                    canTrySystemDialog = true
                )
            }
        }
    }

    val launchSystemVoiceDialog: () -> Unit = remember(context, speechManager) {
        {
            try {
                speechManager.cancel()
                hasTriggeredAutoSave = false
                createdResult = null
                pendingReviewDraft = null
                isSavingReminder = false
                isEditingLiveTranscript = false
                editedLiveTranscript = ""
                isReinterpretingConfirmed = false
                processingStartElapsedMs = 0L
                val localeTag = VoicePreferences.resolveLocaleTag(context)
                fallbackVoiceLauncher.launch(VoiceSpeechManager.createSpeechIntent(localeTag))
            } catch (_: Exception) {
                voiceState = VoiceRecognitionState.Error(
                    "Este dispositivo no tiene un motor de reconocimiento de voz instalado."
                )
            }
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            val engineMode = VoicePreferences.getEngineMode(context)
            val localeTag = VoicePreferences.resolveLocaleTag(context)
            if (engineMode != VoiceEngineMode.SYSTEM_DIALOG && speechManager.isDirectRecognizerAvailable()) {
                speechManager.startListening(
                    localeTag = localeTag,
                    continuousManualSend = true,
                    engineMode = engineMode
                )
            } else {
                launchSystemVoiceDialog()
            }
        } else {
            voiceState = VoiceRecognitionState.Error(
                "Se necesita permiso de micrófono para grabar notas de voz."
            )
        }
    }

    val startNewCapture: () -> Unit = remember(context, speechManager, voiceViewModel) {
        {
            voiceViewModel.reset()
            createdResult = null
            pendingReviewDraft = null
            isSavingReminder = false
            hasTriggeredAutoSave = false
            isEditingLiveTranscript = false
            editedLiveTranscript = ""
            isReinterpretingConfirmed = false
            processingStartElapsedMs = 0L

            val hasAudioPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            if (hasAudioPermission) {
                val engineMode = VoicePreferences.getEngineMode(context)
                val localeTag = VoicePreferences.resolveLocaleTag(context)
                if (engineMode != VoiceEngineMode.SYSTEM_DIALOG && speechManager.isDirectRecognizerAvailable()) {
                    speechManager.startListening(
                        localeTag = localeTag,
                        continuousManualSend = true,
                        engineMode = engineMode
                    )
                } else {
                    launchSystemVoiceDialog()
                }
            } else {
                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    // Start capturing immediately when screen opens or widget triggers a fresh session
    LaunchedEffect(sessionNonce) {
        startNewCapture()
    }

    // Either auto-save immediately OR route to REVIEW if user enabled "Revisar texto antes de guardar"
    LaunchedEffect(aiUiState) {
        val currentAi = aiUiState
        if (currentAi is VoiceAiUiState.Success) {
            if (isReinterpretingConfirmed && createdResult != null) {
                val existingReminder = createdResult!!.reminder
                val draft = currentAi.draft
                val targetCal = java.util.Calendar.getInstance().apply {
                    set(java.util.Calendar.YEAR, draft.year)
                    set(java.util.Calendar.MONTH, draft.month)
                    set(java.util.Calendar.DAY_OF_MONTH, draft.dayOfMonth)
                    set(java.util.Calendar.HOUR_OF_DAY, draft.hour)
                    set(java.util.Calendar.MINUTE, draft.minute)
                    set(java.util.Calendar.SECOND, 0)
                    set(java.util.Calendar.MILLISECOND, 0)
                }
                val defaultHm = String.format(java.util.Locale.US, "%02d:%02d", draft.hour, draft.minute)
                val recurrenceTimes = when (draft.recurrenceType) {
                    "WEEKLY" -> draft.weeklyDays.flatMap { d ->
                        val times = draft.weeklyDayTimes[d]?.takeIf { it.isNotEmpty() }
                            ?: draft.dailyTimes.ifEmpty { listOf(defaultHm) }
                        times.map { t -> "$d-$t" }
                    }.joinToString(",")
                    "DAILY" -> draft.dailyTimes.ifEmpty { listOf(defaultHm) }.joinToString(",")
                    else -> ""
                }
                val recurrenceDays = if (draft.recurrenceType == "WEEKLY") {
                    draft.weeklyDays.joinToString(",")
                } else {
                    ""
                }
                val recurrenceDayOfMonth = if (draft.recurrenceType == "MONTHLY") draft.dayOfMonth else 0
                val updatedTitle = draft.title.trim().ifBlank { existingReminder.title }
                reminderViewModel.updateReminder(
                    reminder = existingReminder,
                    title = updatedTitle,
                    description = draft.description,
                    dateTimeMillis = targetCal.timeInMillis,
                    category = existingReminder.category,
                    recurrenceType = draft.recurrenceType,
                    recurrenceDaysOfWeek = recurrenceDays,
                    recurrenceDayOfMonth = recurrenceDayOfMonth,
                    recurrenceTimes = recurrenceTimes,
                    type = draft.type,
                    includeOnHolidays = draft.includeOnHolidays,
                    imageUris = existingReminder.imageUris,
                    playAlarmSound = draft.playAlarmSound
                )
                createdResult = CreatedVoiceResult(
                    reminder = existingReminder.copy(
                        title = updatedTitle,
                        description = draft.description,
                        dateTimeMillis = targetCal.timeInMillis,
                        recurrenceType = draft.recurrenceType,
                        recurrenceDaysOfWeek = recurrenceDays,
                        recurrenceDayOfMonth = recurrenceDayOfMonth,
                        recurrenceTimes = recurrenceTimes,
                        type = draft.type,
                        includeOnHolidays = draft.includeOnHolidays,
                        playAlarmSound = draft.playAlarmSound
                    ),
                    draft = draft,
                    warningMessage = currentAi.warningMessage
                )
                isReinterpretingConfirmed = false
            } else if (!hasTriggeredAutoSave) {
                val reviewFirst = VoicePreferences.isReviewBeforeSaveEnabled(context)
                if (reviewFirst) {
                    pendingReviewDraft = currentAi.draft to currentAi.warningMessage
                } else {
                    hasTriggeredAutoSave = true
                    isSavingReminder = true
                    val startTime = processingStartElapsedMs
                    reminderViewModel.addReminderFromDraft(currentAi.draft) { scheduledReminder ->
                        createdResult = CreatedVoiceResult(
                            reminder = scheduledReminder,
                            draft = currentAi.draft,
                            warningMessage = currentAi.warningMessage
                        )
                        isSavingReminder = false
                    }
                    // Keep a minimum graceful processing beat if local fallback completed instantaneously
                    val elapsed = if (startTime > 0L) SystemClock.elapsedRealtime() - startTime else 0L
                    if (elapsed < 420L) {
                        delay(420L - elapsed)
                    }
                }
            }
        }
    }

    // Wait for both DB insertion & minimum polish beat before showing CONFIRMED
    var canShowConfirmed by remember { mutableStateOf(false) }
    LaunchedEffect(createdResult, isSavingReminder) {
        if (createdResult != null && !isSavingReminder) {
            val elapsed = if (processingStartElapsedMs > 0L) {
                SystemClock.elapsedRealtime() - processingStartElapsedMs
            } else {
                500L
            }
            if (elapsed < 420L) {
                delay(420L - elapsed)
            }
            canShowConfirmed = true
        } else {
            canShowConfirmed = false
        }
    }

    val phase = when {
        canShowConfirmed && createdResult != null && !isReinterpretingConfirmed -> VoiceFlowPhase.CONFIRMED
        pendingReviewDraft != null && aiUiState !is VoiceAiUiState.Interpreting -> VoiceFlowPhase.REVIEW
        isSavingReminder ||
            isReinterpretingConfirmed ||
            voiceState is VoiceRecognitionState.Processing ||
            aiUiState is VoiceAiUiState.Interpreting ||
            (voiceState is VoiceRecognitionState.Success && aiUiState !is VoiceAiUiState.Error) -> VoiceFlowPhase.PROCESSING
        voiceState is VoiceRecognitionState.Error || aiUiState is VoiceAiUiState.Error -> VoiceFlowPhase.ERROR
        else -> VoiceFlowPhase.LISTENING
    }

    val audioLevel = (voiceState as? VoiceRecognitionState.Listening)?.audioLevel ?: 0f

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFFF9FAFF),
                        Color(0xFFFFFFFF),
                        Color(0xFFF3F5FF)
                    )
                )
            )
            .testTag("voice_fullscreen_container")
    ) {
        // Minimalist edge equalizer bars (inspired by futuristic audio sphere UI)
        if (phase == VoiceFlowPhase.LISTENING || phase == VoiceFlowPhase.PROCESSING) {
            EdgeSoundwaveBackdrop(
                isActive = phase == VoiceFlowPhase.LISTENING,
                isProcessing = phase == VoiceFlowPhase.PROCESSING,
                audioLevel = audioLevel
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Minimalist Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MinimalistCircleIconButton(
                    icon = Icons.Default.Close,
                    contentDescription = "Cerrar",
                    onClick = closeFlow,
                    modifier = Modifier.testTag("voice_fullscreen_close_button")
                )

                Surface(
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.85f),
                    border = BorderStroke(1.dp, Color(0xFFE7EBF5))
                ) {
                    Text(
                        text = when (phase) {
                            VoiceFlowPhase.LISTENING -> "ESCUCHANDO"
                            VoiceFlowPhase.PROCESSING -> "PROCESANDO"
                            VoiceFlowPhase.REVIEW -> "REVISAR"
                            VoiceFlowPhase.CONFIRMED -> "PROGRAMADO"
                            VoiceFlowPhase.ERROR -> "ATENCIÓN"
                        },
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.6.sp,
                        color = when (phase) {
                            VoiceFlowPhase.CONFIRMED -> Color(0xFF2D6CE6)
                            VoiceFlowPhase.REVIEW -> Color(0xFF5B63F6)
                            VoiceFlowPhase.ERROR -> Color(0xFFC62828)
                            else -> Color(0xFF566089)
                        },
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }

                if (phase == VoiceFlowPhase.LISTENING || phase == VoiceFlowPhase.ERROR) {
                    MinimalistCircleIconButton(
                        icon = Icons.Default.GraphicEq,
                        contentDescription = "Usar dictado de Google",
                        onClick = launchSystemVoiceDialog,
                        tint = Color(0xFF5B63F6),
                        modifier = Modifier.testTag("voice_fullscreen_fallback_button")
                    )
                } else {
                    Spacer(modifier = Modifier.size(48.dp))
                }
            }

            // Centerpiece Transition: Orb / Review -> Confirmed Reminder Card
            AnimatedContent(
                targetState = phase == VoiceFlowPhase.CONFIRMED || phase == VoiceFlowPhase.REVIEW,
                transitionSpec = {
                    if (targetState) {
                        (fadeIn(tween(420, easing = FastOutSlowInEasing)) +
                            scaleIn(
                                initialScale = 0.93f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioLowBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            ) +
                            slideInVertically(tween(400)) { it / 14 })
                            .togetherWith(fadeOut(tween(220)))
                    } else {
                        fadeIn(tween(300)).togetherWith(fadeOut(tween(200)))
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                label = "voice_phase_transition"
            ) { isCardPhase ->
                if (isCardPhase && phase == VoiceFlowPhase.CONFIRMED && createdResult != null) {
                    val result = createdResult!!
                    VoiceConfirmedReminderContent(
                        reminder = result.reminder,
                        draft = result.draft,
                        warningMessage = result.warningMessage,
                        onDone = closeFlow,
                        onEdit = {
                            speechManager.cancel()
                            voiceViewModel.reset()
                            onEditReminder(result.reminder)
                        },
                        onInlineTextSave = { newTitle, newDesc ->
                            val rem = result.reminder
                            val cleanTitle = newTitle.trim().ifBlank { rem.title }
                            val cleanDesc = newDesc.trim()
                            reminderViewModel.updateReminder(
                                reminder = rem,
                                title = cleanTitle,
                                description = cleanDesc,
                                dateTimeMillis = rem.dateTimeMillis,
                                category = rem.category,
                                recurrenceType = rem.recurrenceType,
                                recurrenceDaysOfWeek = rem.recurrenceDaysOfWeek,
                                recurrenceDayOfMonth = rem.recurrenceDayOfMonth,
                                recurrenceTimes = rem.recurrenceTimes,
                                type = rem.type,
                                includeOnHolidays = rem.includeOnHolidays,
                                imageUris = rem.imageUris,
                                playAlarmSound = rem.playAlarmSound
                            )
                            createdResult = result.copy(
                                reminder = rem.copy(title = cleanTitle, description = cleanDesc),
                                draft = result.draft.copy(title = cleanTitle, description = cleanDesc)
                            )
                        },
                        onToggleAlarmSound = { enabled ->
                            val rem = result.reminder
                            reminderViewModel.updateReminder(
                                reminder = rem,
                                title = rem.title,
                                description = rem.description,
                                dateTimeMillis = rem.dateTimeMillis,
                                category = rem.category,
                                recurrenceType = rem.recurrenceType,
                                recurrenceDaysOfWeek = rem.recurrenceDaysOfWeek,
                                recurrenceDayOfMonth = rem.recurrenceDayOfMonth,
                                recurrenceTimes = rem.recurrenceTimes,
                                type = rem.type,
                                includeOnHolidays = rem.includeOnHolidays,
                                imageUris = rem.imageUris,
                                playAlarmSound = enabled
                            )
                            createdResult = result.copy(
                                reminder = rem.copy(playAlarmSound = enabled),
                                draft = result.draft.copy(playAlarmSound = enabled)
                            )
                        },
                        onPickAlternative = { chosenTranscript ->
                            isReinterpretingConfirmed = true
                            processingStartElapsedMs = SystemClock.elapsedRealtime()
                            val remainingAlts = (listOf(result.draft.rawTranscript) + result.draft.transcriptAlternatives)
                                .filter { it != chosenTranscript }
                            voiceViewModel.interpretTranscript(
                                transcript = chosenTranscript,
                                alternatives = remainingAlts
                            )
                        },
                        onRecordAnother = {
                            canShowConfirmed = false
                            startNewCapture()
                        },
                        onUndo = {
                            reminderViewModel.deleteReminder(result.reminder)
                            Toast.makeText(
                                context,
                                "Recordatorio eliminado",
                                Toast.LENGTH_SHORT
                            ).show()
                            closeFlow()
                        }
                    )
                } else if (isCardPhase && phase == VoiceFlowPhase.REVIEW && pendingReviewDraft != null) {
                    val (reviewDraft, reviewWarning) = pendingReviewDraft!!
                    VoiceReviewBeforeSaveContent(
                        draft = reviewDraft,
                        warningMessage = reviewWarning,
                        onConfirmSave = { editedTitle, editedDesc, playAlarmSound ->
                            val finalDraft = reviewDraft.copy(
                                title = editedTitle.trim().ifBlank { reviewDraft.title },
                                description = editedDesc.trim(),
                                playAlarmSound = playAlarmSound
                            )
                            pendingReviewDraft = null
                            hasTriggeredAutoSave = true
                            isSavingReminder = true
                            processingStartElapsedMs = SystemClock.elapsedRealtime()
                            reminderViewModel.addReminderFromDraft(finalDraft) { scheduledReminder ->
                                createdResult = CreatedVoiceResult(
                                    reminder = scheduledReminder,
                                    draft = finalDraft,
                                    warningMessage = reviewWarning
                                )
                                isSavingReminder = false
                            }
                        },
                        onReinterpretAlternative = { chosenAlt ->
                            pendingReviewDraft = null
                            processingStartElapsedMs = SystemClock.elapsedRealtime()
                            val remainingAlts = (listOf(reviewDraft.rawTranscript) + reviewDraft.transcriptAlternatives)
                                .filter { it != chosenAlt }
                            voiceViewModel.interpretTranscript(
                                transcript = chosenAlt,
                                alternatives = remainingAlts
                            )
                        },
                        onRetry = { startNewCapture() },
                        onCancel = closeFlow
                    )
                } else {
                    OrbStageContent(
                        phase = phase,
                        voiceState = voiceState,
                        aiUiState = aiUiState,
                        audioLevel = audioLevel,
                        isEditingTranscript = isEditingLiveTranscript,
                        editedTranscript = editedLiveTranscript,
                        onEditedTranscriptChange = { editedLiveTranscript = it },
                        onStartEditTranscript = { currentPartial ->
                            speechManager.cancel()
                            editedLiveTranscript = currentPartial
                            isEditingLiveTranscript = true
                        },
                        onCancelEditTranscript = {
                            isEditingLiveTranscript = false
                            editedLiveTranscript = ""
                            startNewCapture()
                        },
                        onSendNow = {
                            processingStartElapsedMs = SystemClock.elapsedRealtime()
                            if (isEditingLiveTranscript && editedLiveTranscript.isNotBlank()) {
                                val edited = editedLiveTranscript.trim()
                                isEditingLiveTranscript = false
                                voiceState = VoiceRecognitionState.Success(edited)
                                voiceViewModel.interpretTranscript(edited)
                            } else {
                                speechManager.stopListening()
                            }
                        },
                        onClearTranscript = {
                            isEditingLiveTranscript = false
                            editedLiveTranscript = ""
                            speechManager.clearTranscriptAndContinue()
                        },
                        onCancel = closeFlow,
                        onRetry = { startNewCapture() },
                        onSendPreserved = { preserved ->
                            processingStartElapsedMs = SystemClock.elapsedRealtime()
                            voiceState = VoiceRecognitionState.Success(preserved)
                            voiceViewModel.interpretTranscript(preserved)
                        },
                        onSystemVoiceFallback = launchSystemVoiceDialog,
                        onManualFallback = {
                            speechManager.cancel()
                            voiceViewModel.reset()
                            onOpenManualCreate()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun OrbStageContent(
    phase: VoiceFlowPhase,
    voiceState: VoiceRecognitionState,
    aiUiState: VoiceAiUiState,
    audioLevel: Float,
    isEditingTranscript: Boolean,
    editedTranscript: String,
    onEditedTranscriptChange: (String) -> Unit,
    onStartEditTranscript: (String) -> Unit,
    onCancelEditTranscript: () -> Unit,
    onSendNow: () -> Unit,
    onClearTranscript: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onSendPreserved: (String) -> Unit,
    onSystemVoiceFallback: () -> Unit,
    onManualFallback: () -> Unit
) {
    val orbMode = when (phase) {
        VoiceFlowPhase.LISTENING -> OrbVisualMode.LISTENING
        VoiceFlowPhase.PROCESSING -> OrbVisualMode.PROCESSING
        VoiceFlowPhase.REVIEW, VoiceFlowPhase.CONFIRMED -> OrbVisualMode.CONFIRMED
        VoiceFlowPhase.ERROR -> OrbVisualMode.ERROR
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 520.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Spacer(modifier = Modifier.height(12.dp))

        // Living Fluid Sphere
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(if (isEditingTranscript) 172.dp else 256.dp)
        ) {
            FluidVoiceOrb(
                mode = orbMode,
                audioLevel = audioLevel,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Dynamic Caption & Live Transcript Area
        AnimatedContent(
            targetState = phase,
            transitionSpec = {
                fadeIn(tween(260)).togetherWith(fadeOut(tween(180)))
            },
            label = "orb_caption_transition",
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
        ) { currentPhase ->
            when (currentPhase) {
                VoiceFlowPhase.LISTENING -> {
                    val partial = (voiceState as? VoiceRecognitionState.Listening)?.partialTranscript.orEmpty()
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isEditingTranscript) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = Color.White,
                                border = BorderStroke(1.5.dp, Color(0xFF5B63F6)),
                                shadowElevation = 3.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "CORREGIR TRANSCRIPCIÓN",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.sp,
                                        color = Color(0xFF5B63F6)
                                    )
                                    OutlinedTextField(
                                        value = editedTranscript,
                                        onValueChange = onEditedTranscriptChange,
                                        placeholder = { Text("Escribe o corrige lo dictado") },
                                        maxLines = 4,
                                        shape = RoundedCornerShape(12.dp),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = Color(0xFF5B63F6),
                                            unfocusedBorderColor = Color(0xFFD4DAF0)
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("voice_live_edit_input")
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End
                                    ) {
                                        TextButton(
                                            onClick = onCancelEditTranscript,
                                            modifier = Modifier.testTag("voice_live_edit_re_record")
                                        ) {
                                            Text("Volver a dictar", fontSize = 12.sp, color = Color(0xFF566089))
                                        }
                                    }
                                }
                            }
                        } else if (partial.isBlank()) {
                            Text(
                                text = "Te escucho...",
                                fontSize = 22.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF1A1E33),
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Habla con calma, puedes hacer pausas.\nCuando termines, revisa el texto y presiona Enviar.",
                                fontSize = 13.5.sp,
                                color = Color(0xFF667091),
                                textAlign = TextAlign.Center,
                                lineHeight = 19.sp
                            )
                        } else {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = Color.White.copy(alpha = 0.92f),
                                border = BorderStroke(1.dp, Color(0xFFE1E6F7)),
                                shadowElevation = 2.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 136.dp)
                                            .verticalScroll(rememberScrollState())
                                    ) {
                                        Text(
                                            text = "\"$partial\"",
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = Color(0xFF1A1E33),
                                            textAlign = TextAlign.Center,
                                            lineHeight = 23.sp,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        TextButton(
                                            onClick = { onStartEditTranscript(partial) },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.testTag("voice_fullscreen_edit_live_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Edit,
                                                contentDescription = null,
                                                tint = Color(0xFF5B63F6),
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = "Corregir texto",
                                                fontSize = 12.sp,
                                                color = Color(0xFF5B63F6),
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                        TextButton(
                                            onClick = onClearTranscript,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.testTag("voice_fullscreen_clear_button")
                                        ) {
                                            Text(
                                                text = "Borrar y repetir",
                                                fontSize = 12.sp,
                                                color = Color(0xFF667091),
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Puedes seguir hablando o presionar Enviar cuando estés listo.",
                                fontSize = 13.sp,
                                color = Color(0xFF667091),
                                textAlign = TextAlign.Center,
                                lineHeight = 18.sp
                            )
                        }
                    }
                }

                VoiceFlowPhase.PROCESSING -> {
                    val transcript = when {
                        aiUiState is VoiceAiUiState.Interpreting -> aiUiState.transcript
                        voiceState is VoiceRecognitionState.Processing -> voiceState.partialTranscript
                        voiceState is VoiceRecognitionState.Success -> voiceState.transcript
                        else -> ""
                    }
                    val statusHeadline = if (aiUiState is VoiceAiUiState.Interpreting) {
                        "Creando tu recordatorio..."
                    } else {
                        "Procesando audio..."
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("voice_processing_status")
                    ) {
                        Text(
                            text = statusHeadline,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF1A1E33),
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        LinearProgressIndicator(
                            color = Color(0xFF5B63F6),
                            trackColor = Color(0xFFE6EAFA),
                            strokeCap = StrokeCap.Round,
                            modifier = Modifier
                                .width(160.dp)
                                .height(4.dp)
                        )
                        if (transcript.isNotBlank()) {
                            Spacer(modifier = Modifier.height(16.dp))
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = Color.White.copy(alpha = 0.85f),
                                border = BorderStroke(1.dp, Color(0xFFE6EBF5)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "\"$transcript\"",
                                    fontSize = 14.sp,
                                    fontStyle = FontStyle.Italic,
                                    color = Color(0xFF495273),
                                    textAlign = TextAlign.Center,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                                )
                            }
                        }
                    }
                }

                VoiceFlowPhase.ERROR -> {
                    val speechError = voiceState as? VoiceRecognitionState.Error
                    val errorMsg = speechError?.message
                        ?: (aiUiState as? VoiceAiUiState.Error)?.message
                        ?: "No pudimos capturar el audio."
                    val preserved = speechError?.preservedTranscript.orEmpty().trim()
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (preserved.isNotBlank()) "Se pausó el dictado" else "No se pudo completar",
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF1A1E33),
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = errorMsg,
                            fontSize = 14.sp,
                            color = Color(0xFF667091),
                            textAlign = TextAlign.Center,
                            lineHeight = 20.sp
                        )
                        if (preserved.isNotBlank()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = Color.White.copy(alpha = 0.92f),
                                border = BorderStroke(1.dp, Color(0xFFE1E6F7)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "\"$preserved\"",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color(0xFF1A1E33),
                                    textAlign = TextAlign.Center,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                                )
                            }
                        }
                    }
                }

                VoiceFlowPhase.REVIEW, VoiceFlowPhase.CONFIRMED -> Unit
            }
        }

        // Bottom Action Area
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            when (phase) {
                VoiceFlowPhase.LISTENING -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onSendNow,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF5B63F6),
                                contentColor = Color.White
                            ),
                            contentPadding = PaddingValues(horizontal = 28.dp, vertical = 14.dp),
                            modifier = Modifier
                                .heightIn(min = 52.dp)
                                .testTag("voice_fullscreen_send_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Send,
                                contentDescription = "Enviar audio",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Enviar",
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        TextButton(
                            onClick = onCancel,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("voice_fullscreen_cancel_button")
                        ) {
                            Text(
                                text = "Cancelar",
                                fontSize = 14.sp,
                                color = Color(0xFF667091),
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                VoiceFlowPhase.PROCESSING -> {
                    Text(
                        text = "Guardando automáticamente sin pasos extra...",
                        fontSize = 12.5.sp,
                        color = Color(0xFF7A84A6),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 18.dp)
                    )
                }

                VoiceFlowPhase.ERROR -> {
                    val speechError = voiceState as? VoiceRecognitionState.Error
                    val canTryDialog = speechError?.canTrySystemDialog ?: true
                    val preserved = speechError?.preservedTranscript.orEmpty().trim()
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (preserved.isNotBlank()) {
                            Button(
                                onClick = { onSendPreserved(preserved) },
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF5B63F6),
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                                modifier = Modifier
                                    .heightIn(min = 50.dp)
                                    .testTag("voice_error_send_preserved_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Send,
                                    contentDescription = "Enviar lo dictado",
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Enviar lo dictado", fontWeight = FontWeight.SemiBold)
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (preserved.isNotBlank()) {
                                OutlinedButton(
                                    onClick = onRetry,
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, Color(0xFFD4DAF0)),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Mic,
                                        contentDescription = null,
                                        tint = Color(0xFF5B63F6),
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Reintentar",
                                        color = Color(0xFF2F3652),
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            } else {
                                Button(
                                    onClick = onRetry,
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFF5B63F6),
                                        contentColor = Color.White
                                    ),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Mic,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Reintentar", fontWeight = FontWeight.SemiBold)
                                }
                            }

                            if (canTryDialog) {
                                OutlinedButton(
                                    onClick = onSystemVoiceFallback,
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, Color(0xFFD4DAF0)),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text(
                                        text = "Dictado Google",
                                        color = Color(0xFF2F3652),
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }

                        TextButton(
                            onClick = onManualFallback,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = "Crear manualmente",
                                color = Color(0xFF667091),
                                fontSize = 13.5.sp
                            )
                        }
                    }
                }

                VoiceFlowPhase.REVIEW, VoiceFlowPhase.CONFIRMED -> Unit
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceReviewBeforeSaveContent(
    draft: VoiceReminderDraft,
    warningMessage: String?,
    onConfirmSave: (title: String, description: String, playAlarmSound: Boolean) -> Unit,
    onReinterpretAlternative: (String) -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit
) {
    var editedTitle by remember(draft) { mutableStateOf(draft.title) }
    var editedDescription by remember(draft) { mutableStateOf(draft.description) }
    var playAlarmSound by remember(draft) { mutableStateOf(draft.playAlarmSound) }

    val previewDate = remember(draft.year, draft.month, draft.dayOfMonth) {
        val cal = java.util.Calendar.getInstance().apply {
            set(draft.year, draft.month, draft.dayOfMonth, draft.hour, draft.minute, 0)
        }
        DateFormatters.formatDate(cal.timeInMillis)
    }
    val previewTime = remember(draft.hour, draft.minute) {
        String.format(java.util.Locale.US, "%02d:%02d", draft.hour, draft.minute)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 540.dp)
            .verticalScroll(rememberScrollState())
            .testTag("voice_review_screen"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Revisa el texto antes de guardar",
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF161A2E),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )

            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.White,
                shadowElevation = 6.dp,
                border = BorderStroke(1.dp, Color(0xFFE7ECF7)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = editedTitle,
                        onValueChange = { editedTitle = it },
                        label = { Text("Título del recordatorio") },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("voice_review_title_input")
                    )

                    OutlinedTextField(
                        value = editedDescription,
                        onValueChange = { editedDescription = it },
                        label = { Text("Descripción (opcional)") },
                        maxLines = 3,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("voice_review_desc_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFFF4F6FF),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = "Fecha: $previewDate",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF2F3652),
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFFF4F6FF),
                            modifier = Modifier.weight(0.75f)
                        ) {
                            Text(
                                text = "Hora: $previewTime",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF2F3652),
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    if (draft.rawTranscript.isNotBlank()) {
                        Text(
                            text = "Transcripción detectada: \"${draft.rawTranscript}\"",
                            fontSize = 12.sp,
                            color = Color(0xFF667091)
                        )
                    }

                    if (draft.transcriptAlternatives.isNotEmpty()) {
                        Text(
                            text = "Otras interpretaciones del micrófono:",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF566089)
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            draft.transcriptAlternatives.take(3).forEach { alt ->
                                FilterChip(
                                    selected = false,
                                    onClick = { onReinterpretAlternative(alt) },
                                    label = { Text(alt, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = Color(0xFFF4F6FF),
                                        labelColor = Color(0xFF2F3652)
                                    )
                                )
                            }
                        }
                    }

                    Surface(
                        onClick = { playAlarmSound = !playAlarmSound },
                        shape = RoundedCornerShape(12.dp),
                        color = if (playAlarmSound) Color(0xFFEDE7F6) else Color(0xFFF4F6FF),
                        border = BorderStroke(
                            1.dp,
                            if (playAlarmSound) Color(0xFF5B63F6) else Color(0xFFE1E6FA)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("voice_review_alarm_sound_card")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (playAlarmSound) Icons.Default.AlarmOn else Icons.Default.NotificationsNone,
                                    contentDescription = null,
                                    tint = if (playAlarmSound) Color(0xFF5B63F6) else Color(0xFF667091),
                                    modifier = Modifier.size(18.dp)
                                )
                                Column {
                                    Text(
                                        text = "Sonido de alarma",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(0xFF161A2E)
                                    )
                                    Text(
                                        text = if (playAlarmSound) "Sonará alarma al notificar" else "Solo notificación normal",
                                        fontSize = 11.sp,
                                        color = Color(0xFF667091)
                                    )
                                }
                            }
                            Switch(
                                checked = playAlarmSound,
                                onCheckedChange = { playAlarmSound = it },
                                modifier = Modifier.testTag("voice_review_alarm_sound_switch")
                            )
                        }
                    }

                    if (!warningMessage.isNullOrBlank()) {
                        Text(
                            text = warningMessage,
                            fontSize = 11.sp,
                            color = Color(0xFF8C6D1F)
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Button(
                onClick = { onConfirmSave(editedTitle, editedDescription, playAlarmSound) },
                enabled = editedTitle.isNotBlank(),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF5B63F6),
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp)
                    .testTag("voice_review_confirm_button")
            ) {
                Icon(imageVector = Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Confirmar y guardar", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Grabar de nuevo", color = Color(0xFF5B63F6))
                }
                TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Cancelar", color = Color(0xFF667091))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceConfirmedReminderContent(
    reminder: Reminder,
    draft: VoiceReminderDraft,
    warningMessage: String?,
    onDone: () -> Unit,
    onEdit: () -> Unit,
    onInlineTextSave: (title: String, description: String) -> Unit,
    onToggleAlarmSound: (Boolean) -> Unit,
    onPickAlternative: (String) -> Unit,
    onRecordAnother: () -> Unit,
    onUndo: () -> Unit
) {
    var badgeAppeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { badgeAppeared = true }
    val badgeScale by animateFloatAsState(
        targetValue = if (badgeAppeared) 1f else 0.7f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "confirm_badge_scale"
    )

    var isInlineEditing by remember(reminder.id) { mutableStateOf(false) }
    var inlineTitle by remember(reminder.id, reminder.title) { mutableStateOf(reminder.title) }
    var inlineDesc by remember(reminder.id, reminder.description) { mutableStateOf(reminder.description) }

    val dayStart = remember(reminder.dateTimeMillis) {
        DateFormatters.getDayStartMillis(reminder.dateTimeMillis)
    }
    val dateHeadline = remember(dayStart) {
        formatDayGroupTitle(dayStart)
    }
    val fullDate = remember(reminder.dateTimeMillis) {
        DateFormatters.formatDate(reminder.dateTimeMillis)
    }
    val timeText = remember(reminder.dateTimeMillis) {
        DateFormatters.formatTime(reminder.dateTimeMillis)
    }
    val recurrenceLabel = remember(reminder) {
        formatRecurrenceDescriptor(reminder).ifBlank { "Una sola vez" }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 540.dp)
            .verticalScroll(rememberScrollState())
            .testTag("voice_confirmation_screen"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
        ) {
            // Minimalist glowing check emblem
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(72.dp)
                    .scale(badgeScale)
                    .background(
                        brush = Brush.linearGradient(
                            colors = listOf(Color(0xFF5B63F6), Color(0xFF7EA6FF))
                        ),
                        shape = CircleShape
                    )
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = "Recordatorio confirmado",
                    tint = Color.White,
                    modifier = Modifier.size(34.dp)
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "¡Listo! Ya quedó programado",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF161A2E),
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Se guardó automáticamente y recibirás la notificación a tiempo.",
                fontSize = 13.sp,
                color = Color(0xFF667091),
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(22.dp))

            // Main Details Card
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.White,
                shadowElevation = 6.dp,
                border = BorderStroke(1.dp, Color(0xFFE7ECF7)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Reminder Text / Title + Description (with instant 1-tap inline fix)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (reminder.type == "TASK") "TAREA PROGRAMADA" else "RECORDATORIO",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.3.sp,
                                color = Color(0xFF5B63F6)
                            )
                            if (!isInlineEditing) {
                                TextButton(
                                    onClick = {
                                        inlineTitle = reminder.title
                                        inlineDesc = reminder.description
                                        isInlineEditing = true
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.testTag("voice_confirm_inline_fix_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = "Corregir texto",
                                        tint = Color(0xFF5B63F6),
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Corregir texto",
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(0xFF5B63F6)
                                    )
                                }
                            }
                        }

                        if (isInlineEditing) {
                            OutlinedTextField(
                                value = inlineTitle,
                                onValueChange = { inlineTitle = it },
                                label = { Text("Título") },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("voice_confirm_inline_title_input")
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedTextField(
                                value = inlineDesc,
                                onValueChange = { inlineDesc = it },
                                label = { Text("Descripción (opcional)") },
                                maxLines = 3,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("voice_confirm_inline_desc_input")
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(onClick = { isInlineEditing = false }) {
                                    Text("Cancelar", color = Color(0xFF667091), fontSize = 12.5.sp)
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Button(
                                    onClick = {
                                        onInlineTextSave(inlineTitle, inlineDesc)
                                        isInlineEditing = false
                                    },
                                    enabled = inlineTitle.isNotBlank(),
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFF5B63F6),
                                        contentColor = Color.White
                                    ),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("voice_confirm_inline_save_button")
                                ) {
                                    Text("Guardar", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        } else {
                            Text(
                                text = reminder.title,
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF161A2E),
                                lineHeight = 27.sp
                            )
                            if (reminder.description.isNotBlank()) {
                                Text(
                                    text = reminder.description,
                                    fontSize = 14.sp,
                                    color = Color(0xFF555E7E),
                                    lineHeight = 20.sp
                                )
                            }
                        }
                    }

                    // Date & Time prominent tiles
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color(0xFFF4F6FF),
                            border = BorderStroke(1.dp, Color(0xFFE1E6FA)),
                            modifier = Modifier.weight(1.15f)
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CalendarToday,
                                    contentDescription = "Fecha",
                                    tint = Color(0xFF5B63F6),
                                    modifier = Modifier.size(18.dp)
                                )
                                Column {
                                    Text(
                                        text = "FECHA",
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.sp,
                                        color = Color(0xFF6B7599)
                                    )
                                    Text(
                                        text = dateHeadline,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF161A2E)
                                    )
                                    Text(
                                        text = fullDate,
                                        fontSize = 11.5.sp,
                                        color = Color(0xFF6B7599)
                                    )
                                }
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color(0xFFF4F6FF),
                            border = BorderStroke(1.dp, Color(0xFFE1E6FA)),
                            modifier = Modifier.weight(0.85f)
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Schedule,
                                    contentDescription = "Hora",
                                    tint = Color(0xFF5B63F6),
                                    modifier = Modifier.size(18.dp)
                                )
                                Column {
                                    Text(
                                        text = "HORA",
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.sp,
                                        color = Color(0xFF6B7599)
                                    )
                                    Text(
                                        text = timeText,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF161A2E)
                                    )
                                    Text(
                                        text = "Exacta",
                                        fontSize = 11.5.sp,
                                        color = Color(0xFF6B7599)
                                    )
                                }
                            }
                        }
                    }

                    // Recurrence, Holidays & Original Audio Details
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFFFAFBFD),
                        border = BorderStroke(1.dp, Color(0xFFEDF0F8)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            DetailMetaRow(
                                icon = Icons.Default.EventRepeat,
                                label = "Frecuencia",
                                value = recurrenceLabel
                            )
                            DetailMetaRow(
                                icon = Icons.Default.AutoAwesome,
                                label = "Festivos Colombia",
                                value = if (reminder.includeOnHolidays) {
                                    "Incluir días festivos"
                                } else {
                                    "Omitir días festivos"
                                }
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = if (reminder.playAlarmSound) Icons.Default.AlarmOn else Icons.Default.NotificationsNone,
                                        contentDescription = null,
                                        tint = if (reminder.playAlarmSound) Color(0xFF5B63F6) else Color(0xFF6C769B),
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Column {
                                        Text(
                                            text = "Sonido de alarma",
                                            fontSize = 11.sp,
                                            color = Color(0xFF7B85A6),
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = if (reminder.playAlarmSound) {
                                                "Activado al notificar"
                                            } else {
                                                "Desactivado (solo notificación)"
                                            },
                                            fontSize = 13.5.sp,
                                            color = Color(0xFF1F253D),
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                                Switch(
                                    checked = reminder.playAlarmSound,
                                    onCheckedChange = onToggleAlarmSound,
                                    modifier = Modifier.testTag("voice_confirm_alarm_sound_switch")
                                )
                            }
                            if (draft.rawTranscript.isNotBlank()) {
                                DetailMetaRow(
                                    icon = Icons.Default.Mic,
                                    label = "Audio dictado",
                                    value = "\"${draft.rawTranscript}\""
                                )
                            }
                            if (draft.transcriptAlternatives.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "¿Quisiste decir otra opción?",
                                        fontSize = 11.sp,
                                        color = Color(0xFF7B85A6),
                                        fontWeight = FontWeight.Medium
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        draft.transcriptAlternatives.take(2).forEach { alt ->
                                            FilterChip(
                                                selected = false,
                                                onClick = { onPickAlternative(alt) },
                                                label = {
                                                    Text(
                                                        text = alt,
                                                        fontSize = 11.5.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                },
                                                colors = FilterChipDefaults.filterChipColors(
                                                    containerColor = Color(0xFFF4F6FF),
                                                    labelColor = Color(0xFF2F3652)
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (!warningMessage.isNullOrBlank()) {
                        Text(
                            text = warningMessage,
                            fontSize = 11.sp,
                            color = Color(0xFF8C6D1F),
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                }
            }
        }

        // Confirmation Bottom Actions
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 20.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Button(
                onClick = onDone,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF5B63F6),
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp)
                    .testTag("voice_confirm_done_button")
            ) {
                Text(
                    text = "Listo",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onEdit,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("voice_confirm_edit_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = null,
                        tint = Color(0xFF495273),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("Editar", color = Color(0xFF495273), fontSize = 13.5.sp)
                }

                TextButton(
                    onClick = onRecordAnother,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("voice_confirm_retry_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = null,
                        tint = Color(0xFF5B63F6),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("Nuevo audio", color = Color(0xFF5B63F6), fontSize = 13.5.sp)
                }

                TextButton(
                    onClick = onUndo,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("voice_confirm_undo_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Undo,
                        contentDescription = null,
                        tint = Color(0xFFC62828),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("Deshacer", color = Color(0xFFC62828), fontSize = 13.5.sp)
                }
            }
        }
    }
}

@Composable
private fun DetailMetaRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color(0xFF6C769B),
            modifier = Modifier
                .padding(top = 2.dp)
                .size(16.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                fontSize = 11.sp,
                color = Color(0xFF7B85A6),
                fontWeight = FontWeight.Medium
            )
            Text(
                text = value,
                fontSize = 13.5.sp,
                color = Color(0xFF1F253D),
                fontWeight = FontWeight.Medium
            )
        }
    }
}
