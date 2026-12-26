package dev.lifehub.areas

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.YearMonth

@Composable
internal fun FinancePanel(
    plans: List<MoneyPlan>, facts: List<AreaFact>, month: YearMonth, busy: Boolean,
    error: String?, clearError: () -> Unit,
    save: (MoneyPlan, () -> Unit) -> Unit, pay: (MoneyPlan, Long, () -> Unit) -> Unit,
) {
    var edit by remember { mutableStateOf<MoneyPlan?>(null) }
    var payment by remember { mutableStateOf<Pair<MoneyPlan, Long>?>(null) }
    fun dismiss() {
        if (busy) return
        edit = null
        payment = null
        clearError()
    }
    val today = LocalDate.now()
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton({ edit = MoneyPlan(title = "", amount = 0L, anchor = month.atDay(1).toEpochDay(), interval = 0) }) { Text("+ Бюджет") }
        OutlinedButton({ edit = MoneyPlan(title = "", amount = 0L, anchor = today.toEpochDay(), interval = 1) }) { Text("+ Подписка") }
    }
    for (plan in plans) {
        if (plan.budget && YearMonth.from(LocalDate.ofEpochDay(plan.anchor)) > month) continue
        val due = if (plan.budget) null else plan.due(facts)
        val remaining = if (plan.budget) plan.remaining(facts, month) else 0L
        Card({ edit = plan }, Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Column(Modifier.padding(14.dp)) {
                Text(plan.title + " · " + rub(plan.amount), style = MaterialTheme.typography.titleMedium)
                if (due != null) {
                    Text("Следующий платёж · " + due.format(dayFormat))
                    TextButton({ payment = plan to due.toEpochDay() }, enabled = !busy) { Text("Отметить оплату") }
                } else {
                    Text(plan.category.ifBlank { "Все расходы" })
                    LinearProgressIndicator(progress = { (1f - remaining.toFloat() / plan.amount).coerceIn(0f,1f) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                    if (remaining < 0) Text("Превышение · " + rub(-remaining), color = MaterialTheme.colorScheme.error)
                    else Text("Осталось · " + rub(remaining))
                }
            }
        }
    }
    payment?.let { (plan, day) ->
        AlertDialog(onDismissRequest = ::dismiss, title = { FormHeading("Подтвердить оплату?", error) },
            text = { Text("${plan.title} · ${rub(plan.amount)}\nВ расходы за сегодня попадёт один платёж за ${LocalDate.ofEpochDay(day).format(dayFormat)}.") },
            confirmButton = { TextButton({ pay(plan, day) { payment = null } }, enabled = !busy) { Text("Оплачено") } },
            dismissButton = { TextButton(::dismiss, enabled = !busy) { Text("Отмена") } })
    }
    edit?.let { plan ->
        var title by remember { mutableStateOf(plan.title) }
        var amount by remember { mutableStateOf(if (plan.amount == 0L) "" else formatValue(plan.amount,2)) }
        var category by remember { mutableStateOf(plan.category) }
        var anchor by remember { mutableStateOf(LocalDate.ofEpochDay(plan.anchor).format(dayFormat)) }
        var interval by remember { mutableStateOf(plan.interval.toString()) }
        var retiring by remember { mutableStateOf(false) }
        val value = decimal(amount, 2)
        val date = runCatching { LocalDate.parse(anchor, dayFormat) }.getOrNull()
        val months = interval.toIntOrNull()
        val fixed = facts.any { it.planId == plan.id }
        val message = when {
            retiring -> null
            title.isBlank() -> "Укажите название"
            value == null || value !in 1..999_999_999_999L -> "Укажите сумму в рублях и копейках"
            date == null || date.year !in 1900..9999 -> "Проверьте первую дату платежа"
            !plan.budget && (months == null || months !in 1..120) -> "Интервал от 1 до 120 месяцев"
            else -> null
        }
        AlertDialog(onDismissRequest = ::dismiss,
            title = {
                FormHeading(if (retiring) "Скрыть план?" else if (plan.budget) "Бюджет на месяц" else "Регулярный платёж",
                    message ?: error)
            },
            text = {
                if (retiring) Text("Оплаченные операции останутся в истории.")
                else Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it.take(100) }, label = { Text("Название") }, singleLine = true)
                    OutlinedTextField(amount, { amount = it.take(14) }, label = { Text("Сумма, ₽") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(category, { category = it.take(60) }, label = { Text("Категория") }, singleLine = true)
                    if (plan.budget) Text("Действует каждый месяц с ${anchor.drop(3)}. Пустая категория учитывает все расходы.")
                    else {
                        OutlinedTextField(anchor, { anchor = it.take(10) }, label = { Text("Первая дата · ДД.ММ.ГГГГ") }, enabled = !fixed)
                        OutlinedTextField(interval, { interval = it.take(3) }, label = { Text("Интервал в месяцах") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), enabled = !fixed)
                        Text("Автосписаний нет. Сумма учитывается после подтверждения.")
                    }
                    if (plan.amount != 0L) TextButton({ clearError(); retiring = true }, enabled = !busy) { Text("Скрыть план…") }
                }
            },
            confirmButton = { TextButton({
                save(if (retiring) plan.copy(active = false) else plan.copy(title = title.trim(),
                    category = category.trim(), amount = requireNotNull(value), anchor = requireNotNull(date).toEpochDay(),
                    interval = requireNotNull(months))) { edit = null }
            }, enabled = !busy && message == null) {
                Text(if (retiring) "Скрыть" else "Сохранить")
            } },
            dismissButton = {
                TextButton({ if (retiring) { clearError(); retiring = false } else dismiss() }, enabled = !busy) {
                    Text("Отмена")
                }
            })
    }
}
