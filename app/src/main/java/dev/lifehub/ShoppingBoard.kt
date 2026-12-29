package dev.lifehub

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.lifehub.areas.*
import dev.lifehub.storage.Entry
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items

private fun String.listName() = ifBlank { "Основной" }

@Composable
internal fun ShoppingBoard(
    rows: List<Entry>, current: String?, choose: (String?) -> Unit,
    expenses: Set<String>, busy: Boolean, model: HubModel, edit: (Entry) -> Unit
) {
    var naming by remember { mutableStateOf(false) }
    var showBought by remember(current) { mutableStateOf(false) }
    var checkout by remember { mutableStateOf<List<Entry>?>(null) }
    val lists = remember(rows, current) {
        (listOf("") + rows.map { it.shoppingList } + listOfNotNull(current)).distinct()
    }
    val filter = remember(rows, current) { rows.filter { current == null || it.shoppingList == current } }
    val bought = filter.filter { it.completed }
    val pending = filter.filterNot { it.completed }
    val estimate = pending.sumOf { it.estimate ?: 0L }
    val ready = bought.filter { it.expenseId !in expenses }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MealButton(model, busy, choose)
            PantryButton(model,busy,choose)
            AssistChip({ naming = true }, { Text("+ Список") })
        }
        if (lists.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(current == null, { choose(null) }, { Text("Все") })
            lists.forEach { name ->
                FilterChip(current == name, { choose(name) }, { Text(name.listName()) })
            }
        }
        Text(if (current == null) "Новые товары попадут в основной список" else "Добавление в «${current.listName()}»",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (filter.isNotEmpty()) {
            LinearProgressIndicator(progress = { bought.size / filter.size.toFloat() }, modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp))
            Text("Куплено ${bought.size} из ${filter.size}" + if (estimate > 0) " · Осталось ≈ " + rub(estimate) else "")
            if (estimate > 0 && pending.any { it.estimate == null }) Text("Учтены только указанные суммы",
                style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                if (bought.isNotEmpty()) TextButton({ showBought = !showBought }) {
                    Text(if (showBought) "Свернуть" else "Купленные · ${bought.size}")
                }
                if (ready.isNotEmpty()) FilledTonalButton({ checkout = ready }, enabled = !busy) { Text("Внести чек") }
            }
            if (showBought) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    bought.take(50).forEach { item ->
                        AssistChip({ edit(item) }, { Text(item.title.take(32) + if (item.expenseId in expenses) " ✓" else "") })
                    }
                }
                if (bought.size > 50) Text("Все покупки доступны в разделе «Выполнено»")
            }
        }
    }
    if (naming) {
        var name by remember { mutableStateOf("") }
        val valid = name.isNotBlank() && lists.none { it.listName().equals(name.trim(), true) }
        AlertDialog({ naming = false }, title = { Text("Новый список") }, text = {
            Column {
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("Например, на дачу") }, singleLine = true)
                Text("Список сохранится с первым товаром.", style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { Button({ choose(name.trim()); naming = false }, enabled = valid) { Text("Выбрать") } },
            dismissButton = { TextButton({ naming = false }) { Text("Отмена") } })
    }
    checkout?.let { items -> ReceiptDialog(items, current, model, busy) { checkout = null } }
}

@Composable
private fun ReceiptDialog(items: List<Entry>, current: String?, model: HubModel, busy: Boolean, close: () -> Unit) {
    var name by remember { mutableStateOf(current?.takeIf { it.isNotBlank() } ?: "Покупки") }
    val chosen = remember { mutableStateListOf<String>() }
    val ids = chosen.toHashSet()
    val selected = items.filter { it.id in ids }
    var toStock by remember { mutableStateOf(false) }
    val eligible=selected.count { it.canStock() }
    val total = selected.sumOf { it.estimate ?: 0L }
    var value by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val amount = decimal(value, 2)
    AlertDialog({ if (!busy) close() }, title = { Text("Чек в финансах") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Выберите товары из одного чека. Будет записан один расход за сегодня.")
            OutlinedTextField(name, { name = it.take(100) }, label = { Text("Магазин или название") }, singleLine = true)
            OutlinedTextField(value, { value = it.take(15) }, label = { Text("Итого по чеку, ₽") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            if (total > 0) TextButton({ value = formatValue(total, 2) }) { Text("Взять оценку · " + rub(total)) }
            if(eligible>0) {
                Row(Modifier.fillMaxWidth().clickable { toStock= !toStock },verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(toStock,null,Modifier.padding(10.dp))
                    Text("Пополнить запасы · $eligible из ${selected.size}")
                }
                if(toStock) Text("Берём количество из списка. Проверьте вес. При объединении партий сохранится прежний срок.",style=MaterialTheme.typography.bodySmall)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            TextButton({
                if (chosen.size == items.size) chosen.clear()
                else { chosen.clear(); chosen.addAll(items.map { it.id }) }
            }) { Text(if (chosen.size == items.size) "Снять выбор" else "Выбрать все") }
            LazyColumn(Modifier.width(360.dp).heightIn(max = 220.dp)) {
                items(items, key = { it.id }) { item ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                        if (!chosen.remove(item.id)) chosen.add(item.id)
                    }) {
                        Checkbox(item.id in ids, null, Modifier.padding(10.dp))
                        Text(listOfNotNull(item.title, item.quantity.takeIf { it.isNotBlank() }, item.estimate?.let(::rub)).joinToString(" · "))
                    }
                }
            }
        }
    }, confirmButton = {
        Button({ model.checkout(selected, requireNotNull(amount), name, toStock && eligible>0, { error = it }, close) },
            enabled = !busy && selected.isNotEmpty() && name.isNotBlank() && amount != null && amount in 1..999_999_999_999L) {
            Text("Записать · ${chosen.size}")
        }
    }, dismissButton = { TextButton(close, enabled = !busy) { Text("Отмена") } })
}
