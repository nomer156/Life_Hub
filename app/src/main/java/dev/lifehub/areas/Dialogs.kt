package dev.lifehub.areas

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate

/** Keep validation and write failures visible even when the form body is scrolled. */
@Composable
internal fun FormHeading(label: String, message: String?) {
    Column {
        Text(label)
        if (message != null) Text(message,
            modifier = Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
internal fun AssetDialog(
    section: Section, source: Asset?, busy: Boolean, error: String?, close: () -> Unit, save: (Asset) -> Unit,
) {
    var name by remember { mutableStateOf(source?.title.orEmpty()) }
    val types = Kind.entries.filter { it.section == section }
    var kind by remember { mutableStateOf(source?.let { Kind.valueOf(it.kind) } ?: types.first()) }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { FormHeading(if (source == null) section.label else "Настройка объекта", error) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (types.size > 1 && source == null) types.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (type in row) FilterChip(kind == type, { kind = type }, { Text(type.label) })
                    }
                }
                OutlinedTextField(name, { name = it.take(80) }, label = { Text("Название или имя") }, singleLine = true)
                if (source != null) {
                    TextButton({ save(source.copy(archived = !source.archived)) }, enabled = !busy) {
                        Text(if (source.archived) "Вернуть из архива" else "В архив")
                    }
                    Text("В архиве история сохраняется, сроки скрываются.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button({
                save(source?.copy(title = name.trim()) ?: Asset(title = name.trim(), kind = kind.name))
            }, enabled = !busy && name.isNotBlank()) { Text("Сохранить") }
        },
        dismissButton = { TextButton(close, enabled = !busy) { Text("Отмена") } },
    )
}

@Composable
private fun NumericField(label: String, value: String, update: (String) -> Unit) {
    OutlinedTextField(value, { update(it.take(16)) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), label = { Text(label) })
}

