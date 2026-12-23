package com.example.ui

import com.example.ui.theme.MyApplicationTheme

import android.Manifest
import android.app.Activity
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.model.Reminder
import com.example.data.model.afterDays
import com.example.data.model.monthlyPosition
import com.example.data.model.weekInterval
import com.example.util.ColombiaHolidays
import com.example.util.DateFormatters
import com.example.util.ImageAttachmentHelper
import com.example.voice.VoiceRecognitionState
import com.example.voice.VoiceReminderDraft
import com.example.voice.VoiceSpeechManager
import java.util.Calendar
import java.util.Locale

private val RECURRENCE_OPTIONS = listOf(
    "ONCE" to "Una vez",
    "INTERVAL" to "Cada intervalo",
    "DAILY" to "Diario",
    "WEEKLY" to "Semanal",
    "MONTHLY" to "Mensual",
    "YEARLY" to "Anual",
    "AFTER" to "Periódico"
)

private val ALL_DAYS_SET = setOf(2, 3, 4, 5, 6, 7, 1)
private val WEEKDAYS_SET = setOf(2, 3, 4, 5, 6)
private val WEEKEND_SET = setOf(7, 1)

private val WEEK_DAYS_SYMBOLS = listOf(
    2 to "L",
    3 to "M",
    4 to "M",
    5 to "J",
    6 to "V",
    7 to "S",
    1 to "D"
)

private val DAY_NAMES_MAP = mapOf(
    1 to "Domingo",
    2 to "Lunes",
    3 to "Martes",
    4 to "Miércoles",
    5 to "Jueves",
    6 to "Viernes",
    7 to "Sábado"
)

private val REMINDER_TYPES = listOf(
    "REMINDER" to "Recordatorio",
    "TASK" to "Tarea"
)

