package dev.lifehub.archive

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.lifehub.storage.*
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

private val format = DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT)

@Composable
internal fun Details(file: ArchiveVersion, db: LifeDatabase) {
    val assets by remember(db) { db.areas().observeAssets() }.collectAsState(emptyList())
    val all by remember(db) { db.documents().observe() }.collectAsState(initial = null)
    val item = all?.find { it.versionId == file.id }
    var edit by remember { mutableStateOf(false) }
    TextButton({ edit = true }, enabled = all != null) {
        Text((item?.status() ?: "Указать срок") + " · Связи с объектами")
    }
    if (!edit) return
    var start by remember { mutableStateOf(item?.startDay?.let { LocalDate.parse(it).format(format) }.orEmpty()) }
    var end by remember { mutableStateOf(item?.endDay?.let { LocalDate.parse(it).format(format) }.orEmpty()) }
    val series = all.orEmpty().filter { it.seriesId == file.seriesId && it.versionId != file.id }
    var links by remember { mutableStateOf((item ?: series.lastOrNull())?.links.orEmpty().split(",").filter { it.isNotEmpty() }.toSet()) }
    val scope = rememberCoroutineScope()
    var preferred by remember { mutableStateOf(item?.preferred == true) }
    var archived by remember { mutableStateOf(item?.archived == true) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun parse(value: String) = value.takeIf { it.isNotBlank() }?.let { LocalDate.parse(it.trim(), format) }
    val dates = runCatching { parse(start) to parse(end) }.getOrNull()
    val from = dates?.first ?: LocalDate.MIN
    val to = dates?.second ?: LocalDate.MAX
    val overlap = series.any {
        (it.startDay != null || it.endDay != null) &&
            (it.startDay?.let(LocalDate::parse) ?: LocalDate.MIN) <= to &&
            (it.endDay?.let(LocalDate::parse) ?: LocalDate.MAX) >= from
    }
    AlertDialog(onDismissRequest = { if (!busy) edit = false }, title = { Text("Версия ${file.version}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Необязательные даты · ДД.ММ.ГГГГ")
                OutlinedTextField(start, { start = it.take(10) }, label = { Text("Действует с") }, singleLine = true)
                OutlinedTextField(end, { end = it.take(10) }, label = { Text("Действует до") }, singleLine = true)
                when {
                    dates == null || from > to -> Text("Проверьте даты", color = MaterialTheme.colorScheme.error)
                    overlap && (start.isNotEmpty() || end.isNotEmpty()) -> Text("Срок пересекается с другой версией. Проверьте обе даты.")
                }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(preferred, { preferred = it })
                    Text("Подтверждаю выбор этой версии в её периоде")
                }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(archived, { archived = it })
                    Text("В историю без напоминаний")
                }
                Text("Связанные объекты", style = MaterialTheme.typography.titleMedium)
                if (assets.isEmpty()) Text("Создайте объект в разделе «Области».")
                assets.filter { !it.archived || it.id in links }.forEach { asset ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(asset.id in links, { links = if (it) links + asset.id else links - asset.id })
                        Text(asset.title)
                    }
                }
                error?.let { Text(it) }
            }
        },
        confirmButton = { TextButton({
            busy = true
            scope.launch {
                try {
                    db.documents().save(DocumentDetails(file.id, file.seriesId, dates?.first?.toString(),
                        dates?.second?.toString(), links.joinToString(","), preferred && !archived, archived))
                    edit = false
                } catch (_: Exception) { error = "Не удалось сохранить" } finally { busy = false }
            }
        }, enabled = !busy && dates != null && from <= to) { Text("Сохранить") } },
        dismissButton = { TextButton({ edit = false }) { Text("Отмена") } })
}
