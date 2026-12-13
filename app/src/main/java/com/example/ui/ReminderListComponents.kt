package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.Reminder
import com.example.util.DateFormatters
import java.util.Calendar
import java.util.Locale

private val ES_LOCALE = Locale("es", "ES")

private val DAYS_ABBR_MAP = mapOf(
    2 to "L",
    3 to "M",
    4 to "M",
    5 to "J",
    6 to "V",
    7 to "S",
    1 to "D"
)

private val WEEKLY_DAY_SORT_COMPARATOR = compareBy<Int> { if (it == 1) 7 else it - 1 }

data class DayReminderGroup(
    val dayStartMillis: Long,
    val year: Int,
    val title: String,
    val reminders: List<Reminder>
)

fun getMonthAbbr(monthIndex: Int): String {
    return when (monthIndex) {
        Calendar.JANUARY -> "Ene"
        Calendar.FEBRUARY -> "Feb"
        Calendar.MARCH -> "Mar"
        Calendar.APRIL -> "Abr"
        Calendar.MAY -> "May"
        Calendar.JUNE -> "Jun"
        Calendar.JULY -> "Jul"
        Calendar.AUGUST -> "Ago"
        Calendar.SEPTEMBER -> "Sep"
        Calendar.OCTOBER -> "Oct"
        Calendar.NOVEMBER -> "Nov"
        Calendar.DECEMBER -> "Dic"
        else -> ""
    }
}

fun getDayOfWeekName(dayOfWeek: Int, capitalize: Boolean): String {
    val name = when (dayOfWeek) {
        Calendar.MONDAY -> "lunes"
        Calendar.TUESDAY -> "martes"
        Calendar.WEDNESDAY -> "miércoles"
        Calendar.THURSDAY -> "jueves"
        Calendar.FRIDAY -> "viernes"
        Calendar.SATURDAY -> "sábado"
        Calendar.SUNDAY -> "domingo"
        else -> ""
    }
    return if (capitalize) {
        name.replaceFirstChar { if (it.isLowerCase()) it.titlecase(ES_LOCALE) else it.toString() }
    } else {
        name
    }
}

fun formatDayGroupTitle(dayStartMillis: Long): String {
    val cal = Calendar.getInstance()
    cal.set(Calendar.HOUR_OF_DAY, 0)
    cal.set(Calendar.MINUTE, 0)
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)
    val todayYear = cal.get(Calendar.YEAR)
    val todayDay = cal.get(Calendar.DAY_OF_YEAR)

    cal.add(Calendar.DAY_OF_YEAR, 1)
    val tomorrowYear = cal.get(Calendar.YEAR)
    val tomorrowDay = cal.get(Calendar.DAY_OF_YEAR)

    cal.add(Calendar.DAY_OF_YEAR, -2)
    val yesterdayYear = cal.get(Calendar.YEAR)
    val yesterdayDay = cal.get(Calendar.DAY_OF_YEAR)

    return formatDayGroupTitleWithRef(
        dayStartMillis = dayStartMillis,
        cal = cal,
        todayYear = todayYear,
        todayDay = todayDay,
        tomorrowYear = tomorrowYear,
        tomorrowDay = tomorrowDay,
        yesterdayYear = yesterdayYear,
        yesterdayDay = yesterdayDay
    )
}

private fun formatDayGroupTitleWithRef(
    dayStartMillis: Long,
    cal: Calendar,
    todayYear: Int,
    todayDay: Int,
    tomorrowYear: Int,
    tomorrowDay: Int,
    yesterdayYear: Int,
    yesterdayDay: Int
): String {
    cal.timeInMillis = dayStartMillis
    val remYear = cal.get(Calendar.YEAR)
    val remDay = cal.get(Calendar.DAY_OF_YEAR)
    val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
    val dayOfMonth = cal.get(Calendar.DAY_OF_MONTH)
    val monthAbbr = getMonthAbbr(cal.get(Calendar.MONTH))

    return when {
        remYear == todayYear && remDay == todayDay -> {
            "Hoy ${getDayOfWeekName(dayOfWeek, false)} $dayOfMonth $monthAbbr"
        }
        remYear == tomorrowYear && remDay == tomorrowDay -> {
            "Mañana ${getDayOfWeekName(dayOfWeek, false)} $dayOfMonth $monthAbbr"
        }
        remYear == yesterdayYear && remDay == yesterdayDay -> {
            "Ayer ${getDayOfWeekName(dayOfWeek, false)} $dayOfMonth $monthAbbr"
        }
        else -> {
            "${getDayOfWeekName(dayOfWeek, true)} $dayOfMonth $monthAbbr"
        }
    }
}

