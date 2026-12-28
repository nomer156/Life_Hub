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
import kotlinx.coroutines.delay

@Composable
internal fun FinancePanel(
    plans: List<MoneyPlan>, facts: List<AreaFact>, month: YearMonth, busy: Boolean,
    error: String?, clearError: () -> Unit,
    save: (MoneyPlan, () -> Unit) -> Unit, pay: (MoneyPlan, Long, Long, Boolean, () -> Unit) -> Unit,
) {
    var edit by remember { mutableStateOf<MoneyPlan?>(null) }
    var payment by remember { mutableStateOf<BillDate?>(null) }
    var restore by remember { mutableStateOf<MoneyPlan?>(null) }
    fun dismiss() {
        if (busy) return
        edit = null
        payment = null
        restore = null
        clearError()
    }
    val today by produceState(LocalDate.now()) {
        while (true) { delay(30000); value = LocalDate.now() }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton({ edit = MoneyPlan(title = "", amount = 0L, anchor = month.atDay(1).toEpochDay(), interval = 0) },
            enabled = !busy) { Text("+ Бюджет") }
        OutlinedButton({ edit = MoneyPlan(title = "", amount = 0L, anchor = today.toEpochDay(), interval = 1) },
            enabled = !busy) { Text("+ Подписка") }
    }
    for (plan in plans) {
        if (!plan.active || !plan.budget || YearMonth.from(LocalDate.ofEpochDay(plan.anchor)) > month) continue
        val remaining = plan.remaining(facts, month)
        Card({ edit = plan }, Modifier.fillMaxWidth().padding(vertical = 4.dp), enabled = !busy) {
            Column(Modifier.padding(14.dp)) {
                Text(plan.title + " · " + rub(plan.amount), style = MaterialTheme.typography.titleMedium)
                Text(plan.category.ifBlank { "Все расходы" })
                LinearProgressIndicator(progress = { (1f - remaining.toFloat() / plan.amount).coerceIn(0f,1f) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                if (remaining < 0) Text("Превышение · " + rub(-remaining), color = MaterialTheme.colorScheme.error)
                else Text("Осталось · " + rub(remaining))
            }
        }
    }
    val book = remember(today, plans, facts) { bills(today, plans, facts) }
    val hidden = remember(plans) { plans.filterNot { it.active } }
    BillsCard(book, hidden, busy, { edit = it }, { payment = it }, { restore = it })
    restore?.let { plan ->
        val active = plan.copy(active = true)
        val arrears = active.obligation(today, facts.filter { !it.deleted && it.planId == plan.id }
            .mapNotNull { it.occurrence }.toSet())
        AlertDialog(onDismissRequest = ::dismiss, title = { FormHeading("Вернуть план?", error) }, text = {
            Text(plan.title + " · " + rub(plan.amount) + "\n" + when {
                plan.budget -> "Лимит снова появится с месяца начала бюджета."
                arrears != null -> "Без отметки об оплате с ${arrears.first.format(dayFormat)} осталось платежей · ${arrears.count}. " +
                    "В расчёт до зарплаты вернётся ${rub(arrears.amount)} по текущей цене. Списаний не будет."
                else -> "Сохранятся исходные даты и история. Новых расходов не появится."
            })
        }, confirmButton = {
            TextButton({ save(active) { restore = null } }, enabled = !busy) { Text("Вернуть") }
        }, dismissButton = { TextButton(::dismiss, enabled = !busy) { Text("Отмена") } })
    }
    payment?.let { bill ->
        PaymentDialog(bill, error, busy, ::dismiss) { actual, updateRate ->
            pay(bill.plan, bill.date.toEpochDay(), actual, updateRate) { payment = null }
        }
    }
    edit?.let { plan ->
        val fixed = facts.any { !it.deleted && it.planId == plan.id }
        PlanDialog(plan, fixed, busy, error, clearError, ::dismiss) { result ->
            save(result) { edit = null }
        }
    }
}

@Composable
private fun PlanDialog(
    plan: MoneyPlan, fixed: Boolean, busy: Boolean, error: String?,
    clearError: () -> Unit, dismiss: () -> Unit, save: (MoneyPlan) -> Unit,
) {
    var title by remember { mutableStateOf(plan.title) }
    var amount by remember { mutableStateOf(if (plan.amount == 0L) "" else formatValue(plan.amount,2)) }
    var category by remember { mutableStateOf(plan.category) }
    var anchor by remember { mutableStateOf(LocalDate.ofEpochDay(plan.anchor).format(dayFormat)) }
    var interval by remember { mutableStateOf(plan.interval.toString()) }
    var retiring by remember { mutableStateOf(false) }
    val value = decimal(amount, 2)
    val date = runCatching { LocalDate.parse(anchor, dayFormat) }.getOrNull()
    val months = interval.toIntOrNull()
    val message = when {
        retiring -> null
        title.isBlank() -> "Укажите название"
        value == null || value !in 1..999_999_999_999L -> "Укажите сумму в рублях и копейках"
        date == null || date.year !in 1900..9999 -> "Проверьте первую дату платежа"
        !plan.budget && (months == null || months !in 1..120) -> "Интервал от 1 до 120 месяцев"
        else -> null
    }
    AlertDialog(onDismissRequest = dismiss,
        title = {
            FormHeading(if (retiring) "Скрыть план?" else if (plan.budget) "Бюджет на месяц" else "Регулярный платёж",
                message ?: error)
        },
        text = {
            if (retiring) Text(if (plan.budget) "Лимит скроется. Его можно вернуть в разделе «Скрытые»."
                else "Платежи исчезнут из прогноза и плана до зарплаты. Оплаты останутся в истории. " +
                    "При возврате плана пропущенные даты снова станут неоплаченными. Подписку у поставщика это не отменит.")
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
                    if (fixed) Text("Первая дата и интервал закреплены проведёнными платежами. Цена действует на все неоплаченные даты.")
                    Text("Автосписаний нет. Расход появится после подтверждения.")
                }
                if (plan.amount != 0L) TextButton({ clearError(); retiring = true }, enabled = !busy) { Text("Скрыть план…") }
            }
        },
        confirmButton = { TextButton({
            save(if (retiring) plan.copy(active = false) else plan.copy(title = title.trim(),
                category = category.trim(), amount = requireNotNull(value), anchor = requireNotNull(date).toEpochDay(),
                interval = requireNotNull(months)))
        }, enabled = !busy && message == null) {
            Text(if (retiring) "Скрыть" else "Сохранить")
        } },
        dismissButton = {
            TextButton({ if (retiring) { clearError(); retiring = false } else dismiss() }, enabled = !busy) {
                Text("Отмена")
            }
        })
}
