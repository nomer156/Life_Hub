package dev.lifehub.areas

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

internal data class BillDate(val plan: MoneyPlan, val date: LocalDate, val count: Long = 1) {
    val total get() = count * plan.amount
}

internal data class PaidBill(
    val plan: MoneyPlan, val date: LocalDate, val occurrence: LocalDate, val amount: Long, val previous: Long?,
)

internal data class Bills(
    val today: LocalDate, val next: List<BillDate>, val late: List<BillDate>,
    val forecast: List<BillDate>, val history: List<PaidBill>,
) {
    val upcoming = forecast.takeWhile { it.date < today.plusDays(14) }
    val months = forecast.groupBy { YearMonth.from(it.date) }
}

/** Half-open local date ranges. Always add months to the original due day, never to a shortened February. */
internal fun bills(today: LocalDate, plans: List<MoneyPlan>, facts: List<AreaFact>): Bills {
    val through = today.plusMonths(12)
    val from = today.plusDays(1).minusMonths(12)
    val payments = facts.filter { !it.deleted && it.planId != null && it.occurrence != null }
        .groupBy { it.planId }
    val next = mutableListOf<BillDate>()
    val late = mutableListOf<BillDate>()
    val forecast = mutableListOf<BillDate>()
    val history = mutableListOf<PaidBill>()
    for (plan in plans) {
        if (plan.budget) continue
        val rows = payments[plan.id].orEmpty().sortedBy { it.occurrence }
        var previous: Long? = null
        for (row in rows) {
            val value = row.amount ?: continue
            val date = LocalDate.ofEpochDay(row.onDay)
            if (date > today) continue
            if (date >= from) {
                history += PaidBill(plan, date, LocalDate.ofEpochDay(requireNotNull(row.occurrence)), value, previous)
            }
            previous = value
        }
        // Hidden plans still contribute to real spending, never to projected spending.
        if (!plan.active) continue
        val paid = rows.mapNotNull { it.occurrence }.toSet()
        next += BillDate(plan, plan.due(rows))
        plan.obligation(today, paid)?.let { late += BillDate(plan, it.first, it.count) }
        val anchor = LocalDate.ofEpochDay(plan.anchor)
        val elapsed = ChronoUnit.MONTHS.between(YearMonth.from(anchor), YearMonth.from(today)).coerceAtLeast(0)
        var offset = elapsed / plan.interval * plan.interval
        while (true) {
            val date = anchor.plusMonths(offset)
            if (date >= through) break
            if (date >= today && date.toEpochDay() !in paid) forecast += BillDate(plan, date)
            offset += plan.interval
        }
    }
    val order = compareBy<BillDate> { it.date }.thenBy { it.plan.title }
    return Bills(today, next.sortedWith(order), late.sortedWith(order), forecast.sortedWith(order),
        history.sortedWith(compareByDescending<PaidBill> { it.date }.thenByDescending { it.occurrence }))
}