@Composable
internal fun FactDialog(source: AreaFact, busy: Boolean, error: String?, close: () -> Unit, save: (AreaFact) -> Unit) {
    val tool = Tool.valueOf(source.preset)
    var title by remember { mutableStateOf(source.title) }
    var date by remember { mutableStateOf(dayFormat.format(LocalDate.ofEpochDay(source.onDay))) }
    var money by remember { mutableStateOf(source.amount?.let { formatValue(it, 2) }.orEmpty()) }
    var reading by remember { mutableStateOf(source.reading?.let { formatValue(it, tool.scale) }.orEmpty()) }
    var distance by remember { mutableStateOf(source.distance?.toString().orEmpty()) }
    var months by remember { mutableStateOf(source.months?.toString().orEmpty()) }
    var deleting by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(source.revision > 0) }
    val day = runCatching { LocalDate.parse(date, dayFormat) }.getOrNull()
    var track by remember { mutableStateOf(source.track) }
    var category by remember { mutableStateOf(source.category) }
    var expiry by remember { mutableStateOf(source.expiry?.let { dayFormat.format(LocalDate.ofEpochDay(it)) }.orEmpty()) }
    var odometer by remember { mutableStateOf(source.odometer?.toString().orEmpty()) }
    var full by remember { mutableStateOf(source.fullTank) }
    val expires = runCatching { LocalDate.parse(expiry, dayFormat).toEpochDay() }.getOrNull()
    val amount = decimal(money, 2)
    val value = decimal(reading, tool.scale)
    val km = distance.toLongOrNull()
    val interval = months.toIntOrNull()
    val message = when {
        day == null || day !in LocalDate.of(1900, 1, 1)..LocalDate.now() -> "Укажите дату факта до сегодняшнего дня включительно"
        (expiry.isNotBlank() || tool == Tool.POLICY) && (expires == null || expires < day.toEpochDay()) -> "Проверьте срок действия"
        (odometer.isNotBlank() || full) && odometer.toLongOrNull()?.let { it in 0..999_999_999L } != true -> "Укажите пробег"
        (money.isNotBlank() || tool.requiresMoney) && (amount == null || amount <= 0) -> "Укажите сумму в рублях и копейках"
        tool.unit != null && (value == null || value <= 0 && !tool.cumulative) -> "Укажите значение в ${tool.unit}"
        distance.isNotBlank() && (km == null || km !in 1..9_999_999L) -> "Проверьте интервал в км"
        months.isNotBlank() && (interval == null || interval !in 1..600) -> "Интервал от 1 до 600 месяцев"
        (tool == Tool.NOTE || tool == Tool.MEDICATION) && title.isBlank() -> "Введите описание"
        else -> null
    }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { FormHeading(if (deleting) "Удалить факт?" else tool.label, if (deleting) error else message ?: error) },
        text = {
            if (deleting) Text("Связанная сумма исчезнет из финансов. Сроки пересчитаются по истории.")
            else Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(title, { title = it.take(200) }, label = { Text("Описание") }, maxLines = 4)
                OutlinedTextField(date, { date = it.take(10) }, label = { Text("Дата · ДД.ММ.ГГГГ") }, singleLine = true)
                tool.unit?.let {
                    NumericField(if (it == "км") "Пробег, км" else "Значение, $it", reading) { reading = it }
                }
                if (tool in setOf(Tool.POLICY, Tool.APPLIANCE, Tool.COLD, Tool.HOT, Tool.GAS, Tool.ELECTRIC))
                    OutlinedTextField(track, { track = it.take(80) }, label = { Text(when(tool) {
                        Tool.POLICY -> "Вид полиса, например ОСАГО"
                        Tool.APPLIANCE -> "Модель или серийный номер"
                        else -> "Счётчик · имя или номер"
                    }) }, singleLine = true)
                if (tool == Tool.POLICY || tool == Tool.APPLIANCE)
                    OutlinedTextField(expiry, { expiry = it.take(10) }, label = {
                        Text(if (tool == Tool.POLICY) "Окончание · ДД.ММ.ГГГГ" else "Гарантия до · ДД.ММ.ГГГГ")
                    }, singleLine = true)
                if (tool.requiresMoney) NumericField("Сумма, ₽", money) { money = it }
                if (!details) TextButton({ details = true }) { Text("Дополнительно") }
                else {
                    if (!tool.requiresMoney) NumericField("Расход, ₽", money) { money = it }
                    if (tool == Tool.FUEL) {
                        NumericField("Пробег, км", odometer) { odometer = it }
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Checkbox(full, { full = it }); Text("До полного бака")
                        }
                    }
                    if (tool.recurring && tool != Tool.POLICY && tool != Tool.APPLIANCE) {
                        if (tool == Tool.SERVICE || tool == Tool.FILTER) {
                            OutlinedTextField(track, { track = it.take(80) }, label = {
                                Text(if (tool == Tool.SERVICE) "Работа или узел" else "Фильтр или прибор")
                            }, singleLine = true)
                            Text("Для каждого названия срок считается отдельно.", style = MaterialTheme.typography.bodySmall)
                        }
                        NumericField("Следующий срок через, мес.", months) { months = it }
                        if (tool.vehicleService) NumericField("Интервал, км", distance) { distance = it }
                        Text("Пустые интервалы снимают предыдущий срок. Сигнал не ставится.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (money.isNotBlank()) OutlinedTextField(category, { category = it.take(60) },
                    label = { Text("Категория · необязательно") }, singleLine = true)
                if (money.isNotBlank() && !tool.requiresMoney) Text("Будет учтено в расходах")
                if (source.revision > 0) TextButton({ deleting = true }, enabled = !busy) { Text("Удалить…") }
            }
        },
        confirmButton = {
            Button({
                if (deleting) save(source.copy(deleted = true, revision = source.revision + 1))
                else save(source.copy(
                    title = title.trim().ifBlank { tool.label }, onDay = requireNotNull(day).toEpochDay(),
                    track = track.trim(), category = category.trim(), expiry = expires, odometer = odometer.toLongOrNull(), fullTank = full,
                    amount = amount, reading = value, months = interval, distance = km, revision = source.revision + 1,
                ))
            }, enabled = !busy && (deleting || message == null)) { Text(if (deleting) "Удалить" else "Сохранить") }
        },
        dismissButton = { TextButton({ if (deleting) deleting = false else close() }, enabled = !busy) { Text("Отмена") } },
    )
}

@Composable
internal fun ArchivedFactDialog(row: AreaFact, owner: Asset, close: () -> Unit) {
    val tool = Tool.valueOf(row.preset)
    AlertDialog(
        onDismissRequest = close,
        title = { Text(tool.label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(owner.title + " · " + LocalDate.ofEpochDay(row.onDay).format(dayFormat))
                if (row.title != tool.label) Text(row.title)
                if (row.track.isNotEmpty()) Text(row.track)
                if (row.category.isNotEmpty()) Text(row.category)
                row.reading?.let { Text(formatValue(it, tool.scale) + " " + tool.unit) }
                row.odometer?.let { Text("Пробег · $it км") }
                if (row.fullTank) Text("До полного бака")
                row.amount?.let { Text("Расход · " + rub(it)) }
                row.expiry?.let { Text("До " + LocalDate.ofEpochDay(it).format(dayFormat)) }
                row.months?.let { Text("Интервал · $it мес.") }
                row.distance?.let { Text("Интервал · $it км") }
                Text("Для изменения записи верните объект из архива.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(close) { Text("Закрыть") } },
    )
}
