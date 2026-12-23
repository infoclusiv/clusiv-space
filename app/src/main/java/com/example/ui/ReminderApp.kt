package com.example.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.model.Note
import com.example.data.model.Reminder
import com.example.util.ColombiaHolidays
import com.example.util.DateFormatters
import com.example.widget.VoiceReminderWidgetProvider
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderApp(
    viewModel: ReminderViewModel = viewModel(),
    noteViewModel: NoteViewModel = viewModel(),
    userDisplayName: String? = null,
    userEmail: String? = null,
    onSignOut: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = context as? androidx.activity.ComponentActivity
    val reminders by viewModel.reminders.collectAsStateWithLifecycle()
    val occurrenceConflicts by viewModel.occurrenceConflicts.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var currentEditReminder by remember { mutableStateOf<Reminder?>(null) }
    var isAddingReminder by remember { mutableStateOf(false) }
    var startAddingWithVoice by remember { mutableStateOf(false) }

    val initialIsWidgetVoiceLaunch = remember {
        activity?.intent?.action == VoiceReminderWidgetProvider.ACTION_CREATE_VOICE_REMINDER
    }
    var isVoiceFlowActive by remember { mutableStateOf(initialIsWidgetVoiceLaunch) }
    var voiceSessionNonce by remember { mutableIntStateOf(0) }
    var isColdStartVoicePending by remember { mutableStateOf(initialIsWidgetVoiceLaunch) }

    var currentIntent by remember { mutableStateOf(activity?.intent) }

    DisposableEffect(activity) {
        val listener = androidx.core.util.Consumer<Intent> { intent ->
            currentIntent = intent
        }
        activity?.addOnNewIntentListener(listener)
        onDispose {
            activity?.removeOnNewIntentListener(listener)
        }
    }

    LaunchedEffect(currentIntent, reminders) {
        val intent = currentIntent
        if (intent != null && intent.action == VoiceReminderWidgetProvider.ACTION_CREATE_VOICE_REMINDER) {
            isAddingReminder = false
            currentEditReminder = null
            startAddingWithVoice = false
            if (isColdStartVoicePending) {
                isColdStartVoicePending = false
            } else if (isVoiceFlowActive) {
                voiceSessionNonce++
            }
            isVoiceFlowActive = true
            intent.action = null
            currentIntent = null
        } else if (intent != null && intent.action == "com.example.action.RESCHEDULE") {
            val reminderId = intent.getIntExtra("REMINDER_ID", -1)
            if (reminderId != -1) {
                com.example.util.NotificationHelper.cancelNotification(context, reminderId)
            }
            if (reminderId != -1 && reminders.isNotEmpty()) {
                val reminderToEdit = reminders.find { it.id == reminderId }
                if (reminderToEdit != null) {
                    currentEditReminder = reminderToEdit
                    intent.action = null
                    currentIntent = null
                }
            }
        } else if (intent != null && intent.hasExtra("REMINDER_ID")) {
            val reminderId = intent.getIntExtra("REMINDER_ID", -1)
            if (reminderId != -1) {
                com.example.util.NotificationHelper.cancelNotification(context, reminderId)
                intent.removeExtra("REMINDER_ID")
            }
        }
    }

    var currentEditNote by remember { mutableStateOf<Note?>(null) }
    var isAddingNote by remember { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.uiMessages.collect { message ->
            if (isAddingReminder || currentEditReminder != null || isAddingNote || currentEditNote != null) {
                android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
            } else {
                snackbarHostState.showSnackbar(message)
            }
        }
    }

    var hasNotificationPermission by remember { mutableStateOf(true) }
    var hasExactAlarmPermission by remember { mutableStateOf(true) }
    var hasPromptedNotificationPermission by remember { mutableStateOf(false) }

    var selectedTab by remember { mutableStateOf("Hoy") }
    var previousTab by remember { mutableStateOf("Hoy") }
    var space by remember { mutableStateOf<String?>(null) }
    var createMenu by remember { mutableStateOf(false) }
    var newType by remember { mutableStateOf("REMINDER") }
    val nativeNotes by noteViewModel.allNotes.collectAsStateWithLifecycle()
    val maps by viewModel.mapNotes.collectAsStateWithLifecycle()
    val notes = remember(nativeNotes, maps) { maps.library(nativeNotes) }
    var reading by remember(maps) { mutableStateOf<Note?>(null) }
    val openNote: (Note) -> Unit = { if (it.id == -1) reading = it else currentEditNote = it }
    reading?.let { MapNoteReader(it, maps.images[it.cloudId].orEmpty()) { reading = null } }

    var isSearchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    val searchFocusRequester = remember { FocusRequester() }

    LaunchedEffect(isVoiceFlowActive) {
        if (isVoiceFlowActive) {
            isAddingNote = false
            currentEditNote = null
            isSearchActive = false
            selectedTab = "Hoy"
        }
    }

    BackHandler(enabled = isSearchActive) {
        isSearchActive = false
        searchQuery = ""
    }

    LaunchedEffect(isSearchActive) {
        if (isSearchActive) {
            searchFocusRequester.requestFocus()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { isGranted ->
            hasNotificationPermission = isGranted
        }
    )

    LaunchedEffect(isVoiceFlowActive) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permissionResult = context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
            hasNotificationPermission = permissionResult == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!isVoiceFlowActive && !hasNotificationPermission && !hasPromptedNotificationPermission) {
                hasPromptedNotificationPermission = true
                permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            hasNotificationPermission = true
        }
    }

    LaunchedEffect(Unit) {
        hasExactAlarmPermission = viewModel.checkExactAlarmPermission()
    }

    var currentTimeMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                currentTimeMillis = System.currentTimeMillis()
                delay(60000L)
            }
        }
    }

    val showHeader = !isSearchActive && !isAddingReminder && currentEditReminder==null && !isVoiceFlowActive
    SideEffect {
        activity?.window?.let { window ->
            androidx.core.view.WindowCompat.getInsetsController(window,window.decorView).apply {
                isAppearanceLightStatusBars = !showHeader
                isAppearanceLightNavigationBars = true
            }
        }
    }
    val today=dayAt(currentTimeMillis)
    var agendaDay by remember { mutableLongStateOf(today) }
    val filteredReminders=remember(reminders){reminders.filter{it.isCompleted}}
    val projects by viewModel.projects.collectAsStateWithLifecycle()
    val assignments by viewModel.taskProjects.collectAsStateWithLifecycle()
    var projectId by remember(space) { mutableStateOf("") }
    var creatingProject by remember(space) { mutableStateOf(false) }
    val categoryProjects = projects.filter { it.category == space }
    if (creatingProject && space!=null) {
        NewProjectDialog(categoryProjects, { creatingProject=false }) { name, failed ->
            val category = space ?: return@NewProjectDialog
            viewModel.createProject(category, name) { id ->
                if (id==null) failed()
                else if (space==category) { projectId=id; creatingProject=false }
            }
        }
    }
    val creationCategory=if(selectedTab=="Espacios")space ?: "General" else "General"
    BackHandler(enabled=!isSearchActive && !isAddingNote && !isAddingReminder && currentEditReminder==null && currentEditNote==null &&
        !isVoiceFlowActive && selectedTab!="Hoy") {
        when {
            selectedTab=="Ajustes" -> selectedTab=previousTab
            selectedTab=="Espacios" && space!=null -> space=null
            else -> selectedTab="Hoy"
        }
    }
    if(createMenu) SpaceCreate({createMenu=false}) { choice->
        createMenu=false
        when(choice){
            "Nota" -> isAddingNote=true
            "Dictar por voz" -> isVoiceFlowActive=true
            else -> {
                newType=if(choice=="Tarea")"TASK" else "REMINDER"
                startAddingWithVoice=false
                isAddingReminder=true
            }
        }
    }

    if (isAddingReminder || currentEditReminder != null) {
        AddEditReminderScreen(
            reminder = currentEditReminder,
            defaultCategory=creationCategory,
            defaultType=newType,
            defaultDay=if(selectedTab=="Agenda" && agendaDay!=today) agendaDay else null,
            onDelete = viewModel::deleteReminder,
            startWithVoice = startAddingWithVoice,
            onDismiss = {
                isAddingReminder = false
                startAddingWithVoice = false
                currentEditReminder = null
            },
            onSave = { title, desc, timestamp, category, recType, recDays, recDayOfMonth, recTimes, type, includeOnHolidays, imageUris, playAlarmSound ->
                if (currentEditReminder != null) {
                    viewModel.updateReminder(
                        currentEditReminder!!,
                        title,
                        desc,
                        timestamp,
                        category,
                        recType,
                        recDays,
                        recDayOfMonth,
                        recTimes,
                        type,
                        includeOnHolidays,
                        imageUris,
                        playAlarmSound,
                        onResult = { saved ->
                            if (saved) {
                                isAddingReminder = false
                                startAddingWithVoice = false
                                currentEditReminder = null
                            }
                        }
                    )
                } else {
                    viewModel.addReminder(
                        title,
                        desc,
                        timestamp,
                        category,
                        recType,
                        recDays,
                        recDayOfMonth,
                        recTimes,
                        type,
                        includeOnHolidays,
                        imageUris,
                        playAlarmSound,
                        projectId = categoryProjects.firstOrNull { it.id==projectId && it.category==category && type=="TASK" }?.id.orEmpty()
                    )
                    isAddingReminder = false
                    startAddingWithVoice = false
                    currentEditReminder = null
                }
            }
        )
    } else if (isAddingNote || currentEditNote != null) {
        AddEditNoteScreen(
            note = currentEditNote,
            defaultCategory=creationCategory,
            onDismiss = {
                isAddingNote = false
                currentEditNote = null
            },
            onSave = { title, content, category, imageUris ->
                if (currentEditNote != null) {
                    noteViewModel.updateNote(currentEditNote!!, title, content, category, imageUris)
                } else {
                    noteViewModel.addNote(title, content, category, imageUris)
                }
                isAddingNote = false
                currentEditNote = null
            }
        )
    } else {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                if (isSearchActive) {
                    TopAppBar(
                        navigationIcon = {
                            IconButton(
                                onClick = {
                                    isSearchActive = false
                                    searchQuery = ""
                                },
                                modifier = Modifier.testTag("close_search_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Cerrar búsqueda",
                                    tint = SpaceInk
                                )
                            }
                        },
                        title = {
                            TextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = {
                                    Text(
                                        text = "Buscar tareas, avisos y notas",
                                        fontSize = 16.sp,
                                        color = SpaceSlate.copy(alpha = 0.6f)
                                    )
                                },
                                singleLine = true,
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    disabledContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent
                                ),
                                textStyle = LocalTextStyle.current.copy(
                                    fontSize = 16.sp,
                                    color = SpaceInk
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(searchFocusRequester)
                                    .testTag("search_query_input")
                            )
                        },
                        actions = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier.testTag("clear_search_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Borrar texto",
                                        tint = SpaceSlate
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = SpaceCanvas
                        )
                    )
                } else {
                    val back: (() -> Unit)? = when {
                        selectedTab=="Ajustes" -> { { selectedTab=previousTab } }
                        selectedTab=="Espacios" && space!=null -> { { space=null } }
                        else -> null
                    }
                    SpaceHeader(if(selectedTab=="Espacios")space ?: selectedTab else selectedTab,today,back,
                        {isSearchActive=true},{if(selectedTab!="Ajustes"){previousTab=selectedTab;selectedTab="Ajustes"} else selectedTab=previousTab})
                }
            },
            bottomBar = {
                if (!isSearchActive) SpaceDock(selectedTab,{
                    selectedTab=it
                    space=null
                    if(it=="Agenda") agendaDay=today
                },{createMenu=true})
            },
            containerColor = Color.Transparent,
            modifier = Modifier.background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(SpaceMist,SpaceCanvas,SpaceIce)))
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 14.dp)
            ) {
                if (!hasNotificationPermission) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CircleNotifications,
                                    contentDescription = "Permitir Notificaciones",
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(28.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "Permiso de Notificación requerido",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                    Text(
                                        text = "Requerido para mostrar las alertas push en tu bandeja.",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f)
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error
                                ),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("Activar", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                if (!hasExactAlarmPermission) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = Color(0xFFFFEBEE)
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = "Alarmas de alta precisión",
                                    tint = Color(0xFFC62828),
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "Explicar alarmas de alta precisión",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFC62828)
                                    )
                                    Text(
                                        text = "Permite enviar tus recordatorios al minuto exacto sin demoras del sistema.",
                                        fontSize = 11.sp,
                                        color = Color(0xFFC62828).copy(alpha = 0.8f)
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                        val intent = Intent(
                                            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                        context.startActivity(intent)
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFFC62828)
                                ),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("Ajustes", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                if (isSearchActive) {
                    SpaceLibrary(reminders,notes,null,searchQuery,{}, {currentEditReminder=it},openNote,viewModel::toggleReminderCompletion)
                } else {
                    when (selectedTab) {
                        "Agenda" -> {
                            SpaceWeek(agendaDay,today){agendaDay=it}
                            SpaceDay(reminders,agendaDay,currentTimeMillis,true,{currentEditReminder=it},viewModel::toggleReminderCompletion)
                        }
                        "Espacios" -> {
                            val names by viewModel.spaceNames.collectAsStateWithLifecycle()
                            val all by viewModel.spaceReminders.collectAsStateWithLifecycle()
                            SpaceLibrary(all,notes,space,null,{space=it},{currentEditReminder=it},openNote,viewModel::toggleReminderCompletion,
                                names + projects.map { it.category }, categoryProjects, assignments, projectId,
                                { projectId=it }, { creatingProject=true })
                        }
                        "Hoy" -> {
                            val dayKey = DateFormatters.getDayStartMillis(currentTimeMillis)
                            val todayHoliday = remember(dayKey) {
                                ColombiaHolidays.getHoliday(dayKey)
                            }
                            if (todayHoliday != null) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color(0xFFFFF8E1),
                                    border = BorderStroke(1.dp, Color(0xFFFFB74D)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 8.dp)
                                        .testTag("today_colombian_holiday_banner")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(text = "🇨🇴", fontSize = 24.sp)
                                        Column {
                                            Text(
                                                text = "HOY ES DÍA FESTIVO EN COLOMBIA",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = Color(0xFFB78103),
                                                letterSpacing = 0.8.sp
                                            )
                                            Text(
                                                text = todayHoliday.name,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF2E1900)
                                            )
                                            Text(
                                                text = "Los recordatorios 'Sin festivos' se encuentran pausados hoy.",
                                                fontSize = 11.sp,
                                                color = Color(0xFF5D4037)
                                            )
                                        }
                                    }
                                }
                            }

                            if (occurrenceConflicts.isNotEmpty()) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 220.dp)
                                        .verticalScroll(rememberScrollState())
                                        .padding(bottom = 8.dp)
                                        .testTag("occurrence_conflict_list")
                                ) {
                                    occurrenceConflicts.forEach { conflict ->
                                        val matchingLocal = remember(reminders, conflict.transferId, conflict.seriesCloudId) {
                                            reminders.find { it.cloudId == conflict.transferId }
                                                ?: reminders.find { it.cloudId == conflict.seriesCloudId }
                                        }
                                        Card(
                                            shape = RoundedCornerShape(14.dp),
                                            colors = CardDefaults.cardColors(
                                                containerColor = Color(0xFFFFEBEE)
                                            ),
                                            border = BorderStroke(1.dp, Color(0xFFEF9A9A)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("occurrence_conflict_card_${conflict.transferId}")
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(12.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.SyncProblem,
                                                        contentDescription = "Conflicto de sincronización",
                                                        tint = Color(0xFFC62828),
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                    Text(
                                                        text = matchingLocal?.title?.let { "Conflicto en \"$it\"" }
                                                            ?: "Conflicto de sincronización",
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = Color(0xFFB71C1C)
                                                    )
                                                }
                                                Text(
                                                    text = conflict.reason,
                                                    fontSize = 12.sp,
                                                    color = Color(0xFF5D1F1A)
                                                )
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    OutlinedButton(
                                                        onClick = { viewModel.resolveConflictDiscardLocal(conflict.transferId) },
                                                        shape = RoundedCornerShape(10.dp),
                                                        border = BorderStroke(1.dp, Color(0xFFC62828)),
                                                        colors = ButtonDefaults.outlinedButtonColors(
                                                            contentColor = Color(0xFFC62828)
                                                        ),
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .testTag("conflict_discard_button_${conflict.transferId}")
                                                    ) {
                                                        Text("Usar nube", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                                    }
                                                    Button(
                                                        onClick = { viewModel.resolveConflictKeepOccurrence(conflict.transferId) },
                                                        shape = RoundedCornerShape(10.dp),
                                                        colors = ButtonDefaults.buttonColors(
                                                            containerColor = Color(0xFFC62828),
                                                            contentColor = Color.White
                                                        ),
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .testTag("conflict_keep_button_${conflict.transferId}")
                                                    ) {
                                                        Text("Conservar local", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            SpaceDay(reminders,today,currentTimeMillis,false,{currentEditReminder=it},viewModel::toggleReminderCompletion)
                        }
                        "Historial" -> {
                            Spacer(modifier = Modifier.height(12.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "HISTORIAL DE ALERTAS RECIBIDAS",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SpaceSlate,
                                    letterSpacing = 1.sp,
                                    modifier = Modifier.padding(start = 2.dp)
                                )

                                if (filteredReminders.isNotEmpty()) {
                                    TextButton(onClick = { viewModel.deleteAllHistoryReminders() }) {
                                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Borrar Historial")
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            RemindersList(
                                filteredReminders = filteredReminders,
                                emptyStateMessage = "No se ha registrado ninguna alerta o recordatorio todavía.",
                                onAddReminderClick = { isAddingReminder = true },
                                onEditReminderClick = { currentEditReminder = it },
                                viewModel = viewModel,
                                isHistory = true
                            )
                        }
                        "Ajustes" -> {
                            SettingsPanel(
                                context = context,
                                hasNotificationPermission = hasNotificationPermission,
                                hasExactAlarmPermission = hasExactAlarmPermission,
                                permissionLauncher = permissionLauncher,
                                viewModel = viewModel,
                                noteViewModel = noteViewModel,
                                userDisplayName = userDisplayName,
                                userEmail = userEmail,
                                onSignOut = onSignOut
                            )
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(isAddingReminder, currentEditReminder, isVoiceFlowActive) {
        hasExactAlarmPermission = viewModel.checkExactAlarmPermission()
    }

    AnimatedVisibility(
        visible = isVoiceFlowActive,
        enter = fadeIn(tween(260)) + scaleIn(initialScale = 0.96f, animationSpec = tween(260)),
        exit = fadeOut(tween(200))
    ) {
        VoiceCaptureFullScreen(
            reminderViewModel = viewModel,
            onDismiss = { isVoiceFlowActive = false },
            onEditReminder = { createdReminder ->
                isVoiceFlowActive = false
                currentEditReminder = createdReminder
            },
            onOpenManualCreate = {
                newType="REMINDER"
                isVoiceFlowActive = false
                startAddingWithVoice = false
                isAddingReminder = true
            },
            sessionNonce = voiceSessionNonce
        )
    }
}

@Composable
fun NotificationPreviewWidget(reminders: List<Reminder>) {
    val upcoming = remember(reminders) {
        val now = System.currentTimeMillis()
        reminders
            .filter { !it.isCompleted && it.dateTimeMillis > now }
            .minByOrNull { it.dateTimeMillis }
    }

    val previewTitle = upcoming?.title ?: "¡Hora de la medicina!"
    val previewTimeText = remember(upcoming) {
        upcoming?.let { DateFormatters.formatTime(it.dateTimeMillis) } ?: "Ahora"
    }
    val previewMessage = remember(upcoming, previewTimeText) {
        upcoming?.let {
            "Es momento de: ${it.description.ifBlank { "tu recordatorio" }} programado para las $previewTimeText."
        } ?: "Es momento de tomar tu dosis programada para las 14:00."
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = SpaceIce
        ),
        border = BorderStroke(1.dp, Color(0xFF88DFFF)),
        shape = RoundedCornerShape(24.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "VISTA PREVIA DE NOTIFICACIÓN",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF153B85).copy(alpha = 0.7f),
                    letterSpacing = 1.5.sp
                )
                Text(
                    text = previewTimeText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFF153B85).copy(alpha = 0.7f)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .background(SpaceBlue, RoundedCornerShape(8.dp))
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Alarm,
                        contentDescription = "Alarma",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = previewTitle,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = Color(0xFF153B85)
                    )
                    Text(
                        text = previewMessage,
                        fontSize = 12.sp,
                        color = SpaceSlate
                    )
                }
            }
        }
    }
}
