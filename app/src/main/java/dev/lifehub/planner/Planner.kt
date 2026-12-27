package dev.lifehub.planner

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lifehub.storage.DayOverride
import dev.lifehub.storage.LifeDatabase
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
    db: LifeDatabase,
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
    val dao = remember(db) { db.household() }
    val schedule by remember(dao) { dao.schedule() }.collectAsStateWithLifecycle(null)
    val exceptions by remember(dao) { dao.overrides() }.collectAsStateWithLifecycle(emptyList())
    val rule = schedule ?: weekdaySchedule(today)
    val edits = remember(exceptions) { exceptions.associateBy { it.day } }
    val month = YearMonth.from(date)
    val shiftsByDate = remember(rule, edits) { ShiftCalendar(rule, edits) }
    val days = remember(month, shiftsByDate) { shiftsByDate.month(month) }
    val workTime = remember(days, shiftsByDate) {
        plannedTime(days, shiftsByDate.day(month.atDay(1).minusDays(1)).window)
    }
    val next = remember(now, shiftsByDate) { shiftsByDate.nearby(now) }
    val shifts = days.values.count { it.working }
    var options by remember { mutableStateOf(false) }
    var editDay by remember { mutableStateOf(false) }
    if (options) WorkOptions(rule, date, { options = false }) { dao.saveSchedule(it) }
    if (editDay) DayOptions(date, days.getValue(date), { editDay = false }) { status,times ->
        if (status == null) dao.clearOverride(epoch)
        else dao.setOverride(DayOverride(day = epoch, status = status, times = times))
    }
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
            Surface(onClick = { options = true }, modifier = Modifier.fillMaxWidth(),
                color = mint, contentColor = MaterialTheme.colorScheme.onPrimaryContainer, shape = RoundedCornerShape(18.dp)) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("График · " + rule.summary(), fontWeight = FontWeight.SemiBold)
                        Text("Смен за месяц · $shifts   Отдых · ${days.size - shifts}", style = MaterialTheme.typography.bodySmall)
                        workTime?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    }
                    Text("Настроить", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        item { WagePanel(db,shiftsByDate,month,now) }
        if (next != null) item {
            OutlinedCard(onClick = { epoch = next.day.toEpochDay() }, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(next.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text("›", fontSize = 20.sp, color = pine)
                }
            }
        }
        item {
            CalendarGrid(date, today, groups, due.keys, days) { epoch = it.toEpochDay() }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(date.format(dayLabel).replaceFirstChar { it.uppercase() }, Modifier.weight(1f),
                    fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Button({ onCreate(date) }) { Text("+ Добавить") }
            }
        }
        item {
            val state = days.getValue(date)
            Surface(onClick = { editDay = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                color = if (state.holiday != null) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surface,
                contentColor = if (state.holiday != null) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val carry = shiftsByDate.day(date.minusDays(1)).window?.takeIf { it.afterMidnight > 0 }
                    val label = if (carry != null) state.label + "\nПредыдущая смена до " + carry.end.format(clockLabel)
                        else state.label
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text("Изменить день", style = MaterialTheme.typography.labelLarge)
                }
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
    date: LocalDate, today: LocalDate, groups: Map<LocalDate?, List<Entry>>, due: Set<LocalDate>,
    days: Map<LocalDate, ShiftDay>, select: (LocalDate) -> Unit,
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
                            val state = days.getValue(day)
                            val colors = MaterialTheme.colorScheme
                            val color = when {
                                active -> colors.onPrimary
                                state.holiday != null -> colors.onErrorContainer
                                !state.working -> colors.onSurfaceVariant
                                else -> pine
                            }
                            val fill = when {
                                active -> pine
                                state.holiday != null -> colors.errorContainer
                                !state.working -> colors.surfaceVariant
                                else -> Color.Transparent
                            }
                            val shape = RoundedCornerShape(14.dp)
                            Box(Modifier.weight(1f).heightIn(min = 46.dp)
                                .clickable { select(day) }
                                .semantics {
                                    selected = active
                                    contentDescription = day.format(dayTitle) + ", ${state.label}, записей — $count"
                                }, contentAlignment = Alignment.Center) {
                                Column(Modifier.fillMaxWidth().padding(1.dp)
                                    .background(fill, shape)
                                    .then(if (day == today) Modifier.border(1.dp, pine, shape) else Modifier)
                                    .padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(day.dayOfMonth.toString(), color = color, fontSize = 15.sp)
                                    Row(verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                        if (!state.working) Spacer(Modifier.width(10.dp).height(2.dp).background(color, CircleShape))
                                        if (count > 0 || state.working) Spacer(Modifier.size(5.dp)
                                            .background(if (count > 0) color else Color.Transparent, CircleShape))
                                        else Spacer(Modifier.height(5.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                Text("— Выходной", style = MaterialTheme.typography.labelSmall)
                Text("Праздник", Modifier.background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(8.dp))
                    .padding(horizontal = 6.dp, vertical = 3.dp), color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.labelSmall)
                Text("● Записи", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}