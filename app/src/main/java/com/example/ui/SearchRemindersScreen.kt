package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.Reminder
import java.text.Normalizer

private val DIACRITICS_REGEX = "\\p{InCombiningDiacriticalMarks}+".toRegex()
private val WHITESPACE_REGEX = "\\s+".toRegex()

/**
 * Normalizes text removing accents, diacritical marks and lowercasing.
 * Enables searching e.g. "audifonos" to match "audífonos".
 */
fun normalizeTextForSearch(text: String): String {
    if (text.isEmpty()) return ""
    val nfd = Normalizer.normalize(text, Normalizer.Form.NFD)
    return nfd.replace(DIACRITICS_REGEX, "").lowercase()
}

private fun buildNormalizedSearchIndex(reminder: Reminder): String {
    val normTitle = normalizeTextForSearch(reminder.title)
    val normDesc = normalizeTextForSearch(reminder.description)
    val holidayTag = if (reminder.includeOnHolidays) "con festivos incluye festivos" else "sin festivos omitir festivos"
    val alarmTag = if (reminder.playAlarmSound) "con alarma sonido alarma" else ""
    return "$normTitle $normDesc $holidayTag $alarmTag"
}

/**
 * Evaluates whether a reminder matches the search query.
 * Splits multi-word queries so every word must be contained in title or description.
 */
fun matchesReminderQuery(reminder: Reminder, query: String): Boolean {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return true

    val normTokens = trimmed.split(WHITESPACE_REGEX)
        .asSequence()
        .filter { it.isNotBlank() }
        .map { normalizeTextForSearch(it) }
        .toList()
    if (normTokens.isEmpty()) return true

    val combined = buildNormalizedSearchIndex(reminder)
    return normTokens.all { combined.contains(it) }
}

private data class IndexedReminder(
    val reminder: Reminder,
    val isHistorical: Boolean,
    val normalizedText: String
)

