package dev.lifehub

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.lifehub.areas.*
import dev.lifehub.storage.ArchiveVersion
import dev.lifehub.storage.Entry
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.*

private data class Record(val key: String, val timestamp: Long, val title: String, val label: String,
    val icon: Int, val group: String, val money: Boolean = false)

private fun records(entries: List<Entry>, assets: List<Asset>, facts: List<AreaFact>, files: List<ArchiveVersion>): List<Record> {
    val owners = assets.associateBy { it.id }
    return buildList {
        for (row in entries) {
            val kind = when (row.kind) {
                "SHOPPING" -> "Покупки"
                "EVENT", "EVENT_ALERT" -> "Встречи"
                "REMINDER" -> "Напоминания"
                else -> "Дела"
            }
            val icon = when (row.kind) {
                "SHOPPING" -> R.drawable.ic_shopping
                "REMINDER" -> R.drawable.ic_reminder
                "EVENT", "EVENT_ALERT" -> R.drawable.ic_calendar
                else -> R.drawable.ic_task
            }
            val label = listOfNotNull(kind, owners[row.assetId]?.title, "Выполнено".takeIf { row.completed })
            add(Record("e:" + row.id, row.createdAt, row.title, label.joinToString(" · "), icon, kind))
        }
        for (row in facts) {
            if (row.deleted) continue
            val asset = owners[row.assetId]
            val section = asset?.let { Kind.valueOf(it.kind).section } ?: Section.MONEY
            val amount = row.amount?.let { (if (row.preset == "INCOME") "+" else "−") + rub(it) }
            val label = listOfNotNull(asset?.title ?: section.label, Tool.valueOf(row.preset).label.takeUnless { it == row.title },
                row.category.takeIf { it.isNotBlank() }, amount)
            add(Record("f:" + row.id, row.created, row.title, label.joinToString(" · "), section.icon(), section.label, amount != null))
        }
        for (file in files) {
            val pdf = file.mime == "application/pdf"
            add(Record("d:" + file.id, file.createdAt, file.title,
                (if (pdf) "PDF" else "Фото") + " · версия " + file.version,
                if (pdf) R.drawable.ic_document else R.drawable.ic_photo, "Файлы"))
        }
    }.sortedWith(compareByDescending<Record> { it.timestamp }.thenBy { it.key })
}

@Composable
internal fun HistoryScreen(entries: List<Entry>, assets: List<Asset>, facts: List<AreaFact>, files: List<ArchiveVersion>,
    query: String, change: (String) -> Unit, group: String, choose: (String) -> Unit,
    open: (String) -> Unit, back: () -> Unit) {
    val rows by produceState<List<Record>?>(null, entries, assets, facts, files) {
        value = withContext(Dispatchers.Default) { records(entries, assets, facts, files) }
    }
    val all = rows.orEmpty()
    val filters = remember(all, group) {
        linkedSetOf("Все").apply {
            if (all.any { it.money }) add("Финансы")
            all.forEach { add(it.group) }
            add(group)
        }
    }
    val visible = remember(all, group, query) {
        val term = query.trim()
        all.filter { (group == "Все" || it.group == group || (group == "Финансы" && it.money)) &&
            (term.isEmpty() || it.title.contains(term, true) || it.label.contains(term, true)) }
    }
    val date = remember { DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.forLanguageTag("ru")) }
    val time = remember { DateTimeFormatter.ofPattern("HH:mm") }
    val zone = ZoneId.systemDefault()
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(back) { Text("Назад") }
            Text("История", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        OutlinedTextField(query, { change(it.take(150)) }, Modifier.fillMaxWidth(), singleLine = true,
            shape = RoundedCornerShape(18.dp), placeholder = { Text("Поиск по истории") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton({ change("") }) { Icon(painterResource(R.drawable.ic_close), "Очистить") } })
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            filters.forEach { label -> FilterChip(group == label, { choose(label) }, { Text(label) }) }
        }
        if (rows == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (visible.isEmpty()) Text(if (all.isEmpty()) "Здесь появятся добавленные записи и файлы." else "Совпадений нет")
        else key(group, query) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                itemsIndexed(visible, key = { _, row -> row.key }) { index, row ->
                    val moment = Instant.ofEpochMilli(row.timestamp).atZone(zone)
                    val previous = visible.getOrNull(index - 1)?.let { Instant.ofEpochMilli(it.timestamp).atZone(zone) }
                    if (moment.toLocalDate() != previous?.toLocalDate()) {
                        Text(moment.format(date), Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.titleMedium)
                    }
                    Surface(onClick = { open(row.key) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(painterResource(row.icon), null, tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f)) {
                                Text(row.title, fontWeight = FontWeight.SemiBold)
                                Text(row.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(moment.format(time), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}
