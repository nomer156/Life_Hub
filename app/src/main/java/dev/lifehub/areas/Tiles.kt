package dev.lifehub.areas

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.launch

@Composable
internal fun Tiles(dao: AreaDao, assets: List<Asset>, facts: List<AreaFact>, navigate: (Section) -> Unit) {
    val pins by remember(dao) { dao.home() }.collectAsStateWithLifecycle(emptyList())
    val sections = remember(pins) { pins.map { Section.valueOf(it.section) } }
    var editing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf(false) }
    val active = remember(assets) { assets.filterNot { it.archived }.groupBy { Kind.valueOf(it.kind).section } }
    val current = YearMonth.now()
    val balance = remember(facts, current) {
        val month = facts.filter { it.amount != null && YearMonth.from(LocalDate.ofEpochDay(it.onDay)) == current }
        if (month.isEmpty()) null else month.sumOf { if (it.preset == "INCOME") it.amount!! else -it.amount!! }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Мои области", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        TextButton({ editing = true }) { Text(if (sections.isEmpty()) "Закрепить" else "Настроить") }
    }
    if (sections.isEmpty()) {
        OutlinedCard(onClick = { editing = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Выберите области для быстрого доступа. Данные останутся на месте, даже если скрыть карточку.",
                Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
    sections.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (section in pair) {
                val objects = active[section].orEmpty()
                Surface(onClick = { navigate(section) }, modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(painterResource(section.icon()), null, tint = MaterialTheme.colorScheme.primary)
                        Text(section.label, fontWeight = FontWeight.SemiBold)
                        Text(when {
                            section == Section.MONEY -> balance?.let { rub(it) + " за месяц" } ?: "Нет операций"
                            objects.isEmpty() -> "Добавить объект"
                            objects.size == 1 -> objects.first().title
                            else -> "Объектов · ${objects.size}"
                        }, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
    if (editing) {
        var order by remember { mutableStateOf(sections) }
        AlertDialog(onDismissRequest = { editing = false }, title = { Text("На главной") },
            text = { LazyColumn {
                item { Text("Отметьте области в том порядке, в котором хотите их видеть.") }
                for (section in Section.entries) item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(section in order, { order = if (it) order + section else order - section })
                        Text(section.label, Modifier.weight(1f))
                        if (section in order) Text((order.indexOf(section) + 1).toString())
                    }
                }
                if (error) item { Text("Изменения не сохранены", color = MaterialTheme.colorScheme.error) }
            } },
            confirmButton = { TextButton({ scope.launch {
                try { dao.setHome(order); editing = false } catch (_: Exception) { error = true }
            } }) { Text("Сохранить") } },
            dismissButton = { TextButton({ editing = false }) { Text("Отмена") } })
    }
}
