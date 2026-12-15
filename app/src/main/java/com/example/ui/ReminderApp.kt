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

    var selectedTab by remember { mutableStateOf("Próximos") }

    var isSearchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchScopeTab by remember { mutableStateOf("Todos") }
    val searchFocusRequester = remember { FocusRequester() }

    LaunchedEffect(isVoiceFlowActive) {
        if (isVoiceFlowActive) {
            isAddingNote = false
            currentEditNote = null
            isSearchActive = false
            selectedTab = "Próximos"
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

    val filteredReminders = remember(reminders, selectedTab, currentTimeMillis) {
        if (selectedTab != "Próximos" && selectedTab != "Historial") {
            emptyList()
        } else {
            reminders.filter { reminder ->
                val isHistorical = reminder.isCompleted
                if (selectedTab == "Próximos") !isHistorical else isHistorical
            }
        }
    }

    if (isAddingReminder || currentEditReminder != null) {
        AddEditReminderScreen(
            reminder = currentEditReminder,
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
                        playAlarmSound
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
                                    tint = Color(0xFF1D1B20)
                                )
                            }
                        },
                        title = {
                            TextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = {
                                    Text(
                                        text = "Buscar en recordatorios...",
                                        fontSize = 16.sp,
                                        color = Color(0xFF49454F).copy(alpha = 0.6f)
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
                                    color = Color(0xFF1D1B20)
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
                                        tint = Color(0xFF49454F)
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color(0xFFFEF7FF)
                        )
                    )
                } else {
                    TopAppBar(
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                if (selectedTab == "Notas") {
                                    Icon(
                                        imageVector = Icons.Default.Notes,
                                        contentDescription = null,
                                        tint = Color(0xFF6750A4),
                                        modifier = Modifier.size(26.dp)
                                    )
                                } else {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color(0xFF101522),
                                        shadowElevation = 2.dp,
                                        border = BorderStroke(1.dp, Color(0xFF1E283C)),
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Image(
                                            painter = painterResource(id = com.example.R.drawable.img_reminder_logo),
                                            contentDescription = "Logo",
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .clip(RoundedCornerShape(10.dp)),
                                            contentScale = ContentScale.Crop
                                        )
                                    }
                                }
                                Text(
                                    text = if (selectedTab == "Notas") "Notas" else context.getString(com.example.R.string.app_name),
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 20.sp,
                                    color = Color(0xFF1D1B20)
                                )
                            }
                        },
                        actions = {
                            Surface(
                                shape = CircleShape,
                                color = Color(0xFFEDE7F6).copy(alpha = 0.6f),
                                modifier = Modifier
                                    .padding(end = 4.dp)
                                    .size(42.dp)
                            ) {
                                IconButton(
                                    onClick = { isSearchActive = true },
                                    modifier = Modifier.testTag("search_icon_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Search,
                                        contentDescription = "Buscar",
                                        tint = Color(0xFF1D1B20),
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color(0xFFFEF7FF)
                        )
                    )
                }
            },
            bottomBar = {
                NavigationBar(
                    containerColor = Color(0xFFF3EDF7),
                    tonalElevation = 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                ) {
                    val navItemColors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Color(0xFF1D192B),
                        selectedTextColor = Color(0xFF1D192B),
                        indicatorColor = Color(0xFFE8DEF8),
                        unselectedIconColor = Color(0xFF1D192B).copy(alpha = 0.6f),
                        unselectedTextColor = Color(0xFF1D192B).copy(alpha = 0.6f)
                    )
                    NavigationBarItem(
                        selected = !isSearchActive && selectedTab == "Próximos",
                        onClick = {
                            selectedTab = "Próximos"
                            isSearchActive = false
                        },
                        icon = { Icon(Icons.Default.Schedule, contentDescription = "Próximos") },
                        label = { Text("Próximos") },
                        modifier = Modifier.testTag("nav_tab_proximos"),
                        colors = navItemColors
                    )
                    NavigationBarItem(
                        selected = !isSearchActive && selectedTab == "Notas",
                        onClick = {
                            selectedTab = "Notas"
                            isSearchActive = false
                        },
                        icon = { Icon(Icons.Default.Notes, contentDescription = "Notas") },
                        label = { Text("Notas") },
                        modifier = Modifier.testTag("nav_tab_notas"),
                        colors = navItemColors
                    )
                    NavigationBarItem(
                        selected = !isSearchActive && selectedTab == "Historial",
                        onClick = {
                            selectedTab = "Historial"
                            isSearchActive = false
                        },
                        icon = { Icon(Icons.Default.History, contentDescription = "Historial") },
                        label = { Text("Historial") },
                        modifier = Modifier.testTag("nav_tab_historial"),
                        colors = navItemColors
                    )
                    NavigationBarItem(
                        selected = !isSearchActive && selectedTab == "Ajustes",
                        onClick = {
                            selectedTab = "Ajustes"
                            isSearchActive = false
                        },
                        icon = { Icon(Icons.Default.Settings, contentDescription = "Ajustes") },
                        label = { Text("Ajustes") },
                        modifier = Modifier.testTag("nav_tab_ajustes"),
                        colors = navItemColors
                    )
                }
            },
            floatingActionButton = {
                if (selectedTab != "Ajustes") {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(bottom = 4.dp)
                    ) {
                        if (selectedTab == "Notas") {
                            FloatingActionButton(
                                onClick = { isAddingNote = true },
                                containerColor = Color(0xFFD3E3FD),
                                contentColor = Color(0xFF001D35),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.testTag("add_reminder_fab")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = "Agregar nota",
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        } else {
                            // Secondary action: manual creation (+)
                            FloatingActionButton(
                                onClick = {
                                    startAddingWithVoice = false
                                    isAddingReminder = true
                                },
                                containerColor = Color(0xFFE9EEF8),
                                contentColor = Color(0xFF1D2238),
                                shape = RoundedCornerShape(16.dp),
                                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 3.dp),
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("add_reminder_fab")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = "Crear recordatorio manualmente",
                                    modifier = Modifier.size(24.dp)
                                )
                            }

                            // Primary action: voice note reminder (Mic)
                            FloatingActionButton(
                                onClick = { isVoiceFlowActive = true },
                                containerColor = Color(0xFF5B63F6),
                                contentColor = Color.White,
                                shape = CircleShape,
                                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 6.dp),
                                modifier = Modifier
                                    .size(60.dp)
                                    .testTag("voice_add_reminder_fab")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Mic,
                                    contentDescription = "Crear recordatorio por voz",
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                    }
                }
            },
            containerColor = Color(0xFFFEF7FF)
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp)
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
                    SearchRemindersScreen(
                        reminders = reminders,
                        searchQuery = searchQuery,
                        searchScopeTab = searchScopeTab,
                        onSearchScopeTabChange = { searchScopeTab = it },
                        onClearQuery = { searchQuery = "" },
                        currentTimeMillis = currentTimeMillis,
                        onEditReminderClick = { currentEditReminder = it },
                        viewModel = viewModel
                    )
                } else {
                    when (selectedTab) {
                        "Próximos" -> {
                            Spacer(modifier = Modifier.height(8.dp))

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

                            RemindersList(
                                filteredReminders = filteredReminders,
                                emptyStateMessage = "Presiona el micrófono para dictar un recordatorio o '+' para crearlo manualmente.",
                                onAddReminderClick = { isVoiceFlowActive = true },
                                onEditReminderClick = { currentEditReminder = it },
                                viewModel = viewModel,
                                isHistory = false
                            )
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
                                    color = Color(0xFF49454F),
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
                        "Notas" -> {
                            NotesScreen(
                                viewModel = noteViewModel,
                                onAddNoteClick = { isAddingNote = true },
                                onEditNoteClick = { currentEditNote = it }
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
            containerColor = Color(0xFFEADDFF)
        ),
        border = BorderStroke(1.dp, Color(0xFFD0BCFF)),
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
                    color = Color(0xFF21005D).copy(alpha = 0.7f),
                    letterSpacing = 1.5.sp
                )
                Text(
                    text = previewTimeText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFF21005D).copy(alpha = 0.7f)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .background(Color(0xFF6750A4), RoundedCornerShape(8.dp))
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
                        color = Color(0xFF21005D)
                    )
                    Text(
                        text = previewMessage,
                        fontSize = 12.sp,
                        color = Color(0xFF49454F)
                    )
                }
            }
        }
    }
}
