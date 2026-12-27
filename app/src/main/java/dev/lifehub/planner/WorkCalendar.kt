package dev.lifehub.planner

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.lifehub.storage.DayOverride
import dev.lifehub.storage.WorkSchedule
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val WEEK = "1111100"
private fun LocalDate.monday() = with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
internal fun weekdaySchedule(date: LocalDate) = WorkSchedule(
    anchor = date.monday().toEpochDay(), pattern = WEEK, holidays = true
)

private fun WorkSchedule.weekdays() =
    pattern == WEEK && LocalDate.ofEpochDay(anchor).dayOfWeek == DayOfWeek.MONDAY

internal fun WorkSchedule.summary(): String {
    val shifts = pattern.takeWhile { it == '1' }.length
    return when {
        shifts == pattern.length -> "Каждый день"
        shifts == 0 && '1' !in pattern -> "Без смен"
        shifts > 0 && '1' !in pattern.drop(shifts) -> "$shifts/${pattern.length - shifts}"
        else -> "Свой цикл · ${pattern.length} дн."
    }
}

internal data class ShiftDay(val working: Boolean, val holiday: String?, val manual: Boolean, val window: ShiftWindow?) {
    val status get() = if (working) "Рабочий день" else "Выходной"
    val label get() = listOfNotNull(status, window?.label, holiday, "Вручную".takeIf { manual }).joinToString(" · ")
}

internal class ShiftCalendar(private val rule: WorkSchedule, private val overrides: Map<Long, DayOverride>) {
    private val slots = rule.windows()
    private val standard = rule.weekdays()

    fun month(month: YearMonth) = (1..month.lengthOfMonth()).associate { n ->
        val date = month.atDay(n)
        date to day(date)
    }

    fun day(date: LocalDate): ShiftDay {
        val day = date.toEpochDay()
        val manual = overrides[day]?.status
        val holiday = russianHoliday(date) ?: "Праздник".takeIf { manual == "HOLIDAY" }
        // Floor modulus also aligns dates before the first known shift.
        val index = Math.floorMod(day - rule.anchor, rule.pattern.length.toLong()).toInt()
        val working = when {
            manual == "WORK" -> true
            manual == "OFF" || manual == "HOLIDAY" -> false
            rule.holidays && standard && russianWorkday(date) -> true
            rule.holidays && holiday != null -> false
            else -> rule.pattern[index] == '1'
        }
        val special = overrides[day]?.times.orEmpty()
        val window = when {
            !working -> null
            special.isNotEmpty() -> ShiftWindow(java.time.LocalTime.parse(special.take(5)), java.time.LocalTime.parse(special.takeLast(5)))
            else -> slots[index]
        }
        return ShiftDay(working, holiday, manual != null, window)
    }
}

@Composable
internal fun DayOptions(
    date: LocalDate, state: ShiftDay, dismiss: () -> Unit, save: suspend (String?,String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var interval by remember(date) { mutableStateOf(WorkSchedule(anchor=date.toEpochDay(),pattern="1",
        times=state.window?.encode().orEmpty())) }
    fun choose(status: String?) {
        if (busy) return
        busy = true
        scope.launch {
            try { save(status,if(status=="WORK") interval.times else ""); dismiss() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { busy = false }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) dismiss() },
        title = { Text(date.format(dayTitle)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(state.label)
                Text("Изменится только этот день. Цикл смен сохранится.", style = MaterialTheme.typography.bodyMedium)
                ShiftTimesEditor(interval, !busy) { interval=it }
                listOf("WORK" to if (interval.times.isEmpty()) "Рабочий день" else "Работа · "+interval.windows().first()?.label, "OFF" to "Выходной", "HOLIDAY" to "Праздник").forEach { (id, label) ->
                    OutlinedButton({ choose(id) }, Modifier.fillMaxWidth(), enabled = !busy) { Text(label) }
                }
                if (state.manual) TextButton({ choose(null) }, enabled = !busy) { Text("Вернуть по графику") }
                if (failed) Text("Проверьте пересечение с соседними сменами и повторите.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(dismiss, enabled = !busy) { Text("Отмена") } }
    )
}

@Composable
internal fun WorkOptions(
    rule: WorkSchedule, date: LocalDate, dismiss: () -> Unit, save: suspend (WorkSchedule) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf(rule) }
    var custom by remember { mutableStateOf(!rule.weekdays() && rule.pattern !in listOf("1100", "11000")) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var sizeApplied by remember { mutableStateOf(true) }
    val start = LocalDate.ofEpochDay(current.anchor)
    val fits = remember(current) { validShiftTimes(current.pattern, current.times) }
    AlertDialog(
        onDismissRequest = { if (!busy) dismiss() },
        title = { Text("График работы") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    listOf("5/2" to WEEK, "2/2" to "1100", "2/3" to "11000", "Свой" to "").forEach { (label, cycle) ->
                        val active = if (cycle.isEmpty()) custom else !custom && current.pattern == cycle
                        FilterChip(active, {
                            if (!active) sizeApplied = true
                            custom = cycle.isEmpty()
                            if (!active && cycle.isNotEmpty()) current = current.repattern(cycle).copy(
                                anchor = (if (cycle == WEEK) date.monday() else date).toEpochDay(),
                                holidays = cycle == WEEK
                            )
                        }, { Text(label) }, enabled = !busy)
                    }
                }
                if (!custom && current.weekdays()) {
                    Text("Рабочие дни с понедельника по пятницу.")
                } else {
                    Text("Первый день цикла", style = MaterialTheme.typography.labelLarge)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ current = current.copy(anchor = current.anchor - 1) },
                            enabled = !busy && start > LocalDate.of(1900, 1, 1)) {
                            Text("−", Modifier.semantics { contentDescription = "На день раньше" })
                        }
                        Text(start.format(dayTitle), Modifier.weight(1f))
                        IconButton({ current = current.copy(anchor = current.anchor + 1) },
                            enabled = !busy && start < LocalDate.of(9999, 12, 31)) {
                            Text("+", Modifier.semantics { contentDescription = "На день позже" })
                        }
                    }
                    if (start != date) TextButton({ current = current.copy(anchor = date.toEpochDay()) }, enabled = !busy) {
                        Text("Начать с ${date.format(dayTitle)}")
                    }
                    if (custom) CycleEditor(current.pattern, !busy, { sizeApplied = it }) { pattern ->
                        current = current.repattern(pattern)
                    }
                }
                if ('1' in current.pattern) ShiftTimesEditor(current, !busy && sizeApplied) { current = it }
                if (!fits) Text("Смена пересекается со следующей. Уточните время окончания.",
                    color = MaterialTheme.colorScheme.error)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (current.weekdays()) "Праздники и переносы РФ" else "Отдыхать в праздники РФ", Modifier.weight(1f))
                    Switch(current.holidays, { current = current.copy(holidays = it) }, enabled = !busy)
                }
                Text(if (current.holidays) "Ручные изменения отдельных дат останутся в силе."
                    else "Праздники подсвечены. Смены идут по циклу, кроме дней, изменённых вручную.",
                    style = MaterialTheme.typography.bodySmall)
                if (failed) Text("Проверьте пересечение с отдельными сменами и повторите.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { Button({
            if (!busy) {
                busy = true
                scope.launch {
                    try { save(current); dismiss() }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { failed = true }
                    finally { busy = false }
                }
            }
        }, enabled = !busy && sizeApplied && fits) { Text("Сохранить") } },
        dismissButton = { TextButton(dismiss, enabled = !busy) { Text("Отмена") } }
    )
}