fun groupRemindersByDay(
    reminders: List<Reminder>,
    ascending: Boolean = true
): List<DayReminderGroup> {
    if (reminders.isEmpty()) return emptyList()

    val cal = Calendar.getInstance()
    val groupsMap = LinkedHashMap<Long, MutableList<Reminder>>()

    for (reminder in reminders) {
        cal.timeInMillis = reminder.dateTimeMillis
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val dayKey = cal.timeInMillis
        groupsMap.getOrPut(dayKey) { mutableListOf() }.add(reminder)
    }

    val sortedKeys = if (ascending) {
        groupsMap.keys.sorted()
    } else {
        groupsMap.keys.sortedDescending()
    }

    // Compute relative day references once per grouping pass
    cal.timeInMillis = System.currentTimeMillis()
    cal.set(Calendar.HOUR_OF_DAY, 0)
    cal.set(Calendar.MINUTE, 0)
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)
    val todayYear = cal.get(Calendar.YEAR)
    val todayDay = cal.get(Calendar.DAY_OF_YEAR)

    cal.add(Calendar.DAY_OF_YEAR, 1)
    val tomorrowYear = cal.get(Calendar.YEAR)
    val tomorrowDay = cal.get(Calendar.DAY_OF_YEAR)

    cal.add(Calendar.DAY_OF_YEAR, -2)
    val yesterdayYear = cal.get(Calendar.YEAR)
    val yesterdayDay = cal.get(Calendar.DAY_OF_YEAR)

    return sortedKeys.map { dayStartMillis ->
        val dayReminders = groupsMap[dayStartMillis] ?: emptyList()
        val sortedReminders = if (ascending) {
            dayReminders.sortedBy { it.dateTimeMillis }
        } else {
            dayReminders.sortedByDescending { it.dateTimeMillis }
        }
        cal.timeInMillis = dayStartMillis
        val year = cal.get(Calendar.YEAR)
        val title = formatDayGroupTitleWithRef(
            dayStartMillis = dayStartMillis,
            cal = cal,
            todayYear = todayYear,
            todayDay = todayDay,
            tomorrowYear = tomorrowYear,
            tomorrowDay = tomorrowDay,
            yesterdayYear = yesterdayYear,
            yesterdayDay = yesterdayDay
        )
        DayReminderGroup(
            dayStartMillis = dayStartMillis,
            year = year,
            title = title,
            reminders = sortedReminders
        )
    }
}

fun formatRecurrenceDescriptor(reminder: Reminder): String {
    return when (reminder.recurrenceType) {
        "DAILY" -> {
            if (reminder.recurrenceTimes.isNotBlank() && reminder.recurrenceTimes.contains(",")) {
                "Diario (${reminder.recurrenceTimes})"
            } else {
                "Diario"
            }
        }
        "WEEKLY" -> {
            val parts = reminder.recurrenceTimes.split(",").map { it.trim() }
            val hasDaySpecific = parts.any { it.contains("-") }

            if (hasDaySpecific) {
                val timeToDays = LinkedHashMap<String, MutableList<Int>>()
                for (part in parts) {
                    if (part.contains("-")) {
                        val subParts = part.split("-")
                        if (subParts.size == 2) {
                            val dayNum = subParts[0].toIntOrNull()
                            val timeStr = subParts[1]
                            if (dayNum != null && timeStr.contains(":")) {
                                timeToDays.getOrPut(timeStr) { mutableListOf() }.add(dayNum)
                            }
                        }
                    }
                }
                if (timeToDays.isNotEmpty()) {
                    val groupStrings = timeToDays.map { (timeStr, days) ->
                        val sortedDays = days.sortedWith(WEEKLY_DAY_SORT_COMPARATOR)
                        val daysAbbrev = sortedDays.mapNotNull { DAYS_ABBR_MAP[it] }.joinToString(",")
                        "$daysAbbrev: $timeStr"
                    }
                    "Semanal (${groupStrings.joinToString("; ")})"
                } else {
                    "Semanal"
                }
            } else {
                val daysList = reminder.recurrenceDaysOfWeek.split(",")
                    .mapNotNull { it.trim().toIntOrNull() }
                    .mapNotNull { DAYS_ABBR_MAP[it] }
                val daysStr = if (daysList.isNotEmpty()) daysList.joinToString(",") else ""
                val timeText = if (reminder.recurrenceTimes.isNotBlank()) {
                    if (reminder.recurrenceTimes.contains(",")) " [${reminder.recurrenceTimes}]"
                    else if (daysStr.isNotEmpty()) ": ${reminder.recurrenceTimes}"
                    else " (${reminder.recurrenceTimes})"
                } else ""
                if (daysStr.isNotEmpty()) "Semanal ($daysStr$timeText)" else "Semanal$timeText"
            }
        }
        "MONTHLY" -> "Mensual (Día ${reminder.recurrenceDayOfMonth})"
        else -> ""
    }
}

