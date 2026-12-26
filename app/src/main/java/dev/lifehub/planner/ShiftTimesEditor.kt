package dev.lifehub.planner

import android.app.TimePickerDialog
import android.view.WindowManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.lifehub.storage.WorkSchedule
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale

@Composable
internal fun ShiftTimesEditor(rule: WorkSchedule, enabled: Boolean, change: (WorkSchedule) -> Unit) {
    val context = LocalContext.current
    val slots = remember(rule) { rule.windows() }
    val work = remember(rule.pattern) { rule.pattern.indices.filter { rule.pattern[it] == '1' } }
    var selected by remember(rule.pattern) { mutableIntStateOf(work.first()) }
    var open by remember { mutableStateOf(rule.times.isNotEmpty()) }
    var picker by remember { mutableStateOf<TimePickerDialog?>(null) }
    DisposableEffect(Unit) { onDispose { picker?.dismiss() } }

    fun save(slot: ShiftWindow?, all: Boolean = false) {
        val updated = slots.mapIndexed { i, previous ->
            if (i == selected || (all && rule.pattern[i] == '1')) slot else previous
        }
        change(rule.copy(times = updated.encodeWindows()))
    }
    fun pick(time: LocalTime, title: String, choose: (LocalTime) -> Unit) {
        picker = TimePickerDialog(context, { _, h, m -> choose(LocalTime.of(h, m)) },
            time.hour, time.minute, true).apply {
            setTitle(title)
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setOnDismissListener { if (picker === it) picker = null }
            show()
        }
    }

    val filled = slots.count { it != null }
    HorizontalDivider()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Время смен", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        TextButton({ open = !open }, enabled = enabled) {
            Text(if (open) "Свернуть" else if (filled == 0) "Задать" else "$filled из ${work.size}")
        }
    }
    if (!open) return
    val anchor = LocalDate.ofEpochDay(rule.anchor)
    val day = anchor.plusDays(selected.toLong())
    val label = day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.forLanguageTag("ru"))
    LazyRow(Modifier.width(360.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(work, key = { it }) { i ->
            FilterChip(selected == i, { selected = i }, enabled = enabled,
                label = { Text("День ${i + 1}" + if (slots[i] != null) " ✓" else "") })
        }
    }
    Text("День ${selected + 1} · $label, ${day.format(dayTitle)}", style = MaterialTheme.typography.bodyMedium)
    val slot = slots[selected]
    if (slot != null) {
        Text(slot.label + " · " + minutesLabel(slot.beforeMidnight + slot.afterMidnight),
            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    } else Text("Время не задано")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton({
            pick(slot?.start ?: LocalTime.now(), "Начало смены") { start ->
                if (slot == null) pick(start, "Конец смены") { end -> save(ShiftWindow(start, end)) }
                else save(slot.copy(start = start))
            }
        }, Modifier.weight(1f), enabled = enabled) { Text("Начало") }
        OutlinedButton({
            if (slot != null) pick(slot.end, "Конец смены") { save(slot.copy(end = it)) }
        }, Modifier.weight(1f), enabled = enabled && slot != null) { Text("Конец") }
    }
    Text(if (slot == null) "Выберите начало, затем конец смены. Время можно оставить пустым."
        else "Конец раньше начала — смена через полночь. Одинаковое время — 24 часа.",
        style = MaterialTheme.typography.bodySmall)
    if (slot != null) {
        if (work.size > 1) TextButton({ save(slot, all = true) }, enabled = enabled) {
            Text("Применить ко всем сменам")
        }
        TextButton({ save(null) }, enabled = enabled) { Text("Убрать время этого дня") }
    }
    HorizontalDivider()
}