private val WEEKLY_DAY_COMPARATOR = compareBy<Int> { if (it == 1) 7 else it - 1 }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddEditReminderScreen(
    reminder: Reminder?,
    defaultCategory: String = "General",
    defaultType: String = "REMINDER",
    defaultDay: Long? = null,
    startWithVoice: Boolean = false,
    onDismiss: () -> Unit,
    onDelete: (Reminder) -> Unit,
    onSave: (
        title: String,
        desc: String,
        timestamp: Long,
        category: String,
        recurrenceType: String,
        recurrenceDaysOfWeek: String,
        recurrenceDayOfMonth: Int,
        recurrenceTimes: String,
        type: String,
        includeOnHolidays: Boolean,
        imageUris: String,
        playAlarmSound: Boolean
    ) -> Unit
) = MyApplicationTheme(darkTheme = false) {
    // The editor uses fixed light surfaces, including when Android switches to night mode.
    val voiceViewModel: VoiceReminderViewModel = viewModel()
    val aiUiState by voiceViewModel.aiUiState.collectAsStateWithLifecycle()
    val handleDismiss: () -> Unit = remember(onDismiss, voiceViewModel) {
        {
            voiceViewModel.reset()
            onDismiss()
        }
    }
    BackHandler { handleDismiss() }
    val context = LocalContext.current

    var title by remember { mutableStateOf(reminder?.title ?: "") }
    var description by remember { mutableStateOf(reminder?.description ?: "") }
    val selectedCategory = remember(reminder) { reminder?.category ?: defaultCategory }
    var encodedImages by rememberSaveable(reminder?.id) {
        mutableStateOf(reminder?.imageUris ?: "")
    }
    val imagePaths = remember(encodedImages) {
        ImageAttachmentHelper.parseImagePaths(encodedImages)
    }

    val initialCal = remember(reminder) {
        Calendar.getInstance().apply {
            if (reminder != null) {
                timeInMillis = reminder.dateTimeMillis
            } else {
                if (defaultDay!=null) {timeInMillis=defaultDay; set(Calendar.HOUR_OF_DAY,9)} else add(Calendar.MINUTE, 10)
            }
        }
    }

    var selectedYear by remember { mutableStateOf(initialCal.get(Calendar.YEAR)) }
    var selectedMonth by remember { mutableStateOf(initialCal.get(Calendar.MONTH)) }
    var selectedDay by remember { mutableStateOf(initialCal.get(Calendar.DAY_OF_MONTH)) }
    var selectedHour by remember { mutableStateOf(initialCal.get(Calendar.HOUR_OF_DAY)) }
    var selectedMinute by remember { mutableStateOf(initialCal.get(Calendar.MINUTE)) }

    var recurrenceTimesList by remember {
        mutableStateOf(
            if (reminder != null && reminder.recurrenceTimes.isNotBlank()) {
                reminder.recurrenceTimes.split(",").map { it.trim().substringAfterLast("-") }.filter { it.contains(":") }.distinct().sorted()
            } else {
                listOf(
                    String.format(
                        Locale.getDefault(),
                        "%02d:%02d",
                        initialCal.get(Calendar.HOUR_OF_DAY),
                        initialCal.get(Calendar.MINUTE)
                    )
                )
            }
        )
    }

    val savedDays = reminder?.recurrenceDaysOfWeek.orEmpty()
    val position = monthlyPosition(savedDays)
    val interval = com.example.data.model.intervalMinutes(savedDays)?.takeIf { reminder?.recurrenceType == "DAILY" }
    val savedWindow = com.example.data.model.intervalWindow(savedDays)
    var limitHours by remember { mutableStateOf(savedWindow != null) }
    var windowStart by remember { mutableStateOf(savedWindow?.first ?: "08:00") }
    var windowEnd by remember { mutableStateOf(savedWindow?.second ?: "23:00") }
    var hoursUnit by remember { mutableStateOf((interval ?: 60) % 60 == 0) }
    var frequency by remember { mutableIntStateOf(if (hoursUnit) (interval ?: 60) / 60 else interval ?: 1) }
    var dayStep by remember { mutableIntStateOf(com.example.data.model.dayStride(savedDays)) }
    var monthStep by remember { mutableIntStateOf(com.example.data.model.monthStride(savedDays)) }
    var weeks by remember { mutableIntStateOf(weekInterval(savedDays)) }
    var delayDays by remember { mutableIntStateOf(reminder?.afterDays?.takeIf { it > 0 } ?: 7) }
    var byWeekday by remember { mutableStateOf(position != null) }
    var monthDay by remember { mutableIntStateOf(reminder?.recurrenceDayOfMonth?.takeIf { it > 0 } ?: selectedDay) }
    var ordinal by remember { mutableIntStateOf(position?.first ?: (selectedDay - 1) / 7 + 1) }
    var weekday by remember { mutableIntStateOf(position?.second ?: initialCal.get(Calendar.DAY_OF_WEEK)) }
    var selectedRecurrenceType by remember { mutableStateOf(
        if (reminder?.recurrenceType == "MONTHLY" && savedDays == "m12") "YEARLY"
        else if (interval != null) "INTERVAL" else if ((reminder?.afterDays ?: 0) > 0) "AFTER" else reminder?.recurrenceType ?: "ONCE"
    ) }
    var selectedType by remember { mutableStateOf(reminder?.type ?: defaultType) }
    var includeOnHolidays by remember { mutableStateOf(reminder?.includeOnHolidays ?: true) }
    var playAlarmSound by remember { mutableStateOf(reminder?.playAlarmSound ?: false) }
    var showHolidaysDialog by remember { mutableStateOf(false) }

    val initialDayOfWeek = remember { initialCal.get(Calendar.DAY_OF_WEEK) }

    var selectedWeeklyDays by remember {
        mutableStateOf(
            if (reminder?.recurrenceType == "WEEKLY" && reminder.recurrenceDaysOfWeek.isNotBlank()) {
                reminder.recurrenceDaysOfWeek.split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()
            } else {
                setOf(initialDayOfWeek)
            }
        )
    }

    var weeklyDayTimesMap by remember {
        mutableStateOf(
            run {
                val initialMap = mutableMapOf<Int, List<String>>()
                val hasDaySpecific = reminder != null &&
                    reminder.recurrenceTimes.isNotBlank() &&
                    reminder.recurrenceTimes.split(",").any { it.contains("-") }

                val activeDays = if (reminder?.recurrenceType == "WEEKLY" && reminder.recurrenceDaysOfWeek.isNotBlank()) {
                    reminder.recurrenceDaysOfWeek.split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()
                } else {
                    setOf(initialDayOfWeek)
                }

                if (hasDaySpecific) {
                    reminder!!.recurrenceTimes.split(",").map { it.trim() }.forEach { bit ->
                        if (bit.contains("-")) {
                            val parts = bit.split("-")
                            if (parts.size == 2) {
                                val dayNum = parts[0].toIntOrNull()
                                val timeStr = parts[1]
                                if (dayNum != null && timeStr.contains(":")) {
                                    val existing = initialMap[dayNum] ?: emptyList()
                                    initialMap[dayNum] = (existing + timeStr).sorted()
                                }
                            }
                        }
                    }
                } else {
                    val simpleTimes = if (reminder != null && reminder.recurrenceTimes.isNotBlank()) {
                        reminder.recurrenceTimes.split(",").map { it.trim() }.filter { it.contains(":") }
                    } else {
                        listOf(
                            String.format(
                                Locale.getDefault(),
                                "%02d:%02d",
                                initialCal.get(Calendar.HOUR_OF_DAY),
                                initialCal.get(Calendar.MINUTE)
                            )
                        )
                    }
                    for (day in activeDays) {
                        initialMap[day] = simpleTimes
                    }
                }
                initialMap.toMap()
            }
        )
    }

    val initialHasDifferentWeeklyTimes = remember(reminder) {
        if (reminder == null || reminder.recurrenceType != "WEEKLY") false
        else {
            val activeDays = if (reminder.recurrenceDaysOfWeek.isNotBlank()) {
                reminder.recurrenceDaysOfWeek.split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()
            } else {
                setOf(initialDayOfWeek)
            }
            if (activeDays.size <= 1) false
            else {
                val firstList = weeklyDayTimesMap[activeDays.first()] ?: emptyList()
                activeDays.any { (weeklyDayTimesMap[it] ?: emptyList()) != firstList }
            }
        }
    }

    var sameTimeForAllWeeklyDays by remember { mutableStateOf(!initialHasDifferentWeeklyTimes) }

    var weeklyCommonTimesList by remember {
        mutableStateOf(
            run {
                val activeDays = if (reminder?.recurrenceType == "WEEKLY" && reminder.recurrenceDaysOfWeek.isNotBlank()) {
                    reminder.recurrenceDaysOfWeek.split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()
                } else {
                    setOf(initialDayOfWeek)
                }
                val firstDay = activeDays.firstOrNull() ?: initialDayOfWeek
                val firstDayTimes = weeklyDayTimesMap[firstDay]
                if (!firstDayTimes.isNullOrEmpty()) {
                    firstDayTimes
                } else {
                    listOf(String.format(Locale.getDefault(), "%02d:%02d", selectedHour, selectedMinute))
                }
            }
        )
    }

    val updateCommonWeeklyTimes: (List<String>) -> Unit = remember {
        { newTimes ->
            val cleanTimes = if (newTimes.isEmpty()) {
                listOf(String.format(Locale.getDefault(), "%02d:%02d", selectedHour, selectedMinute))
            } else {
                newTimes
            }
            weeklyCommonTimesList = cleanTimes
            val newMap = weeklyDayTimesMap.toMutableMap()
            selectedWeeklyDays.forEach { d ->
                newMap[d] = cleanTimes
            }
            weeklyDayTimesMap = newMap
            val firstTime = cleanTimes.firstOrNull()
            if (firstTime != null && firstTime.contains(":")) {
                val parts = firstTime.split(":")
                selectedHour = parts.getOrNull(0)?.toIntOrNull() ?: selectedHour
                selectedMinute = parts.getOrNull(1)?.toIntOrNull() ?: selectedMinute
            }
        }
    }

    val toggleWeeklyDay: (Int) -> Unit = remember {
        { dayVal ->
            val isDaySelected = selectedWeeklyDays.contains(dayVal)
            if (isDaySelected) {
                if (selectedWeeklyDays.size > 1) {
                    selectedWeeklyDays = selectedWeeklyDays - dayVal
                }
            } else {
                val newSet = selectedWeeklyDays + dayVal
                selectedWeeklyDays = newSet
                val newMap = weeklyDayTimesMap.toMutableMap()
                if (sameTimeForAllWeeklyDays) {
                    newMap[dayVal] = weeklyCommonTimesList
                } else if (!newMap.containsKey(dayVal)) {
                    val defaultTime = String.format(Locale.getDefault(), "%02d:%02d", selectedHour, selectedMinute)
                    newMap[dayVal] = listOf(defaultTime)
                }
                weeklyDayTimesMap = newMap
            }
        }
    }

    val applyWeeklyDaysPreset: (Set<Int>) -> Unit = remember {
        { targetSet ->
            if (targetSet.isNotEmpty()) {
                selectedWeeklyDays = targetSet
                val newMap = weeklyDayTimesMap.toMutableMap()
                if (sameTimeForAllWeeklyDays) {
                    targetSet.forEach { d -> newMap[d] = weeklyCommonTimesList }
                } else {
                    targetSet.forEach { d ->
                        if (!newMap.containsKey(d)) {
                            val defaultTime = String.format(Locale.getDefault(), "%02d:%02d", selectedHour, selectedMinute)
                            newMap[d] = listOf(defaultTime)
                        }
                    }
                }
                weeklyDayTimesMap = newMap
            }
        }
    }

    val formattedDateText = remember(selectedYear, selectedMonth, selectedDay) {
        DateFormatters.formatDateFromYmd(selectedYear, selectedMonth, selectedDay)
    }

    val formattedTimeText = remember(selectedHour, selectedMinute) {
        String.format(Locale.getDefault(), "%02d:%02d", selectedHour, selectedMinute)
    }

    val canSave by remember { derivedStateOf { title.isNotBlank() } }

    var voiceState by remember { mutableStateOf<VoiceRecognitionState>(VoiceRecognitionState.Idle) }
    var lastVoiceDraft by remember { mutableStateOf<VoiceReminderDraft?>(null) }

    val applyVoiceDraft: (VoiceReminderDraft) -> Unit = remember {
        { draft ->
            lastVoiceDraft = draft
            if (draft.title.isNotBlank()) {
                title = draft.title
            }
            description = draft.description
            selectedYear = draft.year
            selectedMonth = draft.month
            selectedDay = draft.dayOfMonth
            selectedHour = draft.hour
            selectedMinute = draft.minute
            weeks = 1
            dayStep = 1
            monthStep = 1
            byWeekday = false
            monthDay = draft.dayOfMonth
            selectedRecurrenceType = draft.recurrenceType
            selectedType = draft.type
            includeOnHolidays = draft.includeOnHolidays
            playAlarmSound = draft.playAlarmSound

            when (draft.recurrenceType) {
                "DAILY" -> {
                    recurrenceTimesList = draft.dailyTimes
                }
                "WEEKLY" -> {
                    selectedWeeklyDays = draft.weeklyDays
                    if (draft.weeklyDayTimes.isNotEmpty()) {
                        val distinctSchedules = draft.weeklyDays.map { d ->
                            draft.weeklyDayTimes[d] ?: draft.dailyTimes
                        }.distinct()
                        val hasDifferentPerDay = distinctSchedules.size > 1
                        sameTimeForAllWeeklyDays = !hasDifferentPerDay
                        val updatedMap = weeklyDayTimesMap.toMutableMap()
                        draft.weeklyDays.forEach { d ->
                            updatedMap[d] = draft.weeklyDayTimes[d] ?: draft.dailyTimes
                        }
                        weeklyDayTimesMap = updatedMap
                        if (!hasDifferentPerDay) {
                            weeklyCommonTimesList = distinctSchedules.firstOrNull() ?: draft.dailyTimes
                        }
                    } else {
                        sameTimeForAllWeeklyDays = true
                        weeklyCommonTimesList = draft.dailyTimes
                        val updatedMap = weeklyDayTimesMap.toMutableMap()
                        draft.weeklyDays.forEach { d ->
                            updatedMap[d] = draft.dailyTimes
                        }
                        weeklyDayTimesMap = updatedMap
                    }
                }
            }
        }
    }

    LaunchedEffect(aiUiState) {
        val currentAi = aiUiState
        if (currentAi is VoiceAiUiState.Success) {
            applyVoiceDraft(currentAi.draft)
        }
    }

    val speechManager = remember(context, voiceViewModel) {
        VoiceSpeechManager(context) { newState ->
            voiceState = newState
            if (newState is VoiceRecognitionState.Success) {
                voiceViewModel.interpretTranscript(
                    transcript = newState.transcript,
                    alternatives = newState.alternatives,
                    confidenceScores = newState.confidenceScores
                )
            }
        }
    }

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
                voiceState = VoiceRecognitionState.Error("No se detectó voz en el diálogo de Google.")
            }
        } else {
            voiceState = VoiceRecognitionState.Idle
        }
    }

    val launchSystemVoiceDialog: () -> Unit = remember(context) {
        {
            try {
                speechManager.cancel()
                val localeTag = com.example.voice.VoicePreferences.resolveLocaleTag(context)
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
            val engineMode = com.example.voice.VoicePreferences.getEngineMode(context)
            val localeTag = com.example.voice.VoicePreferences.resolveLocaleTag(context)
            if (engineMode != com.example.voice.VoiceEngineMode.SYSTEM_DIALOG &&
                speechManager.isDirectRecognizerAvailable()
            ) {
                speechManager.startListening(
                    localeTag = localeTag,
                    engineMode = engineMode
                )
            } else {
                launchSystemVoiceDialog()
            }
        } else {
            voiceState = VoiceRecognitionState.Error(
                "Se necesita permiso de micrófono para dictar recordatorios por voz."
            )
        }
    }

    val startVoiceCapture: () -> Unit = remember(context, speechManager) {
        {
            val hasAudioPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            if (hasAudioPermission) {
                val engineMode = com.example.voice.VoicePreferences.getEngineMode(context)
                val localeTag = com.example.voice.VoicePreferences.resolveLocaleTag(context)
                if (engineMode != com.example.voice.VoiceEngineMode.SYSTEM_DIALOG &&
                    speechManager.isDirectRecognizerAvailable()
                ) {
                    speechManager.startListening(
                        localeTag = localeTag,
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

    LaunchedEffect(startWithVoice) {
        if (startWithVoice && reminder == null) {
            startVoiceCapture()
        }
    }

    var showDeleteConfirmation by remember(reminder?.id) { mutableStateOf(false) }
    if (showDeleteConfirmation && reminder != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmation = false },
            title = {
                Text(
                    text = "¿Eliminar recordatorio?",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = SpaceInk
                )
            },
            text = {
                Text(
                    text = "Esta acción no se puede deshacer. ¿Estás seguro de que quieres eliminar el recordatorio \"${reminder.title}\"?",
                    fontSize = 14.sp,
                    color = SpaceSlate
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirmation = false
                        onDelete(reminder)
                        handleDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFE53935),
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Eliminar", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmation = false }) {
                    Text("Cancelar", color = SpaceBlue, fontWeight = FontWeight.SemiBold)
                }
            },
            containerColor = SpaceCanvas,
            shape = RoundedCornerShape(20.dp)
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (reminder != null) "Editar Recordatorio" else "Nuevo Recordatorio",
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp,
                        color = SpaceInk
                    )
                },
                navigationIcon = {
                    IconButton(onClick = handleDismiss) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Volver",
                            tint = SpaceBlue
                        )
                    }
                },
                actions = {
                    if (reminder != null) {
                        IconButton(
                            onClick = { showDeleteConfirmation = true },
                            modifier = Modifier.testTag("delete_reminder_${reminder.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Eliminar recordatorio",
                                tint = Color(0xFFE53935)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = SpaceCanvas
                )
            )
        },
        containerColor = SpaceCanvas
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(modifier = Modifier.height(4.dp))

            VoiceReminderBanner(
                voiceState = voiceState,
                aiUiState = aiUiState,
                lastDraft = lastVoiceDraft,
                onStartVoiceClick = {
                    voiceViewModel.reset()
                    startVoiceCapture()
                },
                onStopVoiceClick = { speechManager.stopListening() },
                onCancelVoiceClick = {
                    speechManager.cancel()
                    voiceViewModel.reset()
                },
                onFallbackSystemVoiceClick = {
                    voiceViewModel.reset()
                    launchSystemVoiceDialog()
                }
            )

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("¿De qué trata?") },
                placeholder = { Text("Ej: Tomar medicina, Completar reporte") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("reminder_title_input"),
                shape = RoundedCornerShape(12.dp),
                singleLine = true
            )

            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("Descripción (opcional)") },
                placeholder = { Text("Ej: Tomar con agua después de la cena") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("reminder_desc_input"),
                shape = RoundedCornerShape(12.dp),
                maxLines = 3
            )

            ImageAttachmentPickerSection(
                imagePaths = imagePaths,
                onImagesAdded = { added ->
                    encodedImages = ImageAttachmentHelper.encodeImagePaths(imagePaths + added)
                },
                onRemoveImage = { removed ->
                    encodedImages = ImageAttachmentHelper.encodeImagePaths(imagePaths - removed)
                }
            )

            ReminderRecurrenceSection(
                context = context,
                selectedRecurrenceType = selectedRecurrenceType,
                singleOccurrence = reminder?.cloudId?.startsWith("occ_") == true,
                onRecurrenceTypeChange = { selectedRecurrenceType = it },
                ruleControls = {
                    when (selectedRecurrenceType) {
                        "DAILY" -> RuleChoice("Cada", dayStep, 365, { if (it == 1) "1 día" else "$it días" }) { dayStep = it }
                        "WEEKLY" -> {
                            RuleChoice("Cada", weeks, 52, { if (it == 1) "1 semana" else "$it semanas" }) { weeks = it }
                            TextButton(onClick = {
                                DatePickerDialog(context, { _, y, m, d ->
                                    selectedYear = y
                                    selectedMonth = m
                                    selectedDay = d
                                }, selectedYear, selectedMonth, selectedDay).show()
                            }) { Text("Desde $formattedDateText") }
                        }
                        "INTERVAL" -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(!hoursUnit, { hoursUnit = false }, { Text("Minutos") })
                                FilterChip(hoursUnit, { hoursUnit = true; frequency = frequency.coerceAtMost(24) }, { Text("Horas") })
                            }
                            RuleChoice("Repetir cada", frequency, if (hoursUnit) 24 else 120,
                                { if (hoursUnit) "$it h" else "$it min" }) { frequency = it }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Switch(checked = limitHours, onCheckedChange = { limitHours = it })
                                Text("Limitar horario", modifier = Modifier.padding(start = 8.dp))
                            }
                            if (limitHours) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    WindowTime("Desde", windowStart) { windowStart = it }
                                    WindowTime("Hasta", windowEnd) { windowEnd = it }
                                }
                                Text(when {
                                    windowStart == windowEnd -> "Elige dos horas distintas."
                                    windowStart > windowEnd -> "La franja termina al día siguiente."
                                    else -> "Cada día, los avisos comienzan a las $windowStart."
                                }, fontSize = 12.sp)
                            } else Text("Desde el primer aviso, incluso de noche.")
                        }
                        "AFTER" -> RuleChoice("Después de completar", delayDays, 365,
                            { if (it == 1) "1 día" else "$it días" }) { delayDays = it }
                        "YEARLY" -> Text("Cada año en la fecha de inicio. El 29 de febrero se usa el 28 en años no bisiestos.", fontSize = 12.sp)
                        "MONTHLY" -> {
                            RuleChoice("Cada", monthStep, 12, { if (it == 1) "1 mes" else "$it meses" }) { monthStep = it }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(!byWeekday, { byWeekday = false }, { Text("Día del mes") })
                                FilterChip(byWeekday, { byWeekday = true }, { Text("Día de la semana") })
                            }
                            if (byWeekday) {
                                RuleChoice("Posición", ordinal, 6, { ORDINALS[it - 1] }) { ordinal = it }
                                RuleChoice("Día", weekday, 7, { WEEKDAY_NAMES[it - 1] }) { weekday = it }
                                if (ordinal == 5) Text("Se omiten los meses sin quinto ${WEEKDAY_NAMES[weekday - 1]}.", fontSize = 12.sp)
                            } else RuleChoice("Día de cada mes", monthDay, 31, { it.toString() }) { monthDay = it }
                        }
                    }
                },
                selectedYear = selectedYear,
                selectedMonth = selectedMonth,
                selectedDay = selectedDay,
                selectedHour = selectedHour,
                selectedMinute = selectedMinute,
                formattedDateText = formattedDateText,
                formattedTimeText = formattedTimeText,
                onDateSelected = { y, m, d ->
                    selectedYear = y
                    selectedMonth = m
                    selectedDay = d
                },
                onTimeSelected = { h, m ->
                    selectedHour = h
                    selectedMinute = m
                },
                recurrenceTimesList = recurrenceTimesList,
                onRecurrenceTimesChange = { recurrenceTimesList = it },
                selectedWeeklyDays = selectedWeeklyDays,
                sameTimeForAllWeeklyDays = sameTimeForAllWeeklyDays,
                onSameTimeModeChange = { sameTime ->
                    sameTimeForAllWeeklyDays = sameTime
                    if (sameTime) {
                        updateCommonWeeklyTimes(weeklyCommonTimesList)
                    }
                },
                weeklyCommonTimesList = weeklyCommonTimesList,
                weeklyDayTimesMap = weeklyDayTimesMap,
                onWeeklyDayTimesMapChange = { weeklyDayTimesMap = it },
                onWeeklyCommonTimesDirectChange = { weeklyCommonTimesList = it },
                onUpdateCommonWeeklyTimes = updateCommonWeeklyTimes,
                onToggleWeeklyDay = toggleWeeklyDay,
                onApplyWeeklyDaysPreset = applyWeeklyDaysPreset
            )

            Spacer(modifier = Modifier.height(8.dp))

            ReminderHolidaysSection(
                includeOnHolidays = includeOnHolidays,
                onIncludeOnHolidaysChange = { includeOnHolidays = it },
                selectedYear = selectedYear,
                selectedMonth = selectedMonth,
                selectedDay = selectedDay,
                onOpenHolidaysDialog = { showHolidaysDialog = true }
            )

            if (showHolidaysDialog) {
                ColombiaHolidaysDialog(
                    initialYear = selectedYear,
                    onDismiss = { showHolidaysDialog = false }
                )
            }

            ReminderAlarmSoundSection(
                playAlarmSound = playAlarmSound,
                onPlayAlarmSoundChange = { playAlarmSound = it }
            )

            Spacer(modifier = Modifier.height(6.dp))

            ReminderTypeSelector(
                selectedType = selectedType,
                onTypeSelected = { selectedType = it }
            )

            ReminderActionButtons(
                isEditing = reminder != null,
                canSave = canSave && !(selectedRecurrenceType == "INTERVAL" && limitHours && windowStart == windowEnd),
                onDismiss = handleDismiss,
                onSaveClick = {
                    if (title.isNotBlank()) {
                        val finalHour: Int
                        val finalMin: Int

                        if (selectedRecurrenceType == "WEEKLY") {
                            val firstDay = selectedWeeklyDays.firstOrNull() ?: Calendar.MONDAY
                            val dayTimes = weeklyDayTimesMap[firstDay]?.takeIf { it.isNotEmpty() }
                                ?: (if (sameTimeForAllWeeklyDays && weeklyCommonTimesList.isNotEmpty()) weeklyCommonTimesList else listOf(String.format(Locale.getDefault(), "%02d:%02d", selectedHour, selectedMinute)))
                            val firstTimeStr = dayTimes.firstOrNull() ?: String.format(Locale.getDefault(), "%02d:%02d", selectedHour, selectedMinute)
                            val parts = firstTimeStr.split(":")
                            finalHour = parts.getOrNull(0)?.toIntOrNull() ?: selectedHour
                            finalMin = parts.getOrNull(1)?.toIntOrNull() ?: selectedMinute
                        } else {
                            finalHour = selectedHour
                            finalMin = selectedMinute
                        }

                        val targetCal = Calendar.getInstance().apply {
                            set(Calendar.YEAR, selectedYear)
                            set(Calendar.MONTH, selectedMonth)
                            set(Calendar.DAY_OF_MONTH, selectedDay)
                            set(Calendar.HOUR_OF_DAY, finalHour)
                            set(Calendar.MINUTE, finalMin)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }
                        onSave(
                            title,
                            description,
                            targetCal.timeInMillis,
                            selectedCategory,
                            when (selectedRecurrenceType) { "AFTER" -> "ONCE"; "INTERVAL" -> "DAILY"; "YEARLY" -> "MONTHLY"; else -> selectedRecurrenceType },
                            when (selectedRecurrenceType) {
                                "WEEKLY" -> selectedWeeklyDays.joinToString(",") + if (weeks > 1) ",w$weeks" else ""
                                "YEARLY" -> "m12"
                                "MONTHLY" -> listOfNotNull(if (byWeekday) "nth:$ordinal:$weekday" else null, if (monthStep > 1) "m$monthStep" else null).joinToString(",")
                                "DAILY" -> if (dayStep > 1) "d$dayStep" else ""
                                "INTERVAL" -> "interval:${frequency * (if (hoursUnit) 60 else 1)}" +
                                    if (limitHours) "@$windowStart-$windowEnd" else ""
                                "AFTER" -> "after:$delayDays"
                                else -> ""
                            },
                            when {
                                selectedRecurrenceType == "YEARLY" -> {
                                    val sameDate = selectedYear == initialCal.get(Calendar.YEAR) &&
                                        selectedMonth == initialCal.get(Calendar.MONTH) && selectedDay == initialCal.get(Calendar.DAY_OF_MONTH)
                                    if (sameDate && savedDays == "m12") monthDay else selectedDay
                                }
                                selectedRecurrenceType == "MONTHLY" && !byWeekday -> monthDay
                                else -> 0
                            },
                            if (selectedRecurrenceType == "WEEKLY") {
                                selectedWeeklyDays.flatMap { d ->
                                    val times = weeklyDayTimesMap[d]?.takeIf { it.isNotEmpty() }
                                        ?: (if (sameTimeForAllWeeklyDays && weeklyCommonTimesList.isNotEmpty()) weeklyCommonTimesList else listOf(String.format(Locale.getDefault(), "%02d:%02d", selectedHour, selectedMinute)))
                                    times.map { t -> "$d-$t" }
                                }.joinToString(",")
                            } else if (selectedRecurrenceType in listOf("DAILY", "MONTHLY", "YEARLY")) {
                                recurrenceTimesList.joinToString(",")
                            } else {
                                ""
                            },
                            selectedType,
                            includeOnHolidays,
                            encodedImages,
                            playAlarmSound
                        )
                        voiceViewModel.reset()
                    }
                }
            )
        }
    }
}

