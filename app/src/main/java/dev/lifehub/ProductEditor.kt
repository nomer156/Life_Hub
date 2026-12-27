package dev.lifehub

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.lifehub.areas.*
import dev.lifehub.storage.Entry
import dev.lifehub.storage.FamilyMember
import java.util.UUID

@Composable
internal fun ProductEditor(
    row: Entry, people: List<FamilyMember>, lists: List<String>, receipt: AreaFact?,
    saving: Boolean, failure: String?, close: () -> Unit, save: (Entry?) -> Unit,
    repeat: (Entry) -> Unit, openReceipt: (String) -> Unit
) = key(row.id) {
    var title by remember { mutableStateOf(row.title) }
    var quantity by remember { mutableStateOf(row.quantity) }
    var estimate by remember { mutableStateOf(row.estimate?.let { formatValue(it, 2) }.orEmpty()) }
    var list by remember { mutableStateOf(row.shoppingList) }
    var buyer by remember { mutableStateOf(row.buyerId) }
    var deleting by remember { mutableStateOf(false) }
    val price = decimal(estimate, 2)
    val invalid = estimate.isNotBlank() && (price == null || price !in 1..999_999_999_999L)
    val canSave = !saving && title.isNotBlank() && !invalid
    val matching=title.trim()==row.title && quantity.trim()==row.quantity
    val food=row.foodIndex?.takeIf { matching }
    val units=row.foodUnits?.takeIf { matching }
    fun result() = row.copy(title = title.trim(), quantity = quantity.trim(), estimate = price,
        shoppingList = list.trim().takeUnless { it.equals("Основной", true) }.orEmpty(), buyerId = buyer,
        foodIndex=food,foodUnits=units,stocked=row.stocked && food!=null)
    if (deleting) AlertDialog({ deleting = false }, title = { Text("Удалить товар?") },
        text = { Text(failure ?: if (receipt == null) row.title else "Запись о расходе останется в финансах.") },
        confirmButton = { TextButton({ save(null) }, enabled = !saving) { Text("Удалить") } },
        dismissButton = { TextButton({ deleting = false }) { Text("Отмена") } })
    else AlertDialog({ if (!saving) close() }, title = { Text(if (row.completed) "Куплено" else "Товар") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it.take(600) }, label = { Text("Что купить") }, maxLines = 4)
                if(row.stocked) Text("Покупка уже добавлена в запасы. Правка товара не меняет остаток.")
                else if(row.foodIndex!=null && !matching) Text("После правки названия или количества пополните запасы вручную.")
                OutlinedTextField(quantity, { quantity = it.take(40) }, label = { Text("Количество · 2 шт, 500 г") }, singleLine = true)
                OutlinedTextField(estimate, { estimate = it.take(15) }, label = { Text("Сумма за всё, ₽") },
                    singleLine = true, isError = invalid, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Text("Оценка для списка. Расход добавляется отдельно по чеку.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(list, { list = it.take(40) }, label = { Text("Список") }, placeholder = { Text("Основной") }, singleLine = true)
                if (lists.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (listOf("") + lists).distinct().forEach { label ->
                        FilterChip(list == label, { list = label }, { Text(label.ifBlank { "Основной" }) })
                    }
                }
                if (people.any { !it.archived }) {
                    Text("Кто купит", style = MaterialTheme.typography.titleSmall)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(buyer == null, { buyer = null }, { Text("Любой") })
                        people.filterNot { it.archived }.forEach { person ->
                            FilterChip(buyer == person.id, { buyer = person.id }, { Text(person.name) })
                        }
                    }
                }
                if (receipt != null) OutlinedButton({ openReceipt(receipt.id) }) {
                    Text("Открыть чек · " + rub(receipt.amount ?: 0))
                }
                if (row.completed) OutlinedButton({
                    repeat(result().copy(id = UUID.randomUUID().toString(), completed = false,
                        createdAt = System.currentTimeMillis(), expenseId = null, stocked=false,
                        buyerId = buyer?.takeIf { id -> people.any { it.id == id && !it.archived } }))
                }, enabled = canSave) { Text("Купить снова") }
                TextButton({ deleting = true }, enabled = !saving) { Text("Удалить товар", color = MaterialTheme.colorScheme.error) }
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { Button({ save(result()) }, enabled = canSave) { Text("Сохранить") } },
        dismissButton = { TextButton(close, enabled = !saving) { Text("Отмена") } })
}
