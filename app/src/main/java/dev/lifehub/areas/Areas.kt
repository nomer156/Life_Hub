package dev.lifehub.areas

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lifehub.R
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal val dayFormat = DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT)
private val monthFormat = DateTimeFormatter.ofPattern("LLLL yyyy", Locale.forLanguageTag("ru"))

private fun Section.icon() = when (this) {
    Section.HOME -> R.drawable.ic_home
    Section.VEHICLE -> R.drawable.ic_transport
    Section.MONEY -> R.drawable.ic_finance
    Section.HEALTH -> R.drawable.ic_health
    Section.PET -> R.drawable.ic_pets
}

@Composable
fun Areas(dao: AreaDao, initialAssetId: String? = null, documents: @Composable (String) -> Unit = {}, onBack: () -> Unit) {
    val all by remember(dao) { dao.observeAssets() }.collectAsStateWithLifecycle(emptyList())
    val facts by remember(dao) { dao.observeFacts() }.collectAsStateWithLifecycle(emptyList())
    var section by remember { mutableStateOf<Section?>(if (initialAssetId == "finance") Section.MONEY else null) }
    var selected by remember { mutableStateOf(initialAssetId?.takeUnless { it == "finance" }) }
    val asset = all.find { it.id == selected }
    val area = section ?: asset?.let { Kind.valueOf(it.kind).section }
    var archived by remember { mutableStateOf(false) }
    val choices = all.filter { Kind.valueOf(it.kind).section == area && it.archived == archived }
    var editAsset by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<AreaFact?>(null) }
    var month by remember { mutableStateOf(YearMonth.now()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun persist(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
                edit = null
                editAsset = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = if (e.message == "reading") "Показание противоречит истории. Проверьте дату и значение."
                    else "Не удалось сохранить. Проверьте запись и повторите."
            } finally { busy = false }
        }
    }
    fun back() {
        when {
            selected != null -> selected = null
            section != null -> { section = null; archived = false }
            else -> onBack()
        }
    }
    BackHandler { back() }
    val finance = area == Section.MONEY
    val rows = remember(facts, asset, month, finance) {
        facts.filter {
            if (finance) it.amount != null && YearMonth.from(LocalDate.ofEpochDay(it.onDay)) == month
            else it.assetId == asset?.id
        }
    }
    val deltas = remember(rows, asset) {
        if (asset == null) emptyMap() else consumption(rows)
    }
    val byId = remember(all) { all.associateBy { it.id } }
    val odometers = remember(facts) {
        buildMap<String, Long> {
            facts.forEach { fact ->
                val id = fact.assetId ?: return@forEach
                val value = fact.reading ?: return@forEach
                if (Tool.valueOf(fact.preset).unit == "км") put(id, maxOf(get(id) ?: 0L, value))
            }
        }
    }
    val upcoming = remember(facts, all) { deadlines(facts).filter { byId[it.assetId]?.archived == false } }
    LazyColumn(Modifier.fillMaxSize().safeDrawingPadding(), contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({ back() }) { Text("Назад") }
                Text(asset?.title ?: area?.label ?: "Области", style = MaterialTheme.typography.headlineSmall)
            }
        }
        if (area == null) {
            items(Section.entries.toList()) { group ->
                val assets = all.filter { !it.archived && Kind.valueOf(it.kind).section == group }
                Card(onClick = {
                    section = group
                    selected = assets.singleOrNull()?.id
                }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Icon(painterResource(group.icon()), null)
                        Text(group.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        if (assets.isNotEmpty()) Text(assets.size.toString())
                        Icon(painterResource(R.drawable.ic_chevron_right), null)
                    }
                }
            }
        } else if (asset == null && !finance) {
            item {
                Row {
                    Button({ editAsset = true }) { Text("Добавить объект") }
                    TextButton({ archived = !archived }) { Text(if (archived) "Активные" else "Архив") }
                }
            }
            if (choices.isEmpty()) item { Text(if (archived) "Архив пуст" else "Добавьте первый объект для учёта.") }
            items(choices, key = { it.id }) { choice ->
                OutlinedButton({ selected = choice.id }, Modifier.fillMaxWidth()) {
                    Text(choice.title + " · " + Kind.valueOf(choice.kind).label)
                }
            }
        } else {
            if (asset != null) item {
                Row {
                    TextButton({ selected = null }) { Text("Все объекты") }
                    TextButton({ editAsset = true }) { Text("Настроить") }
                }
            }
            if (asset != null) item { documents(asset.id) }
            if (finance) item {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    TextButton({ month = month.minusMonths(1) }) { Text("←") }
                    Text(month.format(monthFormat))
                    TextButton({ month = month.plusMonths(1) }, enabled = month < YearMonth.now()) { Text("→") }
                }
                val income = rows.filter { it.preset == Tool.INCOME.name }.sumOf { it.amount ?: 0 }
                val expenses = rows.sumOf { it.amount ?: 0 } - income
                Text("Доходы  " + rub(income) + "\nРасходы  " + rub(expenses))
                Text("Итого  " + rub(income - expenses), style = MaterialTheme.typography.titleLarge)
                Text("Включены расходы по всем объектам", style = MaterialTheme.typography.bodySmall)
            }
            if (asset?.archived != true) {
                item { Text("Записать факт", style = MaterialTheme.typography.titleMedium) }
                items(tools(asset?.let { Kind.valueOf(it.kind) }).chunked(2)) { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { tool ->
                            OutlinedButton({
                                edit = AreaFact(assetId = asset?.id, preset = tool.name, title = "",
                                    onDay = LocalDate.now().toEpochDay(), revision = 0)
                            }, Modifier.weight(1f)) { Text(tool.label) }
                        }
                    }
                }
            }
        }
        if (asset != null || area == null) {
            val due = upcoming.filter { asset == null || it.assetId == asset.id }
            if (due.isNotEmpty()) item { Text("Сроки без сигнала", style = MaterialTheme.typography.titleMedium) }
            items(due) { deadline ->
                val km = deadline.km
                val date = deadline.date
                val passed = date != null && date <= LocalDate.now() || km != null &&
                    (odometers[deadline.assetId] ?: 0L) >= km
                val whenDue = listOfNotNull(date?.format(dayFormat), km?.let { "$it км" }).joinToString(" или ")
                Text(byId[deadline.assetId]?.title + " · " + deadline.label + " · " + whenDue,
                    color = if (passed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        }
        if (asset != null || finance) {
            item { Text(if (rows.isEmpty()) "Записей пока нет" else "История", style = MaterialTheme.typography.titleMedium) }
            items(rows, key = { it.id }) { row ->
                val tool = Tool.valueOf(row.preset)
                val linked = byId[row.assetId]
                Card(onClick = { edit = row }, modifier = Modifier.fillMaxWidth(), enabled = linked?.archived != true) {
                    Column(Modifier.padding(15.dp)) {
                        Text(listOfNotNull(LocalDate.ofEpochDay(row.onDay).format(dayFormat), linked?.title,
                            tool.label).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        if (row.title != tool.label) Text(row.title)
                        row.reading?.let { Text(formatValue(it, tool.scale) + " " + tool.unit) }
                        deltas[row.id]?.let { Text("Расход за период  " + formatValue(it, tool.scale) + " " + tool.unit) }
                        row.amount?.let { Text((if (tool == Tool.INCOME) "+ " else "− ") + rub(it)) }
                    }
                }
            }
        }
    }
    if (editAsset && area != null) AssetDialog(area, asset, busy, { editAsset = false }) { result ->
        persist {
            if (asset == null) dao.add(result) else check(dao.change(result) == 1)
            archived = result.archived
            selected = if (result.archived) null else result.id
        }
    }
    edit?.let { row ->
        FactDialog(row, busy, { edit = null }) { result ->
            persist {
                dao.save(result)
                if (finance) month = YearMonth.from(LocalDate.ofEpochDay(result.onDay))
            }
        }
    }
    error?.let {
        AlertDialog({ error = null }, confirmButton = { TextButton({ error = null }) { Text("Понятно") } },
            text = { Text(it) })
    }
}
