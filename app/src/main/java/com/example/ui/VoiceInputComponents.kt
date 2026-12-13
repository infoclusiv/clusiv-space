package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.voice.VoiceRecognitionState
import com.example.voice.VoiceReminderDraft

@Composable
fun VoiceReminderBanner(
    voiceState: VoiceRecognitionState,
    aiUiState: VoiceAiUiState,
    lastDraft: VoiceReminderDraft?,
    onStartVoiceClick: () -> Unit,
    onStopVoiceClick: () -> Unit,
    onCancelVoiceClick: () -> Unit,
    onFallbackSystemVoiceClick: () -> Unit
) {
    val isListening = voiceState is VoiceRecognitionState.Listening
    val isSpeechProcessing = voiceState is VoiceRecognitionState.Processing
    val isAiInterpreting = aiUiState is VoiceAiUiState.Interpreting
    val isProcessing = isSpeechProcessing || isAiInterpreting
    val isActiveCapture = isListening || isProcessing

    val containerBrush = if (isActiveCapture) {
        Brush.linearGradient(
            colors = listOf(Color(0xFF4F378B), Color(0xFF6750A4))
        )
    } else {
        Brush.linearGradient(
            colors = listOf(Color(0xFFF3EDF7), Color(0xFFEADDFF))
        )
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("voice_reminder_card"),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (isActiveCapture) Color(0xFFD0BCFF) else Color(0xFFD0BCFF).copy(alpha = 0.8f)
        ),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isActiveCapture) 4.dp else 1.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(containerBrush)
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    val rawLevel = (voiceState as? VoiceRecognitionState.Listening)?.audioLevel ?: 0f
                    PulsingMicBadge(
                        isListening = isListening,
                        isProcessing = isProcessing,
                        audioLevel = if (rawLevel.isFinite()) rawLevel.coerceIn(0f, 1f) else 0f
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = when {
                                isListening -> "Escuchando tu recordatorio..."
                                isAiInterpreting -> "Interpretando con OpenRouter..."
                                isSpeechProcessing -> "Procesando lo que dijiste..."
                                else -> "Crear por voz con IA o editar abajo"
                            },
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isActiveCapture) Color.White else Color(0xFF21005D)
                        )
                        Text(
                            text = when {
                                isListening -> "Habla libremente, sin frases fijas..."
                                isAiInterpreting -> "Extrayendo título, descripción, fecha y horario..."
                                isSpeechProcessing -> "Finalizando transcripción de audio..."
                                else -> "Dicta libremente y OpenRouter completará todos los campos."
                            },
                            fontSize = 11.5.sp,
                            color = if (isActiveCapture) Color.White.copy(alpha = 0.85f) else Color(0xFF49454F)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                when {
                    isListening -> {
                        Button(
                            onClick = onStopVoiceClick,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFFFD8E4),
                                contentColor = Color(0xFF31111D)
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("stop_voice_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Stop,
                                contentDescription = "Detener dictado",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Listo", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    isProcessing -> {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(26.dp)
                                .testTag("voice_processing_indicator"),
                            color = Color.White,
                            strokeWidth = 2.5.dp
                        )
                    }
                    else -> {
                        Button(
                            onClick = onStartVoiceClick,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF6750A4),
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("start_voice_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = "Dictar recordatorio por voz",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Dictar", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = isActiveCapture,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                val partialText = when {
                    voiceState is VoiceRecognitionState.Listening -> voiceState.partialTranscript
                    voiceState is VoiceRecognitionState.Processing -> voiceState.partialTranscript
                    aiUiState is VoiceAiUiState.Interpreting -> aiUiState.transcript
                    else -> ""
                }
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color.White.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (isAiInterpreting) Icons.Default.AutoAwesome else Icons.Default.GraphicEq,
                                contentDescription = null,
                                tint = Color(0xFFEADDFF),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = partialText.ifBlank {
                                    when {
                                        isAiInterpreting -> "Analizando con OpenRouter..."
                                        isSpeechProcessing -> "Finalizando transcripción..."
                                        else -> "Habla ahora..."
                                    }
                                },
                                fontSize = 13.sp,
                                fontStyle = if (partialText.isBlank()) FontStyle.Italic else FontStyle.Normal,
                                color = Color.White,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onCancelVoiceClick,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text("Cancelar", color = Color(0xFFEADDFF), fontSize = 11.sp)
                            }
                        }
                    }

                    if (!isAiInterpreting) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(
                                onClick = {
                                    onCancelVoiceClick()
                                    onFallbackSystemVoiceClick()
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "¿Problemas? Usar dictado de Google",
                                    color = Color(0xFFEADDFF),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }

            val speechError = voiceState as? VoiceRecognitionState.Error
            val aiError = aiUiState as? VoiceAiUiState.Error
            AnimatedVisibility(
                visible = !isActiveCapture && (speechError != null || aiError != null),
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                val errorText = speechError?.message ?: aiError?.message.orEmpty()
                val canTryDialog = speechError?.canTrySystemDialog == true
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFFFFEBEE),
                    border = BorderStroke(1.dp, Color(0xFFEF9A9A)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = errorText,
                            fontSize = 12.sp,
                            color = Color(0xFFB71C1C),
                            modifier = Modifier.weight(1f)
                        )
                        if (canTryDialog) {
                            Spacer(modifier = Modifier.width(8.dp))
                            TextButton(
                                onClick = onFallbackSystemVoiceClick,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = "Dictado Google",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFB71C1C)
                                )
                            }
                        }
                    }
                }
            }

            val aiWarning = (aiUiState as? VoiceAiUiState.Success)?.warningMessage
            AnimatedVisibility(
                visible = !isActiveCapture && lastDraft != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                if (lastDraft != null) {
                    Column(modifier = Modifier.padding(top = 10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (lastDraft.poweredByAi) Icons.Default.AutoAwesome else Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = if (lastDraft.poweredByAi) Color(0xFF6750A4) else Color(0xFF2E7D32),
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Dictado: \"${lastDraft.rawTranscript}\"",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color(0xFF21005D),
                                maxLines = 2
                            )
                        }

                        if (lastDraft.poweredByAi) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFF6750A4).copy(alpha = 0.12f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        tint = Color(0xFF4F378B),
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    val modelLabel = lastDraft.aiModelName
                                        .removeSuffix(":free")
                                        .substringAfterLast('/')
                                        .ifBlank { "OpenRouter" }
                                    Text(
                                        text = "Interpretado con OpenRouter ($modelLabel)",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF4F378B)
                                    )
                                }
                            }
                        } else if (!aiWarning.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFFFFF8E1),
                                border = BorderStroke(1.dp, Color(0xFFFFCC80)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.WarningAmber,
                                        contentDescription = null,
                                        tint = Color(0xFFE65100),
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = aiWarning,
                                        fontSize = 11.sp,
                                        color = Color(0xFF5D4037)
                                    )
                                }
                            }
                        }

                        if (lastDraft.detectedSummary.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                items(lastDraft.detectedSummary, key = { it }) { tag ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = Color.White.copy(alpha = 0.85f),
                                        border = BorderStroke(1.dp, Color(0xFFD0BCFF))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.AutoAwesome,
                                                contentDescription = null,
                                                tint = Color(0xFF6750A4),
                                                modifier = Modifier.size(12.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = tag,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color(0xFF21005D)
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

@Composable
private fun PulsingMicBadge(
    isListening: Boolean,
    isProcessing: Boolean,
    audioLevel: Float
) {
    val infiniteTransition = rememberInfiniteTransition(label = "mic_pulse")
    val pulse by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.16f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    val safeLevel = if (audioLevel.isFinite()) audioLevel.coerceIn(0f, 1f) else 0f
    val dynamicScale = when {
        isListening -> (pulse + safeLevel * 0.14f).let { if (it.isFinite()) it.coerceIn(0.95f, 1.35f) else 1f }
        isProcessing -> 1.05f
        else -> 1f
    }

    Box(
        modifier = Modifier
            .size(44.dp)
            .scale(dynamicScale)
            .background(
                color = if (isListening || isProcessing) Color.White.copy(alpha = 0.22f) else Color(0xFF6750A4),
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.Mic,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(22.dp)
        )
    }
}