@Composable
private fun CycleEditor(pattern: String, enabled: Boolean, applied: (Boolean) -> Unit, change: (String) -> Unit) {
    var count by remember { mutableStateOf(pattern.length.toString()) }
    val length = count.toIntOrNull()
    val valid = length != null && length in 1..366
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(count, { value ->
            if (value.length <= 3 && value.all { it in '0'..'9' }) {
                count = value
                applied(value.toIntOrNull() == pattern.length)
            }
        }, modifier = Modifier.weight(1f), enabled = enabled, label = { Text("Дней в цикле") },
            singleLine = true, isError = !valid, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        OutlinedButton({ length?.let { change(pattern.take(it).padEnd(it, '0')); applied(true) } },
            enabled = enabled && valid && pattern.length != length) { Text("Задать") }
    }
    if (!valid) Text("Допустимо от 1 до 366 дней.", color = MaterialTheme.colorScheme.error)
    Text("Смены · ${pattern.count { it == '1' }} из ${pattern.length}", style = MaterialTheme.typography.titleSmall)
    Text("Нажмите на день, чтобы сменить его тип. Р — работа, В — выходной.", style = MaterialTheme.typography.bodySmall)
    LazyRow(Modifier.width(360.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        items(pattern.length) { i ->
            val work = pattern[i] == '1'
            val colors = MaterialTheme.colorScheme
            Surface(selected = work, onClick = {
                change(pattern.replaceRange(i, i + 1, if (work) "0" else "1"))
            }, enabled = enabled, shape = RoundedCornerShape(14.dp),
                color = if (work) colors.primary else colors.surfaceVariant,
                contentColor = if (work) colors.onPrimary else colors.onSurfaceVariant) {
                Column(Modifier.widthIn(min = 48.dp).padding(8.dp).semantics {
                    contentDescription = "День ${i + 1}, " + if (work) "рабочий" else "выходной"
                }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text((i + 1).toString(), style = MaterialTheme.typography.labelSmall)
                    Text(if (work) "Р" else "В", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}
internal fun validOverride(status:String,times:String):Boolean =
    status in setOf("WORK","OFF","HOLIDAY") &&
        (times.isEmpty() || (status=="WORK" && times!="-" && validShiftTimes("1",times)))

internal fun compatibleOverrides(rule:WorkSchedule, overrides:List<DayOverride>):Boolean {
    if(overrides.none { it.times.isNotEmpty() }) return true
    val calendar=ShiftCalendar(rule,overrides.associateBy { it.day })
    fun fits(date:LocalDate):Boolean {
        val prior=calendar.day(date).window ?: return true
        if(!prior.overnight) return true
        val next=calendar.day(date.plusDays(1)).window ?: return true
        return prior.end<=next.start
    }
    return overrides.filter { it.times.isNotEmpty() }.all {
        val date=LocalDate.ofEpochDay(it.day)
        fits(date.minusDays(1)) && fits(date)
    }
}
