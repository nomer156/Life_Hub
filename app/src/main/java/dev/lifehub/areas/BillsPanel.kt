package dev.lifehub.areas

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.YearMonth

private enum class BillsPage(val label: String) {
    SOON("Сроки"), PLANS("Все планы"), YEAR("Прогноз"), PAID("Оплаты"), HIDDEN("Скрытые")
}

@Composable
internal fun BillsCard(
    book: Bills, hidden: List<MoneyPlan>, busy: Boolean,
    edit: (MoneyPlan) -> Unit, pay: (BillDate) -> Unit, restore: (MoneyPlan) -> Unit,
) {
    var page by remember { mutableStateOf(BillsPage.SOON) }
    val today = book.today
    OutlinedCard(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Подписки и счета", style = MaterialTheme.typography.titleMedium)
            if (book.next.isEmpty() && hidden.isEmpty() && book.history.isEmpty()) {
                Text("Добавьте подписку или регулярный счёт. Ручное подтверждение каждой оплаты.")
                return@Column
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BillsPage.entries.forEach { tab ->
                    if (tab != BillsPage.HIDDEN || hidden.isNotEmpty() || page == tab)
                        FilterChip(page == tab, { page = tab }, { Text(tab.label) })
                }
            }
            when (page) {
                BillsPage.SOON -> {
                    if (book.late.isNotEmpty()) {
                        Text("Прошлые сроки · ${rub(book.late.sumOf { it.total })}", color = MaterialTheme.colorScheme.error)
                        book.late.forEach { BillLine(it, busy, edit, pay) }
                    }
                    Text("14 дней · ${today.format(dayFormat)} – ${today.plusDays(13).format(dayFormat)}",
                        style = MaterialTheme.typography.labelLarge)
                    Text("К оплате · ${rub(book.upcoming.sumOf { it.total })}", style = MaterialTheme.typography.titleMedium)
                    val outstanding = book.late.mapTo(hashSetOf()) { it.plan.id }
                    book.upcoming.forEach { BillLine(it, busy, edit, pay, earlier = it.plan.id in outstanding) }
                    if (book.upcoming.isEmpty() && book.late.isEmpty()) {
                        book.next.firstOrNull()?.let { Text("Следующий платёж · ${it.date.format(dayFormat)} · ${it.plan.title}") }
                    }
                }
                BillsPage.PLANS -> {
                    if (book.next.isEmpty()) Text("Нет активных подписок и счетов.")
                    book.next.forEach { BillLine(it, busy, edit, pay) }
                }
                BillsPage.YEAR -> Forecast(book)
                BillsPage.PAID -> History(book)
                BillsPage.HIDDEN -> {
                    if (hidden.isEmpty()) Text("Все планы возвращены.")
                    hidden.forEach { plan ->
                        Text(plan.title + " · " + rub(plan.amount))
                        TextButton({ restore(plan) }, enabled = !busy) {
                            Text(if (plan.budget) "Вернуть бюджет" else "Вернуть платёж")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BillLine(
    bill: BillDate, busy: Boolean, edit: (MoneyPlan) -> Unit, pay: (BillDate) -> Unit, earlier: Boolean = false,
) {
    val plan = bill.plan
    HorizontalDivider()
    Text(plan.title + " · " + rub(bill.total), style = MaterialTheme.typography.titleSmall)
    Text(bill.date.format(dayFormat) + if (bill.count > 1) " · с этой даты ${bill.count} × ${rub(plan.amount)}"
        else if (plan.interval == 1) " · ежемесячно" else " · раз в ${plan.interval} мес.")
    if (earlier) Text("Сначала отметьте прошлый платёж.", style = MaterialTheme.typography.bodySmall)
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        if (!earlier) TextButton({ pay(bill) }, enabled = !busy) { Text("Отметить оплату") }
        TextButton({ edit(plan) }, enabled = !busy) { Text("Изменить") }
    }
}

@Composable
private fun Forecast(book: Bills) {
    val start = book.today
    val end = start.plusMonths(12).minusDays(1)
    Text("12 месяцев · " + rub(book.forecast.sumOf { it.total }), style = MaterialTheme.typography.titleMedium)
    Text("${start.format(dayFormat)} – ${end.format(dayFormat)}. По текущим ценам, без предоплаты и прошлых неоплаченных дат.",
        style = MaterialTheme.typography.bodySmall)
    var selected by remember { mutableStateOf<YearMonth?>(null) }
    var month = YearMonth.from(start)
    while (month <= YearMonth.from(end)) {
        val period = month
        val rows = book.months[period].orEmpty()
        val days = when {
            start > period.atDay(1) -> " с ${start.dayOfMonth} числа"
            end < period.atEndOfMonth() -> " по ${end.dayOfMonth} число"
            else -> ""
        }
        TextButton({ selected = if (selected == period) null else period }, enabled = rows.isNotEmpty()) {
            Text(period.format(monthFormat) + days + " · " + rub(rows.sumOf { it.total }))
        }
        if (selected == period) rows.forEach {
            Text("${it.date.format(dayFormat)} · ${it.plan.title} · ${rub(it.total)}", style = MaterialTheme.typography.bodySmall)
        }
        month = period.plusMonths(1)
    }
}

@Composable
private fun History(book: Bills) {
    Text("Оплачено за 12 месяцев · " + rub(book.history.sumOf { it.amount }), style = MaterialTheme.typography.titleMedium)
    val from = book.today.plusDays(1).minusMonths(12)
    Text("${from.format(dayFormat)} – ${book.today.format(dayFormat)}. Включены скрытые планы.",
        style = MaterialTheme.typography.bodySmall)
    var limit by remember { mutableIntStateOf(10) }
    book.history.take(limit).forEach { item ->
        HorizontalDivider()
        Text(item.plan.title + " · " + rub(item.amount), style = MaterialTheme.typography.titleSmall)
        Text("Оплата ${item.date.format(dayFormat)} за ${item.occurrence.format(dayFormat)}")
        item.previous?.let { old ->
            val change = item.amount - old
            if (change != 0L) Text("К предыдущей оплате · " + (if (change > 0) "+" else "") + rub(change),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
    }
    if (book.history.size > limit) TextButton({ limit += 10 }) { Text("Показать ещё") }
}

@Composable
internal fun PaymentDialog(
    bill: BillDate, error: String?, busy: Boolean, dismiss: () -> Unit, confirm: (Long, Boolean) -> Unit,
) {
    val plan = bill.plan
    var raw by remember(bill) { mutableStateOf(formatValue(plan.amount, 2)) }
    var update by remember(bill) { mutableStateOf(false) }
    val actual = decimal(raw, 2)?.takeIf { it in 1..999_999_999_999L }
    val changed = actual != null && actual != plan.amount
    AlertDialog(onDismissRequest = dismiss, title = {
        FormHeading("Подтвердить оплату?", if (actual == null) "Укажите сумму больше нуля в рублях и копейках." else error)
    }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(plan.title + " · " + rub(plan.amount) + " по плану")
            Text("В расходы за сегодня попадёт один платёж за ${bill.date.format(dayFormat)}.")
            OutlinedTextField(raw, { raw = it.take(13) }, Modifier.fillMaxWidth(), enabled = !busy, singleLine = true,
                label = { Text("Уплачено, ₽") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            if (changed) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(update, { update = it }, enabled = !busy)
                    Text("Применить эту сумму ко всем оставшимся платежам")
                }
                if (!update) Text("План останется по ${rub(plan.amount)}.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }, confirmButton = {
        TextButton({ confirm(requireNotNull(actual), changed && update) }, enabled = !busy && actual != null) { Text("Оплачено") }
    }, dismissButton = { TextButton(dismiss, enabled = !busy) { Text("Отмена") } })
}