internal val ORDINALS = listOf("primer", "segundo", "tercer", "cuarto", "quinto", "último")
internal val WEEKDAY_NAMES = listOf("domingo", "lunes", "martes", "miércoles", "jueves", "viernes", "sábado")

@Composable
private fun WindowTime(label: String, value: String, onChange: (String) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    OutlinedButton(onClick = {
        TimePickerDialog(context, { _, h, m -> onChange(String.format(Locale.US, "%02d:%02d", h, m)) },
            value.take(2).toInt(), value.takeLast(2).toInt(), true).show()
    }) { Text("$label $value") }
}

@Composable
private fun RuleChoice(label: String, value: Int, max: Int, format: (Int) -> String, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 14.sp)
        Box {
            OutlinedButton(onClick = { expanded = true }) {
                Text(format(value))
                Icon(Icons.Default.ArrowDropDown, null)
            }
            DropdownMenu(expanded, { expanded = false }, modifier = Modifier.heightIn(max = 300.dp)) {
                for (i in 1..max) DropdownMenuItem(text = { Text(format(i)) }, onClick = {
                    onSelect(i)
                    expanded = false
                })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReminderRecurrenceSection(
    singleOccurrence: Boolean,
    ruleControls: @Composable () -> Unit,
    context: Context,
    selectedRecurrenceType: String,
    onRecurrenceTypeChange: (String) -> Unit,
    selectedYear: Int,
    selectedMonth: Int,
    selectedDay: Int,
    selectedHour: Int,
    selectedMinute: Int,
    formattedDateText: String,
    formattedTimeText: String,
    onDateSelected: (Int, Int, Int) -> Unit,
    onTimeSelected: (Int, Int) -> Unit,
    recurrenceTimesList: List<String>,
    onRecurrenceTimesChange: (List<String>) -> Unit,
    selectedWeeklyDays: Set<Int>,
    sameTimeForAllWeeklyDays: Boolean,
    onSameTimeModeChange: (Boolean) -> Unit,
    weeklyCommonTimesList: List<String>,
    weeklyDayTimesMap: Map<Int, List<String>>,
    onWeeklyDayTimesMapChange: (Map<Int, List<String>>) -> Unit,
    onWeeklyCommonTimesDirectChange: (List<String>) -> Unit,
    onUpdateCommonWeeklyTimes: (List<String>) -> Unit,
    onToggleWeeklyDay: (Int) -> Unit,
    onApplyWeeklyDaysPreset: (Set<Int>) -> Unit
) {
    Text(
        text = "Repetición:",
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        color = SpaceInk.copy(alpha = 0.6f)
    )

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        RECURRENCE_OPTIONS.take(if (singleOccurrence) 1 else RECURRENCE_OPTIONS.size).forEach { (optionType, label) ->
            val isSelected = selectedRecurrenceType == optionType
            ElevatedFilterChip(
                selected = isSelected,
                onClick = { onRecurrenceTypeChange(optionType) },
                label = { Text(label) },
                colors = FilterChipDefaults.elevatedFilterChipColors(
                    selectedContainerColor = SpaceIce,
                    selectedLabelColor = Color(0xFF153B85),
                    containerColor = SpaceMist,
                    labelColor = SpaceInk
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("recurrence_chip_$optionType")
            )
        }
    }

    ruleControls()
    when (selectedRecurrenceType) {
        "ONCE", "AFTER", "INTERVAL" -> {
            Text(
                text = if (selectedRecurrenceType == "AFTER") "Primer aviso. Los siguientes conservarán esta hora." else if (selectedRecurrenceType == "INTERVAL") "Primer aviso" else "Programar para un momento exacto:",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = SpaceInk.copy(alpha = 0.6f)
            )

            DateTimePickerRow(
                context = context,
                selectedYear = selectedYear,
                selectedMonth = selectedMonth,
                selectedDay = selectedDay,
                selectedHour = selectedHour,
                selectedMinute = selectedMinute,
                formattedDateText = formattedDateText,
                formattedTimeText = formattedTimeText,
                onDateSelected = onDateSelected,
                onTimeSelected = onTimeSelected
            )
        }
        "DAILY", "MONTHLY", "YEARLY" -> {
            Text("Fecha y hora de inicio", fontSize = 12.sp)
            DateTimePickerRow(
                context = context,
                selectedYear = selectedYear,
                selectedMonth = selectedMonth,
                selectedDay = selectedDay,
                selectedHour = selectedHour,
                selectedMinute = selectedMinute,
                formattedDateText = formattedDateText,
                formattedTimeText = formattedTimeText,
                onDateSelected = onDateSelected,
                onTimeSelected = { h, m ->
                    val previous = String.format(Locale.US, "%02d:%02d", selectedHour, selectedMinute)
                    if (recurrenceTimesList == listOf(previous)) {
                        onRecurrenceTimesChange(listOf(String.format(Locale.US, "%02d:%02d", h, m)))
                    }
                    onTimeSelected(h, m)
                }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Horas de aviso:",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = SpaceInk.copy(alpha = 0.6f)
                )

                TextButton(
                    onClick = {
                        TimePickerDialog(
                            context,
                            { _, h, m ->
                                val newTime = String.format(Locale.US, "%02d:%02d", h, m)
                                if (!recurrenceTimesList.contains(newTime)) {
                                    onRecurrenceTimesChange((recurrenceTimesList + newTime).sorted())
                                }
                            },
                            selectedHour,
                            selectedMinute,
                            true
                        ).show()
                    },
                ) {
                    Icon(imageVector = Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Agregar Hora", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
            }

            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (recurrenceTimesList.isEmpty()) {
                    item(key = "no_daily_times") {
                        Text(
                            "Se usará la hora de inicio",
                            color = Color.Gray,
                            fontSize = 13.sp,
                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                        )
                    }
                } else {
                    items(recurrenceTimesList, key = { it }) { timeStr ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = SpaceIce),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AccessTime,
                                    contentDescription = null,
                                    tint = Color(0xFF153B85),
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = timeStr,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF153B85)
                                )
                                if (recurrenceTimesList.isNotEmpty()) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .background(Color(0xFF153B85).copy(alpha = 0.15f), CircleShape)
                                            .clickable {
                                                onRecurrenceTimesChange(recurrenceTimesList - timeStr)
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Eliminar hora",
                                            tint = Color(0xFF153B85),
                                            modifier = Modifier.size(10.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        "WEEKLY" -> {
            Text(
                text = "Días de repetición semanal:",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = SpaceInk.copy(alpha = 0.6f)
            )

            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item(key = "preset_all") {
                    SuggestionChip(
                        onClick = { onApplyWeeklyDaysPreset(ALL_DAYS_SET) },
                        label = { Text("Todos los días", fontSize = 12.sp) },
                        icon = {
                            if (selectedWeeklyDays == ALL_DAYS_SET) {
                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                            }
                        },
                        colors = SuggestionChipDefaults.suggestionChipColors(
                            containerColor = if (selectedWeeklyDays == ALL_DAYS_SET) SpaceIce else SpaceMist,
                            labelColor = if (selectedWeeklyDays == ALL_DAYS_SET) Color(0xFF153B85) else SpaceInk
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("quick_filter_all_days")
                    )
                }
                item(key = "preset_weekdays") {
                    SuggestionChip(
                        onClick = { onApplyWeeklyDaysPreset(WEEKDAYS_SET) },
                        label = { Text("Lunes a Viernes", fontSize = 12.sp) },
                        icon = {
                            if (selectedWeeklyDays == WEEKDAYS_SET) {
                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                            }
                        },
                        colors = SuggestionChipDefaults.suggestionChipColors(
                            containerColor = if (selectedWeeklyDays == WEEKDAYS_SET) SpaceIce else SpaceMist,
                            labelColor = if (selectedWeeklyDays == WEEKDAYS_SET) Color(0xFF153B85) else SpaceInk
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("quick_filter_weekdays")
                    )
                }
                item(key = "preset_weekends") {
                    SuggestionChip(
                        onClick = { onApplyWeeklyDaysPreset(WEEKEND_SET) },
                        label = { Text("Fin de semana", fontSize = 12.sp) },
                        icon = {
                            if (selectedWeeklyDays == WEEKEND_SET) {
                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                            }
                        },
                        colors = SuggestionChipDefaults.suggestionChipColors(
                            containerColor = if (selectedWeeklyDays == WEEKEND_SET) SpaceIce else SpaceMist,
                            labelColor = if (selectedWeeklyDays == WEEKEND_SET) Color(0xFF153B85) else SpaceInk
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("quick_filter_weekends")
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                WEEK_DAYS_SYMBOLS.forEach { (dayVal, nameSymbol) ->
                    val isDaySelected = selectedWeeklyDays.contains(dayVal)
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .background(
                                color = if (isDaySelected) SpaceBlue else SpaceMist,
                                shape = CircleShape
                            )
                            .clickable { onToggleWeeklyDay(dayVal) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = nameSymbol,
                            color = if (isDaySelected) Color.White else SpaceInk,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "Configuración de horario:",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = SpaceInk.copy(alpha = 0.6f)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ElevatedFilterChip(
                    selected = sameTimeForAllWeeklyDays,
                    onClick = { onSameTimeModeChange(true) },
                    label = { Text("Misma hora para todos", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.AccessTime,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    colors = FilterChipDefaults.elevatedFilterChipColors(
                        selectedContainerColor = SpaceIce,
                        selectedLabelColor = Color(0xFF153B85),
                        containerColor = SpaceMist,
                        labelColor = SpaceInk
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f).testTag("weekly_same_time_mode_chip")
                )

                ElevatedFilterChip(
                    selected = !sameTimeForAllWeeklyDays,
                    onClick = { onSameTimeModeChange(false) },
                    label = { Text("Horas por día", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    colors = FilterChipDefaults.elevatedFilterChipColors(
                        selectedContainerColor = SpaceIce,
                        selectedLabelColor = Color(0xFF153B85),
                        containerColor = SpaceMist,
                        labelColor = SpaceInk
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f).testTag("weekly_custom_time_mode_chip")
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            if (sameTimeForAllWeeklyDays) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = SpaceMist),
                    border = BorderStroke(1.dp, Color(0xFF88DFFF))
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Hora de activación general:",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF153B85)
                            )

                            TextButton(
                                onClick = {
                                    TimePickerDialog(
                                        context,
                                        { _, h, m ->
                                            val newTime = String.format(Locale.getDefault(), "%02d:%02d", h, m)
                                            if (!weeklyCommonTimesList.contains(newTime)) {
                                                val updated = (weeklyCommonTimesList + newTime).sorted()
                                                onUpdateCommonWeeklyTimes(updated)
                                            }
                                        },
                                        selectedHour,
                                        selectedMinute,
                                        true
                                    ).show()
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.testTag("weekly_add_common_time_button")
                            ) {
                                Icon(imageVector = Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Agregar otra hora", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        val openPrimaryCommonTimePicker: () -> Unit = {
                            val currentPrimary = weeklyCommonTimesList.firstOrNull()
                                ?: String.format(Locale.getDefault(), "%02d:%02d", selectedHour, selectedMinute)
                            val parts = currentPrimary.split(":")
                            val initH = parts.getOrNull(0)?.toIntOrNull() ?: selectedHour
                            val initM = parts.getOrNull(1)?.toIntOrNull() ?: selectedMinute
                            TimePickerDialog(
                                context,
                                { _, h, m ->
                                    val newTime = String.format(Locale.getDefault(), "%02d:%02d", h, m)
                                    val updated = if (weeklyCommonTimesList.size <= 1) {
                                        listOf(newTime)
                                    } else {
                                        val rest = weeklyCommonTimesList.drop(1)
                                        (listOf(newTime) + rest).distinct().sorted()
                                    }
                                    onUpdateCommonWeeklyTimes(updated)
                                },
                                initH,
                                initM,
                                true
                            ).show()
                        }

                        Card(
                            onClick = openPrimaryCommonTimePicker,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("weekly_common_time_picker"),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = SpaceIce)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .background(SpaceBlue, RoundedCornerShape(10.dp)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.AccessTime,
                                            contentDescription = "Cambiar hora",
                                            tint = Color.White,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column {
                                        Text(
                                            text = weeklyCommonTimesList.firstOrNull()
                                                ?: String.format(Locale.getDefault(), "%02d:%02d", selectedHour, selectedMinute),
                                            fontSize = 20.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF153B85)
                                        )
                                        Text(
                                            text = "Fijar hora para todos los días elegidos",
                                            fontSize = 11.sp,
                                            color = SpaceSlate
                                        )
                                    }
                                }
                                Button(
                                    onClick = openPrimaryCommonTimePicker,
                                    colors = ButtonDefaults.buttonColors(containerColor = SpaceBlue),
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Cambiar", fontSize = 12.sp)
                                }
                            }
                        }

                        if (weeklyCommonTimesList.size > 1) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Horas programadas simultáneas para cada día:",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = SpaceSlate
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            LazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                items(weeklyCommonTimesList, key = { it }) { timeStr ->
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = SpaceIce),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.AccessTime,
                                                contentDescription = null,
                                                tint = Color(0xFF153B85),
                                                modifier = Modifier.size(12.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = timeStr,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF153B85)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Box(
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .background(Color(0xFF153B85).copy(alpha = 0.15f), CircleShape)
                                                    .clickable {
                                                        val updated = weeklyCommonTimesList - timeStr
                                                        if (updated.isNotEmpty()) {
                                                            onUpdateCommonWeeklyTimes(updated)
                                                        }
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = "Eliminar hora",
                                                    tint = Color(0xFF153B85),
                                                    modifier = Modifier.size(10.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        val daysSummary = remember(selectedWeeklyDays) {
                            val sortedNames = selectedWeeklyDays
                                .sortedWith(WEEKLY_DAY_COMPARATOR)
                                .mapNotNull { DAY_NAMES_MAP[it] }
                            if (sortedNames.size == 7) {
                                "todos los días de la semana"
                            } else {
                                sortedNames.joinToString(", ")
                            }
                        }
                        Text(
                            text = "✓ Se aplicará a las ${weeklyCommonTimesList.joinToString(" y ")} en: $daysSummary.",
                            fontSize = 11.sp,
                            color = SpaceBlue,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            } else {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = SpaceMist),
                    border = BorderStroke(1.dp, SpaceIce)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Fijar una misma hora para todos:",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = SpaceInk
                            )
                            Text(
                                text = "Aplica una hora a todos los días de una sola vez.",
                                fontSize = 11.sp,
                                color = SpaceSlate
                            )
                        }
                        Button(
                            onClick = {
                                TimePickerDialog(
                                    context,
                                    { _, h, m ->
                                        val newTime = String.format(Locale.getDefault(), "%02d:%02d", h, m)
                                        onUpdateCommonWeeklyTimes(listOf(newTime))
                                        onSameTimeModeChange(true)
                                    },
                                    selectedHour,
                                    selectedMinute,
                                    true
                                ).show()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = SpaceBlue),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("apply_time_to_all_weekly_button")
                        ) {
                            Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Fijar a todos", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "Configurar horas por día:",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = SpaceInk
                )

                val sortedSelectedDays = remember(selectedWeeklyDays) {
                    selectedWeeklyDays.sortedWith(WEEKLY_DAY_COMPARATOR)
                }

                sortedSelectedDays.forEach { dayVal ->
                    key(dayVal) {
                        val dayName = DAY_NAMES_MAP[dayVal] ?: "Día"
                        val dayTimes = weeklyDayTimesMap[dayVal]
                            ?: listOf(String.format(Locale.getDefault(), "%02d:%02d", selectedHour, selectedMinute))

                        Card(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = SpaceCanvas),
                            border = BorderStroke(1.dp, Color(0xFFC6D5EC))
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = dayName,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = SpaceBlue
                                    )

                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        TextButton(
                                            onClick = {
                                                val newMap = weeklyDayTimesMap.toMutableMap()
                                                selectedWeeklyDays.forEach { d -> newMap[d] = dayTimes }
                                                onWeeklyDayTimesMapChange(newMap)
                                                onWeeklyCommonTimesDirectChange(dayTimes)
                                                onSameTimeModeChange(true)
                                            },
                                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                        ) {
                                            Text("Copiar a todos", fontSize = 11.sp, color = SpaceBlue)
                                        }

                                        TextButton(
                                            onClick = {
                                                TimePickerDialog(
                                                    context,
                                                    { _, h, m ->
                                                        val newTime = String.format(Locale.getDefault(), "%02d:%02d", h, m)
                                                        val currentList = weeklyDayTimesMap[dayVal] ?: emptyList()
                                                        if (!currentList.contains(newTime)) {
                                                            val updatedList = (currentList + newTime).sorted()
                                                            val newMap = weeklyDayTimesMap.toMutableMap()
                                                            newMap[dayVal] = updatedList
                                                            onWeeklyDayTimesMapChange(newMap)
                                                        }
                                                    },
                                                    selectedHour,
                                                    selectedMinute,
                                                    true
                                                ).show()
                                            },
                                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                        ) {
                                            Icon(imageVector = Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Agregar Hora", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(4.dp))

                                LazyRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    items(dayTimes, key = { it }) { timeStr ->
                                        Card(
                                            colors = CardDefaults.cardColors(containerColor = SpaceIce),
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.AccessTime,
                                                    contentDescription = null,
                                                    tint = Color(0xFF153B85),
                                                    modifier = Modifier.size(12.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = timeStr,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFF153B85)
                                                )
                                                if (dayTimes.size > 1) {
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Box(
                                                        modifier = Modifier
                                                            .size(14.dp)
                                                            .background(Color(0xFF153B85).copy(alpha = 0.15f), CircleShape)
                                                            .clickable {
                                                                val updatedList = dayTimes - timeStr
                                                                val newMap = weeklyDayTimesMap.toMutableMap()
                                                                newMap[dayVal] = updatedList
                                                                onWeeklyDayTimesMapChange(newMap)
                                                            },
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.Close,
                                                            contentDescription = "Eliminar hora",
                                                            tint = Color(0xFF153B85),
                                                            modifier = Modifier.size(8.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

    }
}

@Composable
private fun DateTimePickerRow(
    context: Context,
    selectedYear: Int,
    selectedMonth: Int,
    selectedDay: Int,
    selectedHour: Int,
    selectedMinute: Int,
    formattedDateText: String,
    formattedTimeText: String,
    onDateSelected: (Int, Int, Int) -> Unit,
    onTimeSelected: (Int, Int) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Card(
            onClick = {
                DatePickerDialog(
                    context,
                    { _, y, m, d -> onDateSelected(y, m, d) },
                    selectedYear,
                    selectedMonth,
                    selectedDay
                ).show()
            },
            modifier = Modifier
                .weight(1f)
                .testTag("date_picker_trigger"),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(
                containerColor = SpaceIce
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.CalendarToday,
                    contentDescription = "Cambiar fecha",
                    tint = Color(0xFF153B85),
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = formattedDateText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF153B85)
                )
            }
        }

        Card(
            onClick = {
                TimePickerDialog(
                    context,
                    { _, h, m -> onTimeSelected(h, m) },
                    selectedHour,
                    selectedMinute,
                    true
                ).show()
            },
            modifier = Modifier
                .weight(1f)
                .testTag("time_picker_trigger"),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(
                containerColor = SpaceIce
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.AccessTime,
                    contentDescription = "Cambiar hora",
                    tint = Color(0xFF153B85),
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = formattedTimeText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF153B85)
                )
            }
        }
    }
}

@Composable
private fun ReminderHolidaysSection(
    includeOnHolidays: Boolean,
    onIncludeOnHolidaysChange: (Boolean) -> Unit,
    selectedYear: Int,
    selectedMonth: Int,
    selectedDay: Int,
    onOpenHolidaysDialog: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .testTag("holiday_settings_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (includeOnHolidays) Color(0xFFF6F2FA) else Color(0xFFFFF8E1)
        ),
        border = BorderStroke(1.dp, if (includeOnHolidays) Color(0xFFC5F4EF) else Color(0xFFFFD54F))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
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
                    Text(text = "🇨🇴", fontSize = 22.sp)
                    Column {
                        Text(
                            text = "Incluir en días festivos",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = SpaceInk
                        )
                        Text(
                            text = "Días festivos oficiales de Colombia",
                            fontSize = 11.sp,
                            color = SpaceSlate
                        )
                    }
                }

                Switch(
                    checked = includeOnHolidays,
                    onCheckedChange = onIncludeOnHolidaysChange,
                    modifier = Modifier.testTag("toggle_include_holidays")
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (includeOnHolidays) Color(0xFFE0EBFF) else Color(0xFFFFECB3),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (includeOnHolidays) Icons.Default.CheckCircle else Icons.Default.EventBusy,
                        contentDescription = null,
                        tint = if (includeOnHolidays) Color(0xFF4A148C) else Color(0xFFE65100),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (includeOnHolidays) {
                            "El recordatorio sonará normalmente durante los días festivos de Colombia."
                        } else {
                            "Se omitirá automáticamente si la fecha o repetición coincide con un festivo en Colombia."
                        },
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (includeOnHolidays) Color(0xFF4A148C) else Color(0xFF7A4100)
                    )
                }
            }

            val selectedDateHoliday = remember(selectedYear, selectedMonth, selectedDay) {
                ColombiaHolidays.getHoliday(selectedYear, selectedMonth, selectedDay)
            }

            if (selectedDateHoliday != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFFFFF3E0),
                    border = BorderStroke(1.dp, Color(0xFFFFB74D)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = Color(0xFFE65100),
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "La fecha seleccionada es festivo: ${selectedDateHoliday.name}.",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFE65100)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            TextButton(
                onClick = onOpenHolidaysDialog,
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.align(Alignment.End).testTag("view_holidays_list_button")
            ) {
                Icon(
                    imageVector = Icons.Default.CalendarMonth,
                    contentDescription = null,
                    tint = SpaceBlue,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Ver lista de festivos en Colombia ($selectedYear)",
                    fontSize = 11.5.sp,
                    color = SpaceBlue,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun ReminderAlarmSoundSection(
    playAlarmSound: Boolean,
    onPlayAlarmSoundChange: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clickable { onPlayAlarmSoundChange(!playAlarmSound) }
            .testTag("alarm_sound_settings_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (playAlarmSound) Color(0xFFE0EBFF) else Color(0xFFF6F2FA)
        ),
        border = BorderStroke(
            width = if (playAlarmSound) 1.5.dp else 1.dp,
            color = if (playAlarmSound) SpaceBlue else Color(0xFFC5F4EF)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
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
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .background(
                                color = if (playAlarmSound) SpaceBlue else Color(0xFFC5F4EF),
                                shape = RoundedCornerShape(10.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (playAlarmSound) Icons.Default.AlarmOn else Icons.Default.NotificationsNone,
                            contentDescription = null,
                            tint = if (playAlarmSound) Color.White else SpaceBlue,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Sonido de alarma al notificar",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = SpaceInk
                        )
                        Text(
                            text = "Solo para este recordatorio",
                            fontSize = 11.sp,
                            color = SpaceSlate
                        )
                    }
                }

                Switch(
                    checked = playAlarmSound,
                    onCheckedChange = onPlayAlarmSoundChange,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("toggle_alarm_sound")
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (playAlarmSound) Color(0xFF88DFFF).copy(alpha = 0.45f) else Color(0xFFE0EBFF),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (playAlarmSound) Icons.Default.VolumeUp else Icons.Default.Notifications,
                        contentDescription = null,
                        tint = if (playAlarmSound) Color(0xFF153B85) else Color(0xFF4A148C),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (playAlarmSound) {
                            "Al mostrarse la notificación, se activará el sonido de alarma del teléfono hasta que la silencies o completes."
                        } else {
                            "Usará únicamente el sonido normal de notificación (sin alarma)."
                        },
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (playAlarmSound) Color(0xFF153B85) else Color(0xFF4A148C)
                    )
                }
            }
        }
    }
}

@Composable
private fun ReminderTypeSelector(
    selectedType: String,
    onTypeSelected: (String) -> Unit
) {
    Text(
        text = "Tipo de registro:",
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        color = SpaceInk.copy(alpha = 0.6f)
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        REMINDER_TYPES.forEach { (typeVal, typeLabel) ->
            val isSelected = selectedType == typeVal
            Card(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clickable { onTypeSelected(typeVal) },
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (isSelected) SpaceBlue else SpaceCanvas
                ),
                border = BorderStroke(1.dp, if (isSelected) SpaceBlue else Color(0xFFC6D5EC))
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = typeLabel,
                        color = if (isSelected) Color.White else SpaceInk,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
            }
        }
    }

    Text(
        text = if (selectedType == "REMINDER") {
            "El recordatorio pasará automáticamente al historial cuando se cumpla la fecha y hora."
        } else {
            "La tarea se mostrará como activa hasta que la marques manualmente como completada."
        },
        fontSize = 11.sp,
        color = SpaceSlate,
        fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
    )
}

@Composable
private fun ReminderActionButtons(
    isEditing: Boolean,
    canSave: Boolean,
    onDismiss: () -> Unit,
    onSaveClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedButton(
            onClick = onDismiss,
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("dismiss_add_dialog"),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, SpaceBlue)
        ) {
            Text("Cancelar", color = SpaceBlue, fontWeight = FontWeight.SemiBold)
        }

        Button(
            onClick = onSaveClick,
            enabled = canSave,
            colors = ButtonDefaults.buttonColors(
                containerColor = SpaceBlue,
                contentColor = Color.White
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("save_reminder_button")
        ) {
            Text(
                text = if (isEditing) "Guardar" else "Programar",
                fontWeight = FontWeight.Bold
            )
        }
    }
}