private data class SearchIndexSummary(
    val items: List<IndexedReminder>,
    val upcomingCount: Int,
    val historyCount: Int
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchRemindersScreen(
    reminders: List<Reminder>,
    searchQuery: String,
    searchScopeTab: String,
    onSearchScopeTabChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    currentTimeMillis: Long,
    onEditReminderClick: (Reminder) -> Unit,
    viewModel: ReminderViewModel
) {
    val summary = remember(reminders, currentTimeMillis) {
        var upcoming = 0
        var history = 0
        val indexed = ArrayList<IndexedReminder>(reminders.size)
        for (reminder in reminders) {
            val isHist = if (reminder.type == "TASK") {
                reminder.isCompleted
            } else {
                reminder.isCompleted || reminder.dateTimeMillis <= currentTimeMillis
            }
            if (isHist) history++ else upcoming++
            indexed.add(
                IndexedReminder(
                    reminder = reminder,
                    isHistorical = isHist,
                    normalizedText = buildNormalizedSearchIndex(reminder)
                )
            )
        }
        SearchIndexSummary(indexed, upcoming, history)
    }

    val totalCount = reminders.size

    // Filter by query and scope tab with query tokens normalized only once
    val matchingReminders = remember(summary, searchQuery, searchScopeTab) {
        val trimmed = searchQuery.trim()
        val normTokens = if (trimmed.isEmpty()) {
            emptyList()
        } else {
            trimmed.split(WHITESPACE_REGEX)
                .asSequence()
                .filter { it.isNotBlank() }
                .map { normalizeTextForSearch(it) }
                .toList()
        }

        summary.items.mapNotNull { entry ->
            val matchesScope = when (searchScopeTab) {
                "Próximos" -> !entry.isHistorical
                "Historial" -> entry.isHistorical
                else -> true
            }
            if (!matchesScope) return@mapNotNull null

            if (normTokens.isEmpty() || normTokens.all { entry.normalizedText.contains(it) }) {
                entry.reminder
            } else {
                null
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("search_reminders_screen")
    ) {
        Spacer(modifier = Modifier.height(10.dp))

        // Search scope filter chips: Todos, Próximos, Historial
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = searchScopeTab == "Todos",
                onClick = { onSearchScopeTabChange("Todos") },
                label = { Text("Todos ($totalCount)", fontSize = 12.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Color(0xFFEADDFF),
                    selectedLabelColor = Color(0xFF21005D)
                ),
                modifier = Modifier.testTag("chip_search_scope_todos")
            )
            FilterChip(
                selected = searchScopeTab == "Próximos",
                onClick = { onSearchScopeTabChange("Próximos") },
                label = { Text("Próximos (${summary.upcomingCount})", fontSize = 12.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Color(0xFFEADDFF),
                    selectedLabelColor = Color(0xFF21005D)
                ),
                modifier = Modifier.testTag("chip_search_scope_proximos")
            )
            FilterChip(
                selected = searchScopeTab == "Historial",
                onClick = { onSearchScopeTabChange("Historial") },
                label = { Text("Historial (${summary.historyCount})", fontSize = 12.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Color(0xFFEADDFF),
                    selectedLabelColor = Color(0xFF21005D)
                ),
                modifier = Modifier.testTag("chip_search_scope_historial")
            )
        }

        // Header status indicator
        if (searchQuery.isBlank()) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFFF3EDF7)),
                border = BorderStroke(1.dp, Color(0xFFE8DEF8))
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = Color(0xFF6750A4),
                        modifier = Modifier.size(24.dp)
                    )
                    Column {
                        Text(
                            text = "Búsqueda en título y descripción",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = Color(0xFF1D1B20)
                        )
                        Text(
                            text = "Escribe una palabra o varias palabras para buscar coincidencias.",
                            fontSize = 12.sp,
                            color = Color(0xFF49454F)
                        )
                    }
                }
            }

            Text(
                text = "TODOS LOS RECORDATORIOS (${matchingReminders.size})",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF49454F),
                letterSpacing = 1.sp,
                modifier = Modifier.padding(start = 2.dp, bottom = 8.dp)
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${matchingReminders.size} coincidencia${if (matchingReminders.size == 1) "" else "s"} para \"$searchQuery\"",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF6750A4)
                )
                TextButton(
                    onClick = onClearQuery,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("Limpiar", fontSize = 12.sp, color = Color(0xFF6750A4))
                }
            }
        }

        // Search Results List or Empty State
        if (matchingReminders.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 40.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .background(Color(0xFF6750A4).copy(alpha = 0.08f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.SearchOff,
                            contentDescription = "Sin resultados",
                            tint = Color(0xFF6750A4),
                            modifier = Modifier.size(34.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "No se encontraron recordatorios",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = Color(0xFF1D1B20)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (searchQuery.isNotBlank()) {
                            "No hay recordatorios que coincidan con \"$searchQuery\" en el título ni en la descripción."
                        } else {
                            "No hay recordatorios en esta sección."
                        },
                        textAlign = TextAlign.Center,
                        fontSize = 13.sp,
                        color = Color(0xFF49454F).copy(alpha = 0.8f)
                    )
                    if (searchQuery.isNotBlank()) {
                        Spacer(modifier = Modifier.height(16.dp))
                        OutlinedButton(
                            onClick = onClearQuery,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Borrar búsqueda", fontSize = 13.sp)
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 168.dp)
            ) {
                items(
                    items = matchingReminders,
                    key = { it.id },
                    contentType = { "reminder_card" }
                ) { reminder ->
                    ReminderCard(
                        reminder = reminder,
                        onToggleCompletion = { viewModel.toggleReminderCompletion(reminder) },
                        onDelete = { viewModel.deleteReminder(reminder) },
                        onEdit = { onEditReminderClick(reminder) }
                    )
                }
            }
        }
    }
}
