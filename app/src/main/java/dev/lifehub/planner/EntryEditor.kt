package dev.lifehub.planner

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.view.WindowManager
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.lifehub.storage.Entry
import java.time.*

@Composable
fun EntryEditor(
    original: Entry?,
    initialDay: LocalDate?,
    onSave: (Entry) -> Unit,
    onDelete: (Entry) -> Unit,
    onDismiss: () -> Unit,
    initialAsset: dev.lifehub.areas.Asset? = null,
    saving: Boolean = false,
    failure: String? = null,
) = key(original?.id, initialDay) {
    val zone = ZoneId.systemDefault()
    val context = LocalContext.current
    var name by remember { mutableStateOf(original?.title ?: initialAsset?.title.orEmpty()) }
    var kind by remember { mutableStateOf(when (original?.kind) {
        "EVENT_ALERT" -> "EVENT"
        null -> if (initialAsset == null) "TASK" else "EVENT"
        else -> original?.kind ?: "TASK"
    }) }
    var withAlarm by remember { mutableStateOf(original?.kind == "EVENT_ALERT") }
    var date by remember { mutableStateOf(original?.calendarDate(zone) ?: initialDay) }
    var time by remember {
        mutableStateOf(original?.dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalTime() })
    }
    // An Android picker is a separate window. Never let it outlive the privacy gate.
    val picker = remember { mutableStateOf<android.app.Dialog?>(null) }
    DisposableEffect(Unit) { onDispose { picker.value?.dismiss() } }
    var deleting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val signal = kind == "REMINDER" || (kind == "EVENT" && withAlarm)
    val secure = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)
    if (deleting && original != null) {
        AlertDialog(onDismissRequest = { deleting = false }, properties = secure,
            title = { Text("Удалить запись?") }, text = { Column { Text(original.title); failure?.let { Text(it, color = MaterialTheme.colorScheme.error) } } },
            dismissButton = { TextButton({ deleting = false }) { Text("Отмена") } },
            confirmButton = {
                TextButton({ onDelete(original) }, enabled = !saving) {
                    Text("Удалить", color = MaterialTheme.colorScheme.error)
                }
            })
    } else {
        AlertDialog(onDismissRequest = { if (!saving) onDismiss() }, properties = secure,
            title = { Text(if (original == null) "Новая запись" else "Изменить запись") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(name, { name = it.take(600); error = null },
                        Modifier.fillMaxWidth(), label = { Text("Название") }, maxLines = 4)
                    if (kind != "SHOPPING") {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("TASK" to "Дело", "EVENT" to "Встреча", "REMINDER" to "Напомнить").forEach { (id, label) ->
                                FilterChip(kind == id, { kind = id; error = null }, { Text(label) })
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton({
                                val base = date ?: LocalDate.now()
                                DatePickerDialog(context, { _, year, month, day ->
                                    date = LocalDate.of(year, month + 1, day)
                                    error = null
                                }, base.year, base.monthValue - 1, base.dayOfMonth).apply {
                                    window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                                    picker.value = this
                                    setOnDismissListener { picker.value = null }
                                    show()
                                }
                            }, Modifier.weight(1f)) { Text(date?.format(dayTitle) ?: "Выбрать дату") }
                            if (kind == "TASK" && date != null) TextButton({
                                time = null; date = null; error = null
                            }) { Text("Убрать") }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton({
                                val base = time ?: LocalTime.now().plusHours(1)
                                TimePickerDialog(context, { _, hour, minute ->
                                    time = LocalTime.of(hour, minute)
                                    error = null
                                }, base.hour, base.minute, true).apply {
                                    window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                                    picker.value = this
                                    setOnDismissListener { picker.value = null }
                                    show()
                                }
                            }, Modifier.weight(1f)) { Text(time?.format(clockLabel) ?: "Выбрать время") }
                            if (kind == "TASK" && time != null) TextButton({
                                time = null; error = null
                            }) { Text("Убрать") }
                        }
                        if (kind == "EVENT") Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Сигнал в начале встречи", Modifier.weight(1f))
                            Switch(withAlarm, { withAlarm = it; error = null })
                        }
                        Text(if (signal) "Время сигнала приблизительное" else "Без сигнала")
                    }
                    (error ?: failure)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (original != null) TextButton({ deleting = true }) {
                        Text("Удалить запись", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(enabled = !saving, onClick = {
                    val day = date
                    val hour = time
                    val due = if (day != null && hour != null) resolveMoment(day, hour, zone) else null
                    val targetKind = if (kind == "EVENT" && signal) "EVENT_ALERT" else kind
                    val sameSchedule = original?.dueAt == due && original?.kind == targetKind
                    error = when {
                        name.isBlank() -> "Введите название"
                        day == null && (hour != null || kind == "EVENT" || signal) -> "Выберите дату"
                        hour == null && (kind == "EVENT" || signal) -> "Выберите время"
                        hour != null && due == null -> "Время неоднозначно из-за перевода часов"
                        due != null && !sameSchedule && due <= System.currentTimeMillis() -> "Это время уже прошло"
                        else -> null
                    }
                    if (error == null) {
                        onSave((original ?: Entry(title = name.trim())).copy(
                            title = name.trim(), kind = targetKind, dueAt = due,
                            assetId = original?.assetId ?: initialAsset?.id,
                            day = day?.takeIf { due == null }?.toString(),
                            snoozeAt = if (sameSchedule) original?.snoozeAt else null,
                        ))
                    }
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onDismiss, enabled = !saving) { Text("Отмена") } })
    }
}