@Composable
fun ReminderItemRow(
    reminder: Reminder,
    onToggleCompletion: () -> Unit,
    onDelete: () -> Unit,
    onEdit: () -> Unit
) {
    var showDeleteConfirmation by remember { mutableStateOf(false) }

    val formattedHourText = remember(reminder.dateTimeMillis) {
        DateFormatters.formatTime(reminder.dateTimeMillis)
    }

    val recurrenceDescriptor = remember(
        reminder.recurrenceType,
        reminder.recurrenceDaysOfWeek,
        reminder.recurrenceDayOfMonth,
        reminder.recurrenceTimes
    ) {
        formatRecurrenceDescriptor(reminder)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onEdit() }
            .testTag("reminder_row_${reminder.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = formattedHourText,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = if (reminder.isCompleted) Color(0xFF1D1B20).copy(alpha = 0.4f) else Color(0xFF1D1B20),
            textDecoration = if (reminder.isCompleted) TextDecoration.LineThrough else TextDecoration.None,
            modifier = Modifier.width(52.dp)
        )

        Spacer(modifier = Modifier.width(8.dp))

        Box(
            modifier = Modifier
                .width(1.5.dp)
                .height(32.dp)
                .background(Color(0xFFCAC4D0).copy(alpha = 0.7f))
        )

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = reminder.title,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                color = if (reminder.isCompleted) Color(0xFF1D1B20).copy(alpha = 0.45f) else Color(0xFF1D1B20),
                textDecoration = if (reminder.isCompleted) TextDecoration.LineThrough else TextDecoration.None
            )

            if (reminder.description.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = reminder.description,
                    fontSize = 12.sp,
                    color = Color(0xFF49454F).copy(alpha = 0.8f),
                    maxLines = 1
                )
            }

            if (recurrenceDescriptor.isNotEmpty() || reminder.playAlarmSound) {
                Spacer(modifier = Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (recurrenceDescriptor.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0xFFEDE7F6)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Repeat,
                                    contentDescription = "Recurrente",
                                    tint = Color(0xFF4A148C),
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = recurrenceDescriptor,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF4A148C)
                                )
                            }
                        }
                    }

                    if (reminder.playAlarmSound) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0xFFE8DEF8),
                            modifier = Modifier.testTag("alarm_badge_${reminder.id}")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AlarmOn,
                                    contentDescription = "Con sonido de alarma",
                                    tint = Color(0xFF21005D),
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = "Alarma",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF21005D)
                                )
                            }
                        }
                    }
                }
            }

            if (reminder.imageUris.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                ImageThumbnailsStrip(
                    encodedImageUris = reminder.imageUris,
                    thumbnailSize = 52
                )
            }
        }

        Spacer(modifier = Modifier.width(6.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            IconButton(
                onClick = onEdit,
                modifier = Modifier
                    .size(32.dp)
                    .testTag("edit_reminder_${reminder.id}")
            ) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = "Editar",
                    tint = Color(0xFF6750A4),
                    modifier = Modifier.size(18.dp)
                )
            }

            IconButton(
                onClick = { showDeleteConfirmation = true },
                modifier = Modifier
                    .size(32.dp)
                    .testTag("delete_reminder_${reminder.id}")
            ) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Eliminar",
                    tint = Color(0xFFE53935),
                    modifier = Modifier.size(18.dp)
                )
            }

            IconButton(
                onClick = onToggleCompletion,
                modifier = Modifier
                    .size(32.dp)
                    .testTag("toggle_reminder_${reminder.id}")
            ) {
                Icon(
                    imageVector = if (reminder.isCompleted) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    contentDescription = if (reminder.isCompleted) "Marcar como pendiente" else "Completar",
                    tint = if (reminder.isCompleted) Color(0xFF4CAF50) else Color(0xFF9E9E9E),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }

    if (showDeleteConfirmation) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmation = false },
            title = {
                Text(
                    text = "¿Eliminar recordatorio?",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = Color(0xFF1D1B20)
                )
            },
            text = {
                Text(
                    text = "Esta acción no se puede deshacer. ¿Estás seguro de que quieres eliminar el recordatorio \"${reminder.title}\"?",
                    fontSize = 14.sp,
                    color = Color(0xFF49454F)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirmation = false
                        onDelete()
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
                    Text("Cancelar", color = Color(0xFF6750A4), fontWeight = FontWeight.SemiBold)
                }
            },
            containerColor = Color(0xFFFEF7FF),
            shape = RoundedCornerShape(20.dp)
        )
    }
}

