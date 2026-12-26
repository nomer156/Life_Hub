package dev.lifehub.areas

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val shortMonth = DateTimeFormatter.ofPattern("LLLL yyyy", Locale.forLanguageTag("ru"))
private val meters = setOf(Tool.ELECTRIC, Tool.GAS, Tool.COLD, Tool.HOT)
private fun AreaFact.day() = LocalDate.ofEpochDay(onDay).format(dayFormat)
private fun AreaFact.inMonth(month: YearMonth) =
    onDay in month.atDay(1).toEpochDay()..month.atEndOfMonth().toEpochDay()

private data class Detail(val source: AreaFact, val heading: String, val body: String)

// observeFacts returns live rows newest first, with creation time as the tie breaker.
private fun details(
    rows: List<AreaFact>, section: Section, deltas: Map<String, Long>, fuel: Map<String, String>
): List<Detail> = buildList {
    if (section == Section.VEHICLE) {
        rows.firstOrNull { it.kmReading() != null }?.let { row ->
            add(Detail(row, "Последний пробег", "${row.kmReading()} км"))
        }
        rows.firstOrNull { it.id in fuel }?.let { row ->
            add(Detail(row, "Расход между полными баками", fuel.getValue(row.id)))
        }
    }
    val tracks = rows.groupBy { it.preset to it.track.lowercase() }
    for (records in tracks.values) {
        val row = records.first()
        val tool = Tool.valueOf(row.preset)
        if (tool == Tool.MILEAGE) continue
        val title = listOf(tool.label, row.track).filter(String::isNotBlank).joinToString(" · ")
        val value = when {
            tool in meters && row.reading != null -> {
                val last = formatValue(row.reading, tool.scale) + " " + tool.unit
                val delta = deltas[row.id]
                val previous = records.getOrNull(1)
                if (delta != null && previous != null)
                    "$last · расход с ${previous.day()} — ${formatValue(delta, tool.scale)} ${tool.unit}"
                else last
            }
            tool == Tool.WEIGHT && row.reading != null -> {
                val last = formatValue(row.reading, tool.scale) + " кг"
                val previous = records.getOrNull(1)
                val before = previous?.reading
                if (before == null) last else {
                    val diff = row.reading - before
                    val sign = if (diff > 0) "+" else ""
                    "$last · с ${previous.day()} $sign${formatValue(diff, tool.scale)} кг"
                }
            }
            tool == Tool.FUEL && row.reading != null -> {
                val cost = row.pricePerLitre()?.let { " · ${rub(it)}/л" }.orEmpty()
                formatValue(row.reading, tool.scale) + " л" + cost
            }
            else -> listOfNotNull(row.title.takeUnless { it == tool.label }, row.amount?.let(::rub),
                row.kmReading()?.let { "$it км" }, "Записей · ${records.size}").joinToString(" · ")
        }
        add(Detail(row, title, value))
    }
}

@Composable
internal fun ObjectOverview(
    asset: Asset, rows: List<AreaFact>, deltas: Map<String, Long>, fuel: Map<String, String>, open: (AreaFact) -> Unit
) {
    if (rows.isEmpty()) return
    val month = YearMonth.now()
    val section = Kind.valueOf(asset.kind).section
    val info = remember(asset.id, rows, deltas, fuel) { details(rows, section, deltas, fuel) }
    val expense = remember(rows, month) {
        rows.filter { it.inMonth(month) && it.preset != Tool.INCOME.name }.mapNotNull { it.amount }
            .takeIf { it.isNotEmpty() }?.sum()
    }
    var expanded by rememberSaveable(asset.id) { mutableStateOf(false) }
    val label = when (section) {
        Section.HOME -> "Показания и обслуживание"
        Section.VEHICLE -> "Состояние транспорта"
        Section.HEALTH -> "Журнал здоровья"
        Section.PET -> "Уход за питомцем"
        else -> "Сводка"
    }
    OverviewCard(label, expanded, { expanded = !expanded }) {
        Text(expense?.let { "Расходы за ${month.format(shortMonth)} · ${rub(it)}" }
            ?: "Последняя запись · ${rows.first().day()}", style = MaterialTheme.typography.bodyMedium)
        if (expanded) {
            for (detail in info) {
                HorizontalDivider()
                Column(Modifier.fillMaxWidth().clickable { open(detail.source) }.padding(vertical = 6.dp)) {
                    Text(detail.heading, style = MaterialTheme.typography.titleSmall)
                    Text(detail.body, style = MaterialTheme.typography.bodyMedium)
                    Text(detail.source.day(), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private fun List<AreaFact>.expensesByCategory() = asSequence()
    .filter { it.preset != Tool.INCOME.name && it.amount != null }
    .groupBy { it.category.trim().lowercase() }
    .mapValues { (_, entries) -> entries.sumOf { it.amount ?: 0L } }

private fun difference(now: Long, before: Long): String = when {
    now == before -> "Без изменений"
    now > before -> "Больше на ${rub(now - before)}"
    else -> "Меньше на ${rub(before - now)}"
}

@Composable
internal fun SpendingOverview(month: YearMonth, current: List<AreaFact>, facts: List<AreaFact>) {
    val previousMonth = month.minusMonths(1)
    val previous = remember(month, facts) { facts.filter { it.inMonth(previousMonth) && it.amount != null } }
    val now = remember(current) { current.expensesByCategory() }
    val before = remember(previous) { previous.expensesByCategory() }
    if (now.isEmpty() && before.isEmpty()) return
    val labels = remember(current, previous) {
        (previous + current).associate { it.category.trim().lowercase() to it.category.trim().ifEmpty { "Без категории" } }
    }
    val order = remember(now, before) {
        (now.keys + before.keys).sortedWith(compareByDescending<String> { now[it] ?: 0L }
            .thenByDescending { before[it] ?: 0L }.thenBy { it })
    }
    val total = now.values.sum()
    val was = before.values.sum()
    var expanded by rememberSaveable(month.toString()) { mutableStateOf(false) }
    OverviewCard("Расходы по категориям", expanded, { expanded = !expanded }) {
        val reference = previousMonth.format(shortMonth)
        Text(when {
            current.isEmpty() -> "За выбранный месяц нет операций"
            previous.isEmpty() -> "За $reference нет операций"
            else -> "${difference(total, was)} · за $reference — ${rub(was)}"
        }, style = MaterialTheme.typography.bodyMedium)
        if (expanded) {
            if (month == YearMonth.now()) {
                Text("Текущий месяц ещё не завершён", style = MaterialTheme.typography.bodySmall)
            }
            for (key in order) {
                val amount = now[key] ?: 0L
                val share = if (total == 0L) 0f else amount.toFloat() / total
                val percentage = if (share > 0 && share < 0.01f) "<1 %" else
                    String.format(Locale.forLanguageTag("ru"), "%.0f %%", share * 100)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(labels.getValue(key), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Text(if (amount > 0) "${rub(amount)} · $percentage" else "Нет расходов",
                        style = MaterialTheme.typography.bodyMedium)
                }
                LinearProgressIndicator(progress = { share }, modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surface)
                if (previous.isNotEmpty() && current.isNotEmpty()) {
                    Text(difference(amount, before[key] ?: 0L), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun OverviewCard(
    title: String, expanded: Boolean, toggle: () -> Unit, content: @Composable ColumnScope.() -> Unit
) {
    Surface(Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().clickable(onClick = toggle).heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(if (expanded) "Свернуть" else "Подробнее", style = MaterialTheme.typography.labelLarge)
            }
            content()
        }
    }
}
