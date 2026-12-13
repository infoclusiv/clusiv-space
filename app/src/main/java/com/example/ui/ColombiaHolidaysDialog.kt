package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Event
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.util.ColombiaHolidays
import com.example.util.ColombianHoliday
import com.example.util.DateFormatters
import java.util.Calendar

@Composable
fun ColombiaHolidaysDialog(
    initialYear: Int = DateFormatters.getYear(System.currentTimeMillis()),
    onDismiss: () -> Unit
) {
    var displayYear by remember { mutableStateOf(initialYear) }
    val holidays = remember(displayYear) {
        ColombiaHolidays.getCachedHolidays(displayYear)
    }

    val todayStartMillis = remember {
        DateFormatters.getDayStartMillis(System.currentTimeMillis())
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.85f)
                .testTag("colombia_holidays_dialog"),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFFFEF7FF)),
            elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp)
            ) {
                // Header with Flag and Close
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(text = "🇨🇴", fontSize = 24.sp)
                        Column {
                            Text(
                                text = "Días Festivos en Colombia",
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp,
                                color = Color(0xFF1D1B20)
                            )
                            Text(
                                text = "Ley 51 de 1983 (Ley Emiliani)",
                                fontSize = 11.5.sp,
                                color = Color(0xFF49454F)
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("close_holidays_dialog")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Cerrar",
                            tint = Color(0xFF49454F)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Year selector
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFFF3EDF7),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { displayYear -= 1 },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Año anterior",
                                tint = Color(0xFF6750A4),
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        Text(
                            text = "Año $displayYear  •  ${holidays.size} Festivos",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF1D1B20)
                        )

                        IconButton(
                            onClick = { displayYear += 1 },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = "Año siguiente",
                                tint = Color(0xFF6750A4),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Scrollable list of all holidays
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        items = holidays,
                        key = { "${it.year}_${it.month}_${it.dayOfMonth}" },
                        contentType = { "holiday_item" }
                    ) { holiday ->
                        HolidayItemRow(holiday = holiday, todayStartMillis = todayStartMillis)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Footer button
                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF6750A4),
                        contentColor = Color.White
                    )
                ) {
                    Text("Cerrar", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun HolidayItemRow(holiday: ColombianHoliday, todayStartMillis: Long) {
    val dayName = remember(holiday.dateMillis) {
        getDayOfWeekSpanishName(DateFormatters.getDayOfWeek(holiday.dateMillis))
    }
    val monthName = remember(holiday.month) { getMonthNameSpanish(holiday.month) }
    val isToday = holiday.dateMillis == todayStartMillis

    val categoryTag = remember(holiday.name) {
        when (holiday.name) {
            "Año Nuevo", "Día del Trabajo", "Día de la Independencia",
            "Batalla de Boyacá", "Inmaculada Concepción", "Navidad" -> "Fecha fija"
            "Jueves Santo", "Viernes Santo" -> "Semana Santa"
            else -> "Ley Emiliani (Lunes)"
        }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isToday) Color(0xFFFFF8E1) else Color.White,
        border = BorderStroke(
            1.dp,
            if (isToday) Color(0xFFFFB300) else Color(0xFFECE6F0)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Day badge
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isToday) Color(0xFFFFE082) else Color(0xFFEDE7F6),
                modifier = Modifier.size(46.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Text(
                        text = "${holiday.dayOfMonth}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = if (isToday) Color(0xFFE65100) else Color(0xFF6750A4)
                    )
                    Text(
                        text = monthName.take(3).uppercase(),
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.sp,
                        color = if (isToday) Color(0xFFE65100) else Color(0xFF6750A4)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Details
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = holiday.name,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = Color(0xFF1D1B20)
                    )
                    if (isToday) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = Color(0xFFFF8F00)
                        ) {
                            Text(
                                text = "HOY",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "$dayName, ${holiday.dayOfMonth} de $monthName",
                        fontSize = 12.sp,
                        color = Color(0xFF49454F)
                    )
                    Text(
                        text = "•",
                        fontSize = 12.sp,
                        color = Color(0xFFCAC4D0)
                    )
                    Text(
                        text = categoryTag,
                        fontSize = 10.5.sp,
                        color = Color(0xFF6750A4),
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

private fun getMonthNameSpanish(month: Int): String {
    return when (month) {
        Calendar.JANUARY -> "Enero"
        Calendar.FEBRUARY -> "Febrero"
        Calendar.MARCH -> "Marzo"
        Calendar.APRIL -> "Abril"
        Calendar.MAY -> "Mayo"
        Calendar.JUNE -> "Junio"
        Calendar.JULY -> "Julio"
        Calendar.AUGUST -> "Agosto"
        Calendar.SEPTEMBER -> "Septiembre"
        Calendar.OCTOBER -> "Octubre"
        Calendar.NOVEMBER -> "Noviembre"
        Calendar.DECEMBER -> "Diciembre"
        else -> ""
    }
}

private fun getDayOfWeekSpanishName(dayOfWeek: Int): String {
    return when (dayOfWeek) {
        Calendar.MONDAY -> "Lunes"
        Calendar.TUESDAY -> "Martes"
        Calendar.WEDNESDAY -> "Miércoles"
        Calendar.THURSDAY -> "Jueves"
        Calendar.FRIDAY -> "Viernes"
        Calendar.SATURDAY -> "Sábado"
        Calendar.SUNDAY -> "Domingo"
        else -> ""
    }
}