@Composable
fun YearDivider(year: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp, horizontal = 4.dp)
            .testTag("year_divider_$year"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(Color(0xFFCAC4D0).copy(alpha = 0.5f))
        )
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF6750A4),
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Event,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "$year",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    letterSpacing = 0.5.sp
                )
            }
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .background(Color(0xFFCAC4D0).copy(alpha = 0.5f))
        )
    }
}

@Composable
fun DayGroupCard(
    dayGroup: DayReminderGroup,
    onToggleCompletion: (Reminder) -> Unit,
    onDelete: (Reminder) -> Unit,
    onEdit: (Reminder) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("day_group_card_${dayGroup.dayStartMillis}"),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color.White
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.5.dp),
        border = BorderStroke(1.dp, Color(0xFFECE6F0))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Surface(
                color = Color(0xFFF3EDF7),
                shape = RoundedCornerShape(
                    topStart = 22.dp,
                    topEnd = 22.dp
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("day_group_header_${dayGroup.dayStartMillis}")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.CalendarToday,
                        contentDescription = null,
                        tint = Color(0xFF6750A4),
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = dayGroup.title,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF1D1B20)
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFFE8DEF8)
                    ) {
                        Text(
                            text = "${dayGroup.reminders.size} ${if (dayGroup.reminders.size == 1) "recordatorio" else "recordatorios"}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF6750A4),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                dayGroup.reminders.forEach { reminder ->
                    key(reminder.id) {
                        ReminderItemRow(
                            reminder = reminder,
                            onToggleCompletion = { onToggleCompletion(reminder) },
                            onDelete = { onDelete(reminder) },
                            onEdit = { onEdit(reminder) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun RemindersList(
    filteredReminders: List<Reminder>,
    emptyStateMessage: String,
    onAddReminderClick: () -> Unit,
    onEditReminderClick: (Reminder) -> Unit,
    viewModel: ReminderViewModel,
    isHistory: Boolean = false
) {
    if (filteredReminders.isEmpty()) {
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
                        .size(64.dp)
                        .background(
                            Color(0xFF6750A4).copy(alpha = 0.08f),
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.NotificationAdd,
                        contentDescription = "Agregar",
                        tint = Color(0xFF6750A4),
                        modifier = Modifier.size(32.dp)
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "Sin recordatorios",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = Color(0xFF1D1B20)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = emptyStateMessage,
                    textAlign = TextAlign.Center,
                    fontSize = 13.sp,
                    color = Color(0xFF49454F).copy(alpha = 0.7f)
                )
            }
        }
    } else {
        val dayGroups = remember(filteredReminders, isHistory) {
            groupRemindersByDay(filteredReminders, ascending = !isHistory)
        }
        val currentYear = remember { DateFormatters.getYear(System.currentTimeMillis()) }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 168.dp)
        ) {
            dayGroups.forEachIndexed { index, dayGroup ->
                val showYearDivider = if (index == 0) {
                    dayGroup.year != currentYear
                } else {
                    dayGroup.year != dayGroups[index - 1].year
                }

                if (showYearDivider) {
                    item(
                        key = "year_divider_${dayGroup.year}_$index",
                        contentType = "year_divider"
                    ) {
                        YearDivider(year = dayGroup.year)
                    }
                }

                item(
                    key = "day_group_${dayGroup.dayStartMillis}",
                    contentType = "day_group"
                ) {
                    DayGroupCard(
                        dayGroup = dayGroup,
                        onToggleCompletion = { reminder -> viewModel.toggleReminderCompletion(reminder) },
                        onDelete = { reminder -> viewModel.deleteReminder(reminder) },
                        onEdit = { reminder -> onEditReminderClick(reminder) }
                    )
                }
            }
        }
    }
}

@Composable
fun ReminderCard(
    reminder: Reminder,
    onToggleCompletion: () -> Unit,
    onDelete: () -> Unit,
    onEdit: () -> Unit
) {
    var showDeleteConfirmation by remember { mutableStateOf(false) }

    val recurrenceDescriptor = remember(
        reminder.recurrenceType,
        reminder.recurrenceDaysOfWeek,
        reminder.recurrenceDayOfMonth,
        reminder.recurrenceTimes
    ) {
        when (reminder.recurrenceType) {
            "DAILY" -> {
                if (reminder.recurrenceTimes.isNotBlank() && reminder.recurrenceTimes.contains(",")) {
                    "Diario (${reminder.recurrenceTimes})"
                } else {
                    "Diario"
                }
            }
            "WEEKLY" -> {
                val parts = reminder.recurrenceTimes.split(",").map { it.trim() }
                val hasDaySpecific = parts.any { it.contains("-") }

                if (hasDaySpecific) {
                    val timeToDays = LinkedHashMap<String, MutableList<Int>>()
                    for (part in parts) {
                        if (part.contains("-")) {
                            val subParts = part.split("-")
                            if (subParts.size == 2) {
                                val dayNum = subParts[0].toIntOrNull()
                                val timeStr = subParts[1]
                                if (dayNum != null && timeStr.contains(":")) {
                                    timeToDays.getOrPut(timeStr) { mutableListOf() }.add(dayNum)
                                }
                            }
                        }
                    }
                    if (timeToDays.isNotEmpty()) {
                        val groupStrings = timeToDays.map { (timeStr, days) ->
                            val sortedDays = days.sortedWith(WEEKLY_DAY_SORT_COMPARATOR)
                            val daysAbbrev = sortedDays.mapNotNull { DAYS_ABBR_MAP[it] }.joinToString(",")
                            "$daysAbbrev: $timeStr"
                        }
                        "Semanal (${groupStrings.joinToString("; ")})"
                    } else {
                        "Semanal"
                    }
                } else {
                    val daysList = reminder.recurrenceDaysOfWeek.split(",")
                        .mapNotNull { it.trim().toIntOrNull() }
                        .mapNotNull { DAYS_ABBR_MAP[it] }
                    val daysStr = if (daysList.isNotEmpty()) daysList.joinToString(",") else ""
                    val timesStr = if (reminder.recurrenceTimes.isNotBlank() && reminder.recurrenceTimes.contains(",")) " [${reminder.recurrenceTimes}]" else ""
                    if (daysStr.isNotEmpty()) "Semanal ($daysStr)$timesStr" else "Semanal$timesStr"
                }
            }
            "MONTHLY" -> "Mensual (Día ${reminder.recurrenceDayOfMonth})"
            else -> ""
        }
    }

    val relativeDayLabel = remember(reminder.dateTimeMillis) {
        DateFormatters.getRelativeDayLabel(reminder.dateTimeMillis)
    }

    val formattedHourText = remember(reminder.dateTimeMillis) {
        DateFormatters.formatTime(reminder.dateTimeMillis)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onEdit() }
            .testTag("reminder_card_${reminder.id}"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(0xFFF3EDF7)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.width(55.dp)
            ) {
                Text(
                    text = relativeDayLabel,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF6750A4),
                    letterSpacing = 0.8.sp,
                    textDecoration = if (reminder.isCompleted) TextDecoration.LineThrough else TextDecoration.None
                )
                Text(
                    text = formattedHourText,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF1D1B20),
                    textDecoration = if (reminder.isCompleted) TextDecoration.LineThrough else TextDecoration.None
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(34.dp)
                    .background(Color(0xFFCAC4D0))
            )

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = reminder.title,
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp,
                    color = if (reminder.isCompleted) Color(0xFF1D1B20).copy(alpha = 0.5f) else Color(0xFF1D1B20),
                    textDecoration = if (reminder.isCompleted) TextDecoration.LineThrough else TextDecoration.None
                )
                if (reminder.description.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = reminder.description,
                        fontSize = 12.sp,
                        color = Color(0xFF49454F).copy(alpha = 0.8f),
                        maxLines = 1
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (recurrenceDescriptor.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .background(Color(0xFFEADDFF), RoundedCornerShape(4.dp))
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Repeat,
                                    contentDescription = "Recurrente",
                                    tint = Color(0xFF21005D),
                                    modifier = Modifier.size(10.dp)
                                )
                                Text(
                                    text = recurrenceDescriptor,
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF21005D)
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .background(
                                if (reminder.includeOnHolidays) Color(0xFFEDE7F6) else Color(0xFFFFF3E0),
                                RoundedCornerShape(4.dp)
                            )
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = if (reminder.includeOnHolidays) "🇨🇴 Con festivos" else "🇨🇴 Sin festivos",
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (reminder.includeOnHolidays) Color(0xFF4A148C) else Color(0xFFE65100)
                        )
                    }

                    if (reminder.playAlarmSound) {
                        Box(
                            modifier = Modifier
                                .background(Color(0xFFE8DEF8), RoundedCornerShape(4.dp))
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AlarmOn,
                                    contentDescription = "Con sonido de alarma",
                                    tint = Color(0xFF21005D),
                                    modifier = Modifier.size(10.dp)
                                )
                                Text(
                                    text = "Alarma",
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF21005D)
                                )
                            }
                        }
                    }
                }

                if (reminder.imageUris.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    ImageThumbnailsStrip(
                        encodedImageUris = reminder.imageUris,
                        thumbnailSize = 52
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier.size(34.dp).testTag("edit_reminder_${reminder.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Editar",
                        tint = Color(0xFF6750A4).copy(alpha = 0.8f),
                        modifier = Modifier.size(18.dp)
                    )
                }

                IconButton(
                    onClick = { showDeleteConfirmation = true },
                    modifier = Modifier.size(34.dp).testTag("delete_reminder_${reminder.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Eliminar",
                        tint = Color.Red.copy(alpha = 0.6f),
                        modifier = Modifier.size(18.dp)
                    )
                }

                IconButton(
                    onClick = onToggleCompletion,
                    modifier = Modifier.size(34.dp).testTag("toggle_reminder_${reminder.id}")
                ) {
                    Icon(
                        imageVector = if (reminder.isCompleted) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        contentDescription = "Completar",
                        tint = if (reminder.isCompleted) Color(0xFF4CAF50) else Color(0xFF1D1B20).copy(alpha = 0.3f),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }

    if (showDeleteConfirmation) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmation = false },
            title = {
                Text(
                    text = "¿Eliminar recordatorio?",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = Color(0xFF1D1B20)
                )
            },
            text = {
                Text(
                    text = "Esta acción no se puede deshacer. ¿Estás seguro de que quieres eliminar el recordatorio \"${reminder.title}\"?",
                    fontSize = 14.sp,
                    color = Color(0xFF49454F)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirmation = false
                        onDelete()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.Red,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Eliminar", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeleteConfirmation = false }
                ) {
                    Text("Cancelar", color = Color(0xFF6750A4), fontWeight = FontWeight.SemiBold)
                }
            },
            containerColor = Color(0xFFFEF7FF),
            shape = RoundedCornerShape(20.dp)
        )
    }
}

data class CategoryStyle(
    val icon: ImageVector,
    val color: Color
)

fun getCategoryDetails(category: String): CategoryStyle {
    return when (category) {
        "Trabajo" -> CategoryStyle(Icons.Default.Work, Color(0xFF1976D2))
        "Salud" -> CategoryStyle(Icons.Default.Healing, Color(0xFF388E3C))
        "Compras" -> CategoryStyle(Icons.Default.ShoppingCart, Color(0xFFF57C00))
        "Modo Alerta" -> CategoryStyle(Icons.Default.Warning, Color(0xFFD32F2F))
        else -> CategoryStyle(Icons.Default.Notifications, Color(0xFF6750A4))
    }
}
