package dev.lifehub.planner

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lifehub.storage.Entry
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

private val ru = Locale.forLanguageTag("ru")
private val monthTitle = DateTimeFormatter.ofPattern("LLLL yyyy", ru)
internal val dayTitle = DateTimeFormatter.ofPattern("d MMMM yyyy", ru)
private val dayLabel = DateTimeFormatter.ofPattern("EEEE, d MMMM", ru)
internal val clockLabel = DateTimeFormatter.ofPattern("HH:mm")
private val pine @Composable get() = MaterialTheme.colorScheme.primary
private val mint @Composable get() = MaterialTheme.colorScheme.primaryContainer

@Composable
fun Planner(
    rows: List<Entry>,
    onEdit: (Entry) -> Unit,
    onCreate: (LocalDate) -> Unit,
    onToggle: (Entry) -> Unit,
    onBack: () -> Unit,
    dates: List<Due>,
    openDate: (Due) -> Unit,
) {
    BackHandler(onBack = onBack)
    val now by produceState(ZonedDateTime.now()) {
        while (true) {
            delay(30_000)
            value = ZonedDateTime.now()
        }
    }
    val today = now.toLocalDate()
    var epoch by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    val date = LocalDate.ofEpochDay(epoch)
    val groups = remember(rows, now.zone) { rows.groupBy { it.calendarDate(now.zone) } }
    val due = remember(dates) { dates.groupBy { it.date } }
    val events = groups[date].orEmpty().sortedWith(compareBy<Entry> { it.completed }.thenBy { it.dueAt })
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("Назад") }
                Text("Календарь", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = { epoch = today.toEpochDay() }) { Text("Сегодня") }
            }
        }
        item {
            CalendarGrid(date, today, groups, due.keys) { epoch = it.toEpochDay() }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(date.format(dayLabel).replaceFirstChar { it.uppercase() }, Modifier.weight(1f),
                    fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Button({ onCreate(date) }) { Text("+ Добавить") }
            }
        }
        items(due[date].orEmpty(), key = { it.id }) { row ->
            OutlinedCard(onClick = { openDate(row) }, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text(row.label)
                    Text("Срок · без сигнала", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (events.isEmpty() && due[date].isNullOrEmpty()) item {
            Text("На этот день пока ничего не запланировано", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(events, key = { it.id }) { event ->
            val at = event.dueAt?.let { Instant.ofEpochMilli(it).atZone(now.zone) }
            val overdue = !event.completed && (date < today || at?.isBefore(now) == true)
            val type = when (event.kind) {
                "EVENT", "EVENT_ALERT" -> "Встреча"
                "REMINDER" -> "Напоминание"
                else -> "Дело"
            }
            Surface(onClick = { onEdit(event) }, shape = RoundedCornerShape(18.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(event.completed, { onToggle(event) })
                    Column(Modifier.weight(1f)) {
                        Text(event.title, fontWeight = FontWeight.Medium)
                        Text(type + when {
                            event.completed -> " · Выполнено"
                            overdue -> " · Просрочено"
                            else -> ""
                        }, fontSize = 13.sp, color = if (overdue) MaterialTheme.colorScheme.error else pine)
                    }
                    Text(at?.format(clockLabel) ?: "Весь день", Modifier.padding(8.dp), fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
private fun CalendarGrid(
    date: LocalDate, today: LocalDate, groups: Map<LocalDate?, List<Entry>>, due: Set<LocalDate>, select: (LocalDate) -> Unit,
) {
    Surface(shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ select(date.minusMonths(1)) }, enabled = date.year > 1900 || date.monthValue > 1) {
                    Text("‹", Modifier.semantics { contentDescription = "Предыдущий месяц" }, fontSize = 26.sp)
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(date.format(monthTitle).replaceFirstChar { it.uppercase() },
                        fontWeight = FontWeight.Bold, fontSize = 20.sp)
                }
                IconButton({ select(date.plusMonths(1)) }, enabled = date.year < 9999 || date.monthValue < 12) {
                    Text("›", Modifier.semantics { contentDescription = "Следующий месяц" }, fontSize = 26.sp)
                }
            }
            Row {
                listOf("Пн","Вт","Ср","Чт","Пт","Сб","Вс").forEach { name ->
                    Box(Modifier.weight(1f).padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                        Text(name, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            val month = YearMonth.from(date)
            remember(month) { monthGrid(month) }.forEach { week ->
                Row {
                    week.forEach { day ->
                        if (day == null) Spacer(Modifier.weight(1f))
                        else {
                            val active = day == date
                            val count = groups[day].orEmpty().size + if (day in due) 1 else 0
                            val color = if (active) MaterialTheme.colorScheme.onPrimary else pine
                            Box(Modifier.weight(1f).heightIn(min = 46.dp)
                                .clickable { select(day) }
                                .semantics {
                                    selected = active
                                    contentDescription = day.format(dayTitle) + ", записей — $count"
                                }, contentAlignment = Alignment.Center) {
                                Column(Modifier.fillMaxWidth().padding(1.dp)
                                    .background(if (active) pine else if (day == today) mint else Color.Transparent,
                                        RoundedCornerShape(14.dp))
                                    .padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(day.dayOfMonth.toString(), color = color, fontSize = 15.sp)
                                    Spacer(Modifier.size(5.dp).background(if (count > 0) color else Color.Transparent, CircleShape))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
