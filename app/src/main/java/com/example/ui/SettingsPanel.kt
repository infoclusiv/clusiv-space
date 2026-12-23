package com.example.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AddToHomeScreen
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.cloud.CloudSyncUiState
import com.example.receiver.BatteryReceiver
import com.example.util.DateFormatters
import com.example.util.NotificationHelper
import com.example.voice.OpenRouterModelOption
import com.example.voice.OpenRouterPrefs
import com.example.voice.OpenRouterKey
import kotlinx.coroutines.withContext
import com.example.voice.VoiceEngineMode
import com.example.voice.VoiceLocaleOption
import com.example.voice.VoicePreferences
import com.example.voice.VoiceSpeechManager
import com.example.widget.VoiceReminderWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)

@Composable
fun SettingsPanel(
    context: Context,
    hasNotificationPermission: Boolean,
    hasExactAlarmPermission: Boolean,
    permissionLauncher: androidx.activity.result.ActivityResultLauncher<String>,
    viewModel: ReminderViewModel,
    noteViewModel: NoteViewModel? = null,
    userDisplayName: String? = null,
    userEmail: String? = null,
    onSignOut: (() -> Unit)? = null
) {
    val coroutineScope = rememberCoroutineScope()

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(bottom = 96.dp)
    ) {
        item(key = "diagnostics_card", contentType = "settings_card") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SpaceMist),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = "ESTADO DE DIAGNÓSTICO",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = SpaceBlue,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    DiagnosticRow(
                        title = "Permiso de Notificación Push",
                        desc = "Permite enviar alarmas visuales a tu bandeja de entrada.",
                        enabled = hasNotificationPermission,
                        onAction = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                    )

                    HorizontalDivider(
                        color = Color(0xFFC6D5EC).copy(alpha = 0.4f),
                        modifier = Modifier.padding(vertical = 12.dp)
                    )

                    DiagnosticRow(
                        title = "Alarmas de Precisión Exacta",
                        desc = "Garantiza que la notificación llegue al minuto programado.",
                        enabled = hasExactAlarmPermission,
                        onAction = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                val intent = Intent(
                                    Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                    Uri.parse("package:${context.packageName}")
                                )
                                context.startActivity(intent)
                            }
                        }
                    )
                }
            }
        }

        item(key = "home_widget_card", contentType = "settings_card") {
            val canPinWidget = remember(context) {
                VoiceReminderWidgetProvider.isPinSupported(context)
            }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("home_widget_card"),
                colors = CardDefaults.cardColors(containerColor = SpaceMist),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "WIDGET EN PANTALLA DE INICIO",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = SpaceBlue,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = "Pon el botón de nota de voz en el inicio de tu celular para grabar y crear recordatorios con un solo toque.",
                        fontSize = 13.sp,
                        color = SpaceSlate
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(60.dp)
                        ) {
                            Surface(
                                shape = androidx.compose.foundation.shape.CircleShape,
                                color = Color(0x265B63F6),
                                modifier = Modifier.fillMaxSize()
                            ) {}
                            Surface(
                                shape = androidx.compose.foundation.shape.CircleShape,
                                color = SpaceBlue,
                                shadowElevation = 4.dp,
                                border = BorderStroke(1.5.dp, Color(0x55FFFFFF)),
                                modifier = Modifier.size(52.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Mic,
                                        contentDescription = "Vista previa de widget circular de voz",
                                        tint = Color.White,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Ícono circular de voz (1x1)",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF161A2E)
                            )
                            Text(
                                text = "Sin recuadro de fondo: toca el micrófono en tu pantalla de inicio y empieza a grabar al instante.",
                                fontSize = 12.sp,
                                color = Color(0xFF5A6488),
                                lineHeight = 16.sp
                            )
                        }
                    }

                    Button(
                        onClick = {
                            val requested = VoiceReminderWidgetProvider.requestPinWidget(context)
                            if (!requested) {
                                android.widget.Toast.makeText(
                                    context,
                                    "Mantén presionado un espacio libre en tu pantalla de inicio y selecciona Widgets > Clusiv Space.",
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SpaceBlue,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("pin_voice_widget_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.AddToHomeScreen,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (canPinWidget) {
                                "Agregar widget al inicio"
                            } else {
                                "Cómo agregar el widget"
                            },
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        item(key = "openrouter_model_card", contentType = "settings_card") {
            var selectedModelId by remember {
                mutableStateOf(OpenRouterPrefs.getSelectedModelId(context))
            }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("openrouter_model_card"),
                colors = CardDefaults.cardColors(containerColor = SpaceMist),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "MODELO DE VOZ CON IA (OPENROUTER)",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = SpaceBlue,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = "Elige si prefieres el enrutador automático gratuito o probar un modelo específico para interpretar tus recordatorios por voz.",
                        fontSize = 13.sp,
                        color = SpaceSlate
                    )

                    OpenRouterCredentials(context)
                    OpenRouterModelOption.entries.forEach { option ->
                        val isSelected = selectedModelId == option.modelId
                        Surface(
                            onClick = {
                                selectedModelId = option.modelId
                                OpenRouterPrefs.setSelectedModelId(context, option.modelId)
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) SpaceIce else Color.White,
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) SpaceBlue else Color(0xFFC6D5EC)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("openrouter_model_${option.name.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = {
                                        selectedModelId = option.modelId
                                        OpenRouterPrefs.setSelectedModelId(context, option.modelId)
                                    }
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = option.displayName,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = SpaceInk
                                    )
                                    Text(
                                        text = option.subtitle,
                                        fontSize = 11.5.sp,
                                        color = SpaceSlate,
                                        lineHeight = 15.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "voice_recognition_card", contentType = "settings_card") {
            var selectedEngineMode by remember {
                mutableStateOf(VoicePreferences.getEngineMode(context))
            }
            var selectedLocaleOption by remember {
                mutableStateOf(VoicePreferences.getLocaleOption(context))
            }
            var reviewBeforeSave by remember {
                mutableStateOf(VoicePreferences.isReviewBeforeSaveEnabled(context))
            }
            val onDeviceSupported = remember(context) {
                VoiceSpeechManager.isOnDeviceAvailable(context)
            }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("voice_recognition_settings_card"),
                colors = CardDefaults.cardColors(containerColor = SpaceMist),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "RECONOCIMIENTO DE VOZ (100% GRATUITO)",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = SpaceBlue,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = "Ajusta el motor de transcripción y tu acento de español para obtener texto más exacto sin costo.",
                        fontSize = 13.sp,
                        color = SpaceSlate
                    )

                    VoiceEngineMode.entries.forEach { mode ->
                        val isSelected = selectedEngineMode == mode
                        val isOnDeviceUnavailable = mode == VoiceEngineMode.ON_DEVICE && !onDeviceSupported
                        Surface(
                            onClick = {
                                selectedEngineMode = mode
                                VoicePreferences.setEngineMode(context, mode)
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) SpaceIce else Color.White,
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) SpaceBlue else Color(0xFFC6D5EC)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("voice_engine_${mode.name.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = {
                                        selectedEngineMode = mode
                                        VoicePreferences.setEngineMode(context, mode)
                                    }
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = mode.displayName,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = SpaceInk
                                    )
                                    Text(
                                        text = if (isOnDeviceUnavailable) {
                                            "No disponible sin conexión en este teléfono (usará Google Voz automáticamente)."
                                        } else {
                                            mode.subtitle
                                        },
                                        fontSize = 11.5.sp,
                                        color = SpaceSlate,
                                        lineHeight = 15.sp
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(
                        color = Color(0xFFC6D5EC).copy(alpha = 0.4f),
                        modifier = Modifier.padding(vertical = 4.dp)
                    )

                    Text(
                        text = "Acento / Idioma del dictado",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SpaceInk
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        VoiceLocaleOption.entries.forEach { localeOption ->
                            val isSelected = selectedLocaleOption == localeOption
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    selectedLocaleOption = localeOption
                                    VoicePreferences.setLocaleOption(context, localeOption)
                                },
                                label = {
                                    Text(
                                        text = localeOption.displayName,
                                        fontSize = 12.sp
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = SpaceIce,
                                    selectedLabelColor = Color(0xFF153B85)
                                ),
                                modifier = Modifier.testTag("voice_locale_${localeOption.name.lowercase()}")
                            )
                        }
                    }

                    HorizontalDivider(
                        color = Color(0xFFC6D5EC).copy(alpha = 0.4f),
                        modifier = Modifier.padding(vertical = 4.dp)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Revisar texto antes de guardar",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = SpaceInk
                            )
                            Text(
                                text = "Te permite editar el título o elegir otra interpretación antes de crear el recordatorio.",
                                fontSize = 11.5.sp,
                                color = SpaceSlate,
                                lineHeight = 15.sp
                            )
                        }
                        Switch(
                            checked = reviewBeforeSave,
                            onCheckedChange = { enabled ->
                                reviewBeforeSave = enabled
                                VoicePreferences.setReviewBeforeSaveEnabled(context, enabled)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = SpaceBlue,
                                uncheckedThumbColor = SpaceSlate,
                                uncheckedTrackColor = SpaceMist
                            ),
                            modifier = Modifier.testTag("voice_review_before_save_switch")
                        )
                    }
                }
            }
        }

        item(key = "battery_alert_card", contentType = "settings_card") {
            val prefs = remember(context) { context.getSharedPreferences("battery_prefs", Context.MODE_PRIVATE) }
            var batteryAlertEnabled by remember { mutableStateOf(prefs.getBoolean("battery_alert_enabled", false)) }
            var batteryAlertMessage by remember {
                mutableStateOf(
                    prefs.getString("battery_alert_message", "Cargar, recordar conectar antes de apagar")
                        ?: "Cargar, recordar conectar antes de apagar"
                )
            }
            var skipInitialMessagePersist by remember { mutableStateOf(true) }

            LaunchedEffect(batteryAlertMessage) {
                if (skipInitialMessagePersist) {
                    skipInitialMessagePersist = false
                } else {
                    delay(300L)
                    prefs.edit().putString("battery_alert_message", batteryAlertMessage).apply()
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth().testTag("battery_alert_card"),
                colors = CardDefaults.cardColors(containerColor = SpaceMist),
                shape = RoundedCornerShape(20.dp)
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
                            text = "RECORDATORIO DE BATERÍA BAJA",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = SpaceBlue,
                            letterSpacing = 1.sp
                        )
                        Switch(
                            checked = batteryAlertEnabled,
                            onCheckedChange = { enabled ->
                                batteryAlertEnabled = enabled
                                coroutineScope.launch(Dispatchers.IO) {
                                    prefs.edit().putBoolean("battery_alert_enabled", enabled).apply()
                                    BatteryReceiver.toggleBatteryWorker(context, enabled)
                                    if (enabled) {
                                        BatteryReceiver.checkBatteryAndNotify(context)
                                    }
                                }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = SpaceBlue,
                                uncheckedThumbColor = SpaceSlate,
                                uncheckedTrackColor = SpaceMist
                            ),
                            modifier = Modifier.testTag("battery_alert_switch")
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = "Recibe un aviso especial automáticamente cuando el nivel de batería del celular alcance el 20%.",
                        fontSize = 13.sp,
                        color = SpaceSlate
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedTextField(
                        value = batteryAlertMessage,
                        onValueChange = { batteryAlertMessage = it },
                        label = { Text("Mensaje del recordatorio") },
                        placeholder = { Text("Ej. Cargar, recordar conectar antes de apagar") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("battery_alert_message_input"),
                        shape = RoundedCornerShape(12.dp),
                        enabled = batteryAlertEnabled,
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SpaceBlue,
                            focusedLabelColor = SpaceBlue,
                            unfocusedBorderColor = Color(0xFFC6D5EC)
                        )
                    )
                }
            }
        }

        item(key = "push_simulator_card", contentType = "settings_card") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SpaceIce),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = "SIMULADOR DE ALERTA PUSH",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF153B85),
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Prueba el sistema simulando un aviso instantáneo en este teléfono.",
                        fontSize = 13.sp,
                        color = Color(0xFF153B85).copy(alpha = 0.8f)
                    )
                    Spacer(modifier = Modifier.height(14.dp))

                    Button(
                        onClick = {
                            NotificationHelper.showNotification(
                                context,
                                9999,
                                "¡Recordatorio Programado!",
                                "Es momento de realizar tu actividad de prueba programada.",
                                "General",
                                playAlarmSound = false
                            )
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SpaceBlue,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(imageVector = Icons.Default.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Probar Alerta Push Ahora", fontWeight = FontWeight.Bold)
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedButton(
                        onClick = {
                            NotificationHelper.showNotification(
                                context,
                                9998,
                                "¡Recordatorio con Alarma!",
                                "Prueba de notificación con sonido de alarma activado.",
                                "General",
                                playAlarmSound = true
                            )
                        },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = Color(0xFF153B85)
                        ),
                        border = BorderStroke(1.dp, SpaceBlue),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("test_alarm_sound_notification_button")
                    ) {
                        Icon(imageVector = Icons.Default.AlarmOn, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Probar con Sonido de Alarma", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        item(key = "cloud_sync_card", contentType = "settings_card") {
            val lastSyncTime by viewModel.lastSyncTimeFlow.collectAsStateWithLifecycle()
            val isSyncing by viewModel.isSyncingFlow.collectAsStateWithLifecycle()
            val cloudSyncState by viewModel.cloudSyncState.collectAsStateWithLifecycle()
            val pendingTransfers by viewModel.unacknowledgedOccurrenceCount.collectAsStateWithLifecycle()
            val conflicts by viewModel.occurrenceConflicts.collectAsStateWithLifecycle()
            val noteSyncState = noteViewModel?.cloudSyncState?.collectAsStateWithLifecycle()?.value
            val hasSyncError = cloudSyncState is CloudSyncUiState.Error ||
                noteSyncState is CloudSyncUiState.Error || conflicts.isNotEmpty()
            val awaitingConfirmation = isSyncing || pendingTransfers == null ||
                (pendingTransfers ?: 0) > 0 || cloudSyncState is CloudSyncUiState.Syncing ||
                noteSyncState is CloudSyncUiState.Syncing

            Card(
                modifier = Modifier.fillMaxWidth().testTag("cloud_sync_card"),
                colors = CardDefaults.cardColors(containerColor = SpaceMist),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "CUENTA GOOGLE Y SINCRONIZACIÓN PC",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = SpaceBlue,
                            letterSpacing = 1.sp
                        )
                        val hasConfirmedReads = cloudSyncState is CloudSyncUiState.Active &&
                            (noteSyncState == null || noteSyncState is CloudSyncUiState.Active)
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = when {
                                hasSyncError -> MaterialTheme.colorScheme.errorContainer
                                awaitingConfirmation -> SpaceIce
                                hasConfirmedReads -> Color(0xFFE2F3E7)
                                else -> Color(0xFFE0E0E0)
                            }
                        ) {
                            Text(
                                text = when {
                                    hasSyncError -> "Revisar"
                                    awaitingConfirmation -> "Por confirmar"
                                    hasConfirmedReads -> "Lectura confirmada"
                                    else -> "Sin confirmar"
                                },
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = when {
                                    hasSyncError -> MaterialTheme.colorScheme.onErrorContainer
                                    awaitingConfirmation -> Color(0xFF153B85)
                                    hasConfirmedReads -> Color(0xFF1E6F38)
                                    else -> SpaceSlate
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    if (!userEmail.isNullOrBlank() || !userDisplayName.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, Color(0xFFC6D5EC).copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AccountCircle,
                                    contentDescription = "Cuenta de Google conectada",
                                    tint = SpaceBlue,
                                    modifier = Modifier.size(34.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    if (!userDisplayName.isNullOrBlank()) {
                                        Text(
                                            text = userDisplayName,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp,
                                            color = SpaceInk
                                        )
                                    }
                                    if (!userEmail.isNullOrBlank()) {
                                        Text(
                                            text = userEmail,
                                            fontSize = 12.sp,
                                            color = SpaceSlate
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Text(
                        text = "Tus recordatorios, tareas y notas se sincronizan con tu cuenta de Google. Los cambios pueden quedar pendientes hasta que se confirme su recepción en la nube.",
                        fontSize = 13.sp,
                        color = SpaceSlate
                    )

                    if (cloudSyncState is CloudSyncUiState.Error) {
                        Text(
                            text = (cloudSyncState as CloudSyncUiState.Error).message,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    if (noteSyncState is CloudSyncUiState.Error) {
                        Text(
                            text = "Notas: " + noteSyncState.message,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    Text(
                        text = pendingTransfers?.let { "Transferencias recurrentes por confirmar: $it" }
                            ?: "Consultando transferencias recurrentes…",
                        fontSize = 12.sp,
                        color = SpaceSlate
                    )
                    if (conflicts.isNotEmpty()) {
                        Text(
                            text = "Conflictos pendientes: ${conflicts.size}. Los cambios se conservan localmente.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                        conflicts.take(3).forEach { conflict ->
                            Text(text = conflict.reason, fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.error)
                        }
                    }

                    if (lastSyncTime > 0L) {
                        val formattedLastSync = remember(lastSyncTime) {
                            DateFormatters.formatDateTimeSeconds(lastSyncTime)
                        }
                        Text(
                            text = "Última lectura confirmada de recordatorios: $formattedLastSync",
                            fontSize = 11.sp,
                            color = Color.Gray,
                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic
                        )
                    }

                    Button(
                        onClick = {
                            noteViewModel?.syncNow()
                            viewModel.syncNow { _, msg ->
                                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        },
                        enabled = !isSyncing,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SpaceBlue,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("sync_now_button")
                    ) {
                        if (isSyncing) {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Sincronizando...", fontWeight = FontWeight.Bold)
                        } else {
                            Icon(imageVector = Icons.Default.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Sincronizar Ahora", fontWeight = FontWeight.Bold)
                        }
                    }

                    if (onSignOut != null) {
                        OutlinedButton(
                            onClick = onSignOut,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = Color(0xFFC62828)
                            ),
                            border = BorderStroke(1.dp, Color(0xFFC62828).copy(alpha = 0.5f)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("sign_out_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Logout,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Cerrar sesión de Google", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        item(key = "backup_card", contentType = "settings_card") {
            var showImportDialog by remember { mutableStateOf(false) }
            var showPreviewDialog by remember { mutableStateOf(false) }
            var isExporting by remember { mutableStateOf(false) }
            var previewBackupResult by remember { mutableStateOf<BackupResult?>(null) }
            var importText by remember { mutableStateOf("") }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SpaceMist),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "COPIA DE SEGURIDAD TOTAL (MIGRACIÓN)",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = SpaceBlue,
                            letterSpacing = 1.sp
                        )
                        if (isExporting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = SpaceBlue
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Genera un respaldo completo de tu base de datos: incluye todos tus recordatorios activos, historial, tareas y notas para que nunca pierdas tu información.",
                        fontSize = 13.sp,
                        color = SpaceSlate
                    )
                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                isExporting = true
                                viewModel.exportBackupDirectly { result ->
                                    isExporting = false
                                    if (result.jsonString.isNotEmpty()) {
                                        val shareIntent = Intent().apply {
                                            action = Intent.ACTION_SEND
                                            putExtra(Intent.EXTRA_TEXT, result.jsonString)
                                            type = "text/plain"
                                        }
                                        context.startActivity(Intent.createChooser(shareIntent, "Compartir Copia de Seguridad"))
                                        val extra = buildList {
                                            if (result.pendingTransfersCount > 0) add("${result.pendingTransfersCount} envíos pendientes")
                                            if (result.unresolvedConflictsCount > 0) add("${result.unresolvedConflictsCount} conflictos")
                                        }.joinToString(", ")
                                        val extraSuffix = if (extra.isNotBlank()) " Incluye $extra." else ""
                                        android.widget.Toast.makeText(
                                            context,
                                            "Copia generada: ${result.remindersCount} recordatorios (${result.activeCount} activos, ${result.historyCount} en historial) y ${result.notesCount} notas.$extraSuffix",
                                            android.widget.Toast.LENGTH_LONG
                                        ).show()
                                    } else {
                                        android.widget.Toast.makeText(
                                            context,
                                            result.error ?: "No hay elementos para exportar.",
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            enabled = !isExporting,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SpaceBlue,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(imageVector = Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Exportar", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }

                        Button(
                            onClick = {
                                isExporting = true
                                viewModel.exportBackupDirectly { result ->
                                    isExporting = false
                                    if (result.jsonString.isNotEmpty()) {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                        val clip = android.content.ClipData.newPlainText("Copia de Seguridad Clusiv Space", result.jsonString)
                                        clipboard.setPrimaryClip(clip)
                                        val extra = buildList {
                                            if (result.pendingTransfersCount > 0) add("${result.pendingTransfersCount} envíos pendientes")
                                            if (result.unresolvedConflictsCount > 0) add("${result.unresolvedConflictsCount} conflictos")
                                        }.joinToString(", ")
                                        val extraSuffix = if (extra.isNotBlank()) " Incluye $extra." else ""
                                        android.widget.Toast.makeText(
                                            context,
                                            "¡Copia copiada! ${result.remindersCount} recordatorios (${result.activeCount} activos, ${result.historyCount} historial) y ${result.notesCount} notas.$extraSuffix",
                                            android.widget.Toast.LENGTH_LONG
                                        ).show()
                                    } else {
                                        android.widget.Toast.makeText(
                                            context,
                                            result.error ?: "No hay elementos para copiar.",
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            enabled = !isExporting,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SpaceIce,
                                contentColor = Color(0xFF153B85)
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(imageVector = Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Copiar", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                isExporting = true
                                viewModel.exportBackupDirectly { result ->
                                    isExporting = false
                                    previewBackupResult = result
                                    showPreviewDialog = true
                                }
                            },
                            enabled = !isExporting,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = SpaceBlue
                            ),
                            border = BorderStroke(1.dp, Color(0xFF79747E)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(imageVector = Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Ver lista", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        }

                        OutlinedButton(
                            onClick = {
                                importText = ""
                                showImportDialog = true
                            },
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = SpaceBlue
                            ),
                            border = BorderStroke(1.dp, SpaceBlue),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1.3f)
                        ) {
                            Icon(imageVector = Icons.Default.Backup, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Restaurar", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }

            if (showPreviewDialog && previewBackupResult != null) {
                val res = previewBackupResult!!
                val previewNow = remember(res) { System.currentTimeMillis() }
                Dialog(onDismissRequest = { showPreviewDialog = false }) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(0.85f)
                            .padding(8.dp),
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = SpaceCanvas)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(20.dp)
                        ) {
                            Text(
                                text = "Detalles de la Copia",
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                color = SpaceInk
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Esta es la lista exacta de todos los elementos encontrados en la base de datos que se incluirán en tu copia de seguridad:",
                                fontSize = 12.sp,
                                color = SpaceSlate
                            )
                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    color = Color(0xFFC5F4EF),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(text = "${res.activeCount}", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color(0xFF4A4458))
                                        Text(text = "Activos", fontSize = 11.sp, color = Color(0xFF4A4458))
                                    }
                                }
                                Surface(
                                    color = Color(0xFFF0F0F0),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(text = "${res.historyCount}", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color(0xFF555555))
                                        Text(text = "Historial", fontSize = 11.sp, color = Color(0xFF555555))
                                    }
                                }
                                Surface(
                                    color = Color(0xFFE2F3E7),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(text = "${res.notesCount}", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color(0xFF1E6F38))
                                        Text(text = "Notas", fontSize = 11.sp, color = Color(0xFF1E6F38))
                                    }
                                }
                            }

                            if (res.pendingTransfersCount > 0 || res.unresolvedConflictsCount > 0) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Respaldo de sincronización: ${res.pendingTransfersCount} envíos pendientes • ${res.unresolvedConflictsCount} conflictos sin resolver",
                                    fontSize = 11.sp,
                                    color = SpaceBlue,
                                    fontWeight = FontWeight.Medium
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            LazyColumn(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (res.remindersList.isEmpty() && res.notesList.isEmpty()) {
                                    item(key = "empty_backup", contentType = "empty") {
                                        Text(
                                            text = "No se encontraron elementos en la base de datos.",
                                            color = Color.Gray,
                                            fontSize = 13.sp,
                                            modifier = Modifier.padding(16.dp)
                                        )
                                    }
                                } else {
                                    if (res.remindersList.isNotEmpty()) {
                                        item(key = "header_reminders", contentType = "header") {
                                            Text(
                                                text = "RECORDATORIOS Y TAREAS (${res.remindersList.size})",
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp,
                                                color = SpaceBlue,
                                                letterSpacing = 0.5.sp,
                                                modifier = Modifier.padding(vertical = 4.dp)
                                            )
                                        }
                                        items(
                                            items = res.remindersList,
                                            key = { "preview_rem_${it.id}" },
                                            contentType = { "preview_reminder" }
                                        ) { item ->
                                            val isAct = !item.isCompleted
                                            val formattedDate = remember(item.dateTimeMillis) {
                                                DateFormatters.formatDateTime(item.dateTimeMillis)
                                            }
                                            Surface(
                                                modifier = Modifier.fillMaxWidth(),
                                                color = if (isAct) Color.White else Color(0xFFF9F9F9),
                                                shape = RoundedCornerShape(10.dp),
                                                border = BorderStroke(1.dp, if (isAct) SpaceIce else Color(0xFFEEEEEE))
                                            ) {
                                                Column(modifier = Modifier.padding(10.dp)) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(
                                                            text = item.title,
                                                            fontWeight = FontWeight.Bold,
                                                            fontSize = 14.sp,
                                                            color = SpaceInk,
                                                            modifier = Modifier.weight(1f)
                                                        )
                                                        Surface(
                                                            color = if (isAct) Color(0xFFC5F4EF) else Color(0xFFE0E0E0),
                                                            shape = RoundedCornerShape(4.dp)
                                                        ) {
                                                            Text(
                                                                text = if (isAct) "Activo" else "Historial",
                                                                fontSize = 10.sp,
                                                                color = if (isAct) SpaceBlue else Color(0xFF666666),
                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                            )
                                                        }
                                                    }
                                                    if (item.description.isNotBlank()) {
                                                        Text(
                                                            text = item.description,
                                                            fontSize = 12.sp,
                                                            color = SpaceSlate,
                                                            maxLines = 2
                                                        )
                                                    }
                                                    Spacer(modifier = Modifier.height(2.dp))
                                                    Text(
                                                        text = "Tipo: ${if (item.type == "TASK") "Tarea" else "Recordatorio"} • $formattedDate",
                                                        fontSize = 11.sp,
                                                        color = Color(0xFF79747E)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (res.notesList.isNotEmpty()) {
                                        item(key = "header_notes", contentType = "header") {
                                            Spacer(modifier = Modifier.height(8.dp))
                                            Text(
                                                text = "NOTAS (${res.notesList.size})",
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp,
                                                color = Color(0xFF1E6F38),
                                                letterSpacing = 0.5.sp,
                                                modifier = Modifier.padding(vertical = 4.dp)
                                            )
                                        }
                                        items(
                                            items = res.notesList,
                                            key = { "preview_note_${it.id}" },
                                            contentType = { "preview_note" }
                                        ) { note ->
                                            Surface(
                                                modifier = Modifier.fillMaxWidth(),
                                                color = Color.White,
                                                shape = RoundedCornerShape(10.dp),
                                                border = BorderStroke(1.dp, Color(0xFFE2F3E7))
                                            ) {
                                                Column(modifier = Modifier.padding(10.dp)) {
                                                    Text(
                                                        text = note.title,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 14.sp,
                                                        color = SpaceInk
                                                    )
                                                    if (note.content.isNotBlank()) {
                                                        Text(
                                                            text = note.content,
                                                            fontSize = 12.sp,
                                                            color = SpaceSlate,
                                                            maxLines = 2
                                                        )
                                                    }
                                                    Text(
                                                        text = "Categoría: ${note.category}",
                                                        fontSize = 11.sp,
                                                        color = Color(0xFF79747E)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Button(
                                    onClick = { showPreviewDialog = false },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = SpaceBlue,
                                        contentColor = Color.White
                                    ),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Entendido")
                                }
                            }
                        }
                    }
                }
            }

            if (showImportDialog) {
                Dialog(onDismissRequest = { showImportDialog = false }) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = SpaceCanvas)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Text(
                                text = "Restaurar Copia de Seguridad",
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                color = SpaceInk
                            )

                            Text(
                                text = "Pega a continuación el código JSON de tu copia de seguridad para restaurar todos tus recordatorios, tareas y notas.",
                                fontSize = 13.sp,
                                color = SpaceSlate
                            )

                            OutlinedTextField(
                                value = importText,
                                onValueChange = { importText = it },
                                label = { Text("Pegar código de seguridad") },
                                placeholder = { Text("{ \"reminders\": [...], \"notes\": [...] }") },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(150.dp),
                                shape = RoundedCornerShape(12.dp),
                                maxLines = 10
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(onClick = { showImportDialog = false }) {
                                    Text("Cancelar", color = SpaceBlue)
                                }

                                Spacer(modifier = Modifier.width(8.dp))

                                Button(
                                    onClick = {
                                        viewModel.importBackupFromJson(
                                            importText,
                                            onSuccess = { rCount, nCount ->
                                                val msg = if (nCount > 0) {
                                                    "¡Éxito! Se restauraron $rCount recordatorios/tareas y $nCount notas."
                                                } else {
                                                    "¡Éxito! Se restauraron $rCount recordatorios correctamente."
                                                }
                                                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                                                showImportDialog = false
                                            },
                                            onError = { errorMsg ->
                                                android.widget.Toast.makeText(context, errorMsg, android.widget.Toast.LENGTH_LONG).show()
                                            }
                                        )
                                    },
                                    enabled = importText.isNotBlank(),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = SpaceBlue,
                                        contentColor = Color.White
                                    ),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Restaurar", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "about_card", contentType = "settings_card") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFFF8F9FC)),
                border = BorderStroke(1.dp, Color(0xFFE6EAF0)),
                shape = RoundedCornerShape(20.dp)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color.White,
                        shadowElevation = 4.dp,
                        border = BorderStroke(1.dp, Color(0xFFDDE6F4)),
                        modifier = Modifier.size(60.dp)
                    ) {
                        Image(
                            painter = painterResource(id = com.example.R.drawable.img_reminder_logo),
                            contentDescription = "Logo de la aplicación",
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(16.dp)),
                            contentScale = ContentScale.Crop
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Clusiv Space",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF1A1C1E)
                        )
                        Text(
                            text = "Diseño minimalista y ligero con notificaciones nativas de alta precisión.",
                            fontSize = 12.sp,
                            color = SpaceSlate,
                            lineHeight = 16.sp
                        )
                        Text(
                            text = "Jetpack Compose & Material 3",
                            fontSize = 11.sp,
                            color = SpaceBlue,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DiagnosticRow(
    title: String,
    desc: String,
    enabled: Boolean,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = SpaceInk)
            Text(text = desc, fontSize = 11.sp, color = SpaceSlate)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Button(
            onClick = onAction,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (enabled) Color(0xFF4CAF50) else Color(0xFFE91E63)
            ),
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = if (enabled) "Activo" else "Inactivo",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun OpenRouterCredentials(context: Context) {
    var input by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(context) {
        saved = withContext(Dispatchers.IO) { OpenRouterKey.read(context).isNotBlank() }
        busy = false
    }
    fun update(value: String) {
        busy = true
        scope.launch {
            failed = withContext(Dispatchers.IO) {
                runCatching { OpenRouterKey.save(context, value) }.isFailure
            }
            if (!failed) {
                saved = value.isNotEmpty()
                input = ""
            }
            busy = false
        }
    }
    Text("Con una clave, el texto de tus recordatorios de voz se envía a OpenRouter para interpretarlo.", fontSize = 13.sp)
    OutlinedTextField(
        value = input, onValueChange = { input = it.trim() },
        label = { Text(if (saved) "Cambiar clave guardada" else "Clave API de OpenRouter") },
        singleLine = true, enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = androidx.compose.ui.text.input.KeyboardType.Password
        )
    )
    if (failed) Text("No se pudo actualizar la clave.", color = MaterialTheme.colorScheme.error)
    Row {
        Button(onClick = { update(input) }, enabled = !busy && input.isNotBlank() &&
            input.all { it.code in 33..126 }) { Text("Guardar clave") }
        if (saved) TextButton(onClick = { update("") }, enabled = !busy) { Text("Quitar clave") }
    }
}
